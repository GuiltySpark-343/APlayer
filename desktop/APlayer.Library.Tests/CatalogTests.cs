using System.Diagnostics;

namespace APlayer.Library.Tests;

public sealed class CatalogTests : TestFolder
{
    [Fact]
    public async Task CorrectedTargetCollisionIsReportedWithoutRenamingOrDroppingEitherSong()
    {
        var bytes = Tone("flac");
        var first = Save("A/1.flac", bytes);
        var second = Save("A/1.mp3", bytes);
        Save("A/1.lrc", "[00:00]歌词"u8.ToArray());
        var scan = await new MusicCatalog(Root).ScanAsync();
        Assert.True(scan.Complete);
        Assert.Equal(["A/1.flac", "A/1.lrc", "A/1.mp3"], scan.Files.Select(f => f.RelativePath));
        Assert.NotEqual(scan.Files[0].Id, scan.Files[2].Id);
        Assert.Equal(scan.Files[0].Id, scan.Files[1].AudioId);
        Assert.Equal("A/1.flac", scan.Files[2].TargetPath);
        Assert.Contains(new ScanIssue("A/1.flac", "target_conflict"), scan.Issues);
        Assert.Contains(new ScanIssue("A/1.mp3", "extension_mismatch"), scan.Issues);
        Assert.Equal(bytes, File.ReadAllBytes(first));
        Assert.Equal(bytes, File.ReadAllBytes(second));
    }

    [Fact]
    public async Task DoesNotListFilesThatCannotBeReopenedByTheirRelativeName()
    {
        Save(".wav", Tone());
        Save("   .mp3", Tone("mp3"));
        Save("中文/.开头.wav", Tone());
        var catalog = new MusicCatalog(Root);
        var a = await catalog.ScanAsync();
        var item = Assert.Single(a.Files);
        Assert.Equal("中文/.开头.wav", item.RelativePath);
        await using var opened = await catalog.OpenReadAsync(item);
        Assert.Equal(2, a.Issues.Count);
    }

    [Fact]
    public async Task RenamingAndRemovingAudioUpdatesCachedLyricsPairing()
    {
        var path = Save("a.wav", Tone());
        Save("a.lrc", "内容"u8.ToArray());
        var catalog = new MusicCatalog(Root);
        var a = await catalog.ScanAsync();
        var old = Assert.Single(a.Files, f => f.Kind == "audio");
        File.Move(path, Path.Combine(Root, "b.wav"));
        var b = await catalog.ScanAsync();
        Assert.NotEqual(a.Version, b.Version);
        var renamed = Assert.Single(b.Files);
        Assert.NotEqual(renamed.Id, old.Id);
        Assert.Equal(old.Sha256, renamed.Sha256);
        Assert.Equal("b.wav", renamed.RelativePath);
        Assert.Equal("unmatched_lyrics", Assert.Single(b.Issues).Code);
        await Assert.ThrowsAnyAsync<IOException>(() => catalog.OpenReadAsync(old));
        await Assert.ThrowsAnyAsync<IOException>(() => catalog.OpenReadAsync(renamed with { RelativePath = "../b.wav" }));
        File.Move(Path.Combine(Root, "a.lrc"), Path.Combine(Root, "B.lrc"));
        var c = await catalog.ScanAsync();
        Assert.Equal(renamed.Id, Assert.Single(c.Files, f => f.Kind == "lyrics").AudioId);
    }

