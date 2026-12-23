package remix.myplayer.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import remix.myplayer.R
import remix.myplayer.ui.activity.ComposeActivity

internal const val OPEN_LIBRARY_SYNC = "remix.myplayer.sync.OPEN"

/** Only alive during an operation requested in the foreground. Never schedules or restarts a sync. */
@AndroidEntryPoint
internal class LibrarySyncService : Service() {
  @Inject lateinit var controller: SyncController
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var updates: Job? = null
  private val manager get() = getSystemService(NOTIFICATION_SERVICE) as NotificationManager

  override fun onBind(intent: Intent?) = null

  private fun notification(progress: SyncProgress?): Notification {
    val stop = Intent(this, LibrarySyncService::class.java).setAction(CANCEL)
    val open = Intent(this, ComposeActivity::class.java)
      .setAction(OPEN_LIBRARY_SYNC).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    return NotificationCompat.Builder(this, CHANNEL)
      .setSmallIcon(R.drawable.ic_library_sync)
      .setContentTitle(getString(R.string.sync_library))
      .setContentText(getString((progress?.phase ?: SyncPhase.CONNECT).message()))
      .setContentIntent(PendingIntent.getActivity(this, ID, open, flags))
      .setOnlyAlertOnce(true)
      .setOngoing(true)
      .setSilent(true)
      .setProgress(100, ((progress?.fraction ?: 0f) * 100).toInt(), progress?.fraction == null)
      .addAction(0, getString(R.string.sync_stop), PendingIntent.getService(this, ID, stop, flags))
      .build()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == CANCEL) {
      controller.cancel()
      stopSelf(startId)
      return START_NOT_STICKY
    }
    if (Build.VERSION.SDK_INT >= 26) {
      manager.createNotificationChannel(
        NotificationChannel(CHANNEL, getString(R.string.sync_library), NotificationManager.IMPORTANCE_LOW)
      )
    }
    val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
    ServiceCompat.startForeground(this, ID, notification(controller.ui.value.progress), type)
    updates?.cancel()
    updates = scope.launch {
      controller.ui.map { state ->
        state.progress?.takeIf { state.foreground }?.let { p ->
          // Avoid posting a notification for each network buffer.
          p.phase to (p.fraction?.let { (it * 100).toInt() })
        }
      }.distinctUntilChanged().collect { current ->
        if (current == null) stopSelf(startId)
        else manager.notify(ID, notification(controller.ui.value.progress))
      }
    }
    return START_NOT_STICKY
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    controller.cancel()
    stopSelf()
  }

  override fun onDestroy() {
    scope.cancel()
    super.onDestroy()
  }

  private companion object {
    const val CHANNEL = "library-sync"
    const val CANCEL = "remix.myplayer.sync.CANCEL"
    const val ID = 16354
  }
}

internal fun SyncPhase.message() = when (this) {
  SyncPhase.CONNECT -> R.string.sync_connecting
  SyncPhase.PHONE -> R.string.sync_reading_phone
  SyncPhase.COMPUTER -> R.string.sync_reading_pc
  SyncPhase.DOWNLOAD -> R.string.sync_downloading
  SyncPhase.UPLOAD -> R.string.sync_uploading
  SyncPhase.INDEX -> R.string.sync_indexing
  SyncPhase.VERIFY -> R.string.sync_verifying
}
