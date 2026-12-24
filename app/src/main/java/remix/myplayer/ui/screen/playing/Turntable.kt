package remix.myplayer.ui.screen.playing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import remix.myplayer.ui.theme.VinylMaterial
import kotlin.math.sin

private val brass = Color(0xffdeb574)
private val chrome = Color(0xfffff2d3)
private val graphite = Color(0xff211e20)
private val spindle = Offset(160f, 168f)
private val pivot = Offset(280f, 36f)

@Composable
internal fun Turntable(
  unit: Dp, material: VinylMaterial, rotating: Boolean, progress: () -> Float,
  image: @Composable (Modifier) -> Unit
) {
  val angle = rotationAngle(rotating)
  ArtLayer {
    val shadowCenter = spindle + Offset(2f, 8f)
    drawCircle(Brush.radialGradient(
      .75f to Color.Black.copy(.6f), .9f to Color.Black.copy(.26f), 1f to Color.Transparent,
      center = shadowCenter, radius = 154f
    ), 154f, shadowCenter)
    disc(material)
  }
  image(frame(unit, 108, 116, 104, 104).graphicsLayer { rotationZ = angle.floatValue }.clip(CircleShape))
  ArtLayer {
    drawCircle(chrome.copy(.78f), 52.6f, spindle, style = Stroke(1.1f))
    drawCircle(Color.Black.copy(.25f), 8f, spindle + Offset(1f, 2f))
    drawCircle(graphite, 7.2f, spindle)
    drawCircle(Brush.radialGradient(listOf(chrome, Color(0xffaa9a82), graphite),
      spindle - Offset(2f, 2.2f), 7f), 5.6f, spindle)
    drawCircle(Color.Black.copy(.24f), 23f, pivot + Offset(2f, 3f))
    drawCircle(metal(pivot, 22f), 22f, pivot)
    drawCircle(graphite, 19.5f, pivot)
    drawCircle(brass.copy(.5f), 16.8f, pivot, style = Stroke(.8f))
  }
  // Rotate the complete arm around a fixed bearing. Progress never redraws the grooves.
  ArtLayer(Modifier.graphicsLayer {
    transformOrigin = TransformOrigin(pivot.x / 320f, pivot.y / 320f)
    rotationZ = -14f + 24f * progress().coerceIn(0f, 1f)
  }) { arm() }
  ArtLayer {
    drawCircle(metal(pivot, 13f), 13f, pivot)
    drawCircle(Color(0xff765539), 9.8f, pivot)
    drawCircle(metal(pivot, 9f), 8.8f, pivot)
    drawCircle(Color(0xff392e26), 3.5f, pivot)
    drawLine(chrome.copy(.55f), pivot - Offset(.6f, 2f), pivot + Offset(.6f, 2f), 1f)
  }
}

@Composable
internal fun MiniRecord(material: VinylMaterial, modifier: Modifier) {
  Canvas(modifier) {
    scale(size.minDimension / 320f, Offset.Zero) {
      translate(0f, -8f) {
        disc(material, miniature = true)
        drawCircle(Brush.verticalGradient(listOf(Color(0xff54457a), Color(0xffffb274), graphite),
          118f, 220f), 51f, spindle)
        drawCircle(chrome, 9f, spindle)
      }
    }
  }
}

