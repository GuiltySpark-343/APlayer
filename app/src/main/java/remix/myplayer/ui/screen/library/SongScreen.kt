package remix.myplayer.ui.screen.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.SharedFlow
import remix.myplayer.service.Command
import remix.myplayer.service.MusicService
import remix.myplayer.service.MusicServiceRemote.setPlayQueue
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.widget.library.GlideCover
import remix.myplayer.ui.widget.library.list.GridItem
import remix.myplayer.ui.widget.library.list.ListSong
import remix.myplayer.util.MusicUtil
import remix.myplayer.viewmodel.MultiSelectState
import remix.myplayer.viewmodel.libraryViewModel
import remix.myplayer.viewmodel.mainViewModel
import remix.myplayer.viewmodel.playbackViewModel

@Composable
fun SongScreen(scrollToCurrentEvent: SharedFlow<Unit>? = null) {
  val libraryVM = libraryViewModel
  val browser = libraryVM.browser
  val mainVM = mainViewModel
  val playbackState by playbackViewModel.playbackUiState.collectAsStateWithLifecycle()
  val multiSelect by mainVM.multiSelectState.collectAsStateWithLifecycle()
  val page = libraryVM.songPage.collectAsStateWithLifecycle().value
  val grid by browser.grid.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val selecting = multiSelect.where == MultiSelectState.Where.Song
  val selectedIds = remember(multiSelect) { multiSelect.selectedModels(MultiSelectState.Where.Song) }

  // A sync or a favorite change can remove songs while a selection is open.
  LaunchedEffect(page.songs, selecting) {
    if (selecting) {
      val retained = page.songs.filter { it.getKey() in selectedIds }
      if (retained.isEmpty()) mainVM.closeMultiSelect()
      else if (retained.size != selectedIds.size) mainVM.updateMultiSelectModelsAll(retained)
    }
  }

  SongCollection(
    page, grid, playbackState.song.id, scrollToCurrentEvent,
    onFilter = {
      if (selecting && it != page.filter) mainVM.closeMultiSelect()
      browser.select(it)
    },
    onPin = browser::togglePin,
    onGrid = browser::setGrid,
    cover = { song, modifier ->
      val skin = LocalTheme.current.skin
      GlideCover(modifier, song, circle = skin == Skin.MIST || skin == Skin.RECORD)
    }
  ) { position, song ->
    val selected = song.getKey() in selectedIds
    val playing = playbackState.song.id == song.id
    val popupEnabled = !multiSelect.isShowInLibrary()
    val click = {
      if (selecting) {
        mainVM.updateMultiSelectModel(song)
      } else {
        setPlayQueue(
          page.songs, MusicUtil.makeCmdIntent(Command.PLAY_AT)
            .putExtra(MusicService.EXTRA_POSITION, position)
        )
      }
    }
    val longClick = { mainVM.showMultiSelect(context, MultiSelectState.Where.Song, song) }
    if (grid) {
      GridItem(
        song, song.showName, song.artist, selected, popupEnabled,
        playing = playing, onClick = click, onLongClick = longClick
      )
    } else {
      ListSong(
        song = song, modelParent = song, selected = selected, playing = playing,
        popupEnabled = popupEnabled, onClickSong = click, onLongClickSong = longClick
      )
    }
  }
}
