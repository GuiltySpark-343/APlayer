package remix.myplayer.sync

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.zxing.BinaryBitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

internal object PairingQr {
  private fun read(source: LuminanceSource) = try {
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text.takeIf { it.length <= 4096 }
  } catch (_: ReaderException) {
    null
  }

  fun decodeFrame(data: ByteArray, width: Int, height: Int): String? {
    if (width <= 0 || height <= 0 || data.size < width.toLong() * height) return null
    return read(PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false))
  }

  fun decodeImage(context: Context, uri: Uri): String? {
    if (uri.scheme != "content") return null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    fun decode() = context.contentResolver.openInputStream(uri)?.use {
      BitmapFactory.decodeStream(it, null, options)
    }
    return try {
      decode()
      if (options.outWidth !in 1..32768 || options.outHeight !in 1..32768) return null
      while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 1600) {
        options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
      }
      options.inJustDecodeBounds = false
      val image = decode() ?: return null
      try {
        val w = image.width
        val h = image.height
        if (w.toLong() * h > 3000000) return null
        val pixels = IntArray(w * h)
        image.getPixels(pixels, 0, w, 0, 0, w, h)
        read(RGBLuminanceSource(w, h, pixels))
      } finally {
        image.recycle()
      }
    } catch (_: Exception) {
      null
    }
  }
}
