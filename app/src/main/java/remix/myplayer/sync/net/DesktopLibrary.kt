package remix.myplayer.sync.net

import java.io.InputStream
import java.io.OutputStream
import java.net.ProtocolException
import java.security.MessageDigest
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import okio.ByteString.Companion.toByteString
import remix.myplayer.sync.Computer
import remix.myplayer.sync.Manifest
import remix.myplayer.sync.Proposal
import remix.myplayer.sync.Receipt
import remix.myplayer.sync.RemoteFailure
import remix.myplayer.sync.RemoteLibrary
import remix.myplayer.sync.RemoteStatus
import remix.myplayer.sync.SyncFile

internal class DesktopLibrary(computer: Computer) : RemoteLibrary {
  private val api = Transport(computer.endpoint, computer.token)
  private val library = computer.libraryId

  override suspend fun status(): RemoteStatus {
    val status = api.json<RemoteStatus>(api.request("status"))
    verify(status.libraryId == library, "library_changed")
    verify(validVersion(status.version) && status.audioCount >= 0 && status.lyricsCount >= 0 &&
      status.freeBytes >= 0 && status.issueCount >= 0)
    status.merge?.validate()
    return status
  }

  override suspend fun manifest(version: String): Manifest {
    val manifest = api.json<Manifest>(api.request("manifest", version), 16 * 1024 * 1024)
    manifest.validate(library, version)
    return manifest
  }

  override suspend fun download(file: SyncFile, version: String, output: OutputStream, progress: (Long) -> Unit) {
    file.validate()
    val context = currentCoroutineContext()
    api.execute(api.request("files/${file.id}", version)) { response ->
      val body = response.body ?: throw RemoteFailure(0, "length_mismatch")
      verify(body.contentLength() == -1L || body.contentLength() == file.size, "length_mismatch")
      try {
        copyVerified(body.byteStream(), output, file.size, file.sha256, context, progress)
      } catch (_: ProtocolException) {
        throw RemoteFailure(0, "length_mismatch")
      }
    }
  }

  @Serializable
  private class MergeRequest(
    val libraryId: String, val version: String, val confirmed: Boolean, val files: List<Proposal>
  )

  override suspend fun approve(version: String, files: List<Proposal>): Receipt {
    verify(validVersion(version) && files.size in 1..4096, "invalid_request")
    files.forEach { it.validate() }
    val limit = 4 * 1024 * 1024
    verify(files.sumOf { it.relativePath.length } <= limit, "invalid_request")
    val body = jsonBody(MergeRequest(library, version, true, files), limit)
    val receipt = api.json<Receipt>(api.request("merge").post(body))
    receipt.validate()
    verify(receipt.total == files.size && receipt.completed.isEmpty(), "invalid_receipt")
    return receipt
  }

  override suspend fun upload(
    batch: String, slot: Int, source: InputStream, item: Proposal, progress: (Long) -> Unit
  ): Receipt {
    verify(batchId.matches(batch) && slot in 0..4095, "invalid_request")
    item.validate()
    val context = currentCoroutineContext()
    val body = object : RequestBody() {
      override fun contentType() = "application/octet-stream".toMediaType()
      override fun contentLength() = item.size
      override fun isOneShot() = true
      override fun writeTo(sink: BufferedSink) {
        copyVerified(source, sink.outputStream(), item.size, item.sha256, context, progress)
      }
    }
    val receipt = api.json<Receipt>(api.request("merge/$batch/$slot").put(body))
    receipt.validate()
    verify(receipt.id == batch && slot in receipt.completed, "invalid_receipt")
    return receipt
  }

  override suspend fun cancel(batch: String) {
    verify(batchId.matches(batch), "invalid_request")
    api.execute(api.request("merge/$batch").delete(OneShotBody()), 204) {}
  }
}

private fun copyVerified(
  source: InputStream, output: OutputStream, size: Long, sha256: String,
  context: CoroutineContext, progress: (Long) -> Unit
) {
  val digest = MessageDigest.getInstance("SHA-256")
  val buffer = ByteArray(64 * 1024)
  var copied = 0L
  while (copied < size) {
    context.ensureActive()
    val count = source.read(buffer, 0, minOf(size - copied, buffer.size.toLong()).toInt())
    verify(count > 0, "length_mismatch")
    digest.update(buffer, 0, count)
    copied += count
    // Withhold the last block until the entire input matches the confirmed snapshot.
    if (copied == size) {
      verify(source.read() == -1, "length_mismatch")
      verify(digest.digest().toByteString().hex() == sha256, "digest_mismatch")
    }
    context.ensureActive()
    output.write(buffer, 0, count)
    progress(copied)
  }
}
