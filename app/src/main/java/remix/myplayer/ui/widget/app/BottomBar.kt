package remix.myplayer.ui.widget.app

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import remix.myplayer.R
import remix.myplayer.service.Command
import remix.myplayer.service.MusicService
import remix.myplayer.service.MusicService.Companion.EXTRA_COMMAND
import remix.myplayer.service.playback.MusicStateSource
import remix.myplayer.ui.theme.AppearanceMark
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.widget.common.TextPrimary
import remix.myplayer.ui.widget.common.TextSecondary
import remix.myplayer.ui.widget.library.GlideCover
import remix.myplayer.util.Util
import remix.myplayer.util.ext.clickableWithoutRipple
import remix.myplayer.viewmodel.PlaybackViewModel
import remix.myplayer.viewmodel.PlayingScreenValue
import remix.myplayer.viewmodel.mainViewModel
import remix.myplayer.viewmodel.playbackViewModel
import kotlin.math.absoluteValue

private const val triggerThreshold = 10

@Composable
fun BottomBar(modifier: Modifier = Modifier, vm: PlaybackViewModel = playbackViewModel) {
  val mainVM = mainViewModel
  val scope = rememberCoroutineScope()
  val playbackState by vm.playbackUiState.collectAsStateWithLifecycle()
  val interactionSource = remember { MutableInteractionSource() }

  var hasTriggerAct by remember { mutableStateOf(false) }
  var hasTriggerOp by remember { mutableStateOf(false) }

  val theme = LocalTheme.current
  val baseModifier = if (theme.isClassic) {
    modifier.fillMaxWidth().background(theme.dialogBackground)
  } else {
    modifier.fillMaxWidth()
      .padding(horizontal = 10.dp, vertical = 6.dp)
      .clip(theme.cardShape)
      .background(theme.surface)
      .border(if (theme.skin == Skin.POP) 2.dp else 1.dp, theme.outline, theme.cardShape)
  }

  val isSongValid = playbackState.song.valid()
  val interactionModifiers = if (isSongValid) {
    Modifier
      // 点击跳转播放页
      .clickableWithoutRipple(interactionSource) {
        scope.launch {
          mainVM.playingScreenState.animateTo(PlayingScreenValue.Expanded)
        }
      }
      // 垂直滑动跳转播放页
      .pointerInput(Unit) {
        detectVerticalDragGestures(
          onDragStart = { hasTriggerAct = false }
        ) { _, dragAmount ->
          if (dragAmount < -triggerThreshold && !hasTriggerAct) {
            hasTriggerAct = true
            scope.launch {
              mainVM.playingScreenState.animateTo(PlayingScreenValue.Expanded)
            }
          }
        }
      }
      // 水平滑动切换歌曲
      .pointerInput(Unit) {
        detectHorizontalDragGestures(
          onDragStart = { hasTriggerOp = false }
        ) { _, dragAmount ->
          if (dragAmount.absoluteValue > triggerThreshold && !hasTriggerOp) {
            hasTriggerOp = true
            Util.sendLocalBroadcast(
              Intent(MusicService.ACTION_CMD)
                .putExtra(
                  EXTRA_COMMAND,
                  if (dragAmount < 0) Command.SKIP_TO_NEXT else Command.SKIP_TO_PREVIOUS
                )
            )
          }
        }
      }
  } else {
    // 歌曲无效时，不响应任何操作
    Modifier
  }

  Box(baseModifier.then(interactionModifiers)) {
    Row(
      modifier = Modifier.fillMaxWidth().heightIn(min = if (theme.isClassic) 72.dp else 64.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      val cover = Modifier.padding(start = 12.dp).size(if (theme.isClassic) 48.dp else 44.dp)
      if (isSongValid || theme.isClassic) {
        GlideCover(model = playbackState.song, modifier = cover)
      } else {
        AppearanceMark(theme.skin.player, cover)
      }
      Column(
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 8.dp)
      ) {
        TextPrimary(
          if (isSongValid || theme.isClassic) playbackState.song.title else stringResource(R.string.appearance_empty),
          fontSize = if (theme.isClassic) 16.sp else theme.bodySize,
          fontWeight = if (theme.isClassic) FontWeight.Normal else FontWeight.SemiBold
        )
        if (isSongValid || theme.isClassic) {
          Spacer(modifier = Modifier.height(2.dp))
          TextSecondary(playbackState.song.artist, fontSize = if (theme.isClassic) 14.sp else theme.captionSize)
        }
      }
      MiniPlayerControls(
        isPlaying = playbackState.isPlaying,
        onPlayPause = {
          Util.sendLocalBroadcast(Intent(MusicService.ACTION_CMD).putExtra(EXTRA_COMMAND, Command.PLAY_PAUSE))
        },
        onNext = {
          Util.sendLocalBroadcast(Intent(MusicService.ACTION_CMD).putExtra(EXTRA_COMMAND, Command.SKIP_TO_NEXT))
        }
      )
    }
    if (!theme.isClassic && isSongValid) MiniProgress(Modifier.align(Alignment.BottomStart))
  }
}

@Composable
internal fun MiniPlayerControls(isPlaying: Boolean, onPlayPause: () -> Unit, onNext: () -> Unit) {
  val theme = LocalTheme.current
  val toggle = when {
    theme.isClassic -> if (isPlaying) R.drawable.bf_btn_stop else R.drawable.bf_btn_play
    isPlaying -> R.drawable.ic_pause_black_24dp
    else -> R.drawable.ic_play_arrow_black_24dp
  }
  Row(
    modifier = Modifier.padding(end = if (theme.isClassic) 8.dp else 4.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    if (theme.isClassic) {
      IconButton(onClick = onPlayPause) {
        Icon(painterResource(toggle), stringResource(R.string.play_pause), tint = theme.textPrimary)
      }
    } else {
      FilledIconButton(
        onClick = onPlayPause,
        shape = theme.controlShape,
        colors = IconButtonDefaults.filledIconButtonColors(
          containerColor = theme.accent, contentColor = theme.onAccent
        )
      ) {
        val panel = if (theme.skin == Skin.POP) Modifier.size(40.dp)
          .border(1.5.dp, theme.textPrimary, theme.controlShape).padding(8.dp) else Modifier.size(24.dp)
        Icon(painterResource(toggle), stringResource(R.string.play_pause), modifier = panel)
      }
    }
    IconButton(onClick = onNext) {
      Icon(
        painter = painterResource(if (theme.isClassic) R.drawable.bf_btn_next else R.drawable.ic_skip_next_black_24dp),
        contentDescription = stringResource(R.string.next),
        tint = theme.textPrimary
      )
    }
  }
}

@Composable
private fun MiniProgress(modifier: Modifier) {
  val theme = LocalTheme.current
  val progress = MusicStateSource.progressState.collectAsStateWithLifecycle()
  Canvas(modifier.fillMaxWidth().height(2.dp)) {
    val current = progress.value
    if (current.duration <= 0) return@Canvas
    val fraction = (current.position.toFloat() / current.duration).coerceIn(0f, 1f)
    drawRect(theme.highlight.copy(alpha = .1f))
    drawRect(theme.highlight, size = size.copy(width = size.width * fraction))
  }
}
