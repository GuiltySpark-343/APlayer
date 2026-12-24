package remix.myplayer.ui.screen.playing

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.isActive
import remix.myplayer.R
import remix.myplayer.data.model.audio.Song
import remix.myplayer.ui.theme.CoverStyle
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.PlayerLook
import remix.myplayer.util.yearDirectory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** All frames share a 320-unit artboard. Only the supplied image knows about Glide. */
@Composable
internal fun PlayerArtwork(
  modifier: Modifier,
  song: Song,
  rotating: Boolean,
  progress: () -> Float,
  image: @Composable (Modifier) -> Unit
) {
  val theme = LocalTheme.current
  val value = theme.appearance
  if (value.isClassicPlayer) {
    image(modifier.clip(RoundedCornerShape(8.dp)))
    return
  }
  BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
    val edge = minOf(maxHeight, maxWidth)
    val unit = edge / 320
    val look = value.resolvedPlayer
    val folder = remember(song.data) { if (song.isLocal()) yearDirectory(song.data) else null }
    val caption = song.album.ifBlank { song.title }
    Box(Modifier.size(edge)) {
      when (look) {
        PlayerLook.VINYL -> Turntable(unit, value.vinyl, rotating, progress, image)
        PlayerLook.INSTANT -> InstantPhoto(unit, folder, caption, value.photo, image)
        PlayerLook.PRINT -> {
          ArtLayer {
            panel(theme.highlight, 32f, 29f, 266f, 276f, 1f)
            panel(theme.surface, 20f, 17f, 266f, 276f, 1f)
            drawRect(theme.outline, Offset(20f, 17f), Size(266f, 276f), style = Stroke(1f))
            inscription("A  /  LP", 33f, 278f, 12f, theme.highlight)
            inscription(caption, 100f, 278f, 12f, theme.textPrimary, maxWidth = 171f)
            repeat(21) { i ->
              val x = 225f + i * 2.25f
              drawLine(theme.highlight, Offset(x, 23f), Offset(x, 29f), .5f + i % 3 * .45f)
            }
          }
          image(frame(unit, 33, 35, 240, 220))
        }
        PlayerLook.MOON -> {
          ArtLayer {
            drawCircle(theme.highlight, 139f, Offset(160f, 158f), style = Stroke(2f))
            drawCircle(theme.highlight.copy(.42f), 134f, Offset(160f, 158f), style = Stroke(.7f))
            drawArc(theme.highlight.copy(.55f), 70f, 134f, false, Offset(17f, 15f),
              Size(286f, 286f), style = Stroke(1.5f))
          }
          image(frame(unit, 30, 28, 260, 260).clip(CircleShape))
          val seal = stringResource(R.string.skin_mist)
          ArtLayer {
            val red = Color(0xffac3921)
            val cream = Color(0xffffeed2)
            panel(red, 244f, 219f, 36f, 51f, 4f)
            drawRoundRect(cream, Offset(247f, 222f), Size(30f, 45f), CornerRadius(2f), style = Stroke(1f))
            if (seal.length == 2) {
              inscription(seal.take(1), 262f, 242f, 18f, cream, center = true)
              inscription(seal.takeLast(1), 262f, 262f, 18f, cream, center = true)
            } else {
              inscription("A", 262f, 253f, 23f, cream, center = true)
            }
          }
        }
        PlayerLook.STICKER -> {
          val ink = Color(0xff271936)
          val shape = RoundedCornerShape(unit * 30)
          Box(Modifier.fillMaxSize().rotate(-5f)) {
            Box(frame(unit, 38, 41, 260, 260).background(ink, shape))
            Box(frame(unit, 30, 30, 260, 260).background(Color.White, shape).border(unit * 3, ink, shape))
            image(frame(unit, 41, 41, 238, 238).clip(RoundedCornerShape(unit * 21)))
          }
          ArtLayer {
            smileSticker(Offset(265f, 54f), 43f)
            val cross = Offset(34f, 255f)
            for (i in 0..3) {
              val direction = Offset(cos(i * PI / 4).toFloat(), sin(i * PI / 4).toFloat()) * 18f
              drawLine(ink, cross - direction, cross + direction, 12f, StrokeCap.Round)
              drawLine(Color(0xffff849c), cross - direction, cross + direction, 7f, StrokeCap.Round)
            }
          }
        }
        PlayerLook.WAVE -> Waveform(unit, progress, image)
        PlayerLook.TAPE -> Cassette(unit, rotating, image)
        PlayerLook.COVER, PlayerLook.AUTO -> {
          val wide = value.cover == CoverStyle.WIDE
          val soft = value.cover == CoverStyle.SOFT
          val shape = RoundedCornerShape(unit * if (soft) 34 else 6)
          val rect = if (wide) frame(unit, 5, 56, 310, 208) else frame(unit, 13, 13, 294, 294)
          image(rect.shadow(if (soft) 18.dp else 7.dp, shape).clip(shape)
            .border(1.dp, Color.White.copy(if (soft) .34f else .13f), shape))
        }
      }
    }
  }
}

