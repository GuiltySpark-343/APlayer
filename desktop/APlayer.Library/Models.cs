namespace APlayer.Library;

public sealed record LibraryItem(string Id, string RelativePath, string TargetPath, string Kind,
    string Format, string ContentType, long Size, string Sha256, DateTimeOffset LastWriteUtc,
    string? Title, string? Artist, string? Album, long? DurationMs, string? AudioId);

public sealed record ScanIssue(string RelativePath, string Code);

public sealed record LibraryManifest(string Version, DateTimeOffset ScannedAt, bool Complete,
    IReadOnlyList<LibraryItem> Files, IReadOnlyList<ScanIssue> Issues);

public sealed record IncomingFile(string RelativePath, long Size, string Sha256);
