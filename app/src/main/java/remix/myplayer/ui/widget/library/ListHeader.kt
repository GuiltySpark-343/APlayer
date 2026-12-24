package remix.myplayer.ui.widget.library

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import remix.myplayer.R
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.service.Command
import remix.myplayer.service.MusicServiceRemote.setPlayQueue
import remix.myplayer.ui.nav.MessageNotifier
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.readableOn
import remix.myplayer.util.MusicUtil
import remix.myplayer.util.ext.clickableWithoutRipple

@Composable
fun SongListHeader(songs: List<Song>) {
  if (songs.isEmpty()) {
    return
  }
  val theme = LocalTheme.current
  Row(
    modifier = Modifier
      .heightIn(min = 48.dp)
      .fillMaxWidth()
      .background(theme.mainBackground)
      .clickableWithoutRipple(remember { MutableInteractionSource() }) {
        if (songs.isEmpty()) {
          MessageNotifier.show(R.string.no_song)
          return@clickableWithoutRipple
        }
        setPlayQueue(songs, MusicUtil.makeCmdIntent(Command.SKIP_TO_NEXT, true))
      },
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(
      modifier = Modifier.padding(start = 16.dp, end = 8.dp),
      painter = painterResource(R.drawable.ic_shuffle_white_24dp),
      tint = theme.secondary.readableOn(theme.mainBackground),
      contentDescription = "ListHeaderIcon"
    )
    Text(
      text = stringResource(R.string.play_random, songs.size),
      color = theme.textSecondary,
      fontSize = theme.bodySize
    )
  }
}

@Composable
fun ModeHeader(grid: Boolean, onClick: (mode: Int) -> Unit) {
  val theme = LocalTheme.current
  val active = theme.secondary.readableOn(theme.selection)
  fun Modifier.choice(selected: Boolean) = background(
    if (selected) theme.selection else Color.Transparent, theme.controlShape
  ).padding(6.dp)
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 48.dp)
      .background(theme.mainBackground),
    horizontalArrangement = Arrangement.End,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(
      modifier = Modifier.clickableWithoutRipple(interactionSource = remember { MutableInteractionSource() }) {
        onClick(SettingPrefs.GRID_MODE)
      }.choice(grid),
      painter = painterResource(R.drawable.ic_apps_white_24dp),
      contentDescription = "ModeGrid",
      tint = if (grid) active else theme.textSecondary
    )
    Icon(
      modifier = Modifier
        .padding(end = 12.dp, start = 6.dp)
        .clickableWithoutRipple(interactionSource = remember { MutableInteractionSource() }) {
          onClick(SettingPrefs.LIST_MODE)
        }.choice(!grid),
      painter = painterResource(R.drawable.ic_format_list_bulleted_white_24dp),
      contentDescription = "ModeList",
      tint = if (!grid) active else theme.textSecondary
    )
  }
}
