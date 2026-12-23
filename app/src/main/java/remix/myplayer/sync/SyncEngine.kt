package remix.myplayer.sync

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class SyncMode { JOIN, RECEIVE, DAILY, RESTORE }
enum class SyncPhase { CONNECT, COMPUTER, PHONE, DOWNLOAD, UPLOAD, INDEX, VERIFY }

data class SyncProgress(
  val phase: SyncPhase,
  val current: Int = 0,
  val total: Int = 0,
  val path: String = "",
  val bytes: Long = 0,
  val size: Long = 0
)

data class SyncScope(val libraryId: String, val deviceId: String, val tree: String)

data class Inspection(
  val scope: SyncScope,
  val status: RemoteStatus,
  val remote: Manifest,
  val phone: PhoneSnapshot,
  val plan: SyncPlan,
  val history: SyncHistory
) {
  fun choose(keys: Set<String>): Inspection =
    copy(plan = SyncPlanner.compare(remote, phone, history, keys))
}

data class SyncResult(
  val downloads: Int,
  val uploads: Int,
  val lyrics: Int,
  val waiting: Int,
  val additions: List<ImportEntry>,
  val plan: SyncPlan
)

/** One serialized run. The only entry point for writing either library is an explicit transfer. */
class SyncEngine(
  private val remote: RemoteLibrary,
  private val phone: PhoneLibrary,
  private val read: () -> SyncHistory,
  private val write: (SyncHistory) -> Unit,
  private val scope: SyncScope,
  private val onIndexed: suspend (ImportEntry) -> Unit = {},
  private val progress: (SyncProgress) -> Unit = {}
) {
  private suspend fun status(): RemoteStatus {
    val value = remote.status()
    if (value.libraryId != scope.libraryId) throw SyncProblem("library_changed")
    if (!value.complete) throw SyncProblem("computer_incomplete")
    return value
  }

  private suspend fun manifest(status: RemoteStatus): Manifest {
    val list = remote.manifest(status.version)
    if (list.libraryId != status.libraryId || list.version != status.version) throw SyncProblem("check_again")
    if (!list.complete) throw SyncProblem("computer_incomplete")
    return list
  }

  private suspend fun scan(): PhoneSnapshot {
    progress(SyncProgress(SyncPhase.PHONE))
    val found = phone.scan { progress(SyncProgress(SyncPhase.PHONE, it)) }
    if (!found.complete) throw SyncProblem("phone_incomplete")
    return found
  }

  suspend fun inspect(): Inspection {
    progress(SyncProgress(SyncPhase.COMPUTER))
    val status = status()
    val remote = manifest(status)
    val mobile = scan()
    val previous = read()
    val recovered = recover(previous, mobile, remote.files)
    val plan = SyncPlanner.compare(remote, mobile, recovered)
    val history = recovered.copy(checkpoint = recovered.checkpoint?.recheck(plan, recovered.batch, remote))
    if (history != previous) write(history)
    return Inspection(scope, status, remote, mobile, plan, history)
  }

  private fun SyncHistory.published(entry: ImportEntry, source: List<SyncFile>) =
    record(listOf(entry.source), false, source).copy(
      publishing = null, indexing = indexing + entry, additions = additions + entry,
      checkpoint = checkpoint?.downloadedOne()
    )

  private fun recover(history: SyncHistory, mobile: PhoneSnapshot, source: List<SyncFile>): SyncHistory {
    if (history.pendingCount == 0) return history
    val imports = LocalImports(mobile)
    val candidate = history.publishing
    // An intention alone never grants a small-file exception or lyric link. The new name
    // and bytes must exist, and the Android indexer checks ownership before registration.
    val recovered = if (candidate != null && imports.problem(candidate) == null) history.published(candidate, source)
      else history.copy(publishing = null)
    // A removed item may be selected for manual restore directly from this inspection.
    // Drop its old pending receipt before accepting another at the same target.
    val rejected = recovered.indexing.mapNotNull { entry ->
      imports.problem(entry)?.let { entry to Note(entry.local.path, it) }
    }.toMap()
    return if (rejected.isEmpty()) recovered else recovered.finishIndex(emptyMap(), rejected)
  }

  private fun SyncHistory.finishIndex(
    committed: Map<ImportEntry, ImportEntry>, rejected: Map<ImportEntry, Note>
  ) = copy(
    indexing = indexing.filterNot { it in committed || it in rejected },
    additions = additions.filterNot { it in rejected }.map { committed[it] ?: it },
    indexIssues = (indexIssues + rejected.values).distinct()
  )

  suspend fun cancelBatch() {
    val current = status()
    if (current.receiving) throw SyncProblem("busy")
    current.merge?.let { remote.cancel(it.id) }
    write(read().copy(batch = null))
  }

  private fun enough(items: List<Transfer>, available: Long, code: String) {
    var left = available
    for (item in items) {
      val n = item.file.size
      if (n <= 0 || left < n || left - n < 16L * 1024 * 1024) throw SyncProblem(code)
      left -= n
    }
  }

  private fun remaining(state: RemoteStatus, items: List<Transfer>): List<Pair<Int, Transfer>> {
    if (state.receiving) throw SyncProblem("busy")
    val receipt = state.merge
    if (receipt == null) {
      if (items.isNotEmpty() && !state.receiveEnabled) throw SyncProblem("receive_disabled")
      if (items.size > 4096) throw SyncProblem("too_many")
      return items.mapIndexed { i, item -> i to item }
    }
    val batch = read().batch
    if (batch == null || batch.id != receipt.id || batch.slots.size != receipt.total) throw SyncProblem("batch_changed")
    val todo = batch.slots.indices.filterNot { it in receipt.completed }
    val sources = items.associateBy { it.proposal() }
    if (todo.size != items.size) throw SyncProblem("batch_changed")
    return todo.map { i ->
      val old = batch.slots[i]
      val current = sources[old.proposal()]
      if (current == null || current.file.relativePath != old.file.relativePath) throw SyncProblem("batch_changed")
      i to current
    }
  }

  suspend fun transfer(
    preview: Inspection,
    mode: SyncMode,
    restoreIds: Set<String>? = null
  ): SyncResult {
    if (preview.scope != scope) throw SyncProblem("check_again")
    val plan = preview.plan
    val first = mode == SyncMode.JOIN || mode == SyncMode.RECEIVE
    if (plan.initial && !first) throw SyncProblem("confirmation_required")
    if (!plan.initial && first) throw SyncProblem("already_linked")
    if (read() != preview.history) throw SyncProblem("check_again")
    val downloads = plan.receiving(mode, restoreIds)
    val uploads = if (mode == SyncMode.JOIN) plan.uploads else emptyList()

    // The user may leave a confirmation open while editing the folder or granting desktop access.
    val local = if (first || downloads.isNotEmpty()) scan() else preview.phone
    if (local.copy(freeBytes = preview.phone.freeBytes) != preview.phone) throw SyncProblem("check_again")
    val checked = if (first || downloads.isNotEmpty()) status() else preview.status
    if (checked.version != preview.status.version || checked.libraryId != preview.status.libraryId)
      throw SyncProblem("check_again")
    enough(downloads, local.freeBytes, "phone_space")
    enough(uploads, checked.freeBytes, "computer_space")
    val pending = if (first) remaining(checked, uploads) else emptyList()
    currentCoroutineContext().ensureActive()
    val previous = preview.history
    val added = if (previous.interrupted) previous.additions else previous.indexing
    val prior = previous.checkpoint?.takeIf { it.mode == mode }
    val checkpoint = TransferCheckpoint(mode, TransferCheckpoint.nextPhase(downloads.size, uploads.size),
      prior?.downloaded ?: 0, downloads.size, prior?.uploaded ?: 0, uploads.size, restoreIds)
    write(previous.copy(interrupted = true, problem = null, additions = added,
      checkpoint = checkpoint, indexIssues = emptyList()))
    try {
      val tracks = preview.remote.files.filter { it.kind == "audio" }.associate { it.id to it.sha256 }
      downloads.forEachIndexed { i, item ->
        currentCoroutineContext().ensureActive()
        val report = reporter(SyncPhase.DOWNLOAD, i, downloads.size, item)
        val owner = tracks[item.file.audioId]
        val published = phone.save(item.file, item.path, beforePublish = { pending ->
          write(read().copy(publishing = ImportEntry(item.file, pending, owner)))
        }) { stream ->
          remote.download(item.file, checked.version, stream, report)
        }
        val entry = ImportEntry(item.file, published.copy(mediaId = null), owner)
        write(read().published(entry, preview.remote.files))
      }

      if (pending.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        val receipt = checked.merge ?: remote.approve(checked.version, uploads.map { it.proposal() })
        if (checked.merge == null) write(read().copy(batch = PendingBatch(receipt.id, uploads)))
        for ((n, pair) in pending.withIndex()) {
          currentCoroutineContext().ensureActive()
          val (slot, item) = pair
          val report = reporter(SyncPhase.UPLOAD, n, pending.size, item)
          val result = phone.open(item.file).use { stream ->
            remote.upload(receipt.id, slot, stream, item.proposal(), report)
          }
          if (result.id != receipt.id || slot !in result.completed) throw SyncProblem("check_again")
          val latest = read()
          write(latest.copy(checkpoint = latest.checkpoint?.uploadedOne()))
        }
      }

      val now = if (first || downloads.isNotEmpty()) scan() else local
      refreshIndex(now)
      currentCoroutineContext().ensureActive()
      val fresh = if (first || downloads.isNotEmpty()) {
        val latest = read()
        write(latest.copy(checkpoint = latest.checkpoint?.copy(phase = SyncPhase.VERIFY)))
        progress(SyncProgress(SyncPhase.VERIFY))
        val after = status()
        if (after.libraryId != preview.status.libraryId) throw SyncProblem("check_again")
        val list = if (after.version == preview.remote.version) preview.remote else manifest(after)
        verifyWritten(downloads, now.files)
        verifyWritten(uploads, list.files)
        list to now
      } else preview.remote to local
      val verified = SyncPlanner.compare(fresh.first, fresh.second, read())
      val known = (preview.remote.files.map { it.sha256 } + uploads.map { it.file.sha256 }).toSet()
      // An unrelated song arriving during transfer still belongs to the next run.
      val baseline = verified.matched.filter { it.sha256 in known }
      val updated = read().record(baseline, true, fresh.first.files)
      // A skipped conflict is not a new track if the phone version later disappears.
      val observed = if (mode == SyncMode.RESTORE) updated else updated.observed(preview.remote.files)
      val completed = observed.copy(batch = null, interrupted = false, problem = null, checkpoint = null)
      write(completed)
      return SyncResult(downloads.count { it.audio }, uploads.count { it.audio },
        (downloads + uploads).count { !it.audio }, completed.indexing.size, completed.additions,
        SyncPlanner.compare(fresh.first, fresh.second, completed))
    } catch (e: Exception) {
      val reason = when (e) {
        is CancellationException -> "cancelled"
        is SyncProblem -> e.reason
        is RemoteFailure -> e.code
        is PhoneFailure -> e.reason
        else -> "interrupted"
      }
      write(read().copy(interrupted = true, problem = reason))
      throw e
    }
  }

  private fun verifyWritten(items: List<Transfer>, actual: List<SyncFile>) {
    val hashes = actual.associate { it.relativePath.key() to it.sha256 }
    if (items.any { hashes[it.path.key()] != it.file.sha256 }) throw SyncProblem("check_again")
  }

  private fun reporter(phase: SyncPhase, index: Int, count: Int, item: Transfer): (Long) -> Unit {
    val report = SyncProgress(phase, index + 1, count, item.path, size = item.file.size)
    progress(report)
    return { bytes -> progress(report.copy(bytes = bytes)) }
  }

  // May be retried offline. Publication is never repeated just because MediaStore was slow.
  suspend fun refreshIndex(): SyncHistory {
    val previous = read()
    if (previous.pendingCount == 0) return previous
    val now = scan()
    if (previous.publishing != null) write(recover(previous, now, emptyList()))
    return refreshIndex(now)
  }

  private suspend fun refreshIndex(now: PhoneSnapshot): SyncHistory {
    val queue = read().indexing
    if (queue.isEmpty()) return read()
    val imports = LocalImports(now)
    val committed = mutableMapOf<ImportEntry, ImportEntry>()
    val rejected = mutableMapOf<ImportEntry, Note>()
    try {
      queue.forEachIndexed { i, entry ->
        currentCoroutineContext().ensureActive()
        progress(SyncProgress(SyncPhase.INDEX, i + 1, queue.size, entry.local.path))
        val problem = imports.problem(entry)
        if (problem != null) {
          rejected[entry] = Note(entry.local.path, problem)
          return@forEachIndexed
        }
        val indexed = try {
          val local = phone.index(entry)
          if (local.path != entry.local.path || local.uri != entry.local.uri) throw PhoneFailure("source_changed")
          if (entry.source.kind == "audio" && local.mediaId == null) return@forEachIndexed
          entry.copy(local = local)
        } catch (failure: PhoneFailure) {
          if (failure.reason in setOf("source_changed", "target_conflict", "blocked_path", "unsafe_path",
              "unmatched_lyrics", "invalid_audio", "invalid_lyrics", "length_mismatch")) {
            rejected[entry] = Note(entry.local.path, failure.reason)
          }
          return@forEachIndexed
        } catch (_: IOException) {
          return@forEachIndexed
        }
        onIndexed(indexed)
        committed[entry] = indexed
      }
    } finally {
      if (committed.isNotEmpty() || rejected.isNotEmpty()) {
        write(read().finishIndex(committed, rejected))
      }
    }
    return read()
  }
}
