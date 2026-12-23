package remix.myplayer.sync

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows

class PairingQrTest : SyncAndroidTest() {
  @Test fun readsARealDesktopStyleTicketFromTheCameraLumaPlane() {
    val content = """{"service":"APlayer","v":1,"address":"192.168.1.28","port":47321,"host":"aplayer-0123456789ab.local","sha256":"${"ab".repeat(32)}","code":"00123456","expiresAt":"2099-01-01T10:03:00Z"}"""
    val bits = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 600, 600)
    val y = ByteArray(600 * 600) { if (bits[it % 600, it / 600]) 0 else 255.toByte() }
    val qr = PairingQr.decodeFrame(y, 600, 600)
    assertEquals(content, qr)
    assertEquals("00123456", LanClient().ticket(qr!!).code)
    assertNull(PairingQr.decodeFrame(ByteArray(30), 600, 600))
    assertNull(PairingQr.decodeFrame(ByteArray(640 * 480), 640, 480))
  }

  @Test fun readsOnlyTheImageSelectedByTheSystemPicker() {
    val context = RuntimeEnvironment.getApplication()
    val uri = Uri.parse("content://fixture/selected")
    val bits = QRCodeWriter().encode("APlayer ticket", BarcodeFormat.QR_CODE, 384, 384)
    val pixels = IntArray(384 * 384) { if (bits[it % 384, it / 384]) Color.BLACK else Color.WHITE }
    val out = ByteArrayOutputStream()
    Bitmap.createBitmap(pixels, 384, 384, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
    Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { out.toByteArray().inputStream() }
    assertEquals("APlayer ticket", PairingQr.decodeImage(context, uri))
    assertNull(PairingQr.decodeImage(context, Uri.parse("file:///example")))
  }
}
