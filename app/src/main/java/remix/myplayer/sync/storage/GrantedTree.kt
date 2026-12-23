package remix.myplayer.sync.storage

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.sync.PhoneFailure

internal fun requireLocal(valid: Boolean, reason: String) {
  if (!valid) throw PhoneFailure(reason)
}

internal inline fun <T> storageCall(reason: String, action: () -> T): T = try {
  action()
} catch (ex: CancellationException) {
  throw ex
} catch (ex: PhoneFailure) {
  throw ex
} catch (_: IOException) {
  throw PhoneFailure(reason)
} catch (_: RuntimeException) {
  // DocumentsProvider may surface revoked access, disconnected volumes and bad cursors here.
  throw PhoneFailure(reason)
}

private val deviceName = Regex("(?i)(CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(COM|LPT)[0-9¹²³])")
private val volumeId = Regex("(?i)([0-9a-f]{4}-[0-9a-f]{4}|[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12})")

private fun safePart(name: String) = name.isNotBlank() && !name.startsWith('.') &&
  !name.endsWith(' ') && !name.endsWith('.') && name.toByteArray().size <= 255 &&
  name.none { it.isISOControl() || it in "\\/:*?\"<>|" } &&
  !deviceName.matches(name.substringBefore('.').trimEnd()) &&
  name.toByteArray().decodeToString() == name

internal fun safePath(path: String) = path.length < 4096 && path.split('/').all(::safePart)
internal fun safeDestination(path: String, prefixBytes: Int) =
  safePath(path) && path.toByteArray().size < 4096 - prefixBytes
internal fun child(directory: String, name: String) = if (directory.isEmpty()) name else "$directory/$name"
internal fun String.extension() = substringAfterLast('.', "").lowercase()

internal data class Entry(
  val path: String, val directory: Boolean, val flags: Int, val size: Long, val modified: Long
) {
  val canCreate get() = directory && flags and Document.FLAG_DIR_SUPPORTS_CREATE != 0
}

