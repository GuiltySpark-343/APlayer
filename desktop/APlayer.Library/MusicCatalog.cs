using System.Security.Cryptography;
using System.Text;

namespace APlayer.Library;

public sealed class MusicCatalog(string root)
{
    private readonly string directory = LibraryPath.Root(root);
    private readonly SemaphoreSlim scanLock = new(1);
    private Dictionary<string, Entry> cache = new(StringComparer.Ordinal);

    private sealed record Entry(FileStamp Stamp, LibraryItem? File, string? Issue);

    public async Task<LibraryManifest> ScanAsync(CancellationToken cancellationToken = default)
    {
        await scanLock.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            return await Task.Run(() => ScanCoreAsync(cancellationToken), cancellationToken).ConfigureAwait(false);
        }
        catch (UnauthorizedAccessException error)
        {
            throw new IOException("Cannot open the library root.", error);
        }
        finally
        {
            scanLock.Release();
        }
    }

    private async Task<LibraryManifest> ScanCoreAsync(CancellationToken token)
    {
        var next = new Dictionary<string, Entry>(StringComparer.Ordinal);
        var issues = new List<ScanIssue>();
        var pending = new Stack<string>();
        pending.Push(directory);
        var complete = true;
        using var rootLease = DirectoryLease.Open(directory, protectRoot: false);
        while (pending.TryPop(out var folder))
        {
            token.ThrowIfCancellationRequested();
            using var lease = DirectoryLease.Open(directory);
            try
            {
                lease.Enter(directory, folder);
                foreach (var node in new DirectoryInfo(folder).EnumerateFileSystemInfos())
                {
                    token.ThrowIfCancellationRequested();
                    var relative = Relative(node.FullName);
                    if (node.Attributes.HasFlag(FileAttributes.ReparsePoint) ||
                        !LibraryPath.IsValidComponent(node.Name))
                    {
                        issues.Add(new(relative, "unsafe_path"));
                        complete = false;
                        continue;
                    }
                    if (node is DirectoryInfo)
                    {
                        pending.Push(node.FullName);
                        continue;
                    }
                    var extension = node.Extension.ToLowerInvariant();
                    if (AudioProbe.Unsupported(extension))
                        issues.Add(new(relative, "unsupported_audio"));
                    if (!AudioProbe.Supported(extension)) continue;
                    if (string.IsNullOrWhiteSpace(Path.GetFileNameWithoutExtension(node.Name)))
                    {
                        issues.Add(new(relative, "unsafe_path"));
                        continue;
                    }
                    try
                    {
                        var entry = await InspectAsync(node.FullName, relative, extension, token);
                        next.Add(relative, entry);
                        if (entry.Issue != null) issues.Add(new(relative, entry.Issue));
                    }
                    catch (Exception error) when (error is IOException or UnauthorizedAccessException)
                    {
                        issues.Add(new(relative, error is UnauthorizedAccessException ? "unsafe_path" : "read_error"));
                        complete = false;
                    }
                }
            }
            catch (Exception error) when (error is IOException or UnauthorizedAccessException)
            {
                issues.Add(new(Relative(folder), "directory_error"));
                complete = false;
            }
        }

        var candidates = next.Values.Select(x => x.File).OfType<LibraryItem>()
            .OrderBy(x => x.RelativePath, StringComparer.Ordinal).ToArray();
        foreach (var group in candidates.GroupBy(item => item.TargetPath, StringComparer.OrdinalIgnoreCase))
        {
            if (group.Count() > 1) issues.Add(new(group.Key, "target_conflict"));
        }
        var audio = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var item in candidates.Where(x => x.Kind == "audio"))
            audio.TryAdd(Stem(item.RelativePath), item.Id);
        var files = new List<LibraryItem>(candidates.Length);
        foreach (var item in candidates)
        {
            if (item.Kind == "audio") files.Add(item);
            else if (audio.TryGetValue(Stem(item.RelativePath), out var id)) files.Add(item with { AudioId = id });
            else issues.Add(new(item.RelativePath, "unmatched_lyrics"));
        }
        issues.Sort((a, b) =>
        {
            var order = StringComparer.Ordinal.Compare(a.RelativePath, b.RelativePath);
            return order != 0 ? order : StringComparer.Ordinal.Compare(a.Code, b.Code);
        });
        token.ThrowIfCancellationRequested();
        var version = Version(complete, files, issues);
        cache = next;
        return new(version, DateTimeOffset.UtcNow, complete, files.AsReadOnly(), issues.AsReadOnly());
    }

    private string Relative(string path) => Path.GetRelativePath(directory, path).Replace('\\', '/');
    private static string Stem(string relative) => relative[..relative.LastIndexOf('.')];

    private async Task<Entry> InspectAsync(string path, string relative, string extension, CancellationToken token)
    {
        await using var stream = WindowsFiles.OpenRead(path);
        var stamp = WindowsFiles.Stamp(stream);
        // ChangeTime catches in-place edits with a restored LastWriteTime. Do not reuse a
        // cached result on a file system that cannot provide a change timestamp.
        if (stamp.Changed != 0 && cache.TryGetValue(relative, out var old) && old.Stamp == stamp)
            return old;
        var lyrics = extension == ".lrc";
        var info = lyrics
            ? AudioProbe.IsLyrics(stream) ? new AudioInfo("lrc", "text/plain", null, null, null, null) : null
            : AudioProbe.Read(stream);
        if (info == null) return new(stamp, null, lyrics ? "invalid_lyrics" : "invalid_audio");
        var digest = await DigestAsync(stream, token);
        var mismatch = extension[1..] != info.Format;
        var file = new LibraryItem(Id(relative), relative, mismatch ? Stem(relative) + "." + info.Format : relative,
            lyrics ? "lyrics" : "audio", info.Format, info.ContentType, stamp.Length, digest, stamp.Written,
            info.Title, info.Artist, info.Album, info.DurationMs, null);
        return new(stamp, file, mismatch ? "extension_mismatch" : null);
    }

    public async Task<Stream> OpenReadAsync(LibraryItem item, CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();
        ArgumentNullException.ThrowIfNull(item);
        try
        {
            var path = LibraryPath.Resolve(directory, item.RelativePath);
            if (item.Id != Id(item.RelativePath) || !AudioProbe.Supported(Path.GetExtension(path).ToLowerInvariant()))
                throw new IOException("Invalid library identity.");
            using var lease = DirectoryLease.Open(directory);
            lease.Enter(directory, Path.GetDirectoryName(path)!);
            var stream = WindowsFiles.OpenRead(path);
            try
            {
                var stamp = WindowsFiles.Stamp(stream);
                if (stamp.Length != item.Size || stamp.Written != item.LastWriteUtc ||
                    await DigestAsync(stream, cancellationToken).ConfigureAwait(false) != item.Sha256)
                    throw new IOException("The file changed after the scan.");
                stream.Position = 0;
                return stream;
            }
            catch
            {
                await stream.DisposeAsync().ConfigureAwait(false);
                throw;
            }
        }
        catch (Exception error) when (error is ArgumentException or UnauthorizedAccessException)
        {
            throw new IOException("Unsafe library path.", error);
        }
    }

    private static async Task<string> DigestAsync(Stream stream, CancellationToken token)
    {
        stream.Position = 0;
        return Convert.ToHexStringLower(await SHA256.HashDataAsync(stream, token).ConfigureAwait(false));
    }

    private static string Id(string relative) => Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(relative)));

    private static string Version(bool complete, List<LibraryItem> files, List<ScanIssue> issues)
    {
        using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        hash.AppendData(complete ? "complete"u8 : "partial"u8);
        foreach (var item in files)
            hash.AppendData(Encoding.UTF8.GetBytes($"{item.Id}:{item.Sha256}:{item.LastWriteUtc.UtcTicks}:{item.AudioId}\n"));
        foreach (var issue in issues)
            hash.AppendData(Encoding.UTF8.GetBytes($"{issue.RelativePath}:{issue.Code}\n"));
        return Convert.ToHexStringLower(hash.GetHashAndReset());
    }
}
