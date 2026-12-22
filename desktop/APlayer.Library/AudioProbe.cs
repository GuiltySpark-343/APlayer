using System.Buffers.Binary;
using System.Text;

namespace APlayer.Library;

internal sealed record AudioInfo(string Format, string ContentType, string? Title, string? Artist,
    string? Album, long? DurationMs);

internal static class AudioProbe
{
    internal static bool Supported(string extension) =>
        extension is ".mp3" or ".flac" or ".ogg" or ".opus" or ".wav" or ".m4a" or ".lrc";

    internal static bool Unsupported(string extension) =>
        extension is ".mflac" or ".mflac0" or ".mgg" or ".ncm" or ".qmc" or ".ape" or ".wma"
            or ".aac" or ".alac" or ".aiff" or ".aif" or ".wv" or ".dsf" or ".dff" or ".amr";

    internal static AudioInfo? Read(Stream stream)
    {
        var type = Identify(stream, out var start);
        if (type == null) return null;
        try
        {
            // Read MP3 tags at their original positions, then direct the parser to
            // the verified frame boundary so stray sync bytes cannot win its search.
            var style = type == "mp3" ? TagLib.ReadStyle.None : TagLib.ReadStyle.Average;
            using var file = TagLib.File.Create(new Source(stream, type), style);
            TagLib.Properties properties;
            if (type == "mp3")
            {
                file.Mode = TagLib.File.AccessMode.Read;
                if (!TagLib.Mpeg.AudioHeader.Find(out var frame, file, start, 1)) return null;
                frame.SetStreamLength(file.InvariantEndPosition - start);
                properties = new TagLib.Properties(TimeSpan.Zero, frame);
            }
            else properties = file.Properties;
            if (properties.MediaTypes != TagLib.MediaTypes.Audio ||
                properties.AudioChannels <= 0 || properties.AudioSampleRate <= 0 ||
                properties.Duration <= TimeSpan.Zero) return null;
            if (type == "ogg")
            {
                if (properties.Codecs.OfType<TagLib.Ogg.Codecs.Opus>().Any()) type = "opus";
                else if (!properties.Codecs.OfType<TagLib.Ogg.Codecs.Vorbis>().Any()) return null;
            }
            var mime = type switch
            {
                "mp3" => "audio/mpeg",
                "m4a" => "audio/mp4",
                "opus" => "audio/ogg",
                _ => "audio/" + type
            };
            var duration = type == "mp3" ? Mp3Duration(stream, start, properties) : properties.Duration;
            if (duration <= TimeSpan.Zero) return null;
            var tags = file.Tag;
            var riff = type == "wav" ? file.GetTag(TagLib.TagTypes.RiffInfo, false) as TagLib.Riff.InfoTag : null;
            var artist = Clean(tags.JoinedPerformers) ?? Clean(riff?.GetValuesAsStrings("IART").FirstOrDefault())
                ?? Clean(tags.JoinedAlbumArtists);
            var album = Clean(tags.Album) ?? Clean(riff?.GetValuesAsStrings("IPRD").FirstOrDefault());
            return new(type, mime, Clean(tags.Title), artist, album,
                Math.Max(1, (long)Math.Round(duration.TotalMilliseconds)));
        }
        catch (Exception error) when (error is TagLib.CorruptFileException or TagLib.UnsupportedFormatException
            or ArgumentException or IndexOutOfRangeException or InvalidOperationException or FormatException
            or ArithmeticException or EndOfStreamException or NullReferenceException or KeyNotFoundException)
        {
            // A malformed tag or container should only invalidate this entry. I/O failures propagate.
            return null;
        }
    }

    private static string? Clean(string? value) => string.IsNullOrWhiteSpace(value) ? null : value.Trim();

    private static string? Identify(Stream stream, out long start)
    {
        start = stream.Position = 0;
        Span<byte> header = stackalloc byte[12];
        if (stream.ReadAtLeast(header, header.Length, throwOnEndOfStream: false) < header.Length) return null;
        if (header.StartsWith("ID3"u8))
        {
            // Skip the synchsafe ID3v2 tag size. An ID3 header alone does not identify MP3 audio.
            if (header[6..10].ContainsAnyInRange((byte)128, byte.MaxValue)) return null;
            var size = (header[6] << 21) | (header[7] << 14) | (header[8] << 7) | header[9];
            start = stream.Position = 10 + size + (header[3] == 4 && (header[5] & 16) != 0 ? 10 : 0);
            if (stream.ReadAtLeast(header, header.Length, throwOnEndOfStream: false) < header.Length) return null;
        }
        if (header.StartsWith("fLaC"u8)) return AudioPayload.HasFlacFrame(stream, start) ? "flac" : null;
        if (header.StartsWith("OggS"u8) && HasEndPage(stream)) return "ogg";
        if (header.StartsWith("RIFF"u8) && header[8..].StartsWith("WAVE"u8) &&
            BinaryPrimitives.ReadUInt32LittleEndian(header[4..]) <= stream.Length - start - 8) return "wav";
        if (header[4..].StartsWith("ftyp"u8)) return AudioPayload.HasMediaData(stream, start) ? "m4a" : null;
        if ((start != 0 || header[0] == 0xff) && AudioPayload.FindMp3Frames(stream, ref start)) return "mp3";
        return null;
    }

