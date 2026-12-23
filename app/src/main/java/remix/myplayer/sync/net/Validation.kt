package remix.myplayer.sync.net

import java.net.InetAddress
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import remix.myplayer.sync.Computer
import remix.myplayer.sync.Manifest
import remix.myplayer.sync.Proposal
import remix.myplayer.sync.Receipt
import remix.myplayer.sync.RemoteFailure
import remix.myplayer.sync.SyncFile

private val serviceHost = Regex("aplayer-[0-9a-f]{12}\\.local")
internal val fingerprint = Regex("[0-9a-fA-F]{64}")
internal val pairingCode = Regex("[0-9]{8}")
internal val batchId = Regex("[0-9a-f]{32}")
private val digest = Regex("[0-9a-f]{64}")
private val audioFormats = setOf("mp3", "flac", "ogg", "opus", "wav", "m4a")
private val timestamp = Regex(
  """([0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2})(?:\.([0-9]{1,7}))?(Z|[+-](?:(?:0[0-9]|1[0-3]):[0-5][0-9]|14:00))"""
)

internal fun verify(valid: Boolean, code: String = "protocol_error") {
  if (!valid) throw RemoteFailure(0, code)
}

// DateTimeOffset may carry seven fractional digits. java.time requires API 26.
internal fun expiryMillis(value: String): Long {
  val (seconds, fraction, offset) = timestamp.matchEntire(value)?.destructured
    ?: throw RemoteFailure(0, "invalid_ticket")
  val zone = if (offset == "Z") "+0000" else offset.replace(":", "")
  val normalized = seconds + "." + fraction.take(3).padEnd(3, '0') + zone
  val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).apply { isLenient = false }
  return format.parse(normalized, ParsePosition(0))?.time ?: throw RemoteFailure(0, "invalid_ticket")
}

internal fun localAddress(address: String, port: Int, host: String): InetAddress {
  verify(port in 1..65535 && serviceHost.matches(host) && address.length in 7..15, "invalid_endpoint")
  val parts = address.split('.').map { part ->
    val n = part.toIntOrNull()
    if (n == null || n !in 0..255 || n.toString() != part) throw RemoteFailure(0, "invalid_endpoint")
    n
  }
  verify(parts.size == 4 && (address == "127.0.0.1" || parts[0] == 10 ||
    (parts[0] == 172 && parts[1] in 16..31) || (parts[0] == 192 && parts[1] == 168)), "invalid_endpoint")
  return InetAddress.getByAddress(ByteArray(4) { parts[it].toByte() })
}

internal fun Computer.validate() {
  verify(batchId.matches(libraryId) && batchId.matches(deviceId) && digest.matches(token))
  verify(endpoint.host == "aplayer-${libraryId.take(12)}.local", "library_changed")
}

internal fun validVersion(version: String) =
  version.isNotBlank() && version.length <= 1024 && version.none { it.isISOControl() }

internal fun Receipt.validate() {
  verify(batchId.matches(id) && total in 1..4096 && completed.size <= total &&
    completed.all { it in 0 until total } && completed.distinct().size == completed.size, "invalid_receipt")
}

private fun validPath(value: String): Boolean =
  value.length < 32767 && value.split('/').all { part ->
    part.length in 1..255 && !part.endsWith('.') && !part.endsWith(' ') &&
      part.none { it.isISOControl() || it in "\\:*?\"<>|" }
  } && value.substringAfterLast('/').substringBeforeLast('.', "").isNotBlank()

internal fun Proposal.validate() {
  val extension = relativePath.substringAfterLast('.').lowercase()
  val lyrics = extension == "lrc"
  verify(validPath(relativePath) && (lyrics || extension in audioFormats) &&
    size in 1..(if (lyrics) 4L shl 20 else 4L shl 30) && digest.matches(sha256), "invalid_request")
}

internal fun SyncFile.validate() {
  val source = relativePath.substringAfterLast('.').lowercase()
  verify(digest.matches(id) && digest.matches(sha256) && size > 0 && (durationMs ?: 0) >= 0 &&
    validPath(relativePath) && validPath(targetPath) && targetPath.substringAfterLast('.').lowercase() == format &&
    targetPath.substringBeforeLast('.') == relativePath.substringBeforeLast('.') &&
    when (kind) {
      "audio" -> source in audioFormats && format in audioFormats && audioId == null
      "lyrics" -> source == "lrc" && format == "lrc" && audioId != null && digest.matches(audioId)
      else -> false
    }, "invalid_manifest")
}

internal fun Manifest.validate(library: String, requested: String) {
  verify(libraryId == library, "library_changed")
  if (version != requested) throw RemoteFailure(409, "check_library_again")
  val byId = HashMap<String, SyncFile>()
  val paths = HashSet<String>()
  var total = 0L
  for (file in files) {
    file.validate()
    verify(byId.put(file.id, file) == null && paths.add(file.relativePath) &&
      file.size <= Long.MAX_VALUE - total, "invalid_manifest")
    total += file.size
  }
  for (file in files) {
    val audio = byId[file.audioId ?: continue]
    verify(audio?.kind == "audio" && audio.relativePath.substringBeforeLast('.')
      .equals(file.relativePath.substringBeforeLast('.'), ignoreCase = true), "invalid_manifest")
  }
}
