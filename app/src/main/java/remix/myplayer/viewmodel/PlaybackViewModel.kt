package remix.myplayer.viewmodel

import android.content.Context
import android.content.Intent
import android.graphics.Color
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.palette.graphics.Palette.Swatch
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import remix.myplayer.R
import remix.myplayer.data.model.audio.Song
import remix.myplayer.repo.PlayQueueRepository
import remix.myplayer.service.Command
import remix.myplayer.service.MusicEventCallback
import remix.myplayer.service.MusicService
import remix.myplayer.service.MusicServiceRemote
import remix.myplayer.service.playback.MusicStateSource
import remix.myplayer.service.playback.PlaybackUiState
import remix.myplayer.ui.nav.MessageNotifier
import remix.myplayer.util.Util
import timber.log.Timber

@HiltViewModel
class PlaybackViewModel @Inject constructor(
  private val savedStateHandle: SavedStateHandle,
  @param:ApplicationContext private val context: Context,
  private val playQueueRepository: PlayQueueRepository,
) : ViewModel(), MusicEventCallback {

  val playbackUiState: StateFlow<PlaybackUiState> =
    MusicStateSource.playbackUiState
      .debounce(200)
      .distinctUntilChanged()
      .stateIn(viewModelScope, SharingStarted.Eagerly, MusicStateSource.playbackUiState.value)

  // 播放队列
  private val _playQueueSongs = MutableStateFlow<List<Song>>(emptyList())
  val playQueueSongs: StateFlow<List<Song>> = _playQueueSongs.asStateFlow()

  init {
    viewModelScope.launch {
      playQueueRepository.getAllSongs().collect {
        _playQueueSongs.value = it
      }
    }
  }

  fun setProgress(progress: Long) {
    Util.sendLocalBroadcast(
      Intent(MusicService.ACTION_CMD)
        .putExtra(MusicService.EXTRA_COMMAND, Command.SEEK_TO)
        .putExtra(MusicService.EXTRA_PROGRESS, progress)
    )
  }

  internal val seekPreview = SeekPreview(viewModelScope)
  val seekBarUiState = seekPreview.state

  fun removeFromQueue(id: Long) {
    MusicServiceRemote.removeFromQueue(listOf(id))
  }

  fun insertToQueue(queue: List<Song>) = viewModelScope.launch {
    MusicServiceRemote.insertToQueue(queue)
    MessageNotifier.show(R.string.add_song_playqueue_success, queue.size)
  }

  private var continuousSeekJob: Job? = null

  fun startContinuousSeek(forward: Boolean) {
    stopContinuousSeek()
    val initialPosition = MusicStateSource.currentProgressState.position
    val duration = MusicStateSource.currentProgressState.duration

    continuousSeekJob = viewModelScope.launch {
      var currentTarget = initialPosition.coerceAtLeast(0L)
      var counter = 0
      while (isActive) {
        delay(CONTINUOUS_SEEK_INTERVAL_MS)

        val multiplier = (counter / CONTINUOUS_SEEK_ACCELERATION_TICKS) + 1L
        val delta = CONTINUOUS_SEEK_STEP_MS * multiplier
        val maxPosition = if (duration > 0L) duration else Long.MAX_VALUE
        val target = if (forward) {
          currentTarget + delta
        } else {
          currentTarget - delta
        }.coerceAtLeast(0L).coerceAtMost(maxPosition)

        setProgress(target)
        seekPreview.hold(target)
        currentTarget = target

        if (target == 0L || (duration > 0L && target == duration)) {
          stopContinuousSeek()
          break
        }
        counter += 1
      }
    }
  }

  fun stopContinuousSeek() {
    if (continuousSeekJob != null) {
      seekPreview.clear()
      continuousSeekJob?.cancel()
      continuousSeekJob = null
    }
  }

  internal val artwork = ArtworkSwatches(viewModelScope, { MusicStateSource.currentPlaybackUiState.song })
  val swatch = artwork.swatch

  override fun onServiceConnected(service: MusicService) {
    Timber.v("onServiceConnected")
  }

  override fun onServiceDisConnected() {
    Timber.v("onServiceDisConnected")
  }

  override fun onMediaStoreChanged() {
    Timber.v("onMediaStoreChanged")
  }

  override fun onPermissionChanged(has: Boolean) {
    Timber.v("onPermissionChanged: $has")
  }

  override fun onPlayListChanged(name: String) {
  }

  override fun onTagChanged(oldSong: Song?, newSong: Song) {
  }

  companion object {
    private const val CONTINUOUS_SEEK_STEP_MS = 5_000L
    private const val CONTINUOUS_SEEK_INTERVAL_MS = 500L
    private const val CONTINUOUS_SEEK_ACCELERATION_TICKS = 2

    val defaultSwatch = Swatch(Color.GRAY, 100)
  }
}

data class SeekBarUiState(
  val uiProgress: Long? = null,
  val interacting: Boolean = false,
)

/** The 400 ms release window belongs to playback, not to the currently visible seekbar. */
internal class SeekPreview(private val scope: CoroutineScope) {
  private val current = MutableStateFlow(SeekBarUiState())
  val state = current.asStateFlow()
  private var pendingClear: Job? = null
  private var dragging = false

  fun drag(position: Long) = update(position, fromSlider = true)
  fun hold(position: Long) = update(position, fromSlider = false)

  private fun update(position: Long, fromSlider: Boolean) {
    pendingClear?.cancel()
    pendingClear = null
    dragging = fromSlider
    current.value = SeekBarUiState(position, true)
  }

  fun release(commit: (Long) -> Unit) {
    if (!dragging) return
    val position = current.value.uiProgress ?: return
    dragging = false
    pendingClear = scope.launch {
      delay(400)
      current.value = SeekBarUiState()
      pendingClear = null
    }
    commit(position)
  }

  // Ignore a disposed slider if the preview belongs to a released seek or a long press.
  fun cancelDrag() {
    if (dragging) clear()
  }

  fun clear() {
    pendingClear?.cancel()
    pendingClear = null
    dragging = false
    current.value = SeekBarUiState()
  }
}
