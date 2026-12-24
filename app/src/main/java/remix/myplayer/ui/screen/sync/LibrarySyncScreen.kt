package remix.myplayer.ui.screen.sync

import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import remix.myplayer.R
import remix.myplayer.data.model.audio.PlayEventSource
import remix.myplayer.data.model.audio.Song
import remix.myplayer.service.Command
import remix.myplayer.service.MusicService
import remix.myplayer.sync.SyncController
import remix.myplayer.sync.SyncMode
import remix.myplayer.sync.SyncUi
import remix.myplayer.sync.SyncViewModel
import remix.myplayer.sync.message
import remix.myplayer.sync.musicPermission
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.widget.common.CommonAppBar
import remix.myplayer.util.MusicUtil
import remix.myplayer.util.Util

internal enum class Sheet { DETAILS, ADDITIONS, RESTORE }

// Only a tap on an indexed track initiates playback. Importing it never starts the player.
internal fun playAdditionIntent(song: Song) = MusicUtil.makeCmdIntent(Command.PLAY_TEMP)
  .putExtra(MusicService.EXTRA_PLAY_EVENT_SOURCE, PlayEventSource.LIBRARY_CLICK.value)
  .putExtra(MusicService.EXTRA_SONG, song)

@Composable
internal fun syncEntryState(automatic: Boolean, ui: SyncUi, enter: (Boolean) -> Unit): SyncUi {
  // NavHost resumes this entry after the outgoing library finishes its transition.
  // An already running job consumes the tap, even if cancelled before that point.
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  var entered by rememberSaveable { mutableStateOf(ui.busy) }
  LaunchedEffect(lifecycle, automatic, ui.busy) {
    when {
      ui.busy -> entered = true
      automatic && !entered -> lifecycle.withResumed {
        entered = true
        enter(true)
      }
      !entered || !ui.loaded -> {
        entered = true
        enter(false)
      }
    }
  }
  // Never offer a previous preview's confirmation while waiting to check again.
  return if (automatic && !entered && !ui.busy) SyncUi() else ui
}

@Composable
internal fun LibrarySyncScreen(automatic: Boolean) {
  val controller = hiltViewModel<SyncViewModel>().sync
  val state by controller.ui.collectAsStateWithLifecycle()
  val ui = syncEntryState(automatic, state, controller::enter)
  val theme = LocalTheme.current
  Scaffold(
    topBar = { CommonAppBar(title = stringResource(R.string.sync_library), actions = emptyList()) },
    containerColor = if (theme.isClassic && theme.isLight) Color(0xFFF3F5F6) else theme.mainBackground
  ) { padding ->
    SyncContent(ui, controller, Modifier.padding(padding))
  }
}

