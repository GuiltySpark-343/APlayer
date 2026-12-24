package remix.myplayer.ui.nav

import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.snapTo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import kotlinx.coroutines.flow.first
import remix.myplayer.viewmodel.PlayingScreenValue

private const val ExpandPlayerOnReturn = "expand_player_on_return"

/** Remember the return address on the preceding entry so it survives configuration changes. */
internal fun NavController.navigateFromPlayer(open: NavController.() -> Unit) {
  val origin = currentBackStackEntry
  open()
  val target = currentBackStackEntry?.takeUnless { it === origin } ?: return
  origin?.savedStateHandle?.set(ExpandPlayerOnReturn, true)
  target.savedStateHandle[ExtraRestorePlayingScreen] = true
}

@Composable
internal fun PlayerReturnEffect(nav: NavController, player: AnchoredDraggableState<PlayingScreenValue>) {
  val current by nav.currentBackStackEntryAsState()
  LaunchedEffect(current, player) {
    val entry = current ?: return@LaunchedEffect
    if (entry.lifecycle.currentState == Lifecycle.State.DESTROYED) return@LaunchedEffect
    val flags = entry.savedStateHandle
    if (flags.remove<Boolean>(ExpandPlayerOnReturn) == true) {
      player.snapTo(PlayingScreenValue.Expanded)
    } else if (flags.get<Boolean>(ExtraRestorePlayingScreen) == true) {
      // Hide after the destination is ready, avoiding a flash of the screen under the player.
      val lifecycle = entry.lifecycle.currentStateFlow.first {
        it == Lifecycle.State.RESUMED || it == Lifecycle.State.DESTROYED
      }
      if (lifecycle == Lifecycle.State.RESUMED) player.snapTo(PlayingScreenValue.Hidden)
    }
  }
}
