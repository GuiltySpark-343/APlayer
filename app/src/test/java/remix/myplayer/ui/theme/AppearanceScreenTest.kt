package remix.myplayer.ui.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import remix.myplayer.ReportTest
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.data.prefs.ThemePrefs
import remix.myplayer.ui.nav.LocalNavController
import remix.myplayer.ui.nav.RouteAppearance
import remix.myplayer.ui.nav.RouteSetting
import remix.myplayer.ui.screen.home.LibraryTitle
import remix.myplayer.ui.screen.playing.PlayPauseButton
import remix.myplayer.ui.screen.setting.AppearanceScreen
import remix.myplayer.ui.screen.setting.SettingScreen
import remix.myplayer.ui.widget.app.MiniPlayerControls
import remix.myplayer.ui.widget.library.ModeHeader
import remix.myplayer.ui.widget.library.SongListHeader

@Config(qualifiers = "en")
class AppearanceScreenTest : ReportTest() {
  @get:Rule val compose = createComposeRule()

  private fun controller(): ThemeController {
    val context = RuntimeEnvironment.getApplication()
    return ThemeControllerImpl(ThemePrefs(context, SettingPrefs(context)))
  }

  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @Test fun shuffleAndSelectedLayoutIconsAreVisibleWhenCustomColorsMatchThePage() {
    val settings = controller()
    lateinit var view: View
    compose.setContent {
      view = LocalView.current
      CompositionLocalProvider(LocalTheme provides settings.appTheme) {
        Column {
          SongListHeader(listOf(Song.EMPTY_SONG))
          ModeHeader(grid = settings.appTheme.isLight, onClick = {})
        }
      }
    }
    val hidden = mutableListOf<String>()
    for (color in listOf(Color.White, Color.Black)) {
      compose.runOnIdle {
        settings.black = true
        settings.dark = if (color == Color.White) ThemePrefs.ALWAYS_OFF else ThemePrefs.ALWAYS_ON
        settings.setSecondary(color)
      }
      val image = compose.runOnIdle {
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
      }
      val mode = if (color == Color.White) "ModeGrid" else "ModeList"
      for (icon in listOf("ListHeaderIcon", mode)) {
        val bounds = compose.onNodeWithContentDescription(icon, useUnmergedTree = true)
          .fetchSemanticsNode().boundsInRoot
        var visiblePixels = 0
        for (y in bounds.top.toInt() until bounds.bottom.toInt()) {
          for (x in bounds.left.toInt() until bounds.right.toInt()) {
            if (contrastRatio(Color(image.getPixel(x, y)), color) >= 3.0) visiblePixels++
          }
        }
        if (visiblePixels < 10) hidden += "$icon hidden on $color"
      }
      image.recycle()
    }
    assertTrue(hidden.joinToString(), hidden.isEmpty())
  }

  @Test fun narrowSyncEntryRetainsAnAccessibleActionAtLargeTextSize() {
    var checks = 0
    compose.setContent {
      ProvideAppFontScale(1.4f) {
        Box(Modifier.width(76.dp)) {
          LibraryTitle(true) { checks++ }
        }
      }
    }
    compose.onNodeWithContentDescription("Sync").assertIsDisplayed().performClick()
    compose.runOnIdle { assertEquals(1, checks) }
  }

