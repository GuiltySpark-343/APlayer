package remix.myplayer.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LanClientHttpsTest {
  private val server = LanClientLoopback(tls.first)
  private val endpoint = Endpoint("127.0.0.1", server.port, HOST, tls.second)
  private val computer = Computer(endpoint, LIBRARY, "2".repeat(32), "3".repeat(64))
  private val client = LanClient()
  private val remote by lazy { client.connect(computer) }
  private val bytes = ByteArray(132_001) { it.toByte() }
  private val song = SyncFile(
    digest("2027/A.mp3".toByteArray()), "2027/A.mp3", "2027/A.mp3",
    "audio", "mp3", bytes.size.toLong(), digest(bytes)
  )
  private val item = Proposal(song.targetPath, song.size, song.sha256)
  private val batch = "4".repeat(32)
  private val status = RemoteStatus(LIBRARY, "v +/#", true, 1, 0, 1000, false)
  private val manifest = Manifest(LIBRARY, status.version, true, listOf(song))

  @After fun stop() = server.close()

  @Test fun expiredCertificateIsNeverDisplayedOrTrustedEvenWithCorrectPin() = runBlocking {
    val (context, pin) = identity("-2d")
    val expired = LanClientLoopback(context)
    val requests = AtomicInteger()
    try {
      expired.handle("/") { exchange ->
        requests.incrementAndGet()
        exchange.reply(Json.encodeToString(status))
      }
      val address = endpoint.copy(port = expired.port, sha256 = pin)
      expectFailure("certificate_mismatch") { client.inspect(address.address, address.port, HOST) }
      expectFailure("certificate_mismatch") { client.connect(computer.copy(endpoint = address)).status() }
      assertEquals(0, requests.get())
    } finally {
      expired.close()
    }
  }

  @Test fun neverReplaysApprovalEvenIfServerAsksForAnImmediateRetry() = runBlocking {
    val requests = AtomicInteger()
    server.handle("/v1/merge") { exchange ->
      requests.incrementAndGet()
      exchange.reply("""{"error":"service_error"}""", 503)
    }
    expectFailure("service_error", 503) { remote.approve(status.version, listOf(item)) }
    assertEquals(1, requests.get())
  }

  @Test fun inspectionIsTlsOnlyAndPinAndHostGateEveryHttpRequest() = runBlocking {
    val requests = AtomicInteger()
    server.handle("/") { exchange ->
      requests.incrementAndGet()
      exchange.reply(Json.encodeToString(status))
    }
    assertEquals(endpoint, client.inspect(endpoint.address, endpoint.port, HOST))
    expectFailure("certificate_mismatch") { client.inspect(endpoint.address, endpoint.port, "aplayer-000000000000.local") }
    val fake = endpoint.copy(sha256 = "0".repeat(64))
    expectFailure("certificate_mismatch") { client.pair(PairTicket(fake, "00123456"), "test") }
    expectFailure("certificate_mismatch") { client.connect(computer.copy(endpoint = fake)).status() }
    assertEquals(0, requests.get())
    assertEquals(status, remote.status())
    assertEquals(1, requests.get())
  }

  @Test fun pairKeepsLeadingZerosAndNeverAttachesAuthorization() = runBlocking {
    val infoCount = AtomicInteger()
    server.handle("/v1/") { exchange ->
      if (exchange.requestURI.path == "/v1/info") {
        val version = if (infoCount.incrementAndGet() == 1) 2 else 1
        exchange.reply("""{"service":"APlayer","apiVersion":$version}""")
        return@handle
      }
      val json = Json.parseToJsonElement(exchange.requestBody.reader().readText()).jsonObject
      val valid = exchange.requestMethod == "POST" && exchange.requestURI.path == "/v1/pair" &&
        exchange.requestHeaders["Authorization"] == null &&
        json["code"]?.jsonPrimitive?.content == "00123456" && json["name"]?.jsonPrimitive?.content == "手机"
      exchange.reply("""{"libraryId":"$LIBRARY","deviceId":"${computer.deviceId}","token":"${computer.token}"}""",
        if (valid) 200 else 400)
    }
    val ticket = PairTicket(endpoint, "00123456")
    expectFailure("invalid_device_name") { client.pair(ticket, "\n") }
    expectFailure("protocol_error") { client.pair(ticket, "test") }
    assertEquals(computer, client.pair(ticket, " 手机 "))
  }

  @Test fun refusesRedirectsUnexpectedJsonSizesAndLibraryChanges() = runBlocking {
    val count = AtomicInteger()
    server.handle("/v1/status") { exchange ->
      when (count.incrementAndGet()) {
        1 -> {
          exchange.reply("", 302, location = "/v1/status")
        }
        2 -> exchange.reply(Json.encodeToString(status.copy(libraryId = "b".repeat(32))))
        3 -> exchange.reply(" ".repeat(200_000) + Json.encodeToString(status), chunked = true)
        4 -> exchange.reply(Json.encodeToString(status.copy(merge = Receipt(batch, listOf(0, 0), 1))))
        else -> exchange.reply("no body", 401)
      }
    }
    expectFailure("http_error", 302) { remote.status() }
    assertEquals(1, count.get())
    expectFailure("library_changed") { remote.status() }
    expectFailure("response_too_large") { remote.status() }
    expectFailure("invalid_receipt") { remote.status() }
    expectFailure("http_error", 401) { remote.status() }
  }

  @Test fun checksManifestPathsFileIdsDigestsReferencesAndSnapshotVersion() = runBlocking {
    val lyric = song.copy(id = "b".repeat(64), relativePath = "2027/B.lrc", targetPath = "2027/B.lrc",
      kind = "lyrics", format = "lrc", audioId = song.id)
    val invalidFiles = listOf(
      listOf(song.copy(id = "../audio")),
      listOf(song.copy(relativePath = "/a.mp3")),
      listOf(song.copy(targetPath = "../file.mp3")),
      listOf(song.copy(relativePath = "2027/A.lrc")),
      listOf(song.copy(sha256 = "bad")),
      listOf(song.copy(size = -1)),
      listOf(lyric), // Missing audio reference.
      listOf(song, lyric), // A is present, but the lyric belongs to B.
      listOf(song, song)
    )
    val responses = (invalidFiles.map { manifest.copy(files = it) } + listOf(
      manifest.copy(version = "different"), manifest.copy(libraryId = "a".repeat(32)), manifest
    )).iterator()
    server.handle("/v1/manifest") { exchange ->
      val valid = exchange.requestURI.query == "version=" + status.version &&
        exchange.requestHeaders["Authorization"] == "Bearer ${computer.token}"
      exchange.reply(Json.encodeToString(responses.next()), if (valid) 200 else 400)
    }
    repeat(invalidFiles.size) { expectFailure("invalid_manifest") { remote.manifest(status.version) } }
    expectFailure("check_library_again", 409) { remote.manifest(status.version) }
    expectFailure("library_changed") { remote.manifest(status.version) }
    assertEquals(manifest, remote.manifest(status.version))
  }

  @Test fun checksBytesAndLeavesDownloadStreamOpen() = runBlocking {
    val requests = AtomicInteger()
    server.handle("/v1/files/" + song.id) { exchange ->
      val data = when (requests.incrementAndGet()) {
        1 -> bytes.copyOf(bytes.size - 1)
        2 -> bytes.copyOf(bytes.size + 1)
        3 -> ByteArray(bytes.size)
        else -> bytes
      }
      exchange.reply(data)
    }
    val output = object : ByteArrayOutputStream() {
      override fun close() = error("Must not close caller stream")
    }
    expectFailure("length_mismatch") { remote.download(song, status.version, output) {} }
    expectFailure("length_mismatch") { remote.download(song, status.version, output) {} }
    expectFailure("digest_mismatch") { remote.download(song, status.version, output) {} }
    output.reset()
    val progress = mutableListOf<Long>()
    remote.download(song, status.version, output) { progress.add(it) }
    assertTrue(progress.zipWithNext().all { (a, b) -> a < b })
    assertEquals(song.size, progress.last())
    assertTrue(bytes.contentEquals(output.toByteArray()))
  }

  @Test fun confirmsFixedListPutsRawKnownLengthAndChecksReceiptAndCancellation() = runBlocking {
    val receipt = Receipt(batch, emptyList(), 1)
    val received = receipt.copy(completed = listOf(0))
    server.handle("/v1/merge") { exchange ->
      val valid = when (exchange.requestMethod) {
        "POST" -> {
          val request = Json.parseToJsonElement(exchange.requestBody.reader().readText()).jsonObject
          request["confirmed"]?.toString() == "true" &&
            request["files"] == Json.parseToJsonElement(Json.encodeToString(listOf(item))) &&
            request["version"]?.jsonPrimitive?.content == status.version &&
            request["libraryId"]?.jsonPrimitive?.content == LIBRARY
        }
        "PUT" -> exchange.requestURI.path == "/v1/merge/$batch/0" &&
          exchange.requestHeaders["Content-Length"] == song.size.toString() &&
          exchange.requestHeaders["Transfer-Encoding"] == null && exchange.requestBody.readBytes().contentEquals(bytes)
        "DELETE" -> exchange.requestURI.path == "/v1/merge/$batch"
        else -> false
      }
      when {
        !valid -> exchange.reply("", 400)
        exchange.requestMethod == "POST" -> exchange.reply(Json.encodeToString(receipt))
        exchange.requestMethod == "PUT" -> exchange.reply(Json.encodeToString(received))
        else -> exchange.reply("", 204)
      }
    }
    assertEquals(receipt, remote.approve(status.version, listOf(item)))
    val input = object : ByteArrayInputStream(bytes) {
      override fun close() = error("Must not close caller stream")
    }
    val progress = mutableListOf<Long>()
    assertEquals(received, remote.upload(batch, 0, input, item) { progress.add(it) })
    assertTrue(progress.zipWithNext().all { (a, b) -> a < b })
    assertEquals(song.size, progress.last())
    remote.cancel(batch)
  }

  @Test fun checksUploadDataAndIdentifiersBeforeAcceptingProgress() = runBlocking {
    server.handle("/v1/merge") { exchange ->
      exchange.requestBody.readBytes()
      exchange.reply(Json.encodeToString(Receipt("f".repeat(32), listOf(0), 1)))
    }
    expectFailure("invalid_request") { remote.cancel("../batch") }
    expectFailure("invalid_request") { remote.upload(batch, -1, bytes.inputStream(), item) {} }
    expectFailure("invalid_request") { remote.approve("v", listOf(item.copy(relativePath = "c:/song.mp3"))) }
    expectFailure("digest_mismatch") { remote.upload(batch, 0, ByteArray(bytes.size).inputStream(), item) {} }
    expectFailure("length_mismatch") { remote.upload(batch, 0, bytes.copyOf(1).inputStream(), item) {} }
    expectFailure("length_mismatch") { remote.upload(batch, 0, (bytes + 1).inputStream(), item) {} }
    expectFailure("invalid_receipt") { remote.upload(batch, 0, bytes.inputStream(), item) {} }
  }

  @Test(timeout = 15_000) fun cancellationInterruptsAWaitingHttpCall() = runBlocking {
    val ready = CompletableDeferred<Unit>()
    val finish = CountDownLatch(1)
    server.handle("/v1/status") {
      ready.complete(Unit)
      finish.await(10, TimeUnit.SECONDS)
    }
    val job = launch { remote.status() }
    try {
      withTimeout(5_000) { ready.await() }
      withTimeout(2_000) { job.cancelAndJoin() }
    } finally {
      finish.countDown()
    }
    assertTrue(job.isCancelled)
  }

  private companion object {
    const val LIBRARY = "0123456789abcdef0123456789abcdef"
    const val HOST = "aplayer-0123456789ab.local"
    fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
      .joinToString("") { "%02x".format(it) }

    // keytool comes with the test JDK. Generate a fresh server identity solely for this JVM.
    val tls by lazy { identity("-1H") }

    fun identity(start: String): Pair<SSLContext, String> {
      val store = File.createTempFile("lan-test", ".p12")
      check(store.delete())
      try {
        val keytool = File(System.getProperty("java.home"), "bin/keytool")
        val process = ProcessBuilder(
          keytool.path, "-genkeypair", "-alias", "test", "-keyalg", "RSA", "-keysize", "2048",
          "-keystore", store.path, "-storetype", "PKCS12", "-storepass", "fixture",
          "-dname", "CN=$HOST", "-ext", "SAN=DNS:$HOST", "-startdate", start, "-validity", "1"
        ).start()
        if (!process.waitFor(15, TimeUnit.SECONDS)) process.destroyForcibly().waitFor()
        check(process.exitValue() == 0)
        val keyStore = KeyStore.getInstance("PKCS12")
        val pass = "fixture".toCharArray()
        store.inputStream().use { keyStore.load(it, pass) }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keys.init(keyStore, pass)
        // The fixture models a desktop server. Robolectric also installs Android's Conscrypt
        // in this JVM, so keep the server provider independent of the order tests run in.
        val context = SSLContext.getInstance("TLS", "SunJSSE").apply { init(keys.keyManagers, null, null) }
        return context to digest(keyStore.getCertificate("test").encoded)
      } finally {
        store.delete()
      }
    }
  }
}
