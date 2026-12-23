package remix.myplayer.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import remix.myplayer.sync.net.DesktopLibrary
import remix.myplayer.sync.net.Transport
import remix.myplayer.sync.net.decode
import remix.myplayer.sync.net.expiryMillis
import remix.myplayer.sync.net.fingerprint
import remix.myplayer.sync.net.inspectCertificate
import remix.myplayer.sync.net.jsonBody
import remix.myplayer.sync.net.localAddress
import remix.myplayer.sync.net.pairingCode
import remix.myplayer.sync.net.validate
import remix.myplayer.sync.net.verify

class LanClient {
  fun ticket(json: String): PairTicket {
    verify(json.length <= 4096, "invalid_ticket")
    val qr = decode("invalid_ticket") { Json.decodeFromString<Qr>(json) }
    verify(qr.service == "APlayer" && qr.v == 1)
    localAddress(qr.address, qr.port, qr.host)
    verify(fingerprint.matches(qr.sha256) && pairingCode.matches(qr.code), "invalid_ticket")
    verify(expiryMillis(qr.expiresAt) > System.currentTimeMillis(), "expired_ticket")
    return PairTicket(Endpoint(qr.address, qr.port, qr.host, qr.sha256.lowercase()), qr.code)
  }

  /** Display the full returned fingerprint and wait for the user's confirmation before calling pair. */
  suspend fun inspect(address: String, port: Int, host: String): Endpoint =
    inspectCertificate(address, port, host)

  suspend fun pair(ticket: PairTicket, name: String): Computer {
    val device = name.trim()
    verify(device.length in 1..64 && device.none { it.isISOControl() }, "invalid_device_name")
    verify(pairingCode.matches(ticket.code), "invalid_ticket")
    val api = Transport(ticket.endpoint)
    val info = api.json<ServiceInfo>(api.request("info"))
    verify(info.service == "APlayer" && info.apiVersion == 1)
    val request = api.request("pair").post(jsonBody(PairRequest(device, ticket.code), 2048))
    val result = api.json<PairResponse>(request)
    return Computer(ticket.endpoint, result.libraryId, result.deviceId, result.token).also { it.validate() }
  }

  fun connect(computer: Computer): RemoteLibrary {
    computer.validate()
    return DesktopLibrary(computer)
  }

  @Serializable
  private class Qr(
    val service: String, val v: Int, val address: String, val port: Int, val host: String,
    val sha256: String, val code: String, val expiresAt: String
  )

  @Serializable private class ServiceInfo(val service: String, val apiVersion: Int)
  @Serializable private class PairRequest(val name: String, val code: String)
  @Serializable private class PairResponse(val libraryId: String, val deviceId: String, val token: String)
}
