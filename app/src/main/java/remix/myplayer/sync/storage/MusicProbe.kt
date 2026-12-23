package remix.myplayer.sync.storage

import java.io.DataInputStream
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.security.MessageDigest
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ensureActive
import okio.ByteString.Companion.toByteString

internal val formats = mapOf(
  "mp3" to "audio/mpeg", "flac" to "audio/flac", "ogg" to "audio/ogg",
  "opus" to "audio/ogg", "wav" to "audio/wav", "m4a" to "audio/mp4"
)
internal const val MAX_LYRICS = 4L shl 20

internal fun FileInputStream.digest(size: Long, context: CoroutineContext): String {
  channel.position(0L)
  val digest = MessageDigest.getInstance("SHA-256")
  val buffer = ByteArray(64 * 1024)
  var remaining = size
  while (true) {
    context.ensureActive()
    val count = read(buffer)
    if (count == -1) break
    remaining -= count
    requireLocal(remaining >= 0, "length_mismatch")
    digest.update(buffer, 0, count)
  }
  requireLocal(remaining == 0L, "length_mismatch")
  return digest.digest().toByteString().hex()
}

/** Read bounded container headers at known offsets, never an entire audio track or artwork tag. */
internal class MusicProbe(private val input: FileInputStream, private val size: Long) {
  private val data = DataInputStream(input)

  private fun read(offset: Long, count: Int): ByteArray {
    input.channel.position(offset)
    return ByteArray(count).also { data.readFully(it) }
  }

  fun format(lyrics: Boolean): String? {
    if (lyrics) return if (validLyrics()) "lrc" else null
    if (size < 12) return null
    var offset = 0L
    var head = read(0, 12)
    if (head.has("ID3")) {
      val footer = head[3].toInt() == 4 && head.u(5) and 16 != 0
      var length = 0
      for (i in 6..9) {
        if (head[i] < 0) return null
        length = length * 128 + head.u(i)
      }
      offset = length + if (footer) 20L else 10L
      if (size - offset < 12) return null
      head = read(offset, 12)
    }
    return when {
      head.has("fLaC") -> "flac".takeIf { flac(offset + 4) }
      head.has("OggS") -> ogg(offset)
      head.has("RIFF") && head.has("WAVE", 8) ->
        "wav".takeIf { head.little(4) <= size - offset - 8 && wave(offset + 12) }
      head.has("ftyp", 4) -> "m4a".takeIf { mp4(offset) }
      else -> "mp3".takeIf { mp3(offset) }
    }
  }

  private fun mp3(offset: Long): Boolean {
    val search = if (offset == 0L) 0 else 16 * 1024
    val bytes = read(offset, minOf(size - offset, search + 2882L).toInt())
    for (i in 0..minOf(search, bytes.size - 4)) {
      val first = frameLength(bytes, i)
      if (first == 0 || i + first + 4 > bytes.size) continue
      val next = i + first
      val second = frameLength(bytes, next)
      if (second > 0 && next + second <= bytes.size &&
        (bytes.u(i + 1) xor bytes.u(next + 1)) and 24 == 0 &&
        (bytes.u(i + 2) xor bytes.u(next + 2)) and 12 == 0) return true
    }
    return false
  }

  private fun frameLength(bytes: ByteArray, i: Int): Int {
    if (bytes.u(i) != 255 || bytes.u(i + 1) and 0xe6 != 0xe2) return 0
    val version = (bytes.u(i + 1) shr 3) and 3
    val rate = (bytes.u(i + 2) shr 2) and 3
    if (version == 1 || rate == 3) return 0
    val sampleRate = intArrayOf(44100, 48000, 32000)[rate] shr when (version) {
      3 -> 0
      2 -> 1
      else -> 2
    }
    val rates = if (version == 3) intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
      else intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
    val bitrate = rates[bytes.u(i + 2) shr 4]
    if (bitrate == 0) return 0
    return (if (version == 3) 144000 else 72000) * bitrate / sampleRate + (bytes.u(i + 2) shr 1 and 1)
  }

