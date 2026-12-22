using APlayer.Library;
using APlayer.Service;

namespace APlayer.Sync;

internal sealed record PreviewRow(string Title, string Subtitle, string Tag, string Tooltip,
    string Icon, string Color, string Tone, string Duration = "", string Detail = "")
{
    public double SizeWidth => Detail.Length == 0 ? 0 : 67;
    public double DurationWidth => Duration.Length == 0 ? 0 : 44;

    public bool Matches(string query) => query.Length == 0 ||
        Tooltip.Contains(query, StringComparison.OrdinalIgnoreCase) ||
        Subtitle.Contains(query, StringComparison.OrdinalIgnoreCase) ||
        Title.Contains(query, StringComparison.OrdinalIgnoreCase) ||
        Tag.Contains(query, StringComparison.OrdinalIgnoreCase);

    public static PreviewRow Song(LibraryItem song)
    {
        var label = string.IsNullOrWhiteSpace(song.Title) ? Path.GetFileNameWithoutExtension(song.RelativePath) : song.Title;
        var folder = Path.GetDirectoryName(song.RelativePath)?.Replace('\\', '/');
        var album = string.IsNullOrEmpty(folder) ? "根目录" : folder;
        var subtitle = song.Artist is null ? album : $"{song.Artist}  ·  {album}";
        var (bytes, unit) = Capacity(song.Size);
        var time = song.DurationMs is { } ms ? TimeSpan.FromMilliseconds(ms) : TimeSpan.Zero;
        var duration = time.TotalHours >= 1 ? $"{(int)time.TotalHours}:{time.Minutes:D2}:{time.Seconds:D2}" :
            $"{time.Minutes}:{time.Seconds:D2}";
        var (color, ink) = song.Format switch
        {
            "flac" => ("#E5F6F1", "#187064"),
            "ogg" or "opus" => ("#E7F2FF", "#2366AB"),
            _ => ("#EEEDFF", "#5349C5")
        };
        var hint = song.RelativePath;
        if (song.TargetPath != song.RelativePath) hint += $"\n手机下载名  {song.TargetPath}";
        return new(label, subtitle, song.Format.ToUpperInvariant(), hint, "\uE8D6", color, ink,
            duration, $"{bytes} {unit}");
    }

    public static PreviewRow Warning(ScanIssue issue)
    {
        var (tag, detail) = issue.Code switch
        {
            "extension_mismatch" => ("已识别", "后缀与音频格式不符，下载时会建议正确后缀"),
            "unmatched_lyrics" => ("歌词", "同一目录中未找到同名歌曲"),
            "unsupported_audio" => ("未支持", "此格式暂不支持同步"),
            "invalid_audio" => ("未识别", "无法确认完整音频，请检查文件"),
            "invalid_lyrics" => ("歌词", "歌词为空或文本编码无法识别"),
            "unsafe_path" => ("已跳过", "链接或特殊路径，未读取内容"),
            "directory_error" => ("读取失败", "目录不可用，请检查权限后重新扫描"),
            "target_conflict" => ("重名", "多个文件的建议下载路径相同，需手动选择"),
            _ => ("读取失败", "文件可能正在写入或无法访问，请稍后重试")
        };
        return new(Path.GetFileName(issue.RelativePath), detail, tag, issue.RelativePath, "\uE7BA", "#FFF2DC", "#915008");
    }

    public static PreviewRow Event(ServiceActivity entry) =>
        new(entry.Text, entry.Time.ToLocalTime().ToString("yyyy-MM-dd  HH:mm:ss"), "记录",
            entry.Text, "\uE823", "#EBEFF6", "#475676");

    public static (string Size, string Unit) Capacity(long bytes)
    {
        string[] units = ["B", "KiB", "MiB", "GiB", "TiB"];
        var value = (double)bytes;
        var unit = 0;
        while (value >= 1024 && unit < units.Length - 1)
        {
            value /= 1024;
            unit++;
        }
        return (value.ToString(value < 10 ? "0.##" : value < 100 ? "0.#" : "0"), units[unit]);
    }
}
