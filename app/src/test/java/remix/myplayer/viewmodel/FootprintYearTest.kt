package remix.myplayer.viewmodel

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import remix.myplayer.ReportTest
import remix.myplayer.data.db.room.AppDatabase
import remix.myplayer.data.db.room.dao.ReportOverrideDao
import remix.myplayer.data.db.room.entity.ReportOverride
import remix.myplayer.data.model.report.AnnualReport
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.repo.AlbumColorRepository
import remix.myplayer.repo.PlayEventRepoImpl
import remix.myplayer.repo.PlayEventRepository
import remix.myplayer.repo.PlayListRepoImpl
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
        return empty.copy(year = year)
      }
    },
    PlayListRepoImpl(context, db.playListDao(), SettingPrefs(context)),
    AlbumColorRepository(context, db.albumColorDao()),
    object : ReportOverrideDao by db.reportOverrideDao() {
      override suspend fun byYear(year: Int) = emptyList<ReportOverride>()
    },
    context
  )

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