  @Test fun switchingSkinsNeverInvokesPlaybackAndBothMiniPlayerActionsStayDistinct() {
    val controller = controller()
    val actions = mutableListOf<String>()
    compose.setContent {
      CompositionLocalProvider(LocalTheme provides controller.appTheme) {
        MiniPlayerControls(false, onPlayPause = { actions.add("toggle") }, onNext = { actions.add("next") })
      }
    }
    for (skin in Skin.entries) {
      compose.runOnIdle { controller.setAppearance(Appearance(skin = skin)) }
      compose.onNodeWithContentDescription("Play/Pause").assertIsDisplayed()
      compose.onNodeWithContentDescription("Next").assertIsDisplayed()
    }
    compose.runOnIdle { assertEquals(emptyList<String>(), actions) }
    compose.onNodeWithContentDescription("Play/Pause").performClick()
    compose.onNodeWithContentDescription("Next").performClick()
    compose.runOnIdle { assertEquals(listOf("toggle", "next"), actions) }
  }

  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @Config(qualifiers = "en-w360dp-h640dp-xhdpi")
  @Test fun fullAndMiniPlaybackButtonsKeepAllFourCornersInBothStates() {
    val skin = mutableStateOf(Skin.POP)
    val playing = mutableStateOf(false)
    lateinit var view: View
    compose.setContent {
      view = LocalView.current
      CompositionLocalProvider(LocalTheme provides AppTheme(appearance = Appearance(skin = skin.value))) {
        Column(Modifier.background(Color.Magenta)) {
          Row(Modifier.size(64.dp)) {
            PlayPauseButton(playing.value, 64.dp, null, 0) {}
          }
          MiniPlayerControls(playing.value, {}, {})
        }
      }
    }
    val clipped = mutableListOf<String>()
    for (look in listOf(Skin.POP, Skin.WHITE)) for (active in listOf(false, true)) {
      compose.runOnIdle {
        skin.value = look
        playing.value = active
      }
      val bitmap = compose.runOnIdle {
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
      }
      val label = if (active) "Pause" else "Play"
      for ((button, size) in listOf(label to 64.dp, "Play/Pause" to 40.dp)) {
        val control = compose.onNodeWithContentDescription(button).assertHasClickAction()
        if (button == "Play/Pause") control.assertTouchWidthIsEqualTo(48.dp)
        val center = control.fetchSemanticsNode().boundsInRoot.center
        // At 4.5dp from each edge the theme still paints a corner, a circle clips it.
        val inset = with(compose.density) { (size / 2 - 4.5.dp).toPx() }
        for (x in listOf(-inset, inset)) for (y in listOf(-inset, inset)) {
          val color = bitmap.getPixel((center.x + x).toInt(), (center.y + y).toInt())
          if (color == Color.Magenta.toArgb()) clipped += "$look $button $active ($x,$y)"
        }
      }
      bitmap.recycle()
    }
    assertTrue(clipped.joinToString(), clipped.isEmpty())
  }

  @Test fun themesAreDirectlyReachableFromSettings() {
    val settings = controller()
    compose.setContent {
      val nav = rememberNavController()
      CompositionLocalProvider(LocalNavController provides nav, LocalThemeController provides settings) {
        NavHost(nav, startDestination = RouteSetting) {
          composable(RouteSetting) { SettingScreen() }
          composable(RouteAppearance) { AppearanceScreen() }
        }
      }
    }
    compose.onNodeWithText("Themes & appearance").assertIsDisplayed().performClick()
    compose.onNodeWithText("Classic").assertIsSelected()
  }

  @Config(qualifiers = "zh-rCN-w320dp-h480dp")
  @Test fun compactChineseSelectorAtLargeTextSizeKeepsStylesIndependent() {
    val settings = controller()
    compose.setContent {
      CompositionLocalProvider(
        LocalNavController provides rememberNavController(),
        LocalThemeController provides settings,
        LocalTheme provides settings.appTheme
      ) {
        ProvideAppFontScale(1.4f) { APlayerTheme { AppearanceScreen() } }
      }
    }
    fun click(label: String) = compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().performClick()
    click("拾年")
    click("邮戳")
    click("专辑封面")
    click("宽幅")
    click("山岚")
    compose.onNodeWithText("宽幅").assertIsSelected()
    click("跟随主题")
    compose.runOnIdle {
      val saved = controller().appTheme.appearance
      assertEquals(PlayerLook.MOON, saved.resolvedPlayer)
      assertEquals(PhotoStyle.STAMP, saved.photo)
      assertEquals(CoverStyle.WIDE, saved.cover)
    }
  }

  @Test fun choosingAThemeKeepsAPinnedPlayerAndRestoreReturnsToOriginalAppearance() {
    val settings = controller()
    compose.setContent {
      CompositionLocalProvider(
        LocalNavController provides rememberNavController(),
        LocalThemeController provides settings,
        LocalTheme provides settings.appTheme
      ) {
        APlayerTheme { AppearanceScreen() }
      }
    }
    fun click(label: String) = compose.onNodeWithText(label).performScrollTo().performClick()
    click("Turntable")
    click("Amber")
    click("Night flight")
    click("Light")
    click("Player motion")
    compose.onNodeWithText("Turntable").assertIsSelected()
    compose.runOnIdle {
      val restored = controller().appTheme
      assertEquals(Skin.PULSE, restored.appearance.skin)
      assertEquals(PlayerLook.VINYL, restored.appearance.resolvedPlayer)
      assertEquals(VinylMaterial.AMBER, restored.appearance.vinyl)
      assertTrue(restored.isLight)
      assertFalse(restored.appearance.motion)
    }
    click("Restore Classic")
    compose.onNodeWithText("Classic").assertIsSelected()
    compose.onNodeWithText("Follow theme").assertIsSelected()
    compose.runOnIdle {
      val restored = controller().appTheme.appearance
      assertTrue(restored.isClassicPlayer)
      assertEquals(AppearanceMode.RECOMMENDED, restored.mode)
      assertEquals(VinylMaterial.AMBER, restored.vinyl)
      assertFalse(restored.motion)
    }
  }
}
