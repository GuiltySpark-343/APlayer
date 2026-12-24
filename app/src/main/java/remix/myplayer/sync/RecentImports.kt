package remix.myplayer.sync

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import remix.myplayer.data.model.audio.Song

/** MediaStore IDs alone can be reused, including after a card has been replaced. */
@Serializable
internal data class ImportedSong(val id: Long, val path: String, val size: Long) {
  constructor(song: Song) : this(song.id, song.data, song.size)
}

/**
 * Only tracks from the latest visible batch are exposed. Keep the origin of each item in
 * the engine's current additions, including unindexed items and retries across restarts.
 */
@Serializable
internal data class ImportReceipt(
  val tracks: Set<ImportedSong> = emptySet(),
  val batch: Long = 0,
  val origins: Map<String, Long> = emptyMap(),
  val pending: Set<String> = emptySet()
) {
  // A restored download can reuse both the path and hash of a removed, unindexed file.
  // A later DAILY retry overwrites the restore checkpoint. Retire this origin now, but
  // keep the visible tracks and batch until verification succeeds.
  fun withoutOrigin(entry: ImportEntry): ImportReceipt {
    val key = entry.originKey()
    if (key !in origins && key !in pending) return this
    return copy(origins = origins - key, pending = pending - key)
  }

  fun updated(
    candidates: Map<String, ImportedSong?>,
    visible: Set<ImportedSong>,
    beforeTransfer: SyncHistory?,
    stillWaiting: Set<String>
  ): ImportReceipt {
    val carried = when {
      beforeTransfer == null -> null // Offline refresh of this batch.
      // Interrupted additions also include fresh restores to previously indexed paths.
      // Only items still pending at the last successful update can belong to an older batch.
      beforeTransfer.interrupted -> {
        // Also handle checkpoints saved before restore publication retired the old origin.
        val restored = beforeTransfer.checkpoint?.restoreIds.orEmpty()
        beforeTransfer.additions.mapNotNullTo(hashSetOf()) { entry ->
          entry.originKey().takeIf { it in pending && entry.source.id !in restored }
        }
      }
      else -> beforeTransfer.indexing.mapTo(hashSetOf()) { it.originKey() }
    }
    val next = maxOf(batch, origins.values.maxOrNull() ?: 0) + 1
    var newest = batch
    val songs = tracks.toMutableSet()
    val batches = mutableMapOf<String, Long>()
    for ((key, song) in candidates) {
      // A restore can download the same bytes to the same path again. Reuse an origin
      // only for a carried receipt or an offline retry, never for a new download.
      val origin = if (carried == null || key in carried) origins[key] ?: next else next
      batches[key] = origin
      if (song == null || song !in visible || origin < newest) continue
      if (origin > newest) {
        songs.clear()
        newest = origin
      }
      songs.add(song)
    }
    return ImportReceipt(songs, newest, batches, stillWaiting)
  }
}

// The verified bytes and target path are stable before and after MediaStore assigns an ID.
private fun ImportEntry.originKey() = source.sha256 + "/" + local.path

/** Called after transfer verification or a successful retry of MediaStore indexing, never on publication. */
internal suspend fun SyncState.visibleImports(
  connection: SyncConnection,
  history: SyncHistory,
  beforeTransfer: SyncHistory? = null,
  library: () -> List<Song>
): List<Song> {
  if (!history.initialized || history.interrupted || history.problem != null ||
    history.checkpoint != null || history.publishing != null) return emptyList()

  val pendingPaths = history.indexing.mapTo(hashSetOf()) { it.local.path }
  val pending = hashSetOf<String>()
  val candidates = mutableMapOf<String, ImportedSong?>()
  for (entry in history.additions) {
    val source = entry.source
    if (source.kind != "audio" || source.sha256 !in history.audio || source.size <= 0) continue
    val local = entry.local
    val key = entry.originKey()
    if (local.path in pendingPaths) pending.add(key)
    candidates[key] = if (key in pending || local.absolutePath.isNullOrBlank() ||
      local.mediaId == null || local.mediaId <= 0) null
    else ImportedSong(local.mediaId, local.absolutePath, source.size)
  }
  if (candidates.isEmpty()) return emptyList()

  val indexed = candidates.values.filterNotNullTo(hashSetOf())
  val visible = if (indexed.isEmpty()) emptyList() else library().filter { it.isLocal() && ImportedSong(it) in indexed }
  currentCoroutineContext().ensureActive()
  rememberImports(connection) {
    it.updated(candidates, visible.mapTo(hashSetOf(), ::ImportedSong), beforeTransfer, pending)
  }
  return visible
}
