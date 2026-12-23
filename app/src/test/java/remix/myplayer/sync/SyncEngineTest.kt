package remix.myplayer.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SyncEngineTest {
  private val a = music("初中/一.mp3")
  private val b = music("2019加油/二.flac")
  private val c = music("2026/三.wav")
  private val d = music("2026/四.mp3")
  private val desktop = mutableListOf(a, b)
  private val mobile = mutableListOf(b, c)
  private var history = SyncHistory()
  private var state = status(true)
  private var space = Long.MAX_VALUE
  private var failure: String? = null
  private var cancelOn: String? = null
  private var crashAfterUpload = false
  private var indexed = true
  private val saved = mutableListOf<String>()
  private val sent = mutableListOf<Int>()
  private val accepted = mutableListOf<List<Proposal>>()
  private val added = mutableListOf<ImportEntry>()
  private val phases = mutableListOf<SyncProgress>()

  private val server = object : RemoteLibrary {
    override suspend fun status() = state
    override suspend fun manifest(version: String) = pc(*desktop.toTypedArray()).copy(version = state.version)
    override suspend fun download(file: SyncFile, version: String, output: OutputStream, progress: (Long) -> Unit) {
      assertEquals(state.version, version)
      if (file.id == failure) throw IOException("network")
      if (file.id == cancelOn) throw CancellationException("user")
      output.write(1)
      progress(file.size)
    }
    override suspend fun approve(version: String, files: List<Proposal>): Receipt {
      assertEquals(state.version, version)
      accepted.add(files)
      return Receipt("request", emptyList(), files.size).also {
        state = state.copy(merge = it, receiveEnabled = false)
      }
    }
    override suspend fun upload(batch: String, slot: Int, source: InputStream, item: Proposal,
                                progress: (Long) -> Unit): Receipt {
      val pending = state.merge!!
      assertEquals(pending.id, batch)
      assertFalse(slot in pending.completed)
      assertEquals(accepted.last()[slot], item)
      if (failure == item.relativePath) throw IOException("lost")
      sent.add(slot)
      progress(item.size)
      desktop.add(mobile.first { it.sha256 == item.sha256 }.copy(relativePath = item.relativePath))
      val receipt = pending.copy(completed = pending.completed + slot)
      state = state.copy(version = "new-$slot", merge = receipt.takeIf { it.completed.size < it.total })
      if (crashAfterUpload) throw IOException("lost response")
      return receipt
    }
    override suspend fun cancel(batch: String) {
      assertEquals(state.merge!!.id, batch)
      state = state.copy(merge = null)
    }
  }

  private val phone = object : PhoneLibrary {
    override suspend fun scan(progress: (Int) -> Unit) =
      local(*mobile.toTypedArray()).copy(freeBytes = space)
    override fun open(file: SyncFile) = ByteArrayInputStream(byteArrayOf(1))
    override suspend fun save(file: SyncFile, path: String, beforePublish: (Published) -> Unit,
                              copy: suspend (OutputStream) -> Unit): Published {
      check(mobile.none { it.relativePath == path })
      copy(ByteArrayOutputStream())
      beforePublish(Published(path, "test://$path"))
      mobile.add(file.copy(relativePath = path))
      saved.add(path)
      return Published(path, "test://$path")
    }
    override suspend fun index(file: Published) = if (indexed) file.copy(mediaId = 2L) else file
  }

  private val binding = SyncScope("main", "phone-1", "folder-A")
  private fun engine(key: SyncScope = binding, sink: suspend (ImportEntry) -> Unit = { added.add(it) }) =
    SyncEngine(server, phone, { history }, { history = it }, key, sink, { phases.add(it) })

  private fun expect(reason: String, op: suspend () -> Unit) {
    val error = assertThrows(SyncProblem::class.java) { runBlocking { op() } }
    assertEquals(reason, error.reason)
  }

  @Test fun inspectAndLeaveDoesNotWriteOrConfirm() = runBlocking {
    val inspection = engine().inspect()
    assertEquals(1, inspection.plan.uploads.size)
    assertEquals(1, inspection.plan.downloads.size)
    expect("confirmation_required") { engine().transfer(inspection, SyncMode.DAILY) }
    expect("confirmation_required") { engine().transfer(inspection, SyncMode.RESTORE) }
    assertEquals(SyncHistory(), history)
    assertTrue(saved.isEmpty())
    assertTrue(accepted.isEmpty())
  }

  @Test fun confirmationOnlyCoversWhatWasShown() = runBlocking {
    val inspection = engine().inspect()
    mobile.add(d)
    expect("check_again") { engine().transfer(inspection, SyncMode.JOIN) }
    mobile.remove(d)
    state = state.copy(version = "new")
    expect("check_again") { engine().transfer(inspection, SyncMode.JOIN) }
    assertTrue(saved.isEmpty())
    assertTrue(accepted.isEmpty())
  }

  @Test fun insufficientSpaceOrClosedPermissionBlocksBeforeDownloads() = runBlocking {
    val inspection = engine().inspect()
    space = 0
    expect("phone_space") { engine().transfer(inspection, SyncMode.JOIN) }
    space = Long.MAX_VALUE
    state = state.copy(freeBytes = 0)
    expect("computer_space") { engine().transfer(inspection, SyncMode.JOIN) }
    state = status(false)
    expect("receive_disabled") { engine().transfer(inspection, SyncMode.JOIN) }
    assertTrue(saved.isEmpty())
    assertFalse(history.initialized)
  }

  @Test fun approvedUnionRechecksTheNewLibraryAndDailyNeverUploadsAgain() = runBlocking {
    val done = engine().transfer(engine().inspect(), SyncMode.JOIN)
    assertEquals(1, done.downloads)
    assertEquals(1, done.uploads)
    assertEquals(listOf(a.relativePath), saved)
    assertEquals(listOf(listOf(Proposal(c.relativePath, c.size, c.sha256))), accepted)
    assertTrue(history.initialized)
    assertEquals(setOf(a.sha256, b.sha256, c.sha256), history.audio)
    assertEquals(2L, added.single().local.mediaId)
    assertNull(history.batch)
    mobile.remove(c)
    mobile.add(d)
    desktop.add(music("2011/补收.flac"))
    val check = engine().inspect()
    assertTrue(check.plan.uploads.isEmpty())
    assertEquals(c, check.plan.restore.single().file)
    expect("already_linked") { engine().transfer(check, SyncMode.JOIN) }
    engine().transfer(check, SyncMode.DAILY)
    assertEquals(listOf(a.relativePath, "2011/补收.flac"), saved)
    assertEquals(listOf(0), sent)
    engine().transfer(engine().inspect(), SyncMode.RESTORE)
    assertEquals(c.relativePath, saved.last())
  }

  @Test fun explicitReceiveOnlyCanFinishWithoutAnUploadGrant() = runBlocking {
    state = status(false)
    engine().transfer(engine().inspect(), SyncMode.RECEIVE)
    assertTrue(history.initialized)
    assertTrue(accepted.isEmpty())
    assertTrue(c in mobile)
    assertFalse(c in desktop)
    assertFalse(c.sha256 in history.audio)
  }

  @Test fun evenAnIdenticalLibraryRequiresAcceptanceAndNoUpload() = runBlocking {
    mobile.clear()
    mobile.addAll(desktop)
    val check = engine().inspect()
    assertTrue(check.plan.initial)
    assertFalse(history.initialized)
    engine().transfer(check, SyncMode.JOIN)
    assertTrue(history.initialized)
    assertTrue(accepted.isEmpty())
  }

  @Test fun interruptedDailyTransferKeepsGoodCopiesAndRetriesWithSameManifest() = runBlocking {
    history = history.record(listOf(b), true)
    desktop.add(d)
    failure = d.id
    assertThrows(IOException::class.java) { runBlocking { engine().transfer(engine().inspect(), SyncMode.DAILY) } }
    assertTrue(history.interrupted)
    assertEquals(listOf(a.relativePath), saved)
    assertTrue(a.sha256 in history.audio)
    assertFalse(d.sha256 in history.audio)
    failure = null
    engine().transfer(engine().inspect(), SyncMode.DAILY)
    assertEquals(listOf(a.relativePath, d.relativePath), saved)
    assertFalse(history.interrupted)
    assertTrue(phases.any { it.phase == SyncPhase.DOWNLOAD })
  }

  private fun assertInterruptedFiles(phase: SyncPhase, downloaded: Int, downloadsLeft: Int,
                                     uploaded: Int, uploadsLeft: Int) {
    val saved = Json.decodeFromString<SyncHistory>(Json.encodeToString(history))
    val counts = saved.checkpoint ?: error("Missing persisted file counts")
    assertEquals(phase, counts.phase)
    assertEquals(downloaded, counts.downloaded)
    assertEquals(downloadsLeft, counts.downloadsLeft)
    assertEquals(uploaded, counts.uploaded)
    assertEquals(uploadsLeft, counts.uploadsLeft)
  }

  @Test fun aDownloadFailurePersistsBothDirectionsAndRecheckCountsNewFilesWithoutSending() = runBlocking {
    desktop.add(words(a))
    failure = words(a).id
    assertThrows(IOException::class.java) { runBlocking { engine().transfer(engine().inspect(), SyncMode.JOIN) } }
    assertInterruptedFiles(SyncPhase.DOWNLOAD, 1, 1, 0, 1)
    desktop.add(d)
    failure = null
    val preview = engine().inspect()
    assertInterruptedFiles(SyncPhase.DOWNLOAD, 1, 2, 0, 1)
    assertTrue(sent.isEmpty())
    assertEquals(listOf(a.relativePath), saved)
    engine().transfer(preview, SyncMode.JOIN)
    assertFalse(history.interrupted)
    assertNull(history.problem)
    assertNull(history.checkpoint)
  }

  @Test fun anUploadFailureCountsCompletedDownloadsAndOnlyTheUnsentSlots() = runBlocking {
    mobile.add(d)
    failure = d.relativePath
    assertThrows(IOException::class.java) { runBlocking { engine().transfer(engine().inspect(), SyncMode.JOIN) } }
    assertInterruptedFiles(SyncPhase.UPLOAD, 1, 0, 1, 1)
    engine().inspect()
    assertInterruptedFiles(SyncPhase.UPLOAD, 1, 0, 1, 1)
    assertEquals(listOf(0), sent)
  }

  @Test fun cancellationLeavesTheInitialConsentPending() {
    cancelOn = a.id
    assertThrows(CancellationException::class.java) {
      runBlocking { engine().transfer(engine().inspect(), SyncMode.JOIN) }
    }
    assertFalse(history.initialized)
    assertTrue(history.interrupted)
    assertTrue(accepted.isEmpty())
    assertTrue(saved.isEmpty())
  }

  @Test fun pausedMergeReusesTheReceiptAndSkipsCompletedSlots() = runBlocking {
    mobile.add(d)
    failure = d.relativePath
    assertThrows(IOException::class.java) { runBlocking { engine().transfer(engine().inspect(), SyncMode.JOIN) } }
    assertEquals("request", history.batch?.id)
    assertFalse(history.initialized)
    assertEquals(listOf(0), sent)
    failure = null
    val retry = engine().inspect()
    assertEquals(listOf(d), retry.plan.uploads.map { it.file })
    engine().transfer(retry, SyncMode.JOIN)
    assertEquals(1, accepted.size)
    assertEquals(listOf(0, 1), sent)
    assertNull(history.batch)
    assertTrue(history.initialized)
  }

  @Test fun changedFilesDoNotEnterAnAlreadyConfirmedBatch() = runBlocking {
    failure = c.relativePath
    assertThrows(IOException::class.java) { runBlocking { engine().transfer(engine().inspect(), SyncMode.JOIN) } }
    failure = null
    mobile.add(d)
    expect("batch_changed") { engine().transfer(engine().inspect(), SyncMode.JOIN) }
    assertEquals(1, accepted.size)
    assertTrue(sent.isEmpty())
    engine().cancelBatch()
    assertNull(history.batch)
    assertNull(state.merge)
  }

  @Test fun lostLastResponseIsReconciledWithoutSendingAgain() = runBlocking {
    crashAfterUpload = true
    assertThrows(IOException::class.java) { runBlocking { engine().transfer(engine().inspect(), SyncMode.JOIN) } }
    assertFalse(history.initialized)
    crashAfterUpload = false
    val next = engine().inspect()
    assertInterruptedFiles(SyncPhase.UPLOAD, 1, 0, 1, 0)
    engine().transfer(next, SyncMode.JOIN)
    assertEquals(listOf(0), sent)
    assertTrue(history.initialized)
    assertNull(history.batch)
  }

  @Test fun indexingRetriesSeparatelyWithoutDownloadingTheSongAgain() = runBlocking {
    indexed = false
    val done = engine().transfer(engine().inspect(), SyncMode.RECEIVE)
    assertEquals(1, done.waiting)
    assertEquals(a, history.indexing.single().source)
    assertTrue(added.isEmpty())
    indexed = true
    assertEquals(0, engine().transfer(engine().inspect(), SyncMode.DAILY).waiting)
    assertEquals(listOf(a.relativePath), saved)
    assertEquals(a, added.single().source)
  }

  @Test fun identicalSizeDoesNotMakeAnUnreadableScanSafeToUse() {
    state = state.copy(complete = false)
    expect("computer_incomplete") { engine().inspect() }
    assertEquals(SyncHistory(), history)
  }

  @Test fun retryIndexCanRunWithoutNetworkAndKeepsTheNewSongInTheResult() = runBlocking {
    indexed = false
    engine().transfer(engine().inspect(), SyncMode.RECEIVE)
    state = state.copy(complete = false)
    indexed = true
    val refreshed = engine().refreshIndex()
    assertTrue(refreshed.indexing.isEmpty())
    assertEquals(2L, refreshed.additions.single().local.mediaId)
    assertEquals(listOf(a.relativePath), saved)
  }

  @Test fun replacingAPendingSongWithEqualLengthBytesNeverExemptsTheReplacement() = runBlocking {
    indexed = false
    engine().transfer(engine().inspect(), SyncMode.RECEIVE)
    val replacement = a.copy(sha256 = sha("replacement"))
    mobile[mobile.indexOf(a)] = replacement
    indexed = true
    val refreshed = engine().refreshIndex()
    assertTrue(added.isEmpty())
    assertTrue(refreshed.indexing.isEmpty())
    assertTrue(refreshed.additions.isEmpty())
    assertEquals("source_changed", refreshed.indexIssues.single().reason)
    val next = engine().inspect().plan
    assertTrue(next.downloads.isEmpty())
    assertTrue(next.review.any { it.path == a.relativePath })
    assertTrue(replacement in mobile)
  }

  @Test fun removingAPendingSongLeavesOnlyManualRestoreEvenIfTheMediaRowLingers() = runBlocking {
    indexed = false
    engine().transfer(engine().inspect(), SyncMode.RECEIVE)
    mobile.remove(a)
    indexed = true
    val refreshed = engine().refreshIndex()
    assertTrue(refreshed.indexing.isEmpty())
    assertTrue(refreshed.additions.isEmpty())
    assertEquals("removed", refreshed.indexIssues.single().reason)
    assertTrue(added.isEmpty())
    val next = engine().inspect().plan
    assertTrue(next.downloads.isEmpty())
    assertEquals(a, next.restore.single().file)
  }

  @Test fun aDifferentSongWithTheSameNameCannotInheritAPendingLyric() = runBlocking {
    val lyric = words(b)
    desktop.add(lyric)
    val worker = engine { entry ->
      if (entry.source == lyric) throw IOException("link failed")
      added.add(entry)
    }
    assertThrows(IOException::class.java) { runBlocking { worker.transfer(worker.inspect(), SyncMode.RECEIVE) } }
    mobile[mobile.indexOf(b)] = b.copy(sha256 = sha("edited"))
    val refreshed = engine().refreshIndex()
    assertTrue(refreshed.indexing.isEmpty())
    assertEquals(listOf(a), added.map { it.source })
  }

  @Test fun restoringARemovedPendingFileDoesNotIndexTwoCopies() = runBlocking {
    indexed = false
    engine().transfer(engine().inspect(), SyncMode.RECEIVE)
    mobile.remove(a)
    val check = engine().inspect()
    assertTrue(check.history.indexing.isEmpty())
    assertEquals(a, check.plan.restore.single().file)
    indexed = true
    val restored = engine().transfer(check, SyncMode.RESTORE, setOf(a.id))
    assertEquals(listOf(a), restored.additions.map { it.source })
    assertEquals(listOf(a), added.map { it.source })
  }

  private class ProcessDeath : Error()

  private fun stopBeforeRecording(target: SyncFile) {
    val worker = SyncEngine(server, phone, { history }, { next ->
      if (next.indexing.any { it.source == target }) throw ProcessDeath()
      history = next
    }, binding)
    assertThrows(ProcessDeath::class.java) { runBlocking { worker.transfer(worker.inspect(), SyncMode.RECEIVE) } }
  }

  @Test fun deathAfterPublicationRecoversOnlyTheDownloadedSongAndNeverTheCommonSmallFile() = runBlocking {
    stopBeforeRecording(a)
    assertTrue(a in mobile)
    engine().transfer(engine().inspect(), SyncMode.RECEIVE)
    assertEquals(listOf(a), added.map { it.source })
    assertEquals(listOf(a.relativePath), saved)
    assertEquals(2L, history.additions.single().local.mediaId)
  }

  @Test fun deathBeforeRecordingALyricRecoversItsLinkWithoutCopyingAgain() = runBlocking {
    val lyric = words(b)
    desktop.add(lyric)
    stopBeforeRecording(lyric)
    assertTrue(lyric in mobile)
    engine().transfer(engine().inspect(), SyncMode.RECEIVE)
    assertEquals(listOf(a, lyric), added.map { it.source })
    assertEquals(listOf(a.relativePath, lyric.relativePath), saved)
  }

  @Test fun deathAfterPublicationCannotAdoptAnEditedFileOnRestart() = runBlocking {
    stopBeforeRecording(a)
    val replacement = a.copy(sha256 = sha("edited"))
    mobile[mobile.indexOf(a)] = replacement
    engine().transfer(engine().inspect(), SyncMode.RECEIVE)
    assertTrue(added.isEmpty())
    assertEquals(listOf(a.relativePath), saved)
    assertTrue(replacement in mobile)
  }

  @Test fun aNewDailySongDoesNotAccidentallyReachTheDesktop() = runBlocking {
    val initial = engine().transfer(engine().inspect(), SyncMode.RECEIVE)
    assertFalse(initial.plan.initial)
    assertTrue(initial.plan.uploads.isEmpty())
    assertEquals(1, initial.plan.phoneOnly)
    val empty = engine().transfer(engine().inspect(), SyncMode.DAILY)
    assertTrue(empty.additions.isEmpty())
    assertTrue(sent.isEmpty())
    assertTrue(accepted.isEmpty())
  }

  @Test fun oneCanChooseWhichRemovedTracksToRestore() = runBlocking {
    history = history.record(listOf(a, b), true)
    mobile.clear()
    val inspect = engine().inspect()
    assertEquals(2, inspect.plan.restore.size)
    val done = engine().transfer(inspect, SyncMode.RESTORE, restoreIds = setOf(a.id))
    assertEquals(1, done.downloads)
    assertEquals(listOf(a), mobile)
    assertEquals(listOf(b), done.plan.restore.map { it.file })
  }

  @Test fun blockAChangedSourceBeforeAutomaticTransferIfTheReceiptNoLongerMatches() {
    state = state.copy(receiving = true)
    expect("busy") { engine().transfer(engine().inspect(), SyncMode.JOIN) }
    assertTrue(saved.isEmpty())
    assertTrue(accepted.isEmpty())
  }

  @Test fun consentIsBoundToTheSelectedFolderAndDeviceEvenWhenBothAreEmpty() = runBlocking {
    mobile.clear()
    val preview = engine().inspect()
    expect("check_again") { engine(binding.copy(tree = "B")).transfer(preview, SyncMode.JOIN) }
    expect("check_again") { engine(binding.copy(deviceId = "other")).transfer(preview, SyncMode.JOIN) }
    history = SyncHistory(initialized = true)
    val daily = engine().inspect()
    expect("check_again") { engine(binding.copy(tree = "B")).transfer(daily, SyncMode.DAILY) }
    assertTrue(saved.isEmpty())
    assertTrue(accepted.isEmpty())
  }

  @Test fun removingThePhoneVersionNeverMakesASkippedComputerSongNew() = runBlocking {
    val version = a.copy(sha256 = sha("another recording"))
    mobile.add(version)
    engine().transfer(engine().inspect(), SyncMode.JOIN)
    assertFalse(a.sha256 in history.audio)
    mobile.remove(version)
    val later = engine().inspect()
    assertTrue(later.plan.downloads.isEmpty())
    assertEquals(a, later.plan.restore.single().file)
    assertTrue(later.plan.review.any { it.path == a.relativePath })
    engine().transfer(later, SyncMode.DAILY)
    assertTrue(saved.isEmpty())
  }

  @Test fun successfulIndexCallbacksAreNotReplayedAfterASecondItemFails() = runBlocking {
    desktop.add(d)
    val worker = engine { entry ->
      if (entry.source == d) throw IOException("metadata failure")
      added.add(entry)
    }
    assertThrows(IOException::class.java) { runBlocking { worker.transfer(worker.inspect(), SyncMode.RECEIVE) } }
    assertEquals(listOf(d), history.indexing.map { it.source })
    engine().refreshIndex()
    assertEquals(listOf(a, d), added.map { it.source })
  }
}
