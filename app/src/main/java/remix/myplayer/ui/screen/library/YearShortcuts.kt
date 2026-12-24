package remix.myplayer.ui.screen.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import remix.myplayer.R
import remix.myplayer.data.model.audio.Song
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.Skin

@Composable
internal fun YearShortcuts(
  page: LibraryPage,
  onFilter: (LibraryFilter) -> Unit,
  onPin: (String) -> Unit,
  onFullLibrary: () -> Unit,
  cover: @Composable (Song, Modifier) -> Unit
) {
  if (page.years.isEmpty()) return
  val theme = LocalTheme.current
  Row(
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(
      stringResource(R.string.library_years), Modifier.weight(1f),
      color = theme.textPrimary, fontFamily = theme.headingFont, fontSize = theme.bodySize,
      fontWeight = FontWeight.Bold
    )
    TextButton(onClick = onFullLibrary, shape = theme.controlShape) {
      Text(stringResource(R.string.library_full), color = theme.highlight, fontSize = theme.captionSize)
    }
  }

  val state = rememberLazyListState()
  val leading = page.years.first()
  LaunchedEffect(leading) {
    if (leading.pinned) state.scrollToItem(0)
  }
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val gap = 12.dp
    val count = if (page.years.size > 3) 3.25f else 3f
    val minimum = 86.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
    val width = ((maxWidth - 32.dp - gap * (count - 1)) / count).coerceIn(minimum, 116.dp)
    LazyRow(
      state = state, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(gap)
    ) {
      itemsIndexed(page.years, key = { _, year -> year.directory.path }) { position, shelf ->
        val path = shelf.directory.path
        val paths = page.filter.folders
        val selected = path in paths
        val tilt = if (theme.skin == Skin.MEMO || theme.skin == Skin.POP) (position % 3 - 1) * 2.5f else 0f
        YearCard(
          Modifier.width(width).rotate(tilt), shelf, selected,
          onClick = { onFilter(page.filter.copy(folders = if (selected) paths - path else paths + path)) },
          onPin = { onPin(path) },
          cover = cover
        )
      }
    }
  }
}

@Composable
private fun YearCard(
  modifier: Modifier,
  shelf: YearShelf,
  selected: Boolean,
  onClick: () -> Unit,
  onPin: () -> Unit,
  cover: @Composable (Song, Modifier) -> Unit
) {
  val theme = LocalTheme.current
  val paper = theme.skin == Skin.MEMO
  val sticker = theme.skin == Skin.POP
  val shape = if (paper) RoundedCornerShape(2.dp) else theme.cardShape
  val fill = when {
    selected -> theme.accent
    paper -> Color(0xfff8eed8)
    else -> theme.surface
  }
  val ink = when {
    selected -> theme.onAccent
    paper -> Color(0xff2d251d)
    else -> theme.textPrimary
  }
  val directory = shelf.directory
  Box(
    modifier.shadow(if (paper || sticker) 3.dp else 0.dp, shape).clip(shape)
      .background(fill)
      .then(when {
        selected -> Modifier.border(2.dp, ink, shape)
        sticker || theme.skin == Skin.PULSE -> Modifier.border(1.dp, theme.outline, shape)
        else -> Modifier
      })
      .semantics { contentDescription = directory.path }
      .selectable(selected = selected, onClick = onClick)
  ) {
    Column(
      Modifier.padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally
    ) {
      cover(shelf.cover, Modifier.fillMaxWidth().aspectRatio(1f))
      Text(
        directory.name, Modifier.padding(top = 4.dp), fontSize = theme.captionSize,
        fontFamily = theme.headingFont, fontWeight = FontWeight.Bold, color = ink,
        maxLines = 1, overflow = TextOverflow.Ellipsis
      )
      if (shelf.sameName) {
        Text(
          directory.path.substringBeforeLast('/').removePrefix("/storage/"),
          fontSize = theme.captionSize, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
      }
    }
    IconButton(onClick = onPin, modifier = Modifier.align(Alignment.TopEnd)) {
      Icon(
        painterResource(R.drawable.ic_library_pin),
        stringResource(if (shelf.pinned) R.string.library_unpin else R.string.library_pin,
          if (shelf.sameName) directory.path else directory.name),
        Modifier.size(26.dp).background(if (shelf.pinned) theme.accent else Color.Black.copy(0.62f), CircleShape)
          .padding(5.dp).rotate(if (shelf.pinned) 0f else 32f),
        tint = if (shelf.pinned) theme.onAccent else Color.White
      )
    }
  }
}
