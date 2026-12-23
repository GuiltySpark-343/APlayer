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
    val history = read()
    return Inspection(scope, status, remote, mobile, SyncPlanner.compare(remote, mobile, history), history)
  }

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
    val downloads = if (mode == SyncMode.RESTORE) {
      plan.restore.filter { item ->
        restoreIds == null || item.file.id in restoreIds || item.file.audioId in restoreIds
      }
    } else plan.downloads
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
    var added = if (previous.interrupted) previous.additions else previous.indexing
    write(previous.copy(interrupted = true, problem = null, additions = added))
    try {
      downloads.forEachIndexed { i, item ->
        currentCoroutineContext().ensureActive()
        val report = reporter(SyncPhase.DOWNLOAD, i, downloads.size, item)
        val published = phone.save(item.file, item.path) { stream ->
          remote.download(item.file, checked.version, stream, report)
        }
        val entry = ImportEntry(item.file, published)
        added = added + entry
        val latest = read().record(listOf(item.file), false, preview.remote.files)
        write(latest.copy(indexing = latest.indexing + entry, additions = added))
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
        }
      }

      refreshIndex()
      currentCoroutineContext().ensureActive()
      val fresh = if (first || downloads.isNotEmpty()) {
        progress(SyncProgress(SyncPhase.VERIFY))
        val after = status()
        if (after.libraryId != preview.status.libraryId) throw SyncProblem("check_again")
        val list = if (after.version == preview.remote.version) preview.remote else manifest(after)
        val now = scan()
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
      val completed = observed.copy(batch = null, interrupted = false, problem = null)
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
    val queue = read().indexing
    val committed = mutableMapOf<ImportEntry, ImportEntry>()
    try {
      queue.forEachIndexed { i, entry ->
        currentCoroutineContext().ensureActive()
        progress(SyncProgress(SyncPhase.INDEX, i + 1, queue.size, entry.local.path))
        val indexed = try {
          if (entry.source.kind == "audio") {
            val local = phone.index(entry.local)
            if (local.mediaId == null) return@forEachIndexed
            entry.copy(local = local)
          } else entry
        } catch (_: IOException) {
          return@forEachIndexed
        }
        onIndexed(indexed)
        committed[entry] = indexed
      }
    } finally {
      if (committed.isNotEmpty()) {
        val latest = read()
        write(latest.copy(
          indexing = latest.indexing.filterNot { it in committed },
          additions = latest.additions.map { committed[it] ?: it }
        ))
      }
    }
    return read()
  }
}
