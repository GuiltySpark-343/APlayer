package remix.myplayer.sync

import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import javax.net.ssl.SSLContext
import kotlin.concurrent.thread
import okio.buffer
import okio.sink
import okio.source

/** One HTTP/1.1 exchange per TLS connection. Only used with synthetic loopback requests. */
internal class LanClientLoopback(context: SSLContext) {
  private val socket = context.serverSocketFactory.createServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
  val port = socket.localPort
  private var worker: Thread? = null
  @Volatile private var workerFailure: Throwable? = null

  fun handle(path: String, reply: (Exchange) -> Unit) {
    worker = thread(isDaemon = true, name = "APlayer-test-TLS") {
      while (!socket.isClosed) {
        try {
          socket.accept().use { connection ->
            connection.soTimeout = 5_000
            val request = Exchange(connection)
            check(request.requestURI.path.startsWith(path))
            reply(request)
          }
        } catch (_: IOException) {
          // Deliberately failed handshakes, interrupted uploads and inspection have no full request.
        } catch (failure: Throwable) {
          workerFailure = failure
          socket.close()
        }
      }
    }
  }

  fun close() {
    socket.close()
    worker?.join(1_000)
    workerFailure?.let { throw AssertionError("Loopback fixture stopped", it) }
  }

  class Exchange(private val socket: Socket) {
    private val input = socket.source().buffer()
    private val start = input.readUtf8LineStrict().split(" ")
    val requestMethod = start[0]
    val requestURI = URI(start[1])
    val requestHeaders = sortedMapOf<String, String>(String.CASE_INSENSITIVE_ORDER).apply {
      while (true) {
        val line = input.readUtf8LineStrict()
        if (line.isEmpty()) break
        put(line.substringBefore(":"), line.substringAfter(":").trim())
      }
    }
    val requestBody = input.readByteArray(requestHeaders["Content-Length"]?.toLong() ?: 0).inputStream()

    fun reply(body: String, code: Int = 200, chunked: Boolean = false, location: String? = null) =
      reply(body.encodeToByteArray(), code, chunked, location)

    fun reply(data: ByteArray, code: Int = 200, chunked: Boolean = true, location: String? = null) {
      val output = socket.sink().buffer()
      output.writeUtf8("HTTP/1.1 $code Response\r\nConnection: close\r\nContent-Type: application/json\r\n")
      if (code == 503) output.writeUtf8("Retry-After: 0\r\n")
      if (location != null) output.writeUtf8("Location: $location\r\n")
      if (chunked) {
        output.writeUtf8("Transfer-Encoding: chunked\r\n\r\n")
          .writeHexadecimalUnsignedLong(data.size.toLong()).writeUtf8("\r\n")
          .write(data).writeUtf8("\r\n0\r\n\r\n")
      } else {
        output.writeUtf8("Content-Length: ${data.size}\r\n\r\n").write(data)
      }
      output.flush()
    }
  }
}
