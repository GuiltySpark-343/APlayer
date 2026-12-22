using System.Net;
using System.Security.Authentication;
using System.Security.Cryptography;
using APlayer.Library;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Server.Kestrel.Core;
using Microsoft.Extensions.Configuration;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace APlayer.Service;

public sealed partial class SyncServer : IAsyncDisposable
{
    private readonly SyncOptions _options;
    private readonly NetworkBinding _binding;
    private readonly Identity _identity;
    private readonly MergeGate _gate;
    private readonly MusicCatalog _catalog;
    private readonly CancellationTokenSource _lifetime = new();
    private readonly Lock _refreshLock = new();
    private readonly Lock _controlLock = new();
    private readonly Queue<ServiceActivity> _recent = [];
    private Task<LibraryManifest>? _refresh;
    private volatile LibraryManifest _manifest = null!;
    private WebApplication? _web;
    private Discovery? _discovery;
    private int _disposed;

    public string LibraryId => _identity.LibraryId;
    public string HostName => _identity.HostName;
    public string Fingerprint => _identity.Certificate.GetCertHashString(HashAlgorithmName.SHA256);
    public Uri Address { get; private set; } = null!;
    public LibraryManifest Manifest => _manifest;
    public IReadOnlyList<PairedDevice> Devices => _identity.Devices;
    public PairChallenge? ActivePairing => _identity.ActivePairing;
    public ImportStatus? Import => _gate.Status;
    public bool CanArmImport => _options.AllowInitialImport;
    public bool IsScanning { get { lock (_refreshLock) return _refresh is { IsCompleted: false }; } }
    public IReadOnlyList<ServiceActivity> Activities
    {
        get { lock (_recent) return _recent.Reverse().ToArray(); }
    }

    private SyncServer(SyncOptions options, TimeProvider clock)
    {
        _options = options;
        _binding = NetworkBinding.Select(NetworkBinding.Available(), options.Address);
        _catalog = new MusicCatalog(options.LibraryPath);
        _identity = new Identity(options, clock, _catalog.Root);
        _gate = new MergeGate(options, LibraryId, clock, _catalog);
    }

    public static async Task<SyncServer> StartAsync(SyncOptions options, CancellationToken cancellationToken = default,
        TimeProvider? clock = null)
    {
        var server = new SyncServer(options.Validate(), clock ?? TimeProvider.System);
        try
        {
            await server.RefreshAsync(cancellationToken).ConfigureAwait(false);
            await server.Listen(cancellationToken).ConfigureAwait(false);
            return server;
        }
        catch
        {
            await server.DisposeAsync().ConfigureAwait(false);
            throw;
        }
    }

    private async Task Listen(CancellationToken ct)
    {
        var builder = WebApplication.CreateSlimBuilder(new WebApplicationOptions
        {
            ContentRootPath = AppContext.BaseDirectory, EnvironmentName = "Production", Args = []
        });
        // The operator-selected endpoint is the only listener. No appsettings or environment overrides.
        builder.Configuration.Sources.Clear();
        builder.Logging.ClearProviders();
        builder.WebHost.ConfigureKestrel(k =>
        {
            k.AddServerHeader = false;
            k.Limits.MaxConcurrentConnections = 32;
            k.Limits.MaxRequestBodySize = 4 * 1024 * 1024;
            k.Limits.RequestHeadersTimeout = TimeSpan.FromSeconds(12);
            k.Listen(_binding.Address, _options.Port, listen =>
            {
                listen.Protocols = HttpProtocols.Http1AndHttp2;
                listen.UseHttps(ssl =>
                {
                    ssl.ServerCertificate = _identity.Certificate;
                    ssl.SslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13;
                });
            });
        });
        _web = builder.Build();
        MapApi(_web);
        await _web.StartAsync(ct).ConfigureAwait(false);
        Address = new Uri(_web.Urls.Single());
        if (_options.Announce)
            _discovery = Discovery.Advertise(_binding, HostName, Address.Port, Log);
        Log(IPAddress.IsLoopback(_options.Address) ? "服务已启动 · 仅本机" : "服务已启动 · 局域网");
    }

