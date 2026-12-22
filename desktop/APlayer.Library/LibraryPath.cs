using Microsoft.Win32.SafeHandles;

namespace APlayer.Library;

internal static class LibraryPath
{
    private static readonly char[] Invalid = Path.GetInvalidFileNameChars();

    internal static string Root(string root)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(root);
        return Path.TrimEndingDirectorySeparator(Path.GetFullPath(root));
    }

    internal static string Resolve(string root, string relative)
    {
        ArgumentException.ThrowIfNullOrWhiteSpace(relative);
        // Only '/' is a protocol separator. A backslash is an invalid file name character on Windows.
        if (relative.Length + root.Length + 2 >= 32767 ||
            relative.Split('/').Any(component => !IsValidComponent(component)) ||
            string.IsNullOrWhiteSpace(Path.GetFileNameWithoutExtension(relative)))
            throw new ArgumentException("Invalid relative file name.", nameof(relative));
        return Path.GetFullPath(relative, root);
    }

    internal static bool IsValidComponent(string name)
    {
        if (name.Length is 0 or > 255 || name[^1] is ' ' or '.' || name.IndexOfAny(Invalid) >= 0)
            return false;
        for (var i = 0; i < name.Length; i++)
        {
            if (!char.IsSurrogate(name[i])) continue;
            if (!char.IsSurrogatePair(name, i)) return false;
            i++;
        }

        // Windows recognizes devices even with a suffix or a superscript port number.
        var stem = name.Split('.', 2)[0].TrimEnd(' ').ToUpperInvariant();
        return stem is not ("NUL" or "CON" or "PRN" or "AUX" or "CONIN$" or "CONOUT$") &&
            !(stem.Length == 4 && stem[..3] is "COM" or "LPT" && "0123456789¹²³".Contains(stem[3]));
    }
}

// Bind on the first successful open. Scans, downloads and uploads share the
// binding but keep no directory handles open between operations.
internal sealed class LibraryRoot(string root)
{
    internal string Path { get; } = LibraryPath.Root(root);
    private string? identity;

    internal DirectoryLease Open(bool protectRoot = true)
    {
        var lease = DirectoryLease.Open(Path, protectRoot);
        var expected = Interlocked.CompareExchange(ref identity, lease.RootId, null);
        if (expected == null || expected == lease.RootId) return lease;
        lease.Dispose();
        throw new DirectoryNotFoundException("The selected library has been replaced.");
    }
}

// Keep every ancestor open without delete sharing so a validated directory cannot be
// renamed and replaced by a junction while a file beneath it is being used.
internal sealed class DirectoryLease : IDisposable
{
    private readonly Stack<SafeFileHandle> handles = [];
    private SafeFileHandle? guard;
    internal string RootId { get; private set; } = null!;

    internal static DirectoryLease Open(string root, bool protectRoot = true)
    {
        var lease = new DirectoryLease();
        try
        {
            var ancestors = new Stack<string>();
            for (var dir = new DirectoryInfo(root); dir != null; dir = dir.Parent)
                ancestors.Push(dir.FullName);
            foreach (var path in ancestors)
                lease.handles.Push(WindowsFiles.OpenDirectory(path));
            if (protectRoot) lease.Guard(root);
            lease.RootId = WindowsFiles.DirectoryId(lease.handles.Peek());
            return lease;
        }
        catch
        {
            lease.Dispose();
            throw;
        }
    }

    // Only the leaf needs a write exclusion. Its pinned handle keeps every
    // ancestor nonempty and the other handles continue to prevent renames.
    private void Guard(string path)
    {
        var next = WindowsFiles.OpenDirectory(path, protectWrites: true);
        guard?.Dispose();
        guard = next;
    }

    internal void ReleaseWriteGuard()
    {
        guard?.Dispose();
        guard = null;
    }

    internal bool Enter(string root, string directory, bool create = false, bool allowMissing = false)
    {
        if (directory == root) return true;
        var path = root;
        foreach (var part in Path.GetRelativePath(root, directory).Split(Path.DirectorySeparatorChar))
        {
            if (!LibraryPath.IsValidComponent(part))
                throw new UnauthorizedAccessException("Invalid directory component.");
            path = Path.Combine(path, part);
            try
            {
                handles.Push(WindowsFiles.OpenDirectory(path));
            }
            catch (DirectoryNotFoundException) when (create || allowMissing)
            {
                if (!create) return false;
                Directory.CreateDirectory(path);
                handles.Push(WindowsFiles.OpenDirectory(path));
            }
            Guard(path);
        }
        return true;
    }

    public void Dispose()
    {
        ReleaseWriteGuard();
        while (handles.TryPop(out var handle)) handle.Dispose();
    }
}
