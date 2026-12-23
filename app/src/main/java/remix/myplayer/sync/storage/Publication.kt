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
import java.io.FileInputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import okio.ByteString.Companion.toByteString
import remix.myplayer.sync.PhoneFailure
import remix.myplayer.sync.Published
import remix.myplayer.sync.SyncFile

private fun identity(fd: FileDescriptor): Pair<Long, Long>? = try {
  val stat = Os.fstat(fd)
  if (stat.st_ino == 0L) null else stat.st_dev to stat.st_ino
} catch (_: Exception) {
  null
}

private class SizedOutput(
  private val sink: ParcelFileDescriptor.AutoCloseOutputStream, private val size: Long
) : OutputStream() {
  private val inode = identity(sink.fd)
  private val fallback = if (inode == null) MessageDigest.getInstance("SHA-256") else null
  private var written = 0L

  // A SAF document ID is a path and can be reused if someone replaces the temporary
  // file during a transfer. Only roll back the file that received our writes.
  fun owns(input: FileInputStream): Boolean {
    if (inode != null) return inode == identity(input.fd)
    return input.channel.size() == written &&
      input.digest(written, EmptyCoroutineContext) == fallback!!.digest().toByteString().hex()
  }

  override fun write(value: Int) {
    requireLocal(written < size, "length_mismatch")
    storageCall("write_error") { sink.write(value) }
    fallback?.update(value.toByte())
    written++
  }

  override fun write(bytes: ByteArray, offset: Int, count: Int) {
    requireLocal(count >= 0 && count <= size - written, "length_mismatch")
    storageCall("write_error") { sink.write(bytes, offset, count) }
    fallback?.update(bytes, offset, count)
    written += count
  }

  override fun flush() = storageCall("write_error") { sink.flush() }
  override fun close() = storageCall("write_error") { sink.close() }
}

private class Temporary(
  val uri: Uri, val publish: () -> Long?, val discard: () -> Unit
)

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
  fun matches(name: String, pending: Int) =
    resolver.query(row, fields, null, null, null)?.use { cursor ->
      cursor.count == 1 && cursor.moveToFirst() &&
        cursor.getString(0) == relative && cursor.getString(1) == name && cursor.getInt(2) == pending
    } == true

  // Only touch our uniquely named, pending row on the selected volume. MediaStore can
  // otherwise normalize names or redirect to a default directory on some devices.
  requireLocal(row == ContentUris.withAppendedId(collection, ContentUris.parseId(row)) &&
    matches(seed, 1), "target_conflict")
  return Temporary(row, publish = {
    requireLocal(matches(seed, 1), "source_changed")
    val publish = ContentValues().apply {
      put(Media.DISPLAY_NAME, display)
      put(Media.IS_PENDING, 0)
    }
    requireLocal(resolver.update(row, publish, null, null) == 1, "write_error")
    requireLocal(matches(display, 0), "target_conflict")
    ContentUris.parseId(row)
  }, discard = {
    if (matches(seed, 1)) resolver.delete(row, null, null)
  })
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
  requireLocal(temp == uri(child(parent, name)), "target_conflict")
  return Temporary(temp, publish = {
    val result = DocumentsContract.renameDocument(resolver, temp, path.substringAfterLast('/'))
    requireLocal(result == uri(path), "target_conflict")
    null
  }, discard = {
    DocumentsContract.deleteDocument(resolver, temp)
  })
}

internal suspend fun GrantedTree.publish(
  file: SyncFile, path: String, copy: suspend (OutputStream) -> Unit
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
  var published = false
  var writer: SizedOutput? = null
  try {
    val sink = storageCall("write_error") {
      // Never request truncation. Reject any non-empty object returned by the provider.
      ParcelFileDescriptor.AutoCloseOutputStream(
        resolver.openFileDescriptor(staged.uri, "rw") ?: throw PhoneFailure("write_error")
      )
    }
    // Preserve network and cancellation exceptions thrown by the caller.
    sink.use {
      requireLocal(it.channel.size() == 0L, "target_conflict")
      val output = SizedOutput(it, file.size)
      writer = output
      copy(output)
    }
    coroutineContext.ensureActive()
    val mediaId = storageCall("write_error") {
      read(staged.uri).use { input ->
        requireLocal(input.channel.size() == file.size, "length_mismatch")
        requireLocal(input.digest(file.size, coroutineContext) == file.sha256, "digest_mismatch")
        requireLocal(MusicProbe(input, file.size).format(lyrics) == file.format,
          if (lyrics) "invalid_lyrics" else "invalid_audio")
      }
      resolve(path, create = false, existing = false)
      coroutineContext.ensureActive()
      staged.publish().also { published = true }
    }
    return Published(path, uri(path).toString(), mediaId, absolute(path))
  } finally {
    if (!published) runCatching {
      val owned = read(staged.uri).use { input -> writer?.owns(input) ?: (input.channel.size() == 0L) }
      if (owned) staged.discard()
    }
  }
}
