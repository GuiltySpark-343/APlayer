package remix.myplayer.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private fun DrawScope.ridges(color: Color, y: Float, lift: Float) {
  val path = Path().apply {
    moveTo(0f, y)
    cubicTo(size.width * .2f, y, size.width * .26f, y - lift, size.width * .44f, y - lift * .4f)
    cubicTo(size.width * .67f, y + lift, size.width * .77f, y - lift * 1.5f, size.width, y - lift)
    lineTo(size.width, size.height)
    lineTo(0f, size.height)
    close()
  }
  drawPath(path, color)
}

/** Still motifs stay at the margins and never animate under scrolling text. */
fun Modifier.themeBackdrop(theme: AppTheme): Modifier = drawBehind {
  val ink = theme.highlight
  val w = size.width
  val h = size.height
  drawRect(theme.mainBackground)
  if (theme.isBlack) return@drawBehind
  when (theme.skin) {
    Skin.FLOW -> {
      drawRect(Brush.linearGradient(
        listOf(ink.copy(alpha = .13f), theme.secondary.copy(alpha = .04f), Color.Transparent),
        Offset(w, 0f), Offset(w * .2f, h)
      ))
    }
    Skin.RECORD -> {
      val center = Offset(w * .83f, -h * .15f)
      repeat(13) { drawCircle(ink.copy(.075f), 26.dp.toPx() + it * 5.dp.toPx(), center, style = Stroke(1.dp.toPx())) }
    }
    Skin.MEMO -> {
      val edge = h - 5.dp.toPx()
      repeat((w / 10.dp.toPx()).toInt()) { index ->
        val x = index * 10.dp.toPx()
        drawLine(ink.copy(.24f), Offset(x, edge), Offset(x + 4.dp.toPx(), edge), 1.dp.toPx())
      }
    }
    Skin.WHITE -> drawLine(theme.outline, Offset(0f, h), Offset(w, h), 1.dp.toPx())
    Skin.PULSE -> {
      repeat(46) { index ->
        val x = w * (.49f + index * .011f)
        val length = (4 + (index * 37) % 17).dp.toPx()
        drawLine(ink.copy(.14f), Offset(x, h), Offset(x, h - length), 1.5.dp.toPx())
      }
    }
    Skin.MIST -> {
      drawCircle(theme.secondary.copy(.13f), 17.dp.toPx(), Offset(w * .71f, h * .44f))
      ridges(ink.copy(.07f), h * .74f, h * .33f)
      ridges(ink.copy(.09f), h * .94f, h * .25f)
    }
    Skin.POP -> {
      val pitch = 10.dp.toPx()
      for (x in 0..(w / pitch).toInt()) for (y in 0..(h / pitch).toInt()) {
        drawCircle(ink.copy(.10f), .8.dp.toPx(), Offset(x * pitch, y * pitch))
      }
    }
    Skin.CLASSIC -> Unit
  }
}

@Composable
fun AppearanceMark(
  look: PlayerLook,
  modifier: Modifier,
  theme: AppTheme = LocalTheme.current,
  vinyl: VinylMaterial = VinylMaterial.BLACK
) {
  Canvas(modifier) { drawMark(theme, look, vinyl) }
}

/** Reuses the selected skin's illustration for missing artwork. Does not initiate an image request. */
class ArtworkPlaceholder(
  private val theme: AppTheme,
  private val fullBleed: Boolean = false
) : Painter() {
  override val intrinsicSize: Size get() = Size.Unspecified
  override fun DrawScope.onDraw() {
    drawRect(theme.selection)
    if (fullBleed && size.minDimension > 0f) {
      // Fill the entire print or label without putting another frame inside the player artwork.
      clipRect {
        scale(1.3f * size.maxDimension / size.minDimension) {
          drawMark(theme, PlayerLook.COVER, VinylMaterial.BLACK)
        }
      }
    } else {
      drawMark(theme, theme.skin.player, VinylMaterial.BLACK)
    }
  }
}

