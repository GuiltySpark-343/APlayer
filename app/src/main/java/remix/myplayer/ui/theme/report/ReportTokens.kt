package remix.myplayer.ui.theme.report

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import androidx.core.os.ConfigurationCompat
import remix.myplayer.ui.theme.AppTheme
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.theme.readableOn
import java.util.Locale

/**
 * 报告展示层的唯一视觉来源：页面与海报共用同一份。
 *
 * 默认值刻意等于海报原本硬编码的配色，保证替换后无视觉回归。
 */
data class ReportTokens(
  val accent: Color,
  val accentSoft: Color,
  val bgTop: Color,
  val bgBottom: Color,
  val cardBg: Color,
  val textPrimary: Color,
  val textSecondary: Color,
  val textFooter: Color,
  val pagePadding: Dp,
  val cardPadding: Dp,
  val cardGap: Dp,
  val cardRadius: Dp,
  val sectionGap: Dp,
  val titleSize: TextUnit,
  val bodySize: TextUnit,
  val captionSize: TextUnit,
  val heroSize: TextUnit,
  val chartHeight: Dp,
  val headingFont: FontFamily = FontFamily.Default,
  val skin: Skin = Skin.CLASSIC
)

object ReportTokenDefaults {

  val Dark = ReportTokens(
    accent = Color(0xFF8C9BFF),
    accentSoft = Color(0xFF5C63A8),
    bgTop = Color(0xFF141628),
    bgBottom = Color(0xFF2A2450),
    cardBg = Color(0x22FFFFFF),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFB9BCDA),
    textFooter = Color(0xFF7A7E9E),
    pagePadding = 20.dp,
    cardPadding = 16.dp,
    cardGap = 10.dp,
    cardRadius = 16.dp,
    sectionGap = 10.dp,
    titleSize = 16.sp,
    bodySize = 14.sp,
    captionSize = 12.sp,
    heroSize = 56.sp,
    chartHeight = 120.dp
  )

  /**
   * 由专辑封面主色派生整套配色（S2 音乐颜色）。
   *
   * 规则固定：保留色相，饱和度/明度夹到可读区间；背景取同色相深色并向暖侧偏 18°，
   * 保证白字始终可读，同时每份报告看起来都不一样。
   */
  fun fromAccent(seedArgb: Int): ReportTokens {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(seedArgb, hsl)
    val hue = hsl[0]

    fun at(hueOffset: Float, saturation: Float, lightness: Float): Color =
      Color(
        ColorUtils.HSLToColor(
          floatArrayOf((hue + hueOffset + 360f) % 360f, saturation, lightness)
        )
      )

    return Dark.copy(
      accent = at(0f, 0.62f, 0.68f),
      accentSoft = at(0f, 0.40f, 0.42f),
      bgTop = at(0f, 0.28f, 0.09f),
      bgBottom = at(18f, 0.36f, 0.17f)
    )
  }
}

val LocalReportTokens = staticCompositionLocalOf { ReportTokenDefaults.Dark }

@Composable
internal fun reportLocale(): Locale =
  ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.getDefault()

/**
 * 由专辑主色派生报告令牌；没有主色时退回默认。
 *
 * 页面与海报必须共用这一个入口，否则两边配色会走偏。
 */
fun reportTokensFor(paletteColors: List<Int>, theme: AppTheme? = null): ReportTokens {
  val annual = paletteColors.firstOrNull()?.let(ReportTokenDefaults::fromAccent)
  if (theme == null || theme.isClassic) return annual ?: ReportTokenDefaults.Dark

  // Blend this year's first album hue into the chosen skin. Test ink on the least
  // favourable stop and on the card fill, also used by the exported bitmap.
  val base = theme.mainBackground
  val end = when {
    theme.isBlack -> base
    annual == null -> theme.selection
    else -> lerp(base, annual.accent, if (theme.isLight) .14f else .18f)
  }
  val surfaces = listOf(base, end, theme.surface)
  val limit = if (theme.isLight) surfaces.minBy(Color::luminance) else surfaces.maxBy(Color::luminance)
  val tint = annual?.let { lerp(theme.highlight, it.accent, .22f) } ?: theme.highlight
  return ReportTokenDefaults.Dark.copy(
    skin = theme.skin,
    accent = tint.readableOn(limit),
    accentSoft = annual?.let { lerp(theme.secondary, it.accentSoft, .42f) } ?: theme.secondary,
    bgTop = base,
    bgBottom = end,
    cardBg = theme.surface,
    textPrimary = theme.textPrimary.readableOn(limit),
    textSecondary = theme.textSecondary.readableOn(limit),
    textFooter = theme.textSecondary.readableOn(limit),
    pagePadding = 16.dp,
    cardPadding = 14.dp,
    cardGap = 6.dp,
    cardRadius = theme.cardRadius,
    sectionGap = 8.dp,
    headingFont = theme.headingFont,
    titleSize = theme.titleSize,
    bodySize = theme.bodySize,
    captionSize = theme.captionSize
  )
}
