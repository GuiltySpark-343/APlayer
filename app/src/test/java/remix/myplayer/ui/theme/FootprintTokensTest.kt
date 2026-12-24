package remix.myplayer.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import remix.myplayer.ReportTest
import remix.myplayer.data.prefs.ThemePrefs
import remix.myplayer.ui.theme.report.ReportTokenDefaults
import remix.myplayer.ui.theme.report.reportTokensFor

class FootprintTokensTest : ReportTest() {
  private val blue = listOf(0xff0044ff.toInt())
  private val warm = listOf(0xffef5533.toInt())

  @Test fun classicKeepsItsExistingPosterAndCoverColor() {
    assertEquals(ReportTokenDefaults.Dark, reportTokensFor(emptyList(), AppTheme()))
    assertEquals(ReportTokenDefaults.fromAccent(blue.first()), reportTokensFor(blue, AppTheme()))
  }

  @Test fun everySkinRetainsAnnualArtInfluenceWithLegibleTypeAcrossModes() {
    for (skin in Skin.entries.filterNot { it == Skin.CLASSIC }) {
      for (mode in listOf(ThemePrefs.LIGHT, ThemePrefs.DARK)) {
        val theme = AppTheme(theme = mode, appearance = Appearance(skin = skin))
        val tokens = reportTokensFor(blue, theme)
        assertEquals(theme.headingFont, tokens.headingFont)
        assertEquals(theme.surface, tokens.cardBg)
        assertNotEquals(tokens.bgBottom, reportTokensFor(warm, theme).bgBottom)
        for (bg in listOf(tokens.bgTop, tokens.bgBottom, tokens.cardBg)) {
          for (ink in listOf(tokens.accent, tokens.textPrimary, tokens.textSecondary, tokens.textFooter)) {
            val a = ink.luminance() + .05f
            val b = bg.luminance() + .05f
            assertTrue("$skin $mode $ink on $bg", maxOf(a, b) / minOf(a, b) >= 4.5f)
          }
        }
      }
    }
  }
}
