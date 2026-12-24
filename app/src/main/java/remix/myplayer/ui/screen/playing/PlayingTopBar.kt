package remix.myplayer.ui.screen.playing

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import kotlinx.coroutines.launch
import remix.myplayer.R
import remix.myplayer.data.model.audio.Song
import remix.myplayer.service.Command
import remix.myplayer.service.playback.PlaybackUiState
import remix.myplayer.ui.dialog.rememberDialogState
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.PlayerLook
import remix.myplayer.util.Util
import remix.myplayer.ui.theme.popupButton
import remix.myplayer.util.ext.clickWithRipple
import remix.myplayer.viewmodel.PlayingScreenValue
import remix.myplayer.viewmodel.mainViewModel

@Composable
internal fun PlayingTopBar(
  song: Song, swatch: Palette.Swatch, showDetails: Boolean, lyricPage: Boolean,
  onDress: () -> Unit, onLyrics: () -> Unit, onFootprint: () -> Unit, onCancel: (() -> Unit)?
) {
  val mainVM = mainViewModel
  val scope = rememberCoroutineScope()
  val theme = LocalTheme.current
  val classic = theme.appearance.isClassicPlayer
  val titleColor = if (classic && theme.isLight) Color(swatch.titleTextColor) else theme.textPrimary
  val bodyColor = if (classic && theme.isLight) Color(swatch.bodyTextColor) else theme.textSecondary
  val tintColor = if (classic && !theme.isLight) theme.popupButton() else titleColor

  Row(Modifier.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier.padding(horizontal = 4.dp).size(48.dp).clickWithRipple {
        if (onCancel != null) onCancel() else scope.launch {
          mainVM.playingScreenState.animateTo(PlayingScreenValue.Hidden)
        }
      }
    ) {
      Image(
        painter = painterResource(R.drawable.icon_player_back),
        colorFilter = ColorFilter.tint(tintColor),
        contentDescription = stringResource(if (onCancel != null) R.string.cancel else R.string.player_back)
      )
    }

    if (showDetails) {
      Column(
        Modifier.weight(1f), verticalArrangement = Arrangement.Center,
        horizontalAlignment = if (classic) Alignment.CenterHorizontally else Alignment.Start
      ) {
        val detail = listOf(song.artist, song.album).filter(String::isNotBlank)
          .joinToString(if (classic) "-" else " · ")
        Text(song.title.ifEmpty { stringResource(R.string.unknown_song) }, color = titleColor,
          fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
          fontWeight = if (classic) FontWeight.Normal else FontWeight.Bold)
        Text(detail, color = bodyColor, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    } else {
      PlayerBrand(Modifier.weight(1f))
    }
    if (onCancel != null) {
      Spacer(Modifier.width(56.dp))
      return@Row
    }
    if (lyricPage) {
      val state = rememberDialogState(false)
      val label = stringResource(R.string.lyric_adjust_font_size)
      LyricFontScaleDialog(state)
      Box(Modifier.size(44.dp).clickWithRipple { state.show() }.padding(3.dp)
        .background(tintColor.copy(.11f), CircleShape).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.player_font), fontWeight = FontWeight.Bold,
          color = tintColor, fontSize = 15.sp, maxLines = 1)
      }
    }
    var expanded by remember { mutableStateOf(false) }
    Box(
      contentAlignment = Alignment.Center,
      modifier = Modifier.padding(horizontal = 4.dp).size(48.dp).clickWithRipple(enabled = song.valid()) {
        expanded = !expanded
      }
    ) {
      Image(painterResource(R.drawable.icon_player_more), stringResource(R.string.player_more),
        colorFilter = ColorFilter.tint(tintColor))
      PlayingDropDownMenu(expanded, song, onDress, onLyrics, onFootprint) { expanded = false }
    }
  }
}

@Composable
internal fun PlayerBrand(modifier: Modifier = Modifier) {
  val theme = LocalTheme.current
  val look = theme.appearance.resolvedPlayer
  val vinyl = look == PlayerLook.VINYL
  val label = when (look) {
    PlayerLook.VINYL -> "STEREO"
    PlayerLook.INSTANT -> stringResource(R.string.player_archive)
    else -> stringResource(R.string.playing)
  }
  Row(modifier, horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
    verticalAlignment = Alignment.CenterVertically) {
    if (vinyl) Spacer(Modifier.width(21.dp).height(1.dp).background(theme.outline))
    Text(label, color = theme.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
      fontFamily = if (vinyl) FontFamily.Serif else theme.headingFont,
      letterSpacing = if (vinyl) 2.sp else .6.sp, overflow = TextOverflow.Ellipsis, maxLines = 1)
    if (vinyl) Spacer(Modifier.width(21.dp).height(1.dp).background(theme.outline))
  }
}

@Composable
internal fun PlayingSongDetails(state: PlaybackUiState, compact: Boolean) {
  val song = state.song
  val theme = LocalTheme.current
  val center = theme.appearance.resolvedPlayer == PlayerLook.VINYL
  val favorite = song.valid() && song.isLocal()
  Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = if (compact) 0.dp else 4.dp),
    verticalAlignment = Alignment.CenterVertically) {
    if (center && favorite) Spacer(Modifier.width(48.dp))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp),
      horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start) {
      Text(song.title.ifBlank { stringResource(R.string.unknown_song) },
        color = theme.textPrimary, fontWeight = FontWeight.Bold, fontFamily = theme.headingFont,
        fontSize = if (compact) 20.sp else 24.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
      val subtitle = listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · ")
      if (subtitle.isNotEmpty()) Text(subtitle, color = theme.textSecondary,
        fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (favorite) {
      Box(Modifier.size(48.dp).clickWithRipple { Util.sendCMDLocalBroadcast(Command.LOVE) },
        contentAlignment = Alignment.Center) {
        Icon(if (state.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
          stringResource(if (state.isFavorite) R.string.player_unfavorite else R.string.collect),
          tint = if (state.isFavorite) theme.highlight else theme.textSecondary)
      }
    }
  }
}
