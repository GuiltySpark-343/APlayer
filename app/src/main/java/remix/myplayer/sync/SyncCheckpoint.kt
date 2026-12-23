package remix.myplayer.sync

import kotlinx.serialization.Serializable

/** Counts include LRC files. A checkpoint describes an interrupted run, never an authorization. */
@Serializable
data class TransferCheckpoint(
  val mode: SyncMode,
  val phase: SyncPhase,
  val downloaded: Int,
  val downloadsLeft: Int,
  val uploaded: Int,
  val uploadsLeft: Int,
  val restoreIds: Set<String>? = null
) {
  fun downloadedOne() = copy(
    downloaded = downloaded + 1, downloadsLeft = (downloadsLeft - 1).coerceAtLeast(0),
    phase = nextPhase(downloadsLeft - 1, uploadsLeft)
  )

  fun uploadedOne() = copy(
    uploaded = uploaded + 1, uploadsLeft = (uploadsLeft - 1).coerceAtLeast(0),
    phase = nextPhase(0, uploadsLeft - 1)
  )

  fun recheck(plan: SyncPlan, batch: PendingBatch?, remote: Manifest): TransferCheckpoint {
    // The server may have accepted the last slot just before the response was lost.
    val received = if (batch == null) uploaded else {
      val actual = remote.files.associate { it.relativePath to it.sha256 }
      batch.slots.count { actual[it.path] == it.file.sha256 }
    }
    return copy(
      downloadsLeft = plan.receiving(mode, restoreIds).size,
      uploaded = received,
      uploadsLeft = if (mode == SyncMode.JOIN) plan.uploads.size else 0
    )
  }

  companion object {
    fun nextPhase(down: Int, up: Int) = when {
      down > 0 -> SyncPhase.DOWNLOAD
      up > 0 -> SyncPhase.UPLOAD
      else -> SyncPhase.INDEX
    }
  }
}

internal fun SyncPlan.receiving(mode: SyncMode, ids: Set<String>?) =
  if (mode != SyncMode.RESTORE) downloads else restore.filter { item ->
    ids == null || item.file.id in ids || item.file.audioId in ids
  }

/** Reuse one complete physical scan for the whole batch, including offline index refresh. */
internal class LocalImports(private val phone: PhoneSnapshot) {
  private val files = phone.files.associateBy { it.relativePath }
  private val owners = phone.files.filter { it.kind == "audio" }
    .groupBy { it.relativePath.substringBeforeLast('.').key() }

  fun problem(entry: ImportEntry): String? {
    val path = entry.local.path
    val source = entry.source
    if (phone.issues.any { it.relativePath == path && it.code in setOf("invalid_audio", "invalid_lyrics") }) {
      return "source_changed"
    }
    if (phone.blocked.any { path.equals(it, true) || path.startsWith("$it/", true) }) return "blocked_path"
    val local = files[path] ?: return if (path in phone.occupied || path in phone.directories) "source_changed"
      else "removed"
    if (local.kind != source.kind || local.size != source.size || local.sha256 != source.sha256) {
      return "source_changed"
    }
    if (source.kind == "lyrics") {
      val owner = owners[path.substringBeforeLast('.').key()]?.singleOrNull()
      if (owner == null || owner.id != local.audioId || owner.sha256 != entry.audioHash) return "unmatched_lyrics"
    }
    return null
  }
}
