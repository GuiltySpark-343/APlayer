using System.ComponentModel;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32.SafeHandles;

namespace APlayer.Library;

internal readonly record struct FileStamp(long Length, DateTimeOffset Written, long Changed, long Created,
    uint Volume, ulong FileIndex);

// FileStream(path) follows links. Open the reparse point itself, inspect the opened handle,
// and use that same handle for hashing, parsing and streaming.
internal static class WindowsFiles
{
    private const uint OpenReparsePoint = 0x00200000;
    private const uint BackupSemantics = 0x02000000;
    private const uint Overlapped = 0x40000000;
    private const uint Read = 0x80000000;
    private const uint Write = 0x40000000;
    private const uint Delete = 0x00010000;
    private const uint ReadAttributes = 0x80;
    private const uint ListDirectory = 0x01;

    internal static SafeFileHandle OpenDirectory(string path, bool protectWrites = false)
    {
        // Attributes-only opens do not participate in Windows share checks. Require
        // list access to pin even an empty directory. Deny conflicting write and
        // delete handles while the next component is being resolved.
        var share = protectWrites ? FileShare.Read : FileShare.ReadWrite;
        var handle = Open(path, ReadAttributes | ListDirectory, share, FileMode.Open, BackupSemantics);
        try
        {
            if (!File.GetAttributes(handle).HasFlag(FileAttributes.Directory))
                throw new IOException("Expected a directory.");
            return handle;
        }
        catch
        {
            handle.Dispose();
            throw;
        }
    }

    internal static FileStream OpenRead(string path) =>
        new(Open(path, Read, FileShare.Read, FileMode.Open, Overlapped), FileAccess.Read, 65536, true);

    internal static FileStream CreateTemporary(string path) =>
        new(Open(path, Read | Write | Delete, FileShare.None, FileMode.CreateNew, Overlapped),
            FileAccess.ReadWrite, 65536, true);

    private static SafeFileHandle Open(string path, uint access, FileShare share, FileMode mode, uint flags)
    {
        var handle = CreateFileW(ExtendedPath(path), access, share, 0, mode, flags | OpenReparsePoint, 0);
        try
        {
            if (handle.IsInvalid)
            {
                var error = new Win32Exception(Marshal.GetLastPInvokeError());
                if (error.NativeErrorCode is 2 or 3 && flags == BackupSemantics)
                    throw new DirectoryNotFoundException("Missing library directory.", error);
                throw new IOException("Unable to open a library entry.", error);
            }
            if (File.GetAttributes(handle).HasFlag(FileAttributes.ReparsePoint))
                throw new UnauthorizedAccessException("Reparse points are not allowed.");
            return handle;
        }
        catch
        {
            handle.Dispose();
            throw;
        }
    }

    private static string ExtendedPath(string path) =>
        path.StartsWith(@"\\?\") ? path : path.StartsWith(@"\\") ? @"\\?\UNC\" + path[2..] : @"\\?\" + path;

    internal static string DirectoryId(SafeFileHandle handle)
    {
        // FileIdInfo retains the full 128-bit identifier, including on ReFS.
        if (!GetFileInformationByHandleEx(handle, 18, out FileIdInfo id, Marshal.SizeOf<FileIdInfo>()))
            throw FileError("Unable to identify the library volume and directory.");
        if (id.Low == 0 && id.High == 0) throw new IOException("Missing library directory ID.");
        return $"{id.Volume:X16}:{id.High:X16}{id.Low:X16}";
    }

    internal static FileStamp Stamp(FileStream stream)
    {
        var handle = stream.SafeFileHandle;
        if (!GetFileInformationByHandle(handle, out var info) ||
            !GetFileInformationByHandleEx(handle, 0, out BasicInfo basic, Marshal.SizeOf<BasicInfo>()))
            throw FileError("Unable to inspect a library file.");
        if (info.LinkCount > 1)
            throw new UnauthorizedAccessException("Hard links are not allowed.");
        return new(stream.Length, DateTime.FromFileTimeUtc(basic.Written), basic.Changed, basic.Created,
            info.Volume, ((ulong)info.IndexHigh << 32) | info.IndexLow);
    }

    // FILE_RENAME_INFO with ReplaceIfExists = FALSE. Both promotion and cleanup operate
    // on our open temporary file, without a close/reopen window or a path-based delete.
    internal static async Task PublishAsync(FileStream temp, string target, CancellationToken token)
    {
        var path = ExtendedPath(target);
        var lengthOffset = IntPtr.Size * 2;
        var bytes = Encoding.Unicode.GetByteCount(path);
        var buffer = new byte[lengthOffset + 4 + bytes + 2];
        BitConverter.TryWriteBytes(buffer.AsSpan(lengthOffset), bytes);
        Encoding.Unicode.GetBytes(path, buffer.AsSpan(lengthOffset + 4));
        // A simultaneous scan briefly holds a read lease on the same directory.
        // Retry sharing violations only. A name collision must fail immediately.
        for (int attempt = 0; ; attempt++)
        {
            token.ThrowIfCancellationRequested();
            if (SetFileInformationByHandle(temp.SafeFileHandle, 3, buffer, buffer.Length)) return;
            var error = Marshal.GetLastPInvokeError();
            if (error != 32 || attempt >= 24)
                throw new IOException("Cannot publish the file without overwriting.", new Win32Exception(error));
            await Task.Delay(Math.Min(200, (attempt + 1) * 25), token).ConfigureAwait(false);
        }
    }

    internal static void Discard(FileStream temp)
    {
        // FILE_DISPOSITION_INFO.DeleteFile takes effect on close.
        if (!SetFileInformationByHandle(temp.SafeFileHandle, 4, [1], 1))
            throw FileError("Unable to remove an incomplete upload.");
    }

    private static IOException FileError(string message) =>
        new(message, new Win32Exception(Marshal.GetLastPInvokeError()));

    [StructLayout(LayoutKind.Sequential)]
    private struct FileIdInfo
    {
        public ulong Volume, Low, High;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct BasicInfo
    {
        public long Created, Accessed, Written, Changed;
        public uint Attributes;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct HandleInfo
    {
        public uint Attributes;
        public System.Runtime.InteropServices.ComTypes.FILETIME Created, Accessed, Written;
        public uint Volume, SizeHigh, SizeLow, LinkCount, IndexHigh, IndexLow;
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, ExactSpelling = true, SetLastError = true)]
    private static extern SafeFileHandle CreateFileW(string name, uint access, FileShare share, nint security,
        FileMode disposition, uint flags, nint template);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool GetFileInformationByHandle(SafeFileHandle handle, out HandleInfo info);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool GetFileInformationByHandleEx(SafeFileHandle handle, int type, out BasicInfo info, int length);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool GetFileInformationByHandleEx(SafeFileHandle handle, int type, out FileIdInfo info, int length);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool SetFileInformationByHandle(SafeFileHandle handle, int type, byte[] info, int length);
}
