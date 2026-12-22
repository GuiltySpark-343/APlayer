using System.Net;
using APlayer.Library;

namespace APlayer.Service;

public sealed record SyncOptions(string LibraryPath, string StateDirectory, IPAddress Address,
    int Port = 47321, bool AllowInitialImport = false, bool Announce = true)
{
    public static string DefaultState => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "APlayer", "LibraryService");

    internal SyncOptions Validate()
    {
        if (Port is < 0 or > 65535) throw new ArgumentOutOfRangeException(nameof(Port));
        if (string.IsNullOrWhiteSpace(LibraryPath) || string.IsNullOrWhiteSpace(StateDirectory))
            throw new ArgumentException("请选择本地音乐文件夹。");

        var root = LocalFolder(LibraryPath);
        var state = LocalFolder(StateDirectory);
        if (!Directory.Exists(root)) throw new DirectoryNotFoundException("音乐文件夹不可用，请检查磁盘。");
        if (Within(root, state) || Within(state, root))
            throw new ArgumentException("服务状态目录与音乐目录必须分开。");

        return this with { LibraryPath = root, StateDirectory = state };
    }

    private static bool Within(string parent, string child)
    {
        var relative = Path.GetRelativePath(parent, child);
        return !Path.IsPathRooted(relative) && relative != ".." &&
               !relative.StartsWith(@"..\", StringComparison.Ordinal);
    }

    private static string LocalFolder(string path)
    {
        var full = Path.TrimEndingDirectorySeparator(Path.GetFullPath(path));
        if (full.StartsWith(@"\\", StringComparison.Ordinal) ||
            Path.GetPathRoot(full) == full || full.AsSpan(2).Contains(':'))
            throw new ArgumentException("请选用本机磁盘上的普通文件夹。");
        for (DirectoryInfo? current = new(full); current != null; current = current.Parent)
        {
            if (current.Name.EndsWith('.') || current.Name.EndsWith(' ') ||
                current.LinkTarget != null ||
                (current.Exists && current.Attributes.HasFlag(FileAttributes.ReparsePoint)))
                throw new ArgumentException("不能使用符号链接、联接点或特殊目录。");
        }
        return full;
    }
}

public sealed record PairChallenge(string Code, DateTimeOffset ExpiresAt);
public sealed record PairedDevice(string Id, string Name, DateTimeOffset PairedAt);
public sealed record PairResponse(string DeviceId, string Token, string LibraryId);
public sealed record ServiceActivity(DateTimeOffset Time, string Text);
public sealed record ImportStatus(string DeviceId, DateTimeOffset ExpiresAt, int Completed, int Total, bool IsReceiving);
public sealed record MergeRequest(string LibraryId, string Version, bool Confirmed, IncomingFile[] Files);
public sealed record ImportReceipt(string Id, DateTimeOffset ExpiresAt, int[] Completed, int Total);
internal sealed record PairRequest(string Name, string Code);
internal sealed record DeviceSession(PairedDevice Device, CancellationToken Revocation);
internal sealed class SyncFault(int status, string code) : Exception(code)
{
    internal int Status { get; } = status;
    internal string Code { get; } = code;
}
