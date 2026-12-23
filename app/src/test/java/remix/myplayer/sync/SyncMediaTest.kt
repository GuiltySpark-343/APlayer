package remix.myplayer.sync

import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import remix.myplayer.data.model.audio.PlayEventSource
import remix.myplayer.data.model.audio.Song
import remix.myplayer.service.Command
import remix.myplayer.service.MusicService
import remix.myplayer.ui.screen.sync.playAdditionIntent

class SyncMediaTest : SyncAndroidTest() {
  private val context get() = RuntimeEnvironment.getApplication()
  private val songPath = "/storage/emulated/0/Music/2019加油/小歌.mp3"
  private val published = Published("2019加油/小歌.mp3", "content://example/1", 150L, songPath)
  private val file = music(published.path, size = 889521L)
  private val size = MediaStore.Audio.Media.SIZE
  private val id = MediaStore.Audio.Media._ID

  @Test fun libraryCanReceiveBatchCompletionEvenWithoutASyncScreen() = runBlocking {
    val media = SyncMedia(context)
    val refresh = async(start = CoroutineStart.UNDISPATCHED) {
      media.changes.first()
      media.sizeFilter(1048576)
    }
    media.remember(ImportEntry(file, published))
    assertFalse(refresh.isCompleted)
    media.notifyChanged()
    assertTrue(withTimeout(2000) { refresh.await() }.contains("$id = 150 AND $size = 889521"))
  }

  @Test fun explicitlyPlayingAnAdditionIsAUserLibraryClickAndNotAnExternalOpen() {
    val song = Song.Local(150L, "小歌.mp3", "小歌", "album", 1, "artist", 1, 74000,
      songPath, 889521, "2019", "", "", 0)
    val intent = playAdditionIntent(song)
    assertEquals(MusicService.ACTION_CMD, intent.action)
    assertEquals(Command.PLAY_TEMP, intent.getIntExtra(MusicService.EXTRA_COMMAND, -1))
    assertEquals(PlayEventSource.LIBRARY_CLICK.value, intent.getIntExtra(MusicService.EXTRA_PLAY_EVENT_SOURCE, -1))
    @Suppress("DEPRECATION")
    assertEquals(song, intent.getSerializableExtra(MusicService.EXTRA_SONG))
  }

  @Test fun onlyAnIndexedImportIsExemptFromTheDefaultSmallFileCutoff() {
    val media = SyncMedia(context)
    val original = "$size > 1048576"
    assertEquals(original, media.sizeFilter(1048576))
    media.remember(ImportEntry(file, published.copy(mediaId = null)))
    assertEquals(original, media.sizeFilter(1048576))
    media.remember(ImportEntry(file, published))
    val result = SyncMedia(context).sizeFilter(1048576)
    assertTrue(result.contains("$id = 150 AND $size = 889521"))
    assertTrue(result.contains("$original OR "))
    assertFalse(result.contains(songPath))
    assertEquals("$size > 1024", media.sizeFilter(1024))
    assertEquals("$size > 2097152", media.sizeFilter(2097152))
  }

  @Test fun aLinkedLyricMustBeInTheExactSongDirectoryAndRemainReadable() {
    val lyric = words(file)
    val uri = Uri.parse("content://example/lrc")
    val media = SyncMedia(context)
    media.remember(ImportEntry(lyric, Published(lyric.relativePath, uri.toString(),
      absolutePath = songPath.substringBeforeLast('.') + ".lrc")))
    val resolver = Shadows.shadowOf(context.contentResolver)
    resolver.registerInputStream(uri, "words".byteInputStream())
    assertNull(media.lyrics(songPath.replace("2019加油", "2024")))
    assertEquals("words", media.lyrics(songPath)?.decodeToString())
    resolver.registerInputStream(uri, ByteArray(4 * 1024 * 1024 + 1).inputStream())
    assertNull(media.lyrics(songPath))
  }

  @Test fun sameMediaIdDoesNotExemptAReplacementWithADifferentSize() {
    val media = SyncMedia(context)
    media.remember(ImportEntry(file, published))
    media.remember(ImportEntry(file.copy(size = 1250000L), published))
    assertFalse(media.sizeFilter(1048576).contains("$id = 150"))
  }

  @Test fun aSmallFileExceptionCannotAdmitARecordingOrAnUnclassifiedRow() {
    val media = SyncMedia(context)
    media.remember(ImportEntry(file, published))
    val music = MediaStore.Audio.Media.IS_MUSIC
    SQLiteDatabase.create(null).use { db ->
      db.execSQL("CREATE TABLE tracks ($id INTEGER, $size INTEGER, $music INTEGER)")
      db.execSQL("INSERT INTO tracks VALUES (150, 889521, 0), (150, 889521, NULL), (150, 889521, 1)")
      db.rawQuery("SELECT $music FROM tracks WHERE " + media.sizeFilter(1048576), null).use { rows ->
        assertEquals(1, rows.count)
        assertTrue(rows.moveToFirst())
        assertEquals(1, rows.getInt(0))
      }
    }
  }
}
