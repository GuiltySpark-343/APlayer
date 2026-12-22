using APlayer.Library;
using APlayer.Service;
using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text.Json;

namespace APlayer.Service.Tests;

public sealed partial class ServerTests : IAsyncLifetime
{
    private readonly string _sandbox = Path.Combine(Path.GetTempPath(), "aplayer-service-" + Guid.NewGuid().ToString("N"));
    private string Root => Path.Combine(_sandbox, "music");
    private string State => Path.Combine(_sandbox, "state");
    private static byte[] Tone(string ext) => File.ReadAllBytes(Path.Combine(AppContext.BaseDirectory, "Fixtures", "tone." + ext));
    private static string Hash(byte[] bytes) => Convert.ToHexStringLower(SHA256.HashData(bytes));
    private SyncServer _server = null!;
    private HttpClient _http = null!;
    private string _version = "";
    private string _lib = "";

    public async Task InitializeAsync()
    {
        var folder = Directory.CreateDirectory(Path.Combine(Root, "2019加油"));
        File.WriteAllBytes(Path.Combine(folder.FullName, "夜 歌.mp3"), Tone("mp3"));
        File.WriteAllText(Path.Combine(folder.FullName, "夜 歌.lrc"), "[00:01.00]测试");
        await Start(false);
    }

    private readonly TestClock _clock = new();
    private sealed class TestClock : TimeProvider
    {
        public DateTimeOffset Time { get; set; } = DateTimeOffset.UtcNow;
        public override DateTimeOffset GetUtcNow() => Time;
    }

    private async Task Start(bool allowImports)
    {
        _server = await SyncServer.StartAsync(new SyncOptions(Root, State, IPAddress.Loopback, 0, allowImports), clock: _clock);
        var cert = _server.Fingerprint;
        _http = new HttpClient(new HttpClientHandler
        {
            UseProxy = false,
            ServerCertificateCustomValidationCallback = (_, leaf, _, _) =>
                leaf?.GetCertHashString(HashAlgorithmName.SHA256) == cert
        }) { BaseAddress = _server.Address, Timeout = TimeSpan.FromSeconds(10) };
        _version = _server.Manifest.Version;
        _lib = _server.LibraryId;
    }

    private async Task Restart(bool allowImports = true)
    {
        _http.Dispose();
        await _server.DisposeAsync();
        await Start(allowImports);
    }

    private async Task<(string Id, string Token)> Pair(string name = "Phone")
    {
        var challenge = _server.BeginPairing();
        using var result = await _http.PostAsJsonAsync("/v1/pair", new { name, code = challenge.Code });
        result.EnsureSuccessStatusCode();
        var data = await result.Content.ReadFromJsonAsync<JsonElement>();
        var token = data.GetProperty("token").GetString()!;
        _http.DefaultRequestHeaders.Authorization = new("Bearer", token);
        return (data.GetProperty("deviceId").GetString()!, token);
    }

    [Fact]
    public async Task PublicSurfaceDoesNotRevealLibraryAndPairCodesAreSingleUse()
    {
        Assert.Equal("https", _http.BaseAddress!.Scheme);
        Assert.Equal(HttpStatusCode.Unauthorized, (await _http.GetAsync("/v1/manifest")).StatusCode);
        Assert.Equal(HttpStatusCode.Unauthorized, (await _http.GetAsync("/v1/status")).StatusCode);
        Assert.DoesNotContain(Root, await _http.GetStringAsync("/v1/info"));
        var challenge = _server.BeginPairing();
        var input = new { name = "第一部手机", code = challenge.Code };
        Assert.True((await _http.PostAsJsonAsync("/v1/pair", input)).IsSuccessStatusCode);
        Assert.Equal(HttpStatusCode.Unauthorized, (await _http.PostAsJsonAsync("/v1/pair", input)).StatusCode);
        var blocked = _server.BeginPairing();
        for (var i = 0; i < 5; i++)
            Assert.Equal(HttpStatusCode.Unauthorized, (await _http.PostAsJsonAsync("/v1/pair", new { name = "phone", code = "wrong" })).StatusCode);
        Assert.Equal(HttpStatusCode.Unauthorized, (await _http.PostAsJsonAsync("/v1/pair", new { name = "phone", code = blocked.Code })).StatusCode);
    }

