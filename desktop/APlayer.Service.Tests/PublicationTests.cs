using System.Net;
using System.Net.Http.Json;
using System.Text.Json;

namespace APlayer.Service.Tests;

public sealed partial class ServerTests
{
    private static async Task AssertRecheck(HttpResponseMessage response)
    {
        Assert.Equal(HttpStatusCode.Conflict, response.StatusCode);
        var error = await response.Content.ReadFromJsonAsync<JsonElement>();
        Assert.Equal("check_library_again", error.GetProperty("error").GetString());
    }

    [Fact]
    public async Task AudioAddedUnderAnotherNameDuringUploadPreventsPublication()
    {
        await Restart();
        var (id, _) = await Pair();
        var first = Tone("flac");
        var song = Tone("wav");
        var batch = await PrepareBatch(id, ("first.flac", first), ("album/song.wav", song));
        (await _http.PutAsync(batch + "/0", new ByteArrayContent(first))).EnsureSuccessStatusCode();

        await using var transfer = await Paused("PUT", batch + "/1", song.Length);
        var other = Path.Combine(Root, "2019加油", "copy.wav");
        File.WriteAllBytes(other, song);
        await transfer.WriteAsync(song);
        Assert.StartsWith("HTTP/1.1 409", await Headers(transfer));
        using var body = new StreamReader(transfer);
        Assert.Contains("check_library_again", await body.ReadToEndAsync().WaitAsync(TimeSpan.FromSeconds(8)));
        Assert.Equal(1, _server.Import?.Completed);
        Assert.Equal(first, File.ReadAllBytes(Path.Combine(Root, "first.flac")));
        Assert.Equal(song, File.ReadAllBytes(other));
        Assert.Empty(Directory.GetFiles(Path.Combine(Root, "album")));
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task LyricsCannotAttachToMissingOrReplacedAudioAfterApproval(bool replace)
    {
        var audio = Path.Combine(Root, "song.wav");
        var original = Tone("wav");
        File.WriteAllBytes(audio, original);
        await Restart();
        var (id, _) = await Pair();
        var lyrics = "[00:00.01]测试"u8.ToArray();
        var batch = await PrepareBatch(id, ("song.lrc", lyrics));

        if (replace)
        {
            var changed = (byte[])original.Clone();
            changed[^10] ^= 0x40;
            File.WriteAllBytes(audio, changed);
        }
        else File.Delete(audio);

        await AssertRecheck(await _http.PutAsync(batch + "/0", new ByteArrayContent(lyrics)));
        Assert.False(File.Exists(Path.Combine(Root, "song.lrc")));
        Assert.Empty(Directory.GetFiles(Root, "*.part"));
        Assert.Equal(0, _server.Import?.Completed);
        File.WriteAllBytes(audio, original);
        (await _http.PutAsync(batch + "/0", new ByteArrayContent(lyrics))).EnsureSuccessStatusCode();
        Assert.Equal(lyrics, File.ReadAllBytes(Path.Combine(Root, "song.lrc")));
    }

    [Fact]
    public async Task LyricsCannotAttachToChangedSongReceivedEarlierInSameBatch()
    {
        await Restart();
        var (id, _) = await Pair();
        var song = Tone("wav");
        var lyrics = "[00:00.01]测试"u8.ToArray();
        var batch = await PrepareBatch(id, ("new.wav", song), ("new.lrc", lyrics));
        (await _http.PutAsync(batch + "/0", new ByteArrayContent(song))).EnsureSuccessStatusCode();
        song[^10] ^= 0x40;
        File.WriteAllBytes(Path.Combine(Root, "new.wav"), song);

        await AssertRecheck(await _http.PutAsync(batch + "/1", new ByteArrayContent(lyrics)));
        Assert.Equal(1, _server.Import?.Completed);
        Assert.Equal(song, File.ReadAllBytes(Path.Combine(Root, "new.wav")));
        Assert.False(File.Exists(Path.Combine(Root, "new.lrc")));
    }

    [Fact]
    public async Task IncompleteRecheckBlocksPublicationAfterValidatingUpload()
    {
        await Restart();
        var (id, _) = await Pair();
        var song = Tone("wav");
        var batch = await PrepareBatch(id, ("new.wav", song));
        using var busy = File.Open(Path.Combine(Root, "2019加油", "夜 歌.mp3"), FileMode.Open, FileAccess.Read, FileShare.None);
        var invalid = (byte[])song.Clone();
        invalid[^1] ^= 1;
        Assert.Equal(HttpStatusCode.UnprocessableEntity,
            (await _http.PutAsync(batch + "/0", new ByteArrayContent(invalid))).StatusCode);
        await AssertRecheck(await _http.PutAsync(batch + "/0", new ByteArrayContent(song)));
        Assert.False(File.Exists(Path.Combine(Root, "new.wav")));
        Assert.Empty(Directory.GetFiles(Root, "*.part"));
    }
}
