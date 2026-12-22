using System.Buffers.Binary;

namespace APlayer.Library.Tests;

public sealed class Mp3Tests : TestFolder
{
    // FFmpeg 6.1.1 synthetic 523 Hz, 400 ms, stereo 44.1 kHz, libmp3lame CBR 320k,
    // ID3v2.3. The tag is 104 bytes, and the first 1044-byte frame carries Info.
    private const int TagEnd = 104;
    private const int FirstFrameSize = 1044;
    private static byte[] Legacy() => File.ReadAllBytes(Path.Combine(AppContext.BaseDirectory, "Fixtures", "legacy.mp3"));

    [Theory]
    [InlineData(417)]
    [InlineData(133)]
    [InlineData(6004)]
    [InlineData(1029)]
    public async Task FindsRealFramesAfterUnexpectedId3Padding(int length)
    {
        var original = Legacy();
        var gap = new byte[length];
        if (length == 133) new Random(17).NextBytes(gap);
        if (length == 6004) Array.Fill(gap, (byte)'a');
        if (length == 1029)
        {
            original.AsSpan(TagEnd, length).CopyTo(gap);
            gap[0] = 0;
        }
        byte[] bytes = [.. original[..TagEnd], .. gap, .. original[TagEnd..]];
        Save("legacy.mp3", bytes);
        var catalog = new MusicCatalog(Root);
        var file = Assert.Single((await catalog.ScanAsync()).Files);
        Assert.Equal("mp3", file.Format);
        Assert.Equal("第一首", file.Title);
        Assert.Equal(400, file.DurationMs);
        Assert.Equal(Hash(bytes), file.Sha256);
        await using var data = await catalog.OpenReadAsync(file);
        Assert.Equal(bytes.Length, data.Length);
    }

    [Theory]
    [InlineData(54)]
    [InlineData(316)]
    public async Task InfoLengthMayBeRoundedByLessThanOneFrame(int excess)
    {
        var bytes = Legacy();
        BinaryPrimitives.WriteInt32BigEndian(bytes.AsSpan(152), bytes.Length - TagEnd + excess);
        Save("estimated.mp3", bytes);
        var scan = await new MusicCatalog(Root).ScanAsync();
        Assert.Equal(400, Assert.Single(scan.Files).DurationMs);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task FramesWithoutAnInfoHeaderKeepTheirOwnDuration(bool damagedFirstFrame)
    {
        var bytes = Legacy();
        var audio = bytes[(TagEnd + FirstFrameSize)..];
        // Retain only a broken Info frame before real audio, or omit the tag and Info entirely.
        bytes[TagEnd] = 0;
        Save("raw.mp3", damagedFirstFrame ? [.. bytes[..(TagEnd + 1029)], .. audio] : audio);
        var file = Assert.Single((await new MusicCatalog(Root).ScanAsync()).Files);
        Assert.InRange(file.DurationMs!.Value, 400, 480);
        Assert.Equal(damagedFirstFrame ? "第一首" : null, file.Title);
    }

    [Fact]
    public async Task RejectsTagsWithOneIsolatedFrameExcessiveGapOrLargeLengthDiscrepancy()
    {
        var original = Legacy();
        byte[] fake = [.. original[..TagEnd], .. original[(TagEnd + FirstFrameSize)..(TagEnd + 2 * FirstFrameSize)],
            .. new byte[10000]];
        Save("isolated.mp3", fake);
        Save("gap.mp3", [.. original[..TagEnd], .. new byte[65536], .. original[TagEnd..]]);
        BinaryPrimitives.WriteInt32BigEndian(original.AsSpan(152), original.Length - TagEnd + FirstFrameSize * 2);
        Save("wrong-length.mp3", original);
        var scan = await new MusicCatalog(Root).ScanAsync();
        Assert.Empty(scan.Files);
        Assert.Equal(3, scan.Issues.Count);
        Assert.All(scan.Issues, issue => Assert.Equal("invalid_audio", issue.Code));
    }
}
