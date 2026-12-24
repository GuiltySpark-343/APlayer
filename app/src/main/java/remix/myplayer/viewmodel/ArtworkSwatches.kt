package remix.myplayer.viewmodel

import android.graphics.Bitmap
import androidx.annotation.MainThread
import androidx.palette.graphics.Palette
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.ui.theme.Skin
import remix.myplayer.viewmodel.PlaybackViewModel.Companion.defaultSwatch
import kotlin.math.roundToInt

/** Request identity matters even when the player skips A → B → A. */
internal class ArtworkRequest(val song: Song, val skin: Skin, background: Int) {
  val enabled = skin == Skin.FLOW || skin == Skin.CLASSIC && background == SettingPrefs.BACKGROUND_ADAPTIVE_COLOR
}

/** The outgoing cover can finish loading after its replacement, or after a failed load. */
internal class ArtworkSwatches(
  private val scope: CoroutineScope,
  private val currentSong: () -> Song,
  private val worker: CoroutineDispatcher = Dispatchers.Default
) {
  private val selected = MutableStateFlow(defaultSwatch)
  val swatch = selected.asStateFlow()
  private var active: ArtworkRequest? = null
  private var extraction: Job? = null

  @MainThread fun begin(request: ArtworkRequest) {
    extraction?.cancel()
    if (request.song != active?.song || !request.enabled) selected.value = defaultSwatch
    active = request
  }

  @MainThread fun end(request: ArtworkRequest) {
    if (request !== active) return
    extraction?.cancel()
    active = null
  }

  private fun accepts(request: ArtworkRequest) =
    request === active && request.enabled && request.song == currentSong()

  @MainThread fun update(request: ArtworkRequest, bitmap: Bitmap?) {
    if (!accepts(request)) return
    extraction?.cancel()
    if (bitmap == null || bitmap.isRecycled) {
      selected.value = defaultSwatch
      return
    }

    // Sampling on a small independent image keeps the palette job separate from the displayed cover.
    val scale = (128f / maxOf(bitmap.width, bitmap.height)).coerceAtMost(1f)
    val sample = if (scale == 1f) bitmap.copy(Bitmap.Config.ARGB_8888, false) else {
      Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).roundToInt().coerceAtLeast(1),
        (bitmap.height * scale).roundToInt().coerceAtLeast(1), true)
    }
    extraction = scope.launch {
      try {
        val result = withContext(worker) {
          val palette = Palette.from(sample).generate()
          if (request.skin == Skin.FLOW) {
            palette.vibrantSwatch ?: palette.dominantSwatch
          } else {
            palette.mutedSwatch ?: palette.swatches.minByOrNull { it.population }
          }
        }
        if (accepts(request)) selected.value = result ?: defaultSwatch
      } finally {
        sample.recycle()
      }
    }
  }
}
