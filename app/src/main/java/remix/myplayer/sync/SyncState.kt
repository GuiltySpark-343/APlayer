package remix.myplayer.sync

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class SyncConnection(val computer: Computer? = null, val tree: String? = null)

/** Kept outside the playback database, preference exports and Android auto backup. */
internal class SyncState(context: Context, private val box: SecretBox = DeviceBox(context)) {
  private val folder = File(context.noBackupFilesDir, "library-sync")
  private val account = AtomicFile(File(folder, "computer.json"))
  private val json = Json { ignoreUnknownKeys = true }

  @Serializable private data class Account(val secured: Computer?, val tree: String?)

  private fun SyncConnection.history(): AtomicFile {
    val id = computer ?: throw SyncProblem("pair_lost")
    val key = listOf(id.libraryId, id.deviceId, tree ?: throw SyncProblem("invalid_tree")).joinToString("\n")
    val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
      .joinToString("") { "%02x".format(it) }
    return AtomicFile(File(folder, "history-$name.json"))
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

  fun remember(connection: SyncConnection) {
    val safe = connection.computer?.let {
      it.copy(token = Base64.encodeToString(box.seal(it.token), Base64.NO_WRAP))
    }
    persist(account, json.encodeToString(Account(safe, connection.tree)))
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
  }

  fun forget(connection: SyncConnection) {
    account.delete()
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
