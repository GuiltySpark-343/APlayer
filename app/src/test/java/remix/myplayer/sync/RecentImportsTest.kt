package remix.myplayer.sync

import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import remix.myplayer.data.model.audio.Song

// Windows File.renameTo refuses to replace an existing file. Keep Android's replace semantics for Robolectric.
@Implements(AtomicFile::class)
class AtomicReplace {
  companion object {
    @JvmStatic @Implementation
    fun rename(source: File, destination: File) {
      Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
  }
}

@Config(shadows = [AtomicReplace::class])
class RecentImportsTest : SyncAndroidTest() {
  private val context get() = RuntimeEnvironment.getApplication()
  private val box = object : SecretBox {
    override fun seal(secret: String) = secret.reversed().toByteArray()
    override fun open(data: ByteArray) = data.decodeToString().reversed()
  }
  private val computer = Computer(Endpoint("192.168.1.7", 47321, "host.local", "pin"), "home", "device", "test-secret")
  private val current = SyncConnection(computer, "content://example/music")
  private val a = music("2019/a.mp3")
  private val b = music("2024/b.mp3")
  private val c = music("2025/c.mp3")
  private val one = entry(a, 11)
  private val two = entry(b, 12)
  private val first = setOf(ImportedSong(11, "/music/2019/a.mp3", 16))
  private val second = setOf(ImportedSong(12, "/music/2024/b.mp3", 16))
  private val third = setOf(ImportedSong(13, "/music/2025/c.mp3", 16))
  private val library = listOf(song(11, "/music/2019/a.mp3"), song(12, "/music/2024/b.mp3"))

  private fun store() = SyncState(context, box)
  private fun entry(file: SyncFile, id: Long?) =
    ImportEntry(file, Published(file.relativePath, "content://example/${file.id}", id, "/music/${file.relativePath}"))
  private fun song(id: Long, path: String, size: Long = 16) =
    Song.Local(id, "test", "test", "album", 1, "artist", 2, 180_000, path, size, "", "", "", 0)
  private fun completed(vararg entries: ImportEntry) =
    SyncHistory(additions = entries.toList()).record(entries.map { it.source }, true)

  @Test fun onlyVisibleIndexedDownloadsAreSavedAndLaterIndexingCompletesTheBatch() = runBlocking {
    val store = store()
    store.remember(current)
    val pending = entry(b, null)
    val history = completed(one, pending, entry(words(a), 12)).copy(indexing = listOf(pending))
    assertEquals(listOf(11L), store.visibleImports(current, history) { library }.map { it.id })
    assertEquals(first, store().recentImports.first())
    assertEquals(library, store.visibleImports(current, completed(one, two)) { library })
    assertEquals(first + second, store().recentImports.first())
    store.visibleImports(current, completed(two), beforeTransfer = completed(one, two)) { library }
    assertEquals(second, store().recentImports.first())
    assertFalse(context.noBackupFilesDir.walk().any { it.isFile && it.readText().contains(computer.token) })
    assertTrue(context.databaseList().isEmpty())
  }

  @Test fun failedCancelledUploadOnlyLyricsOnlyAndZeroBatchesKeepThePreviousReceiptAfterRestart() = runBlocking {
    val store = store()
    store.remember(current)
    store.visibleImports(current, completed(one)) { library }
    val invalid = listOf(
      completed(two).copy(interrupted = true),
      completed(two).copy(problem = "check_again", interrupted = true),
      completed(two).copy(problem = "cancelled"),
      completed(two).copy(initialized = false),
      completed(two).copy(indexing = listOf(two)),
      completed(two).copy(publishing = two),
      completed(two).copy(audio = emptySet()),
      completed(entry(words(b), 12)),
      completed().record(listOf(b), true),
      completed()
    )
    for (history in invalid) {
      store.write(current, history)
      assertTrue(store.visibleImports(current, history) { library }.isEmpty())
      assertEquals(first, store().recentImports.first())
    }
    val task = launch {
      store.visibleImports(current, completed(two)) {
        cancel(CancellationException("stop during local query"))
        library
      }
    }
    task.join()
    assertTrue(task.isCancelled)
    assertEquals(first, store().recentImports.first())
  }

  @Test fun missingMediaIdPathOrLibraryMatchNeverReplacesThePreviousSnapshot() = runBlocking {
    val store = store()
    store.remember(current)
    store.visibleImports(current, completed(one)) { library }
    val invalid = listOf(
      entry(b, null), entry(b, -1), two.copy(local = two.local.copy(absolutePath = null)),
      two.copy(local = two.local.copy(absolutePath = "/other/b.mp3"))
    )
    invalid.forEach { assertTrue(store.visibleImports(current, completed(it)) { library }.isEmpty()) }
    store.visibleImports(current, completed(two)) { emptyList() }
    store.visibleImports(current, completed(two)) { listOf(song(12, "/music/2024/b.mp3", 15)) }
    store.visibleImports(current, completed(two)) { listOf(song(99, "/music/2024/b.mp3")) }
    assertEquals(first, store().recentImports.first())
  }

