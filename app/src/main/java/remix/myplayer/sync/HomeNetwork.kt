@file:Suppress("DEPRECATION")

package remix.myplayer.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import remix.myplayer.BuildConfig
import remix.myplayer.sync.net.localAddress

internal data class NearbyComputer(val address: String, val port: Int, val host: String) {
  val label get() = "$address:$port"

  companion object {
    private val service = Regex("APlayer-([a-f0-9]{12})(?: \\(\\d+\\))?", RegexOption.IGNORE_CASE)

    fun manual(input: String, name: String): NearbyComputer {
      val value = input.trim().removePrefix("https://").removeSuffix("/")
      val address = value.substringBefore(':')
      val port = value.substringAfter(':', "47321").toIntOrNull() ?: throw RemoteFailure(0, "invalid_endpoint")
      val host = name.trim().lowercase().removeSuffix(".")
      localAddress(address, port, host)
      return NearbyComputer(address, port, host)
    }

    fun serviceHost(instance: String): String? = service.matchEntire(instance)?.let {
      "aplayer-" + it.groupValues[1].lowercase() + ".local"
    }

    fun discovered(instance: String, ip: String, port: Int): NearbyComputer? {
      val host = serviceHost(instance) ?: return null
      return try {
        manual("$ip:$port", host)
      } catch (_: RemoteFailure) {
        null
      }
    }
  }
}

internal fun sameSubnet(address: String, local: String, prefix: Int): Boolean {
  if (prefix !in 1..32) return false
  fun number(ip: String): Int? {
    val bytes = ip.split('.')
    if (bytes.size != 4) return null
    var value = 0
    for (byte in bytes) {
      val n = byte.toIntOrNull() ?: return null
      if (n !in 0..255) return null
      value = (value shl 8) or n
    }
    return value
  }
  val diff = (number(address) ?: return false) xor (number(local) ?: return false)
  return diff ushr (32 - prefix) == 0
}

internal class HomeNetwork(context: Context) {
  private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
  private val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager

  fun check(address: String) {
    if (BuildConfig.DEBUG && address == "127.0.0.1") return
    val direct = connectivity.allNetworks.any { network ->
      val caps = connectivity.getNetworkCapabilities(network) ?: return@any false
      (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
        connectivity.getLinkProperties(network)?.linkAddresses?.any {
          val ip = it.address as? Inet4Address
          ip != null && sameSubnet(address, ip.hostAddress.orEmpty(), it.prefixLength)
        } == true
    }
    if (!direct) throw SyncProblem("same_wifi")
  }

  /** DNS-SD provides addresses only. TLS is still checked against the originally paired identity. */
  suspend fun discover(host: String? = null): List<NearbyComputer> {
    val manager = nsd ?: return emptyList()
    val services = ConcurrentHashMap<String, NsdServiceInfo>()
    val result = ConcurrentHashMap<String, NearbyComputer>()
    val listener = object : NsdManager.DiscoveryListener {
      override fun onDiscoveryStarted(type: String) = Unit
      override fun onDiscoveryStopped(type: String) = Unit
      override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
      override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
      override fun onServiceLost(info: NsdServiceInfo) {
        services.remove(info.serviceName)
      }
      override fun onServiceFound(info: NsdServiceInfo) {
        val name = NearbyComputer.serviceHost(info.serviceName) ?: return
        if (host == null || host == name) services[info.serviceName] = info
      }
    }
    try {
      manager.discoverServices("_aplayer-sync._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
      // Older Android versions accept only one resolve request at a time.
      val tried = mutableSetOf<String>()
      repeat(12) {
        delay(250)
        val service = services.values.firstOrNull { it.serviceName !in tried } ?: return@repeat
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        tried.add(service.serviceName)
        manager.resolveService(service, object : NsdManager.ResolveListener {
          override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
            done.complete(Unit)
          }
          override fun onServiceResolved(info: NsdServiceInfo) {
            val ip = (info.host as? Inet4Address)?.hostAddress
            val candidate = ip?.let { NearbyComputer.discovered(info.serviceName, it, info.port) }
            if (candidate != null && (host == null || candidate.host == host)) result[candidate.host] = candidate
            done.complete(Unit)
          }
        })
        kotlinx.coroutines.withTimeoutOrNull(1000) { done.await() }
        if (host != null && result.isNotEmpty()) return result.values.toList()
      }
    } catch (_: IllegalArgumentException) {
      return emptyList()
    } catch (_: SecurityException) {
      throw SyncProblem("same_wifi")
    } finally {
      runCatching { manager.stopServiceDiscovery(listener) }
    }
    return result.values.sortedBy { it.host }
  }
}
