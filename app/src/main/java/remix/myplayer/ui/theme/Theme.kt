package remix.myplayer.ui.theme

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

@Composable
fun APlayerTheme(content: @Composable () -> Unit) {
  val theme = LocalTheme.current
  val colors = remember(theme) {
    val scheme = if (theme.isLight) lightColorScheme() else darkColorScheme()
    val secondary = theme.secondary.readableOn(theme.surface)
    scheme.copy(
      primary = theme.highlight,
      onPrimary = theme.highlight.readableForeground(),
      primaryContainer = theme.selection,
      onPrimaryContainer = theme.textPrimary,
      secondary = secondary,
      onSecondary = secondary.readableForeground(),
      secondaryContainer = theme.selection,
      onSecondaryContainer = theme.textPrimary,
      tertiary = theme.accent,
      onTertiary = theme.onAccent,
      background = theme.mainBackground,
      onBackground = theme.textPrimary,
      surface = theme.surface,
      onSurface = theme.textPrimary,
      surfaceVariant = theme.selection,
      onSurfaceVariant = theme.textSecondary,
      surfaceContainerLowest = theme.mainBackground,
      surfaceContainerLow = theme.surface,
      surfaceContainer = theme.surface,
      surfaceContainerHigh = theme.surface,
      surfaceContainerHighest = theme.selection,
      surfaceTint = theme.highlight,
      outline = theme.textSecondary,
      outlineVariant = theme.outline
    )
  }
  val view = LocalView.current
  val window = LocalActivity.current?.window
  if (window != null && !view.isInEditMode) {
    SideEffect {
      @Suppress("DEPRECATION")
      window.navigationBarColor = theme.navigationBar.toArgb()
      WindowCompat.getInsetsController(window, view).apply {
        isAppearanceLightStatusBars = theme.barBackground.readableForeground() == Color.Black
        isAppearanceLightNavigationBars = theme.navigationBar.readableForeground() == Color.Black
      }
    }
  }

  val typography = remember(theme.skin) {
    if (theme.isClassic) Typography else Typography.copy(
      titleLarge = Typography.titleLarge.copy(fontFamily = theme.headingFont, fontSize = theme.titleSize),
      titleMedium = Typography.titleMedium.copy(fontFamily = theme.headingFont),
      bodyLarge = Typography.bodyLarge.copy(fontSize = theme.bodySize),
      bodySmall = Typography.bodySmall.copy(fontSize = theme.captionSize)
    )
  }
  val shapes = remember(theme.skin) {
    if (theme.isClassic) Shapes()
    else Shapes(small = theme.controlShape, medium = theme.cardShape, large = theme.cardShape)
  }

  MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes, content = content)
}

/** Material sheets own a separate window whose default icon tone follows the system. */
@Composable
internal fun SheetStatusBar() {
  val view = LocalView.current
  val darkIcons = LocalTheme.current.barBackground.readableForeground() == Color.Black
  SideEffect {
    val dialog = (view.parent as? DialogWindowProvider) ?: return@SideEffect
    WindowCompat.getInsetsController(dialog.window, view).isAppearanceLightStatusBars = darkIcons
  }
}

/** Also paint behind gesture navigation where the system ignores navigationBarColor. */
@Composable
internal fun NavigationBarBackground(content: @Composable () -> Unit) {
  val theme = LocalTheme.current
  val insets = WindowInsets.navigationBars
  Box(Modifier.fillMaxSize().drawWithContent {
    drawContent()
    if (theme.coloredNaviBar) {
      val bottom = insets.getBottom(this).toFloat()
      val left = insets.getLeft(this, layoutDirection).toFloat()
      val right = insets.getRight(this, layoutDirection).toFloat()
      if (bottom > 0) drawRect(theme.navigationBar, Offset(0f, size.height - bottom), Size(size.width, bottom))
      if (left > 0) drawRect(theme.navigationBar, size = Size(left, size.height))
      if (right > 0) drawRect(theme.navigationBar, Offset(size.width - right, 0f), Size(right, size.height))
    }
  }) {
    content()
  }
}
