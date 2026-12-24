package remix.myplayer.sync

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

data class SyncConnection(val computer: Computer? = null, val tree: String? = null)

/** Kept outside the playback database, preference exports and Android auto backup. */
internal class SyncState(context: Context, private val box: SecretBox = DeviceBox(context)) {
  private val folder = File(context.noBackupFilesDir, "library-sync")
  private val account = AtomicFile(File(folder, "computer.json"))
  private val json = Json { ignoreUnknownKeys = true }

  @Serializable private data class Account(val secured: Computer?, val tree: String?)

  private val importsVersion = MutableStateFlow(0L)
  val recentImports = importsVersion.map { currentImports() }.flowOn(Dispatchers.IO)

  private fun keyOf(vararg parts: String) = MessageDigest.getInstance("SHA-256")
    .digest(parts.joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it) }

  private fun SyncConnection.history(): AtomicFile {
    val id = computer ?: throw SyncProblem("pair_lost")
    val name = keyOf(id.libraryId, id.deviceId, tree ?: throw SyncProblem("invalid_tree"))
    return AtomicFile(File(folder, "history-$name.json"))
  }

  // One file per pairing, with an independent receipt for each granted tree. Address changes are harmless.
  private fun Computer.receipts(): AtomicFile {
    val key = keyOf(endpoint.sha256, libraryId, deviceId)
    return AtomicFile(File(folder, "imports-$key.json"))
  }

  private fun AtomicFile.readReceipts(): Map<String, ImportReceipt> = try {
    val contents = readFully().decodeToString()
    try {
      json.decodeFromString<Map<String, ImportReceipt>>(contents)
    } catch (_: SerializationException) {
      // Earlier snapshots held only visible tracks per tree.
      json.decodeFromString<Map<String, Set<ImportedSong>>>(contents).mapValues { ImportReceipt(it.value) }
    }
  } catch (_: Exception) {
    emptyMap()
  }

  @Synchronized
  private fun currentImports(): Set<ImportedSong> {
    // Reading a library filter needs only the pairing identity. Never unlock the account token here.
    val saved = try {
      json.decodeFromString<Account>(account.readFully().decodeToString())
    } catch (_: Exception) {
      return emptySet()
    }
    val tree = saved.tree ?: return emptySet()
    return saved.secured?.receipts()?.readReceipts()?.get(tree)?.tracks.orEmpty()
  }

  @Synchronized
  fun rememberImports(connection: SyncConnection, update: (ImportReceipt) -> ImportReceipt) {
    val file = connection.computer?.receipts() ?: return
    val tree = connection.tree ?: return
    val receipts = file.readReceipts()
    val previous = receipts[tree] ?: ImportReceipt()
    val next = update(previous)
    if (previous == next) return
    try {
      persist(file, json.encodeToString(receipts + (tree to next)))
      if (previous.tracks != next.tracks) importsVersion.value++
    } catch (_: IOException) {
      // An unavailable display cache must not turn a completed sync into a retry.
    }
  }

  fun connection(): SyncConnection = try {
    val data = json.decodeFromString<Account>(account.readFully().decodeToString())
    val computer = data.secured?.let {
      it.copy(token = box.open(Base64.decode(it.token, Base64.NO_WRAP)))
    }
    SyncConnection(computer, data.tree)
  } catch (_: FileNotFoundException) {
    SyncConnection()
  } catch (_: Exception) {
    throw SyncProblem("pair_lost")
  }

  @Synchronized
  fun remember(connection: SyncConnection) {
    val safe = connection.computer?.let {
      it.copy(token = Base64.encodeToString(box.seal(it.token), Base64.NO_WRAP))
    }
    persist(account, json.encodeToString(Account(safe, connection.tree)))
    importsVersion.value++
  }

  fun read(connection: SyncConnection): SyncHistory {
    if (connection.computer == null || connection.tree == null) return SyncHistory()
    return try {
      json.decodeFromString<SyncHistory>(connection.history().readFully().decodeToString())
    } catch (_: FileNotFoundException) {
      SyncHistory()
    } catch (_: Exception) {
      SyncHistory(problem = "history_lost")
    }
  }

  fun write(connection: SyncConnection, history: SyncHistory) {
    persist(connection.history(), json.encodeToString(history))
    val target = history.publishing ?: return
    if (history.checkpoint?.mode == SyncMode.RESTORE && target.source.kind == "audio") {
      try {
        rememberImports(connection) { it.withoutOrigin(target) }
      } catch (_: Exception) {
        // An inaccessible display cache must never interrupt publication or checkpointing.
      }
    }
  }

  @Synchronized
  fun forget(connection: SyncConnection) {
    account.delete()
    connection.computer?.receipts()?.delete()
    importsVersion.value++
    if (connection.computer != null && connection.tree != null) connection.history().delete()
  }

  private fun persist(file: AtomicFile, text: String) {
    val output = file.startWrite()
    try {
      output.write(text.toByteArray())
      file.finishWrite(output)
    } catch (e: Exception) {
      file.failWrite(output)
      throw e
    }
  }
}
