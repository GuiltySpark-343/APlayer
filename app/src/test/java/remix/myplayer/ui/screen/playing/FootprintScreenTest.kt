package remix.myplayer.ui.screen.playing

import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.WindowCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import remix.myplayer.ReportTest
import remix.myplayer.data.db.room.dao.ListeningYear
import remix.myplayer.data.model.audio.Folder
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.prefs.ThemePrefs
import remix.myplayer.sync.SyncUi
import remix.myplayer.ui.nav.DetailScreenRoute
import remix.myplayer.ui.nav.PlayerReturnEffect
import remix.myplayer.ui.nav.RouteAnnualReport
import remix.myplayer.ui.nav.annualReportDestination
import remix.myplayer.ui.nav.annualReportRoute
import remix.myplayer.ui.nav.detailDestination
import remix.myplayer.ui.nav.navigateFromPlayer
import remix.myplayer.ui.screen.detail.detailTitle
import remix.myplayer.ui.screen.sync.AddedSheet
import remix.myplayer.ui.theme.APlayerTheme
import remix.myplayer.ui.theme.AppTheme
import remix.myplayer.ui.theme.Appearance
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.ProvideAppFontScale
import remix.myplayer.ui.theme.Skin
import remix.myplayer.viewmodel.PlayingScreenValue

@Config(qualifiers = "zh-rCN-w360dp-h640dp")
class FootprintScreenTest : ReportTest() {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private val path = "/storage/volume/Music/2019 加油/EP"
  private val folder = Folder("EP", 2, path)
  private val local = Song.Local(7, "track", "Track", "EP", 4, "Artist", 17, 200_000,
    "$path/track.mp3", 110, "2014", null, null, 0)

  @Test fun footprintWindowUsesTheAppBarContrastWithoutChangingTheHost() = checkSheet(footprint = true)

  @Test fun syncWindowUsesTheAppBarContrastWithoutChangingTheHost() = checkSheet(footprint = false)

  private fun checkSheet(footprint: Boolean) {
    val mode = mutableStateOf(ThemePrefs.DARK)
    fun Window.icons() = WindowCompat.getInsetsController(this, decorView)
    val host = compose.activity.window.icons()
    host.isAppearanceLightStatusBars = true
    compose.setContent {
      CompositionLocalProvider(LocalTheme provides AppTheme(
        theme = mode.value, appearance = Appearance(skin = Skin.MEMO)
      )) {
        if (footprint) FootprintSheet({}) { Text("history") } else AddedSheet(SyncUi(), {}, {})
      }
    }
    for (light in listOf(false, true, false)) {
      compose.runOnIdle { mode.value = if (light) ThemePrefs.LIGHT else ThemePrefs.DARK }
      compose.runOnIdle {
        val window = requireNotNull(ShadowDialog.getLatestDialog().window)
        assertEquals(light, window.icons().isAppearanceLightStatusBars)
        assertEquals(true, host.isAppearanceLightStatusBars)
      }
    }
  }

  @Config(qualifiers = "zh-rCN-w360dp-h760dp-xhdpi")
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @Test fun yearsLoadedDuringSheetOpeningRemainReachableAfterItSettles() {
    val loading = mutableStateOf<CompletableDeferred<List<ListeningYear>>?>(null)
    compose.setContent {
      CompositionLocalProvider(LocalTheme provides AppTheme(
        theme = ThemePrefs.DARK, appearance = Appearance(skin = Skin.MEMO)
      )) {
        APlayerTheme {
          loading.value?.let { years ->
            FootprintSheet({}) {
              FootprintContent(local, listOf(folder), { years.await() }, {}, {})
            }
          }
        }
      }
    }
    // Complete once during the entrance animation, then after the reopened sheet settles.
    for (delay in listOf(96L, 1000L)) {
      val years = CompletableDeferred<List<ListeningYear>>()
      compose.mainClock.autoAdvance = false
      compose.runOnIdle { loading.value = years }
      compose.mainClock.advanceTimeBy(delay)
      compose.runOnIdle {
        years.complete(listOf(2025, 2023, 2021).map { ListeningYear(it, 5, 4, 1) })
      }
      compose.mainClock.autoAdvance = true
      compose.onNodeWithText("2021").assertIsDisplayed()
      compose.runOnIdle { loading.value = null }
      compose.waitForIdle()
    }
  }

  @Test @Config(qualifiers = "zh-rCN-w320dp-h480dp")
  fun shortSheetsCanStillScrollToTheLastYearAfterLoading() {
    val years = CompletableDeferred<List<ListeningYear>>()
    compose.setContent {
      ProvideAppFontScale(1.5f) {
        FootprintSheet({}) {
          FootprintContent(local, listOf(folder), { years.await() }, {}, {})
        }
      }
    }
    compose.runOnIdle { years.complete((2025 downTo 2019).map { ListeningYear(it, 5, 4, 1) }) }
    compose.onNodeWithText("2019").performScrollTo().assertIsDisplayed()
  }

  @Test fun allThreePlayerActionsStayAvailable() {
    val events = mutableListOf<String>()
    compose.setContent {
      PlayerActions({ events += "dress" }, false, { events += "lyrics" }, { events += "history" })
    }
    for (text in listOf("歌词", "听歌足迹", "装扮")) {
      compose.onNodeWithText(text).assertIsDisplayed().performClick()
    }
    compose.runOnIdle { assertEquals(listOf("lyrics", "history", "dress"), events) }
  }