  /** Real plans, transfer checkpoints, history and index retries. Only the two endpoints are synthetic. */
  private inner class DelayedIndex {
    val desktop = mutableListOf(a, b)
    var cancelBeforeVerify = false
    val indexed = mutableMapOf(a.relativePath to 11L)
    private val localFiles = mutableListOf<SyncFile>()
    private val server = object : RemoteLibrary {
      override suspend fun status() = remix.myplayer.sync.status().copy(libraryId = computer.libraryId)
      override suspend fun manifest(version: String) = Manifest(computer.libraryId, version, true, desktop.toList())
      override suspend fun download(file: SyncFile, version: String, output: OutputStream, progress: (Long) -> Unit) {
        output.write(ByteArray(file.size.toInt()))
        progress(file.size)
      }
      override suspend fun approve(version: String, files: List<Proposal>): Receipt = error("no uploads")
      override suspend fun upload(batch: String, slot: Int, source: InputStream, item: Proposal,
                                  progress: (Long) -> Unit): Receipt = error("no uploads")
      override suspend fun cancel(batch: String) = error("no uploads")
    }
    private val phone = object : PhoneLibrary {
      override suspend fun scan(progress: (Int) -> Unit) = local(*localFiles.toTypedArray())
      override fun open(file: SyncFile): InputStream = error("no uploads")
      override suspend fun save(file: SyncFile, path: String, beforePublish: (Published) -> Unit,
                                copy: suspend (OutputStream) -> Unit): Published {
        copy(ByteArrayOutputStream())
        val target = Published(path, "content://example/$path", absolutePath = "/music/$path")
        beforePublish(target)
        localFiles.add(file.copy(relativePath = path))
        return target
      }
      override suspend fun index(file: Published) = file.copy(mediaId = indexed[file.path])
    }

    init {
      store().remember(current)
    }

    private fun engine(storage: SyncState) = SyncEngine(
      server, phone, { storage.read(current) }, { storage.write(current, it) },
      SyncScope(computer.libraryId, computer.deviceId, current.tree!!),
      progress = { if (cancelBeforeVerify && it.phase == SyncPhase.VERIFY) throw CancellationException("stop") }
    )

    private fun songs() = indexed.map { (path, id) -> song(id, "/music/$path") }

    fun removeFromPhone(file: SyncFile) {
      check(localFiles.removeAll { it.relativePath == file.relativePath })
      indexed.remove(file.relativePath)
    }

    suspend fun sync(mode: SyncMode? = null, restoreIds: Set<String>? = null): SyncResult {
      val storage = store()
      val engine = engine(storage)
      val inspection = engine.inspect()
      val defaultMode = if (inspection.plan.initial) SyncMode.RECEIVE else SyncMode.DAILY
      val result = engine.transfer(inspection, mode ?: defaultMode, restoreIds)
      storage.visibleImports(current, storage.read(current), inspection.history, ::songs)
      return result
    }

    suspend fun refresh() {
      val storage = store()
      storage.visibleImports(current, engine(storage).refreshIndex(), library = ::songs)
    }
  }

  @Test fun zeroDownloadDailyRunCompletesThePreviousBatchJustLikeAnOfflineRetry() = runBlocking {
    val scenario = DelayedIndex()
    assertEquals(1, scenario.sync().waiting)
    assertEquals(first, store().recentImports.first())
    scenario.indexed[b.relativePath] = 12L
    val next = scenario.sync()
    assertEquals(0, next.downloads)
    assertEquals(listOf(b), next.additions.map { it.source })
    assertEquals(first + second, store().recentImports.first())
  }

  @Test fun aFreshDownloadDoesNotIncludeAnOlderTrackThatWasIndexedInTheSameRun() = runBlocking {
    val scenario = DelayedIndex()
    scenario.sync()
    scenario.desktop.add(c)
    scenario.indexed[b.relativePath] = 12L
    scenario.indexed[c.relativePath] = 13L
    val next = scenario.sync()
    assertEquals(1, next.downloads)
    assertEquals(listOf(b, c), next.additions.map { it.source })
    assertEquals(third, store().recentImports.first())
  }

