package remix.myplayer.ui.widget.library.list

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import remix.myplayer.ui.theme.AppTheme
import remix.myplayer.ui.theme.Skin

internal fun Modifier.libraryRow(theme: AppTheme, selected: Boolean, playing: Boolean = false): Modifier {
  val focus = selected || (playing && !theme.isClassic)
  val inset = !theme.isClassic && theme.skin != Skin.WHITE
  return fillMaxWidth()
    .heightIn(min = theme.rowHeight)
    .then(if (inset) Modifier.padding(horizontal = 8.dp, vertical = 2.dp).clip(theme.cardShape) else Modifier)
    .background(
      when {
        selected -> theme.select
        focus -> theme.selection
        theme.isClassic -> theme.mainBackground
        else -> Color.Transparent
      }
    )
    .then(if (selected && !theme.isClassic) Modifier.border(1.dp, theme.highlight, theme.cardShape) else Modifier)
    .drawBehind {
      if (playing) {
        val x = 2.dp.toPx()
        val insetY = (if (theme.isClassic) 8.dp else 16.dp).toPx()
        drawLine(theme.highlight, Offset(x, insetY), Offset(x, size.height - insetY), x * 2, StrokeCap.Round)
      }
      if (theme.skin == Skin.WHITE || theme.skin == Skin.RECORD) {
        drawLine(theme.outline, Offset(64.dp.toPx(), size.height), Offset(size.width, size.height), 1.dp.toPx())
      }
    }
}