    [Fact]
    public async Task DeviceAndIdentityPersistButRevocationIsImmediate()
    {
        var (id, token) = await Pair();
        var cert = _server.Fingerprint;
        var library = _server.LibraryId;
        await Restart(false);
        Assert.Equal(cert, _server.Fingerprint);
        Assert.Equal(library, _server.LibraryId);
        _http.DefaultRequestHeaders.Authorization = new("Bearer", token);
        Assert.True((await _http.GetAsync("/v1/manifest")).IsSuccessStatusCode);
        _server.Revoke(id);
        Assert.Equal(HttpStatusCode.Unauthorized, (await _http.GetAsync("/v1/manifest")).StatusCode);
        await Restart(false);
        _http.DefaultRequestHeaders.Authorization = new("Bearer", token);
        Assert.Equal(HttpStatusCode.Unauthorized, (await _http.GetAsync("/v1/manifest")).StatusCode);
    }

    [Fact]
    public async Task ManifestRangesAndSameCountChange()
    {
        await Pair();
        var response = await _http.GetAsync("/v1/manifest");
        response.EnsureSuccessStatusCode();
        var body = await response.Content.ReadAsStringAsync();
        Assert.DoesNotContain("aplayer-service-", body);
        var current = JsonSerializer.Deserialize<JsonElement>(body);
        var audio = current.GetProperty("files").EnumerateArray().Single(x => x.GetProperty("kind").GetString() == "audio");
        var path = "/v1/files/" + audio.GetProperty("id").GetString() + "?version=" + _version;
        Assert.Equal(Hash(Tone("mp3")), audio.GetProperty("sha256").GetString());
        Assert.Equal(Tone("mp3"), await _http.GetByteArrayAsync(path));
        var range = new HttpRequestMessage(HttpMethod.Get, path);
        range.Headers.Range = new RangeHeaderValue(3, 10);
        var part = await _http.SendAsync(range);
        Assert.Equal(HttpStatusCode.PartialContent, part.StatusCode);
        Assert.Equal(Tone("mp3")[3..11], await part.Content.ReadAsByteArrayAsync());
        var conditional = new HttpRequestMessage(HttpMethod.Get, "/v1/manifest");
        conditional.Headers.IfNoneMatch.Add(response.Headers.ETag!);
        Assert.Equal(HttpStatusCode.NotModified, (await _http.SendAsync(conditional)).StatusCode);
        File.WriteAllText(Path.Combine(Root, "2019加油", "夜 歌.lrc"), "[00:00.01]新内容");
        var updated = await _http.GetFromJsonAsync<JsonElement>("/v1/status");
        Assert.NotEqual(_version, updated.GetProperty("version").GetString());
        Assert.Equal(HttpStatusCode.Conflict, (await _http.GetAsync(path)).StatusCode);
    }

    private object Proposal(string target, byte[] file, bool confirmed = true) => new
    {
        libraryId = _lib, version = _version, confirmed,
        files = new[] { new IncomingFile(target, file.Length, Hash(file)) }
    };

    [Fact]
    public async Task ReadOnlyNeverAcceptsOrCreatesAnything()
    {
        var (id, _) = await Pair();
        Assert.Throws<InvalidOperationException>(() => _server.ArmImport(id));
        using var response = await _http.PostAsJsonAsync("/v1/merge", Proposal("2026/新.wav", Tone("wav")));
        Assert.Equal(HttpStatusCode.Forbidden, response.StatusCode);
        Assert.False(Directory.Exists(Path.Combine(Root, "2026")));
        Assert.Single(Directory.GetDirectories(Root));
        Assert.Equal(2, Directory.GetFiles(Root, "*", SearchOption.AllDirectories).Length);
        await Assert.ThrowsAnyAsync<ArgumentException>(() =>
            SyncServer.StartAsync(new SyncOptions(Root, Path.Combine(Root, "state"), IPAddress.Loopback, 0)));
        Assert.False(Directory.Exists(Path.Combine(Root, "state")));
    }

