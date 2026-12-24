package remix.myplayer.ui.screen.playing

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import remix.myplayer.R
import remix.myplayer.lyric.LyricLine
import remix.myplayer.lyric.PerWordLyricLine
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.widget.lyric.LyricMultiLine
import kotlin.math.abs
import kotlin.math.max

const val DEFAULT_TEXT_SIZE = 15f

@Composable
internal fun LyricContainer(
  modifier: Modifier, lyrics: List<LyricLine>, rawProgress: Long, rawDuration: Long,
  offset: Long, fontScale: Float, animate: Boolean, onSeek: (Long) -> Unit
) {
  val theme = LocalTheme.current
  val classic = theme.appearance.isClassicPlayer
  val reading = remember(lyrics) { LyricReading() }
  val list = rememberLazyListState()
  val progress = rawProgress + offset
  val current = reading.targetLine(lyrics, progress)
  val time by rememberUpdatedState(progress)
  val currentHeight by remember(list, current) {
    derivedStateOf { list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == current }?.size }
  }
  // With half a viewport of content padding, offset zero is at the visual centre.
  val centerLine by remember(list, reading) {
    derivedStateOf {
      if (reading.following) null else list.layoutInfo.visibleItemsInfo
        .minByOrNull { abs(it.offset + it.size / 2) }?.index
    }
  }
  val gesture = remember(reading) {
    object : NestedScrollConnection {
      override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput && available.y != 0f) reading.browse()
        return Offset.Zero
      }
    }
  }
  BoxWithConstraints(modifier) {
    val half = maxHeight / 2
    val halfPx = with(LocalDensity.current) { half.roundToPx() }
    LazyColumn(
      state = list,
      modifier = Modifier.fillMaxSize().nestedScroll(gesture).then(if (classic) Modifier else Modifier.fadeEdges()),
      contentPadding = PaddingValues(vertical = half),
      verticalArrangement = Arrangement.spacedBy(if (classic) 8.dp else 12.dp)
    ) {
      itemsIndexed(lyrics) { index, line ->
        val active = current == index
        val selected = active || centerLine == index
        val end = max(line.time, lyrics.getOrNull(index + 1)?.time ?: (rawDuration + offset))
        val wordProgress = if (active && line is PerWordLyricLine) {
          line.getProgress(time.coerceIn(line.time, end), end)
        } else null
        val seekLabel = stringResource(R.string.player_seek_line, line.formattedTime)
        Column(
          modifier = Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = seekLabel) {
              // Display time = playback time + lyric offset. Invert it for the jump.
              val seek = (line.time - offset).coerceAtLeast(0L)
              onSeek(if (rawDuration > 0) seek.coerceAtMost(rawDuration) else seek)
              reading.resume()
            }
            .padding(horizontal = 24.dp, vertical = if (classic) 2.dp else 7.dp)
            .drawBehind {
              if (selected && !classic) {
                val x = -11.dp.toPx()
                val r = minOf(10.dp.toPx(), size.height / 2)
                drawLine(theme.highlight, Offset(x, center.y - r), Offset(x, center.y + r),
                  3.dp.toPx(), StrokeCap.Round)
              }
            },
          horizontalAlignment = if (classic) Alignment.CenterHorizontally else Alignment.Start,
          verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
          val align = if (classic) TextAlign.Center else TextAlign.Start
          val fontSize = (fontScale * when {
            classic && active -> DEFAULT_TEXT_SIZE * 1.2f
            classic -> DEFAULT_TEXT_SIZE
            active -> 24f
            else -> 20f
          }).sp
          if (selected) {
            LyricMultiLine(
              theme.textPrimary, theme.textSecondary, fontSize, wordProgress, line, align,
              if (classic) FontWeight.Normal else FontWeight.Bold
            )
          } else {
            Text(line.content, color = theme.textSecondary, fontSize = fontSize,
              lineHeight = fontSize * 1.32f, textAlign = align)
          }
          line.translation?.takeIf(String::isNotBlank)?.let {
            val translationSize = (15f * fontScale).sp
            Text(it, color = theme.textSecondary, fontSize = translationSize,
              lineHeight = translationSize * 1.34f, textAlign = align)
          }
        }
      }
    }
    if (!reading.following) {
      Row(
        Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).clip(theme.controlShape)
          .background(theme.surface).clickable(role = Role.Button) { reading.resume() }
          .heightIn(min = 44.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
      ) {
        centerLine?.let { lyrics.getOrNull(it) }?.let {
          Text(it.formattedTime, fontSize = 12.sp, color = theme.textSecondary)
        }
        Text(stringResource(R.string.player_current_line), color = theme.highlight,
          fontWeight = FontWeight.Bold, fontSize = 14.sp)
      }
    }

    // A jump to an unmeasured line first brings it on screen, then centres its measured height.
    // Manual scrolling cancels this effect and never starts a timeout that takes away the page.
    LaunchedEffect(current, currentHeight, half, animate) {
      val target = current ?: return@LaunchedEffect
      if (half <= 0.dp) return@LaunchedEffect
      val height = currentHeight
      val shift = ((height ?: 0) / 2).coerceAtMost(halfPx)
      if (animate && height != null) list.animateScrollToItem(target, shift)
      else list.scrollToItem(target, shift)
    }
  }
}

private fun Modifier.fadeEdges() = graphicsLayer {
  compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
  val mask = Brush.verticalGradient(
    0f to Color.Transparent, .14f to Color.Black, .86f to Color.Black, 1f to Color.Transparent
  )
  onDrawWithContent {
    drawContent()
    drawRect(mask, blendMode = BlendMode.DstIn)
  }
}
