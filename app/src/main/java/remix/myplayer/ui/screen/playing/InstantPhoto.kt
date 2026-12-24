package remix.myplayer.ui.screen.playing

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import remix.myplayer.R
import remix.myplayer.ui.theme.PhotoStyle
import remix.myplayer.util.YearDirectory

private val paper = Color(0xfffff8e9)
private val ink = Color(0xff403427)
private val vermilion = Color(0xffb53c1e)

@Composable
internal fun InstantPhoto(
  unit: Dp, folder: YearDirectory?, caption: String, style: PhotoStyle,
  image: @Composable (Modifier) -> Unit
) {
  val shape = RoundedCornerShape(unit * 2)
  val label = stringResource(R.string.player_stamp)
  val fallback = caption.ifBlank { stringResource(R.string.player_archive) }
  Box(Modifier.fillMaxSize().rotate(5.5f)) {
    Box(frame(unit, 40, 23, 240, 274).shadow(8.dp, shape)
      .background(Brush.linearGradient(listOf(Color(0xfff0dfbd), Color(0xffa78c63)))))
  }
  Box(Modifier.fillMaxSize().rotate(-2.5f)) {
    Box(frame(unit, 34, 22, 252, 274).shadow(10.dp, shape).background(paper).paperGrain())
    image(frame(unit, 44, 32, 232, 226).clip(RoundedCornerShape(unit)))
    ArtLayer {
      drawRect(ink.copy(.18f), Offset(44f, 32f), androidx.compose.ui.geometry.Size(232f, 226f),
        style = Stroke(1f))
      if (style == PhotoStyle.YEAR && folder != null) {
        panel(ink, 46f, 264f, 62f, 26f, 2f)
        inscription(folder.year.toString(), 77f, 283f, 17f, paper, center = true)
        val note = folder.name.replaceFirst(folder.year.toString(), "").trim(' ', '-', '_', '年')
        inscription(note.ifBlank { caption }, 118f, 283f, 15f, ink, maxWidth = 153f)
      } else {
        inscription(folder?.name ?: fallback, 51f, 283f, 16f, ink,
          maxWidth = if (style == PhotoStyle.YEAR) 220f else 155f)
      }
    }
  }
  ArtLayer {
    rotate(7f, Offset(160f, 23f)) {
      val tape = Path().apply {
        moveTo(119f, 10f)
        lineTo(201f, 10f)
        repeat(6) { i ->
          lineTo(199f, 12f + i * 4f)
          lineTo(201f, 14f + i * 4f)
        }
        lineTo(119f, 34f)
        repeat(6) { i ->
          lineTo(121f, 32f - i * 4f)
          lineTo(119f, 30f - i * 4f)
        }
        close()
      }
      drawPath(tape, Color(0xd3e4cd94))
      repeat(8) { i ->
        drawLine(Color.White.copy(.1f), Offset(121f, 11f + i * 3f), Offset(199f, 11f + i * 3f), .7f)
      }
    }
    when (style) {
      PhotoStyle.STAMP -> postmark(folder?.year, label)
      PhotoStyle.STICKER -> smileSticker(Offset(252f, 252f), 42f)
      PhotoStyle.YEAR -> Unit
    }
  }
}

internal fun DrawScope.postmark(year: Int?, label: String) {
  val at = Offset(251f, 249f)
  rotate(15f, at) {
    drawCircle(paper, 39f, at)
    drawCircle(vermilion, 37f, at, style = Stroke(2f))
    drawCircle(vermilion.copy(.78f), 33.8f, at, style = Stroke(.9f))
    for (y in listOf(235f, 238f, 260f, 263f)) {
      drawLine(vermilion, Offset(221f, y), Offset(281f, y), if (y == 238f || y == 260f) 1.4f else .65f)
    }
    inscription("A P L A Y E R", 251f, 232f, 7.5f, vermilion, center = true)
    inscription(year?.toString() ?: "♪", 251f, 256f, 19f, vermilion, center = true)
    inscription(label, 251f, 274f, 9f, vermilion, center = true)
    for (x in listOf(231f, 271f)) drawCircle(vermilion, 1.2f, Offset(x, 270f))
  }
}