    [Fact]
    public async Task ConfirmedOneTimeImportIsDeviceBoundAndIntegrityProtected()
    {
        await Restart();
        var (id, token) = await Pair();
        var bytes = Tone("wav");
        var proposal = Proposal("2026/新歌.wav", bytes);
        Assert.Equal(HttpStatusCode.Forbidden, (await _http.PostAsJsonAsync("/v1/merge", proposal)).StatusCode);
        _server.ArmImport(id);
        Assert.Equal(HttpStatusCode.BadRequest, (await _http.PostAsJsonAsync("/v1/merge", Proposal("2026/新歌.wav", bytes, false))).StatusCode);
        var accepted = await _http.PostAsJsonAsync("/v1/merge", proposal);
        accepted.EnsureSuccessStatusCode();
        var plan = await accepted.Content.ReadFromJsonAsync<JsonElement>();
        var endpoint = "/v1/merge/" + plan.GetProperty("id").GetString() + "/0";
        await Pair("other");
        Assert.Equal(HttpStatusCode.Forbidden, (await _http.PutAsync(endpoint, new ByteArrayContent(bytes))).StatusCode);
        _http.DefaultRequestHeaders.Authorization = new("Bearer", token);
        var wrong = (byte[])bytes.Clone();
        wrong[^1] ^= 1;
        Assert.Equal(HttpStatusCode.UnprocessableEntity, (await _http.PutAsync(endpoint, new ByteArrayContent(wrong))).StatusCode);
        Assert.False(File.Exists(Path.Combine(Root, "2026", "新歌.wav")));
        (await _http.PutAsync(endpoint, new ByteArrayContent(bytes))).EnsureSuccessStatusCode();
        Assert.Equal(bytes, File.ReadAllBytes(Path.Combine(Root, "2026", "新歌.wav")));
        Assert.False((await _http.PutAsync(endpoint, new ByteArrayContent(wrong))).IsSuccessStatusCode);
        Assert.Equal(HttpStatusCode.Forbidden, (await _http.PostAsJsonAsync("/v1/merge", proposal)).StatusCode);
        Assert.Equal(Tone("mp3"), File.ReadAllBytes(Path.Combine(Root, "2019加油", "夜 歌.mp3")));
    }

    private async Task<string> PrepareBatch(string owner, params (string Path, byte[] Bytes)[] entries)
    {
        _server.ArmImport(owner);
        var proposed = entries.Select(e => new IncomingFile(e.Path, e.Bytes.Length, Hash(e.Bytes))).ToArray();
        var request = new MergeRequest(_lib, _server.Manifest.Version, true, proposed);
        var response = await _http.PostAsJsonAsync("/v1/merge", request);
        response.EnsureSuccessStatusCode();
        return "/v1/merge/" + (await response.Content.ReadFromJsonAsync<ImportReceipt>())!.Id;
    }

    [Fact]
    public async Task ResumeAndCancelPreserveCompletedFilesAndNeverLeaveOrphanLyrics()
    {
        await Restart();
        var (id, _) = await Pair();
        var song = Tone("wav");
        var lrc = "[00:00.10]测试"u8.ToArray();
        var endpoint = await PrepareBatch(id, ("2026/新.wav", song), ("2026/新.lrc", lrc));
        Assert.Equal(HttpStatusCode.Conflict, (await _http.PutAsync(endpoint + "/1", new ByteArrayContent(lrc))).StatusCode);
        Assert.False(File.Exists(Path.Combine(Root, "2026", "新.lrc")));
        Assert.Equal(HttpStatusCode.BadRequest, (await _http.PutAsync(endpoint + "/0", new ByteArrayContent(song[..3]))).StatusCode);
        (await _http.PutAsync(endpoint + "/0", new ByteArrayContent(song))).EnsureSuccessStatusCode();
        var check = await _http.GetFromJsonAsync<JsonElement>("/v1/status");
        Assert.Equal(2, check.GetProperty("audioCount").GetInt32());
        Assert.Equal(0, check.GetProperty("merge").GetProperty("completed")[0].GetInt32());
        Assert.Equal(HttpStatusCode.Conflict, (await _http.PutAsync(endpoint + "/0", new ByteArrayContent(song))).StatusCode);
        Assert.Equal(HttpStatusCode.NoContent, (await _http.DeleteAsync(endpoint)).StatusCode);
        Assert.Null(_server.Import);
        Assert.Equal(HttpStatusCode.Forbidden, (await _http.PutAsync(endpoint + "/1", new ByteArrayContent(lrc))).StatusCode);
        Assert.Equal(song, File.ReadAllBytes(Path.Combine(Root, "2026", "新.wav")));
        var lyricsOnly = await PrepareBatch(id, ("2026/新.lrc", lrc));
        (await _http.PutAsync(lyricsOnly + "/0", new ByteArrayContent(lrc))).EnsureSuccessStatusCode();
        Assert.Null(_server.Import);
        Assert.Equal(lrc, File.ReadAllBytes(Path.Combine(Root, "2026", "新.lrc")));
    }

