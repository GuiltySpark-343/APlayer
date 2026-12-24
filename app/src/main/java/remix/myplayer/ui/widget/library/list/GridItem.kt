package remix.myplayer.ui.widget.library.list

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import remix.myplayer.data.model.audio.APlayerModel
import remix.myplayer.data.model.audio.Song
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.widget.common.TextPrimary
import remix.myplayer.ui.widget.common.TextSecondary
import remix.myplayer.ui.widget.library.GlideCover
import remix.myplayer.ui.widget.popup.LibraryItemPopupButton
import remix.myplayer.ui.widget.popup.SongPopupButton

@Composable
fun GridItem(
  model: APlayerModel,
  text1: String,
  text2: String? = null,
  selected: Boolean,
  popupEnabled: Boolean = true,
  playing: Boolean = false,
  onClick: () -> Unit,
  onLongClick: () -> Unit
) {
  val theme = LocalTheme.current
  Column(
    modifier = Modifier
      .padding(start = 3.dp, top = 4.dp, end = 3.dp, bottom = 4.dp)
      .fillMaxWidth()
      .then(if (theme.isClassic) Modifier else Modifier.clip(theme.cardShape))
      .combinedClickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = ripple(color = theme.ripple),
        onClick = { onClick() },
        onLongClick = { onLongClick() }
      )
      .background(if (selected || playing) theme.select else if (theme.isClassic) theme.mainBackground else theme.surface)
      .then(if (model is Song && selected) Modifier.border(2.dp, theme.highlight, theme.cardShape) else Modifier)
  ) {
    GlideCover(
      modifier = Modifier
        .fillMaxWidth()
        .aspectRatio(1f)
        .clip(if (theme.isClassic) RoundedCornerShape(2.dp) else theme.cardShape),
      model = model,
      circle = false
    )

    Row(
      modifier = Modifier
        .heightIn(min = if (theme.isClassic) 58.dp else theme.rowHeight),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Column(
        modifier = Modifier
          .padding(start = 10.dp, top = 6.dp, bottom = 6.dp)
          .weight(1f),
        verticalArrangement = Arrangement.Center
      ) {
        TextPrimary(
          text = text1, fontSize = theme.bodySize,
          color = if (playing) theme.highlight else theme.textPrimary,
          fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal
        )
        if (text2 != null) {
          TextSecondary(text2, fontSize = theme.captionSize)
        }
      }

      if (model is Song) {
        SongPopupButton(song = model, parent = model, enabled = popupEnabled)
      } else {
        LibraryItemPopupButton(model = model, enabled = popupEnabled)
      }
    }
  }
}
