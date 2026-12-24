package remix.myplayer.ui.screen.playing

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bumptech.glide.Glide
import java.util.concurrent.ExecutionException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import remix.myplayer.R
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.service.Command
import remix.myplayer.service.playback.MusicStateSource
import remix.myplayer.ui.theme.ArtworkPlaceholder
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.viewmodel.ArtworkRequest
import remix.myplayer.viewmodel.ArtworkSwatches
import remix.myplayer.viewmodel.playbackViewModel
import remix.myplayer.viewmodel.settingViewModel

/**
 * 封面切换动画样式
 */
enum class PlayingCoverAnimationStyle(val prefValue: String) {
  /**
   * 经典样式：方向滑动 + 淡入淡出 + 轻微缩放
   */
  CLASSIC(SettingPrefs.COVER_ANIMATION_CLASSIC),

  /**
   * 视差推进：新旧封面使用不同滑动距离
   */
  PARALLAX_PUSH(SettingPrefs.COVER_ANIMATION_PARALLAX_PUSH),

  /**
   * 卡片挤压：通过水平压缩/展开
   */
  CARD_SQUEEZE(SettingPrefs.COVER_ANIMATION_CARD_SQUEEZE),

  /**
   * 翻页：沿垂直轴做左右翻页效果
   */
  PAGE_TURN(SettingPrefs.COVER_ANIMATION_PAGE_TURN),

  /**
   * 分片错峰：封面分片按错峰节奏位移切换
   */
  SLICE_STAGGER(SettingPrefs.COVER_ANIMATION_SLICE_STAGGER),

  /**
   * 溶解缩放：弱位移 + 柔和淡入淡出
   */
  DISSOLVE_ZOOM(SettingPrefs.COVER_ANIMATION_DISSOLVE_ZOOM);

  companion object {
    private val selectableStyles = listOf(
      CLASSIC,
      PARALLAX_PUSH,
      CARD_SQUEEZE,
      PAGE_TURN,
      SLICE_STAGGER,
      DISSOLVE_ZOOM
    )

    fun fromPrefValue(value: String): PlayingCoverAnimationStyle {
      return selectableStyles.firstOrNull { it.prefValue == value } ?: CLASSIC
    }
  }
}

@Composable
internal fun PlayingCover(modifier: Modifier, song: Song, visible: Boolean) {
  val playbackVM = playbackViewModel
  val settingState by settingViewModel.settingsState.collectAsStateWithLifecycle()
  val coverAnimationStyle = settingState.cover.coverAnimationStyle
  val coverAnimationSpeed = normalizeCoverAnimationSpeed(settingState.cover.coverAnimationSpeed)
  val theme = LocalTheme.current
  val background = settingState.playingScreen.background
  val playback by MusicStateSource.playbackUiState.collectAsStateWithLifecycle()
  val progress = MusicStateSource.progressState.collectAsStateWithLifecycle()
  val seek = playbackVM.seekBarUiState.collectAsStateWithLifecycle()
  val isPrevious = playback.lastOp == Command.SKIP_TO_PREVIOUS
  val systemMotion = systemMotionEnabled()
  val animate = visible && theme.appearance.motion && systemMotion
  val rotating = shouldRotate(visible, playback.isPlaying, theme.appearance.motion, systemMotion)
  val app = LocalContext.current.applicationContext
  AnimatedPlayingCover(
    modifier, song, playbackVM.artwork, background, { loadCoverBitmap(app, it) },
    coverAnimationStyle, coverAnimationSpeed, isPrevious, animate, rotating
  ) {
    val actual = progress.value
    val position = seek.value.uiProgress ?: actual.position
    if (actual.duration > 0L) (position.toFloat() / actual.duration).coerceIn(0f, 1f) else 0f
  }
}

@Composable
internal fun AnimatedPlayingCover(
  modifier: Modifier, song: Song, swatches: ArtworkSwatches, background: Int,
  load: suspend (Song) -> Bitmap?,
  coverAnimationStyle: PlayingCoverAnimationStyle = PlayingCoverAnimationStyle.CLASSIC,
  coverAnimationSpeed: Float = 1f,
  isPrevious: Boolean = false,
  animate: Boolean = true,
  rotating: Boolean = false,
  progress: () -> Float = { 0f }
) {
  val theme = LocalTheme.current
  val fallback = if (theme.appearance.isClassicPlayer) painterResource(theme.albumPlaceHolder)
    else remember(theme) { ArtworkPlaceholder(theme, fullBleed = true) }

  AnimatedContent(
    targetState = song,
    modifier = modifier,
    transitionSpec = {
      if (!animate) EnterTransition.None togetherWith ExitTransition.None
      else buildCoverContentTransform(
        style = coverAnimationStyle,
        isPrevious = isPrevious,
        speed = coverAnimationSpeed
      )
    },
    label = "CoverAnimation"
  ) { currentSong ->
    // The song layer outlives each individual frame and its palette policy. In particular, a
    // missing cover is a completed load. Restyling it must not start another network lookup.
    var bitmap by remember(currentSong) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(currentSong) { bitmap = load(currentSong) }
    val cover = bitmap
    if (currentSong == song) {
      // An interrupted A → B → A transition can reuse the first A without a new load callback.
      // Reactivate its stored bitmap and give the palette job a fresh identity each time.
      DisposableEffect(currentSong, theme.skin, background, cover, swatches) {
        val request = ArtworkRequest(currentSong, theme.skin, background)
        swatches.begin(request)
        swatches.update(request, cover)
        onDispose { swatches.end(request) }
      }
    }
    val imageModifier = Modifier.fillMaxSize()
    val contentModifier = when (coverAnimationStyle.takeIf { animate }) {
      PlayingCoverAnimationStyle.PAGE_TURN -> {
        horizontalFlip3DModifier(
          modifier = imageModifier,
          isTargetContent = currentSong.id == song.id,
          isPrevious = isPrevious,
          speed = coverAnimationSpeed
        )
      }

      PlayingCoverAnimationStyle.SLICE_STAGGER -> {
        sliceStaggerModifier(
          modifier = imageModifier,
          isTargetContent = currentSong.id == song.id,
          isPrevious = isPrevious,
          speed = coverAnimationSpeed
        )
      }

      else -> imageModifier
    }

    PlayerArtwork(contentModifier, currentSong, rotating && currentSong == song, progress) { frame ->
      val description = stringResource(R.string.player_show_cover)
      if (cover != null) {
        Image(remember(cover) { cover.asImageBitmap() }, description, frame, contentScale = ContentScale.Crop)
      } else {
        Image(fallback, description, frame, contentScale = ContentScale.Crop)
      }
    }
  }
}

private suspend fun loadCoverBitmap(app: Context, song: Song): Bitmap? = runInterruptible(Dispatchers.IO) {
  if (!song.valid()) return@runInterruptible null
  val display = app.resources.displayMetrics
  val side = minOf(display.widthPixels, display.heightPixels).coerceIn(512, 1536)
  val requests = Glide.with(app)
  val target = requests.asBitmap().load(song).disallowHardwareConfig().fitCenter().submit(side, side)
  try {
    // The player owns a bounded immutable copy. Glide can reclaim its resource immediately,
    // including while the old layer is still being drawn during an interrupted transition.
    target.get().copy(Bitmap.Config.ARGB_8888, false)
  } catch (_: ExecutionException) {
    null
  } finally {
    requests.clear(target)
  }
}
