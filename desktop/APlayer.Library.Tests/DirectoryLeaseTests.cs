using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

namespace APlayer.Library.Tests;

public sealed class DirectoryLeaseTests : TestFolder
{
    [Fact]
    public async Task CatalogBindsOnFirstSuccessfulOpenAndDoesNotPinAnIdleDirectory()
    {
        var library = Path.Combine(Root, "library");
        var catalog = new MusicCatalog(library);
        await Assert.ThrowsAnyAsync<IOException>(() => catalog.ScanAsync());
        var original = Directory.CreateDirectory(library);
        Assert.Empty((await catalog.ScanAsync()).Files);
        var moved = Path.Combine(Root, "original");
        original.MoveTo(moved);
        Save("library/song.wav", Tone());
        await Assert.ThrowsAnyAsync<IOException>(() => catalog.ScanAsync());
        Directory.Move(library, Path.Combine(Root, "other"));
        Directory.Move(moved, library);
        Assert.Empty((await catalog.ScanAsync()).Files);
    }

    [Fact]
    public async Task ValidatedStoreCannotCreateDirectoriesUnderAReplacementRoot()
    {
        var library = Directory.CreateDirectory(Path.Combine(Root, "library")).FullName;
        var store = new IncomingStore(library);
        var bytes = Tone();
        var item = new IncomingFile("album/song.wav", bytes.Length, Hash(bytes));
        store.Validate(item);
        Directory.Move(library, Path.Combine(Root, "original"));
        Directory.CreateDirectory(library);
        await Assert.ThrowsAnyAsync<IOException>(() => store.ReceiveAsync(item, new MemoryStream(bytes)));
        Assert.ThrowsAny<IOException>(() => store.Validate(item));
        Assert.Empty(Directory.EnumerateFileSystemEntries(library));
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public void LeaseRejectsConflictingWriteHandlesOnAnEmptyFolder(bool nested)
    {
        var root = Directory.CreateDirectory(Path.Combine(Root, "library")).FullName;
        var target = nested ? Directory.CreateDirectory(Path.Combine(root, "year")).FullName : root;
        using (var lease = DirectoryLease.Open(root))
        {
            lease.Enter(root, target);
            using var conflict = TryOpenForWriting(target);
            Assert.True(conflict.IsInvalid);
            Assert.Equal(32, Marshal.GetLastPInvokeError()); // ERROR_SHARING_VIOLATION
        }
        using var normal = TryOpenForWriting(target);
        Assert.False(normal.IsInvalid);
        Assert.Empty(Directory.EnumerateFileSystemEntries(target));
    }

    private static SafeFileHandle TryOpenForWriting(string folder) =>
        CreateFileW(folder, 0x40000000, FileShare.ReadWrite | FileShare.Delete, 0,
            FileMode.Open, 0x02000000, 0);

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, ExactSpelling = true, SetLastError = true)]
    private static extern SafeFileHandle CreateFileW(string path, uint access, FileShare share, nint security,
        FileMode mode, uint attributes, nint template);
}
