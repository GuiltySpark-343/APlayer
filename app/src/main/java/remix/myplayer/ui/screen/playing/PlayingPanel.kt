package remix.myplayer.ui.screen.playing

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import kotlinx.coroutines.launch
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.lyric.LyricManager
import remix.myplayer.service.playback.PlaybackUiState
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.LocalThemeController
import remix.myplayer.util.Util.registerLocalReceiver
import remix.myplayer.util.Util.unregisterLocalReceiver
import remix.myplayer.util.ext.isPortraitOrientation
import remix.myplayer.util.ext.isTablet
import remix.myplayer.viewmodel.playbackViewModel
import remix.myplayer.viewmodel.settingViewModel

@Composable
fun PlayingPanel(isVisible: Boolean) {
  val base = LocalTheme.current
  val editor = remember { PlayerDressing() }
  val draft = editor.draft
  val playback by playbackViewModel.playbackUiState.collectAsStateWithLifecycle()
  val swatch by playbackViewModel.swatch.collectAsStateWithLifecycle()
  val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle(
    minActiveState = Lifecycle.State.CREATED
  )
  var showFootprint by remember { mutableStateOf(false) }
  if (showFootprint && isVisible) {
    ListeningFootprint(playback.song) { showFootprint = false }
  }
  val page = PlayerPage(
    playback, swatch, isVisible && lifecycle.isAtLeast(Lifecycle.State.RESUMED) && !showFootprint, editor,
    onFootprint = { showFootprint = true },
    onDress = { editor.begin(base.appearance) }, onLyrics = rememberLyricPicker(playback.song)
  )
  BackHandler(isVisible && draft != null, editor::cancel)
  LaunchedEffect(isVisible) {
    if (!isVisible) {
      editor.cancel()
      showFootprint = false
    }
  }
  val theme = remember(base, draft) { if (draft != null) base.copy(appearance = draft) else base }
  CompositionLocalProvider(LocalTheme provides theme) {
    PlayingContainer {
      if (LocalContext.current.isPortraitOrientation()) Portrait(page) else Landscape(page)
    }
  }
}

private class PlayerPage(
  val playback: PlaybackUiState,
  val swatch: Palette.Swatch,
  val visible: Boolean,
  val editor: PlayerDressing,
  val onFootprint: () -> Unit,
  val onDress: () -> Unit,
  val onLyrics: () -> Unit
) {
  val editing get() = editor.draft != null

  @Composable
  fun Header(showDetails: Boolean = true, lyricPage: Boolean = false) {
    PlayingTopBar(playback.song, swatch, showDetails, lyricPage, onDress, onLyrics, onFootprint,
      onCancel = if (editing) editor::cancel else null)
  }

  @Composable
  fun Editor(modifier: Modifier) {
    val controller = LocalThemeController.current
    editor.draft?.let {
      PlayerDressingControls(it, editor::preview, editor::cancel, { editor.finish(controller::setAppearance) }, modifier)
    }
  }
}

@Composable
private fun Portrait(page: PlayerPage) {
  val pager = rememberPagerState { 2 }
  val scope = rememberCoroutineScope()
  val theme = LocalTheme.current
  val classic = theme.appearance.isClassicPlayer && !page.editing
  val showLyrics = pager.currentPage == 1 && !page.editing
  val bottom = settingViewModel.settingsState.collectAsStateWithLifecycle().value.playingScreen.bottom
  val showUtility = bottom != SettingPrefs.BOTTOM_SHOW_NONE
  val motion = theme.appearance.motion && systemMotionEnabled()
  fun selectPage(index: Int) {
    scope.launch {
      if (motion) pager.animateScrollToPage(index) else pager.scrollToPage(index)
    }
  }

  BoxWithConstraints(Modifier.fillMaxSize()) {
    val compact = maxHeight < 590.dp
    val spacing = when {
      page.editing -> 0.dp
      classic -> if (compact) 12.dp else 30.dp
      compact -> 2.dp
      else -> 8.dp
    }
    val editorHeight = maxHeight * .56f
    Column(
      modifier = Modifier.fillMaxSize(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(spacing)
    ) {
      page.Header(showDetails = classic || showLyrics, lyricPage = showLyrics)
      HorizontalPager(
        pager, modifier = Modifier.weight(if (classic) 7f else 1f), beyondViewportPageCount = 1,
        userScrollEnabled = !page.editing
      ) { index ->
        Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
          if (index == 0) {
            PlayingCover(
              modifier = Modifier.padding(horizontal = if (classic) 16.dp else 8.dp).aspectRatio(1f),
              song = page.playback.song, visible = page.visible && !showLyrics
            )
          } else {
            PlayingLyric(page.playback.song, page.visible && showLyrics, page.onLyrics)
          }
        }
      }
      if (page.editing) {
        page.Editor(Modifier.heightIn(max = editorHeight))
      } else {
        if (!showLyrics || classic) PlayingIndicator(pager, page.swatch)
        if (!classic && !showLyrics) PlayingSongDetails(page.playback, compact)
        PlayingSeekbarWithText(page.swatch, page.visible, compact)
        val button = if (compact) 52.dp else 64.dp
        PlayingControl(
          if (classic) Modifier.weight(if (showUtility) 1f else 2f) else Modifier.height(button),
          page.playback, page.swatch, playPauseSize = if (classic) 56.dp else button
        )
        if (showUtility) {
          PlayingUtilityBar(
            if (classic) Modifier.weight(1.5f).fillMaxWidth().padding(top = 12.dp)
            else Modifier.height(48.dp).fillMaxWidth(),
            bottom, page.playback, page.swatch
          )
        }
        if (!classic) {
          PlayerActions(page.onDress, showLyrics, { selectPage(if (showLyrics) 0 else 1) }, page.onFootprint)
        }
      }
    }
  }
  KeepPlayingScreenOn(page.visible && showLyrics)
  LaunchedEffect(page.editing) { if (page.editing) pager.scrollToPage(0) }
  DisposableEffect(motion) {
    val receiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) {
        if (intent.getIntExtra(LyricManager.EXTRA_LYRIC, -1) == LyricManager.SHOW_OFFSET_PANEL) selectPage(1)
      }
    }
    registerLocalReceiver(receiver, IntentFilter(LyricManager.ACTION_LYRIC))
    onDispose { unregisterLocalReceiver(receiver) }
  }
}

