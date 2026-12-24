package remix.myplayer.ui.theme

import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import remix.myplayer.ReportTest
import remix.myplayer.data.prefs.PrefKeys
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.data.prefs.ThemePrefs

class AppearanceTest : ReportTest() {
  private val context get() = RuntimeEnvironment.getApplication()
  private fun prefs() = ThemePrefs(context, SettingPrefs(context))

  @Test fun originalPrefsSurviveSwitchesIncludingLegacyMigrationFromSettings() {
    val legacy = SettingPrefs(context)
    legacy.sp.edit {
      putBoolean(PrefKeys.Theme.BLACK_THEME, true)
      putString(PrefKeys.Theme.DARK_THEME, ThemePrefs.FOLLOW_SYSTEM)
    }
    val storage = prefs()
    storage.primaryColor = 0xffb31b61.toInt()
    storage.secondaryColor = 0xff236201.toInt()
    storage.coloredNaviBar = true
    val original = storage.sp.all
    val controller = ThemeControllerImpl(storage)
    assertEquals(Appearance(), controller.appTheme.appearance)
    controller.onSystemThemeChanged(Configuration.UI_MODE_NIGHT_YES)
    assertTrue(controller.appTheme.isBlack)
    controller.setAppearance(Appearance(skin = Skin.RECORD))
    assertTrue(controller.appTheme.isLight)
    assertNotEquals(storage.primaryColor, controller.appTheme.primary.toArgb())
    controller.setAppearance(Appearance())
    assertTrue(controller.appTheme.isBlack)
    controller.onSystemThemeChanged(Configuration.UI_MODE_NIGHT_NO)
    assertTrue(controller.appTheme.isLight)
    assertTrue(controller.appTheme.coloredNaviBar)
    assertEquals(0xffb31b61.toInt(), controller.appTheme.primary.toArgb())
    assertEquals(0xff236201.toInt(), controller.appTheme.secondary.toArgb())
    assertEquals(original, storage.sp.all.filterKeys { it in original })
  }

  @Test fun malformedOptionsFallBackIndividuallyWithoutDroppingTheSavedPlayer() {
    prefs().sp.edit {
      putString("appearance_skin", "obsoleted")
      putString("appearance_player", "vinyl")
      putInt("appearance_motion", 42)
      putString("appearance_vinyl", "sea_salt")
      putString("appearance_photo", "missing")
      putString("appearance_cover", "unrecognized")
      putString("appearance_mode", "unset")
    }
    val restored = ThemeControllerImpl(prefs()).appTheme.appearance
    assertEquals(Appearance(player = PlayerLook.VINYL, vinyl = VinylMaterial.SEA_SALT), restored)
    assertFalse(restored.isClassicPlayer)
    prefs().sp.edit { putString("appearance_player", "unknown") }
    assertTrue(ThemeControllerImpl(prefs()).appTheme.appearance.isClassicPlayer)
  }

  @Test fun lockedArtworkAndDecorationsSurviveSwitchesAndFreshControllers() {
    val mixed = Appearance(
      skin = Skin.MEMO, player = PlayerLook.VINYL, vinyl = VinylMaterial.AMBER,
      photo = PhotoStyle.STAMP, cover = CoverStyle.WIDE, motion = false, mode = AppearanceMode.LIGHT
    )
    val controller = ThemeControllerImpl(prefs())
    controller.setAppearance(mixed)
    controller.setAppearance(controller.appTheme.appearance.copy(skin = Skin.FLOW))
    val restored = ThemeControllerImpl(prefs()).appTheme
    assertEquals(mixed.copy(skin = Skin.FLOW), restored.appearance)
    assertEquals(PlayerLook.VINYL, restored.appearance.resolvedPlayer)
    assertTrue(restored.isLight)
  }

  @Test fun aSystemOverrideTracksNightModeEvenOnARecommendedDaySkin() {
    val controller = ThemeControllerImpl(prefs())
    controller.dark = ThemePrefs.ALWAYS_OFF
    controller.setAppearance(Appearance(skin = Skin.WHITE, mode = AppearanceMode.SYSTEM))
    controller.onSystemThemeChanged(Configuration.UI_MODE_NIGHT_YES)
    assertTrue(controller.appTheme.isDark)
    controller.black = true
    assertTrue(controller.appTheme.isBlack)
    controller.onSystemThemeChanged(Configuration.UI_MODE_NIGHT_NO)
    assertTrue(controller.appTheme.isLight)
    controller.setAppearance(Appearance(skin = Skin.PULSE, mode = AppearanceMode.DARK))
    assertTrue(controller.appTheme.isBlack)
    controller.setAppearance(Appearance())
    assertTrue(controller.appTheme.isLight)
  }

  @Test fun followingTheThemeUsesItsOwnPlayerUntilTheLookIsPinned() {
    val players = mapOf(
      Skin.CLASSIC to PlayerLook.COVER, Skin.FLOW to PlayerLook.COVER,
      Skin.RECORD to PlayerLook.VINYL, Skin.MEMO to PlayerLook.INSTANT,
      Skin.WHITE to PlayerLook.PRINT, Skin.PULSE to PlayerLook.WAVE,
      Skin.MIST to PlayerLook.MOON, Skin.POP to PlayerLook.STICKER
    )
    for ((skin, player) in players) {
      val automatic = Appearance(skin = skin)
      assertEquals(player, automatic.resolvedPlayer)
      assertEquals(PlayerLook.TAPE, automatic.copy(player = PlayerLook.TAPE).resolvedPlayer)
    }
  }

