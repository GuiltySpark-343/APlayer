package remix.myplayer.ui.screen.playing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.toColorInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import kotlin.math.roundToLong
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.widget.common.LineSlider
import remix.myplayer.ui.widget.common.defaultLineSliderProperties
import remix.myplayer.util.Util
import remix.myplayer.viewmodel.SeekPreview
import remix.myplayer.viewmodel.playbackViewModel

@Composable
internal fun PlayingSeekbarWithText(swatch: Palette.Swatch, visible: Boolean, compact: Boolean) {
  val playbackVM = playbackViewModel
  PlayerProgress(visible) { progress, duration ->
    InteractiveSeekbar(progress, duration, Color(swatch.rgb), compact, playbackVM.seekPreview, playbackVM::setProgress)
  }
}

@Composable
internal fun InteractiveSeekbar(
  progress: Long, duration: Long, swatch: Color, compact: Boolean,
  preview: SeekPreview, onCommit: (Long) -> Unit
) {
  val seek by preview.state.collectAsStateWithLifecycle()
  DisposableEffect(preview) { onDispose { preview.cancelDrag() } }
  val elapsed = (seek.uiProgress ?: progress).coerceIn(0L, duration.coerceAtLeast(0L))
  PlayerSeekbar(elapsed, duration, swatch, compact,
    onSeek = { preview.drag(it.roundToLong()) },
    onDone = { preview.release(onCommit) })
}

@Composable
internal fun PlayerSeekbar(
  elapsed: Long, duration: Long, swatch: Color, compact: Boolean,
  onSeek: (Float) -> Unit, onDone: () -> Unit
) {
  val theme = LocalTheme.current
  val classic = theme.appearance.isClassicPlayer
  val textColor = if (classic && theme.isLight) Color(0xff6b6b6b) else theme.textSecondary
  val time = remember(elapsed / 1000, (duration - elapsed) / 1000, duration, classic) {
    if (duration <= 0) Time("00:00", "00:00")
    else Time(Util.getTime(elapsed), Util.getTime(if (classic) duration - elapsed else duration))
  }
  val style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum",
    fontFamily = if (classic) FontFamily.Default else theme.headingFont)
  val base = defaultLineSliderProperties
  val properties = if (classic) base.copy(
    trackBackgroundColor = playingTrackBackgroundColor, trackProgressColor = swatch,
    trackHeight = 2.dp, thumbColor = swatch, thumbWidth = 2.dp, thumbHeight = 6.dp,
    thumbShape = RectangleShape
  ) else base.copy(trackHeight = 3.dp, thumbHeight = 10.dp, thumbWidth = 10.dp)

  @Composable fun Track(modifier: Modifier) {
    LineSlider(
      value = elapsed.toFloat(), valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
      modifier = modifier, onValueChange = onSeek, onValueChangeFinished = onDone,
      properties = properties, enabled = duration > 0, animateValue = false
    )
  }

  if (classic || compact) {
    Row(Modifier.fillMaxWidth().padding(horizontal = if (compact) 12.dp else 20.dp),
      horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 20.dp),
      verticalAlignment = Alignment.CenterVertically) {
      Text(time.elapsed, style = style, maxLines = 1, color = textColor)
      Track(Modifier.height(if (classic) 12.dp else 32.dp).weight(1f))
      Text(time.remaining, style = style, maxLines = 1, color = textColor)
    }
  } else {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
      Track(Modifier.fillMaxWidth().height(28.dp))
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(time.elapsed, style = style, maxLines = 1, color = textColor)
        Text(time.remaining, style = style, maxLines = 1, color = textColor)
      }
    }
  }
}

internal val playingTrackBackgroundColor: Color
  @Composable
  get() = Color(
    if (LocalTheme.current.isLight) {
      "#efeeed"
    } else {
      "#343438"
    }.toColorInt()
  )

private data class Time(val elapsed: String, val remaining: String)
