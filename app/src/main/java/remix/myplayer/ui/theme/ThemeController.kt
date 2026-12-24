package remix.myplayer.ui.theme

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import remix.myplayer.data.prefs.ThemePrefs
import javax.inject.Inject

val LocalThemeController = compositionLocalOf<ThemeController> {
  error("no controller provided")
}

interface ThemeController {
  val appTheme: AppTheme
  var dark: String
  var black: Boolean
  fun setAppearance(value: Appearance)
  fun onSystemThemeChanged(uiMode: Int)
  fun setColoredNaviBar(colored: Boolean)
  fun setPrimary(color: Color)
  fun setSecondary(color: Color)
}

class ThemeControllerImpl @Inject constructor(private val storage: ThemePrefs) : ThemeController {
  private var uiMode = storage.context.resources.configuration.uiMode

  private fun resolve(appearance: Appearance) = AppTheme(
    classicPrimary = Color(storage.primaryColor),
    classicSecondary = Color(storage.secondaryColor),
    theme = storage.resolveTheme(appearance, uiMode),
    coloredNaviBar = storage.coloredNaviBar,
    appearance = appearance
  )

  override var appTheme by mutableStateOf(resolve(storage.appearance))
    private set

  override fun setAppearance(value: Appearance) {
    if (appTheme.appearance == value) return
    storage.appearance = value
    appTheme = resolve(value)
  }

  // These are the user's original color settings. Never save a preset over them.
  override var dark: String
    get() = storage.darkTheme
    set(value) {
      if (storage.darkTheme == value) return
      storage.darkTheme = value
      appTheme = resolve(appTheme.appearance)
    }

  override var black: Boolean
    get() = storage.blackTheme
    set(value) {
      if (storage.blackTheme == value) return
      storage.blackTheme = value
      appTheme = resolve(appTheme.appearance)
    }

  override fun onSystemThemeChanged(uiMode: Int) {
    this.uiMode = uiMode
    val mode = storage.resolveTheme(appTheme.appearance, uiMode)
    if (mode != appTheme.theme) appTheme = appTheme.copy(theme = mode)
  }

  override fun setColoredNaviBar(colored: Boolean) {
    storage.coloredNaviBar = colored
    appTheme = appTheme.copy(coloredNaviBar = colored)
  }

  override fun setPrimary(color: Color) {
    storage.primaryColor = color.toArgb()
    appTheme = appTheme.copy(classicPrimary = color)
  }

  override fun setSecondary(color: Color) {
    storage.secondaryColor = color.toArgb()
    appTheme = appTheme.copy(classicSecondary = color)
  }
}
