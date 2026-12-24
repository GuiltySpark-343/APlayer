package remix.myplayer.ui.screen.playing

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import remix.myplayer.R
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.glide.addBitmapListener
import remix.myplayer.service.Command
import remix.myplayer.service.playback.MusicStateSource
import remix.myplayer.ui.theme.ArtworkPlaceholder
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.viewmodel.playbackViewModel
import remix.myplayer.viewmodel.settingViewModel
import remix.myplayer.viewmodel.ArtworkRequest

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

@OptIn(ExperimentalGlideComposeApi::class)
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
  val fallback = remember(theme) { ArtworkPlaceholder(theme, fullBleed = true) }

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
    val request = remember(currentSong, theme.skin, background) { ArtworkRequest(currentSong, theme.skin, background) }
    if (currentSong == song) {
      DisposableEffect(request) {
        playbackVM.artwork.begin(request)
        onDispose { playbackVM.artwork.end(request) }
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

    PlayerArtwork(contentModifier, currentSong, rotating && currentSong == song, progress = {
      val actual = progress.value
      val position = seek.value.uiProgress ?: actual.position
      if (actual.duration > 0L) (position.toFloat() / actual.duration).coerceIn(0f, 1f) else 0f
    }) { frame ->
      key(request) {
        val placeholder = if (theme.appearance.isClassicPlayer) placeholder(theme.albumPlaceHolder)
          else placeholder(fallback)
        GlideImage(
          model = currentSong,
          contentDescription = stringResource(R.string.player_show_cover),
          contentScale = ContentScale.Crop,
          failure = placeholder,
          loading = placeholder,
          modifier = frame
        ) { builder ->
          if (!request.enabled) builder
          else builder.disallowHardwareConfig().addBitmapListener { bitmap ->
            playbackVM.artwork.update(request, bitmap)
          }
        }
      }
    }
  }
}