private fun DrawScope.drawMark(theme: AppTheme, look: PlayerLook, vinyl: VinylMaterial) {
  val unit = size.minDimension / 100f
  val center = Offset(50f, 50f)
  val ink = theme.highlight
  val paper = Color(0xfffff3d9)
  val night = Color(0xff221d30)
  val gold = Color(0xffffcf68)
  fun frame(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float) =
    drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(r))
  fun album() {
    val sky = Brush.verticalGradient(listOf(Color(0xff534972), Color(0xfff69481), gold), 5f, 80f)
    drawRect(sky, size = Size(100f, 100f))
    drawCircle(paper, 13f, Offset(62f, 39f))
    val hills = Path().apply {
      moveTo(0f, 64f); lineTo(29f, 43f); lineTo(44f, 60f); lineTo(79f, 41f); lineTo(100f, 63f)
      lineTo(100f, 100f); lineTo(0f, 100f); close()
    }
    drawPath(hills, Color(0xff76516d))
    drawCircle(Color(0xff2e3656), 118f, Offset(31f, 182f))
  }

  withTransform({
    translate((size.width - unit * 100f) / 2, (size.height - unit * 100f) / 2)
    scale(unit, unit, Offset.Zero)
  }) {
    when (look) {
      PlayerLook.VINYL -> {
        val body = when (vinyl) {
          VinylMaterial.BLACK -> Color(0xff1a191e)
          VinylMaterial.AMBER -> Color(0xffb65e1a)
          VinylMaterial.SEA_SALT -> Color(0xff347c82)
          VinylMaterial.SUNSET -> Color(0xffa44564)
        }
        drawCircle(body, 45f, center)
        drawCircle(paper.copy(.35f), 44f, center, style = Stroke(1.4f))
        repeat(8) { drawCircle(paper.copy(.22f), 21f + it * 2.8f, center, style = Stroke(.8f)) }
        drawArc(paper.copy(.12f), 212f, 22f, true, Offset(6f, 6f), Size(88f, 88f))
        drawArc(paper.copy(.12f), 32f, 22f, true, Offset(6f, 6f), Size(88f, 88f))
        clipPath(Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, 18f)) }) { album() }
        drawCircle(gold, 4f, center)
        drawCircle(night, 2f, center)
        drawLine(gold, Offset(90f, 14f), Offset(89f, 49f), 3f, StrokeCap.Round)
        drawLine(gold, Offset(89f, 49f), Offset(75f, 68f), 3f, StrokeCap.Round)
        drawCircle(night, 7f, Offset(90f, 14f))
        drawCircle(gold, 4f, Offset(90f, 14f))
      }
      PlayerLook.INSTANT, PlayerLook.PRINT, PlayerLook.STICKER, PlayerLook.COVER -> {
        val angle = when (look) {
          PlayerLook.INSTANT -> -7f
          PlayerLook.STICKER -> -5f
          else -> 0f
        }
        if (look == PlayerLook.INSTANT) rotate(7f, center) {
          frame(Color(0xffcaad7d), 12f, 9f, 78f, 84f, 2f)
        }
        rotate(angle, center) {
          when (look) {
            PlayerLook.INSTANT -> frame(paper, 10f, 6f, 80f, 88f, 2f)
            PlayerLook.STICKER -> {
              frame(night, 9f, 10f, 87f, 87f, 14f)
              frame(paper, 8f, 8f, 84f, 84f, 13f)
            }
            PlayerLook.PRINT -> frame(ink, 16f, 16f, 74f, 74f, 0f)
            else -> Unit
          }
          val box = when (look) {
            PlayerLook.INSTANT -> androidx.compose.ui.geometry.RoundRect(15f, 12f, 85f, 77f, CornerRadius(1f))
            PlayerLook.PRINT -> androidx.compose.ui.geometry.RoundRect(10f, 10f, 84f, 84f, CornerRadius.Zero)
            PlayerLook.STICKER -> androidx.compose.ui.geometry.RoundRect(12f, 12f, 88f, 88f, CornerRadius(10f))
            else -> androidx.compose.ui.geometry.RoundRect(6f, 6f, 94f, 94f, CornerRadius(14f))
          }
          clipPath(Path().apply { addRoundRect(box) }) { album() }
          if (look == PlayerLook.INSTANT) {
            frame(Color(0xff9c5b3a), 18f, 83f, 26f, 3f, 1f)
            frame(Color(0xffebca88), 36f, 2f, 30f, 9f, 0f)
          }
        }
        if (look == PlayerLook.STICKER) {
          val star = Path().apply {
            repeat(16) {
              val a = it * PI / 8
              val r = if (it % 2 == 0) 18f else 12f
              val x = 79f + cos(a).toFloat() * r
              val y = 20f + sin(a).toFloat() * r
              if (it == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
          }
          drawPath(star, gold)
          drawPath(star, night, style = Stroke(2.5f))
          drawCircle(night, 1.5f, Offset(75f, 17f))
          drawCircle(night, 1.5f, Offset(83f, 17f))
          drawArc(night, 25f, 130f, false, Offset(74f, 16f), Size(10f, 10f), style = Stroke(1.5f))
        }
      }
      PlayerLook.MOON -> {
        clipPath(Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, 43f)) }) {
          drawRect(paper, size = Size(100f, 100f))
          drawCircle(Color(0xffce6548), 11f, Offset(64f, 28f))
          drawCircle(Color(0xffabc9b4), 67f, Offset(29f, 104f))
          drawCircle(Color(0xff518474), 70f, Offset(92f, 108f))
          drawCircle(Color(0xff214e46), 72f, Offset(31f, 128f))
        }
        drawCircle(ink, 46f, center, style = Stroke(2f))
        frame(Color(0xffb2482b), 75f, 67f, 15f, 24f, 1f)
        repeat(2) { frame(paper, 79f, 73f + 8f * it, 7f, 3f, 1f) }
      }
      PlayerLook.WAVE -> {
        frame(Color(0xff0a2320), 4f, 4f, 92f, 92f, 10f)
        val mint = Color(0xff63f1c9)
        repeat(9) { i -> drawLine(mint.copy(.12f), Offset(7f, 10f + i * 10f), Offset(93f, 10f + i * 10f)) }
        listOf(6, 10, 17, 26, 19, 7, 12, 32, 27, 16, 9, 17, 12, 8, 5).forEachIndexed { i, h ->
          val x = 15f + i * 5
          drawLine(mint, Offset(x, 50f - h), Offset(x, 50f + h), 3f, StrokeCap.Round)
        }
      }
      PlayerLook.TAPE -> {
        frame(night, 3f, 17f, 94f, 66f, 9f)
        frame(gold, 8f, 22f, 84f, 44f, 5f)
        frame(night, 15f, 37f, 70f, 24f, 12f)
        for (x in listOf(29f, 71f)) {
          drawCircle(paper, 9f, Offset(x, 49f))
          drawCircle(night, 4f, Offset(x, 49f))
        }
        frame(paper, 27f, 72f, 46f, 5f, 2f)
      }
      PlayerLook.AUTO -> {
        drawCircle(ink, 37f, center, style = Stroke(5f))
        drawArc(ink, 30f, 225f, false, Offset(27f, 27f), Size(46f, 46f), style = Stroke(6f))
        drawCircle(ink, 9f, center)
      }
    }
  }
}
