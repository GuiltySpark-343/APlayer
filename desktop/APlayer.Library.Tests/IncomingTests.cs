using System.Text;

namespace APlayer.Library.Tests;

public sealed class IncomingTests : TestFolder
{
    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public void EmptyLeasedDirectoryCannotBeReplacedBeforeAnyChildExists(bool nested)
    {
        var library = Directory.CreateDirectory(Path.Combine(Root, "library")).FullName;
        var empty = nested ? Directory.CreateDirectory(Path.Combine(library, "album")).FullName : library;
        var moved = Path.Combine(Root, "moved");
        using (var lease = DirectoryLease.Open(library))
        {
            if (nested) lease.Enter(library, empty);
            Assert.Empty(Directory.EnumerateFileSystemEntries(empty));
            Assert.ThrowsAny<IOException>(() => Directory.Move(empty, moved));
            Assert.True(Directory.Exists(empty));
            // Independent operations in a common parent must continue to work.
            var sibling = Directory.CreateDirectory(Path.Combine(Root, "other")).FullName;
            Directory.Move(sibling, Path.Combine(Root, "renamed"));
        }
        Directory.Move(empty, moved);
        Assert.True(Directory.Exists(moved));
    }

    [Theory]
    [InlineData("flac", 0)]
    [InlineData("flac", 256)]
    [InlineData("m4a", 0)]
    public async Task MetadataWithoutMediaPayloadCannotBeReceivedOrPublished(string format, int padding)
    {
        var original = Tone(format);
        // This fixture's FLAC metadata ends at 0x2094. The M4A mdat occupies
        // bytes [36, 2824), before the moov atom that contains the album tags.
        byte[] metadata = format == "flac" ? [.. original[..0x2094], .. new byte[padding]] :
            [.. original[..36], 0, 0, 0, 8, .. "mdat"u8.ToArray(), .. original[2824..]];
        var relativePath = "empty." + format;
        var store = new IncomingStore(Root);
        await Assert.ThrowsAsync<InvalidDataException>(() =>
            store.ReceiveAsync(Item(relativePath, metadata), new MemoryStream(metadata)));
        Assert.Empty(Directory.GetFiles(Root));
        Save(relativePath, metadata);
        var manifest = await new MusicCatalog(Root).ScanAsync();
        Assert.Empty(manifest.Files);
        Assert.Equal(new ScanIssue(relativePath, "invalid_audio"), Assert.Single(manifest.Issues));
    }

    [Fact]
    public async Task UploadPinsAncestorsUntilCancellationAndCleanup()
    {
        var store = new IncomingStore(Root);
        var bytes = Tone();
        var item = Item("album/set/tone.wav", bytes);
        using var cancellation = new CancellationTokenSource();
        using var input = new PausedStream(bytes);
        var task = store.ReceiveAsync(item, input, cancellation.Token);
        try
        {
            await input.Paused.Task.WaitAsync(TimeSpan.FromSeconds(5));
            var parent = Path.Combine(Root, "album");
            Assert.ThrowsAny<IOException>(() => Directory.Move(parent, Path.Combine(Root, "moved")));
            Assert.ThrowsAny<IOException>(() => Directory.Move(Path.Combine(parent, "set"), Path.Combine(Root, "alt")));
        }
        finally
        {
            cancellation.Cancel();
            await Assert.ThrowsAnyAsync<OperationCanceledException>(() => task);
        }
        Assert.Empty(Directory.GetFiles(Root, "*", SearchOption.AllDirectories));
    }

    [Fact]
    public async Task AcceptsTextLyricsInChineseEncodingsAndRejectsWhitespaceOrBrokenText()
    {
        var store = new IncomingStore(Root);
        var words = "未加时间戳的歌词\r\n第二行";
        var encodings = new[] { Encoding.UTF8, Encoding.Unicode, Encoding.BigEndianUnicode,
            CodePagesEncodingProvider.Instance.GetEncoding(54936)! };
        foreach (var encoding in encodings)
        {
            var path = encoding.WebName + ".lrc";
            byte[] bytes = [.. encoding.GetPreamble(), .. encoding.GetBytes(words)];
            await store.ReceiveAsync(Item(path, bytes), new MemoryStream(bytes));
            Assert.Equal(bytes, File.ReadAllBytes(Path.Combine(Root, path)));
        }
        foreach (var bad in new byte[][] { "   \r\n\t"u8.ToArray(), [0xff, 0xfe, 0x31], [0, 1, 4], [0xff] })
            await Assert.ThrowsAsync<InvalidDataException>(() =>
                store.ReceiveAsync(Item("bad.lrc", bad), new MemoryStream(bad)));
    }

