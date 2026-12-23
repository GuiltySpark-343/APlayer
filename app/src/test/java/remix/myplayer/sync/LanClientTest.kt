package remix.myplayer.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class LanClientTest {
  private val client = LanClient()
  private val host = "aplayer-0123456789ab.local"
  private val pin = "12Ab".repeat(16)
  private val qr = """
    {"service":"APlayer","v":1,"address":"192.168.1.28","port":47321,
      "host":"$host","sha256":"$pin","code":"00123456","expiresAt":"2099-01-01T10:03:00.1234567+00:00"}
  """.trimIndent()

  @Test fun readsDesktopQrAndRedactsCredentials() {
    val ticket = client.ticket(qr)
    assertEquals("00123456", ticket.code)
    assertEquals(Endpoint("192.168.1.28", 47321, host, pin.lowercase()), ticket.endpoint)
    assertFalse(ticket.toString().contains(ticket.code))
    val computer = Computer(ticket.endpoint, "a".repeat(32), "b".repeat(32), "c".repeat(64))
    assertFalse(computer.toString().contains(computer.token))
    assertEquals(ticket, client.ticket(qr.replace(".1234567+00:00", "Z")))
  }

  @Test fun rejectsExpiredMalformedAndIncompatibleTickets() {
    for (invalid in listOf(
      qr.replace("2099", "2001"), qr.replace("01-01", "02-30"),
      qr.replace("+00:00", ""), qr.replace("APlayer", "Other"),
      qr.replace("\"v\":1", "\"v\":2"), qr.replace(pin, "a".repeat(63)),
      qr.replace("\"00123456\"", "12345678"), qr.replace("00123456", "0012345a"),
      qr.replace("47321", "65536"), qr.replace("47321", "0"),
      qr + " ".repeat(16384), qr.dropLast(1)
    )) {
      val error = assertThrows(RemoteFailure::class.java) { client.ticket(invalid) }
      assertFalse(error.stackTraceToString().contains("00123456"))
    }
  }

  @Test fun refusesPublicNamesAmbiguousAddressesAndForeignServiceHosts() {
    for (address in listOf(
      "8.8.8.8", "0.0.0.0", "192.168.1.256", "172.32.1.1", "172.15.1.1",
      "127.1", "127.0.00.1", "2130706433", "localhost", "10.0.0.2:1234", "::1", "169.254.1.2"
    )) {
      assertThrows(RemoteFailure::class.java) { client.ticket(qr.replace("192.168.1.28", address)) }
    }
    for (badHost in listOf(host.uppercase(), "$host.example", "$host.", "aplayer-aaaa.local", "*.local")) {
      assertThrows(RemoteFailure::class.java) { client.ticket(qr.replace(host, badHost)) }
    }
    for (address in listOf("127.0.0.1", "10.0.1.1", "172.16.0.1", "172.31.255.1")) {
      assertEquals(address, client.ticket(qr.replace("192.168.1.28", address)).endpoint.address)
    }
  }

  @Test fun manualPairAndStoredEndpointsAreCheckedToo() {
    val ticket = client.ticket(qr)
    val invalid = ticket.endpoint.copy(address = "example.com")
    assertThrows(RemoteFailure::class.java) { runBlocking { client.inspect(invalid.address, 443, host) } }
    assertThrows(RemoteFailure::class.java) { runBlocking { client.pair(ticket.copy(endpoint = invalid), "test") } }
    val error = assertThrows(RemoteFailure::class.java) {
      client.connect(Computer(invalid, "0123456789ab" + "a".repeat(20), "b".repeat(32), "c".repeat(64)))
    }
    assertEquals("invalid_endpoint", error.code)
  }
}
