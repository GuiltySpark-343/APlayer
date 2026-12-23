package remix.myplayer.sync

import org.junit.Assert.assertFalse
import org.junit.Test

class PhoneLibraryTest {
  @Test fun diagnosticsDoNotDiscloseMusicOrDocumentPaths() {
    val path = "private/track.mp3"
    val snapshot = PhoneSnapshot(emptyList(), setOf(path), setOf(path), 1, false)
    assertFalse(snapshot.toString().contains(path))
    assertFalse(Published(path, "content://local/$path").toString().contains(path))
  }
}
