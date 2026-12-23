package remix.myplayer.sync.storage

import android.Manifest
import android.content.ContentUris
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import android.provider.MediaStore.Audio.Media
import android.system.Os
import android.system.StructStat
import java.io.File
import java.io.FileDescriptor
import java.io.FileNotFoundException
import java.util.IdentityHashMap
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver

internal const val AUTHORITY = "com.android.externalstorage.documents"

/** Robolectric's default fstat returns zero for every inode. Model file identity across rename. */
@Implements(Os::class)
class TestFileIdentity {
  companion object {
    private val descriptors = IdentityHashMap<FileDescriptor, Long>()

    @JvmStatic @Implementation
    fun fstat(fd: FileDescriptor): StructStat =
      StructStat(7L, if (fd.valid()) descriptors[fd] ?: 0L else 0L,
        0, 1L, 0, 0, 0L, 0L, 0L, 0L, 0L, 0L, 0L)

    fun open(file: File, mode: String, inode: Long): ParcelFileDescriptor =
      ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode)).also {
        descriptors[it.fileDescriptor] = inode
      }
  }
}

internal fun Context.register(authority: String, provider: ContentProvider) {
  provider.attachInfo(this, ProviderInfo().also {
    it.authority = authority
    it.exported = true
    it.grantUriPermissions = true
    if (authority == AUTHORITY) {
      it.readPermission = Manifest.permission.MANAGE_DOCUMENTS
      it.writePermission = Manifest.permission.MANAGE_DOCUMENTS
    }
  })
  ShadowContentResolver.registerProviderInternal(authority, provider)
}

/** A local tree with opaque URIs, backed exclusively by JUnit's temporary folder. */
internal class TestDocuments(val root: File, val base: String = "收藏") : DocumentsProvider() {
  val rootId = "primary:$base"
  val tree: Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, rootId)
  val absolute = Environment.getExternalStorageDirectory().absolutePath + "/" + base
  var canCreate = true
  var unreadable: String? = null
  var foreignId: String? = null
  var nextListing: (() -> Unit)? = null
  var renamedTo: String? = null
  var afterMove: ((File) -> Unit)? = null
  var noIdentity = false
  private var sequence = 1L
  private val inodes = mutableMapOf<File, Long>()
  // Windows locks a file opened by ParcelFileDescriptor. Keep open writer data separate
  // from directory entries to model Android's rename/unlink behavior with a live descriptor.
  private val backing = mutableMapOf<File, File>()

  fun open(file: File, mode: String): ParcelFileDescriptor {
    if ('w' in mode) backing.getOrPut(file) {
      file.copyTo(File.createTempFile("writer", ".bin", root.parentFile), overwrite = true)
    }
    return TestFileIdentity.open(backing[file] ?: file, mode,
      if (noIdentity) 0L else inodes.getOrPut(file) { ++sequence })
  }

  fun substitute(file: File, content: ByteArray) {
    backing.remove(file)
    inodes[file] = ++sequence
    file.writeBytes(content)
  }

  fun move(file: File, target: File) {
    check(!target.exists())
    val held = backing.remove(file)
    if (held != null) {
      held.copyTo(target)
      check(file.delete())
    } else check(file.renameTo(target))
    inodes[target] = inodes.remove(file) ?: ++sequence
    afterMove?.invoke(target)
  }

  fun file(path: String) = File(root, path).apply { parentFile?.mkdirs() }
  private fun path(id: String): File {
    require(id == rootId || id.startsWith("$rootId/"))
    return File(root, id.removePrefix(rootId).removePrefix("/")).also {
      require(it.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()))
    }
  }

  private fun id(file: File) = if (file == root) rootId
    else rootId + "/" + file.relativeTo(root).invariantSeparatorsPath

  override fun onCreate() = true
  override fun isChildDocument(parent: String, child: String) = child.startsWith("$parent/")
  override fun queryRoots(projection: Array<out String>?) = MatrixCursor(projection!!)

  private fun rows(projection: Array<out String>?, paths: List<File>): Cursor {
    val columns = projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID)
    return MatrixCursor(columns).apply {
      for (file in paths) addRow(columns.map {
        when (it) {
          Document.COLUMN_DOCUMENT_ID -> if (file.name == foreignId) "primary:other/file" else id(file)
          Document.COLUMN_DISPLAY_NAME -> file.name
          Document.COLUMN_MIME_TYPE -> if (file.isDirectory) Document.MIME_TYPE_DIR else "application/octet-stream"
          Document.COLUMN_FLAGS -> if (file.isDirectory) {
            if (canCreate) Document.FLAG_DIR_SUPPORTS_CREATE else 0
          } else Document.FLAG_SUPPORTS_WRITE or Document.FLAG_SUPPORTS_RENAME or Document.FLAG_SUPPORTS_DELETE
          Document.COLUMN_SIZE -> file.length()
          Document.COLUMN_LAST_MODIFIED -> file.lastModified()
          else -> null
        }
      })
    }
  }

  override fun queryDocument(documentId: String, projection: Array<out String>?) =
    rows(projection, listOf(path(documentId)).filter { it.exists() })

  override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
    val dir = path(parentDocumentId)
    if (dir.name == unreadable) throw SecurityException("Denied")
    nextListing?.also { nextListing = null }?.invoke()
    return rows(projection, dir.listFiles()?.toList()?.sortedByDescending { it.name } ?: throw FileNotFoundException())
  }

  override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
    val file = path(documentId)
    if (file.name == unreadable) throw FileNotFoundException()
    return open(file, mode)
  }

  override fun createDocument(parent: String, mime: String, name: String): String {
    val file = path("$parent/$name")
    check(if (mime == Document.MIME_TYPE_DIR) file.mkdir() else file.createNewFile())
    return id(file)
  }

  override fun renameDocument(documentId: String, displayName: String): String {
    val file = path(documentId)
    val target = path(documentId.substringBeforeLast('/') + "/" + (renamedTo ?: displayName))
    move(file, target)
    return id(target)
  }

  override fun deleteDocument(documentId: String) {
    check(path(documentId).delete())
  }
}

