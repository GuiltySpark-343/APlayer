package remix.myplayer.sync.storage

import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.util.LruCache
import java.io.FileDescriptor
import java.io.FileInputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import remix.myplayer.sync.PhoneFailure
import remix.myplayer.sync.PhoneSnapshot
import remix.myplayer.sync.RemoteIssue
import remix.myplayer.sync.SyncFile

private val unsupported = setOf("mflac", "mflac0", "mgg", "ncm", "qmc", "ape", "wma", "aac",
  "alac", "aiff", "aif", "wv", "dsf", "dff", "amr")

private data class Stamp(
  val device: Long, val inode: Long, val size: Long, val changed: Long, val nanos: Long
)

private data class Verified(val stamp: Stamp, val sha256: String, val format: String, val tags: Tags?)

// A path/size/mtime cache would miss same-length edits with restored timestamps. Require the
// opened file's identity and high resolution change time. Keep only verified entries in process.
private val cache = LruCache<String, Verified>(2048)

private fun stamp(fd: FileDescriptor): Stamp? {
  if (Build.VERSION.SDK_INT < 27) return null
  return try {
    val stat = Os.fstat(fd)
    if (stat.st_ino == 0L || stat.st_ctim.tv_nsec == 0L || stat.st_ctime <= 0) null
    else Stamp(stat.st_dev, stat.st_ino, stat.st_size, stat.st_ctim.tv_sec, stat.st_ctim.tv_nsec)
  } catch (_: Exception) {
    null
  }
}

internal fun GrantedTree.read(uri: android.net.Uri): FileInputStream =
  ParcelFileDescriptor.AutoCloseInputStream(
    resolver.openFileDescriptor(uri, "r") ?: throw PhoneFailure("read_error")
  )

internal suspend fun GrantedTree.inspect(entry: Entry, row: Indexed?, hashOnly: Boolean): SyncFile {
  val path = entry.path
  val document = uri(path)
  val id = document.toString()
  val lyrics = path.extension() == "lrc"
  val invalid = if (lyrics) "invalid_lyrics" else "invalid_audio"
  if (entry.size == 0L || (lyrics && entry.size > MAX_LYRICS)) throw PhoneFailure(invalid)
  return read(document).use { input ->
    val before = stamp(input.fd)
    val size = input.channel.size()
    requireLocal(entry.size < 0 || entry.size == size, "source_changed")
    val cached = before?.let { cache.get(id)?.takeIf { it.stamp == before && it.stamp.size == size } }
    val format = cached?.format ?: MusicProbe(input, size).format(lyrics) ?: throw PhoneFailure(invalid)
    val hash = cached?.sha256 ?: input.digest(size, coroutineContext)
    val tags = cached?.tags ?: if (!hashOnly && !lyrics && row?.tags?.artist == null) readTags(input.fd) else null
    if (before != null) {
      requireLocal(before == stamp(input.fd), "source_changed")
      cache.put(id, Verified(before, hash, format, tags))
    } else {
      requireLocal(entry == entry(path), "source_changed")
    }
    val target = if (format == path.extension()) path else path.substringBeforeLast('.') + "." + format
    if (hashOnly) return@use SyncFile(id, path, target, "audio", format, size, hash)
    SyncFile(
      id, path, target, if (lyrics) "lyrics" else "audio", format, size, hash,
      row?.tags?.title ?: tags?.title, row?.tags?.artist ?: tags?.artist,
      row?.tags?.album ?: tags?.album, row?.tags?.duration ?: tags?.duration
    )
  }
}

