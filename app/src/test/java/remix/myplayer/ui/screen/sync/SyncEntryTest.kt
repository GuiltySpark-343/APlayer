package remix.myplayer.ui.screen.sync

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import remix.myplayer.sync.SyncAndroidTest
import remix.myplayer.sync.SyncPhase
import remix.myplayer.sync.SyncProgress
import remix.myplayer.sync.SyncUi

class SyncEntryTest : SyncAndroidTest() {
  @get:Rule val compose = createComposeRule()
  private val destination = object : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this)
  }
  private val visible = mutableStateOf(true)
  private val state = mutableStateOf(SyncUi(loaded = true))
  private val entries = mutableListOf<Boolean>()

  private fun open(automatic: Boolean = true): StateRestorationTester {
    val restoration = StateRestorationTester(compose)
    destination.lifecycle.currentState = Lifecycle.State.STARTED
    restoration.setContent {
      if (visible.value) CompositionLocalProvider(LocalLifecycleOwner provides destination) {
        val ui = syncEntryState(automatic, state.value) { entries.add(it) }
        if (ui.busy) Text("running") else if (ui.loaded) Text("actions")
      }
    }
    return restoration
  }

  private fun resume() {
    compose.runOnIdle { destination.lifecycle.currentState = Lifecycle.State.RESUMED }
    compose.waitForIdle()
  }

  @Test fun automaticEntryHidesStaleActionsAndWaitsForThisDestinationOnlyOnce() {
    val restoration = open()
    compose.runOnIdle { assertEquals(emptyList<Boolean>(), entries) }
    compose.onNodeWithText("actions").assertDoesNotExist()
    restoration.emulateSavedInstanceStateRestore()
    assertEquals(emptyList<Boolean>(), entries)
    resume()
    assertEquals(listOf(true), entries)
    compose.runOnIdle { destination.lifecycle.currentState = Lifecycle.State.STARTED }
    resume()
    restoration.emulateSavedInstanceStateRestore()
    assertEquals(listOf(true), entries)
  }

  @Test fun leavingDuringTheTransitionCancelsThePendingEntry() {
    open()
    compose.runOnIdle { visible.value = false }
    resume()
    assertEquals(emptyList<Boolean>(), entries)
  }

  @Test fun cancellingAnExistingTransferBeforeResumeNeverStartsItAgain() {
    state.value = SyncUi(loaded = true, progress = SyncProgress(SyncPhase.DOWNLOAD))
    val restoration = open()
    compose.onNodeWithText("running").assertIsDisplayed()
    compose.runOnIdle { state.value = SyncUi(loaded = true, error = "cancelled") }
    resume()
    restoration.emulateSavedInstanceStateRestore()
    compose.onNodeWithText("actions").assertIsDisplayed()
    assertEquals(emptyList<Boolean>(), entries)
  }

  @Test fun manualEntryLoadsImmediatelyAndNeverAutoStarts() {
    state.value = SyncUi()
    open(automatic = false)
    compose.runOnIdle { assertEquals(listOf(false), entries) }
    resume()
    assertEquals(listOf(false), entries)
  }

  @Test fun restoringAConsumedEntryWithANewControllerOnlyReloadsSettings() {
    val restoration = open()
    resume()
    compose.runOnIdle { state.value = SyncUi() }
    restoration.emulateSavedInstanceStateRestore()
    assertEquals(listOf(true, false), entries)
  }
}
