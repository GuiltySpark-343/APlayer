package remix.myplayer.sync

import java.io.IOException
import java.util.Locale
import kotlinx.serialization.Serializable
import remix.myplayer.sync.storage.extension
import remix.myplayer.sync.storage.formats
import remix.myplayer.sync.storage.safeDestination

class SyncProblem(val reason: String) : IOException(reason)

@Serializable
data class Transfer(val file: SyncFile, val path: String) {
  val audio get() = file.kind == "audio"
  fun proposal() = Proposal(path, file.size, file.sha256)
}

@Serializable
data class Note(val path: String, val reason: String)

@Serializable
data class PendingBatch(val id: String, val slots: List<Transfer>)

@Serializable
data class ImportEntry(val source: SyncFile, val local: Published, val audioHash: String? = null)

@Serializable
data class SyncHistory(
  val initialized: Boolean = false,
  val audio: Set<String> = emptySet(),
  val seen: Set<String> = emptySet(),
  val paths: Map<String, String> = emptyMap(),
  val lyrics: Set<String> = emptySet(),
  val batch: PendingBatch? = null,
  val indexing: List<ImportEntry> = emptyList(),
  val additions: List<ImportEntry> = emptyList(),
  val problem: String? = null,
  val interrupted: Boolean = false,
  val publishing: ImportEntry? = null,
  val checkpoint: TransferCheckpoint? = null,
  val indexIssues: List<Note> = emptyList()
) {
  val pendingCount get() = indexing.size + if (publishing != null) 1 else 0

  fun observed(files: List<SyncFile>): SyncHistory {
    val audioById = files.filter { it.kind == "audio" }.associate { it.id to it.sha256 }
    return copy(seen = seen + files.map { file ->
      if (file.kind == "audio") file.sha256 else file.lyricKey(audioById[file.audioId])
    })
  }

  fun record(
    files: List<SyncFile>, initialDone: Boolean, source: List<SyncFile> = files
  ): SyncHistory {
    val songs = files.filter { it.kind == "audio" }
    val sidecars = files.filter { it.kind == "lyrics" }.map { lyric ->
      val track = source.firstOrNull { it.id == lyric.audioId }?.sha256
        ?: paths.entries.firstOrNull { it.key.substringBeforeLast('.') == lyric.relativePath.key().substringBeforeLast('.') }?.value
      lyric.lyricKey(track)
    }
    return copy(
      initialized = initialized || initialDone,
      audio = audio + songs.map { it.sha256 },
      paths = paths + songs.associate { it.relativePath.key() to it.sha256 },
      lyrics = lyrics + sidecars
    )
  }
}

internal fun String.key() = lowercase(Locale.ROOT)
private fun SyncFile.lyricKey(audioHash: String?) = (audioHash ?: relativePath.key()) + "#" + sha256
private fun SyncFile.lyricPath() = relativePath.substringBeforeLast('.') + ".lrc"

data class SongVersions(val computer: SyncFile, val phone: SyncFile) {
  val key get() = computer.sha256 + ":" + phone.sha256
}

data class SyncPlan(
  val initial: Boolean,
  val computerSongs: Int,
  val phoneSongs: Int,
  val computerDuplicates: Int,
  val phoneDuplicates: Int,
  val common: Int,
  val phoneOnly: Int,
  val downloads: List<Transfer>,
  val uploads: List<Transfer>,
  val restore: List<Transfer>,
  val review: List<Note>,
  val skipped: List<Note>,
  val matched: List<SyncFile>,
  val versions: List<SongVersions>,
  val chosen: Set<String>,
  val onlyOnPhone: List<SyncFile>
) {
  val downloadBytes get() = downloads.sumOf { it.file.size }
  val uploadBytes get() = uploads.sumOf { it.file.size }
}

