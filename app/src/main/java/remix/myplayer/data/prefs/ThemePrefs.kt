package remix.myplayer.data.prefs

import android.content.Context
import android.content.res.Configuration
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import dagger.hilt.android.qualifiers.ApplicationContext
import remix.myplayer.data.prefs.PrefKeys.Theme
import remix.myplayer.ui.theme.Appearance
import remix.myplayer.ui.theme.AppearanceMode
import remix.myplayer.ui.theme.AppearanceOption
import remix.myplayer.ui.theme.CoverStyle
import remix.myplayer.ui.theme.PhotoStyle
import remix.myplayer.ui.theme.PlayerLook
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.theme.VinylMaterial
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ThemePrefs @Inject constructor(
  @param:ApplicationContext val context: Context,
  settingPrefs: SettingPrefs
) :
  AbstractPref(context, name = PrefKeys.Theme.NAME) {

  var primaryColor by PrefsDelegate(sp, PrefKeys.Theme.PRIMARY_COLOR, "#698cf6".toColorInt())
  var secondaryColor by PrefsDelegate(sp, PrefKeys.Theme.SECONDARY_COLOR, "#698cf6".toColorInt())

  // 从settingPrefs迁移
  var darkTheme by PrefsDelegate(
    sp,
    PrefKeys.Theme.DARK_THEME,
    settingPrefs.sp.getString(PrefKeys.Theme.DARK_THEME, FOLLOW_SYSTEM)!!
  )
  var blackTheme by PrefsDelegate(
    sp,
    PrefKeys.Theme.BLACK_THEME,
    settingPrefs.sp.getBoolean(PrefKeys.Theme.BLACK_THEME, false)
  )

  var coloredNaviBar by PrefsDelegate(sp, PrefKeys.Theme.COLOR_NAVIGATION, false)

  var appearance: Appearance
    get() {
      // Read one snapshot. A malformed field should not discard other valid choices.
      val values = sp.all
      val defaults = Appearance()
      fun <T : AppearanceOption> read(key: String, options: List<T>, fallback: T) =
        options.firstOrNull { it.id == values[key] } ?: fallback
      return Appearance(
        skin = read(Theme.SKIN, Skin.entries, defaults.skin),
        player = read(Theme.PLAYER, PlayerLook.entries, defaults.player),
        vinyl = read(Theme.VINYL, VinylMaterial.entries, defaults.vinyl),
        photo = read(Theme.PHOTO, PhotoStyle.entries, defaults.photo),
        cover = read(Theme.COVER, CoverStyle.entries, defaults.cover),
        motion = values[Theme.MOTION] as? Boolean ?: defaults.motion,
        mode = read(Theme.MODE, AppearanceMode.entries, defaults.mode)
      )
    }
    set(value) {
      sp.edit {
        putString(Theme.SKIN, value.skin.id)
        putString(Theme.PLAYER, value.player.id)
        putString(Theme.VINYL, value.vinyl.id)
        putString(Theme.PHOTO, value.photo.id)
        putString(Theme.COVER, value.cover.id)
        putBoolean(Theme.MOTION, value.motion)
        putString(Theme.MODE, value.mode.id)
      }
    }

  fun resolveTheme(appearance: Appearance, uiMode: Int): String {
    val preference = when (appearance.mode) {
      AppearanceMode.LIGHT -> ALWAYS_OFF
      AppearanceMode.DARK -> ALWAYS_ON
      AppearanceMode.SYSTEM -> FOLLOW_SYSTEM
      AppearanceMode.RECOMMENDED -> when {
        appearance.skin == Skin.CLASSIC -> darkTheme
        appearance.skin.prefersDark -> ALWAYS_ON
        else -> ALWAYS_OFF
      }
    }
    return resolveTheme(preference, blackTheme, uiMode)
  }

  fun resolveTheme(
    darkTheme: String,
    blackTheme: Boolean,
    uiMode: Int = context.resources.configuration.uiMode
  ): String {
    return if (darkTheme == ALWAYS_ON || (darkTheme == FOLLOW_SYSTEM && (uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)) {
      if (blackTheme) {
        BLACK
      } else {
        DARK
      }
    } else {
      LIGHT
    }
  }

  companion object {

    const val LIGHT = "light"
    const val DARK = "dark"
    const val BLACK = "black"

    const val ALWAYS_OFF = "always_off"
    const val ALWAYS_ON = "always_on"
    const val FOLLOW_SYSTEM = "follow_system"

  }
}
