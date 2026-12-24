package remix.myplayer.ui.screen.report

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import remix.myplayer.ReportTest
import remix.myplayer.data.db.room.AppDatabase
import remix.myplayer.data.db.room.event
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.data.prefs.ThemePrefs
import remix.myplayer.repo.AlbumColorRepository
import remix.myplayer.repo.PlayEventRepoImpl
import remix.myplayer.repo.PlayListRepoImpl
import remix.myplayer.ui.nav.LocalNavController
import remix.myplayer.ui.nav.annualReportDestination
import remix.myplayer.ui.nav.annualReportRoute
import remix.myplayer.ui.theme.AppTheme
import remix.myplayer.ui.theme.Appearance
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.ProvideAppFontScale
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.theme.report.reportTokensFor
import remix.myplayer.viewmodel.AnnualReportViewModel

@Config(qualifiers = "zh-rCN-w360dp-h760dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FootprintReportTest : ReportTest() {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val context = RuntimeEnvironment.getApplication()
  private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
  private val repository = PlayEventRepoImpl(db.playEventDao(), context)
  private val model = AnnualReportViewModel(
    repository, PlayListRepoImpl(context, db.playListDao(), SettingPrefs(context)),
    AlbumColorRepository(context, db.albumColorDao()), db.reportOverrideDao(), context
  )
  private val theme = mutableStateOf(Skin.RECORD)

  @After fun close() = db.close()

  private fun awaitResult(done: () -> Boolean) {
    // Room resumes the ViewModel via Android's main looper, paused in Robolectric.
    compose.waitUntil(timeoutMillis = 10_000) {
      shadowOf(Looper.getMainLooper()).idle()
      done()
    }
  }

  private fun enter(startWithStory: Boolean, scale: Float = 1f) {
    runBlocking {
      repository.record(event("first").copy(year = 2021, audioId = null))
      repository.record(event("latest").copy(year = 2025, audioId = null))
    }
    compose.setContent {
      val nav = rememberNavController()
      CompositionLocalProvider(
        LocalNavController provides nav,
        LocalTheme provides AppTheme(
          theme = if (theme.value.prefersDark) ThemePrefs.DARK else ThemePrefs.LIGHT,
          appearance = Appearance(skin = theme.value, motion = false)
        )
      ) {
        NavHost(nav, startDestination = "home") {
          composable("home") { Text("home") }
          annualReportDestination { year ->
            ProvideAppFontScale(scale) { AnnualReportScreen(year, startWithStory, model) }
          }
        }
      }
      LaunchedEffect(nav) { nav.navigate(annualReportRoute(2021)) }
    }
    awaitResult { !model.state.value.loading }
    assertEquals(2021, model.state.value.report?.year)
    compose.waitForIdle()
  }

  private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

  @Test @Config(qualifiers = "en-w320dp-h480dp")
  fun narrowEnglishYearAndMonthlyControlsRemainAccessible() {
    theme.value = Skin.WHITE
    enter(startWithStory = false, scale = 1.5f)
    compose.onNodeWithText("2021").assertIsSelected()
    compose.onNodeWithText("Time spent listening").assertIsDisplayed()
    compose.onNodeWithText("1 listening day").assertIsDisplayed()
    compose.onNodeWithText("1 play").assertIsDisplayed()
    compose.onNodeWithContentDescription("Share Card").assertIsDisplayed().performClick()
    awaitResult { model.state.value.posterBitmap != null }
    compose.onNodeWithText("Close").assertIsDisplayed().performClick()
    compose.onNodeWithText("Stories").assertIsDisplayed()
    compose.onNodeWithText("Time").assertIsSelected()
    compose.onNodeWithText("Plays").performClick()
    compose.onNodeWithText("Plays").assertIsSelected()
    compose.onNodeWithText("Stories").performClick()
    compose.onNodeWithText("View all data").assertIsDisplayed()
    compose.onNodeWithText("View all data").performClick()
    compose.onNodeWithText("2021").assertIsSelected()
  }

  @Test fun explicitYearManualSwitchAndStoryReturnUseOneNavigationEntry() {
    enter(startWithStory = false)
    compose.onNodeWithText("2021").assertIsSelected()
    compose.onNodeWithText("全年听歌时长").assertIsDisplayed()
    compose.onNodeWithText("次数").performClick()
    compose.onNodeWithText("次数").assertIsSelected()
    compose.onNodeWithText("2025").performClick()
    awaitResult { model.state.value.report?.year == 2025 }
    compose.onNodeWithText("2025").assertIsSelected()
    compose.onNodeWithText("年度故事").performClick()
    compose.onNodeWithText("查看全部数据").assertIsDisplayed()
    compose.runOnIdle { theme.value = Skin.MEMO }
    back()
    compose.onNodeWithText("2025").assertIsSelected()
    compose.onNodeWithText("年度故事").performClick()
    compose.onNodeWithText("查看全部数据").performClick()
    back()
    compose.onNodeWithText("home").assertIsDisplayed()
    assertEquals(2, runBlocking { db.playEventDao().countAll() })
  }

  @Test fun changingSkinRefreshesOnlyThePosterAndChangingYearDropsOldArt() {
    theme.value = Skin.RECORD
    enter(startWithStory = true)
    val old = model.state.value.report
    val first = reportTokensFor(emptyList(),
      AppTheme(appearance = Appearance(skin = Skin.MEMO)))
    val second = reportTokensFor(emptyList(),
      AppTheme(appearance = Appearance(skin = Skin.POP)))
    compose.runOnIdle { model.generatePoster(first) }
    awaitResult { model.state.value.posterBitmap != null }
    val bitmap = model.state.value.posterBitmap!!
    compose.runOnIdle { model.generatePoster(second) }
    awaitResult { model.state.value.posterTokens == second }
    assertFalse(bitmap.sameAs(model.state.value.posterBitmap!!))
    assertSame(old, model.state.value.report)
    compose.runOnIdle { model.selectYear(2025) }
    awaitResult { model.state.value.report?.year == 2025 }
    assertNull(model.state.value.posterBitmap)
  }

  @Test fun inlinePosterNeverOpensAnUnrequestedDialogInDataView() {
    theme.value = Skin.CLASSIC
    enter(startWithStory = true)
    awaitResult { model.state.value.posterBitmap != null }
    compose.onNodeWithText("查看全部数据").performClick()
    compose.onNodeWithText("关闭").assertDoesNotExist()
    compose.onNodeWithText("2021").assertIsSelected()
    compose.onNodeWithContentDescription("返回").performClick()
    compose.onNodeWithText("查看全部数据").assertIsDisplayed()
    back()
    compose.onNodeWithText("home").assertIsDisplayed()
  }
}
