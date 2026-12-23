package remix.myplayer.sync.storage

import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.provider.MediaStore.Audio.Media
import java.io.FileDescriptor
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import remix.myplayer.sync.PhoneFailure
import remix.myplayer.sync.Published

internal data class Tags(
  val title: String?, val artist: String?, val album: String?, val duration: Long?
)

internal data class Indexed(val id: Long, val music: Boolean, val tags: Tags)

private fun String?.clean() = this?.trim()?.takeUnless { it.isEmpty() || it.equals("<unknown>", true) }

/** Read display filters separately. Neither the size threshold nor existing UI selection limits discovery. */
internal fun GrantedTree.media(path: String? = null): Map<String, Indexed> = storageCall("read_error") {
  val fields = arrayOf(Media.DATA, Media._ID, Media.IS_MUSIC, Media.TITLE, Media.ARTIST, Media.ALBUM, Media.DURATION)
  val prefix = absolute("") + "/"
  val selection = if (path == null) "${Media.DATA} LIKE ?" else "${Media.DATA} = ?"
  val args = arrayOf(prefix + (path ?: "%"))
  // MediaStore can lag a case-only file rename. Keep the more restrictive classification
  // when two rows claim the same path. Indexing below still requires the exact path.
  val records = sortedMapOf<String, Indexed>(String.CASE_INSENSITIVE_ORDER)
  resolver.query(Media.EXTERNAL_CONTENT_URI, fields, selection, args, null)?.use { cursor ->
    val col = fields.map { cursor.getColumnIndexOrThrow(it) }
    while (cursor.moveToNext()) {
      val absolute = cursor.getString(col[0]) ?: continue
      if (!absolute.startsWith(prefix, ignoreCase = true)) continue
      val relative = absolute.substring(prefix.length)
      if (path != null && relative != path) continue
      val tags = Tags(
        cursor.getString(col[3]).clean(), cursor.getString(col[4]).clean(), cursor.getString(col[5]).clean(),
        cursor.getLong(col[6]).takeIf { it > 0 }
      )
      val item = Indexed(cursor.getLong(col[1]), cursor.isNull(col[2]) || cursor.getInt(col[2]) != 0, tags)
      val existing = records[relative]
      if (existing == null || !item.music || (existing.music && excluded(item))) records[relative] = item
    }
  } ?: throw PhoneFailure("read_error")
  records
}

internal fun GrantedTree.excluded(indexed: Indexed?) = indexed != null &&
  (indexed.id.toString() in settings.deleteIds || !indexed.music)

/** Tag extraction is optional. Missing or malformed tags do not invalidate a verified audio payload. */
internal fun readTags(fd: FileDescriptor): Tags? = try {
  val retriever = MediaMetadataRetriever()
  try {
    retriever.setDataSource(fd)
    fun value(key: Int) = retriever.extractMetadata(key).clean()
    Tags(
      value(MediaMetadataRetriever.METADATA_KEY_TITLE),
      value(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: value(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
      value(MediaMetadataRetriever.METADATA_KEY_ALBUM),
      value(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
    )
  } finally {
    retriever.release()
  }
} catch (_: Exception) {
  null
}

internal suspend fun GrantedTree.index(file: Published): Published {
  val path = file.path
  requireLocal(safePath(path) && file.uri == uri(path).toString(), "unsafe_path")
  val absolute = absolute(path)
  requireLocal(file.absolutePath == null || file.absolutePath == absolute, "unsafe_path")
  resolve(path, create = false, existing = true)
  if (path.extension() == "lrc") return file.copy(absolutePath = absolute, mediaId = null)
  val type = formats[path.extension()] ?: throw PhoneFailure("unsafe_path")
  var indexed = media(path)[path]
  if (indexed == null) {
    // A callback may return a Files URI for a non-audio row. Only trust the exact Audio row.
    withTimeoutOrNull(5000L) {
      suspendCancellableCoroutine { continuation ->
        MediaScannerConnection.scanFile(context, arrayOf(absolute), arrayOf(type)) { _, _ ->
          if (continuation.isActive) continuation.resume(Unit)
        }
      }
    }
    indexed = media(path)[path]
  }
  val visible = indexed?.takeUnless {
    it.id.toString() in settings.deleteIds || (!it.music && settings.filterNonMusic)
  }
  return file.copy(absolutePath = absolute, mediaId = visible?.id)
}