internal class TestMedia(val docs: TestDocuments) : ContentProvider() {
  val rows = mutableListOf<ContentValues>()
  var normalizeOnRelease: String? = null
  var normalizeOnRename: String? = null

  fun track(path: String, id: Long, music: Boolean = true, artist: String? = null) {
    rows += ContentValues().apply {
      put(Media.DATA, docs.absolute + "/" + path)
      put(Media._ID, id)
      put(Media.IS_MUSIC, if (music) 1 else 0)
      put(Media.ARTIST, artist)
      put(Media.DURATION, 74000L)
    }
  }

  override fun onCreate() = true
  override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor =
    MatrixCursor(projection!!).apply {
      val requestedId = uri.lastPathSegment?.toLongOrNull()
      for (row in rows) {
        if (requestedId != null && row.getAsLong(Media._ID) != requestedId) continue
        addRow(projection.map { row.get(it) })
      }
    }

  override fun getType(uri: Uri): String? = null
  private fun row(uri: Uri) = rows.single { it.getAsLong(Media._ID) == ContentUris.parseId(uri) }
  private fun file(row: ContentValues): File {
    val folder = row.getAsString(Media.RELATIVE_PATH)
    require(folder.startsWith(docs.base + "/"))
    val path = folder.removePrefix(docs.base + "/") + row.getAsString(Media.DISPLAY_NAME)
    require(!path.contains(".."))
    return docs.file(path)
  }

  override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
    docs.open(file(row(uri)), mode)

  override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int {
    val row = row(uri)
    check(file(row).delete())
    rows.remove(row)
    return 1
  }

  override fun insert(uri: Uri, values: ContentValues?): Uri {
    val row = ContentValues(values!!)
    check(row.getAsInteger(Media.IS_PENDING) == 1)
    check(file(row).createNewFile())
    val id = 1234L + rows.size
    row.put(Media._ID, id)
    rows += row
    return ContentUris.withAppendedId(uri, id)
  }

  override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
    val row = row(uri)
    val source = file(row)
    row.putAll(values!!)
    if (values.containsKey(Media.DISPLAY_NAME)) normalizeOnRename?.let { row.put(Media.DISPLAY_NAME, it) }
    if (values.getAsInteger(Media.IS_PENDING) == 0) {
      normalizeOnRelease?.let { row.put(Media.DISPLAY_NAME, it) }
    }
    val target = file(row)
    if (source != target) docs.move(source, target)
    row.put(Media.DATA, docs.absolute + "/" + target.relativeTo(docs.root).invariantSeparatorsPath)
    row.put(Media.IS_MUSIC, 1)
    return 1
  }
}