/** ExternalStorageProvider uses volume-relative IDs. Never accept a child ID from another tree. */
internal class GrantedTree(
  val context: Context, val tree: Uri, val settings: SettingPrefs
) {
  val resolver = context.contentResolver
  private val rootId = storageCall("invalid_tree") {
    val authority = "com.android.externalstorage.documents"
    val id = DocumentsContract.getTreeDocumentId(tree)
    requireLocal(tree == DocumentsContract.buildTreeDocumentUri(authority, id), "invalid_tree")
    id
  }
  val volume = rootId.substringBefore(':')
  val base = rootId.substringAfter(':', "")
  private val volumeRoot: File
  private val projection = arrayOf(
    Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
    Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED
  )

  init {
    requireLocal(safePath(base) && !base.startsWith("Android/", true) &&
      !base.equals("Android", true), "invalid_tree")
    volumeRoot = when {
      volume == "primary" -> Environment.getExternalStorageDirectory()
      !volumeId.matches(volume) -> throw PhoneFailure("invalid_tree")
      Build.VERSION.SDK_INT >= 30 -> {
        val manager = context.getSystemService(StorageManager::class.java)
        manager.storageVolumes.firstOrNull { it.uuid.equals(volume, true) }?.directory
          ?: throw PhoneFailure("directory_error")
      }
      else -> File("/storage", volume)
    }
    checkGrant()
    requireLocal(entry("").canCreate, "permission_denied")
    requireLocal(!blacklisted(""), "blocked_path")
  }

  fun checkGrant() {
    requireLocal(resolver.persistedUriPermissions.any {
      it.uri == tree && it.isReadPermission && it.isWritePermission
    }, "permission_denied")
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
      else Manifest.permission.READ_EXTERNAL_STORAGE
    requireLocal(ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED,
      "media_permission")
  }

  fun available() = storageCall("directory_error") { StatFs(volumeRoot.absolutePath).availableBytes }
  fun absolute(path: String) = volumeRoot.absolutePath + "/" + child(base, path).trimEnd('/')
  val prefixBytes get() = (absolute("") + "/").toByteArray().size
  fun blacklisted(path: String): Boolean {
    val location = absolute(path)
    return settings.blacklist.any {
      val directory = it.trimEnd('/')
      directory.isNotBlank() && (location.equals(directory, true) || location.startsWith("$directory/", true))
    }
  }

  fun blockedPaths(): List<String> {
    val prefix = absolute("") + "/"
    return settings.blacklist.filter { it.startsWith(prefix, true) }
      .map { it.substring(prefix.length).trimEnd('/') }.filter(::safePath)
  }

  fun uri(path: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, childId(path))
  private fun childId(path: String) = if (path.isEmpty()) rootId else "$rootId/$path"

  fun children(path: String) = list(path, true)
  fun entry(path: String) = list(path, false).singleOrNull() ?: throw PhoneFailure("directory_error")

  private fun list(path: String, children: Boolean): List<Entry> = storageCall("directory_error") {
    val query = if (children) DocumentsContract.buildChildDocumentsUriUsingTree(tree, childId(path))
      else uri(path)
    val result = mutableListOf<Entry>()
    val rows = if (Build.VERSION.SDK_INT >= 26) resolver.query(query, projection, Bundle.EMPTY, null)
      else resolver.query(query, projection, null, null, null)
    rows?.use { cursor ->
      requireLocal(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING) &&
        cursor.extras.getString(DocumentsContract.EXTRA_ERROR) == null, "directory_error")
      val columns = projection.map { cursor.getColumnIndexOrThrow(it) }
      while (cursor.moveToNext()) {
        val name = cursor.getString(columns[1])
        requireLocal(!name.isNullOrEmpty() && name != "." && name != ".." &&
          name.none { it in "/\\\u0000" }, "unsafe_path")
        val relative = if (children) child(path, name) else path
        requireLocal(cursor.getString(columns[0]) == childId(relative), "unsafe_path")
        result += Entry(
          relative, cursor.getString(columns[2]) == Document.MIME_TYPE_DIR, cursor.getInt(columns[3]),
          if (cursor.isNull(columns[4])) -1 else cursor.getLong(columns[4]), cursor.getLong(columns[5])
        )
      }
      requireLocal(result.size == cursor.count, "directory_error")
    } ?: throw PhoneFailure("directory_error")
    result
  }

  /**
   * Resolve each parent again under the tree grant. Refuse case aliases, hidden directories,
   * newly appeared .nomedia files and files in the directory chain.
   */
  fun resolve(path: String, create: Boolean, existing: Boolean): Entry? {
    requireLocal(safeDestination(path, prefixBytes), "unsafe_path")
    requireLocal(!blacklisted(path), "blocked_path")
    checkGrant()
    var parent = ""
    val parts = path.split('/')
    for ((index, part) in parts.withIndex()) {
      val listing = children(parent)
      requireLocal(listing.none { it.path.substringAfterLast('/').equals(".nomedia", true) }, "blocked_path")
      val next = child(parent, part)
      val matches = listing.filter { it.path.equals(next, ignoreCase = true) }
      requireLocal(matches.size <= 1 && (matches.isEmpty() || matches.first().path == next), "target_conflict")
      val found = matches.firstOrNull()
      if (index == parts.lastIndex) {
        if (existing) requireLocal(found != null && !found.directory, "source_changed")
        else requireLocal(found == null, "target_conflict")
        return found
      }
      if (found == null) {
        requireLocal(create, "source_changed")
        val made = DocumentsContract.createDocument(resolver, uri(parent), Document.MIME_TYPE_DIR, part)
        requireLocal(made == uri(next), "target_conflict")
      } else {
        requireLocal(found.directory, "target_conflict")
        if (!existing) requireLocal(found.canCreate, "permission_denied")
      }
      parent = next
    }
    throw PhoneFailure("unsafe_path")
  }
}
