package remix.myplayer.ui.widget.library

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReusableContentHost
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.bumptech.glide.Glide
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import java.io.InputStream
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import remix.myplayer.ReportTest
import remix.myplayer.data.model.audio.APlayerModel
import remix.myplayer.data.model.audio.Album
import remix.myplayer.ui.theme.AppTheme
import remix.myplayer.ui.theme.Appearance
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.Skin

class GlideCoverReuseTest : ReportTest() {
  @get:Rule val compose = createComposeRule()

  @Before fun localCoversOnly() {
    // No Hilt graph, media permissions or network lookups in the test application.
    Glide.get(RuntimeEnvironment.getApplication()).registry.replace(
      APlayerModel::class.java, InputStream::class.java,
      object : ModelLoaderFactory<APlayerModel, InputStream> {
        override fun build(multiFactory: MultiModelLoaderFactory) = object : ModelLoader<APlayerModel, InputStream> {
          override fun handles(model: APlayerModel) = true
          override fun buildLoadData(model: APlayerModel, width: Int, height: Int, options: Options) = null
        }
        override fun teardown() = Unit
      }
    )
  }

  @After fun resetGlide() = Glide.tearDown()

  @Test fun reuseTheSameAlbumSlotWithAnotherCover() {
    val active = mutableStateOf(true)
    val album = mutableStateOf(Album(1L, "one", 1, "artist"))
    compose.setContent {
      CompositionLocalProvider(LocalTheme provides AppTheme(appearance = Appearance(skin = Skin.MEMO))) {
        ReusableContentHost(active.value) {
          GlideCover(Modifier.size(60.dp).testTag(album.value.album), album.value, circle = false)
        }
      }
    }
    compose.onNodeWithTag("one").assertIsDisplayed()
    compose.runOnIdle { active.value = false }
    compose.waitForIdle()
    compose.runOnIdle {
      album.value = Album(2L, "two", 1, "artist")
      active.value = true
    }
    compose.onNodeWithTag("two").assertIsDisplayed()
  }

  @Test fun restoreRowAfterViewportHeightChanges() = restoreAlbumRow(Skin.MEMO)

  @Test fun restoreClassicCoversAfterViewportHeightChanges() = restoreAlbumRow(Skin.CLASSIC)

  @Test fun restoreNewSkinWhileRowIsOffscreen() = restoreAlbumRow(Skin.FLOW, Skin.POP)

  private fun restoreAlbumRow(initial: Skin, restored: Skin = initial) {
    // Exiting selection changes the toolbar height and brings the last visible row back.
    val skin = mutableStateOf(initial)
    val expanded = mutableStateOf(true)
    compose.setContent {
      val current = AppTheme(appearance = Appearance(skin = skin.value))
      CompositionLocalProvider(LocalTheme provides current) {
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.height(if (expanded.value) 174.dp else 110.dp)) {
          items(10, key = { it }) { i ->
            GlideCover(
              modifier = Modifier.size(56.dp).testTag("cover-$i"),
              model = Album(i.toLong(), "album-$i", 1, "artist"),
              circle = false
            )
          }
        }
      }
    }
    compose.onNodeWithTag("cover-4").assertIsDisplayed()
    repeat(3) {
      compose.runOnIdle { expanded.value = false }
      compose.onNodeWithTag("cover-4").assertIsNotDisplayed()
      compose.runOnIdle {
        skin.value = restored
        expanded.value = true
      }
      compose.onNodeWithTag("cover-4").assertIsDisplayed()
    }
  }
}
