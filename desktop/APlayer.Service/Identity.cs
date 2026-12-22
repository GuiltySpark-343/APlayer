using System.Globalization;
using System.Net;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;
using APlayer.Library;

namespace APlayer.Service;

/// <summary>Each library has its own certificate, pairing challenges and revocable device tokens.</summary>
internal sealed class Identity : IDisposable
{
    private sealed record StoredDevice(PairedDevice Info, string Digest);
    private sealed record SavedState(string Id, byte[] Certificate, List<StoredDevice> Devices);
    private readonly object _gate = new();
    private readonly string _path;
    private readonly FileStream _lock;
    private readonly SavedState _state;
    private readonly Dictionary<string, CancellationTokenSource> _sessions = [];
    private readonly TimeProvider _clock;
    private PairChallenge? _challenge;
    private int _attempts;
    private bool _disposed;

    public string LibraryId => _state.Id;
    public string HostName => Host(_state.Id);
    public X509Certificate2 Certificate { get; }
    public IReadOnlyList<PairedDevice> Devices
    {
        get { lock (_gate) return _state.Devices.Select(x => x.Info).ToArray(); }
    }

    public Identity(SyncOptions options, TimeProvider clock, LibraryRoot? library = null)
    {
        _clock = clock;
        // A path-only identity cannot prove the previous pairing was for this
        // volume and directory. Never inherit its certificate or device grants.
        var root = library ?? new LibraryRoot(options.LibraryPath);
        using var lease = root.Open(protectRoot: false);
        var key = SHA256.HashData(Encoding.UTF8.GetBytes($"{root.Path.ToUpperInvariant()}\0{lease.RootId}"));
        var directory = Path.Combine(options.StateDirectory, Convert.ToHexStringLower(key));
        Directory.CreateDirectory(directory);
        if (File.GetAttributes(directory).HasFlag(FileAttributes.ReparsePoint))
            throw new IOException("服务状态目录不能是链接。");
        _path = Path.Combine(directory, "identity.dat");
        var lockPath = Path.Combine(directory, "service.lock");
        if (new FileInfo(_path).LinkTarget != null || new FileInfo(lockPath).LinkTarget != null)
            throw new IOException("不能使用链接作为服务配置。");
        _lock = new FileStream(lockPath, FileMode.OpenOrCreate, FileAccess.ReadWrite, FileShare.None);
        try
        {
            if (File.Exists(_path))
            {
                var data = ProtectedData.Unprotect(File.ReadAllBytes(_path), null, DataProtectionScope.CurrentUser);
                try
                {
                    _state = JsonSerializer.Deserialize<SavedState>(data) ?? throw new InvalidDataException();
                }
                finally { CryptographicOperations.ZeroMemory(data); }
            }
            else
            {
                var id = Guid.NewGuid().ToString("N");
                _state = new(id, CreateCertificate(id, options.Address), []);
                Save(_state);
            }

            // Schannel needs a key container. Dispose the certificate to release it on shutdown.
            Certificate = X509CertificateLoader.LoadPkcs12(_state.Certificate, (string?)null,
                X509KeyStorageFlags.UserKeySet);
            foreach (var device in _state.Devices)
                _sessions.Add(device.Info.Id, new CancellationTokenSource());
        }
        catch
        {
            _lock.Dispose();
            throw;
        }
    }

    private static string Host(string id) => $"aplayer-{id[..12]}.local";

