package remix.myplayer.sync.storage

import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.provider.MediaStore.Audio.Media
import java.io.FileDescriptor
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import remix.myplayer.sync.ImportEntry
import remix.myplayer.sync.PhoneFailure
import remix.myplayer.sync.Published

internal data class Tags(
  val title: String?, val artist: String?, val album: String?, val duration: Long?
)

internal data class Indexed(val id: Long, val music: Boolean?, val tags: Tags)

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
      if (path != null && absolute != prefix + path) continue
      val tags = Tags(
        cursor.getString(col[3]).clean(), cursor.getString(col[4]).clean(), cursor.getString(col[5]).clean(),
        cursor.getLong(col[6]).takeIf { it > 0 }
      )
      val music = if (cursor.isNull(col[2])) null else cursor.getInt(col[2]) != 0
      val item = Indexed(cursor.getLong(col[1]), music, tags)
      val existing = records[relative]
      if (existing == null || music == false || (!excluded(existing) && (excluded(item) || music == null))) {
        records[relative] = item
      }
    }
  } ?: throw PhoneFailure("read_error")
  records
}

internal fun GrantedTree.excluded(indexed: Indexed?) = indexed != null &&
  (indexed.id.toString() in settings.deleteIds || indexed.music == false)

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

/** A batch scan can be old by the time a slow media scanner reaches this entry. */
private suspend fun GrantedTree.verifyImport(entry: ImportEntry) {
  val path = entry.local.path
  if (entry.source.kind == "lyrics") {
    val song = children(path.substringBeforeLast('/', "")).singleOrNull {
      !it.directory && it.path.extension() in formats &&
        it.path.substringBeforeLast('.').equals(path.substringBeforeLast('.'), true)
    } ?: throw PhoneFailure("unmatched_lyrics")
    requireLocal(!blacklisted(song.path) && !excluded(media(song.path)[song.path]), "blocked_path")
    requireLocal(inspect(song, null, hashOnly = true).sha256 == entry.audioHash, "unmatched_lyrics")
  }
  val source = resolve(path, create = false, existing = true) ?: throw PhoneFailure("source_changed")
  val verified = inspect(source, null, hashOnly = true)
  requireLocal(verified.size == entry.source.size && verified.sha256 == entry.source.sha256, "source_changed")
}

internal suspend fun GrantedTree.index(file: Published, expected: ImportEntry? = null): Published {
  val path = file.path
  requireLocal(safePath(path) && file.uri == uri(path).toString(), "unsafe_path")
  val absolute = absolute(path)
  requireLocal(file.absolutePath == null || file.absolutePath == absolute, "unsafe_path")
  resolve(path, create = false, existing = true)
  // Only a crash between publication and the next checkpoint leaves a staging proof.
  // MediaStore and SAF may expose different device/inode pairs for the very same row.
  val proof = file.proof
  if (proof != null && proof.mediaId == null) {
    read(uri(path)).use { requireLocal(identity(it.fd) == (proof.device to proof.inode), "source_changed") }
  }
  if (path.extension() == "lrc") {
    if (expected != null) verifyImport(expected)
    return file.copy(absolutePath = absolute, mediaId = null, proof = null)
  }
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
  requireLocal(!excluded(indexed), "blocked_path")
  if (indexed != null && proof?.mediaId != null) requireLocal(indexed.id == proof.mediaId, "source_changed")
  val visible = indexed?.takeIf { it.id > 0 && it.music == true }
  if (visible != null && expected != null) verifyImport(expected)
  return file.copy(absolutePath = absolute, mediaId = visible?.id, proof = null)
}
