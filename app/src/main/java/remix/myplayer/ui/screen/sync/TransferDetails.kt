@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package remix.myplayer.ui.screen.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import remix.myplayer.R
import remix.myplayer.data.model.audio.Song
import remix.myplayer.sync.Note
import remix.myplayer.sync.SyncFile
import remix.myplayer.sync.SyncPlan
import remix.myplayer.sync.SyncUi
import remix.myplayer.sync.Transfer
import remix.myplayer.ui.theme.SheetStatusBar

@Composable
private fun SheetFrame(
  title: Int,
  close: () -> Unit,
  footer: @Composable () -> Unit = {},
  content: LazyListScope.() -> Unit
) {
  ModalBottomSheet(
    onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = MaterialTheme.colorScheme.surface
  ) {
    SheetStatusBar()
    Column(Modifier.fillMaxHeight(0.85f).padding(horizontal = 20.dp)) {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Heading(title) }
        TextButton(onClick = close) { Text(stringResource(R.string.sync_close)) }
      }
      HorizontalDivider()
      LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), content = content)
      footer()
    }
  }
}

@Composable
private fun Label(res: Int) {
  Text(stringResource(res), modifier = Modifier.padding(top = 18.dp, bottom = 6.dp),
    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
}

private fun LazyListScope.transfers(title: Int, files: List<Transfer>) {
  if (files.isEmpty()) return
  item { Label(title) }
  val folders = files.groupBy { it.path.substringBeforeLast('/', "") }.toSortedMap()
  folders.forEach { (directory, batch) ->
    item {
      Text(directory.ifBlank { stringResource(R.string.sync_root) },
        fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
    }
    items(batch.sortedBy { it.path }) { transfer ->
      Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(transfer.path.substringAfterLast('/'), modifier = Modifier.weight(1f), fontSize = 14.sp)
        Hint(bytes(transfer.file.size))
      }
    }
  }
}

private fun LazyListScope.notes(title: Int, notes: List<Note>) {
  if (notes.isEmpty()) return
  item { Label(title) }
  items(notes) { note ->
    Column(Modifier.padding(vertical = 8.dp)) {
      Text(note.path, fontSize = 15.sp)
      val label = when (note.reason) {
        "target_conflict" -> R.string.sync_note_conflict
        "deferred" -> R.string.sync_note_deferred
        "blocked_path" -> R.string.sync_note_hidden
        "invalid_audio", "invalid_lyrics", "unsupported_audio" -> R.string.sync_note_unsupported
        "directory_error", "read_error" -> R.string.sync_note_read
        else -> messageFor(note.reason)
      }
      Hint(stringResource(label))
    }
  }
}

@Composable
private fun Variant(label: Int, song: SyncFile) {
  Text(stringResource(label) + " · " + song.relativePath, fontWeight = FontWeight.Medium)
  val duration = song.durationMs?.let { seconds ->
    "%d:%02d".format(seconds / 60000, seconds / 1000 % 60)
  }
  Hint(listOfNotNull(song.artist, song.format.uppercase(), duration, bytes(song.size)).joinToString("  ·  "))
}

@Composable
internal fun DetailSheet(plan: SyncPlan, canChoose: Boolean, choose: (Set<String>) -> Unit, close: () -> Unit) {
  SheetFrame(R.string.sync_details, close) {
    if (plan.versions.isNotEmpty()) {
      item {
        Label(R.string.sync_versions)
        Hint(stringResource(R.string.sync_version_tip))
      }
      items(plan.versions, key = { it.key }) { pair ->
        val checked = pair.key in plan.chosen
        Column(
          Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
          Variant(R.string.sync_pc, pair.computer)
          Variant(R.string.sync_phone, pair.phone)
          if (canChoose) {
            val toggle = { choose(if (checked) plan.chosen - pair.key else plan.chosen + pair.key) }
            Row(Modifier.fillMaxWidth().clickable(onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
              Checkbox(checked, onCheckedChange = { toggle() })
              Text(stringResource(R.string.sync_both))
            }
          }
          HorizontalDivider()
        }
      }
    }
    transfers(R.string.sync_to_phone, plan.downloads)
    if (plan.initial) transfers(R.string.sync_to_pc, plan.uploads)
    else transfers(R.string.sync_phone_only, plan.onlyOnPhone.map { Transfer(it, it.relativePath) })
    notes(R.string.sync_review, plan.review.filterNot { note ->
      note.reason == "different_version" && plan.versions.any {
        note.path == it.computer.relativePath || note.path == it.phone.relativePath
      }
    })
    notes(R.string.sync_skipped, plan.skipped)
    if (plan.versions.isEmpty() && plan.downloads.isEmpty() && plan.uploads.isEmpty() && plan.review.isEmpty() &&
      plan.skipped.isEmpty() && (plan.initial || plan.onlyOnPhone.isEmpty())) {
      item { Label(R.string.sync_empty) }
    }
  }
}

@Composable
internal fun RestoreSheet(plan: SyncPlan, close: () -> Unit, restore: (Set<String>) -> Unit) {
  var ids by remember(plan) { mutableStateOf(emptySet<String>()) }
  val songs = plan.restore.filter { it.audio }.map { it.file.id }.toSet()
  SheetFrame(R.string.sync_restore, close, footer = {
    PrimaryAction(R.string.sync_restore_selected, ids.isNotEmpty()) { restore(ids) }
  }) {
    item { Hint(stringResource(R.string.sync_restore_tip), Modifier.padding(vertical = 12.dp)) }
    items(plan.restore.filter { it.file.audioId !in songs }) { item ->
      val fileId = item.file.id
      val checked = fileId in ids
      val toggle = { ids = if (checked) ids - fileId else ids + fileId }
      Row(Modifier.fillMaxWidth().clickable(onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = { toggle() })
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
          Text(item.path, fontSize = 15.sp)
          val lyrics = plan.restore.firstOrNull { it.file.audioId == fileId }
          if (lyrics != null) Hint(lyrics.path)
          Hint(bytes(item.file.size + (lyrics?.file?.size ?: 0L)))
        }
      }
    }
  }
}

@Composable
internal fun AddedSheet(ui: SyncUi, close: () -> Unit, play: (Song) -> Unit) {
  val songs = ui.songs.associateBy { it.id }
  SheetFrame(R.string.sync_additions, close) {
    items((ui.result?.additions ?: ui.history.additions).filter { it.source.kind == "audio" }) { item ->
      val song = songs[item.local.mediaId]
      Column(
        Modifier.fillMaxWidth().clickable(enabled = song != null) { song?.let(play) }.padding(vertical = 12.dp)
      ) {
        Text(item.local.path, fontWeight = FontWeight.Medium)
        Hint(stringResource(if (song != null) R.string.sync_playable else R.string.sync_unavailable))
      }
      HorizontalDivider()
    }
  }
}
