package remix.myplayer.sync.storage

import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media
import android.system.Os
import androidx.annotation.RequiresApi
import java.io.FileDescriptor
import java.io.OutputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import remix.myplayer.sync.PhoneFailure
import remix.myplayer.sync.PublicationProof
import remix.myplayer.sync.Published
import remix.myplayer.sync.SyncFile

internal fun identity(fd: FileDescriptor): Pair<Long, Long>? = try {
  val stat = Os.fstat(fd)
  if (stat.st_ino == 0L) null else stat.st_dev to stat.st_ino
} catch (_: Exception) {
  null
}

private class SizedOutput(
  private val sink: ParcelFileDescriptor.AutoCloseOutputStream, private val size: Long
) : OutputStream() {
  private var written = 0L

  override fun write(value: Int) {
    requireLocal(written < size, "length_mismatch")
    storageCall("write_error") { sink.write(value) }
    written++
  }

  override fun write(bytes: ByteArray, offset: Int, count: Int) {
    requireLocal(count >= 0 && count <= size - written, "length_mismatch")
    storageCall("write_error") { sink.write(bytes, offset, count) }
    written += count
  }

  override fun flush() = storageCall("write_error") { sink.flush() }
  // The publisher must retain its original descriptor until after publication or rollback.
  override fun close() = flush()
}

private interface Temporary {
  val location: Uri
  val mediaId: Long? get() = null
  fun publish(checkOwner: () -> Unit): Long?
  fun discard(checkOwner: () -> Unit)
}

@RequiresApi(29)
private fun GrantedTree.pending(path: String): Temporary? {
  val androidVolume = if (volume == "primary") MediaStore.VOLUME_EXTERNAL_PRIMARY else volume.lowercase()
  val collection = Media.getContentUri(androidVolume)
  val relative = base + "/" + path.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
  val display = path.substringAfterLast('/')
  val seed = "aplayer-${UUID.randomUUID()}.${path.extension()}"
  val values = ContentValues().apply {
    put(Media.RELATIVE_PATH, relative)
    put(Media.DISPLAY_NAME, seed)
    put(Media.MIME_TYPE, formats.getValue(path.extension()))
    put(Media.IS_PENDING, 1)
  }
  val row = resolver.insert(collection, values) ?: return null
  val fields = arrayOf(Media.RELATIVE_PATH, Media.DISPLAY_NAME, Media.IS_PENDING)
  fun current() = resolver.query(row, fields, null, null, null)?.use { cursor ->
    requireLocal(cursor.count == 1 && cursor.moveToFirst() &&
      cursor.getString(0) == relative, "source_changed")
    cursor.getString(1) to cursor.getInt(2)
  } ?: throw PhoneFailure("source_changed")

  // Only touch our uniquely named, pending row on the selected volume. MediaStore can
  // otherwise normalize names or redirect to a default directory on some devices.
  requireLocal(row == ContentUris.withAppendedId(collection, ContentUris.parseId(row)), "target_conflict")
  val initial = current()
  requireLocal(initial.first.startsWith(seed.substringBeforeLast('.')) && initial.second == 1, "target_conflict")
  return object : Temporary {
    override val location = row
    override val mediaId = ContentUris.parseId(row)
    private var releasing = false

    override fun publish(checkOwner: () -> Unit): Long {
      requireLocal(current() == initial, "source_changed")
      // Ask for the exact name while the row is still private. Normalization or an
      // auto-generated suffix must never count as a successful delivery.
      val rename = ContentValues().apply { put(Media.DISPLAY_NAME, display) }
      checkOwner()
      requireLocal(resolver.update(row, rename, null, null) == 1, "write_error")
      requireLocal(current() == (display to 1), "target_conflict")
      val release = ContentValues().apply { put(Media.IS_PENDING, 0) }
      checkOwner()
      releasing = true
      requireLocal(resolver.update(row, release, null, null) == 1, "write_error")
      requireLocal(current() == (display to 0), "target_conflict")
      checkOwner()
      return ContentUris.parseId(row)
    }

    override fun discard(checkOwner: () -> Unit) {
      val pending = current().second
      requireLocal(pending == 1 || (releasing && pending == 0), "source_changed")
      checkOwner()
      resolver.delete(row, null, null)
    }
  }
}