internal fun frame(unit: Dp, x: Int, y: Int, w: Int, h: Int) =
  Modifier.offset(unit * x, unit * y).size(unit * w, unit * h)

@Composable
internal fun ArtLayer(modifier: Modifier = Modifier, paint: DrawScope.() -> Unit) {
  Canvas(modifier.fillMaxSize()) {
    if (size.minDimension > 0) scale(size.minDimension / 320f, Offset.Zero) { paint() }
  }
}

internal fun DrawScope.panel(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float) {
  drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(r))
}

/** Tiny lettering printed on the physical art. Accessible metadata is laid out as regular Text. */
internal fun DrawScope.inscription(
  value: String, x: Float, y: Float, size: Float, color: Color,
  center: Boolean = false, maxWidth: Float = 320f
) {
  val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = size
    typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
    this.color = color.toArgb()
  }
  val label = if (paint.measureText(value) > maxWidth) {
    val limit = paint.breakText(value, true, maxWidth - paint.measureText("…"), null)
    value.take(limit) + "…"
  } else value
  drawContext.canvas.nativeCanvas.drawText(label, x, y, paint)
}

internal fun DrawScope.smileSticker(at: Offset, radius: Float) {
  val ink = Color(0xff241831)
  val outline = Path().apply {
    repeat(24) { i ->
      val a = i * PI / 12
      val r = radius * if (i % 2 == 0) 1f else .8f
      val p = at + Offset(cos(a).toFloat(), sin(a).toFloat()) * r
      if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
    }
    close()
  }
  drawPath(outline, Color(0xffffd545))
  drawPath(outline, ink, style = Stroke(radius * .06f))
  for (x in listOf(-.2f, .2f)) drawCircle(ink, radius * .065f, at + Offset(x, -.18f) * radius)
  drawArc(ink, 22f, 136f, false, at - Offset(.37f, .35f) * radius,
    Size(radius * .74f, radius * .7f), style = Stroke(radius * .07f, cap = StrokeCap.Round))
}

/** No frame clock is requested while hidden or paused. Resume at the previous angle. */
@Composable
internal fun rotationAngle(rotating: Boolean): FloatState {
  val angle = remember { mutableFloatStateOf(0f) }
  LaunchedEffect(rotating) {
    if (!rotating) return@LaunchedEffect
    var previous = withFrameNanos { it }
    while (isActive) {
      val now = withFrameNanos { it }
      angle.floatValue = (angle.floatValue + (now - previous) / 1_000_000_000f * 24f) % 360f
      previous = now
    }
  }
  return angle
}

