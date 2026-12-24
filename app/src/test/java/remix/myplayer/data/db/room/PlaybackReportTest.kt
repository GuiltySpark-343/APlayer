package remix.myplayer.data.db.room

import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import remix.myplayer.ReportTest
import remix.myplayer.data.db.room.entity.PlayEvent
import remix.myplayer.repo.PlayEventRepoImpl
import remix.myplayer.ui.screen.report.ReportPoster
import remix.myplayer.ui.screen.report.ReportStory
import java.util.Calendar
import java.util.GregorianCalendar

class PlaybackReportTest : ReportTest() {
  private val context = RuntimeEnvironment.getApplication()
  private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
  private val repository = PlayEventRepoImpl(db.playEventDao(), context)

  @After
  fun close() = db.close()

  @Test
  fun listeningDaysCountDatesAcrossMonthsAndIgnoreOtherYearsAndAdditions() = runBlocking {
    repository.record(event("jan"))
    repository.record(event("jan-again"))
    repository.record(event("feb").copy(month = 2))
    repository.record(event("leap").copy(month = 2, day = 29))
    repository.record(event("other-year").copy(year = 2023, day = 5))
    repository.record(event("added").copy(eventType = "song_added", day = 6))

    val report = repository.annualReport(2024)
    assertEquals(3, report.listenedDays)
    assertEquals(listOf(2, 1, 1), report.dailyDistribution.map { it.plays })
    assertEquals(0, repository.annualReport(2025).listenedDays)
  }

  @Test
  fun recalculatingReportsAndImportingDuplicatesLeavesOldEventsIntact() = runBlocking {
    val original = event("saved", duration = 600_000, listened = 120_000).copy(
      id = 21, sessionId = "old-session", titleSnapshot = "Original", loopCount = 3
    )
    val previous = event("previous").copy(id = 22, year = 2023)
    repository.record(original)
    repository.record(previous)
    val duplicate = original.copy(id = 0, titleSnapshot = "Duplicate", listenedMs = 1)
    assertEquals(0, repository.importEvents(listOf(duplicate)))
    repeat(2) {
      assertEquals(1, repository.annualReport(2024).skippedPlays)
      assertEquals(1, repository.annualReport(2023).validPlays)
    }
    assertEquals(listOf(original), repository.eventsOf(2024))
    assertEquals(listOf(previous), repository.eventsOf(2023))
  }

  @Test
  fun yearRoundActivityIsNotCappedAt31() = runBlocking {
    for ((year, expected) in listOf(2026 to 365, 2028 to 366)) {
      val date = GregorianCalendar(year, Calendar.JANUARY, 1, 12, 0)
      db.withTransaction {
        repeat(expected) { index ->
          repository.record(event("$year-$index").copy(
            canonicalId = "same-song",
            year = year, month = date.get(Calendar.MONTH) + 1, day = date.get(Calendar.DAY_OF_MONTH),
            startedAt = date.timeInMillis, endedAt = date.timeInMillis + 100_000
          ))
          date.add(Calendar.DAY_OF_MONTH, 1)
        }
      }
      val report = repository.annualReport(year)
      assertEquals(expected, report.listenedDays)
      assertEquals(expected, report.plays)
    }
  }

  @Test
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  fun posterShowsActivityOnLeapDay() = runBlocking {
    repository.record(event("leap").copy(month = 2, day = 29))
    val report = repository.annualReport(2024)
    val story = ReportStory.analyze(report)
    val active = ReportPoster.render(context, report, story)
    val inactive = ReportPoster.render(context, report.copy(
      dailyDistribution = listOf(report.dailyDistribution.single().copy(listenedMs = 0))
    ), story)
    assertFalse("The Feb 29 heatmap cell must reflect listening time", active.sameAs(inactive))
  }

  @Test
  fun skippingTwoMinutesIntoTenMinutesCountsOnlyAsSkipButStillContributesToRanking() = runBlocking {
    repository.record(event("long", duration = 600_000, listened = 120_000))
    val report = repository.annualReport(2024)
    assertEquals(0, report.validPlays)
    assertEquals(1, report.skippedPlays)
    assertEquals(1, report.skipTop.single().skips)
    assertEquals(0.2, report.topSongs.single().playScore, 0.00001)
    assertEquals(1, report.plays)
    assertEquals(120_000L, report.listenMs)
  }

  @Test
  fun exactlyOneQuarterIsValidAndOnlyManualEarlyExitsAreSkips() = runBlocking {
    repository.record(event("quarter", duration = 200_000, listened = 50_000))
    repository.record(event("previous", duration = 200_000, listened = 49_999)
      .copy(endReason = "SKIP_TO_PREVIOUS"))
    repository.record(event("stop", duration = 200_000, listened = 49_999)
      .copy(endReason = "STOP"))
    val report = repository.annualReport(2024)
    assertEquals(1, report.validPlays)
    assertEquals(1, report.skippedPlays)
    assertEquals("previous", report.skipTop.single().canonicalId)
  }

  @Test
  fun unknownDurationUsesTwoMinutesForBothSkipQueriesAndValidCount() = runBlocking {
    repository.record(event("early", duration = 0, listened = 119_999))
    repository.record(event("valid", duration = 0, listened = 120_000))
    val report = repository.annualReport(2024)
    assertEquals(1, report.validPlays)
    assertEquals(1, report.skippedPlays)
    assertEquals("early", report.skipTop.single().canonicalId)
  }

  @Test
  fun allSkippedYearHasZeroRepeat() = runBlocking {
    repository.record(event("short", listened = 5_000))
    val report = repository.annualReport(2024)
    assertEquals(0, report.validPlays)
    assertEquals(0.0, ReportStory.analyze(report).repeat, 0.0)
  }
}

internal fun event(id: String, duration: Long = 200_000, listened: Long = 100_000): PlayEvent {
  val ratio = if (duration > 0) listened.toDouble() / duration else 0.0
  return PlayEvent(
    eventId = id, deviceId = "test", canonicalId = id, audioId = 42L,
    startedAt = 1_704_110_400_000L, endedAt = 1_704_110_400_000L + listened,
    durationMs = duration, listenedMs = listened, listenRatio = ratio, playScore = ratio,
    completed = false, source = "LIBRARY_CLICK", endReason = "SKIP_TO_NEXT",
    titleSnapshot = id, artistSnapshot = "Artist", albumSnapshot = "Album",
    genreSnapshot = "Jazz", sourceUri = null, contentHash = null, pathHint = null,
    year = 2024, month = 1, day = 1, hour = 12, weekday = 2
  )
}
