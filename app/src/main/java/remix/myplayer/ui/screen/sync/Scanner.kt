@file:Suppress("DEPRECATION")

package remix.myplayer.ui.screen.sync

import android.hardware.Camera
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors
import remix.myplayer.R
import remix.myplayer.sync.PairingQr

@Composable
internal fun ScanDialog(close: () -> Unit, result: (String?) -> Unit) {
  val context = LocalContext.current
  val surface = remember { SurfaceView(context) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  AlertDialog(
    onDismissRequest = close,
    title = { Text(stringResource(R.string.sync_scan)) },
    text = {
      Column {
        Text(stringResource(R.string.sync_scan_hint))
        AndroidView(factory = { surface }, modifier = Modifier.fillMaxWidth().height(320.dp))
      }
    },
    confirmButton = {
      TextButton(onClick = close) { Text(stringResource(R.string.sync_cancel)) }
    }
  )
  DisposableEffect(lifecycle, surface) {
    val scanner = TicketCamera(surface, result)
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> scanner.resume()
        Lifecycle.Event.ON_PAUSE -> scanner.pause()
        else -> Unit
      }
    }
    surface.holder.addCallback(scanner)
    lifecycle.addObserver(observer)
    onDispose {
      lifecycle.removeObserver(observer)
      surface.holder.removeCallback(scanner)
      scanner.close()
    }
  }
}

/** Request only one preview frame at a time. Nothing is captured to disk or sent off device. */
private class TicketCamera(
  private val surface: SurfaceView,
  private val result: (String?) -> Unit
) : SurfaceHolder.Callback {
  private val decoder = Executors.newSingleThreadExecutor()
  private var camera: Camera? = null
  private var active = false

  override fun surfaceCreated(holder: SurfaceHolder) = start()
  override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
  override fun surfaceDestroyed(holder: SurfaceHolder) = release()

  fun resume() {
    active = true
    start()
  }

  fun pause() {
    active = false
    release()
  }

  fun close() {
    pause()
    decoder.shutdownNow()
  }

  private fun release() {
    camera?.let { runCatching { it.release() } }
    camera = null
  }

  private fun start() {
    if (!active || camera != null || !surface.holder.surface.isValid) return
    try {
      val info = Camera.CameraInfo()
      val index = (0 until Camera.getNumberOfCameras()).firstOrNull {
        Camera.getCameraInfo(it, info)
        info.facing == Camera.CameraInfo.CAMERA_FACING_BACK
      } ?: error("no_camera")
      val current = Camera.open(index)
      camera = current
      val rotation = when (surface.display?.rotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
      }
      current.setDisplayOrientation((info.orientation + 360 - rotation) % 360)
      current.parameters = current.parameters.apply {
        supportedPreviewSizes.minByOrNull { kotlin.math.abs(it.width - 960) }
          ?.let { setPreviewSize(it.width, it.height) }
        if (Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE in supportedFocusModes.orEmpty()) {
          focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
        }
      }
      current.setPreviewDisplay(surface.holder)
      current.startPreview()
      val size = current.parameters.previewSize
      request(current, size.width, size.height)
    } catch (_: Exception) {
      pause()
      result(null)
    }
  }

  private fun request(current: Camera, width: Int, height: Int) {
    if (!active || current !== camera) return
    try {
      current.setOneShotPreviewCallback { bytes, source ->
        if (source !== camera || !active) return@setOneShotPreviewCallback
        decoder.execute {
          val text = runCatching { PairingQr.decodeFrame(bytes, width, height) }.getOrNull()
          surface.post {
            if (source !== camera || !active) return@post
            if (text == null) request(current, width, height) else {
              pause()
              result(text)
            }
          }
        }
      }
    } catch (_: RuntimeException) {
      pause()
      result(null)
    }
  }
}