    [Theory]
    [InlineData("mp3")]
    [InlineData("flac")]
    [InlineData("ogg")]
    [InlineData("wav")]
    [InlineData("opus")]
    [InlineData("m4a")]
    public async Task TruncatedContainerWithMatchingDigestIsNotPublished(string format)
    {
        var bytes = Tone(format);
        var cut = bytes[..(bytes.Length / 2)];
        var store = new IncomingStore(Root);
        await Assert.ThrowsAsync<InvalidDataException>(() =>
            store.ReceiveAsync(Item("partial." + format, cut), new MemoryStream(cut)));
        Assert.Empty(Directory.GetFiles(Root));
        await store.ReceiveAsync(Item("whole." + format, bytes), new MemoryStream(bytes));
        Assert.Equal(bytes, File.ReadAllBytes(Assert.Single(Directory.GetFiles(Root))));
    }

    private static IncomingFile Item(string path, byte[] bytes) => new(path, bytes.Length, Hash(bytes));

    [Theory]
    [InlineData("")]
    [InlineData("../x.wav")]
    [InlineData("./x.wav")]
    [InlineData("a/../x.wav")]
    [InlineData("a//x.wav")]
    [InlineData("/x.wav")]
    [InlineData(@"a\..\x.wav")]
    [InlineData(@"\\server\share\x.wav")]
    [InlineData("C:/dir/x.wav")]
    [InlineData("C:x.wav")]
    [InlineData("01.mp3:secret.wav")]
    [InlineData("con.wav")]
    [InlineData("cOn .wav")]
    [InlineData("nul.mp3.wav")]
    [InlineData("aux/x.wav")]
    [InlineData("dir/COM1.wav")]
    [InlineData("LPT³.wav")]
    [InlineData("a./x.wav")]
    [InlineData("a /x.wav")]
    [InlineData("dir/x.wav ")]
    [InlineData("dir/?.wav")]
    [InlineData("dir/<.wav")]
    [InlineData("dir/\0.wav")]
    [InlineData("dir/|.wav")]
    [InlineData("dir/x.wav/")]
    [InlineData(".wav")]
    [InlineData("dir/stuff.txt")]
    [InlineData("dir/stuff.mflac")]
    public async Task UntrustedNamesAndUnsupportedTypesCannotCreateFiles(string path)
    {
        var store = new IncomingStore(Root);
        var bytes = Tone();
        var item = Item(path, bytes);
        Assert.ThrowsAny<ArgumentException>(() => store.Validate(item));
        await Assert.ThrowsAnyAsync<ArgumentException>(() => store.ReceiveAsync(item, new MemoryStream(bytes)));
        Assert.Empty(Directory.EnumerateFileSystemEntries(Root));
    }

    [Fact]
    public void BadLengthsOrDigestsAreRejectedBeforeCreatingAnything()
    {
        var store = new IncomingStore(Root);
        var ok = Item("a/x.wav", Tone());
        store.Validate(ok with { Size = 4L << 30 });
        store.Validate(ok with { RelativePath = "a.lrc", Size = 4L << 20 });
        Assert.ThrowsAny<ArgumentException>(() => store.Validate(ok with { Size = 0 }));
        Assert.ThrowsAny<ArgumentException>(() => store.Validate(ok with { Size = -1 }));
        Assert.ThrowsAny<ArgumentException>(() => store.Validate(ok with { Size = (4L << 30) + 1 }));
        Assert.ThrowsAny<ArgumentException>(() => store.Validate(ok with { RelativePath = "a.lrc", Size = (4L << 20) + 1 }));
        Assert.ThrowsAny<ArgumentException>(() => store.Validate(ok with { Sha256 = "f" }));
        Assert.ThrowsAny<ArgumentException>(() => store.Validate(ok with { Sha256 = new string('g', 64) }));
        Assert.ThrowsAny<ArgumentException>(() => store.Validate(ok with { RelativePath = new string('a', 252) + ".wav" }));
        Assert.ThrowsAny<ArgumentException>(() => store.Validate(ok with { RelativePath = "bad\ud800.wav" }));
        Assert.Empty(Directory.EnumerateFileSystemEntries(Root));
    }

    [Fact]
    public async Task RootMustAlreadyExistAndValidateNeverCreatesParents()
    {
        var store = new IncomingStore(Path.Combine(Root, "absent"));
        var bytes = Tone();
        var item = Item("a/w.wav", bytes);
        Assert.ThrowsAny<IOException>(() => store.Validate(item));
        await Assert.ThrowsAnyAsync<IOException>(() => store.ReceiveAsync(item, new MemoryStream(bytes)));
        Assert.Empty(Directory.EnumerateFileSystemEntries(Root));
    }

    [Fact]
    public async Task RejectsShortLongCorruptMismatchedOrBinaryDataAndSupportsRetry()
    {
        var bytes = Tone();
        var store = new IncomingStore(Root);
        var ok = Item("sample.wav", bytes);
        var unrelated = Save("keep.part", [42]);
        async Task Reject(IncomingFile item, byte[] input)
        {
            await Assert.ThrowsAsync<InvalidDataException>(() => store.ReceiveAsync(item, new MemoryStream(input)));
            Assert.Equal([unrelated], Directory.GetFiles(Root));
        }
        await Reject(ok, bytes[..^1]);
        await Reject(ok, [.. bytes, 0]);
        await Reject(ok with { Sha256 = new string('0', 64) }, bytes);
        await Reject(Item("sample.wav", [1, 2, 3]), [1, 2, 3]);
        await Reject(Item("sample.mp3", bytes), bytes);
        await Reject(Item("sample.lrc", bytes), bytes);
        await store.ReceiveAsync(ok, new MemoryStream(bytes));
        var words = "[00:00.00]中文歌词"u8.ToArray();
        await store.ReceiveAsync(Item("sample.lrc", words), new MemoryStream(words));
        Assert.Equal([42], File.ReadAllBytes(unrelated));
        Assert.Equal(words, File.ReadAllBytes(Path.Combine(Root, "sample.lrc")));
        Assert.Equal(2, (await new MusicCatalog(Root).ScanAsync()).Files.Count);
    }