private fun GrantedTree.temporary(path: String): Temporary {
  if (Build.VERSION.SDK_INT >= 29 && base.substringBefore('/') == Environment.DIRECTORY_MUSIC &&
    path.extension() in formats) {
    pending(path)?.let { return it }
  }
  val parent = path.substringBeforeLast('/', "")
  val name = "aplayer-${UUID.randomUUID()}.bin"
  val temp = DocumentsContract.createDocument(resolver, uri(parent), "application/octet-stream", name)
    ?: throw PhoneFailure("write_error")
  fun localName(document: Uri): String {
    val leaf = DocumentsContract.getDocumentId(document).substringAfterLast('/')
    requireLocal(safePath(leaf) && document == uri(child(parent, leaf)), "target_conflict")
    return leaf
  }
  requireLocal(localName(temp).startsWith(name.substringBeforeLast('.')), "target_conflict")
  return object : Temporary {
    override var location: Uri = temp
      private set

    override fun publish(checkOwner: () -> Unit): Long? {
      checkOwner()
      location = DocumentsContract.renameDocument(resolver, temp, path.substringAfterLast('/'))
        ?: throw PhoneFailure("write_error")
      requireLocal(location == uri(path), "target_conflict")
      checkOwner()
      return null
    }

    override fun discard(checkOwner: () -> Unit) {
      // SAF may return a different URI after it adds a suffix. Only the returned,
      // same-directory document with the original inode is eligible for rollback.
      localName(location)
      checkOwner()
      DocumentsContract.deleteDocument(resolver, location)
    }
  }
}

internal suspend fun GrantedTree.publish(
  file: SyncFile, path: String, beforePublish: (Published) -> Unit, copy: suspend (OutputStream) -> Unit
): Published {
  val lyrics = file.kind == "lyrics"
  requireLocal(safePath(path) && path.extension() == file.format &&
    (if (lyrics) file.format == "lrc" else file.kind == "audio" && file.format in formats), "unsafe_path")
  requireLocal(file.size > 0 && (!lyrics || file.size <= MAX_LYRICS), "length_mismatch")
  requireLocal(file.size <= available(), "insufficient_space")
  coroutineContext.ensureActive()
  val staged = storageCall("write_error") {
    resolve(path, create = true, existing = false)
    temporary(path)
  }
  val sink = storageCall("write_error") {
    // Never request truncation. Reject any non-empty object returned by the provider.
    ParcelFileDescriptor.AutoCloseOutputStream(
      resolver.openFileDescriptor(staged.location, "rw") ?: throw PhoneFailure("write_error")
    )
  }
  return sink.use { writer ->
    requireLocal(writer.channel.size() == 0L, "target_conflict")
    val owner = identity(writer.fd) ?: throw PhoneFailure("source_changed")
    fun checkOwner() {
      requireLocal(identity(writer.fd) == owner, "source_changed")
      read(staged.location).use { requireLocal(identity(it.fd) == owner, "source_changed") }
    }
    var published = false
    try {
      copy(SizedOutput(writer, file.size))
      coroutineContext.ensureActive()
      val mediaId = storageCall("write_error") {
        writer.flush()
        read(staged.location).use { input ->
          requireLocal(identity(input.fd) == owner, "source_changed")
          requireLocal(input.channel.size() == file.size, "length_mismatch")
          requireLocal(input.digest(file.size, coroutineContext) == file.sha256, "digest_mismatch")
          requireLocal(MusicProbe(input, file.size).format(lyrics) == file.format,
            if (lyrics) "invalid_lyrics" else "invalid_audio")
        }
        resolve(path, create = false, existing = false)
        coroutineContext.ensureActive()
        val proof = PublicationProof(owner.first, owner.second, staged.mediaId)
        beforePublish(Published(path, uri(path).toString(), absolutePath = absolute(path), proof = proof))
        coroutineContext.ensureActive()
        staged.publish(::checkOwner).also { published = true }
      }
      Published(path, uri(path).toString(), mediaId, absolute(path))
    } finally {
      if (!published) runCatching { staged.discard(::checkOwner) }
    }
  }
}