/** Plan without opening either endpoint. A hash identifies bytes, a path only identifies a destination. */
object SyncPlanner {
  private val reserved = Regex("(?i)^(con|prn|aux|nul|conin\\$|conout\\$|(?:com|lpt)[0-9¹²³])$")
  private val punctuation = Regex("[\\p{P}\\p{Z}\\s]+")
  private fun valid(path: String): Boolean {
    if (path.isBlank() || path.length > 4096 || path.substringAfterLast('/').substringBeforeLast('.').isBlank()) return false
    return path.split('/').all { piece ->
      piece.isNotBlank() && piece.length <= 255 && !piece.startsWith('.') &&
        !piece.endsWith(' ') && !piece.endsWith('.') &&
        !reserved.matches(piece.substringBefore('.').trimEnd()) &&
        piece.none { it.code < 32 || it in "\\:*?\"<>|" }
    }
  }

  private fun trackKey(f: SyncFile): String? {
    fun normal(text: String?) = text.orEmpty().key().replace(punctuation, "")
    val artist = normal(f.artist)
    val title = normal(f.title)
    return if (artist.isBlank() || title.isBlank() || (f.durationMs ?: 0L) <= 0) null else "$artist\u0000$title"
  }

  private fun parents(path: String): Sequence<String> = sequence {
    var i = path.indexOf('/')
    while (i >= 0) {
      yield(path.substring(0, i))
      i = path.indexOf('/', i + 1)
    }
  }

  private class Index(val files: List<SyncFile>) {
    val songs = files.filter { it.kind == "audio" }
    val audio = songs.groupBy { it.sha256 }
    val paths = files.associateBy { it.relativePath.key() }
    val lyrics = files.filter { it.kind == "lyrics" }.associateBy { it.audioId }
    val collisions = files.groupBy { it.targetPath.key() }.filterValues { group ->
      group.map { it.sha256 }.distinct().size > 1
    }.keys
    val stems = songs.associateBy { it.relativePath.substringBeforeLast('.').key() }
    val versions = songs.groupBy { trackKey(it) }
    fun alternative(f: SyncFile): SyncFile? {
      val key = trackKey(f) ?: return null
      return versions[key]?.firstOrNull { other ->
        f.sha256 != other.sha256 && kotlin.math.abs(f.durationMs!! - other.durationMs!!) <= 2000
      }
    }

    fun representative(copies: List<SyncFile>, hidden: (String) -> Boolean): SyncFile {
      val visible = copies.filterNot { hidden(it.relativePath) }
      return visible.firstOrNull { it.id in lyrics } ?: visible.firstOrNull() ?: copies.first()
    }
  }