    private static byte[] CreateCertificate(string id, IPAddress address)
    {
        using var key = RSA.Create(2048);
        var request = new CertificateRequest($"CN={Host(id)}", key, HashAlgorithmName.SHA256,
            RSASignaturePadding.Pkcs1);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(
            X509KeyUsageFlags.DigitalSignature | X509KeyUsageFlags.KeyEncipherment, true));
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
            new OidCollection { new("1.3.6.1.5.5.7.3.1") }, false));
        var san = new SubjectAlternativeNameBuilder();
        san.AddDnsName(Host(id));
        san.AddDnsName("localhost");
        san.AddIpAddress(IPAddress.Loopback);
        if (!IPAddress.IsLoopback(address)) san.AddIpAddress(address);
        request.CertificateExtensions.Add(san.Build());
        using var cert = request.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddYears(5));
        return cert.Export(X509ContentType.Pfx);
    }

    private void Save(SavedState state)
    {
        var data = JsonSerializer.SerializeToUtf8Bytes(state);
        var temporary = _path + "." + Guid.NewGuid().ToString("N");
        try
        {
            File.WriteAllBytes(temporary, ProtectedData.Protect(data, null, DataProtectionScope.CurrentUser));
            File.Move(temporary, _path, overwrite: true);
        }
        finally
        {
            CryptographicOperations.ZeroMemory(data);
            File.Delete(temporary);
        }
    }

    public PairChallenge BeginPairing()
    {
        lock (_gate)
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            _attempts = 0;
            var code = RandomNumberGenerator.GetInt32(100_000_000).ToString("D8", CultureInfo.InvariantCulture);
            return _challenge = new PairChallenge(code, _clock.GetUtcNow().AddMinutes(3));
        }
    }

    public void StopPairing()
    {
        lock (_gate) _challenge = null;
    }

    public PairChallenge? ActivePairing
    {
        get { lock (_gate) return _challenge?.ExpiresAt > _clock.GetUtcNow() ? _challenge : null; }
    }

    public PairResponse Pair(PairRequest input)
    {
        lock (_gate)
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            var challenge = ActivePairing;
            if (challenge is null || !CryptographicOperations.FixedTimeEquals(
                    Encoding.UTF8.GetBytes(challenge.Code), Encoding.UTF8.GetBytes(input.Code ?? "")))
            {
                if (++_attempts >= 5) _challenge = null;
                throw new SyncFault(401, "invalid_or_expired_code");
            }

            var name = input.Name?.Trim();
            if (string.IsNullOrEmpty(name) || name.Length > 64 || name.Any(char.IsControl))
                throw new SyncFault(400, "invalid_device_name");
            _challenge = null;
            var info = new PairedDevice(Guid.NewGuid().ToString("N"), name, _clock.GetUtcNow());
            var token = Convert.ToHexStringLower(RandomNumberGenerator.GetBytes(32));
            var device = new StoredDevice(info, Convert.ToHexString(Digest(token)));
            Save(_state with { Devices = [.. _state.Devices, device] });
            _state.Devices.Add(device);
            _sessions.Add(info.Id, new CancellationTokenSource());
            return new(info.Id, token, LibraryId);
        }
    }

    private static byte[] Digest(string token) => SHA256.HashData(Encoding.UTF8.GetBytes(token));

    public DeviceSession Authenticate(string? authorization)
    {
        if (authorization is not { Length: 71 } ||
            !authorization.StartsWith("Bearer ", StringComparison.OrdinalIgnoreCase))
            throw new SyncFault(401, "pairing_required");
        var digest = Digest(authorization[7..]);
        lock (_gate)
        {
            var device = _state.Devices.FirstOrDefault(d =>
                CryptographicOperations.FixedTimeEquals(Convert.FromHexString(d.Digest), digest));
            if (_disposed || device is null) throw new SyncFault(401, "invalid_device");
            return new(device.Info, _sessions[device.Info.Id].Token);
        }
    }

    public void Revoke(string id)
    {
        CancellationTokenSource session;
        lock (_gate)
        {
            var device = _state.Devices.FirstOrDefault(d => d.Info.Id == id);
            if (_disposed || device is null) return;
            Save(_state with { Devices = _state.Devices.Where(x => x != device).ToList() });
            _state.Devices.Remove(device);
            session = _sessions[id];
            _sessions.Remove(id);
        }
        session.Cancel();
        session.Dispose();
    }

    public void Dispose()
    {
        lock (_gate)
        {
            if (_disposed) return;
            _disposed = true;
            _challenge = null;
            foreach (var session in _sessions.Values)
            {
                session.Cancel();
                session.Dispose();
            }
            _sessions.Clear();
            CryptographicOperations.ZeroMemory(_state.Certificate);
            Certificate.Dispose();
            _lock.Dispose();
        }
    }
}
