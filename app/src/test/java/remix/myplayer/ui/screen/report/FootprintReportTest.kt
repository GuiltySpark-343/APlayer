package remix.myplayer.ui.screen.report

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.FileProvider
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import remix.myplayer.ReportTest
import remix.myplayer.data.db.room.AppDatabase
import remix.myplayer.data.db.room.event
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.data.prefs.ThemePrefs
import remix.myplayer.repo.AlbumColorRepository
import remix.myplayer.repo.PlayEventRepoImpl
import remix.myplayer.repo.PlayListRepoImpl
import remix.myplayer.ui.component.report.LocalReduceMotion
import remix.myplayer.ui.component.report.StoryPager
import remix.myplayer.ui.nav.LocalNavController
import remix.myplayer.ui.nav.RouteAnnualReportStory
import remix.myplayer.ui.nav.annualReportDestination
import remix.myplayer.ui.nav.annualReportRoute
import remix.myplayer.ui.screen.setting.SettingScreen
import remix.myplayer.ui.theme.AppTheme
import remix.myplayer.ui.theme.Appearance
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.ProvideAppFontScale
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.theme.contrastRatio
import remix.myplayer.ui.theme.report.LocalReportTokens
import remix.myplayer.ui.theme.report.reportTokensFor
import remix.myplayer.viewmodel.AnnualReportViewModel
import java.io.File
import java.util.Calendar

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
    mount(2021, startWithStory, scale)
    assertEquals(2021, model.state.value.report?.year)
  }

  private fun mount(requested: Int?, startWithStory: Boolean = false, scale: Float = 1f) {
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
          composable("home") { if (requested == null) SettingScreen() else Text("home") }
          composable(RouteAnnualReportStory) {
            AnnualReportScreen(startWithStory = true, viewModel = model)
          }
          annualReportDestination { year ->
            ProvideAppFontScale(scale) { AnnualReportScreen(year, startWithStory, model) }
          }
        }
      }
      LaunchedEffect(nav) { if (requested != null) nav.navigate(annualReportRoute(requested)) }
    }
    if (requested == null) compose.onNodeWithText("年度听歌报告").performClick()
    awaitResult { !model.state.value.loading }
    compose.waitForIdle()
  }

  private fun back() = compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }

  @Test fun storyCoverAndOverviewKeepReadableTypeOverRenderedArtwork() {
    val report = runBlocking {
      repository.record(event("first").copy(year = 2021, audioId = null))
      repository.annualReport(2021)
    }
    val pages = StoryPages.visible(report)
    val story = ReportStory.analyze(report)
    val palette = listOf(0xff0044ff.toInt())
    val look = mutableStateOf(AppTheme())
    val page = mutableStateOf(0)
    lateinit var view: View
    compose.setContent {
      view = LocalView.current
      CompositionLocalProvider(
        LocalReportTokens provides reportTokensFor(palette, look.value),
        LocalTheme provides look.value,
        LocalReduceMotion provides true
      ) {
        StoryPager(1) {
          renderStoryPage(page.value, report, story, context, model, palette, emptyMap(), pages)
        }
      }
    }
    val failures = mutableListOf<String>()
    for (skin in Skin.entries.filterNot { it == Skin.CLASSIC }) {
      for (mode in listOf(ThemePrefs.DARK, ThemePrefs.LIGHT)) for (index in 0..1) {
        compose.runOnIdle {
          look.value = AppTheme(theme = mode, appearance = Appearance(skin = skin))
          page.value = index
        }
        val image = compose.runOnIdle {
          Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        val tokens = reportTokensFor(palette, look.value)
        val inks = listOf(tokens.textPrimary, tokens.accent, tokens.textSecondary, tokens.textFooter)
        // Sample the actual rendered margins, outside the text and the pager dots.
        val lowest = (1..18).minOf { point ->
          val bg = Color(image.getPixel(4, image.height * point / 20))
          inks.minOf { contrastRatio(it, bg) }
        }
        image.recycle()
        if (lowest < 4.5) failures += "$skin $mode $index $lowest"
      }
    }
    assertTrue(failures.joinToString(), failures.isEmpty())
  }

  @Test fun themedSettingsOpensTheStoryAndReturnsThroughItAfterChangingSkin() {
    runBlocking { repository.record(event("latest").copy(year = 2025, audioId = null)) }
    mount(null)
    compose.onNodeWithText("查看全部数据").assertIsDisplayed().performClick()
    compose.onNodeWithText("2025").assertIsSelected()
    compose.runOnIdle { theme.value = Skin.CLASSIC }
    back()
    compose.onNodeWithText("查看全部数据").assertIsDisplayed()
    back()
    compose.onNodeWithText("年度听歌报告").assertIsDisplayed()
  }

  // Robolectric on Windows gives FileProvider host paths outside its Android storage root.
  // Replace just the URI mapping. The app still writes the JSONL and starts the chooser.
  @Implements(FileProvider::class, isInAndroidSdk = false)
  class ExportProvider {
    companion object {
      @JvmStatic @Implementation
      fun getUriForFile(context: Context, authority: String, file: File): Uri {
        assertEquals(context.packageName + ".fileprovider", authority)
        assertEquals(File(context.getExternalFilesDir(null), "play_event"), file.parentFile)
        assertTrue(file.exists())
        return Uri.Builder().scheme("content").authority(authority).appendPath(file.name).build()
      }
    }
  }

  @Test @Config(shadows = [ExportProvider::class])
  fun storyFromSettingsCanExportTheCurrentYearWithSongAddedOnly() {
    theme.value = Skin.CLASSIC
    val year = Calendar.getInstance().get(Calendar.YEAR)
    runBlocking { repository.record(event("added").copy(year = year, eventType = "song_added")) }
    mount(null)
    assertAddedExport(year)
  }

  @Test @Config(shadows = [ExportProvider::class])
  fun selectedYearWithOnlySongAddedCanExportWithoutSwitchingToNewestPlayback() {
    runBlocking {
      repository.record(event("added").copy(year = 2021, eventType = "song_added"))
      repository.record(event("later").copy(year = 2025, audioId = null))
    }
    mount(2021)
    assertAddedExport(2021)
    assertEquals(2, runBlocking { db.playEventDao().countAll() })
  }

  @Test fun missingYearKeepsTheImportActionWithoutOfferingAnEmptyExport() {
    runBlocking { repository.record(event("other").copy(year = 2025, audioId = null)) }
    mount(2021)
    compose.onNodeWithText("2021").assertIsSelected()
    compose.onNodeWithText("导入 JSONL").assertIsDisplayed()
    compose.onNodeWithText("导出 JSONL").assertDoesNotExist()
  }

  private fun assertAddedExport(year: Int) {
    compose.onNodeWithText(year.toString()).assertIsSelected()
    compose.onNodeWithText("$year 年暂无听歌记录").assertIsDisplayed()
    compose.onNodeWithText("导入 JSONL").assertIsDisplayed()
    compose.onNodeWithText("生成年度歌单").assertDoesNotExist()
    compose.onNodeWithText("分享卡片").assertDoesNotExist()
    compose.onNodeWithText("清除播放统计数据").assertDoesNotExist()
    compose.onNodeWithText("导出 JSONL").assertIsDisplayed().performClick()
    awaitResult { model.state.value.exportRequestId == 1 }
    compose.waitForIdle()
    val chooser = shadowOf(compose.activity).nextStartedActivity
    assertEquals(Intent.ACTION_CHOOSER, chooser.action)
    val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
    assertEquals(Intent.ACTION_SEND, send.action)
    assertEquals("application/jsonl", send.type)
    assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    val uri = send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
    assertEquals("play-events-$year.jsonl", uri.lastPathSegment)
    val file = File(context.getExternalFilesDir(null), "play_event/play-events-$year.jsonl")
    val row = file.readLines().single()
    assertTrue(row.contains("\"eventType\":\"song_added\""))
    assertTrue(row.contains("\"eventId\":\"added\""))
    assertEquals(year, model.state.value.year)
  }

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
