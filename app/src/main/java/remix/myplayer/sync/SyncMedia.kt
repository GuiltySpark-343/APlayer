package remix.myplayer.sync

import android.content.Context
import android.net.Uri
import android.provider.MediaStore.Audio.Media
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.json.Json
import remix.myplayer.util.Constants.MB

/** Local playback links survive disconnecting the computer. No changes to the playback database. */
internal class SyncMedia(private val context: Context) {
  private val updates = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
  val changes = updates.asSharedFlow()

  // One library refresh per batch, after publishing the verified small-file exceptions.
  fun notifyChanged() {
    updates.tryEmit(Unit)
  }

  private val folder = File(context.noBackupFilesDir, "sync-media")
  private val sizes = AtomicFile(File(folder, "small.json"))
  private val small by lazy {
    try {
      Json.decodeFromString<Map<Long, Long>>(sizes.readFully().decodeToString()).toMutableMap()
    } catch (_: Exception) {
      mutableMapOf<Long, Long>()
    }
  }

  @Synchronized
  fun remember(entry: ImportEntry) {
    val local = entry.local
    if (entry.source.kind == "lyrics") {
      val path = local.absolutePath ?: return
      write(link(path), local.uri)
      return
    }
    val id = local.mediaId?.takeIf { it > 0 } ?: return
    val bytes = entry.source.size
    if (bytes in 1L..MB.toLong()) {
      if (small[id] == bytes) return
      small[id] = bytes
    } else if (small.remove(id) == null) return
    write(sizes, Json.encodeToString(small.toMap()))
  }

  /** Keep user-defined thresholds, IS_MUSIC, hidden IDs and directory exclusions intact. */
  @Synchronized
  fun sizeFilter(minimum: Int): String {
    val ordinary = Media.SIZE + " > " + minimum
    if (minimum != MB || small.isEmpty()) return ordinary
    // Only numeric, verified MediaStore row IDs and exact byte sizes can enter the predicate.
    val verified = small.entries.map { (id, size) ->
      "(${Media._ID} = $id AND ${Media.SIZE} = $size AND ${Media.IS_MUSIC} = 1)"
    }
    fun combine(from: Int, end: Int): String {
      if (end - from == 1) return verified[from]
      val mid = (from + end) / 2
      return "(${combine(from, mid)} OR ${combine(mid, end)})"
    }
    return "($ordinary OR ${combine(0, verified.size)})"
  }

  private fun link(path: String): AtomicFile {
    val stem = path.substringBeforeLast('.')
    val name = MessageDigest.getInstance("SHA-256").digest(stem.toByteArray())
      .joinToString("") { "%02x".format(it) }
    return AtomicFile(File(folder, "$name.lrc-link"))
  }

  fun lyrics(song: String): ByteArray? {
    if (!song.startsWith('/')) return null
    return try {
      val uri = Uri.parse(link(song).readFully().decodeToString())
      if (uri.scheme != "content") return null
      val input = context.contentResolver.openInputStream(uri) ?: return null
      input.use {
        val output = ByteArrayOutputStream()
        val buf = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
          val n = it.read(buf)
          if (n == -1) break
          if (n == 0 || output.size() + n > 4 * MB) return null
          output.write(buf, 0, n)
        }
        output.toByteArray().takeIf { bytes -> bytes.isNotEmpty() }
      }
    } catch (_: Exception) {
      null
    }
  }

  private fun write(file: AtomicFile, data: String) {
    val out = file.startWrite()
    try {
      out.write(data.toByteArray())
      file.finishWrite(out)
    } catch (e: Exception) {
      file.failWrite(out)
      throw e
    }
  }
}
