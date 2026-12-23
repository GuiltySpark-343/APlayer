package remix.myplayer.sync.net

import java.io.IOException
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import remix.myplayer.sync.Endpoint
import remix.myplayer.sync.RemoteFailure

private val json = Json { ignoreUnknownKeys = true }
private val errorCode = Regex("[a-z][a-z_]{0,47}")

@Serializable
private class ErrorBody(val error: String)

// A 503 with Retry-After: 0 can otherwise replay a mutation even with connection retries disabled.
internal class OneShotBody(
  private val data: ByteArray = ByteArray(0), private val type: MediaType? = null
) : RequestBody() {
  override fun isOneShot() = true
  override fun contentLength() = data.size.toLong()
  override fun contentType() = type
  override fun writeTo(sink: BufferedSink) {
    sink.write(data)
  }
}

internal inline fun <reified T> jsonBody(value: T, limit: Int): RequestBody {
  val data = Json.encodeToString(value).encodeToByteArray()
  verify(data.size <= limit, "invalid_request")
  return OneShotBody(data, "application/json".toMediaType())
}

/** Serialization errors can include the input and must not escape to UI or logs. */
internal inline fun <T> decode(code: String = "protocol_error", block: () -> T): T =
  try {
    block()
  } catch (_: IllegalArgumentException) {
    throw RemoteFailure(0, code)
  }

@OptIn(ExperimentalSerializationApi::class)
private inline fun <reified T> Response.readJson(limit: Int): T {
  val body = body ?: throw RemoteFailure(0, "protocol_error")
  verify(body.contentType()?.subtype == "json")
  val source = body.source()
  verify(body.contentLength() <= limit && !source.request(limit + 1L), "response_too_large")
  return decode { json.decodeFromStream<T>(source.inputStream()) }
}

internal class Transport(endpoint: Endpoint, private val token: String? = null) {
  private val client = pinnedClient(endpoint)
  private val base = HttpUrl.Builder()
    .scheme("https").host(endpoint.host).port(endpoint.port).addPathSegment("v1").build()

  fun request(path: String, version: String? = null): Request.Builder {
    val target = base.newBuilder().addPathSegments(path)
    if (version != null) {
      verify(validVersion(version), "invalid_request")
      target.addQueryParameter("version", version)
    }
    return Request.Builder().url(target.build()).apply {
      header("Accept-Encoding", "identity")
      if (token != null) header("Authorization", "Bearer $token")
    }
  }

  suspend inline fun <reified T> json(request: Request.Builder, limit: Int = 64 * 1024): T =
    execute(request) { it.readJson<T>(limit) }

  suspend fun <T> execute(request: Request.Builder, status: Int = 200, read: (Response) -> T): T {
    val call = client.newCall(request.build())
    return network(call::cancel) {
      call.execute().use { response ->
        if (response.code != status) {
          val error = try {
            response.readJson<ErrorBody>(4096).error.takeIf(errorCode::matches)
          } catch (_: IOException) {
            null
          }
          throw RemoteFailure(response.code, error ?: "http_error")
        }
        read(response)
      }
    }
  }
}
