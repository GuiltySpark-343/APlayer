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
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import remix.myplayer.data.model.audio.APlayerModel
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.widget.common.TextPrimary
import remix.myplayer.ui.widget.common.TextSecondary
import remix.myplayer.ui.widget.library.GlideCover
import remix.myplayer.ui.widget.popup.LibraryItemPopupButton

@Composable
fun ListItem(
  modifier: Modifier = Modifier,
  model: APlayerModel,
  text1: String,
  text2: String,
  selected: Boolean,
  popupEnabled: Boolean = true,
  onClick: () -> Unit,
  onLongClick: () -> Unit
) {
  val theme = LocalTheme.current
  Row(
    modifier = modifier
      .libraryRow(theme, selected)
      .combinedClickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = ripple(color = theme.ripple),
        onClick = onClick,
        onLongClick = onLongClick
      ),
    verticalAlignment = Alignment.CenterVertically
  ) {
    GlideCover(
      modifier = Modifier
        .padding(start = 8.dp)
        .size(if (theme.isClassic) 42.dp else theme.coverSize),
      model = model,
      circle = !theme.isClassic
    )

    Column(
      modifier = Modifier
        .weight(1f)
        .padding(horizontal = 8.dp, vertical = 6.dp),
      verticalArrangement = Arrangement.Center
    ) {
      TextPrimary(text = text1, fontSize = theme.bodySize)
      Spacer(modifier = Modifier.height(6.dp))
      TextSecondary(text = text2, fontSize = theme.captionSize)
    }

    LibraryItemPopupButton(model = model, enabled = popupEnabled)

  }
}
