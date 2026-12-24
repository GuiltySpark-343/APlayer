package remix.myplayer.ui.screen.sync

import android.provider.DocumentsContract
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import remix.myplayer.R
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.Skin

@Composable
internal fun Panel(accent: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
  val theme = LocalTheme.current
  val colors = MaterialTheme.colorScheme
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = if (theme.isClassic) RoundedCornerShape(20.dp) else theme.cardShape,
    border = if (theme.isClassic) null else BorderStroke(1.dp, theme.outline),
    color = if (accent) theme.selection else colors.surface,
    contentColor = colors.onSurface
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp), content = content
    )
  }
}

@Composable
internal fun Heading(@StringRes text: Int) {
  val theme = LocalTheme.current
  Text(stringResource(text), fontFamily = theme.headingFont, fontSize = if (theme.isClassic) 19.sp else theme.titleSize,
    lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) {
  Text(text, modifier, fontSize = 14.sp, lineHeight = 21.sp, color = LocalTheme.current.textSecondary)
}

@Composable
internal fun PrimaryAction(@StringRes title: Int, enabled: Boolean = true, action: () -> Unit) {
  val theme = LocalTheme.current
  Button(
    action, Modifier.fillMaxWidth(), enabled = enabled,
    shape = if (theme.isClassic) RoundedCornerShape(14.dp) else theme.controlShape,
    border = if (theme.skin == Skin.POP) BorderStroke(1.dp, theme.outline) else null,
    colors = if (theme.isClassic) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(
      containerColor = theme.accent, contentColor = theme.onAccent
    )
  ) {
    Text(stringResource(title), modifier = Modifier.padding(vertical = 5.dp), fontWeight = FontWeight.Medium)
  }
}

@Composable
internal fun DeviceMark() {
  val ink = MaterialTheme.colorScheme.primary
  Canvas(Modifier.size(118.dp, 54.dp)) {
    val line = 2.3.dp.toPx()
    val radius = CornerRadius(4.dp.toPx())
    val unit = 1.dp.toPx()
    fun point(x: Int, y: Int) = Offset(x * unit, y * unit)
    fun edge(x1: Int, y1: Int, x2: Int, y2: Int) =
      drawLine(ink, point(x1, y1), point(x2, y2), line, cap = StrokeCap.Round)
    drawRoundRect(ink, point(2, 9), Size(unit * 46, unit * 30), radius, style = Stroke(line))
    edge(25, 39, 25, 45)
    edge(16, 45, 34, 45)
    listOf(6, 11, 19, 8, 13).forEachIndexed { i, h -> edge(15 + 5 * i, 32, 15 + 5 * i, 32 - h) }
    for (x in 58..78 step 10) drawCircle(ink.copy(alpha = 0.66f), 2.dp.toPx(), point(x, 26))
    drawRoundRect(ink, point(88, 4), Size(unit * 26, unit * 44), radius, style = Stroke(line))
    edge(98, 43, 104, 43)
    edge(104, 17, 104, 29)
    edge(104, 17, 108, 19)
    drawCircle(ink, radius = 3.6.dp.toPx(), center = point(101, 29))
  }
}

internal fun folderName(tree: String): String =
  runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(tree)).substringAfter(':') }.getOrDefault("Music")

internal fun bytes(size: Long): String {
  val units = arrayOf("B", "KiB", "MiB", "GiB", "TiB")
  var i = 0
  var value = size.toDouble()
  while (value >= 1024 && i < units.lastIndex) {
    i++
    value /= 1024
  }
  return String.format(Locale.getDefault(), if (i == 0) "%.0f %s" else "%.1f %s", value, units[i])
}

@StringRes
internal fun messageFor(code: String): Int = when (code) {
  "cancelled" -> R.string.sync_error_cancel
  "connection_failed", "timeout" -> R.string.sync_error_network
  "same_wifi" -> R.string.sync_error_wifi
  "certificate_mismatch" -> R.string.sync_error_pin
  "pair_lost", "library_changed" -> R.string.sync_error_repair
  "invalid_ticket", "expired_ticket" -> R.string.sync_error_code
  "qr_failed" -> R.string.sync_error_qr
  "camera_failed" -> R.string.sync_error_camera
  "invalid_endpoint" -> R.string.sync_error_address
  "media_permission" -> R.string.sync_error_media
  "permission_denied", "invalid_tree", "directory_error" -> R.string.sync_error_tree
  "blocked_path" -> R.string.sync_error_blocked
  "phone_incomplete", "read_error" -> R.string.sync_error_phone_incomplete
  "computer_incomplete" -> R.string.sync_error_pc_incomplete
  "phone_space", "insufficient_space" -> R.string.sync_error_space_phone
  "computer_space" -> R.string.sync_error_space_pc
  "receive_disabled" -> R.string.sync_error_closed
  "busy" -> R.string.sync_error_busy
  "batch_changed" -> R.string.sync_error_batch
  "too_many" -> R.string.sync_error_many
  "invalid_manifest", "protocol_error", "invalid_receipt" -> R.string.sync_error_protocol
  "target_conflict", "source_changed", "check_again" -> R.string.sync_error_changed
  "digest_mismatch", "length_mismatch", "invalid_audio", "invalid_lyrics" -> R.string.sync_error_digest
  "history_lost" -> R.string.sync_error_history
  "write_error" -> R.string.sync_error_storage
  "hidden" -> R.string.sync_note_hidden
  "occupied" -> R.string.sync_note_occupied
  "invalid_name" -> R.string.sync_note_invalid
  "different_lyrics" -> R.string.sync_note_lyrics
  "different_version" -> R.string.sync_versions
  "extension_mismatch" -> R.string.sync_note_extension
  "unmatched_lyrics" -> R.string.sync_note_unpaired
  "unsupported_audio" -> R.string.sync_note_unsupported
  "not_music", "non_music" -> R.string.sync_note_nonmusic
  "unsafe_path" -> R.string.sync_note_read
  else -> R.string.sync_error
}