@Composable
private fun SyncContent(ui: SyncUi, controller: SyncController, modifier: Modifier) {
  val context = LocalContext.current
  val scroll = rememberScrollState()
  var sheet by remember { mutableStateOf<Sheet?>(null) }
  var confirm by remember { mutableStateOf<Confirm?>(null) }
  var transferOnGrant by rememberSaveable { mutableStateOf(false) }
  val media = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) controller.check(transferOnGrant) else controller.fail("media_permission")
  }
  fun check(automatic: Boolean) {
    if (ContextCompat.checkSelfPermission(context, musicPermission) == PackageManager.PERMISSION_GRANTED) {
      controller.check(automatic)
    } else {
      transferOnGrant = automatic
      media.launch(musicPermission)
    }
  }
  val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
    if (uri != null) controller.chooseFolder(uri)
  }
  fun folder() {
    val initial = if (Build.VERSION.SDK_INT >= 26) {
      ui.connection.tree?.let(Uri::parse)
        ?: DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Music")
    } else null
    pick.launch(initial)
  }

  LaunchedEffect(ui.busy, ui.error, ui.verify, ui.connection) { scroll.scrollTo(0) }
  Column(
    modifier = modifier.fillMaxWidth().imePadding().verticalScroll(scroll).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    if (!ui.loaded || ui.busy) {
      RunningPanel(ui, controller::cancel)
      return@Column
    }
    if (ui.error != null) {
      Panel(accent = true) {
        Text(stringResource(messageFor(ui.error)), color = if (ui.error == "cancelled")
          MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
        when (ui.error) {
          "batch_changed" -> PrimaryAction(R.string.sync_batch_cancel) { confirm = Confirm.BATCH }
          "media_permission" -> PrimaryAction(R.string.sync_grant) { check(false) }
          "permission_denied", "invalid_tree", "blocked_path", "directory_error" ->
            PrimaryAction(R.string.sync_folder_pick) { folder() }
          "pair_lost", "certificate_mismatch", "library_changed" ->
            PrimaryAction(R.string.sync_disconnect) { confirm = Confirm.DISCONNECT }
        }
      }
    }

    val history = ui.history
    if (ui.ready && history.interrupted) {
      Panel(accent = true) {
        Heading(if (history.initialized) R.string.sync_interrupted else R.string.sync_first_interrupted)
        history.checkpoint?.let { counts ->
          Text(stringResource(R.string.sync_interrupted_phase, stringResource(counts.phase.message())))
          Hint(stringResource(R.string.sync_file_progress, stringResource(R.string.sync_to_phone),
            counts.downloaded, counts.downloadsLeft))
          Hint(stringResource(R.string.sync_file_progress, stringResource(R.string.sync_to_pc),
            counts.uploaded, counts.uploadsLeft))
        }
        Hint(stringResource(R.string.sync_interrupted_hint))
      }
    }
    if (ui.ready && history.indexIssues.isNotEmpty()) {
      Panel {
        history.indexIssues.groupingBy { it.reason }.eachCount().forEach { (reason, count) ->
          val text = when (reason) {
            "removed" -> R.string.sync_index_removed
            "blocked_path" -> R.string.sync_index_blocked
            "unmatched_lyrics" -> R.string.sync_index_unpaired
            else -> R.string.sync_index_changed
          }
          Hint(stringResource(text, count))
        }
      }
    }
    val computer = ui.connection.computer
    when {
      computer == null -> PairingPanel(ui, controller)
      ui.preview != null -> {
        ComparisonPanel(ui, controller, receiveOnly = { confirm = Confirm.RECEIVE }, show = { sheet = it })
      }
      else -> {
        if (ui.result != null) {
          ResultPanel(ui, controller) { sheet = it }
        }

        if (ui.ready) {
          val action = ui.primaryAction
          Panel(accent = history.interrupted) {
            if (!history.interrupted && ui.result == null) {
              Heading(if (ui.daily) R.string.sync_daily else R.string.sync_ready)
              Hint(stringResource(if (ui.daily) R.string.sync_daily_hint else R.string.sync_ready_hint))
            }
            PrimaryAction(action.label) { check(action.transfers) }
            if (action.transfers) OutlinedButton(onClick = { check(false) }, modifier = Modifier.fillMaxWidth()) {
              Text(stringResource(R.string.sync_check_only))
            }
            if (ui.result == null && ui.songs.isNotEmpty()) {
              // Indexing can complete after the activity or process that performed the sync is gone.
              TextButton(onClick = { sheet = Sheet.ADDITIONS }) { Text(stringResource(R.string.sync_additions)) }
            }
            if (ui.result == null && history.pendingCount > 0) {
              Hint(stringResource(R.string.sync_waiting, history.pendingCount))
              TextButton(onClick = controller::refreshIndex) { Text(stringResource(R.string.sync_refresh)) }
            }
          }
        }
        Panel {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.sync_primary), Modifier.weight(1f))
            Hint(stringResource(R.string.sync_connected), Modifier.padding(start = 8.dp))
          }
          Hint(computer.endpoint.host)
          Hint(computer.endpoint.address + ":" + computer.endpoint.port + " · " +
            stringResource(R.string.sync_device, ui.deviceCode.orEmpty()))
          HorizontalDivider()
          Text(stringResource(R.string.sync_folder))
          val tree = ui.connection.tree
          if (tree == null) {
            Hint(stringResource(R.string.sync_folder_guide))
            PrimaryAction(R.string.sync_folder_pick) { folder() }
          } else {
            Text(folderName(tree), maxLines = 2, overflow = TextOverflow.Ellipsis,
              color = MaterialTheme.colorScheme.primary)
          }
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (tree != null) TextButton(onClick = { confirm = Confirm.FOLDER }) {
              Text(stringResource(R.string.sync_folder_switch))
            }
            TextButton(onClick = { confirm = Confirm.DISCONNECT }) {
              Text(stringResource(R.string.sync_disconnect))
            }
          }
        }
      }
    }
  }

  val plan = ui.preview?.plan ?: ui.result?.plan
  when (sheet) {
    Sheet.DETAILS -> if (plan != null) DetailSheet(plan, ui.preview != null, controller::selectVersions) {
      sheet = null
    }
    Sheet.ADDITIONS -> AddedSheet(ui, close = { sheet = null }) { song ->
      sheet = null
      Util.sendLocalBroadcast(playAdditionIntent(song))
    }
    Sheet.RESTORE -> if (plan != null && ui.preview != null) {
      RestoreSheet(plan, close = { sheet = null }) {
        sheet = null
        controller.confirm(SyncMode.RESTORE, it)
      }
    }
    null -> Unit
  }
  confirm?.let { question ->
    AlertDialog(
      onDismissRequest = { confirm = null },
      title = { Text(stringResource(question.title)) },
      text = { Text(stringResource(question.description)) },
      confirmButton = {
        TextButton(onClick = {
          confirm = null
          when (question) {
            Confirm.RECEIVE -> controller.confirm(SyncMode.RECEIVE)
            Confirm.DISCONNECT -> controller.disconnect()
            Confirm.FOLDER -> folder()
            Confirm.BATCH -> controller.endBatch()
          }
        }) { Text(stringResource(question.title)) }
      },
      dismissButton = {
        TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.sync_cancel)) }
      }
    )
  }
}

private enum class Confirm(val title: Int, val description: Int) {
  RECEIVE(R.string.sync_receive, R.string.sync_receive_body),
  DISCONNECT(R.string.sync_disconnect, R.string.sync_disconnect_body),
  FOLDER(R.string.sync_folder_switch, R.string.sync_folder_notice),
  BATCH(R.string.sync_batch_cancel, R.string.sync_error_batch)
}
