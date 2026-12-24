package remix.myplayer.ui.screen.playing

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.Config
import remix.myplayer.ReportTest
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.ui.theme.AppTheme
import remix.myplayer.ui.theme.Appearance
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.PlayerLook
import remix.myplayer.ui.theme.Skin
import remix.myplayer.viewmodel.ArtworkSwatches
import remix.myplayer.viewmodel.PlaybackViewModel
import remix.myplayer.viewmodel.SeekPreview

@Config(qualifiers = "en")
class PlayerAppearanceLifecycleTest : ReportTest() {
  @get:Rule val compose = createComposeRule()

  private fun song(id: Long) = Song.Local(id, "fixture", "Track $id", "", 1, "", 1,
    100000L, "/example/$id.flac", 1, "", "", "", 0)

  private fun palette(current: () -> Song) =
    ArtworkSwatches(CoroutineScope(Dispatchers.Unconfined), current, Dispatchers.Unconfined)

  @Test fun aFailedCoverLoadIsNotRetriedBySkinChangesStylePreviewsOrCancel() {
    val track = song(1)
    val colors = palette { track }
    val saved = mutableStateOf(Appearance())
    val editor = PlayerDressing()
    var loads = 0
    compose.setContent {
      CompositionLocalProvider(LocalTheme provides AppTheme(appearance = editor.draft ?: saved.value)) {
        AnimatedPlayingCover(Modifier.size(240.dp), track, colors, SettingPrefs.BACKGROUND_THEME,
          load = { loads++; null })
      }
    }
    for (skin in listOf(Skin.FLOW, Skin.RECORD, Skin.MEMO, Skin.CLASSIC)) {
      compose.runOnIdle { saved.value = Appearance(skin = skin) }
      compose.runOnIdle { editor.begin(saved.value) }
      for (look in PlayerLook.entries) {
        compose.runOnIdle { editor.preview(saved.value.copy(player = look)) }
      }
      compose.runOnIdle { editor.cancel() }
    }
    compose.runOnIdle {
      assertEquals(1, loads)
      assertSame(PlaybackViewModel.defaultSwatch, colors.swatch.value)
    }
  }

  @Test fun interruptedTransitionReusesTheOutgoingImageAndRestoresItsPalette() {
    compose.mainClock.autoAdvance = false
    val a = song(1)
    val b = song(2)
    val current = mutableStateOf<Song>(a)
    val colors = palette { current.value }
    val loads = mutableListOf<Song>()
    val saved = mutableStateOf(Appearance(skin = Skin.MEMO))
    compose.setContent {
      CompositionLocalProvider(LocalTheme provides AppTheme(appearance = saved.value)) {
        AnimatedPlayingCover(Modifier.size(240.dp), current.value, colors, SettingPrefs.BACKGROUND_THEME,
          load = { song ->
            loads.add(song)
            Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply {
              eraseColor(if (song == a) Color.BLUE else Color.RED)
            }
          })
      }
    }
    fun frames() {
      compose.waitForIdle()
      compose.mainClock.advanceTimeBy(80)
      compose.waitForIdle()
    }
    frames()
    assertSame(PlaybackViewModel.defaultSwatch, colors.swatch.value)
    compose.runOnIdle { saved.value = Appearance(skin = Skin.FLOW, player = PlayerLook.VINYL) }
    frames()
    assertTrue(Color.blue(colors.swatch.value.rgb) > 230)
    compose.runOnIdle { current.value = b }
    frames()
    assertTrue(Color.red(colors.swatch.value.rgb) > 230)
    compose.runOnIdle { current.value = a }
    frames()
    compose.mainClock.advanceTimeBy(1200)
    assertTrue(Color.blue(colors.swatch.value.rgb) > 230)
    assertEquals(listOf(a, b), loads)
  }

  @Test fun pendingLoadIsCancelledOnlyWhenTheArtworkLeavesComposition() {
    val track = song(1)
    val colors = palette { track }
    val show = mutableStateOf(true)
    val saved = mutableStateOf(Appearance())
    var started = 0
    var cancelled = 0
    compose.setContent {
      if (show.value) {
        CompositionLocalProvider(LocalTheme provides AppTheme(appearance = saved.value)) {
          AnimatedPlayingCover(Modifier.size(240.dp), track, colors, SettingPrefs.BACKGROUND_THEME,
            load = {
              started++
              try { awaitCancellation() } finally { cancelled++ }
            })
        }
      }
    }
    compose.runOnIdle { saved.value = Appearance(skin = Skin.MEMO) }
    compose.runOnIdle {
      assertEquals(1, started)
      assertEquals(0, cancelled)
      show.value = false
    }
    compose.runOnIdle { assertEquals(1, cancelled) }
  }

  @Test fun openingTheEditorRightAfterReleaseDoesNotLeaveAStalePreviewOnReturn() {
    val editor = PlayerDressing()
    lateinit var preview: SeekPreview
    val committed = mutableListOf<Long>()
    val saved = Appearance(skin = Skin.MEMO)
    compose.setContent {
      val scope = rememberCoroutineScope()
      preview = remember { SeekPreview(scope) }
      CompositionLocalProvider(LocalTheme provides AppTheme(appearance = saved)) {
        val draft = editor.draft
        if (draft == null) {
          InteractiveSeekbar(9000L, 100000L, androidx.compose.ui.graphics.Color.Gray,
            compact = false, preview = preview, onCommit = { committed.add(it) })
        } else {
          PlayerDressingControls(draft, editor::preview, editor::cancel, editor::cancel)
        }
      }
    }
    compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performTouchInput { click(center) }
    compose.runOnIdle {
      assertEquals(1, committed.size)
      assertTrue(preview.state.value.interacting)
      editor.begin(saved)
    }
    compose.onNodeWithText("Cancel").assertIsDisplayed()
    compose.mainClock.advanceTimeBy(500)
    compose.onNodeWithText("Cancel").performClick()
    compose.onNodeWithText("00:09").assertIsDisplayed()
    compose.runOnIdle {
      assertNull(preview.state.value.uiProgress)
      assertFalse(preview.state.value.interacting)
      assertEquals(1, committed.size)
    }
  }

  @Test fun cleanupFromAnEarlierReleaseCannotClearANewGesture() {
    lateinit var preview: SeekPreview
    compose.setContent {
      val scope = rememberCoroutineScope()
      preview = remember { SeekPreview(scope) }
    }
    compose.runOnIdle {
      preview.drag(1500)
      preview.release {}
    }
    compose.mainClock.advanceTimeBy(160)
    compose.runOnIdle { preview.drag(2000) }
    compose.mainClock.advanceTimeBy(500)
    compose.runOnIdle {
      assertEquals(2000L, preview.state.value.uiProgress)
      preview.release {}
    }
    compose.mainClock.advanceTimeBy(500)
    compose.runOnIdle { assertNull(preview.state.value.uiProgress) }
  }
}
