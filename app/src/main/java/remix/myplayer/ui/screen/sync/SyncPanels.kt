package remix.myplayer.ui.screen.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import remix.myplayer.R
import remix.myplayer.sync.SyncController
import remix.myplayer.sync.SyncMode
import remix.myplayer.sync.SyncPhase
import remix.myplayer.sync.SyncPlan
import remix.myplayer.sync.SyncUi
import remix.myplayer.sync.Transfer
import remix.myplayer.sync.fraction
import remix.myplayer.sync.message

@Composable
internal fun RunningPanel(ui: SyncUi, cancel: () -> Unit) {
  val step = ui.progress
  Panel {
    DeviceMark()
    Heading((step?.phase ?: SyncPhase.CONNECT).message())
    if (step != null) {
      if (step.path.isNotBlank()) Text(step.path, maxLines = 2, overflow = TextOverflow.Ellipsis)
      if (step.total > 0) {
        Hint(stringResource(R.string.sync_progress, step.current, step.total))
      } else if (step.current > 0) Hint(stringResource(R.string.sync_read_items, step.current))
    }
    val progress = step?.fraction
    if (progress != null) {
      LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
      Hint(bytes(step.bytes) + " / " + bytes(step.size))
    } else LinearProgressIndicator(Modifier.fillMaxWidth())
    if (ui.loaded) {
      Hint(stringResource(R.string.sync_stop_help))
      OutlinedButton(onClick = cancel, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.sync_stop))
      }
    }
  }
}

@Composable
private fun Counts(plan: SyncPlan) {
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    listOf(
      R.string.sync_pc to plan.computerSongs, R.string.sync_common to plan.common,
      R.string.sync_phone to plan.phoneSongs
    ).forEach { (label, number) ->
      Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(number.toString(), fontSize = 26.sp, fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.primary)
        Hint(stringResource(label))
      }
    }
  }
}

@Composable
private fun Direction(title: Int, items: List<Transfer>, free: Long) {
  val songs = items.count { it.audio }
  val required = items.sumOf { it.file.size }
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(stringResource(title), fontWeight = FontWeight.SemiBold)
    Text(stringResource(R.string.sync_numbers, songs, items.size - songs))
    Hint(stringResource(R.string.sync_space, bytes(required), bytes(free)))
    if (items.isNotEmpty() && (free < required || free - required < 16L * 1024 * 1024)) {
      Text(stringResource(if (title == R.string.sync_to_pc) R.string.sync_error_space_pc
        else R.string.sync_error_space_phone), color = MaterialTheme.colorScheme.error)
    }
  }
}

