package remix.myplayer.ui.screen.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import remix.myplayer.ReportTest
import remix.myplayer.data.db.room.entity.PlayList
import remix.myplayer.data.model.audio.Song
import remix.myplayer.sync.ImportedSong
import remix.myplayer.ui.theme.AppTheme
import remix.myplayer.ui.theme.Appearance
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.ProvideAppFontScale
import remix.myplayer.ui.theme.Skin

@Config(qualifiers = "en-w360dp-h720dp")
class LibraryFilterScreenTest : ReportTest() {
  @get:Rule val compose = createComposeRule()
  private val context get() = RuntimeEnvironment.getApplication()
  private val browser by lazy { LibraryBrowser(context) }
  private val current = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
  private val tracks = (1L..34L).map { id ->
    val path = if (id % 2 == 0L) "/test/2019加油" else "/test/2025"
    Song.Local(id, "", "test-$id", "", 1, "", 1, 180_000, "$path/$id.mp3", 10, "", "", "", 0)
  }
  private val catalog = LibraryCatalog(tracks)
  private val favorites = listOf(PlayList(1, "test", arrayListOf(4L, 10L), 0))

  @Config(qualifiers = "en-w320dp-h480dp")
  @GraphicsMode(GraphicsMode.Mode.NATIVE)
  @Test fun identicalYearsShowDistinctParentsOrVolumesWithoutClippingAtLargeTextSizes() {
    val parents = mutableStateOf(listOf<String>())
    val choices = mutableListOf<Set<String>>()
    compose.setContent {
      val songs = parents.value.mapIndexed { i, parent ->
        Song.Local(i.toLong(), "", "test", "", 1, "", 1, 180_000,
          "$parent/2019/song.mp3", 10, "", "", "", 0)
      }
      ProvideAppFontScale(1.5f) {
        Column {
          YearShortcuts(LibraryCatalog(songs).browse(), { choices += it.folders }, {}, {}) { _, mod -> Box(mod) }
        }
      }
    }
    val music = "/storage/emulated/0/Music"
    val examples = listOf(
      listOf("$music/A", "$music/B") to listOf("A", "B"),
      listOf("$music/A/Live", "$music/B/Live") to listOf("A", "B"),
      listOf("/storage/ABCD-1234/Music", "/storage/ABCD-1235/Music") to listOf("ABCD-1234", "ABCD-1235")
    )
    for ((paths, labels) in examples) {
      compose.runOnIdle { parents.value = paths }
      for ((path, label) in paths.zip(labels)) {
        val layout = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
          .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        val result = layout.single()
        val last = result.lineCount - 1
        assertEquals(label, label.length, result.getLineEnd(last, visibleEnd = true))
        assertTrue(label, !result.isLineEllipsized(last))
        compose.onNodeWithContentDescription("$path/2019").performClick()
        compose.runOnIdle { assertEquals(setOf("$path/2019"), choices.last()) }
      }
    }
  }

  private fun show(skin: Skin, height: Int = 620, scale: Float = 1f) {
    compose.setContent {
      val filter by browser.filter.collectAsState()
      val pins by browser.pinned.collectAsState()
      val grid by browser.grid.collectAsState()
      val page = catalog.browse(filter, favorites, setOf(ImportedSong(34L, "/test/2019加油/34.mp3", 10)), pins)
      CompositionLocalProvider(LocalTheme provides AppTheme(appearance = Appearance(skin = skin))) {
        ProvideAppFontScale(scale) {
          Box(Modifier.size(320.dp, height.dp)) {
            SongCollection(page, grid, 34L, current, browser::select, browser::togglePin, browser::setGrid,
              cover = { _, modifier -> Box(modifier) }
            ) { index, song ->
              Text("$index ${song.title}", Modifier.height(56.dp))
            }
          }
        }
      }
    }
  }

  @Test fun realFilterChoicesChangeTheVisibleIndicesShuffleCountAndEmptyReset() {
    show(Skin.MEMO, scale = 1.3f)
    compose.onNodeWithText("2019加油").performClick()
    compose.onNodeWithText("Favorites").performScrollTo().performClick()
    compose.onNodeWithText("Shuffle all(2)").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("0 test-4").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("1 test-10").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Recent sync").performScrollTo().performClick()
    compose.onNodeWithText("No matching songs").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("All").performScrollTo().performClick()
    compose.onNodeWithText("All").assertIsSelected()
    compose.onNodeWithText("0 test-1").performScrollTo().assertIsDisplayed()
  }

  @Test fun classicStartsCollapsedAndTheLayoutAndPinPersistButFiltersAreTemporary() {
    show(Skin.CLASSIC)
    compose.onNodeWithText("2019加油").assertDoesNotExist()
    compose.onNodeWithContentDescription("Show filters").performClick()
    compose.onNodeWithContentDescription("Pin 2019加油").performClick()
    compose.onNodeWithContentDescription("Unpin 2019加油").assertIsDisplayed()
    compose.onNodeWithText("2019加油").performClick()
    compose.onNodeWithContentDescription("Cover grid").performClick()
    compose.onNodeWithContentDescription("Song list").assertIsDisplayed()
    val restored = LibraryBrowser(context)
    assertEquals(setOf("/test/2019加油"), restored.pinned.value)
    assertTrue(restored.grid.value)
    assertEquals(LibraryFilter(), restored.filter.value)
    restored.togglePin("/test/2019加油")
    assertTrue(LibraryBrowser(context).pinned.value.isEmpty())
  }

  @Config(qualifiers = "zh-rCN-w720dp-h360dp")
  @Test fun shortLandscapeKeepsSongsReachableAndLocatesTheFilteredTrackInBothLayouts() {
    browser.select(LibraryFilter(setOf("/test/2019加油")))
    show(Skin.MEMO, height = 116)
    compose.onNodeWithText("0 test-2").assertIsDisplayed()
    compose.onNodeWithContentDescription("展开筛选").performClick()
    compose.onNodeWithText("最近同步").performScrollTo().assertIsDisplayed()
    compose.onNodeWithContentDescription("封面网格").performScrollTo().performClick()
    compose.runOnIdle { assertTrue(current.tryEmit(Unit)) }
    compose.onNodeWithText("16 test-34").assertIsDisplayed()
    compose.runOnIdle { browser.setGrid(false) }
    compose.runOnIdle { assertTrue(current.tryEmit(Unit)) }
    compose.onNodeWithText("16 test-34").assertIsDisplayed()
    compose.onNodeWithText("最近同步").assertDoesNotExist()
  }
}