  @Test @Config(qualifiers = "en-w320dp-h480dp")
  fun compactActionsAreLabelledAndClickableAtLargeTextSizes() {
    val events = mutableListOf<String>()
    compose.setContent {
      ProvideAppFontScale(1.5f) {
        PlayerActions({ events += "dress" }, false, { events += "lyrics" }, { events += "history" })
      }
    }
    for (text in listOf("Lyrics", "Listening history", "Customize")) {
      compose.onNodeWithContentDescription(text).assertIsDisplayed().performClick()
    }
    compose.runOnIdle { assertEquals(listOf("lyrics", "history", "dress"), events) }
  }

  @Test fun actualParentAndListeningYearsStaySeparateEvenForAnUnrankedYear() {
    val events = mutableListOf<Any>()
    compose.setContent {
      CompositionLocalProvider(LocalTheme provides AppTheme(appearance = Appearance(skin = Skin.MEMO))) {
        ProvideAppFontScale(1.4f) {
          FootprintContent(local, listOf(folder, Folder("EP", 1, "/another/EP")),
            load = { listOf(ListeningYear(2025, 86, 77, 2), ListeningYear(2023, 13, 0, null)) },
            onFolder = { events += it }, onYear = { events += it })
        }
      }
    }
    compose.onNodeWithText("2019 加油").assertIsDisplayed()
    compose.onNodeWithText("EP").performScrollTo().performClick()
    compose.onNodeWithText("第 2 名").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("未进前十").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("13 条记录 · 0 次有效播放").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("2023").performScrollTo().performClick()
    compose.runOnIdle { assertEquals(listOf(folder, 2023), events) }
  }

  @Test fun invalidTrackNeverQueriesTheHistory() {
    var reads = 0
    compose.setContent {
      FootprintContent(Song.EMPTY_SONG, emptyList(), load = {
        reads++
        emptyList()
      }, onFolder = {}, onYear = {})
    }
    compose.onNodeWithText("暂时无法读取听歌记录").assertIsDisplayed()
    compose.runOnIdle { assertEquals(0, reads) }
  }

  @Test fun unavailableAndRemoteLocationsCannotLeakOrOpenUrisAndEmptyDiffersFromFailure() {
    val current = mutableStateOf<Song>(local)
    compose.setContent {
      FootprintContent(current.value, listOf(Folder("EP", 3, "/another/EP")),
        load = { if (it.isRemote()) error("offline") else emptyList() },
        onFolder = { error("unavailable") }, onYear = { error("unavailable") })
    }
    compose.onNodeWithText("暂时无法打开此目录").assertIsDisplayed()
    compose.onNodeWithText("这首歌还没有听歌记录").assertIsDisplayed()
    compose.runOnIdle { current.value = Song.Remote("https://example.invalid/Music", "https://example.invalid/Music", "", "") }
    compose.onNodeWithText("在线歌曲没有本地目录").assertIsDisplayed()
    compose.onNodeWithText("暂时无法读取听歌记录").assertIsDisplayed()
    compose.onNodeWithText("example.invalid", substring = true).assertDoesNotExist()
    compose.onNodeWithText("这首歌还没有听歌记录").assertDoesNotExist()
  }

  @Test fun detailRouteKeepsLiteralPercentEscapesAndNestedVolumeIdentity() {
    val source = Folder("EP%20 +&?", 3, "/storage/2222-3333/Music/2024 风/EP%20 +&?")
    lateinit var nav: NavHostController
    compose.setContent {
      nav = rememberNavController()
      NavHost(nav, startDestination = "home") {
        composable("home") { Text("home") }
        detailDestination { model ->
          Text(model.detailTitle())
          Text((model as Folder).path)
        }
      }
    }
    compose.runOnIdle { nav.navigate(DetailScreenRoute(folder = source)) }
    compose.onNodeWithText(source.path).assertIsDisplayed()
    compose.onNodeWithText(source.name!!).assertIsDisplayed()
    assertEquals("EP%20 +&?", source.copy(name = null).detailTitle())
    assertEquals("", local.detailTitle())
  }

  @Test fun requestedYearRouteHidesPlayerRestoresOnPopAndPreservesUnqualifiedEntry() {
    lateinit var nav: NavHostController
    val player = AnchoredDraggableState(PlayingScreenValue.Expanded, DraggableAnchors {
      PlayingScreenValue.Hidden at 640f
      PlayingScreenValue.Expanded at 0f
    })
    val restoration = StateRestorationTester(compose)
    restoration.setContent {
      nav = rememberNavController()
      PlayerReturnEffect(nav, player)
      NavHost(nav, startDestination = "home") {
        composable("home") { Text("home") }
        annualReportDestination { year -> Text(year?.toString() ?: "default") }
      }
    }
    compose.runOnIdle {
      nav.navigateFromPlayer { navigate(annualReportRoute(2021)) }
    }
    compose.onNodeWithText("2021").assertIsDisplayed()
    restoration.emulateSavedInstanceStateRestore()
    compose.onNodeWithText("2021").assertIsDisplayed()
    compose.runOnIdle {
      assertEquals(PlayingScreenValue.Hidden, player.currentValue)
      nav.popBackStack()
    }
    compose.onNodeWithText("home").assertIsDisplayed()
    compose.runOnIdle {
      assertEquals(PlayingScreenValue.Expanded, player.currentValue)
      nav.navigate(RouteAnnualReport)
    }
    compose.onNodeWithText("default").assertIsDisplayed()
  }
}