@Composable
internal fun ComparisonPanel(
  ui: SyncUi, controller: SyncController, receiveOnly: () -> Unit, show: (Sheet) -> Unit
) {
  val preview = ui.preview ?: return
  val plan = preview.plan
  Panel {
    Heading(if (plan.initial) R.string.sync_preview else R.string.sync_changes)
    Hint(ui.connection.computer?.endpoint?.host.orEmpty() + "  ·  " + folderName(ui.connection.tree.orEmpty()))
    Counts(plan)
    HorizontalDivider()
    Direction(R.string.sync_to_phone, plan.downloads, preview.phone.freeBytes)
    if (plan.initial) {
      HorizontalDivider()
      Direction(R.string.sync_to_pc, plan.uploads, preview.status.freeBytes)
      val after = plan.computerSongs + plan.uploads.count { it.audio }
      if (plan.review.isEmpty() && plan.skipped.isEmpty() &&
        after == plan.phoneSongs + plan.downloads.count { it.audio }) {
        Hint(stringResource(R.string.sync_total, after))
      }
    } else if (plan.phoneOnly > 0) {
      Hint(stringResource(R.string.sync_phone_only) + " · " + stringResource(R.string.sync_song_count, plan.phoneOnly))
    }
    if (plan.computerDuplicates > 0 || plan.phoneDuplicates > 0) {
      Hint(stringResource(R.string.sync_duplicates, plan.computerDuplicates, plan.phoneDuplicates))
    }
    if (plan.review.isNotEmpty() || plan.skipped.isNotEmpty()) {
      Hint(stringResource(R.string.sync_issues, plan.review.size, plan.skipped.size))
    }
    OutlinedButton(onClick = { show(Sheet.DETAILS) }, modifier = Modifier.fillMaxWidth()) {
      Text(stringResource(R.string.sync_details))
    }
    if (!plan.initial && plan.restore.isNotEmpty()) {
      TextButton(onClick = { show(Sheet.RESTORE) }) {
        Text(stringResource(R.string.sync_restore_count, plan.restore.size))
      }
    }
  }

  Panel(accent = true) {
    if (plan.initial) {
      Hint(stringResource(R.string.sync_safe))
      if (plan.uploads.isNotEmpty() && !preview.status.receiveEnabled && preview.status.merge == null) {
        Text(stringResource(R.string.sync_allow, ui.deviceCode.orEmpty()), fontSize = 14.sp, lineHeight = 21.sp)
      }
      val title = if (plan.downloads.isEmpty() && plan.uploads.isEmpty()) R.string.sync_accept else R.string.sync_approve
      PrimaryAction(title) { controller.confirm(SyncMode.JOIN) }
      if (plan.uploads.isNotEmpty()) {
        OutlinedButton(onClick = receiveOnly, modifier = Modifier.fillMaxWidth()) {
          Text(stringResource(R.string.sync_receive))
        }
      }
    } else if (plan.downloads.isNotEmpty() || ui.history.interrupted) {
      PrimaryAction(R.string.sync_go) { controller.confirm(SyncMode.DAILY) }
    } else {
      Text(stringResource(R.string.sync_current))
    }
    TextButton(onClick = controller::leavePreview, modifier = Modifier.fillMaxWidth()) {
      Text(stringResource(if (plan.initial) R.string.sync_later else R.string.sync_close))
    }
  }
}

@Composable
internal fun ResultPanel(ui: SyncUi, controller: SyncController, show: (Sheet) -> Unit) {
  val result = ui.result ?: return
  val plan = result.plan
  val newSongs = result.additions.count { it.source.kind == "audio" }
  val waiting = result.waiting > 0
  val changes = result.downloads + result.uploads + result.lyrics
  val notes = plan.review.isNotEmpty() || plan.skipped.isNotEmpty()
  Panel(accent = true) {
    Heading(when {
      waiting -> R.string.sync_pending_title
      plan.downloads.isNotEmpty() -> R.string.sync_other_title
      notes || ui.history.indexIssues.isNotEmpty() -> R.string.sync_with_notes
      changes == 0 -> R.string.sync_current
      else -> R.string.sync_done
    })
    if (changes > 0) Text(stringResource(R.string.sync_result, result.downloads, result.uploads, result.lyrics))
    if (newSongs > 0) {
      Hint(stringResource(R.string.sync_available, ui.songs.size, newSongs))
      TextButton(onClick = { show(Sheet.ADDITIONS) }) { Text(stringResource(R.string.sync_additions)) }
    }
    if (waiting || newSongs > ui.songs.size) {
      Hint(if (waiting) stringResource(R.string.sync_waiting, result.waiting) else stringResource(R.string.sync_hidden))
      TextButton(onClick = controller::refreshIndex) { Text(stringResource(R.string.sync_refresh)) }
    }
    if (notes) Hint(stringResource(R.string.sync_issues, plan.review.size, plan.skipped.size))
    if (plan.restore.isNotEmpty()) Hint(stringResource(R.string.sync_restore_count, plan.restore.size))
    if (notes || plan.restore.isNotEmpty() || plan.phoneOnly > 0) {
      OutlinedButton(onClick = { controller.check(false) }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.sync_details))
      }
    }
  }
}