    public Task<LibraryManifest> RefreshAsync(CancellationToken ct = default)
    {
        lock (_refreshLock)
        {
            ObjectDisposedException.ThrowIf(_disposed != 0, this);
            if (_refresh == null || _refresh.IsCompleted)
            {
                _refresh = Task.Run(async () =>
                {
                    try
                    {
                        var manifest = await _catalog.ScanAsync(_lifetime.Token).ConfigureAwait(false);
                        var different = _manifest?.Version != manifest.Version;
                        _manifest = manifest;
                        if (!manifest.Complete) Log("部分文件未能读取，请检查目录后重试");
                        else if (different) Log($"曲库已更新 · {manifest.Files.Count(f => f.Kind == "audio")} 个音频文件");
                        return manifest;
                    }
                    catch (Exception e) when (e is IOException or UnauthorizedAccessException)
                    {
                        if (_manifest != null) _manifest = _manifest with { Complete = false };
                        Log("目录暂时不可用，保留上次检查记录");
                        throw;
                    }
                });
            }
            return _refresh.WaitAsync(ct);
        }
    }

    public PairChallenge BeginPairing()
    {
        lock (_controlLock)
        {
            ObjectDisposedException.ThrowIf(_disposed != 0, this);
            return _identity.BeginPairing();
        }
    }

    private PairResponse FinishPairing(PairRequest input)
    {
        lock (_controlLock)
        {
            if (_disposed != 0) throw new SyncFault(503, "service_stopping");
            return _identity.Pair(input);
        }
    }

    private async Task RefreshAfterImport()
    {
        // An in-flight scan may have already passed the destination folder.
        Task? prior;
        lock (_refreshLock) prior = _refresh;
        if (prior != null) await prior.ConfigureAwait(ConfigureAwaitOptions.SuppressThrowing);
        try { await RefreshAsync(_lifetime.Token).ConfigureAwait(false); }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or OperationCanceledException or ObjectDisposedException)
        {
            // Publication has succeeded. A failed refresh must not look like a failed upload.
            Log("文件已接收，请重新检查曲库");
        }
    }

    public void StopPairing() => _identity.StopPairing();

    public void Revoke(string deviceId)
    {
        lock (_controlLock)
        {
            _gate.Stop(deviceId);
            _identity.Revoke(deviceId);
            Log("已撤销一台设备的访问权限");
        }
    }

    public void ArmImport(string deviceId)
    {
        lock (_controlLock)
        {
            ObjectDisposedException.ThrowIf(_disposed != 0, this);
            if (!Devices.Any(d => d.Id == deviceId)) throw new InvalidOperationException("请先配对手机。");
            _gate.Arm(deviceId);
            Log("已为指定手机开启首次接收窗口");
        }
    }

    public void StopImport()
    {
        _gate.Stop();
        Log("已关闭首次接收");
    }

    private void Log(string text)
    {
        lock (_recent)
        {
            _recent.Enqueue(new(DateTimeOffset.Now, text));
            while (_recent.Count > 30) _recent.Dequeue();
        }
    }

    public async ValueTask DisposeAsync()
    {
        lock (_controlLock)
        {
            if (Interlocked.Exchange(ref _disposed, 1) != 0) return;
            _identity.StopPairing();
            _gate.Dispose();
        }
        _lifetime.Cancel();
        _discovery?.Dispose();
        try
        {
            if (_web != null)
            {
                try { await _web.StopAsync(TimeSpan.FromSeconds(4)).ConfigureAwait(false); }
                finally { await _web.DisposeAsync().ConfigureAwait(false); }
            }
        }
        finally
        {
            Task? active;
            lock (_refreshLock) active = _refresh;
            if (active != null) await active.ConfigureAwait(ConfigureAwaitOptions.SuppressThrowing);
            _identity.Dispose();
            _lifetime.Dispose();
        }
    }
}
