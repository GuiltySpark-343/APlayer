package remix.myplayer.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

/** Accent is a fill with its own foreground. It can be brighter than the two inks. */
internal data class Palette(
  val background: Color,
  val surface: Color,
  val text: Color,
  val caption: Color,
  val primary: Color,
  val secondary: Color,
  val accent: Color
)

private fun rgb(value: Int) = Color(value or 0xff000000.toInt())

private fun palette(bg: Int, surface: Int, text: Int, caption: Int, primary: Int, secondary: Int, accent: Int) =
  Palette(rgb(bg), rgb(surface), rgb(text), rgb(caption), rgb(primary), rgb(secondary), rgb(accent))

internal fun Skin.palette(light: Boolean, swatch: Color?): Palette = when (this) {
  Skin.CLASSIC -> if (light) {
    palette(0xffffff, 0xffffff, 0x1c1b19, 0x6d6c69, 0x698cf6, 0x698cf6, 0x698cf6)
  } else {
    palette(0x242428, 0x1d1a1d, 0xffffff, 0xbdbabe, 0x698cf6, 0x698cf6, 0x698cf6)
  }
  Skin.FLOW -> {
    val base = if (light) {
      palette(0xf6f1f6, 0xfffbff, 0x261f32, 0x62586a, 0x913958, 0x524787, 0xa84463)
    } else {
      palette(0x152032, 0x272c40, 0xfff8fc, 0xccc9d9, 0xffb398, 0xd5c4ff, 0xfff8fc)
    }
    if (swatch == null) base else base.copy(
      background = lerp(base.background, swatch, 0.09f),
      surface = lerp(base.surface, swatch, 0.11f),
      primary = lerp(base.primary, swatch, 0.68f),
      secondary = lerp(base.secondary, swatch, 0.32f),
      accent = lerp(base.accent, swatch, 0.3f)
    )
  }
  Skin.RECORD -> if (light) {
    palette(0xf4eddf, 0xfffbf2, 0x2b231c, 0x675646, 0x934019, 0x754428, 0x2a241e)
  } else {
    palette(0x241e18, 0x332a21, 0xfff3da, 0xd6c3ac, 0xffad78, 0xedd3a4, 0xf9e8cc)
  }
  Skin.MEMO -> if (light) {
    palette(0xf5efde, 0xfffcf1, 0x183634, 0x4c605b, 0x16524a, 0x825022, 0x194a43)
  } else {
    palette(0x102f2d, 0x1e403d, 0xfff8e9, 0xc5d8ce, 0xffce8f, 0xffbb94, 0xf7d294)
  }
  Skin.WHITE -> if (light) {
    palette(0xfcfcff, 0xf2f4fc, 0x171924, 0x555c70, 0x153fd9, 0x203fa5, 0x204af0)
  } else {
    palette(0x131620, 0x1e2332, 0xf5f7ff, 0xbdc5dc, 0x9ab6ff, 0xc2ccff, 0xb0c2ff)
  }
  Skin.PULSE -> if (light) {
    palette(0xe9f9f5, 0xfafffc, 0x052822, 0x375e55, 0x005e4e, 0x015758, 0x065649)
  } else {
    palette(0x050a0a, 0x0f1d1c, 0xf1fffb, 0xa2c6ba, 0x60efc4, 0x89dac9, 0x60efc4)
  }
  Skin.MIST -> if (light) {
    palette(0xeaf1e9, 0xfcfaf1, 0x183d37, 0x456057, 0x205b51, 0x9b4027, 0x215e53)
  } else {
    palette(0x152723, 0x213932, 0xecf6ed, 0xb9ccc1, 0x9ad9bc, 0xffad8d, 0x9ed6bc)
  }
  Skin.POP -> if (light) {
    palette(0xeee6ff, 0xfffbf0, 0x241831, 0x614d71, 0x5a269a, 0x9f295c, 0xffdb52)
  } else {
    palette(0x241736, 0x37244b, 0xfff5ff, 0xddc9f0, 0xffdd63, 0xffa4bf, 0xffdb52)
  }
}

/** For opaque sRGB fills, the stronger of pure black and pure white always clears 4.5:1. */
fun Color.readableForeground(): Color = if (luminance() > 0.17913f) Color.Black else Color.White

/** Move ink towards the nearer end of the reading scale only if contrast is insufficient. */
internal fun Color.readableOn(surface: Color): Color {
  val target = surface.readableForeground()
  val background = surface.luminance() + 0.05f
  for (step in 0..19) {
    val candidate = if (step == 0) this else lerp(this, target, step / 20f)
    val ink = candidate.luminance() + 0.05f
    if (maxOf(ink, background) >= 4.55f * minOf(ink, background)) return candidate
  }
  return target
}