  @Test fun waitingForANewerDownloadLetsEarlierMusicFinishUntilTheNewSongIsVisible() = runBlocking {
    val scenario = DelayedIndex()
    scenario.sync()
    scenario.desktop.add(c)
    scenario.indexed[b.relativePath] = 12L
    assertEquals(1, scenario.sync().waiting)
    assertEquals(first + second, store().recentImports.first())
    scenario.refresh()
    assertEquals(first + second, store().recentImports.first())
    scenario.indexed[c.relativePath] = 13L
    scenario.refresh()
    assertEquals(third, store().recentImports.first())
  }

  @Test fun aLateOlderSongNeverReplacesANewerVisibleBatchEvenAfterRestart() = runBlocking {
    val scenario = DelayedIndex()
    scenario.sync()
    scenario.desktop.add(c)
    scenario.indexed[c.relativePath] = 13L
    assertEquals(1, scenario.sync().waiting)
    assertEquals(third, store().recentImports.first())
    scenario.indexed[b.relativePath] = 12L
    assertEquals(0, scenario.sync().downloads)
    assertEquals(third, store().recentImports.first())
  }

  @Test fun initiallyInvisibleBatchesRetainTheirOrderAcrossDailyAndOfflineIndexing() = runBlocking {
    val scenario = DelayedIndex()
    scenario.indexed.clear()
    assertEquals(2, scenario.sync().waiting)
    assertTrue(store().recentImports.first().isEmpty())
    scenario.desktop.add(c)
    assertEquals(3, scenario.sync().waiting)
    scenario.indexed[b.relativePath] = 12L
    scenario.refresh()
    assertEquals(second, store().recentImports.first())
    scenario.indexed[c.relativePath] = 13L
    scenario.refresh()
    assertEquals(third, store().recentImports.first())
    scenario.indexed[a.relativePath] = 11L
    scenario.sync()
    assertEquals(third, store().recentImports.first())
  }

  @Test fun aCancelledRunCannotExposeItsNewTrackButARetryKeepsItSeparateFromOlderPendingMusic() = runBlocking {
    val scenario = DelayedIndex()
    scenario.sync()
    scenario.desktop.add(c)
    scenario.indexed[c.relativePath] = 13L
    scenario.cancelBeforeVerify = true
    assertTrue(runCatching { scenario.sync() }.exceptionOrNull() is CancellationException)
    assertTrue(store().read(current).interrupted)
    assertEquals(first, store().recentImports.first())
    scenario.indexed[b.relativePath] = 12L
    scenario.refresh()
    assertEquals(first, store().recentImports.first())
    scenario.cancelBeforeVerify = false
    assertEquals(0, scenario.sync().downloads)
    assertEquals(third, store().recentImports.first())
  }

  @Test fun retryingACancelledSamePathRestoreStartsANewBatchEvenWhenTheMediaIdIsReused() = runBlocking {
    val scenario = DelayedIndex()
    scenario.indexed[b.relativePath] = 12L
    assertEquals(2, scenario.sync().downloads)
    assertEquals(first + second, store().recentImports.first())

    scenario.removeFromPhone(b)
    scenario.indexed[b.relativePath] = 12L
    scenario.cancelBeforeVerify = true
    assertTrue(runCatching { scenario.sync(SyncMode.RESTORE) }.exceptionOrNull() is CancellationException)
    val interrupted = store().read(current)
    assertEquals(SyncMode.RESTORE, interrupted.checkpoint?.mode)
    assertEquals(listOf(b), interrupted.additions.map { it.source })
    assertEquals(b.relativePath, interrupted.additions.single().local.path)
    assertEquals(12L, interrupted.additions.single().local.mediaId)
    assertTrue(interrupted.indexing.isEmpty())
    assertEquals(first + second, store().recentImports.first())

    scenario.cancelBeforeVerify = false
    val retry = scenario.sync()
    assertEquals(0, retry.downloads)
    assertEquals(interrupted.additions, retry.additions)
    assertEquals(second, store().recentImports.first())
  }

  @Test fun offlineIndexingBeforeAndDuringAnInterruptedRestoreDoesNotMergeTheBatches() = runBlocking {
    val scenario = DelayedIndex()
    assertEquals(1, scenario.sync().waiting)
    scenario.indexed[b.relativePath] = 12L
    scenario.refresh()
    assertEquals(first + second, store().recentImports.first())

    scenario.removeFromPhone(b)
    scenario.cancelBeforeVerify = true
    val failure = runCatching { scenario.sync(SyncMode.RESTORE, setOf(b.id)) }.exceptionOrNull()
    assertTrue(failure is CancellationException)
    assertEquals(listOf(b), store().read(current).indexing.map { it.source })
    scenario.indexed[b.relativePath] = 42L
    scenario.refresh()
    assertTrue(store().read(current).indexing.isEmpty())
    assertEquals(first + second, store().recentImports.first())

    scenario.cancelBeforeVerify = false
    assertEquals(0, scenario.sync().downloads)
    assertEquals(setOf(ImportedSong(42, "/music/2024/b.mp3", 16)), store().recentImports.first())
  }

