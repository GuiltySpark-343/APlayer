package remix.myplayer.repo

import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import remix.myplayer.ReportTest
import remix.myplayer.data.db.room.AppDatabase
import remix.myplayer.data.db.room.event
import remix.myplayer.data.model.audio.Song
import remix.myplayer.util.CanonicalIdProvider

class ListeningFootprintTest : ReportTest() {
  private val context = RuntimeEnvironment.getApplication()
  private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
  private val repository = PlayEventRepoImpl(db.playEventDao(), context)
  private val song = Song.Local(12, "track", "Song", "Album", 1, "Artist", 4, 200_000,
    "/storage/1234-5678/Music/2019 +/EP/track.flac", 17, "", null, null, 0)
  private val canonical = CanonicalIdProvider().canonicalId(song)

  @After fun close() = db.close()

  @Test fun exportAvailabilityCoversEveryEventTypeWithoutChangingTheListeningYears() = runBlocking {
    repository.record(event("added").copy(year = 2020, eventType = "song_added"))
    repository.record(event("played").copy(year = 2024))
    for (year in 2019..2025) {
      assertEquals(repository.eventsOf(year).isNotEmpty(), repository.hasEvents(year))
    }
    assertEquals(listOf(2024), repository.availableYears())
    assertEquals(2, db.playEventDao().countAll())
  }

  @Test fun reportsOnlyPlaybackForTheCanonicalSongAndNeverWritesEvents() = runBlocking {
    val other = song.copy(artist = "Other")
    val otherId = CanonicalIdProvider().canonicalId(other)
    val added = event("added").copy(canonicalId = canonical, year = 2020, eventType = "song_added")
    repository.record(added)
    assertTrue(repository.listeningFootprint(song).isEmpty())
    repository.record(event("few").copy(canonicalId = otherId, titleSnapshot = song.title, year = 2022))
    assertTrue(repository.listeningFootprint(song).isEmpty())
    repository.record(event("quarter", listened = 50_000).copy(canonicalId = canonical, audioId = null))
    repository.record(event("short", listened = 49_999).copy(canonicalId = canonical))
    repository.record(event("stream", duration = 0, listened = 120_000).copy(canonicalId = canonical, year = 2023))
    repository.record(event("stream-short", duration = 0, listened = 119_999).copy(canonicalId = canonical, year = 2023))
    val before = (2020..2024).map { repository.eventsOf(it) }
    repeat(2) {
      val rows = repository.listeningFootprint(song)
      assertEquals(listOf(2024, 2023), rows.map { it.year })
      assertEquals(listOf(2, 2), rows.map { it.plays })
      assertEquals(listOf(1, 1), rows.map { it.validPlays })
      assertEquals(listOf(2022), repository.listeningFootprint(other).map { it.year })
    }
    assertEquals(before, (2020..2024).map { repository.eventsOf(it) })
  }

  @Test fun usesActualAnnualScoreThenTimeOrderAndPreservesUnrankedCounts() = runBlocking {
    db.withTransaction {
      repository.record(event("target").copy(canonicalId = canonical))
      repository.record(event("longer", duration = 400_000, listened = 200_000))
      repository.record(event("higher", duration = 60_000, listened = 52_000))
      repeat(4) { repository.record(event("skip-$it", listened = 1_000).copy(canonicalId = "many")) }
      repository.record(event("tied").copy(canonicalId = canonical, year = 2023))
      repeat(10) { repository.record(event("tie-$it").copy(year = 2023)) }
      repository.record(event("old", listened = 4_000).copy(canonicalId = canonical, year = 2021))
      repeat(10) { repository.record(event("lead-$it").copy(year = 2021)) }
    }
    val rows = repository.listeningFootprint(song)
    assertEquals(listOf(2024, 2023, 2021), rows.map { it.year })
    assertEquals(3, rows.first().place)
    for (row in rows) {
      val top = repository.annualReport(row.year).topSongs
      assertEquals(top.indexOfFirst { it.canonicalId == canonical }.takeIf { it >= 0 }?.plus(1), row.place)
    }
    assertNull(rows.last().place)
    assertEquals(1, rows.last().plays)
    assertEquals(0, rows.last().validPlays)
  }

  @Test fun remoteUsesTheSameUriIdentityAsTheRecorder() = runBlocking {
    val remote = Song.Remote("Song", "https://example.invalid/music/2017/track", "", "")
    val key = CanonicalIdProvider().canonicalId(remote)
    repository.record(event("remote").copy(canonicalId = key))
    assertEquals(1, repository.listeningFootprint(remote).single().plays)
    assertTrue(repository.listeningFootprint(song).isEmpty())
  }
}
