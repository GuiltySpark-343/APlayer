package remix.myplayer.ui.widget.library.list

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import remix.myplayer.data.model.audio.APlayerModel
import remix.myplayer.data.model.audio.Song
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.widget.common.TextPrimary
import remix.myplayer.ui.widget.common.TextSecondary
import remix.myplayer.ui.widget.library.GlideCover
import remix.myplayer.ui.widget.popup.SongPopupButton

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun ListSong(
  modifier: Modifier = Modifier,
  song: Song,
  modelParent: APlayerModel,
  selected: Boolean,
  playing: Boolean,
  popupEnabled: Boolean = true,
  onClickSong: () -> Unit,
  onLongClickSong: () -> Unit,
  num: Int? = null,
) {
  val theme = LocalTheme.current

  Row(
    modifier = modifier
      .libraryRow(theme, selected, playing)
      .combinedClickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = ripple(color = theme.ripple),
        onClick = onClickSong,
        onLongClick = onLongClickSong
      ),
    verticalAlignment = Alignment.CenterVertically
  ) {
    if (num != null) {
      TextPrimary(
        if (num > 999) "999+" else num.toString(),
        textAlign = TextAlign.Center,
        modifier = Modifier
          .width(40.dp)
          .padding(horizontal = 4.dp)
      )
    } else {
      Spacer(modifier = Modifier.width(if (theme.isClassic) 16.dp else 12.dp))
    }

    GlideCover(
      model = song,
      modifier = Modifier
        .size(if (theme.isClassic) 40.dp else theme.coverSize)
    )

    Column(
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.Start,
      modifier = Modifier
        .weight(1f)
        .padding(start = if (theme.isClassic) 16.dp else 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
    ) {
      TextPrimary(
        text = song.showName,
        fontSize = theme.bodySize,
        color = if (playing && !theme.isClassic) theme.highlight else theme.textPrimary,
        fontWeight = if (playing && !theme.isClassic) FontWeight.Bold else FontWeight.Normal
      )
      Spacer(modifier = Modifier.height(4.dp))
      TextSecondary(String.format("%s-%s", song.artist, song.album), fontSize = theme.captionSize)
    }

    SongPopupButton(
      modifier = Modifier,
      song = song,
      parent = modelParent,
      enabled = popupEnabled
    )
  }
}
