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

/** Called after transfer verification or a successful retry of MediaStore indexing, never on publication. */
internal suspend fun SyncState.visibleImports(
  connection: SyncConnection, history: SyncHistory, library: () -> List<Song>
): List<Song> {
  if (!history.initialized || history.interrupted || history.problem != null ||
    history.checkpoint != null || history.publishing != null) return emptyList()

  val pending = history.indexing.mapTo(hashSetOf()) { it.local.path }
  val entries = history.additions.mapNotNullTo(hashSetOf()) { entry ->
    val local = entry.local
    val source = entry.source
    if (source.kind != "audio" || source.sha256 !in history.audio || local.path in pending ||
      source.size <= 0 || local.absolutePath.isNullOrBlank()) return@mapNotNullTo null
    val id = local.mediaId?.takeIf { it > 0 } ?: return@mapNotNullTo null
    ImportedSong(id, local.absolutePath, source.size)
  }
  if (entries.isEmpty()) return emptyList()
  val visible = library().filter { it.isLocal() && ImportedSong(it) in entries }
  currentCoroutineContext().ensureActive()
  if (visible.isNotEmpty()) rememberImports(connection, visible.mapTo(mutableSetOf(), ::ImportedSong))
  return visible
}
