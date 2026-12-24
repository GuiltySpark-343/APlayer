package remix.myplayer.ui.screen.sync

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import remix.myplayer.data.model.audio.Song
import remix.myplayer.sync.ImportEntry
import remix.myplayer.sync.Published
import remix.myplayer.sync.SyncAndroidTest
import remix.myplayer.sync.SyncHistory
import remix.myplayer.sync.SyncUi
import remix.myplayer.sync.music

class RecentImportsSheetTest : SyncAndroidTest() {
  @get:Rule val compose = createComposeRule()

  @Test fun completedOfflineIndexingCanOpenThisBatchAfterTheTransientResultWasLost() {
    val file = music("2024/test.mp3")
    val indexed = ImportEntry(file, Published(file.relativePath, "content://test/1", 11, "/music/2024/test.mp3"))
    val song = Song.Local(11, "", "test", "", 1, "", 1, 100_000, "/music/2024/test.mp3", 16, "", "", "", 0)
    val state = SyncUi(history = SyncHistory(initialized = true, additions = listOf(indexed)), songs = listOf(song))
    val played = mutableListOf<Long>()
    compose.setContent { AddedSheet(state, close = {}) { played.add(it.id) } }
    compose.onNodeWithText("2024/test.mp3").assertIsDisplayed().assertIsEnabled()
      .performSemanticsAction(SemanticsActions.OnClick)
    compose.runOnIdle { assertEquals(listOf(11L), played) }
  }
}
