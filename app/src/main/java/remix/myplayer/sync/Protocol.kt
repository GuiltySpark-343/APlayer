package remix.myplayer.sync

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.Serializable

@Serializable
data class Endpoint(val address: String, val port: Int, val host: String, val sha256: String)

@Serializable
data class Computer(
  val endpoint: Endpoint,
  val libraryId: String,
  val deviceId: String,
  val token: String
) {
  override fun toString() = "Computer(libraryId=$libraryId, deviceId=$deviceId)"
}

data class PairTicket(val endpoint: Endpoint, val code: String) {
  override fun toString() = "PairTicket(host=${endpoint.host})"
}

@Serializable
data class SyncFile(
  val id: String, val relativePath: String, val targetPath: String,
  val kind: String, val format: String, val size: Long, val sha256: String,
  val title: String? = null, val artist: String? = null, val album: String? = null,
  val durationMs: Long? = null, val audioId: String? = null
)

@Serializable
data class Receipt(val id: String, val completed: List<Int>, val total: Int)

@Serializable
data class RemoteStatus(
  val libraryId: String, val version: String, val complete: Boolean, val audioCount: Int,
  val lyricsCount: Int, val freeBytes: Long, val receiveEnabled: Boolean,
  val receiving: Boolean = false, val merge: Receipt? = null, val issueCount: Int = 0
)

@Serializable
data class RemoteIssue(val relativePath: String, val code: String)

@Serializable
data class Manifest(
  val libraryId: String, val version: String, val complete: Boolean, val files: List<SyncFile>,
  val issues: List<RemoteIssue> = emptyList()
) {
  override fun toString() = "Manifest(complete=$complete, files=${files.size}, issues=${issues.size})"
}

@Serializable
data class Proposal(val relativePath: String, val size: Long, val sha256: String)

/** A status of zero denotes a local validation or protocol failure. */
class RemoteFailure(val status: Int, val code: String) : IOException("APlayer sync ($status, $code)")

/** Progress is cumulative for one file. Streams remain owned by the caller. */
interface RemoteLibrary {
  suspend fun status(): RemoteStatus
  suspend fun manifest(version: String): Manifest
  suspend fun download(file: SyncFile, version: String, output: OutputStream, progress: (Long) -> Unit)
  suspend fun approve(version: String, files: List<Proposal>): Receipt
  suspend fun upload(batch: String, slot: Int, source: InputStream, item: Proposal, progress: (Long) -> Unit): Receipt
  suspend fun cancel(batch: String)
}
