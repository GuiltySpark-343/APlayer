using System.Net;

namespace APlayer.Service.Tests;

public sealed partial class ServerTests
{
    [Theory]
    [InlineData("manifest")]
    [InlineData("download")]
    [InlineData("upload")]
    public async Task RunningServiceRejectsAnotherFolderAtTheSamePath(string operation)
    {
        await Restart();
        var (id, _) = await Pair();
        var song = Tone("wav");
        var batch = await PrepareBatch(id, ("new/song.wav", song));
        var original = Assert.Single(_server.Manifest.Files, f => f.Kind == "audio");
        var download = $"/v1/files/{original.Id}?version={_version}";

        // A byte-identical file with identical timestamps passes normal download checks.
        var saved = Path.Combine(_sandbox, "original");
        Directory.Move(Root, saved);
        var copy = Path.Combine(Root, original.RelativePath);
        Directory.CreateDirectory(Path.GetDirectoryName(copy)!);
        File.Copy(Path.Combine(saved, original.RelativePath), copy);
        File.SetLastWriteTimeUtc(copy, original.LastWriteUtc.UtcDateTime);
        File.WriteAllBytes(Path.Combine(Root, "private.flac"), Tone("flac"));

        using var response = operation switch
        {
            "download" => await _http.GetAsync(download),
            "upload" => await _http.PutAsync(batch + "/0", new ByteArrayContent(song)),
            _ => await _http.GetAsync("/v1/manifest")
        };
        await AssertRecheck(response);
        Assert.False(Directory.Exists(Path.Combine(Root, "new")));
        Assert.DoesNotContain(_server.Manifest.Files, file => file.RelativePath == "private.flac");
        Assert.Equal(0, _server.Import?.Completed);

        Directory.Move(Root, Path.Combine(_sandbox, "replacement"));
        Directory.Move(saved, Root);
        (await _http.GetAsync("/v1/status")).EnsureSuccessStatusCode();
        Assert.Equal(Tone("mp3"), await _http.GetByteArrayAsync(download));
        (await _http.PutAsync(batch + "/0", new ByteArrayContent(song))).EnsureSuccessStatusCode();
        Assert.Equal(song, File.ReadAllBytes(Path.Combine(Root, "new", "song.wav")));
    }

    [Fact]
    public async Task RestartKeepsSeparateIdentitiesAndPairingsForSwappedFolders()
    {
        var (id, token) = await Pair();
        var library = _server.LibraryId;
        var certificate = _server.Fingerprint;

        var saved = Path.Combine(_sandbox, "original");
        Directory.Move(Root, saved);
        Directory.CreateDirectory(Root);
        await Restart(false);
        Assert.NotEqual(library, _server.LibraryId);
        Assert.NotEqual(certificate, _server.Fingerprint);
        Assert.Empty(_server.Devices);
        _http.DefaultRequestHeaders.Authorization = new("Bearer", token);
        Assert.Equal(HttpStatusCode.Unauthorized, (await _http.GetAsync("/v1/manifest")).StatusCode);
        var (_, otherToken) = await Pair("Other");

        // The same physical directory at another path also needs separate consent.
        await using (var moved = await SyncServer.StartAsync(new SyncOptions(saved, State, IPAddress.Loopback, 0)))
        {
            Assert.NotEqual(library, moved.LibraryId);
            Assert.Empty(moved.Devices);
        }

        Directory.Move(Root, Path.Combine(_sandbox, "replacement"));
        Directory.Move(saved, Root);
        await Restart(false);
        Assert.Equal(library, _server.LibraryId);
        Assert.Equal(certificate, _server.Fingerprint);
        Assert.Equal(id, Assert.Single(_server.Devices).Id);
        _http.DefaultRequestHeaders.Authorization = new("Bearer", otherToken);
        Assert.Equal(HttpStatusCode.Unauthorized, (await _http.GetAsync("/v1/manifest")).StatusCode);
        _http.DefaultRequestHeaders.Authorization = new("Bearer", token);
        (await _http.GetAsync("/v1/manifest")).EnsureSuccessStatusCode();
    }
}
