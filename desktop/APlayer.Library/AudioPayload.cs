using System.Buffers.Binary;

namespace APlayer.Library;

// Duration and tags can survive removal of all audio data. Walk the container
// without allocating from its untrusted length fields or decoding the whole song.
internal static class AudioPayload
{
    private const int MaxHeaders = 4096;

    internal static bool FindMp3Frames(Stream stream, ref long start)
    {
        // Some ID3 writers leave padding outside the declared tag. Only search
        // beyond byte zero when an ID3 tag preceded the data. Two complete,
        // aligned Layer III frames must agree on MPEG version and sample rate.
        var search = start == 0 ? 0 : 16 * 1024;
        const int maxFrame = 1441;
        var data = new byte[(int)Math.Min(stream.Length - start, search + 2 * maxFrame)];
        stream.Position = start;
        stream.ReadExactly(data);
        for (var offset = 0; offset <= search && offset + 4 <= data.Length; offset++)
        {
            if (data[offset] != 0xff) continue;
            var first = data.AsSpan(offset);
            var length = FrameLength(first);
            if (length == 0 || length + 4 > first.Length) continue;
            var second = first[length..];
            if (((first[1] ^ second[1]) & 0x18) != 0 || ((first[2] ^ second[2]) & 0x0c) != 0) continue;
            var next = FrameLength(second);
            if (next == 0 || next > second.Length) continue;
            start += offset;
            return true;
        }
        return false;
    }

    private static int FrameLength(ReadOnlySpan<byte> frame)
    {
        if (frame[0] != 0xff || (frame[1] & 0xe6) != 0xe2) return 0;
        var version = (frame[1] >> 3) & 3;
        var rate = (frame[2] >> 2) & 3;
        if (version == 1 || rate == 3) return 0;
        ReadOnlySpan<int> sampleRates = [44100, 48000, 32000];
        var sampleRate = sampleRates[rate] >> (version == 3 ? 0 : version == 2 ? 1 : 2);
        ReadOnlySpan<int> bitrates = version == 3
            ? [0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0]
            : [0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0];
        var kbps = bitrates[frame[2] >> 4];
        if (kbps == 0) return 0;
        return (version == 3 ? 144000 : 72000) * kbps / sampleRate + ((frame[2] >> 1) & 1);
    }

    internal static bool HasFlacFrame(Stream stream, long start)
    {
        stream.Position = start + 4;
        Span<byte> header = stackalloc byte[4];
        var minimum = 10;
        for (var block = 0; block < MaxHeaders && stream.Length - stream.Position >= 4; block++)
        {
            stream.ReadExactly(header);
            var last = (header[0] & 0x80) != 0;
            var size = BinaryPrimitives.ReadInt32BigEndian(header) & 0xffffff;
            if (size > stream.Length - stream.Position) return false;
            var end = stream.Position + size;
            if (block == 0)
            {
                // STREAMINFO starts with two block sizes and the 24-bit minimum frame size.
                if ((header[0] & 0x7f) != 0 || size != 34) return false;
                stream.Position += 4;
                stream.ReadExactly(header);
                minimum = Math.Max(minimum, (int)(BinaryPrimitives.ReadUInt32BigEndian(header) >> 8));
            }
            stream.Position = end;
            if (!last) continue;
            if (stream.Length - end < minimum) return false;
            stream.ReadExactly(header);
            return header[0] == 0xff && (header[1] & 0xfe) == 0xf8 &&
                (header[2] >> 4) != 0 && (header[2] & 15) != 15 && (header[3] & 1) == 0;
        }
        return false;
    }

    internal static bool HasMediaData(Stream stream, long start)
    {
        Span<byte> header = stackalloc byte[8];
        for (var box = 0; box < MaxHeaders && stream.Length - start >= 8; box++)
        {
            stream.Position = start;
            stream.ReadExactly(header);
            var media = header[4..].SequenceEqual("mdat"u8);
            long size = BinaryPrimitives.ReadUInt32BigEndian(header);
            if (size == 0) size = stream.Length - start;
            else if (size == 1)
            {
                if (stream.Length - start < 16) return false;
                stream.ReadExactly(header);
                size = BinaryPrimitives.ReadInt64BigEndian(header);
            }
            var prefix = stream.Position - start;
            if (size < prefix || size > stream.Length - start) return false;
            if (media && size > prefix) return true;
            start += size;
        }
        return false;
    }
}
