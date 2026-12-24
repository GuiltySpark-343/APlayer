package remix.myplayer.ui.screen.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.SharedFlow
import remix.myplayer.R
import remix.myplayer.data.model.audio.Song
import remix.myplayer.ui.nav.MessageNotifier
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.widget.library.SongListHeader
import remix.myplayer.util.ext.verticalScrollbar

@Composable
internal fun SongCollection(
  page: LibraryPage,
  grid: Boolean,
  currentId: Long,
  scrollToCurrentEvent: SharedFlow<Unit>?,
  onFilter: (LibraryFilter) -> Unit,
  onPin: (String) -> Unit,
  onGrid: (Boolean) -> Unit,
  cover: @Composable (Song, Modifier) -> Unit,
  songItem: @Composable (Int, Song) -> Unit
) {
  val theme = LocalTheme.current
  val state = rememberLazyGridState()
  val currentPage by rememberUpdatedState(page)
  val playing by rememberUpdatedState(currentId)
  LaunchedEffect(scrollToCurrentEvent) {
    scrollToCurrentEvent?.collect {
      val index = currentPage.songs.indexOfFirst { it.id == playing }
      if (index >= 0) {
        state.scrollToItem(index + 1) // The controls occupy exactly one full-width slot in both layouts.
      } else if (currentPage.filter.active && playing > 0) {
        state.scrollToItem(0)
        MessageNotifier.show(R.string.library_current_hidden)
      }
    }
  }

  BoxWithConstraints(Modifier.fillMaxSize()) {
    val fontScale = LocalDensity.current.fontScale
    val compact = maxHeight < 280.dp || theme.isClassic
    var expansion by rememberSaveable(compact) { mutableStateOf<Boolean?>(null) }
    val expanded = expansion ?: !compact
    LazyVerticalGrid(
      columns = if (grid) GridCells.Adaptive(146.dp * fontScale.coerceAtLeast(1f)) else GridCells.Fixed(1),
      state = state,
      modifier = Modifier.fillMaxSize().verticalScrollbar(state, color = theme.highlight)
    ) {
      item(key = "controls", span = { GridItemSpan(maxLineSpan) }) {
        Column(Modifier.fillMaxWidth().background(theme.mainBackground)) {
          if (expanded) {
            YearShortcuts(page, onFilter, onPin, onFullLibrary = {
              onFilter(LibraryFilter())
              expansion = false
            }, cover)
            Filters(page.filter, onFilter)
          }
          Row(
            Modifier.fillMaxWidth().padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Box(Modifier.weight(1f)) {
              if (page.songs.isNotEmpty()) SongListHeader(page.songs)
              else Text(
                stringResource(if (page.filter.active) R.string.library_no_matches else R.string.no_song),
                Modifier.padding(start = 16.dp), color = theme.textSecondary, fontSize = theme.bodySize
              )
            }
            IconButton(onClick = { expansion = !expanded }) {
              Icon(
                painterResource(R.drawable.ic_tune_24dp),
                stringResource(if (expanded) R.string.library_collapse else R.string.library_expand),
                modifier = Modifier.background(if (page.filter.active) theme.selection else theme.mainBackground,
                  theme.controlShape).padding(6.dp),
                tint = if (page.filter.active) theme.highlight else theme.textSecondary
              )
            }
            IconButton(onClick = { onGrid(!grid) }) {
              Icon(
                painterResource(if (grid) R.drawable.ic_format_list_bulleted_white_24dp else R.drawable.ic_apps_white_24dp),
                stringResource(if (grid) R.string.library_list else R.string.library_grid),
                tint = theme.textSecondary
              )
            }
          }
          if (page.songs.isEmpty() && page.filter.active) {
            if (page.filter == LibraryFilter(recent = true)) {
              Text(
                stringResource(R.string.library_recent_empty), Modifier.padding(horizontal = 16.dp),
                color = theme.textSecondary, fontSize = theme.captionSize
              )
            }
            TextButton(onClick = { onFilter(LibraryFilter()) }, modifier = Modifier.padding(start = 8.dp)) {
              Text(stringResource(R.string.library_clear), color = theme.highlight)
            }
          }
        }
      }
      itemsIndexed(page.songs, key = { _, song -> song.id }) { index, song ->
        songItem(index, song)
      }
    }
  }
}

@Composable
private fun Filters(filter: LibraryFilter, onFilter: (LibraryFilter) -> Unit) {
  BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
    val icons = maxWidth >= 284.dp * LocalDensity.current.fontScale
    Row(
      Modifier.fillMaxWidth().padding(vertical = 5.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      FilterButton(Modifier.weight(0.7f), R.string.library_all, !filter.active) {
        onFilter(LibraryFilter())
      }
      FilterButton(
        Modifier.weight(1.2f), R.string.library_recent, filter.recent,
        if (icons) R.drawable.ic_library_sync else null
      ) { onFilter(filter.copy(recent = !filter.recent)) }
      FilterButton(
        Modifier.weight(1.05f), R.string.library_favorites, filter.favorites,
        if (icons) R.drawable.ic_favorite_24dp else null
      ) { onFilter(filter.copy(favorites = !filter.favorites)) }
    }
  }
}

@Composable
private fun FilterButton(
  modifier: Modifier,
  label: Int,
  selected: Boolean,
  icon: Int? = null,
  onClick: () -> Unit
) {
  val theme = LocalTheme.current
  val ink = if (selected) theme.onAccent else theme.textPrimary
  Row(
    modifier.clip(theme.controlShape)
      .background(if (selected) theme.accent else theme.surface)
      .border(1.dp, if (selected && theme.isClassic) theme.highlight else theme.outline, theme.controlShape)
      .selectable(selected = selected, onClick = onClick)
      .heightIn(min = 40.dp).padding(horizontal = 4.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
  ) {
    if (icon != null) Icon(painterResource(icon), null, Modifier.size(16.dp), tint = ink)
    Text(
      stringResource(label), fontSize = theme.captionSize, color = ink, textAlign = TextAlign.Center,
      fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
    )
  }
}
