package remix.myplayer.sync

import remix.myplayer.R
import remix.myplayer.data.model.audio.Song

internal enum class SyncAction(val label: Int, val transfers: Boolean = false) {
  CHECK(R.string.sync_check_first), RETRY(R.string.sync_retry), DOWNLOAD(R.string.sync_go, true)
}

internal data class SyncUi(
  val loaded: Boolean = false,
  val connection: SyncConnection = SyncConnection(),
  val history: SyncHistory = SyncHistory(),
  val nearby: List<NearbyComputer> = emptyList(),
  val searched: Boolean = false,
  val verify: Endpoint? = null,
  val preview: Inspection? = null,
  val result: SyncResult? = null,
  val songs: List<Song> = emptyList(),
  val progress: SyncProgress? = null,
  val error: String? = null,
  val foreground: Boolean = false
) {
  val busy get() = progress != null
  val ready get() = connection.computer != null && connection.tree != null
  val daily get() = ready && history.initialized
  val primaryAction get() = when {
    history.interrupted -> SyncAction.RETRY
    daily -> SyncAction.DOWNLOAD
    else -> SyncAction.CHECK
  }
  val deviceCode get() = connection.computer?.deviceId?.take(8)

  // A preview left behind in Settings cannot stand in for a new tap on the Songs tab.
  fun shouldStart(automatic: Boolean) = automatic && !busy && (!loaded || ready)
}

internal val SyncProgress.fraction: Float?
  get() {
    if (total <= 0 || current < 1 || size <= 0) return null
    val part = (bytes.toDouble() / size).coerceIn(0.0, 1.0)
    return ((current - 1 + part) / total).coerceIn(0.0, 1.0).toFloat()
  }