@Composable
private fun PlayingIndicator(pagerState: PagerState, swatch: Palette.Swatch) {
  val theme = LocalTheme.current
  val classic = theme.appearance.isClassicPlayer
  val color = if (classic) Color(swatch.rgb) else theme.highlight
  Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    for (i in 0..1) {
      val selected = pagerState.currentPage == i
      val width = when {
        classic -> 8.dp
        selected -> 15.dp
        else -> 5.dp
      }
      Box(Modifier.width(width).height(if (classic) 2.dp else 4.dp)
        .background(if (selected) color else color.copy(.3f), theme.controlShape))
    }
  }
}

@Composable
private fun Landscape(page: PlayerPage) {
  val context = LocalContext.current
  KeepPlayingScreenOn(page.visible && !page.editing)
  BoxWithConstraints(Modifier.fillMaxSize()) {
    val compact = maxHeight < 420.dp || maxWidth > maxHeight * 2.2f
    val expanded = context.isTablet() || maxWidth >= 1200.dp
    val padding = if (compact) 6.dp else 12.dp
    Column(
      Modifier.fillMaxSize().padding(horizontal = if (compact) 12.dp else 0.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(padding)
    ) {
      if (!compact) page.Header(lyricPage = true)
      Row(Modifier.weight(if (!compact && !page.editing) 3f else 1f),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(padding)) {
          if (compact) page.Header(lyricPage = true)
          Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
            PlayingCover(
              modifier = Modifier.padding(vertical = if (compact && expanded) 12.dp else 0.dp).aspectRatio(1f),
              song = page.playback.song, visible = page.visible
            )
          }
          if (compact && !page.editing) {
            PlayingSeekbarWithText(page.swatch, page.visible, compact = true)
            PlayingControl(
              modifier = Modifier.fillMaxWidth().height(if (expanded) 92.dp else 64.dp),
              playbackUiState = page.playback, swatch = page.swatch,
              iconSize = if (expanded) 48.dp else null, playPauseSize = if (expanded) 80.dp else 56.dp,
              buttonSize = if (expanded) 92.dp else null
            )
          }
        }
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds(), contentAlignment = Alignment.Center) {
          // Preserve the lyric state and its current request while the editor occupies this pane.
          Box(Modifier.fillMaxWidth().fillMaxHeight(if (page.editing) 0f else 1f)) {
            PlayingLyric(page.playback.song, page.visible && !page.editing, page.onLyrics)
          }
          if (page.editing) page.Editor(Modifier.fillMaxSize())
        }
      }
      if (!compact && !page.editing) {
        PlayingSeekbarWithText(page.swatch, page.visible, compact = false)
        PlayingControl(Modifier.weight(1f), page.playback, page.swatch)
      }
    }
  }
}

@Composable
private fun KeepPlayingScreenOn(shouldKeepScreenOn: Boolean) {
  val keepScreenOn =
    settingViewModel.settingsState.collectAsStateWithLifecycle().value.playingScreen.keepScreenOn
  val window = LocalActivity.current?.window
  DisposableEffect(shouldKeepScreenOn, keepScreenOn) {
    if (shouldKeepScreenOn && keepScreenOn) {
      window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    onDispose {
      window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
  }
}
