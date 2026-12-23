package remix.myplayer.sync

import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LanClientDesktopTest {
  @get:Rule val temporary = TemporaryFolder()

  /** Optional integration with the locally published Windows service and repository fixtures. */
  @Test(timeout = 60_000)
  fun pairsReadsAndChecksFilesFromWindows() = runBlocking {
    val desktop = File("../desktop").absoluteFile
    val executable = File(desktop, "dist/win-x64/APlayer.Sync.exe")
    assumeTrue(System.getProperty("os.name").orEmpty().startsWith("Windows") && executable.isFile)
    val music = temporary.newFolder("music")
    val state = temporary.newFolder("state")
    val sample = File(desktop, "APlayer.Library.Tests/Fixtures/tone.flac")
    val song = sample.copyTo(File(music, "曲目.mp3"))
    File(music, "曲目.lrc").writeText("[00:01.00]测试\n")
    val process = ProcessBuilder(
      executable.path, "--headless", "--library", music.path, "--state", state.path,
      "--port", "0", "--pair-stdout"
    ).start()
    try {
      val launch = process.inputStream.bufferedReader().readLine() ?: error("Service did not start")
      val hello = runCatching { Json.parseToJsonElement(launch).jsonObject }.getOrNull()
        ?: error("Invalid service greeting")
      val address = URI(hello.getValue("address").jsonPrimitive.content)
      assertEquals("127.0.0.1", address.host)
      val client = LanClient()
      val host = hello.getValue("hostName").jsonPrimitive.content
      val expected = hello.getValue("sha256").jsonPrimitive.content.lowercase()
      val endpoint = client.inspect(address.host, address.port, host)
      assertEquals(expected, endpoint.sha256)
      val code = hello.getValue("pairing").jsonObject.getValue("code").jsonPrimitive.content
      val ticket = PairTicket(endpoint, code)
      expectFailure("certificate_mismatch") {
        client.pair(ticket.copy(endpoint = endpoint.copy(sha256 = "0".repeat(64))), "test")
      }
      val computer = client.pair(ticket, "测试手机")
      expectFailure("invalid_or_expired_code", 401) { client.pair(ticket, "second") }
      val remote = client.connect(computer)
      val status = remote.status()
      assertTrue(status.complete)
      assertEquals(1, status.audioCount)
      assertEquals(1, status.lyricsCount)
      assertFalse(status.receiveEnabled)
      val manifest = remote.manifest(status.version)
      val audio = manifest.files.single { it.kind == "audio" }
      assertEquals("曲目.flac", audio.targetPath)
      assertEquals(audio.id, manifest.files.single { it.kind == "lyrics" }.audioId)
      val output = ByteArrayOutputStream()
      val progress = mutableListOf<Long>()
      remote.download(audio, status.version, output) { progress.add(it) }
      assertEquals(song.length(), progress.last())
      assertArrayEquals(sample.readBytes(), output.toByteArray())
      expectFailure("digest_mismatch") {
        remote.download(audio.copy(sha256 = "0".repeat(64)), status.version, ByteArrayOutputStream()) {}
      }
      expectFailure("length_mismatch") {
        remote.download(audio.copy(size = audio.size + 1), status.version, ByteArrayOutputStream()) {}
      }
      expectFailure("receive_not_authorized", 403) {
        remote.approve(status.version, listOf(Proposal("other.flac", audio.size, audio.sha256)))
      }
      expectFailure("check_library_again", 409) { remote.manifest("older") }
      expectFailure("invalid_device", 401) { client.connect(computer.copy(token = "0".repeat(64))).status() }
    } finally {
      process.outputStream.close()
      if (!process.waitFor(10, TimeUnit.SECONDS)) {
        process.destroyForcibly().waitFor()
        error("Service did not shut down")
      }
    }
  }
}

internal suspend fun expectFailure(code: String, status: Int = 0, block: suspend () -> Unit) {
  try {
    block()
    error("Expected a remote failure")
  } catch (e: RemoteFailure) {
    assertEquals(status, e.status)
    assertEquals(code, e.code)
  }
}
