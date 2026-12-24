package remix.myplayer.ui.screen.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import remix.myplayer.data.db.room.entity.PlayList
import remix.myplayer.data.model.audio.Song
import remix.myplayer.sync.ImportedSong

class LibraryFilterTest {
  private fun track(id: Long, path: String) =
    Song.Local(id, "test", "test", "album", 1, "artist", 2, 180_000, path, 17, "2003", "", "", 0)

  private val a = "/storage/card/Music/2019加油"
  private val b = "/storage/phone/Music/2019加油"
  private val c = "$a/2023"
  private val tracks = listOf(
    track(7, "$a/EP/a.mp3"), track(6, "/storage/phone/Music/EP/2025.mp3"),
    track(5, "$b/a.mp3"), track(4, "$c/disc/b.flac"), track(3, "$a/c.mp3"),
    track(2, "/storage/2020-E12D/Music/x.mp3")
  )
  private val library = LibraryCatalog(tracks)

  @Test fun nearestYearHasItsOwnPathAndNameEvenWhenTheVolumeOrParentYearMatches() {
    val page = library.browse()
    assertEquals(listOf(c, a, b), page.years.map { it.directory.path })
    assertEquals(listOf("2023", "2019加油", "2019加油"), page.years.map { it.directory.name })
    assertEquals(listOf(7L, 3L), library.browse(LibraryFilter(setOf(a))).songs.map { it.id })
    assertEquals(listOf(5L), library.browse(LibraryFilter(setOf(b))).songs.map { it.id })
    assertEquals(listOf(7L, 6L, 5L, 4L, 3L, 2L), page.songs.map { it.id })
  }

  @Test fun remoteItemsCannotJoinADeviceFolderEvenIfTheirPathLooksLocal() {
    val remote = Song.Remote("remote", "$a/EP/a.mp3", "", "")
    val page = LibraryCatalog(tracks + remote).browse(LibraryFilter(setOf(a)))
    assertEquals(listOf(7L, 3L), page.songs.map { it.id })
  }

  @Test fun pinsSurviveSortingAndNeverReorderThePlaybackListOrConflateVolumes() {
    val pinned = setOf(b, "/gone")
    val page = library.browse(pinned = pinned)
    assertEquals(listOf(b, c, a), page.years.map { it.directory.path })
    assertEquals(listOf(b, c, a), LibraryCatalog(tracks.reversed()).browse(pinned = pinned).years.map { it.directory.path })
    assertEquals(tracks, page.songs)
    assertEquals(listOf(c, a, b), library.browse().years.map { it.directory.path })
  }

  @Test fun yearsAreAUnionThatIntersectsTheLastBatchAndOnlyTheActualFavoritePlaylist() {
    val playlists = listOf(
      PlayList(3, "Favorites", arrayListOf(7L, 6L), 1),
      PlayList(1, "renamed", arrayListOf(3L, 4L, 5L, 6L, 5L), 2)
    )
    val imports = setOf(
      ImportedSong(7, "$a/EP/a.mp3", 17), ImportedSong(5, "$b/a.mp3", 17),
      ImportedSong(3, "$a/c.mp3", 17), ImportedSong(6, "/storage/phone/Music/EP/2025.mp3", 17)
    )
    val filter = LibraryFilter(setOf(a, b), recent = true, favorites = true)
    val page = library.browse(filter, playlists, imports)
    assertEquals(listOf(5L, 3L), page.songs.map { it.id })
    assertEquals(listOf(6L, 5L, 4L, 3L),
      library.browse(LibraryFilter(favorites = true), playlists).songs.map { it.id })
    assertEquals(tracks, library.browse(LibraryFilter(), playlists, imports).songs)
    assertTrue(library.browse(filter, playlists.dropLast(1), imports).songs.isEmpty())
    assertTrue(library.browse(filter, playlists, emptySet()).songs.isEmpty())
    assertTrue(library.browse(LibraryFilter(setOf("/missing"))).songs.isEmpty())
  }

  @Test fun reusedMediaIdsAndMovedOrResizedFilesCannotBecomeRecent() {
    val imports = setOf(
      ImportedSong(5, "$a/EP/a.mp3", 17), ImportedSong(3, "$a/c.mp3", 20),
      ImportedSong(1, "$b/a.mp3", 17)
    )
    assertTrue(library.browse(LibraryFilter(recent = true), imports = imports).songs.isEmpty())
  }
}
