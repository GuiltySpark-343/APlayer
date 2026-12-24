package remix.myplayer.viewmodel

import android.os.Looper
import androidx.room.Room
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import remix.myplayer.ReportTest
import remix.myplayer.data.db.room.AppDatabase
import remix.myplayer.data.db.room.dao.ReportOverrideDao
import remix.myplayer.data.db.room.entity.ReportOverride
import remix.myplayer.data.db.room.event
import remix.myplayer.data.model.report.AnnualReport
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.repo.AlbumColorRepository
import remix.myplayer.repo.PlayEventRepoImpl
import remix.myplayer.repo.PlayEventRepository
import remix.myplayer.repo.PlayListRepoImpl
import java.io.File
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

class FootprintYearTest : ReportTest() {
  private val context = RuntimeEnvironment.getApplication()
  private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
  private val repository = PlayEventRepoImpl(db.playEventDao(), context)
  private val empty = runBlocking { repository.annualReport(2024) }

  @After fun close() = db.close()

  private var delayYear: Int? = null
  private var delayExport = false
  private var eventReads = 0
  private lateinit var pending: Continuation<Unit>

  private fun viewModel() = AnnualReportViewModel(
    object : PlayEventRepository by repository {
      override suspend fun availableYears() = listOf(2025, 2024, 2021)
      override suspend fun annualReport(year: Int): AnnualReport {
        if (delayYear == year) {
          delayYear = null
          // A slow query may finish even after cancellation.
          suspendCoroutine<Unit> { pending = it }
        }
        return empty.copy(year = year, plays = if (year in availableYears()) 1 else 0)
      }
      override suspend fun hasEvents(year: Int) = year == 2022 || year in availableYears()
      override suspend fun eventsOf(year: Int) = when (year) {
        2022 -> {
          eventReads++
          listOf(event("added").copy(year = year, eventType = "song_added"))
        }
        2024 -> {
          if (delayExport) suspendCoroutine<Unit> { pending = it }
          listOf(event("played"))
        }
        else -> emptyList()
      }
    },
    PlayListRepoImpl(context, db.playListDao(), SettingPrefs(context)),
    AlbumColorRepository(context, db.albumColorDao()),
    object : ReportOverrideDao by db.reportOverrideDao() {
      override suspend fun byYear(year: Int) = emptyList<ReportOverride>()
    },
    context
  )

  @Test fun openingYearWithoutPlaybackDoesNotLoadAllEventsToShowExport() {
    val model = viewModel()
    model.load(2022)
    assertTrue(model.state.value.canExport)
    assertEquals(0, eventReads)
  }

  @Test fun reloadingYearWithOnlySongAddedNeverJumpsToAnotherPlaybackYear() {
    val model = viewModel()
    model.load(2022)
    assertEquals(0, model.state.value.report?.plays)
    model.load()
    assertEquals(2022, model.state.value.year)
    assertEquals(2022, model.state.value.report?.year)
    assertEquals(2021, model.state.value.previousReport?.year)
  }

  @Test fun exportFilenameBelongsToTheRequestedEventsEvenAfterSwitchingYear() {
    val model = viewModel()
    model.load(2024)
    delayExport = true
    model.exportJsonl()
    model.selectYear(2025)
    pending.resume(Unit)
    runBlocking {
      withTimeout(10_000) {
        while (model.state.value.exportRequestId == 0) {
          shadowOf(Looper.getMainLooper()).idle()
          delay(10)
        }
      }
    }
    val file = File(context.getExternalFilesDir(null), "play_event/play-events-2024.jsonl")
    assertTrue(file.exists())
    assertTrue(file.readLines().single().contains("\"eventId\":\"played\""))
    assertEquals(2025, model.state.value.year)
  }

  @Test fun requestedYearWinsOverNewestAndRemainsSwitchable() {
    val model = viewModel()
    model.load(2024)
    assertEquals(2024, model.state.value.report?.year)
    assertEquals(2021, model.state.value.previousReport?.year)
    model.selectYear(2025)
    assertEquals(2025, model.state.value.report?.year)
    model.load()
    assertEquals(2025, model.state.value.report?.year)
  }

  @Test fun lateInitialLoadCannotReplaceManualSelection() {
    val model = viewModel()
    delayYear = 2025
    model.load()
    model.selectYear(2024)
    pending.resume(Unit)
    val state = model.state.value
    assertEquals(2024, state.year)
    assertEquals(2024, state.report?.year)
    assertEquals(2021, state.previousReport?.year)
  }

  @Test fun switchingYearsHidesUnrelatedResultsAndRejectsLateReports() {
    val model = viewModel()
    model.load()
    delayYear = 2024
    model.selectYear(2024)
    assertNull(model.state.value.report)
    model.selectYear(2021)
    pending.resume(Unit)
    assertEquals(2021, model.state.value.year)
    assertEquals(2021, model.state.value.report?.year)
    assertNull(model.state.value.previousReport)
  }
}
