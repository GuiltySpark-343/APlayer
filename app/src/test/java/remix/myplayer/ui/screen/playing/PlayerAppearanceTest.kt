package remix.myplayer.ui.screen.playing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import remix.myplayer.lyric.SimpleLyricLine
import remix.myplayer.ui.theme.Appearance
import remix.myplayer.ui.theme.AppearanceMode
import remix.myplayer.ui.theme.PlayerLook
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.theme.VinylMaterial
import remix.myplayer.util.yearDirectory

class PlayerAppearanceTest {
  @Test fun cancelAndBackDiscardPreviewAndOnlyDonePersists() {
    val saved = Appearance(skin = Skin.MEMO, mode = AppearanceMode.DARK)
    val writes = mutableListOf<Appearance>()
    val dressing = PlayerDressing()
    val chosen = saved.copy(player = PlayerLook.VINYL, vinyl = VinylMaterial.AMBER, motion = false)
    dressing.begin(saved)
    dressing.preview(chosen)
    assertEquals(chosen, dressing.draft)
    dressing.cancel()
    assertNull(dressing.draft)
    dressing.finish(writes::add)
    assertTrue(writes.isEmpty())
    dressing.begin(saved)
    assertEquals(saved, dressing.draft)
    dressing.preview(chosen)
    assertTrue(writes.isEmpty())
    dressing.finish(writes::add)
    dressing.finish(writes::add)
    assertEquals(listOf(chosen), writes)
    assertNull(dressing.draft)
  }

  @Test fun folderYearUsesNearestLocalParentAndRetainsVolumeAndAdditionalText() {
    val hit = yearDirectory("/storage/01/music/1998/现场 2020 秋/disc1/2024.flac")
    assertEquals(2020, hit?.year)
    assertEquals("/storage/01/music/1998/现场 2020 秋", hit?.path)
    assertEquals("D:/库/2020年", yearDirectory("D:\\库\\2020年\\file.mp3")?.path)
    for (source in listOf("", "2019.flac", "/music/12320240/song.flac", "/music/2024.mp3",
        "/storage/2019-ABCD/Music/song.mp3", "/mnt/media_rw/2020-D1AC/songs/file.flac",
        "content://media/2020/mock", "https://example.com/2024/song.flac")) {
      assertNull(source, yearDirectory(source))
    }
  }

  @Test fun rotationNeedsVisibleActivePlaybackAndBothMotionSwitches() {
    assertTrue(shouldRotate(true, true, true, true))
    assertFalse(shouldRotate(false, true, true, true))
    assertFalse(shouldRotate(true, false, true, true))
    assertFalse(shouldRotate(true, true, false, true))
    assertFalse(shouldRotate(true, true, true, false))
  }

  @Test fun manualReadingSuspendsTrackingUntilReturnEvenWithProgressChanges() {
    val lyrics = listOf(SimpleLyricLine(500, "A"), SimpleLyricLine(1500, "B"))
    val reading = LyricReading()
    assertEquals(0, reading.targetLine(lyrics, 0))
    reading.browse()
    assertNull(reading.targetLine(lyrics, 1000))
    assertNull(reading.targetLine(lyrics, 8000))
    reading.resume()
    assertEquals(1, reading.targetLine(lyrics, 1500))
    assertEquals(0, reading.targetLine(lyrics, 1499))
    assertNull(reading.targetLine(emptyList(), 1500))
  }
}