  private fun flac(start: Long): Boolean {
    var offset = start
    var minimum = 10
    repeat(4096) { block ->
      if (size - offset < 4) return false
      val header = read(offset, 4)
      val length = ByteBuffer.wrap(header).int and 0xffffff
      if (length > size - offset - 4) return false
      if (block == 0) {
        if (length != 34 || header.u(0) and 127 != 0) return false
        val info = read(offset + 4, 34)
        if (ByteBuffer.wrap(info).getInt(10) ushr 12 == 0) return false
        minimum = maxOf(minimum, ByteBuffer.wrap(info).getInt(4) ushr 8)
      }
      offset += 4 + length
      if (header[0] < 0) {
        if (size - offset < minimum) return false
        val frame = read(offset, 4)
        return frame.u(0) == 255 && frame.u(1) and 254 == 248 &&
          frame.u(2) shr 4 != 0 && frame.u(2) and 15 != 15 && frame.u(3) and 1 == 0
      }
    }
    return false
  }

  private fun ogg(offset: Long): String? {
    if (size - offset < 36) return null
    val first = read(offset, 27)
    val packet = offset + 27 + first.u(26)
    if (packet + 8 > size) return null
    val header = read(packet, 8)
    val type = when {
      header.has("OpusHead") -> "opus"
      header.has("\u0001vorbis") -> "ogg"
      else -> return null
    }
    val count = minOf(65307L, size - offset).toInt()
    val tail = read(size - count, count)
    for (i in count - 27 downTo 0) {
      if (tail.u(i) != 79 || !tail.has("OggS", i) || tail.u(i + 5) and 4 == 0) continue
      val end = i + 27 + tail.u(i + 26)
      if (end <= count && end + (i + 27 until end).sumOf { tail.u(it) } == count) return type
    }
    return null
  }

  private fun wave(start: Long): Boolean {
    var offset = start
    var fmt = false
    repeat(4096) {
      if (size - offset < 8) return false
      val header = read(offset, 8)
      val length = header.little(4)
      if (length > size - offset - 8) return false
      if (header.has("fmt ")) fmt = length >= 16 && read(offset + 8, 8).little(4) > 0
      if (header.has("data")) return fmt && length > 0
      offset += 8 + length + (length and 1)
    }
    return false
  }

  private fun mp4(start: Long): Boolean {
    var audio = false
    var payload = false
    var budget = 4096
    fun boxes(from: Long, end: Long, depth: Int): Boolean {
      var position = from
      while (end - position >= 8 && --budget >= 0) {
        val header = read(position, 8)
        var bytes = ByteBuffer.wrap(header).int.toLong() and 0xffffffffL
        var body = position + 8
        if (bytes == 0L) bytes = end - position
        if (bytes == 1L) {
          if (end - position < 16) return false
          bytes = ByteBuffer.wrap(read(body, 8)).long
          body += 8
        }
        if (bytes < body - position || bytes > end - position) return false
        position += bytes
        when {
          depth == 0 && header.has("mdat", 4) -> payload = position > body
          depth < 3 && header.has(listOf("moov", "trak", "mdia")[depth], 4) ->
            if (!boxes(body, position, depth + 1)) return false
          depth == 3 && header.has("hdlr", 4) && position - body >= 12 -> {
            val kind = read(body + 8, 4)
            if (kind.has("vide")) return false
            if (kind.has("soun")) audio = true
          }
        }
      }
      return position == end
    }
    return boxes(start, size, 0) && audio && payload
  }

  private fun validLyrics(): Boolean {
    if (size !in 1..MAX_LYRICS) return false
    val text = read(0L, size.toInt())
    val encodings = when {
      text.has("\u00ff\u00fe") || text.has("\u00fe\u00ff") -> listOf(Charsets.UTF_16)
      text.has("\u00ef\u00bb\u00bf") -> listOf(Charsets.UTF_8)
      else -> listOf(Charsets.UTF_8, Charset.forName("GB18030"))
    }
    for (encoding in encodings) {
      try {
        val chars = encoding.newDecoder().decode(ByteBuffer.wrap(text))
        return chars.any { !it.isWhitespace() && it != '\ufeff' } &&
          chars.none { it.isISOControl() && it !in "\r\n\t" }
      } catch (_: CharacterCodingException) {
        // Older Chinese LRC files may have no BOM and use GB18030.
      }
    }
    return false
  }

  private fun ByteArray.u(i: Int) = get(i).toInt() and 255
  private fun ByteArray.has(ascii: String, offset: Int = 0) = size >= offset + ascii.length &&
    ascii.indices.all { u(offset + it) == ascii[it].code }
  private fun ByteArray.little(offset: Int) =
    ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).getInt(offset).toLong() and 0xffffffffL
}
