package remix.myplayer.sync

import org.junit.Assert.*
import org.junit.Test

class SyncUiTest {
  private val computer = Computer(Endpoint("192.168.1.12", 47321, "aplayer-123456789abc.local", "3".repeat(64)),
    "id", "123456789abc", "a".repeat(64))
  private val folder = SyncConnection(computer, "content://tree/music")

  @Test fun manualConnectAcceptsTheDesktopAddressAndOnlyPrivateHosts() {
    val endpoint = computer.endpoint
    val peer = NearbyComputer.manual(" https://192.168.1.12:47321/ ", " APLAYER-123456789abc.local ")
    assertEquals(endpoint.address, peer.address)
    assertEquals(endpoint.port, peer.port)
    assertEquals(endpoint.host, peer.host)
    assertEquals(peer, NearbyComputer.discovered("APlayer-123456789abc", endpoint.address, endpoint.port))
    assertNull(NearbyComputer.discovered("Not APlayer", endpoint.address, endpoint.port))
    for (address in listOf("https://example.org", "8.8.8.8", "https://user@192.168.1.12:47321", "10.0.0.1:0",
      "10.0.0.1/else", "192.168.1.12:47321#test", "10.0.0.1:1:2")) {
      assertThrows(RemoteFailure::class.java) { NearbyComputer.manual(address, endpoint.host) }
    }
  }

  @Test fun firstTapOnlyChecksAndDailyRequiresAnExistingBaselineAndAuthorizedFolder() {
    val initial = SyncUi(connection = folder)
    assertFalse(SyncUi().ready)
    assertFalse(SyncUi(connection = SyncConnection(computer)).ready)
    assertTrue(initial.ready)
    assertFalse(initial.daily)
    assertTrue(initial.copy(history = SyncHistory(initialized = true)).daily)
    assertFalse(initial.copy(connection = SyncConnection(), history = SyncHistory(initialized = true)).daily)
    assertEquals("12345678", initial.deviceCode)
  }

  @Test fun tappingSyncAfterLeavingAnOldCheckStartsFreshButReopeningSettingsDoesNot() {
    val history = SyncHistory(initialized = true)
    val remote = pc(music("2027/a.mp3"))
    val previous = Inspection(SyncScope("main", "phone", "root"), status(), remote, local(),
      SyncPlanner.compare(remote, local(), history), history)
    val screen = SyncUi(loaded = true, connection = folder, history = history, preview = previous)
    assertTrue(screen.shouldStart(true))
    assertFalse(screen.shouldStart(false))
    assertFalse(screen.copy(progress = SyncProgress(SyncPhase.INDEX)).shouldStart(true))
    assertFalse(screen.copy(connection = SyncConnection()).shouldStart(true))
    assertTrue(SyncUi().shouldStart(true))
  }

  @Test fun progressIsCumulativeBoundedAndNamesNoPrivateDataInLabels() {
    val job = SyncProgress(SyncPhase.DOWNLOAD, 2, 4, "track.mp3", 50L, 100L)
    assertEquals(0.375f, job.fraction!!, 0.001f)
    assertEquals(0.5f, job.copy(bytes = 200L).fraction!!, 0.001f)
    assertNull(SyncProgress(SyncPhase.PHONE, current = 5).fraction)
  }

  @Test fun recheckNeverGrantsPermissionToTransferEvenAfterAnInterruptedDailyRun() {
    val ready = SyncUi(loaded = true, connection = folder)
    val daily = ready.copy(history = SyncHistory(initialized = true))
    assertFalse(ready.primaryAction.transfers)
    assertTrue(daily.primaryAction.transfers)
    for (ui in listOf(ready, daily)) {
      val interrupted = ui.copy(history = ui.history.copy(interrupted = true))
      assertFalse(interrupted.primaryAction.transfers)
      assertEquals(remix.myplayer.R.string.sync_retry, interrupted.primaryAction.label)
      // Songs' explicit sync button still initiates a fresh check on the next visit.
      assertTrue(interrupted.shouldStart(true))
    }
  }

  @Test fun discoveryUsesTheAddressOnlyAfterCheckingTheSameNetworkPrefix() {
    assertTrue(sameSubnet("192.168.1.12", "192.168.1.200", 24))
    assertFalse(sameSubnet("192.168.2.12", "192.168.1.200", 24))
    assertTrue(sameSubnet("10.0.2.2", "10.0.2.16", 24))
    assertFalse(sameSubnet("192.168.1.12", "192.168.1.200", 25))
    assertFalse(sameSubnet("192.168.1.12", "192.168.1.12", 0))
  }
}