  fun compare(
    remote: Manifest,
    phone: PhoneSnapshot,
    history: SyncHistory,
    chosen: Set<String> = emptySet()
  ): SyncPlan {
    if (!remote.complete) throw SyncProblem("computer_incomplete")
    if (!phone.complete) throw SyncProblem("phone_incomplete")
    val pc = Index(remote.files)
    val mobile = Index(phone.files)
    val downloads = mutableListOf<Transfer>()
    val uploads = mutableListOf<Transfer>()
    val restore = mutableListOf<Transfer>()
    val review = linkedSetOf<Note>()
    val skipped = linkedSetOf<Note>()
    val matched = mutableListOf<SyncFile>()
    val blocked = phone.blocked.map { it.trimEnd('/').key() }.toSet()
    val occupied = phone.occupied.map { it.key() }.toSet() + mobile.paths.keys
    val directories = phone.directories.associateBy { it.key() }
    val pcOccupied = pc.paths.keys + remote.issues.map { it.relativePath.key() }
    val conflictPhones = mutableSetOf<String>()
    val first = !history.initialized
    val versions = linkedMapOf<String, SongVersions>()
    val taken = (occupied + directories.keys + pcOccupied + (remote.files + phone.files).map { it.targetPath.key() })
      .mapTo(mutableSetOf()) { it.substringBeforeLast('.') }

    fun excluded(path: String): Boolean {
      val key = path.key()
      return "" in blocked || key in blocked || parents(key).any { it in blocked }
    }

    fun offer(file: SyncFile, dest: String, list: MutableList<Transfer>, sending: Boolean): Boolean {
      val name = dest.key()
      val index = if (sending) mobile else pc
      val occupiedPaths = if (sending) pcOccupied else occupied
      val reason = when {
        excluded(if (sending) file.relativePath else dest) -> "hidden"
        !valid(dest) || (!sending && !safeDestination(dest, phone.prefixBytes)) -> "invalid_name"
        name in index.collisions -> "target_conflict"
        !sending && name in directories -> "occupied"
        !sending && parents(dest).any { parent ->
          directories[parent.key()]?.let { it != parent } == true
        } -> "target_conflict"
        name in occupiedPaths || parents(name).any { it in occupiedPaths } -> "occupied"
        else -> null
      }
      if (reason == null) {
        list.add(Transfer(file, dest))
        return true
      }
      if (reason == "hidden") skipped.add(Note(dest, reason)) else review.add(Note(dest, reason))
      return false
    }

    fun offerSong(source: SyncFile, index: Index, list: MutableList<Transfer>, sending: Boolean) {
      if (!offer(source, source.targetPath, list, sending)) return
      index.lyrics[source.id]?.let { lyric ->
        offer(lyric, source.targetPath.substringBeforeLast('.') + ".lrc", list, sending)
      }
    }

    // With explicit consent create a second version. Neither endpoint's existing name is touched.
    fun versionCopy(source: SyncFile, index: Index, sending: Boolean) {
      val items = if (sending) uploads else downloads
      if (items.any { it.file.sha256 == source.sha256 }) return
      val label = if (sending) "APlayer" else "PC"
      val original = source.targetPath.substringBeforeLast('.')
      var stem = "$original ($label)"
      var n = 2
      while (stem.key() in taken) stem = "$original ($label ${n++})"
      taken.add(stem.key())
      val dest = "$stem." + source.targetPath.substringAfterLast('.')
      if (!offer(source, dest, items, sending)) return
      index.lyrics[source.id]?.let { offer(it, "$stem.lrc", items, sending) }
    }

    fun different(song: SyncFile, other: SyncFile?, path: String) {
      if (other != null && other.kind == "audio" && !excluded(other.relativePath) && !excluded(song.targetPath)) {
        val pair = SongVersions(song, other)
        versions[pair.key] = pair
        if (pair.key in chosen) {
          if (song.sha256 !in mobile.audio) versionCopy(song, pc, false)
          if (first && other.sha256 !in pc.audio) versionCopy(other, mobile, true)
          return
        }
      }
      review.add(Note(path, "different_version"))
    }

    for ((hash, copies) in pc.audio) {
      val song = pc.representative(copies, ::excluded)
      val existing = mobile.audio[hash]
      if (existing != null) {
        matched.addAll(copies)
        val to = existing.firstOrNull { it.relativePath.key() == song.targetPath.key() && !excluded(it.relativePath) }
          ?: mobile.representative(existing, ::excluded)
        if (excluded(to.relativePath)) {
          skipped.add(Note(to.relativePath, "hidden"))
          continue
        }
        val pcLyrics = pc.lyrics[song.id]
        val phoneLyrics = mobile.lyrics[to.id]
        when {
          pcLyrics != null && phoneLyrics != null -> {
            if (pcLyrics.sha256 != phoneLyrics.sha256) review.add(Note(to.lyricPath(), "different_lyrics"))
            else matched.add(pcLyrics)
          }
          pcLyrics != null -> {
            val key = pcLyrics.lyricKey(song.sha256)
            val output = if (key in history.lyrics || key in history.seen) restore else downloads
            offer(pcLyrics, to.lyricPath(), output, false)
          }
          first && phoneLyrics != null -> offer(phoneLyrics, song.lyricPath(), uploads, true)
        }
        continue
      }
      val onPhone = mobile.paths[song.targetPath.key()] ?: mobile.paths[song.relativePath.key()]
        ?: mobile.stems[song.relativePath.substringBeforeLast('.').key()]
      val similar = mobile.alternative(song)
      val old = history.paths[song.relativePath.key()]
      if (excluded(song.targetPath)) {
        skipped.add(Note(song.targetPath, "hidden"))
      } else if (onPhone != null || similar != null || (old != null && old != hash)) {
        val candidates = listOfNotNull(onPhone, similar).distinctBy { it.sha256 }
        if (candidates.isEmpty()) different(song, null, song.relativePath)
        for (other in candidates) {
          different(song, other, song.relativePath)
          conflictPhones.add(other.sha256)
        }
      } else {
        if (hash in history.seen && hash !in history.audio) review.add(Note(song.relativePath, "deferred"))
        offerSong(song, pc, if (hash in history.audio || hash in history.seen) restore else downloads, false)
      }
    }

    val uniqueLocal = mobile.audio.keys - pc.audio.keys
    if (first) for (hash in uniqueLocal) {
      val song = mobile.representative(mobile.audio.getValue(hash), ::excluded)
      if (hash in conflictPhones) continue
      val other = pc.paths[song.targetPath.key()] ?: pc.stems[song.relativePath.substringBeforeLast('.').key()]
        ?: pc.alternative(song)
      if (other != null) {
        different(other, song, song.relativePath)
        continue
      }
      offerSong(song, mobile, uploads, true)
    }
    skipped.addAll(phone.issues.map { Note(it.relativePath, it.code) })
    skipped.addAll(remote.issues.filter { it.code != "extension_mismatch" }.map { Note(it.relativePath, it.code) })

    // The receiver must have exactly one song for this sibling LRC, including newly planned files.
    fun resolve(items: List<Transfer>, source: Index, receiver: Index, existing: Set<String>): List<Transfer> {
      if (items.isEmpty()) return emptyList()
      val byName = items.groupBy { it.path.key() }
      val invalid = mutableSetOf<String>()
      for (name in byName.keys) {
        for (prefix in parents(name)) {
          if (prefix in byName) {
            invalid.add(prefix)
            invalid.add(name)
          }
        }
      }
      val safe = byName.mapNotNull { (name, group) ->
        if (name in invalid || group.map { it.file.sha256 }.distinct().size > 1) {
          review.add(Note(group.first().path, "target_conflict"))
          null
        } else group.first()
      }
      val planned = safe.filter { it.audio }.associate { it.path.key() to it.file.sha256 }
      val audioPaths = (existing.filter { it.extension() in formats } + planned.keys)
        .groupBy { it.substringBeforeLast('.') }
      val sourceHashes = source.songs.associate { it.id to it.sha256 }
      return safe.filter { item ->
        if (item.audio) return@filter true
        val owner = audioPaths[item.path.key().substringBeforeLast('.')]?.singleOrNull()
        val hash = planned[owner] ?: receiver.paths[owner]?.sha256
        val unique = hash != null && hash == sourceHashes[item.file.audioId]
        if (!unique) review.add(Note(item.path, "unmatched_lyrics"))
        unique
      }.sortedBy { if (it.audio) 0 else 1 }
    }
    val down = resolve(downloads, pc, mobile, occupied)
    val up = resolve(uploads, mobile, pc, pcOccupied)
    val recovery = resolve(restore, pc, mobile, occupied)
    return SyncPlan(first, pc.audio.size, mobile.audio.size,
      pc.songs.size - pc.audio.size, mobile.songs.size - mobile.audio.size, (pc.audio.keys intersect mobile.audio.keys).size,
      uniqueLocal.size, down, up, recovery, review.toList(), skipped.toList(), matched, versions.values.toList(),
      chosen.intersect(versions.keys), uniqueLocal.map { mobile.representative(mobile.audio.getValue(it), ::excluded) }
        .filterNot { excluded(it.relativePath) })
  }
}