private fun DrawScope.disc(material: VinylMaterial, miniature: Boolean = false) {
  val (deep, mid, bright) = when (material) {
    VinylMaterial.BLACK -> Triple(Color(0xff090a0d), Color(0xff151518), Color(0xff292a2d))
    VinylMaterial.AMBER -> Triple(Color(0xff792911), Color(0xffc26018), Color(0xffffbe51))
    VinylMaterial.SEA_SALT -> Triple(Color(0xff093837), Color(0xff137171), Color(0xff83ded0))
    VinylMaterial.SUNSET -> Triple(Color(0xff502039), Color(0xffaa445e), Color(0xffff996d))
  }
  val black = material == VinylMaterial.BLACK
  drawCircle(deep, 140f, spindle)
  drawCircle(Brush.sweepGradient(
    0f to mid, .10f to bright, .21f to mid, .34f to deep, .43f to mid, .54f to bright,
    .61f to mid, .68f to bright, .79f to deep, .91f to bright, 1f to mid, center = spindle
  ), 138.5f, spindle)
  val edge = Brush.radialGradient(
    .34f to deep, .45f to deep.copy(.45f), .61f to Color.Transparent,
    .78f to bright.copy(.14f), .92f to deep.copy(.24f), 1f to deep.copy(.93f),
    center = spindle, radius = 139f
  )
  drawCircle(edge, 139f, spindle)
  val grooves = if (miniature) 11 else 68
  val pitch = 75f / grooves
  repeat(grooves) { i ->
    val r = 61f + pitch * i
    val variation = .5f + .5f * sin(i * 14.12f)
    drawCircle(Color.Black.copy(.23f + .22f * variation), r, spindle, style = Stroke(pitch * .37f))
    drawCircle(chrome.copy((if (black) .075f else .18f) + .08f * variation),
      r + pitch * .46f, spindle, style = Stroke(pitch * .24f))
    if (i % 13 == 0) drawCircle(deep.copy(.55f), r, spindle, style = Stroke(pitch))
  }
  // Two broad reflections broken into bands, like the fan of light on a pressed groove.
  val glint = if (black) Color(0xfffff9eb) else Color(0xffffe9bd)
  val clear = glint.copy(0f)
  val highlights = Brush.sweepGradient(
    .00f to clear, .05f to clear, .08f to glint.copy(.075f), .093f to glint.copy(.035f),
    .115f to glint.copy(.18f), .14f to glint.copy(.05f), .178f to clear, .26f to clear,
    .34f to glint.copy(.075f), .39f to clear, .53f to clear, .58f to glint.copy(.085f),
    .595f to glint.copy(.03f), .619f to glint.copy(.23f), .636f to glint.copy(.09f),
    .70f to clear, .79f to clear, .84f to glint.copy(.075f), .88f to clear, 1f to clear,
    center = spindle
  )
  drawCircle(highlights, 136f, spindle)
  for (r in listOf(137.5f, 135.5f, 63.5f, 58.5f)) {
    drawCircle(chrome.copy(if (black) .24f else .48f), r, spindle, style = Stroke(.7f))
  }
  drawCircle(deep, 58f, spindle)
  drawCircle(mid, 56.2f, spindle)
  drawCircle(brass.copy(.85f), 53.5f, spindle, style = Stroke(1f))
}

private fun metal(center: Offset, radius: Float) = Brush.linearGradient(
  listOf(Color(0xff432e1b), brass, chrome, Color(0xffb58e57), Color(0xff695238), chrome),
  center - Offset(radius, radius * .3f), center + Offset(radius, radius * .3f)
)

private fun DrawScope.arm() {
  val bend = Offset(278f, 130f)
  val head = Offset(246f, 169f)
  val tube = Path().apply {
    moveTo(pivot.x, pivot.y)
    lineTo(bend.x, bend.y - 5f)
    quadraticTo(bend.x, bend.y, bend.x - 3f, bend.y + 4f)
    lineTo(head.x, head.y)
  }
  translate(2.5f, 3f) {
    drawPath(tube, Color.Black.copy(.23f), style = Stroke(10f, cap = StrokeCap.Round))
  }
  drawPath(tube, Color(0xff765434), style = Stroke(8f, cap = StrokeCap.Round))
  drawPath(tube, brass, style = Stroke(6f, cap = StrokeCap.Round))
  translate(-1f, -.8f) { drawPath(tube, chrome, style = Stroke(2.6f, cap = StrokeCap.Round)) }
  translate(-2.6f, -1f) { drawPath(tube, Color.White.copy(.8f), style = Stroke(.7f)) }
  val housing = Brush.horizontalGradient(listOf(graphite, Color(0xff5b5653), graphite), 272f, 287f)
  drawRoundRect(housing, Offset(272f, 7f), Size(16f, 57f), CornerRadius(4f))
  drawRect(metal(pivot, 9f), Offset(272f, 13f), Size(16f, 4f))
  rotate(39f, head) {
    panel(Color.Black.copy(.45f), 238f, 153f, 22f, 36f, 4f)
    drawRoundRect(
      Brush.linearGradient(listOf(graphite, Color(0xff494541), Color(0xff151519)),
        Offset(236f, 154f), Offset(254f, 180f)),
      Offset(236f, 151f), Size(20f, 35f), CornerRadius(3f)
    )
    panel(brass, 239f, 179f, 14f, 5f, 1f)
    drawCircle(brass, 1.5f, Offset(246f, 157f))
    drawLine(brass, Offset(256f, 157f), Offset(266f, 157f), 2f)
    drawLine(chrome, Offset(266f, 157f), Offset(266f, 177f), 1.4f, StrokeCap.Round)
  }
}