  @Test fun restoringARemovedPendingFileCannotInheritTheRejectedEntryOnRetry() = runBlocking {
    retryRemovedPendingRestore(setOf(b.id))
  }

  @Test fun aDailyInterruptionCannotForgetAnEarlierExplicitRestoreAtTheSamePath() = runBlocking {
    retryRemovedPendingRestore(setOf(b.id), interruptDaily = true)
  }

  @Test fun restoringAllWithoutListingIdsAlsoReplacesAnOldPendingOrigin() = runBlocking {
    retryRemovedPendingRestore(null)
  }

  private suspend fun retryRemovedPendingRestore(ids: Set<String>?, interruptDaily: Boolean = false) {
    val scenario = DelayedIndex()
    assertEquals(1, scenario.sync().waiting)
    scenario.removeFromPhone(b)
    scenario.indexed[b.relativePath] = 12L
    scenario.cancelBeforeVerify = true
    val failure = runCatching { scenario.sync(SyncMode.RESTORE, ids) }.exceptionOrNull()
    assertTrue(failure is CancellationException)
    assertEquals(listOf(b), store().read(current).additions.map { it.source })
    assertEquals(first, store().recentImports.first())

    if (interruptDaily) {
      scenario.desktop.add(words(a))
      assertTrue(runCatching { scenario.sync() }.exceptionOrNull() is CancellationException)
      val interrupted = store().read(current)
      assertEquals(SyncMode.DAILY, interrupted.checkpoint?.mode)
      assertEquals(listOf(b, words(a)), interrupted.additions.map { it.source })
      assertEquals(first, store().recentImports.first())
    }

    scenario.cancelBeforeVerify = false
    assertEquals(0, scenario.sync().downloads)
    assertEquals(second, store().recentImports.first())
  }

  @Test fun anEarlierTrackOnlyReceiptRemainsReadableUntilARealNewBatchArrives() = runBlocking {
    val store = store()
    store.remember(current)
    store.visibleImports(current, completed(one)) { library }
    val file = context.noBackupFilesDir.walk().single { it.name.startsWith("imports-") }
    file.writeText(Json.encodeToString(mapOf(current.tree!! to first)))
    assertEquals(first, store().recentImports.first())
    store.visibleImports(current, completed()) { library }
    assertEquals(first, store().recentImports.first())
    store.visibleImports(current, completed(two), beforeTransfer = completed(one)) { library }
    assertEquals(second, store().recentImports.first())
  }

  @Test fun anOpenLibraryObservesNewMusicTreeSwitchAndUnpairWithoutRelaunch() = runBlocking {
    val store = store()
    store.remember(current)
    val updates = Channel<Set<ImportedSong>>(Channel.UNLIMITED)
    val watch = launch { store.recentImports.collect { updates.send(it) } }
    try {
      withTimeout(5000) {
        assertTrue(updates.receive().isEmpty())
        store.visibleImports(current, completed(one)) { library }
        assertEquals(first, updates.receive())
        store.remember(current.copy(tree = "content://example/other"))
        assertTrue(updates.receive().isEmpty())
        store.remember(current)
        assertEquals(first, updates.receive())
        store.forget(current)
        assertTrue(updates.receive().isEmpty())
      }
    } finally {
      watch.cancel()
    }
  }

  @Test fun activeServerDeviceAndTreeAreIsolatedAndUnpairRemovesOnlyThisComputer() = runBlocking {
    val store = store()
    store.remember(current)
    store.visibleImports(current, completed(one)) { library }
    val other = current.copy(computer = computer.copy(libraryId = "other"))
    val folder = current.copy(tree = "content://example/elsewhere")
    for (target in listOf(other, folder, current.copy(computer = computer.copy(deviceId = "other")),
      current.copy(computer = computer.copy(endpoint = computer.endpoint.copy(sha256 = "other"))))) {
      store.remember(target)
      assertEquals(target, store.connection())
      assertTrue(store.recentImports.first().isEmpty())
      store.visibleImports(target, completed(two)) { library }
      assertEquals(second, store().recentImports.first())
    }
    store.remember(current.copy(computer = computer.copy(endpoint = computer.endpoint.copy(address = "192.168.1.8"))))
    assertEquals(first, store.recentImports.first())
    store.forget(current)
    assertTrue(store.recentImports.first().isEmpty())
    for (target in listOf(current, folder)) {
      store.remember(target)
      assertTrue(store().recentImports.first().isEmpty())
    }
    store.remember(other)
    assertEquals(second, store().recentImports.first())
  }
}
