package remix.myplayer.sync

import android.content.Context
import android.net.Uri
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.sync.storage.GrantedTree
import remix.myplayer.sync.storage.digest
import remix.myplayer.sync.storage.excluded
import remix.myplayer.sync.storage.extension
import remix.myplayer.sync.storage.formats
import remix.myplayer.sync.storage.index
import remix.myplayer.sync.storage.media
import remix.myplayer.sync.storage.publish
import remix.myplayer.sync.storage.read
import remix.myplayer.sync.storage.requireLocal
import remix.myplayer.sync.storage.safePath
import remix.myplayer.sync.storage.snapshot
import remix.myplayer.sync.storage.storageCall

class AndroidPhoneLibrary(
  context: Context, private val tree: Uri, private val settings: SettingPrefs
) : PhoneLibrary {
  private val app = context.applicationContext
  private fun directory() = storageCall("directory_error") { GrantedTree(app, tree, settings) }

  override suspend fun scan(progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
    directory().snapshot(progress)
  }

  override fun open(file: SyncFile): InputStream = storageCall("read_error") {
    with(directory()) {
      val path = file.relativePath
      requireLocal(safePath(path) && uri(path).toString() == file.id &&
        (path.extension() in formats || path.extension() == "lrc"), "unsafe_path")
      val source = resolve(path, create = false, existing = true)
      requireLocal(source?.size == file.size, "source_changed")
      val indexed = media()
      if (path.extension() == "lrc") {
        val related = children(path.substringBeforeLast('/', "")).filter {
          !it.directory && it.path.extension() in formats &&
            it.path.substringBeforeLast('.').equals(path.substringBeforeLast('.'), true)
        }
        requireLocal(related.none { blacklisted(it.path) || excluded(indexed[it.path]) }, "blocked_path")
        requireLocal(related.size == 1 && uri(related.single().path).toString() == file.audioId,
          "source_changed")
      } else {
        requireLocal(!excluded(indexed[path]), "blocked_path")
      }
      val input = read(uri(path))
      try {
        requireLocal(input.digest(file.size, EmptyCoroutineContext) == file.sha256, "source_changed")
        input.channel.position(0)
        input
      } catch (ex: Throwable) {
        input.close()
        throw ex
      }
    }
  }

  override suspend fun save(file: SyncFile, path: String, beforePublish: (Published) -> Unit,
                            copy: suspend (OutputStream) -> Unit) =
    withContext(Dispatchers.IO) { directory().publish(file, path, beforePublish, copy) }

  override suspend fun index(file: Published) = withContext(Dispatchers.IO) {
    storageCall("read_error") { directory().index(file) }
  }

  override suspend fun index(entry: ImportEntry) = withContext(Dispatchers.IO) {
    storageCall("read_error") { directory().index(entry.local, entry) }
  }
}
