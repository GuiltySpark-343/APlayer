package remix.myplayer.ui.screen.playing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.MotionDurationScale
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import remix.myplayer.service.playback.MusicStateSource
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.widget.app.rememberSmoothPosition
import remix.myplayer.lyric.LyricLine
import remix.myplayer.ui.theme.Appearance

/** A local draft. Only Done can write, and the draft never changes the rest of the app. */
internal class PlayerDressing {
  var draft by mutableStateOf<Appearance?>(null)
    private set

  fun begin(saved: Appearance) { draft = saved }
  fun preview(choice: Appearance) { if (draft != null) draft = choice }
  fun cancel() { draft = null }
  fun finish(save: (Appearance) -> Unit) {
    val choice = draft ?: return
    draft = null
    save(choice)
  }
}

@Composable
internal fun systemMotionEnabled(): Boolean =
  (rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) > 0f

internal fun shouldRotate(
  visible: Boolean,
  playing: Boolean,
  motionEnabled: Boolean,
  systemMotionEnabled: Boolean
) = visible && playing && motionEnabled && systemMotionEnabled

internal class LyricReading {
  var following by mutableStateOf(true)
    private set

  fun browse() { following = false }
  fun resume() { following = true }

  fun targetLine(lyrics: List<LyricLine>, progress: Long): Int? {
    if (!following || lyrics.isEmpty()) return null
    val match = lyrics.binarySearchBy(progress) { it.time }
    return if (match >= 0) match else (-match - 2).coerceAtLeast(0)
  }
}

/** Keep progress local. Offscreen pages can read the latest timestamps without a frame loop. */
@Composable
internal fun PlayerProgress(visible: Boolean, content: @Composable (Long, Long) -> Unit) {
  val playback by MusicStateSource.playbackUiState.collectAsStateWithLifecycle()
  val actual by MusicStateSource.progressState.collectAsStateWithLifecycle()
  if (!playback.song.valid()) return
  val smooth = shouldRotate(visible, playback.isPlaying, LocalTheme.current.appearance.motion, systemMotionEnabled())
  val position = if (smooth) {
    rememberSmoothPosition(actual.position, actual.duration, true, playback.speed, intervalMs = 32)
  } else actual.position
  content(position, actual.duration)
}
