package remix.myplayer.ui.screen.playing

import android.graphics.Bitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.random.Random

/** A single, repeatable paper texture for large shaded surfaces and instant photo borders. */
private val texture by lazy {
  val random = Random(83)
  val pixels = IntArray(96 * 96) {
    val luminance = if (random.nextBoolean()) 0x00ffffff else 0
    (random.nextInt(17) shl 24) or luminance
  }
  val tile = Bitmap.createBitmap(pixels, 96, 96, Bitmap.Config.ARGB_8888).asImageBitmap()
  ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated))
}

internal fun Modifier.paperGrain() = drawBehind { drawRect(texture) }
