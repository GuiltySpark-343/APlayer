package remix.myplayer.ui.screen.report

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import remix.myplayer.ReportTest
import remix.myplayer.R

class ReportActionsTest : ReportTest() {
  @get:Rule val compose = createComposeRule()

  @Test
  fun clearingRequiresExplicitConfirmationAndCanBeCancelled() {
    var cleared = 0
    compose.setContent {
      ActionRow({}, {}, {}, {}, onClear = { cleared++ })
    }
    val context = RuntimeEnvironment.getApplication()
    val clear = compose.onNodeWithText(context.getString(R.string.clear_play_stats))
    val warning = compose.onNodeWithText(context.getString(R.string.confirm_clear_play_stats))
    clear.performClick()
    compose.runOnIdle { assertEquals(0, cleared) }
    warning.assertIsDisplayed()
    compose.onNodeWithText(context.getString(R.string.clear_play_stats_warning)).assertIsDisplayed()
    compose.onNodeWithText(context.getString(R.string.cancel)).performClick()
    warning.assertDoesNotExist()
    compose.runOnIdle { assertEquals(0, cleared) }

    clear.performClick()
    compose.onNodeWithText(context.getString(R.string.clear)).performClick()
    warning.assertDoesNotExist()
    compose.runOnIdle { assertEquals(1, cleared) }
  }
}