@Composable
private fun Waveform(unit: Dp, progress: () -> Float, image: @Composable (Modifier) -> Unit) {
  val mint = Color(0xff77ffcf)
  val shape = RoundedCornerShape(unit * 12)
  image(frame(unit, 15, 15, 290, 290).shadow(6.dp, shape).clip(shape))
  ArtLayer {
    drawRoundRect(
      Brush.verticalGradient(listOf(Color.Transparent, Color(0x40142b26), Color(0xff001b1b)), 30f, 278f),
      Offset(15f, 15f), Size(290f, 290f), CornerRadius(12f)
    )
    repeat(7) { i ->
      val y = 192f + i * 14f
      drawLine(mint.copy(.15f), Offset(26f, y), Offset(294f, y), .5f)
    }
    val fraction = progress()
    repeat(87) { i ->
      val x = 31f + i * 3f
      val h = 2f + (1f + sin(i * .68f)) * 7f + (i * 83 % 13) * (1f + sin(i * .21f))
      drawLine(if (i / 86f <= fraction) mint else mint.copy(.48f),
        Offset(x, 231f - h), Offset(x, 231f + h), 1.8f, StrokeCap.Round)
      if (i % 2 == 0) drawLine(mint.copy(.8f), Offset(x, 286f),
        Offset(x, if (i % 10 == 0) 277f else 282f), 1f)
    }
    val cursor = 31f + fraction * 258f
    drawLine(Color.White, Offset(cursor, 186f), Offset(cursor, 274f), 1.4f)
    drawCircle(Color.White, 3f, Offset(cursor, 186f))
  }
}

@Composable
private fun Cassette(unit: Dp, rotating: Boolean, image: @Composable (Modifier) -> Unit) {
  val black = Color(0xff211e23)
  val ivory = Color(0xffefe3c3)
  val angle = rotationAngle(rotating)
  Box(frame(unit, 8, 59, 304, 202).shadow(9.dp, RoundedCornerShape(unit * 10)))
  ArtLayer {
    panel(black, 8f, 59f, 304f, 202f, 10f)
    drawRoundRect(Color(0xff686367), Offset(12f, 63f), Size(296f, 194f),
      CornerRadius(7f), style = Stroke(1.2f))
    panel(ivory, 23f, 74f, 274f, 145f, 7f)
    for (i in 0..4) panel(Color(0xffbe542e), 23f, 181f + 5f * i, 274f, 3f, 0f)
    inscription("A", 33f, 99f, 22f, black)
    inscription("STEREO", 30f, 118f, 9f, black)
    inscription("TYPE I", 252f, 96f, 10f, black)
    panel(Color(0xff363338), 64f, 225f, 192f, 35f, 6f)
    for (x in listOf(20f, 300f)) for (y in listOf(71f, 248f)) {
      drawCircle(Color(0xffaea99e), 4f, Offset(x, y))
      drawLine(black, Offset(x - 2f, y + 2f), Offset(x + 2f, y - 2f), 1.5f)
    }
    for (x in listOf(83f, 237f)) {
      drawCircle(black, 7f, Offset(x, 244f))
      drawCircle(ivory, 5f, Offset(x, 244f))
    }
    repeat(11) { i -> panel(black, 105f + 11f * i, 236f, 5f, 12f, 2f) }
  }
  image(frame(unit, 74, 78, 172, 60).clip(RoundedCornerShape(unit * 3)))
  ArtLayer {
    panel(black, 47f, 131f, 226f, 66f, 32f)
    panel(Color(0xff595451), 110f, 150f, 100f, 27f, 4f)
    repeat(15) { i ->
      val x = 118f + i * 6f
      drawLine(ivory, Offset(x, 154f), Offset(x, if (i % 7 == 0) 166f else 160f), 1f)
    }
  }
  for (left in listOf(58, 218)) {
    Canvas(frame(unit, left, 142, 44, 44).graphicsLayer { rotationZ = angle.floatValue }) {
      val r = size.minDimension / 2f
      drawCircle(ivory, r)
      drawCircle(black, r * .66f)
      repeat(6) {
        val a = it * PI / 3
        drawCircle(ivory, r * .14f, center + Offset(cos(a).toFloat(), sin(a).toFloat()) * (r * .63f))
      }
    }
  }
}
