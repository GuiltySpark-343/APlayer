package remix.myplayer.ui.activity

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.gestures.snapTo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import remix.myplayer.BuildConfig
import remix.myplayer.ui.activity.base.BaseMusicActivity
import remix.myplayer.ui.nav.AppNav
import remix.myplayer.ui.nav.LocalNavController
import remix.myplayer.ui.nav.PendingRoute
import remix.myplayer.ui.nav.RouteAnnualReport
import remix.myplayer.ui.nav.RouteAnnualReportStory
import remix.myplayer.ui.nav.RouteLibrarySync
import remix.myplayer.sync.OPEN_LIBRARY_SYNC
import remix.myplayer.ui.nav.RouteSongTags
import remix.myplayer.ui.nav.RouteTagFilter
import remix.myplayer.ui.nav.annualReportDeepLink
import remix.myplayer.ui.nav.annualReportStoryDeepLink
import remix.myplayer.ui.nav.playingScreenDeepLink
import remix.myplayer.ui.nav.songTagsDeepLink
import remix.myplayer.ui.nav.tagFilterDeepLink
import remix.myplayer.ui.theme.APlayerTheme
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.LocalThemeController
import remix.myplayer.ui.theme.ProvideAppFontScale
import remix.myplayer.ui.theme.ThemeController
import remix.myplayer.ui.theme.NavigationBarBackground
import remix.myplayer.ui.theme.Skin
import remix.myplayer.viewmodel.LibraryViewModel
import remix.myplayer.viewmodel.MainViewModel
import remix.myplayer.viewmodel.PlaybackViewModel
import remix.myplayer.viewmodel.PlayingScreenValue
import remix.myplayer.viewmodel.ProvideViewModels
import remix.myplayer.viewmodel.settingViewModel
import timber.log.Timber
import javax.inject.Inject

@AndroidEntryPoint
class ComposeActivity : BaseMusicActivity() {

  private val libraryViewModel: LibraryViewModel by viewModels()
  private val playbackViewModel: PlaybackViewModel by viewModels()
  private val mainViewModel: MainViewModel by viewModels()

  @Inject
  lateinit var themeController: ThemeController

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    themeController.onSystemThemeChanged(resources.configuration.uiMode)
    addMusicServiceEventListener(libraryViewModel)
    addMusicServiceEventListener(playbackViewModel)

    enableEdgeToEdge(
      navigationBarStyle = SystemBarStyle.auto(
        android.graphics.Color.WHITE,
        android.graphics.Color.WHITE
      )
    )
    setContent {
      AppCompositionLocalProvider(themeController) {
        APlayerTheme {
          NavigationBarBackground { AppNav() }
        }
      }
    }

    if (BuildConfig.FLAVOR == "normal") {
      lifecycleScope.launch {
        mainViewModel.checkInAppUpdate()
      }
    }
  }

  override fun onDestroy() {
    super.onDestroy()
  }

  override fun onResume() {
    super.onResume()
    handleIntent()
  }

  /**
   * App 已在前台时系统走 onNewIntent，此时不会触发 onResume，
   * 必须在这里重新分发一次 intent，否则 deep link 在热启动下不生效。
   */
  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleIntent()
  }

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    themeController.onSystemThemeChanged(newConfig.uiMode)
  }

  private fun handleIntent() {
    if (intent?.action == OPEN_LIBRARY_SYNC) {
      intent = Intent()
      PendingRoute.request(RouteLibrarySync)
      return
    }
    intent?.data?.let {
      when {
        // 报告页：只登记路由请求，由 AppNav 消费（NavController 在 composition 内）
        it.host == annualReportDeepLink.host -> PendingRoute.request(RouteAnnualReport)

        it.host == annualReportStoryDeepLink.host ->
          PendingRoute.request(RouteAnnualReportStory)

        it.host == songTagsDeepLink.host -> PendingRoute.request(RouteSongTags)

        it.host == tagFilterDeepLink.host -> PendingRoute.request(RouteTagFilter)

        it.scheme == playingScreenDeepLink.scheme -> {
          Timber.v("deepLink")
          lifecycleScope.launch {
            val state = mainViewModel.playingScreenState
            snapshotFlow {
              state.anchors.hasPositionFor(PlayingScreenValue.Expanded)
            }.filter { it }.first()
            state.snapTo(PlayingScreenValue.Expanded)
          }
        }

        else -> {
          lifecycleScope.launch {
            delay(500)
            libraryViewModel.playFromUri(it)
          }
          intent = Intent()
        }
      }
    }
  }
}

@Composable
fun AppCompositionLocalProvider(
  themeController: ThemeController,
  content: @Composable (() -> Unit)
) {
  CompositionLocalProvider(
    LocalThemeController provides themeController,
    LocalNavController provides rememberNavController()
  ) {
    ProvideViewModels {
      val settingState by settingViewModel.settingsState.collectAsStateWithLifecycle()
      val base = themeController.appTheme
      // Subscribe only to artwork changes. Playback progress stays local to the player.
      val color = if (base.skin == Skin.FLOW) {
        val swatch by remix.myplayer.viewmodel.playbackViewModel.swatch.collectAsStateWithLifecycle()
        swatch.takeUnless { it === PlaybackViewModel.defaultSwatch }?.rgb
      } else null
      val theme = remember(base, color) { base.withSwatch(color?.let { Color(it) }) }
      CompositionLocalProvider(LocalTheme provides theme) {
        ProvideAppFontScale(settingState.common.uiFontScale, content)
      }
    }
  }
}
