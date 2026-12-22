using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

namespace APlayer.Library.Tests;

public sealed class DirectoryLeaseTests : TestFolder
{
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
