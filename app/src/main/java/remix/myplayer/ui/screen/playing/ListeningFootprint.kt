package remix.myplayer.ui.screen.playing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import remix.myplayer.R
import remix.myplayer.data.db.room.dao.ListeningYear
import remix.myplayer.data.model.audio.Folder
import remix.myplayer.data.model.audio.Song
import remix.myplayer.ui.nav.DetailScreenRoute
import remix.myplayer.ui.nav.LocalNavController
import remix.myplayer.ui.nav.annualReportRoute
import remix.myplayer.ui.nav.navigateFromPlayer
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.SheetStatusBar
import remix.myplayer.util.yearDirectory
import remix.myplayer.viewmodel.libraryViewModel
import remix.myplayer.viewmodel.settingViewModel

@Composable
internal fun ListeningFootprint(
  song: Song,
  dismiss: () -> Unit
) {
  val nav = LocalNavController.current
  val folders by libraryViewModel.folders.collectAsStateWithLifecycle()
  val events = settingViewModel.playEventRepository
  FootprintSheet(dismiss) {
    FootprintContent(song, folders, events::listeningFootprint,
      onFolder = { folder ->
        dismiss()
        nav.navigateFromPlayer { navigate(DetailScreenRoute(folder = folder)) }
      },
      onYear = { year ->
        dismiss()
        nav.navigateFromPlayer { navigate(annualReportRoute(year)) }
      }
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FootprintSheet(dismiss: () -> Unit, content: @Composable () -> Unit) {
  val theme = LocalTheme.current
  ModalBottomSheet(
    onDismissRequest = dismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = theme.surface,
    contentColor = theme.textPrimary
  ) {
    SheetStatusBar()
    content()
  }
}

@Composable
internal fun FootprintContent(
  song: Song,
  folders: List<Folder>,
  load: suspend (Song) -> List<ListeningYear>,
  onFolder: (Folder) -> Unit,
  onYear: (Int) -> Unit
) = if (!song.valid()) {
  Text(stringResource(R.string.footprint_error), Modifier.padding(20.dp), color = LocalTheme.current.textSecondary)
} else key(song, song.data, song.title, song.artist, song.album) {
  val theme = LocalTheme.current
  val local = song.data.takeIf { song.isLocal() && it.startsWith('/') }
  // A nested EP opens its actual parent. The year tag can be several levels higher.
  val path = local?.substringBeforeLast('/', "")?.takeIf(String::isNotBlank)
  val folder = folders.firstOrNull { it.path == path }
  val tag = local?.let(::yearDirectory)
  val history by produceState<Result<List<ListeningYear>>?>(initialValue = null) {
    value = try {
      Result.success(load(song))
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      Result.failure(failure)
    }
  }

  Column(
    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    Text(stringResource(R.string.footprint_title), color = theme.textPrimary, fontSize = theme.titleSize,
      fontFamily = theme.headingFont, fontWeight = FontWeight.Bold)
    val detail = listOf(song.title, song.artist).filter { it.isNotBlank() && !it.contains("://") }
    Text(detail.joinToString(" · ").ifBlank { stringResource(R.string.unknown_song) },
      color = theme.textSecondary, fontSize = theme.bodySize, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(stringResource(R.string.footprint_folder), color = theme.textPrimary,
        fontWeight = FontWeight.SemiBold, fontSize = theme.bodySize)
      if (tag != null) {
        Text(tag.name, Modifier.background(theme.selection, theme.controlShape)
          .padding(horizontal = 9.dp, vertical = 4.dp), color = theme.highlight,
          fontSize = theme.captionSize, maxLines = 2, overflow = TextOverflow.Ellipsis)
      }
    }
    if (folder == null) {
      Text(stringResource(if (song.isRemote()) R.string.footprint_remote else R.string.footprint_folder_missing),
        color = theme.textSecondary, fontSize = theme.bodySize)
      if (path != null) Text(path, color = theme.textSecondary, fontSize = theme.captionSize)
    } else {
      Row(
        Modifier.fillMaxWidth().clip(theme.cardShape).background(theme.selection)
          .clickable(role = Role.Button, onClickLabel = stringResource(R.string.footprint_open_folder)) {
            onFolder(folder)
          }.heightIn(min = 60.dp).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        Icon(painterResource(R.drawable.ic_folder_24dp), null, tint = theme.highlight)
        Column(Modifier.weight(1f)) {
          Text(folder.name ?: folder.path.substringAfterLast('/'), color = theme.textPrimary,
            fontWeight = FontWeight.SemiBold, fontSize = theme.bodySize)
          Text(folder.path, color = theme.textSecondary, fontSize = theme.captionSize)
        }
        NextIcon()
      }
    }
    Text(stringResource(R.string.footprint_years), Modifier.padding(top = 6.dp), color = theme.textPrimary,
      fontWeight = FontWeight.SemiBold, fontSize = theme.bodySize)
    val result = history
    when {
      result == null -> Text(stringResource(R.string.loading), color = theme.textSecondary)
      result.isFailure -> Text(stringResource(R.string.footprint_error), color = theme.textSecondary)
      result.getOrThrow().isEmpty() -> Text(stringResource(R.string.footprint_empty), color = theme.textSecondary)
      else -> result.getOrThrow().forEach { entry -> YearRow(entry) { onYear(entry.year) } }
    }
  }
}

@Composable
private fun YearRow(entry: ListeningYear, onClick: () -> Unit) {
  val theme = LocalTheme.current
  Row(
    Modifier.fillMaxWidth().clip(theme.cardShape).border(1.dp, theme.outline, theme.cardShape)
      .clickable(role = Role.Button, onClickLabel = stringResource(R.string.footprint_open_year, entry.year),
        onClick = onClick).padding(12.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(entry.year.toString(), fontFamily = theme.headingFont, fontWeight = FontWeight.Bold,
          fontSize = theme.titleSize, color = theme.textPrimary)
        Text(entry.place?.let { stringResource(R.string.footprint_rank, it) }
          ?: stringResource(R.string.footprint_unranked), fontSize = theme.bodySize,
          color = if (entry.place == null) theme.textSecondary else theme.highlight,
          fontWeight = FontWeight.Medium)
      }
      Text(stringResource(R.string.footprint_plays, entry.plays, entry.validPlays),
        color = theme.textSecondary, fontSize = theme.captionSize)
    }
    NextIcon()
  }
}

@Composable
private fun NextIcon() {
  Icon(painterResource(R.drawable.ic_navigate_next_white_24dp), null, Modifier.size(20.dp),
    tint = LocalTheme.current.highlight)
}
