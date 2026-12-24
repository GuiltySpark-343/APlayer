package remix.myplayer.ui.screen.playing

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.Config
import remix.myplayer.ReportTest
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.lyric.SimpleLyricLine
import remix.myplayer.ui.theme.AppTheme
import remix.myplayer.ui.theme.Appearance
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.PlayerLook
import remix.myplayer.ui.theme.ProvideAppFontScale
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.theme.VinylMaterial
import remix.myplayer.viewmodel.ArtworkRequest
import remix.myplayer.viewmodel.ArtworkSwatches
import remix.myplayer.viewmodel.PlaybackViewModel

@Config(qualifiers = "en")
class PlayerAppearanceScreenTest : ReportTest() {
  @get:Rule val compose = createComposeRule()

  @Config(qualifiers = "zh-rCN-w320dp-h480dp")
  @Test fun previewAtLargeTextSizeCanBeCancelledOrSavedWithItsDecoration() = checkEditor(landscape = false)

  @Config(qualifiers = "zh-rCN-w480dp-h320dp-land")
  @Test fun splitLandscapeEditorScrollsAndKeepsCompletionAndCancelReachable() = checkEditor(landscape = true)

  private fun checkEditor(landscape: Boolean) {
    val saved = Appearance(skin = Skin.MEMO)
    val editor = PlayerDressing().apply { begin(saved) }
    var result: Appearance? = null
    compose.setContent {
      CompositionLocalProvider(LocalTheme provides AppTheme(appearance = saved)) {
        ProvideAppFontScale(1.4f) {
          BoxWithConstraints(Modifier.fillMaxSize()) {
            val maxEditorHeight = maxHeight * .56f
            editor.draft?.let { draft ->
              val done = { editor.finish { result = it } }
              if (landscape) {
                Row(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                  Spacer(Modifier.weight(1f))
                  Spacer(Modifier.width(12.dp))
                  PlayerDressingControls(draft, editor::preview, editor::cancel, done,
                    Modifier.fillMaxHeight().weight(1f))
                }
              } else {
                PlayerDressingControls(draft, editor::preview, editor::cancel, done,
                  Modifier.heightIn(max = maxEditorHeight))
              }
            }
          }
        }
      }
    }
    fun click(label: String) = compose.onNodeWithText(label).performScrollTo().assertIsDisplayed().performClick()
    click("复古磁带")
    click("黑胶唱盘")
    click("海盐")
    compose.onNodeWithText("海盐").assertIsSelected()
    click("播放动效")
    compose.runOnIdle { assertNull(result) }
    compose.onNodeWithText("取消").assertIsDisplayed().performClick()
    compose.runOnIdle {
      assertNull(result)
      assertNull(editor.draft)
      editor.begin(saved)
    }
    click("黑胶唱盘")
    click("琥珀")
    compose.onNodeWithText("完成").assertIsDisplayed().performClick()
    compose.runOnIdle { assertEquals(saved.copy(player = PlayerLook.VINYL, vinyl = VinylMaterial.AMBER), result) }
  }

  @Test fun scrollingSuspendsFollowUntilExplicitReturnAndTranslatedLinesStillSeek() {
    val lines = List(24) { SimpleLyricLine(it * 1000L, "Line $it", "Translation $it") }
    val time = mutableLongStateOf(500)
    var sought = -1L
    compose.setContent {
      CompositionLocalProvider(LocalTheme provides AppTheme(appearance = Appearance(skin = Skin.FLOW))) {
        LyricContainer(Modifier.fillMaxSize().testTag("lyrics"), lines, time.longValue,
          rawDuration = 24000L, offset = 500L, fontScale = 1f, animate = false,
          onSeek = { sought = it })
      }
    }
    compose.onNodeWithText("Translation 1").assertIsDisplayed()
    compose.onNodeWithTag("lyrics").performTouchInput { swipeUp() }
    compose.runOnIdle { time.longValue = 20500L }
    compose.mainClock.advanceTimeBy(3500)
    compose.onNodeWithText("Current line").assertIsDisplayed().performClick()
    compose.onNodeWithText("Current line").assertDoesNotExist()
    compose.onNodeWithText("Translation 21").assertIsDisplayed().performClick()
    compose.runOnIdle { assertEquals(20500L, sought) }
  }

  @Test fun flowExtractsWithFixedBackgroundAndRejectsLateCallbacksEvenOnSameSong() {
    val song = Song.EMPTY_SONG.copy(title = "test")
    val palette = ArtworkSwatches(CoroutineScope(Dispatchers.Unconfined), { song }, Dispatchers.Unconfined)
    val cover = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
    val first = ArtworkRequest(song, Skin.FLOW, SettingPrefs.BACKGROUND_THEME)
    val second = ArtworkRequest(song, Skin.FLOW, SettingPrefs.BACKGROUND_THEME)
    palette.begin(first)
    palette.update(first, cover)
    assertTrue(Color.blue(palette.swatch.value.rgb) > 230)
    palette.begin(second)
    palette.update(second, null)
    palette.update(first, cover)
    assertSame(PlaybackViewModel.defaultSwatch, palette.swatch.value)
    val classic = ArtworkRequest(song, Skin.CLASSIC, SettingPrefs.BACKGROUND_THEME)
    palette.begin(classic)
    palette.update(classic, cover)
    assertSame(PlaybackViewModel.defaultSwatch, palette.swatch.value)
    cover.recycle()
  }
}
