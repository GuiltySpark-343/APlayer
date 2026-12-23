package remix.myplayer.sync

import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import remix.myplayer.ReportTest

class SyncStateTest : ReportTest() {
  private val context get() = RuntimeEnvironment.getApplication()
  private val box = object : SecretBox {
    override fun seal(secret: String) = secret.reversed().toByteArray()
    override fun open(data: ByteArray) = data.decodeToString().reversed()
  }
  private val computer = Computer(Endpoint("192.168.1.7", 47321, "host.local", "pin"),
    "home", "device", "never-store-a-plaintext-token")
  private val current = SyncConnection(computer, "content://example/music")
  private val track = music("2025/新歌.mp3")

  @Test fun connectionAndInterruptedQueueSurviveRestartOutsidePlaybackData() {
    val store = SyncState(context, box)
    assertEquals(SyncConnection(), store.connection())
    store.remember(current)
    val file = ImportEntry(track, Published(track.relativePath, "content://example/newsong"))
    val pending = PendingBatch("batch", listOf(Transfer(track, track.relativePath)))
    val value = SyncHistory(batch = pending, indexing = listOf(file), interrupted = true,
      problem = "network").record(listOf(track), false)
    store.write(current, value)
    val restarted = SyncState(context, box)
    assertEquals(current, restarted.connection())
    assertEquals(value, restarted.read(current))
    assertFalse(context.noBackupFilesDir.walk().any { it.isFile && it.readText().contains(computer.token) })
    assertFalse(context.databaseList().any { it.contains("sync", true) })
    assertFalse(Json.encodeToString(value).contains(computer.token))
  }

  @Test fun changedLibraryOrDirectoryOrDeviceRequiresNewConsentButNewAddressDoesNot() {
    val store = SyncState(context, box)
    val done = SyncHistory().record(listOf(track), true)
    store.write(current, done)
    val changed = current.copy(computer = computer.copy(endpoint = computer.endpoint.copy(address = "192.168.1.9")))
    assertEquals(done, store.read(changed))
    assertFalse(store.read(current.copy(tree = "content://example/else")).initialized)
    assertFalse(store.read(current.copy(computer = computer.copy(libraryId = "different"))).initialized)
    assertFalse(store.read(current.copy(computer = computer.copy(deviceId = "other"))).initialized)
  }

  @Test fun missingOrDamagedHistoryIsNeverAnEmptyDailyBaseline() {
    val store = SyncState(context, box)
    store.remember(current)
    store.write(current, SyncHistory(initialized = true))
    val file = context.noBackupFilesDir.walk().first { it.name.startsWith("history-") }
    file.writeText("{")
    assertFalse(store.read(current).initialized)
    file.delete()
    assertFalse(store.read(current).initialized)
    assertEquals(current, store.connection())
  }

  @Test fun forgettingOneComputerKeepsAllOriginalFilesAndAllOtherState() {
    val song = File(context.filesDir, "old.mp3").apply { writeText("old song") }
    val store = SyncState(context, box)
    val other = current.copy(tree = "content://example/other")
    val done = SyncHistory().record(listOf(track), true)
    store.remember(current)
    store.write(current, done)
    store.write(other, done)
    store.forget(current)
    assertFalse(store.read(current).initialized)
    assertEquals(SyncConnection(), store.connection())
    assertEquals(done, store.read(other))
    assertEquals("old song", song.readText())
  }

  @Test fun lostKeyCannotBeUsedToReadTheComputer() {
    SyncState(context, box).remember(current)
    val failed = SyncState(context, object : SecretBox by box {
      override fun open(data: ByteArray): String = throw java.security.InvalidKeyException()
    })
    val error = assertThrows(SyncProblem::class.java) { failed.connection() }
    assertEquals("pair_lost", error.reason)
  }
}