    [Fact]
    public async Task CancellationWhileReceivingLeavesNoPartialOrPublishedFiles()
    {
        var store = new IncomingStore(Root);
        var bytes = Tone();
        var item = Item("star.wav", bytes);
        using var cancellation = new CancellationTokenSource();
        using var input = new PausedStream(bytes);
        var receiving = store.ReceiveAsync(item, input, cancellation.Token);
        try
        {
            await input.Paused.Task.WaitAsync(TimeSpan.FromSeconds(5));
            var scan = await new MusicCatalog(Root).ScanAsync();
            Assert.Empty(scan.Files);
            Assert.Empty(scan.Issues);
            Assert.False(File.Exists(Path.Combine(Root, item.RelativePath)));
        }
        finally
        {
            cancellation.Cancel();
            await Assert.ThrowsAnyAsync<OperationCanceledException>(() => receiving);
        }
        Assert.Empty(Directory.EnumerateFileSystemEntries(Root));
        await store.ReceiveAsync(item, new MemoryStream(bytes));
        Assert.Equal(bytes, File.ReadAllBytes(Path.Combine(Root, item.RelativePath)));
    }

    [Fact]
    public async Task PublicationWaitsForAnOverlappingScanToReleaseTheFolder()
    {
        var data = Tone();
        var store = new IncomingStore(Root);
        using var paused = new PausedStream(data);
        var receive = store.ReceiveAsync(Item("scan.wav", data), paused);
        await paused.Paused.Task.WaitAsync(TimeSpan.FromSeconds(5));
        using (var scan = DirectoryLease.Open(Root))
        {
            paused.Resume.SetResult();
            await Task.Delay(100);
            Assert.False(receive.IsFaulted, receive.Exception?.GetBaseException().Message);
        }
        await receive.WaitAsync(TimeSpan.FromSeconds(5));
        Assert.Equal(data, File.ReadAllBytes(Path.Combine(Root, "scan.wav")));
    }

    [Fact]
    public async Task ConcurrentSenderCannotReplaceFirstPublishedCopy()
    {
        var bytes = Tone();
        var other = (byte[])bytes.Clone();
        other[^1] ^= 42;
        var item = Item("一首歌.wav", bytes);
        using var input = new PausedStream(bytes);
        var first = new IncomingStore(Root).ReceiveAsync(item, input);
        try
        {
            await input.Paused.Task.WaitAsync(TimeSpan.FromSeconds(5));
            await new IncomingStore(Root).ReceiveAsync(Item(item.RelativePath, other), new MemoryStream(other));
        }
        finally
        {
            input.Resume.SetResult();
            await Assert.ThrowsAsync<IOException>(() => first);
        }
        var path = Assert.Single(Directory.GetFiles(Root));
        Assert.Equal(other, File.ReadAllBytes(path));
        Assert.Throws<IOException>(() => new IncomingStore(Root).Validate(item));
    }

    private sealed class PausedStream(byte[] bytes) : MemoryStream(bytes)
    {
        internal readonly TaskCompletionSource Paused = new(TaskCreationOptions.RunContinuationsAsynchronously);
        internal readonly TaskCompletionSource Resume = new(TaskCreationOptions.RunContinuationsAsynchronously);

        public override async ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken cancellationToken = default)
        {
            if (Position != 0)
            {
                Paused.TrySetResult();
                await Resume.Task.WaitAsync(cancellationToken);
            }
            return await base.ReadAsync(buffer[..Math.Min(2048, buffer.Length)], cancellationToken);
        }
    }

    [Fact]
    public async Task ValidateLeavesFolderUntouchedAndReceiveNeverOverwrites()
    {
        var store = new IncomingStore(Root);
        var bytes = Tone();
        var item = new IncomingFile("专辑/星星.wav", bytes.Length, Hash(bytes));
        store.Validate(item);
        Assert.Empty(Directory.EnumerateFileSystemEntries(Root));
        await store.ReceiveAsync(item, new MemoryStream(bytes));
        var existing = Path.Combine(Root, item.RelativePath);
        Assert.Equal(bytes, File.ReadAllBytes(existing));
        await Assert.ThrowsAsync<IOException>(() => store.ReceiveAsync(item, new MemoryStream(bytes)));
        Assert.Equal(bytes, File.ReadAllBytes(existing));
    }
}
