package remix.myplayer.service.playback

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExoPlaybackTest {
  @Test fun skippingTracksDoesNotReportTheNewZeroPositionToThePreviousSong() {
    assertFalse(isSeekWithinItem(Player.DISCONTINUITY_REASON_SEEK, 2, 3))
    assertFalse(isSeekWithinItem(Player.DISCONTINUITY_REASON_SEEK, 2, 1))
  }

  @Test fun seekingWithinTheCurrentTrackStillReportsProgress() {
    assertTrue(isSeekWithinItem(Player.DISCONTINUITY_REASON_SEEK, 2, 2))
  }

  @Test fun automaticTransitionsAndPlaylistChangesAreHandledSeparately() {
    assertFalse(isSeekWithinItem(Player.DISCONTINUITY_REASON_AUTO_TRANSITION, 2, 2))
    assertFalse(isSeekWithinItem(Player.DISCONTINUITY_REASON_REMOVE, 2, 2))
  }
}
