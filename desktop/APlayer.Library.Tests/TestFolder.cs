using System.Security.Cryptography;

namespace APlayer.Library.Tests;

public abstract class TestFolder : IDisposable
{
    protected string Root { get; } = Directory.CreateTempSubdirectory("aplayer-").FullName;

    // FFmpeg 6.1.1, sine=frequency=523:duration=0.4:sample_rate=24000, mono, 48k for
    // lossy codecs. Metadata title=小星星, artist=测试, album=音阶. No external source audio.
    protected static byte[] Tone(string format = "wav") =>
        File.ReadAllBytes(Path.Combine(AppContext.BaseDirectory, "Fixtures", $"tone.{format}"));

    protected static string Hash(byte[] bytes) => Convert.ToHexStringLower(SHA256.HashData(bytes));

    protected string Save(string relativePath, byte[] content)
    {
        var path = Path.Combine(Root, relativePath);
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        File.WriteAllBytes(path, content);
        return path;
    }

    public void Dispose() => Directory.Delete(Root, recursive: true);
}
