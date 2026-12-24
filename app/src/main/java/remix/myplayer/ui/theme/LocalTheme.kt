package remix.myplayer.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import remix.myplayer.R
import remix.myplayer.data.prefs.ThemePrefs.Companion.BLACK
import remix.myplayer.data.prefs.ThemePrefs.Companion.DARK
import remix.myplayer.data.prefs.ThemePrefs.Companion.LIGHT
import remix.myplayer.util.ColorUtil

val LocalTheme = compositionLocalOf { AppTheme() }

@Immutable
data class AppTheme(
  val classicPrimary: Color = Color(0xff698cf6),
  val classicSecondary: Color = Color(0xff698cf6),
  val theme: String = LIGHT,
  val coloredNaviBar: Boolean = false,
  val appearance: Appearance = Appearance(),
  private val swatch: Color? = null
) {
  val skin = appearance.skin
  val isClassic = skin == Skin.CLASSIC
  val isLight = theme == LIGHT
  val isDark = theme == DARK
  val isBlack = theme == BLACK

  private val palette = skin.palette(isLight, swatch)
  val mainBackground = if (isBlack) Color.Black else palette.background
  val libraryBackground = when {
    !isClassic || isBlack -> mainBackground
    isLight -> Color(0xfff1f1f1)
    else -> Color(0xff171719)
  }
  val surface = palette.surface
  val dialogBackground = surface
  val accent = if (isClassic) classicSecondary else palette.accent
  val onAccent = accent.readableForeground()
  val selection = if (isClassic) {
    // The original selection overlay stays visible even if a custom accent matches the page.
    val overlay = if (isLight) Color(0x1f000000) else Color(0x33ffffff)
    overlay.compositeOver(mainBackground)
  } else {
    lerp(mainBackground, accent, if (isLight) 0.10f else 0.12f)
  }

  // Constrain foreground colors against the least favorable surface, including selected rows.
  private val backgrounds = listOf(mainBackground, surface, libraryBackground, selection)
  private val limit = if (isLight) backgrounds.minBy(Color::luminance) else backgrounds.maxBy(Color::luminance)
  val textPrimary = palette.text.readableOn(limit)
  val textSecondary = palette.caption.readableOn(limit)
  val primary = if (isClassic) classicPrimary else palette.primary.readableOn(limit)
  val secondary = if (isClassic) classicSecondary else palette.secondary.readableOn(limit)
  val primaryReverse = primary.readableForeground()
  val textPrimaryReverse = primaryReverse
  val highlight = if (isClassic) primary.readableOn(limit) else primary
  val barBackground = if (isClassic) primary else mainBackground
  val barContent = if (isClassic) primaryReverse else textPrimary
  val ripple = textPrimary.copy(alpha = if (isLight) 0.12f else 0.2f)
  val select = selection
  val outline = when (skin) {
    Skin.POP -> textPrimary
    Skin.PULSE -> primary.copy(alpha = 0.32f)
    else -> textPrimary.copy(alpha = 0.16f)
  }
  val navigationBar = if (coloredNaviBar) primary else mainBackground

  private val density = skin.metrics()
  val cardRadius = density.radius.dp
  val cardShape = RoundedCornerShape(cardRadius)
  val controlShape = RoundedCornerShape(density.controlRadius.dp)
  val artworkShape: Shape = when (skin) {
    Skin.CLASSIC, Skin.RECORD, Skin.MIST -> CircleShape
    Skin.WHITE, Skin.PULSE, Skin.MEMO -> RoundedCornerShape(2.dp)
    else -> RoundedCornerShape(8.dp)
  }
  val headingFont = when (skin) {
    Skin.RECORD, Skin.MIST -> FontFamily.Serif
    Skin.PULSE -> FontFamily.Monospace
    else -> FontFamily.Default
  }
  val titleSize = density.title.sp
  val bodySize = density.body.sp
  val captionSize = density.caption.sp
  val rowHeight = density.height.dp
  val coverSize = (density.height - 22).coerceIn(36, 46).dp

  val albumPlaceHolder = if (isLight) R.drawable.album_empty_bg_day else R.drawable.album_empty_bg_night
  val artistPlaceHolder = if (isLight) R.drawable.artist_empty_bg_day else R.drawable.artist_empty_bg_night
  val isPrimaryLight: Boolean get() = primaryReverse == Color.Black
  val isPrimaryCloseToWhite: Boolean get() = ColorUtil.isColorCloseToWhite(primary.toArgb())
  val isPrimaryCloseToBlack: Boolean get() = ColorUtil.isColorCloseToBlack(primary.toArgb())

  fun withSwatch(color: Color?) = if (skin == Skin.FLOW) copy(swatch = color) else this

  companion object {
    var sImmersiveMode: Boolean = false

    fun darkenColor(color: Color): Color = Color(ColorUtil.darkenColor(color.toArgb()))
  }
}

private data class Metrics(
  val radius: Int, val controlRadius: Int, val height: Int,
  val title: Int, val body: Int, val caption: Int
)

private fun Skin.metrics() = when (this) {
  Skin.CLASSIC -> Metrics(12, 24, 64, 18, 14, 12)
  Skin.FLOW -> Metrics(20, 36, 68, 21, 16, 13)
  Skin.RECORD -> Metrics(22, 36, 66, 21, 16, 13)
  Skin.MEMO -> Metrics(10, 9, 68, 20, 16, 13)
  Skin.WHITE -> Metrics(4, 5, 56, 19, 15, 12)
  Skin.PULSE -> Metrics(8, 6, 60, 18, 15, 12)
  Skin.MIST -> Metrics(24, 36, 68, 21, 16, 13)
  Skin.POP -> Metrics(14, 12, 66, 21, 16, 13)
}

fun AppTheme.highLightText(): Color = highlight

fun AppTheme.icon() = if (isClassic) mainBackground.readableForeground() else textPrimary

fun AppTheme.popupButton() = if (isClassic && !isLight) Color.White else textSecondary
