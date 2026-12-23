package remix.myplayer.sync.net

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okio.ByteString.Companion.toByteString
import remix.myplayer.sync.Endpoint
import remix.myplayer.sync.RemoteFailure

private const val CONNECT_SECONDS = 8L

private fun X509Certificate.pin() = encoded.toByteString().sha256().hex()

private class ServiceTrust(private val host: String, private val expected: String?) : X509TrustManager {
  override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
    throw CertificateException()
  }

  override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

  override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
    val leaf = chain.firstOrNull() ?: throw CertificateException()
    leaf.checkValidity()
    // Require the exact DNS SAN. A wildcard or a matching CN alone is insufficient.
    if (leaf.subjectAlternativeNames?.any { it[0] == 2 && it[1] == host } != true ||
      (expected != null && !leaf.pin().equals(expected, ignoreCase = true))) {
      throw CertificateException()
    }
  }

  fun socketFactory() = SSLContext.getInstance("TLS").apply {
    init(null, arrayOf(this@ServiceTrust), null)
  }.socketFactory
}

/** Run blocking I/O off the caller thread. Wait for it to exit before returning caller-owned streams. */
internal suspend fun <T> network(cancel: () -> Unit, operation: () -> T): T =
  withContext(Dispatchers.IO) {
    suspendCancellableCoroutine { continuation ->
      continuation.invokeOnCancellation { cancel() }
      if (continuation.isActive) continuation.resumeWith(runCatching {
        try {
          operation()
        } catch (e: IOException) {
          if (e is SSLHandshakeException || e is SSLPeerUnverifiedException) {
            throw RemoteFailure(0, "certificate_mismatch")
          }
          throw e
        }
      })
    }
  }

/** An isolated TLS handshake for manual verification. No HTTP client ever uses this trust manager. */
internal suspend fun inspectCertificate(address: String, port: Int, host: String): Endpoint {
  val ip = localAddress(address, port, host)
  return Socket(Proxy.NO_PROXY).use { raw ->
    network(cancel = { runCatching { raw.close() } }) {
      raw.soTimeout = (CONNECT_SECONDS * 1000).toInt()
      raw.connect(InetSocketAddress(ip, port), raw.soTimeout)
      val factory = ServiceTrust(host, null).socketFactory()
      (factory.createSocket(raw, host, port, true) as SSLSocket).use { socket ->
        socket.startHandshake()
        val leaf = socket.session.peerCertificates.first() as X509Certificate
        Endpoint(address, port, host, leaf.pin())
      }
    }
  }
}

internal fun pinnedClient(endpoint: Endpoint): OkHttpClient {
  val ip = localAddress(endpoint.address, endpoint.port, endpoint.host)
  verify(fingerprint.matches(endpoint.sha256), "invalid_endpoint")
  val trust = ServiceTrust(endpoint.host, endpoint.sha256)
  return OkHttpClient.Builder()
    .proxy(Proxy.NO_PROXY)
    .dns(object : Dns {
      override fun lookup(hostname: String): List<InetAddress> {
        if (hostname != endpoint.host) throw UnknownHostException()
        return listOf(ip)
      }
    })
    .sslSocketFactory(trust.socketFactory(), trust)
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
    .readTimeout(90, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .callTimeout(30, TimeUnit.MINUTES)
    .build()
}