    [Fact]
    public async Task ScanReadAndReceiveRefuseJunctionsAndHardLinksOutsideRoot()
    {
        var bytes = Tone();
        var path = Save("library/album/a.wav", bytes);
        var library = Path.Combine(Root, "library");
        var catalog = new MusicCatalog(library);
        var track = Assert.Single((await catalog.ScanAsync()).Files);
        var outside = Path.Combine(Root, "outside");
        Directory.Move(Path.GetDirectoryName(path)!, outside);
        var setup = new ProcessStartInfo("powershell.exe") { UseShellExecute = false, CreateNoWindow = true };
        setup.Environment["APLAYER_TEST_FOLDER"] = Root;
        setup.ArgumentList.Add("-NoProfile");
        setup.ArgumentList.Add("-NonInteractive");
        setup.ArgumentList.Add("-Command");
        setup.ArgumentList.Add("""
            $ErrorActionPreference = 'Stop'
            Set-Location -LiteralPath $env:APLAYER_TEST_FOLDER
            New-Item -ItemType Junction -Path library/album -Target "$env:APLAYER_TEST_FOLDER\outside" | Out-Null
            New-Item -ItemType HardLink -Path library/hard.wav -Target "$env:APLAYER_TEST_FOLDER\outside\a.wav" | Out-Null
            """);
        using var process = Process.Start(setup)!;
        await process.WaitForExitAsync();
        Assert.Equal(0, process.ExitCode);
        var junction = Path.Combine(library, "album");
        try
        {
            var blocked = await catalog.ScanAsync();
            Assert.Empty(blocked.Files);
            Assert.NotEmpty(blocked.Issues);
            await Assert.ThrowsAnyAsync<IOException>(() => catalog.OpenReadAsync(track));
            var item = new IncomingFile("album/other.wav", bytes.Length, Hash(bytes));
            var store = new IncomingStore(library);
            Assert.Throws<UnauthorizedAccessException>(() => store.Validate(item));
            await Assert.ThrowsAsync<UnauthorizedAccessException>(() => store.ReceiveAsync(item, new MemoryStream(bytes)));
            await Assert.ThrowsAnyAsync<IOException>(() => new MusicCatalog(junction).ScanAsync());
            Assert.Single(Directory.EnumerateFiles(outside));
        }
        finally
        {
            Directory.Delete(junction);
        }
    }

    [Theory]
    [InlineData("flac", "audio/flac")]
    [InlineData("mp3", "audio/mpeg")]
    [InlineData("wav", "audio/wav")]
    [InlineData("ogg", "audio/ogg")]
    [InlineData("opus", "audio/ogg")]
    [InlineData("m4a", "audio/mp4")]
    public async Task WrongSuffixDoesNotControlFormatOrAlterOriginal(string format, string mime)
    {
        var bytes = Tone(format);
        var source = format == "mp3" ? "音频/1.live.flac" : "音频/1.live.mp3";
        var path = Save(source, bytes);
        var manifest = await new MusicCatalog(Root).ScanAsync();
        Assert.True(manifest.Complete);
        var file = Assert.Single(manifest.Files);
        Assert.Equal(source, file.RelativePath);
        Assert.Equal("音频/1.live." + format, file.TargetPath);
        Assert.Equal(format, file.Format);
        Assert.Equal(mime, file.ContentType);
        Assert.Equal(bytes.Length, file.Size);
        Assert.InRange(file.DurationMs!.Value, 390, 540);
        if (format == "mp3") Assert.Equal(400, file.DurationMs);
        Assert.Equal("小星星", file.Title);
        Assert.Equal("测试", file.Artist);
        Assert.Equal("音阶", file.Album);
        Assert.Equal(new ScanIssue(source, "extension_mismatch"), Assert.Single(manifest.Issues));
        Assert.Equal(Path.GetFullPath(path), Assert.Single(Directory.GetFiles(Root, "*", SearchOption.AllDirectories)));
        Assert.Equal(bytes, File.ReadAllBytes(path));
    }

    [Fact]
    public async Task SkipsBadFilesUnrelatedAssetsAndOrphanLyricsWithoutFailingScan()
    {
        Save("bad.mp3", "ID3junk"u8.ToArray());
        Save("bad.flac", "fLaC"u8.ToArray());
        Save("bad.wav", []);
        Save("qq.MFLAC", Tone("flac"));
        Save("good.FLAC", Tone("flac"));
        Save("good.m3u8", "playlist"u8.ToArray());
        Save("cover.jpg", Tone("wav"));
        Save("elsewhere/good.lrc", "[00:00]1"u8.ToArray());
        var a = await new MusicCatalog(Root).ScanAsync();
        Assert.True(a.Complete);
        Assert.Equal("good.FLAC", Assert.Single(a.Files).TargetPath);
        Assert.Equal([
            new ScanIssue("bad.flac", "invalid_audio"),
            new ScanIssue("bad.mp3", "invalid_audio"),
            new ScanIssue("bad.wav", "invalid_audio"),
            new ScanIssue("elsewhere/good.lrc", "unmatched_lyrics"),
            new ScanIssue("qq.MFLAC", "unsupported_audio")
        ], a.Issues);
    }