internal suspend fun GrantedTree.snapshot(progress: (Int) -> Unit): PhoneSnapshot {
  val indexed = media()
  val pending = ArrayDeque<String>()
  val candidates = mutableListOf<SyncFile>()
  val occupied = sortedSetOf<String>()
  val directories = sortedSetOf<String>()
  val blocked = blockedPaths().toSortedSet()
  val privateStems = mutableSetOf<String>()
  val issues = mutableListOf<RemoteIssue>()
  var complete = true
  var visited = 0
  pending.add("")
  while (pending.isNotEmpty()) {
    coroutineContext.ensureActive()
    val folder = pending.removeLast()
    var excludedFolder = blocked.any { folder.equals(it, true) || folder.startsWith("$it/", true) }
    val listing = try {
      children(folder)
    } catch (ex: PhoneFailure) {
      if (!excludedFolder) complete = false
      if (folder.isNotEmpty()) blocked += folder
      issues += RemoteIssue(folder, ex.reason)
      continue
    }
    if (listing.any { it.path.substringAfterLast('/').equals(".nomedia", true) }) {
      requireLocal(folder.isNotEmpty(), "blocked_path")
      excludedFolder = true
      if (blocked.add(folder)) issues += RemoteIssue(folder, "blocked_path")
    }
    for (entry in listing) {
      coroutineContext.ensureActive()
      val path = entry.path
      // Android creates this cache under Music even on a completely clean library.
      if (entry.directory && path.substringAfterLast('/').equals(".thumbnails", true)) {
        blocked += path
        continue
      }
      if (entry.directory) {
        directories += path
        pending.add(path)
      } else occupied += path
      val row = indexed[path]
      val hidden = excludedFolder || path.substringAfterLast('/').startsWith('.') ||
        blacklisted(path) || excluded(row)
      if (hidden) {
        if (!excludedFolder) {
          blocked += path
          issues += RemoteIssue(path, "blocked_path")
        }
        // A private song's content hash prevents the same bytes being restored at a different
        // path. Never include its tags, lyrics, or a recording in transfer candidates.
        if (entry.directory || path.extension() !in formats) continue
        privateStems += path.substringBeforeLast('.').lowercase()
        if (row?.music == false) continue
      }
      val reason = when {
        !hidden && !safePath(path) -> "unsafe_path"
        entry.directory -> continue
        path.extension() in unsupported -> "unsupported_audio"
        path.extension() !in formats && path.extension() != "lrc" -> continue
        else -> null
      }
      if (reason != null) {
        blocked += path
        issues += RemoteIssue(path, reason)
        continue
      }
      try {
        val file = storageCall("read_error") { inspect(entry, row, hidden) }
        candidates += file
        if (!hidden && file.targetPath != file.relativePath) issues += RemoteIssue(path, "extension_mismatch")
      } catch (ex: PhoneFailure) {
        if (!hidden && ex.reason != "invalid_lyrics" && ex.reason != "invalid_audio") complete = false
        blocked += path
        issues += RemoteIssue(path, ex.reason)
      }
      progress(++visited)
    }
  }
  val files = candidates.sortedBy { it.relativePath }
  val audio = files.filter { it.kind == "audio" }
    .groupBy { it.relativePath.substringBeforeLast('.').lowercase() }
  files.groupBy { it.targetPath.lowercase() }.values.filter { it.size > 1 }.forEach {
    issues += RemoteIssue(it.first().targetPath, "target_conflict")
  }
  val matched = files.mapNotNull { file ->
    if (file.kind != "lyrics") return@mapNotNull file
    val stem = file.relativePath.substringBeforeLast('.').lowercase()
    if (stem in privateStems) {
      blocked += file.relativePath
      issues += RemoteIssue(file.relativePath, "blocked_path")
      return@mapNotNull null
    }
    val songs = audio[stem]
    if (songs?.size == 1) file.copy(audioId = songs.single().id) else {
      issues += RemoteIssue(file.relativePath, if (songs == null) "unmatched_lyrics" else "target_conflict")
      null
    }
  }
  checkGrant()
  return PhoneSnapshot(matched, occupied, blocked, available(), complete,
    issues.sortedWith(compareBy({ it.relativePath }, { it.code })), directories, prefixBytes)
}