  @Test fun classicSelectionsStayDistinctWhenTheUserColorMatchesTheBackground() {
    val storage = prefs()
    val controller = ThemeControllerImpl(storage)
    val indistinct = mutableListOf<String>()
    for ((mode, colors) in listOf(
      ThemePrefs.LIGHT to listOf(Color.White, Color(0xfffdfdfd)),
      ThemePrefs.DARK to listOf(Color(0xff242428), Color(0xff26262a)),
      ThemePrefs.BLACK to listOf(Color.Black, Color(0xff020202))
    )) {
      controller.dark = if (mode == ThemePrefs.LIGHT) ThemePrefs.ALWAYS_OFF else ThemePrefs.ALWAYS_ON
      controller.black = mode == ThemePrefs.BLACK
      for (chosen in colors) {
        controller.setSecondary(chosen)
        val theme = ThemeControllerImpl(prefs()).appTheme
        assertEquals(mode, theme.theme)
        assertEquals(chosen, theme.secondary)
        assertEquals(chosen.toArgb(), storage.secondaryColor)
        val selected = theme.select.compositeOver(theme.libraryBackground)
        val contrast = contrastRatio(selected, theme.mainBackground)
        if (contrast < 1.25) indistinct += "$mode with $chosen has contrast $contrast"
        for (color in listOf(theme.textPrimary, theme.textSecondary, theme.highlight)) {
          assertTrue(contrastRatio(color, selected) >= 4.5)
          assertTrue(contrastRatio(color, theme.mainBackground) >= 4.5)
        }
      }
    }
    assertTrue(indistinct.joinToString(), indistinct.isEmpty())
  }

  @Test fun titleCaptionLabelsAndButtonsReadAgainstTheirActualSurfaces() {
    fun check(fg: Color, bg: Color, skin: Skin) {
      val ratio = contrastRatio(fg, bg)
      assertTrue("$skin foreground $fg on $bg contrast $ratio", ratio >= 4.5)
    }
    val controller = ThemeControllerImpl(prefs())
    for (skin in Skin.entries) {
      for (mode in listOf(AppearanceMode.LIGHT, AppearanceMode.DARK)) {
        controller.setAppearance(Appearance(skin = skin, mode = mode))
        val t = controller.appTheme
        check(t.onAccent, t.accent, skin)
        check(t.primaryReverse, t.primary, skin)
        check(t.barContent, t.barBackground, skin)
        val selectedRow = t.select.compositeOver(t.libraryBackground)
        for (surface in listOf(t.mainBackground, t.libraryBackground, t.surface, t.selection, selectedRow)) {
          check(t.textPrimary, surface, skin)
          check(t.textSecondary, surface, skin)
          check(t.highLightText(), surface, skin)
          if (!t.isClassic) {
            check(t.primary, surface, skin)
            check(t.secondary, surface, skin)
          }
        }
      }
    }
  }

  @Test fun flowNeverUsesTheRawCoverAsALabelOrLosesContrastOnExtremeCovers() {
    val controller = ThemeControllerImpl(prefs())
    for (mode in listOf(AppearanceMode.LIGHT, AppearanceMode.DARK)) {
      controller.setAppearance(Appearance(skin = Skin.FLOW, mode = mode))
      val theme = controller.appTheme
      val red = theme.withSwatch(Color.Red)
      assertNotEquals(red.primary, theme.withSwatch(Color.Blue).primary)
      for (color in listOf(Color.White, Color.Black, Color.Yellow, Color(0xff234962))) {
        val tinted = theme.withSwatch(color)
        val a = tinted.primary.luminance()
        val b = tinted.surface.luminance()
        assertTrue((maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05) >= 4.5)
      }
    }
  }

  @Test fun aSinglePreferenceNotificationAlreadySeesTheCompleteAppearance() {
    val storage = prefs()
    val controller = ThemeControllerImpl(storage)
    val target = Appearance(
      skin = Skin.POP, player = PlayerLook.INSTANT, photo = PhotoStyle.STICKER, motion = false,
      mode = AppearanceMode.SYSTEM, cover = CoverStyle.SOFT, vinyl = VinylMaterial.SUNSET
    )
    val observed = mutableListOf<Appearance>()
    val observer = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
      observed += storage.appearance
    }
    storage.sp.registerOnSharedPreferenceChangeListener(observer)
    try {
      controller.setAppearance(target)
      assertTrue(observed.isNotEmpty())
      assertEquals(setOf(target), observed.toSet())
    } finally {
      storage.sp.unregisterOnSharedPreferenceChangeListener(observer)
    }
  }

  @Test fun upgradedDarkAndBlackSettingsCanBeTurnedOffAfterRestart() {
    val storage = prefs()
    storage.darkTheme = ThemePrefs.ALWAYS_ON
    storage.blackTheme = true
    val controller = ThemeControllerImpl(prefs())
    assertTrue(controller.appTheme.isBlack)
    controller.black = false
    assertTrue(controller.appTheme.isDark)
    controller.dark = ThemePrefs.FOLLOW_SYSTEM
    controller.onSystemThemeChanged(Configuration.UI_MODE_NIGHT_NO)
    assertTrue(controller.appTheme.isLight)
    assertFalse(storage.blackTheme)
    assertEquals(ThemePrefs.FOLLOW_SYSTEM, storage.darkTheme)
  }

  @Test fun aSavedNightSkinSurvivesRecreationWithoutReplacingTheOriginalDayMode() {
    val storage = prefs()
    storage.darkTheme = ThemePrefs.ALWAYS_OFF
    storage.sp.edit { putString("appearance_skin", "pulse") }
    assertTrue(ThemeControllerImpl(prefs()).appTheme.isDark)
    assertEquals(ThemePrefs.ALWAYS_OFF, storage.darkTheme)
  }
}

internal fun contrastRatio(a: Color, b: Color): Double {
  val high = maxOf(a.luminance(), b.luminance())
  val low = minOf(a.luminance(), b.luminance())
  return (high + 0.05) / (low + 0.05)
}