    [Fact]
    public async Task IdenticalContentKeepsDistinctStableIdsAndOrdinalPaths()
    {
        var bytes = Tone();
        Save("z/a.wav", bytes);
        Save("A/z.wav", bytes);
        Save("A/z.lrc", "[00:00.00]词"u8.ToArray());
        Save("a.wav", bytes);
        var catalog = new MusicCatalog(Root);
        var scans = await Task.WhenAll(Enumerable.Range(0, 5).Select(_ => catalog.ScanAsync()));
        Assert.Equal(["A/z.lrc", "A/z.wav", "a.wav", "z/a.wav"], scans[0].Files.Select(x => x.RelativePath));
        Assert.Equal(4, scans[0].Files.Select(x => x.Id).Distinct().Count());
        Assert.Equal(scans[0].Files[1].Id, scans[0].Files[0].AudioId);
        foreach (var scan in scans.Append(await new MusicCatalog(Root).ScanAsync()))
            Assert.Equal(scans[0].Files, scan.Files);
    }

    [Fact]
    public async Task EqualSizeAndRestoredWriteTimeDoesNotHideContentChange()
    {
        var bytes = Tone();
        var path = Save("sample.wav", bytes);
        var time = File.GetLastWriteTimeUtc(path);
        var catalog = new MusicCatalog(Root);
        var before = await catalog.ScanAsync();
        bytes[^10] ^= 0x40;
        File.WriteAllBytes(path, bytes);
        File.SetLastWriteTimeUtc(path, time);
        await Assert.ThrowsAsync<IOException>(() => catalog.OpenReadAsync(Assert.Single(before.Files)));
        var after = await catalog.ScanAsync();
        Assert.NotEqual(before.Version, after.Version);
        Assert.Equal(Hash(bytes), Assert.Single(after.Files).Sha256);
    }

    [Fact]
    public async Task OpenedFileCannotBeModifiedAndForgedDigestIsRefused()
    {
        var path = Save("lock.wav", Tone());
        var catalog = new MusicCatalog(Root);
        var item = Assert.Single((await catalog.ScanAsync()).Files);
        await Assert.ThrowsAsync<IOException>(() => catalog.OpenReadAsync(item with { Sha256 = new string('0', 64) }));
        await using (var opened = await catalog.OpenReadAsync(item))
        {
            Assert.True(opened.CanSeek);
            Assert.Equal(0, opened.Position);
            Assert.False(opened.CanWrite);
            Assert.Throws<IOException>(() => File.WriteAllBytes(path, []));
            Assert.Throws<IOException>(() => File.Delete(path));
        }
        File.Delete(path);
        await Assert.ThrowsAnyAsync<IOException>(() => catalog.OpenReadAsync(item));
    }

    [Fact]
    public async Task EmptyDirectoryIsCompleteButMissingAndLockedFilesCannotMasqueradeAsEmpty()
    {
        var catalog = new MusicCatalog(Root);
        var empty = await catalog.ScanAsync();
        Assert.True(empty.Complete);
        Assert.Empty(empty.Files);
        var path = Save("busy.mp3", Tone("mp3"));
        using (File.Open(path, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
            Assert.False((await catalog.ScanAsync()).Complete);
        Assert.Single((await catalog.ScanAsync()).Files);
        var missing = new MusicCatalog(Path.Combine(Root, "missing"));
        await Assert.ThrowsAnyAsync<IOException>(() => missing.ScanAsync());
        Assert.False(Directory.Exists(Path.Combine(Root, "missing")));
    }

    [Fact]
    public async Task CancelledScanAndReadCanBeRetried()
    {
        Save("a.wav", Tone());
        var catalog = new MusicCatalog(Root);
        var token = new CancellationToken(canceled: true);
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => catalog.ScanAsync(token));
        var item = Assert.Single((await catalog.ScanAsync()).Files);
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => catalog.OpenReadAsync(item, token));
        await using var stream = await catalog.OpenReadAsync(item);
        Assert.True(stream.CanRead);
    }

    [Fact]
    public async Task ScanPairsSmallAudioAndLyricsInNestedChineseFolder()
    {
        var bytes = Tone("flac");
        Save("专辑/小星星.flac", bytes);
        Save("专辑/小星星.LRC", "[00:00.30]星星"u8.ToArray());
        var catalog = new MusicCatalog(Root);
        var a = await catalog.ScanAsync();
        Assert.True(a.Complete);
        Assert.Equal(a.Version, (await catalog.ScanAsync()).Version);
        var audio = Assert.Single(a.Files, x => x.Kind == "audio");
        Assert.Equal(audio.Id, Assert.Single(a.Files, x => x.Kind == "lyrics").AudioId);
        Assert.Equal("专辑/小星星.flac", audio.RelativePath);
        Assert.Equal(Hash(bytes), audio.Sha256);
        await using var opened = await catalog.OpenReadAsync(audio);
        var copy = new MemoryStream();
        await opened.CopyToAsync(copy);
        Assert.Equal(bytes, copy.ToArray());
    }
}
