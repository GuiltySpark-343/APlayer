package remix.myplayer.ui.screen.sync

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import remix.myplayer.R
import remix.myplayer.sync.PairingQr
import remix.myplayer.sync.SyncController
import remix.myplayer.sync.SyncUi

@Composable
internal fun PairingPanel(ui: SyncUi, controller: SyncController) {
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  var showCamera by remember { mutableStateOf(false) }
  val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) showCamera = true else controller.fail("camera_failed")
  }
  val image = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
    if (uri != null) scope.launch {
      val text = withContext(Dispatchers.IO) { PairingQr.decodeImage(context, uri) }
      if (text == null) controller.fail("qr_failed") else controller.pairQr(text)
    }
  }
  if (showCamera) {
    ScanDialog(close = { showCamera = false }) { text ->
      showCamera = false
      if (text != null) controller.pairQr(text) else controller.fail("camera_failed")
    }
  }
  if (ui.verify != null) {
    val peer = ui.verify
    // Keep the code out of saved instance state and never put it in a navigation argument.
    var code by remember(peer) { mutableStateOf("") }
    Panel {
      Heading(R.string.sync_pin)
      Hint(peer.host + " · " + peer.address)
      Hint(stringResource(R.string.sync_pin_intro))
      Text(
        peer.sha256.uppercase().chunked(16).joinToString("\n") { it.chunked(4).joinToString(" ") },
        fontFamily = FontFamily.Monospace, fontSize = 16.sp, lineHeight = 24.sp
      )
      OutlinedTextField(
        code, { code = it.filter { char -> char in '0'..'9' }.take(8) }, Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.sync_code)) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
      )
      PrimaryAction(R.string.sync_pair, enabled = code.length == 8) {
        controller.pairManually(code)
        code = ""
      }
      TextButton(onClick = controller::dismissVerification) { Text(stringResource(R.string.sync_cancel)) }
    }
    return
  }

  Panel {
    DeviceMark()
    Heading(R.string.sync_connect_title)
    Hint(stringResource(R.string.sync_connect_intro))
    PrimaryAction(R.string.sync_scan) { camera.launch(Manifest.permission.CAMERA) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedButton(onClick = controller::discover, modifier = Modifier.weight(1f)) {
        Text(stringResource(R.string.sync_find))
      }
      OutlinedButton(onClick = { image.launch("image/*") }, modifier = Modifier.weight(1f)) {
        Text(stringResource(R.string.sync_photo))
      }
    }
  }
  if (ui.searched) {
    Panel {
      Heading(R.string.sync_found)
      if (ui.nearby.isEmpty()) Hint(stringResource(R.string.sync_none_found))
      ui.nearby.forEach { pc ->
        TextButton(onClick = { controller.verify(pc.label, pc.host) }) {
          Column {
            Text(pc.host)
            Hint(pc.label)
          }
        }
      }
    }
  }

  var expanded by rememberSaveable { mutableStateOf(false) }
  var address by rememberSaveable { mutableStateOf("") }
  var host by rememberSaveable { mutableStateOf("") }
  Panel {
    TextButton(onClick = { expanded = !expanded }) {
      Text(stringResource(R.string.sync_manual))
    }
    if (expanded) {
      HorizontalDivider()
      Hint(stringResource(R.string.sync_manual_hint))
      OutlinedTextField(
        address, { address = it.take(96) }, Modifier.fillMaxWidth(), singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        label = { Text(stringResource(R.string.sync_address)) },
        placeholder = { Text("192.168.1.28:47321") }
      )
      OutlinedTextField(
        host, { host = it.take(96) }, Modifier.fillMaxWidth(), singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        label = { Text(stringResource(R.string.sync_host)) },
        placeholder = { Text("aplayer-0123456789ab.local") }
      )
      PrimaryAction(R.string.sync_next, address.isNotBlank() && host.isNotBlank()) {
        controller.verify(address, host)
      }
    }
  }
}
