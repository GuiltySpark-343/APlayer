package remix.myplayer.ui.screen.playing

import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import remix.myplayer.R
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.ui.theme.AppTheme
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.theme.themeBackdrop
import remix.myplayer.viewmodel.PlaybackViewModel
import remix.myplayer.util.ThemeUtil
import remix.myplayer.viewmodel.playbackViewModel
import remix.myplayer.viewmodel.settingViewModel

@Composable
fun PlayingContainer(content: @Composable () -> Unit) {
  val settingState by settingViewModel.settingsState.collectAsStateWithLifecycle()
  val theme = LocalTheme.current
  val swatch by playbackViewModel.swatch.collectAsStateWithLifecycle()
  val background = if (theme.appearance.isClassicPlayer) {
    classicBackdrop(theme, settingState.playingScreen.background, Color(swatch.rgb))
  } else {
    Modifier.playerBackdrop(theme, swatch.takeUnless { it === PlaybackViewModel.defaultSwatch }?.let { Color(it.rgb) })
  }
  // Keep the pager and lyrics at one composition site when switching styles.
  Container(background, content)
}

@Composable
private fun classicBackdrop(theme: AppTheme, background: Int, swatch: Color): Modifier {
  if (!theme.isLight) return Modifier.background(theme.mainBackground)
  val initialColor = Color(ThemeUtil.resolveColor(LocalContext.current, R.attr.colorSurface, android.graphics.Color.WHITE))
  val top = when (background) {
    SettingPrefs.BACKGROUND_ADAPTIVE_COLOR -> {
      val color = remember(initialColor) { Animatable(initialValue = initialColor) }
      val animate = theme.appearance.motion && systemMotionEnabled()
      LaunchedEffect(swatch, initialColor, animate) {
        if (animate) color.animateTo(swatch, animationSpec = tween(600)) else color.snapTo(swatch)
      }
      color.value
    }
    SettingPrefs.BACKGROUND_THEME -> theme.primary
    else -> return Modifier
  }
  return Modifier.background(Brush.verticalGradient(listOf(top, initialColor)))
}

internal fun Modifier.playerBackdrop(theme: AppTheme, cover: Color?): Modifier {
  if (theme.isBlack) return background(Color.Black)
  return when (theme.skin) {
    Skin.FLOW -> background(theme.mainBackground).drawWithCache {
      val hue = cover ?: theme.highlight
      // Bright cover pixels must not wash out the lyric text over the centre of the glow.
      val strength = if (theme.isLight) .18f else (.53f - .36f * hue.luminance()).coerceIn(.2f, .46f)
      val ambient = Brush.radialGradient(
        listOf(hue.copy(strength), hue.copy(strength * .38f), hue.copy(0f)),
        Offset(size.width * .62f, size.height * .37f), (size.height * .58f).coerceAtLeast(1f)
      )
      val secondary = Brush.linearGradient(
        listOf(theme.secondary.copy(.13f), Color.Transparent),
        Offset.Zero, Offset(size.width, size.height * .58f)
      )
      onDrawBehind {
        drawRect(ambient)
        drawRect(secondary)
      }
    }
    Skin.MEMO, Skin.RECORD -> background(Brush.verticalGradient(listOf(
      theme.mainBackground, theme.surface, theme.mainBackground
    ))).paperGrain()
    else -> themeBackdrop(theme)
  }
}

/**
 * 系统自由小窗 / 悬浮小窗底部的安全间距。
 *
 * 小窗模式下 WindowInsets.navigationBars 不报告 inset（小窗内无系统导航栏），
 * 但国产 ROM（MIUI/EMUI/ColorOS 等）会在小窗底部渲染一条手势 / 拖拽条，
 * 直接盖住播放界面底部的 PlayingUtilityBar。多窗口模式下补一个固定底部间距来避让。
 */
private val SmallWindowBottomSafePadding = 24.dp

@Composable
private fun Container(
  background: Modifier,
  content: @Composable () -> Unit
) {
  // 多窗口 / 系统小窗下 navigationBars 不报告 inset，但国产 ROM 会在小窗底部画手势 / 拖拽条盖住内容；
  // 保证底部总留白 ≥ SmallWindowBottomSafePadding（safeDrawing 已给的 + 额外补的，不重复叠加）。
  val inMultiWindow = rememberInMultiWindowMode()
  val safeBottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
  val extraBottom = if (inMultiWindow) {
    (SmallWindowBottomSafePadding - safeBottom).coerceAtLeast(0.dp)
  } else {
    0.dp
  }
  // 背景在 safeDrawingPadding 之前，铺满全屏（沉浸式）；内容由 safeDrawingPadding 内缩避开 insets。
  val modifier = Modifier
    .fillMaxSize()
    .then(background)
    .safeDrawingPadding()
    .padding(bottom = extraBottom)

  Column(modifier = modifier) {
    content()
  }
}

/**
 * 当前是否处于系统多窗口 / 自由小窗模式。
 *
 * isInMultiWindowMode 本身不是 Compose State，不会主动触发重组；这里以 LocalConfiguration 为 key
 * remember，进入 / 退出小窗时窗口尺寸变化触发 configuration change → 重组重读最新值。
 * API 24 以下不存在多窗口，固定返回 false。
 */
@Composable
private fun rememberInMultiWindowMode(): Boolean {
  val activity = LocalActivity.current ?: return false
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
  val configuration = LocalConfiguration.current
  return remember(activity, configuration) { activity.isInMultiWindowMode }
}