    private static bool HasEndPage(Stream stream)
    {
        // An Ogg page has a 27-byte header and up to 255 segments of at most 255 bytes.
        var tail = new byte[Math.Min(stream.Length, 27 + 255 + 255 * 255)];
        stream.Position = stream.Length - tail.Length;
        stream.ReadExactly(tail);
        var index = tail.AsSpan().LastIndexOf("OggS"u8);
        if (index < 0 || tail.Length - index < 27 || (tail[index + 5] & 4) == 0) return false;
        var segments = tail[index + 26];
        var end = index + 27 + segments;
        if (end > tail.Length) return false;
        foreach (var length in tail.AsSpan(index + 27, segments)) end += length;
        return end == tail.Length;
    }

    // TagLib estimates CBR duration from the first frame, which can have a different
    // bitrate from the audio. Prefer the Info/Xing frame count and gapless padding.
    private static TimeSpan Mp3Duration(Stream stream, long start, TagLib.Properties properties)
    {
        var mp3 = properties.Codecs.OfType<TagLib.Mpeg.AudioHeader>().FirstOrDefault();
        if (mp3.AudioLayer != 3 || mp3.AudioFrameLength > stream.Length - start) return TimeSpan.Zero;
        var mpeg1 = mp3.Version == TagLib.Mpeg.Version.Version1;
        var mono = mp3.AudioChannels == 1;
        stream.Position = start + 4 + (mpeg1 ? mono ? 17 : 32 : mono ? 9 : 17);
        Span<byte> info = stackalloc byte[144];
        var read = stream.ReadAtLeast(info, info.Length, throwOnEndOfStream: false);
        if (read < 16 || (!info.StartsWith("Info"u8) && !info.StartsWith("Xing"u8))) return properties.Duration;
        var flags = info[7];
        if ((flags & 1) == 0) return properties.Duration;
        var frames = BinaryPrimitives.ReadUInt32BigEndian(info[8..]);
        // Legacy encoders may round the Info byte count up by a fraction of a frame.
        if ((flags & 2) != 0 &&
            BinaryPrimitives.ReadUInt32BigEndian(info[12..]) - (stream.Length - start) >= mp3.AudioFrameLength)
            return TimeSpan.Zero;
        var samples = frames * (mpeg1 ? 1152L : 576L);
        var offset = 12 + ((flags & 2) != 0 ? 4 : 0) + ((flags & 4) != 0 ? 100 : 0) + ((flags & 8) != 0 ? 4 : 0);
        if (read >= offset + 24)
        {
            var encoder = info[offset..];
            if (encoder.StartsWith("LAME"u8) || encoder.StartsWith("Lavc"u8) || encoder.StartsWith("Lavf"u8))
            {
                var delay = (encoder[21] << 4) | (encoder[22] >> 4);
                var padding = ((encoder[22] & 15) << 8) | encoder[23];
                samples -= delay + padding;
            }
        }
        return TimeSpan.FromSeconds((double)samples / properties.AudioSampleRate);
    }

    private sealed class Source(Stream stream, string type) : TagLib.File.IFileAbstraction
    {
        public string Name => "track." + type;
        public Stream ReadStream
        {
            get
            {
                stream.Position = 0;
                return stream;
            }
        }
        public Stream WriteStream => throw new NotSupportedException();
        public void CloseStream(Stream stream) { } // The scanner or receiver owns this handle.
    }

    internal static bool IsLyrics(Stream stream)
    {
        if (stream.Length is <= 0 or > (4L << 20)) return false;
        var bytes = new byte[(int)stream.Length];
        stream.Position = 0;
        stream.ReadExactly(bytes);
        try
        {
            var text = Decode(bytes);
            return !string.IsNullOrWhiteSpace(text) &&
                !text.Any(c => char.IsControl(c) && c is not ('\r' or '\n' or '\t'));
        }
        catch (DecoderFallbackException)
        {
            return false;
        }
    }

    private static string Decode(ReadOnlySpan<byte> bytes)
    {
        if (bytes.StartsWith(Encoding.Unicode.Preamble))
            return new UnicodeEncoding(false, false, true).GetString(bytes[2..]);
        if (bytes.StartsWith(Encoding.BigEndianUnicode.Preamble))
            return new UnicodeEncoding(true, false, true).GetString(bytes[2..]);
        var utf8 = new UTF8Encoding(false, true);
        if (bytes.StartsWith(Encoding.UTF8.Preamble)) return utf8.GetString(bytes[3..]);
        try
        {
            return utf8.GetString(bytes);
        }
        catch (DecoderFallbackException)
        {
            var encoding = CodePagesEncodingProvider.Instance.GetEncoding(54936,
                EncoderFallback.ExceptionFallback, DecoderFallback.ExceptionFallback)!;
            return encoding.GetString(bytes);
        }
    }
}