    [Fact]
    public async Task ExpirationRevocationAndRestartInvalidateEveryGrant()
    {
        await Restart();
        var (id, token) = await Pair();
        _server.ArmImport(id);
        _clock.Time = _clock.Time.AddMinutes(11);
        var bytes = Tone("wav");
        var body = Proposal("2026/新.wav", bytes);
        Assert.Equal(HttpStatusCode.Forbidden, (await _http.PostAsJsonAsync("/v1/merge", body)).StatusCode);
        var expired = await PrepareBatch(id, ("2026/新.wav", bytes));
        _clock.Time = _clock.Time.AddHours(3);
        Assert.Equal(HttpStatusCode.Forbidden, (await _http.PutAsync(expired + "/0", new ByteArrayContent(bytes))).StatusCode);
        var old = await PrepareBatch(id, ("2026/新.wav", bytes));
        await Restart();
        _http.DefaultRequestHeaders.Authorization = new("Bearer", token);
        Assert.Equal(HttpStatusCode.Forbidden, (await _http.PutAsync(old + "/0", new ByteArrayContent(bytes))).StatusCode);
        var revoked = await PrepareBatch(id, ("2026/新.wav", bytes));
        _server.Revoke(id);
        Assert.Null(_server.Import);
        Assert.Equal(HttpStatusCode.Unauthorized, (await _http.PutAsync(revoked + "/0", new ByteArrayContent(bytes))).StatusCode);
        Assert.False(Directory.Exists(Path.Combine(Root, "2026")));
    }

    [Fact]
    public async Task ExistingFilesAndUnconfirmedTargetsStayUnchanged()
    {
        await Restart();
        var (id, _) = await Pair();
        _server.ArmImport(id);
        var song = Tone("wav");
        Assert.Equal(HttpStatusCode.BadRequest,
            (await _http.PostAsJsonAsync("/v1/merge", Proposal("../outside.wav", song))).StatusCode);
        Assert.Equal(HttpStatusCode.Conflict,
            (await _http.PostAsJsonAsync("/v1/merge", Proposal("copy.mp3", Tone("mp3")))).StatusCode);
        Assert.Equal(HttpStatusCode.BadRequest,
            (await _http.PostAsJsonAsync("/v1/merge", Proposal("missing.lrc", "x"u8.ToArray()))).StatusCode);
        Assert.Equal(HttpStatusCode.Conflict,
            (await _http.PostAsJsonAsync("/v1/merge", Proposal("2019加油/夜 歌.mp3", song))).StatusCode);
        File.WriteAllText(Path.Combine(Root, "2019加油", "夜 歌.lrc"), "[00:00.02]变化");
        Assert.Equal(HttpStatusCode.Conflict,
            (await _http.PostAsJsonAsync("/v1/merge", Proposal("新.wav", song))).StatusCode);
        _server.StopImport();
        var endpoint = await PrepareBatch(id, ("新.wav", song));
        var path = Path.Combine(Root, "新.wav");
        File.WriteAllText(path, "already here");
        Assert.Equal(HttpStatusCode.Conflict, (await _http.PutAsync(endpoint + "/0", new ByteArrayContent(song))).StatusCode);
        Assert.Equal("already here", File.ReadAllText(path));
    }

    [Fact]
    public async Task MissingFolderDoesNotBecomeAnEmptyLibrary()
    {
        await Pair();
        var moved = Path.Combine(_sandbox, "detached");
        Directory.Move(Root, moved);
        Assert.Equal(HttpStatusCode.Conflict, (await _http.GetAsync("/v1/status")).StatusCode);
        Assert.False(_server.Manifest.Complete);
        Assert.Equal(2, _server.Manifest.Files.Count);
        Assert.False(Directory.Exists(Root));
        Directory.Move(moved, Root);
        Assert.True((await _http.GetFromJsonAsync<JsonElement>("/v1/status")).GetProperty("complete").GetBoolean());
    }

    public async Task DisposeAsync()
    {
        _http?.Dispose();
        if (_server is not null) await _server.DisposeAsync();
        Directory.Delete(_sandbox, true);
    }
}
