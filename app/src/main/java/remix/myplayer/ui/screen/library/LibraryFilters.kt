package remix.myplayer.ui.screen.library

import remix.myplayer.data.db.room.entity.PlayList
import remix.myplayer.data.model.audio.Song
import remix.myplayer.sync.ImportedSong
import remix.myplayer.util.YearDirectory
import remix.myplayer.util.yearDirectory

internal data class LibraryFilter(
  val folders: Set<String> = emptySet(),
  val recent: Boolean = false,
  val favorites: Boolean = false
) {
  val active get() = folders.isNotEmpty() || recent || favorites
}

internal data class YearShelf(
  val directory: YearDirectory,
  val cover: Song,
  val pinned: Boolean = false,
  val location: String? = null
)

/** Skip shared parents, then show the shortest unique suffix left for each homonym. */
private fun locations(directories: List<YearDirectory>): Map<YearDirectory, String> {
  val parents = directories.associateWith { it.path.substringBeforeLast('/').split('/').asReversed() }
  val first = parents.values.first()
  val shared = first.indices.takeWhile { index ->
    parents.values.all { it.getOrNull(index) == first[index] }
  }.size
  val labels = mutableMapOf<YearDirectory, String>()
  for (depth in 1..parents.values.maxOf { it.size } - shared) {
    val candidates = parents.mapValues { (_, path) ->
      path.drop(shared).take(depth).asReversed().joinToString("/").ifEmpty { "/" }
    }
    val counts = candidates.values.groupingBy { it }.eachCount()
    for ((directory, label) in candidates) {
      if (counts[label] == 1) labels.getOrPut(directory) { label }
    }
    if (labels.size == directories.size) break
  }
  return labels
}

internal data class LibraryPage(
  val years: List<YearShelf> = emptyList(),
  val songs: List<Song> = emptyList(),
  val filter: LibraryFilter = LibraryFilter()
)

/** Build the directory index once per library scan. A filter must never rearrange playback order. */
internal class LibraryCatalog(private val songs: List<Song>) {
  private val paths = HashMap<String, String>()
  private val years: List<YearShelf>

  init {
    val covers = mutableMapOf<YearDirectory, Song>()
    for (song in songs) {
      if (!song.isLocal()) continue
      val directory = yearDirectory(song.data) ?: continue
      paths[song.data] = directory.path
      covers.getOrPut(directory) { song }
    }
    val labels = mutableMapOf<YearDirectory, String>()
    for (group in covers.keys.groupBy { it.name }.values) {
      if (group.size > 1) labels.putAll(locations(group))
    }
    years = covers.map { (directory, song) ->
      YearShelf(directory, song, location = labels[directory])
    }.sortedWith(compareByDescending<YearShelf> { it.directory.year }.thenBy { it.directory.path })
  }

  fun browse(
    filter: LibraryFilter = LibraryFilter(),
    playlists: List<PlayList> = emptyList(),
    imports: Set<ImportedSong> = emptySet(),
    pinned: Set<String> = emptySet()
  ): LibraryPage {
    val shelves = if (pinned.isEmpty()) years else years.map {
      it.copy(pinned = it.directory.path in pinned)
    }.sortedByDescending { it.pinned }
    val favorites = if (filter.favorites) playlists.firstOrNull { it.isFavorite() }?.audioIds?.toSet() else null
    val visible = if (!filter.active) songs else songs.filter { song ->
      (filter.folders.isEmpty() || (song.isLocal() && paths[song.data] in filter.folders)) &&
        (!filter.favorites || favorites?.contains(song.id) == true) &&
        (!filter.recent || (song.isLocal() && ImportedSong(song) in imports))
    }
    return LibraryPage(shelves, visible, filter)
  }
}
