package remix.myplayer.sync

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.Serializable

/** All paths are relative to the selected tree. A blocked directory covers its descendants. */
data class PhoneSnapshot(
  val files: List<SyncFile>, val occupied: Set<String>, val blocked: Set<String>,
  val freeBytes: Long, val complete: Boolean, val issues: List<RemoteIssue> = emptyList()
) {
  override fun toString() = "PhoneSnapshot(complete=$complete, files=${files.size}, issues=${issues.size})"
}

@Serializable
data class Published(
  val path: String, val uri: String, val mediaId: Long? = null, val absolutePath: String? = null
) {
  override fun toString() = "Published(mediaId=$mediaId)"
}

class PhoneFailure(val reason: String) : IOException("APlayer storage ($reason)")

interface PhoneLibrary {
  suspend fun scan(progress: (Int) -> Unit): PhoneSnapshot
  fun open(file: SyncFile): InputStream
  suspend fun save(file: SyncFile, path: String, copy: suspend (OutputStream) -> Unit): Published
  suspend fun index(file: Published): Published
}
