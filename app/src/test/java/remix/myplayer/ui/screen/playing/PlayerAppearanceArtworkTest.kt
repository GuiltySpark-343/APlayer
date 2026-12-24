package remix.myplayer.ui.screen.playing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import remix.myplayer.ReportTest
import remix.myplayer.data.model.audio.Song
import remix.myplayer.ui.theme.AppTheme
import remix.myplayer.ui.theme.Appearance
import remix.myplayer.ui.theme.CoverStyle
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.PhotoStyle
import remix.myplayer.ui.theme.PlayerLook
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.theme.VinylMaterial

@Config(qualifiers = "zh-rCN-w360dp-h720dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerAppearanceArtworkTest : ReportTest() {
  @get:Rule val compose = createComposeRule()

  @Test fun discStopsAtItsCurrentAngleAndResumesWithoutResetting() {
    compose.mainClock.autoAdvance = false
    val active = mutableStateOf(true)
    lateinit var angle: FloatState
    compose.setContent { angle = rotationAngle(active.value) }
    compose.mainClock.advanceTimeBy(300)
    compose.runOnIdle { active.value = false }
    compose.waitForIdle()
    compose.mainClock.advanceTimeBy(48)
    val paused = angle.floatValue
    assertTrue(paused > 0f)
    compose.mainClock.advanceTimeBy(1000)
    assertEquals(paused, angle.floatValue, 0f)
    compose.runOnIdle { active.value = true }
    compose.waitForIdle()
    compose.mainClock.advanceTimeBy(300)
    assertTrue("Expected resumed rotation from $paused, saw ${angle.floatValue}", angle.floatValue > paused)
    compose.runOnIdle { active.value = false }
    compose.waitForIdle()
    compose.mainClock.advanceTimeBy(48)
  }

  @Test fun allDecorationsKeepArtworkVisibleAndOnlyTheArmFollowsProgressWhenPaused() {
    val value = mutableStateOf(Appearance(skin = Skin.RECORD))
    val progress = mutableFloatStateOf(0f)
    val song = Song.EMPTY_SONG.copy(title = "Test").apply { data = "/test/2021 Mix/test.flac" }
    lateinit var view: View
    compose.setContent {
      view = LocalView.current
      CompositionLocalProvider(LocalTheme provides AppTheme(appearance = value.value)) {
        PlayerArtwork(Modifier.size(320.dp), song, rotating = false, progress = { progress.floatValue }) {
          Box(it.testTag("art").background(Color.Magenta))
        }
      }
    }
    fun snapshot() = compose.runOnIdle {
      Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }
    val start = snapshot()
    compose.runOnIdle { progress.floatValue = 1f }
    val end = snapshot()
    assertFalse(start.sameAs(end))
    val bounds = compose.onNodeWithTag("art").fetchSemanticsNode().boundsInRoot
    val x = (bounds.center.x - bounds.width / 4).toInt()
    assertEquals(start.getPixel(x, bounds.center.y.toInt()), end.getPixel(x, bounds.center.y.toInt()))
    start.recycle()
    end.recycle()

    val options = buildList {
      for (look in PlayerLook.entries) add(Appearance(player = look))
      for (v in VinylMaterial.entries) add(Appearance(skin = Skin.RECORD, vinyl = v))
      for (v in PhotoStyle.entries) add(Appearance(skin = Skin.MEMO, photo = v))
      for (v in CoverStyle.entries) add(Appearance(skin = Skin.FLOW, cover = v))
    }
    for (option in options) {
      compose.runOnIdle { value.value = option }
      compose.onNodeWithTag("art").assertIsDisplayed()
      snapshot().recycle()
    }
  }
}
