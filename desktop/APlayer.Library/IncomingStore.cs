using System.Security.Cryptography;

namespace APlayer.Library;

public sealed class IncomingStore
{
    private readonly LibraryRoot root;

    public IncomingStore(string root) : this(new LibraryRoot(root)) { }

    internal IncomingStore(LibraryRoot root) => this.root = root;

    public void Validate(IncomingFile item)
    {
        var destination = Destination(item);
        using var lease = root.Open();
        if (lease.Enter(root.Path, Path.GetDirectoryName(destination)!, allowMissing: true))
            EnsureAbsent(destination);
    }

    private string Destination(IncomingFile item)
    {
        ArgumentNullException.ThrowIfNull(item);
        var path = LibraryPath.Resolve(root.Path, item.RelativePath);
        var extension = Path.GetExtension(path).ToLowerInvariant();
        if (!AudioProbe.Supported(extension) ||
            item.Size <= 0 || item.Size > (extension == ".lrc" ? 4L << 20 : 4L << 30) ||
            item.Sha256 is not { Length: 64 } || !item.Sha256.All(char.IsAsciiHexDigit))
            throw new ArgumentException("Invalid file type, size or SHA-256.", nameof(item));
        return path;
    }

    private static void EnsureAbsent(string path)
    {
        try
        {
            if (File.GetAttributes(path).HasFlag(FileAttributes.ReparsePoint))
                throw new UnauthorizedAccessException("Reparse points are not allowed.");
            throw new IOException("Destination already exists.");
        }
        catch (FileNotFoundException) { }
    }

    public Task ReceiveAsync(IncomingFile item, Stream input, CancellationToken cancellationToken = default) =>
        ReceiveAsync(item, input, null, cancellationToken);

    internal async Task ReceiveAsync(IncomingFile item, Stream input,
        Func<CancellationToken, Task<IDisposable?>>? beforePublish, CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        ArgumentNullException.ThrowIfNull(input);
        var target = Destination(item);
        var parent = Path.GetDirectoryName(target)!;
        using var lease = root.Open();
        lease.Enter(root.Path, parent, create: true);
        EnsureAbsent(target);
        var staging = Path.Combine(parent, $".aplayer-{Guid.NewGuid():N}.part");
        await using var temp = WindowsFiles.CreateTemporary(staging);
        try
        {
            // The exclusive staging file now keeps the leaf nonempty. Keep
            // the directory pins until publication, but let Windows rename
            // children in this directory during the network transfer.
            lease.ReleaseWriteGuard();
            await CopyAndCheckAsync(input, temp, item, cancellationToken);
            var extension = Path.GetExtension(target).ToLowerInvariant();
            if (extension == ".lrc" ? !AudioProbe.IsLyrics(temp) : AudioProbe.Read(temp)?.Format != extension[1..])
                throw new InvalidDataException("Content does not match the declared file type.");
            cancellationToken.ThrowIfCancellationRequested();
            // A checked companion file must stay open until the rename has completed.
            using var guard = beforePublish == null ? null : await beforePublish(cancellationToken);
            await WindowsFiles.PublishAsync(temp, target, cancellationToken);
        }
        catch
        {
            WindowsFiles.Discard(temp);
            throw;
        }
    }

    private static async Task CopyAndCheckAsync(Stream input, FileStream temp, IncomingFile item, CancellationToken token)
    {
        var buffer = new byte[65536];
        using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        for (var left = item.Size; left > 0;)
        {
            var read = await input.ReadAsync(buffer.AsMemory(0, (int)Math.Min(buffer.Length, left)), token);
            if (read == 0) throw new InvalidDataException("Upload ended before the declared length.");
            hash.AppendData(buffer, 0, read);
            await temp.WriteAsync(buffer.AsMemory(0, read), token);
            left -= read;
        }
        if (await input.ReadAsync(buffer.AsMemory(0, 1), token) != 0)
            throw new InvalidDataException("Upload exceeds the declared length.");
        if (!Convert.ToHexStringLower(hash.GetHashAndReset()).Equals(item.Sha256, StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("Upload digest mismatch.");
        await temp.FlushAsync(token);
    }
}
