package remix.myplayer.sync

import android.Manifest
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore.Audio.Media
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowStatFs
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.sync.storage.AUTHORITY
import remix.myplayer.sync.storage.TestDocuments
import remix.myplayer.sync.storage.TestMedia
import remix.myplayer.sync.storage.register
import remix.myplayer.ui.appwidgets.BaseAppwidget

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [AndroidPhoneLibraryTest.WidgetShadow::class])
class AndroidPhoneLibraryTest {
  @Implements(BaseAppwidget::class, isInAndroidSdk = false)
  class WidgetShadow {
    companion object {
      @JvmStatic @Implementation fun __staticInitializer__() = Unit
    }
  }

  @get:Rule val temp = TemporaryFolder()
  private val app get() = RuntimeEnvironment.getApplication()
  private lateinit var prefs: SettingPrefs
  private lateinit var docs: TestDocuments
  private lateinit var media: TestMedia
  private lateinit var library: PhoneLibrary
  private val tone by lazy { fixture("tone.flac") }
  private val lyrics = "[00:01.50]山河\n".toByteArray()
  private fun fixture(name: String) = File("../desktop/APlayer.Library.Tests/Fixtures", name).readBytes()

  @Before fun setUp() {
    prefs = SettingPrefs(app)
    shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)
    ShadowStatFs.registerStats(Environment.getExternalStorageDirectory(), 100000, 80000, 90000)
    installTree("收藏")
  }

  private fun installTree(folder: String) {
    docs = TestDocuments(temp.newFolder(), folder)
    media = TestMedia(docs)
    app.register(AUTHORITY, docs)
    app.register("media", media)
    app.contentResolver.takePersistableUriPermission(docs.tree,
      Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    library = AndroidPhoneLibrary(app, docs.tree, prefs)
  }

  private fun assertFailure(code: String, block: suspend () -> Unit) {
    val ex = assertThrows(PhoneFailure::class.java) { runBlocking { block() } }
    assertEquals(code, ex.reason)
  }

  @Test fun recognizesRealFormatAndOnlyPairsLyricsInTheSameFolder() = runBlocking {
    val path = "2019加油/深 夜/山河.mp3"
    docs.file(path).writeBytes(tone)
    docs.file("2019加油/深 夜/山河.LRC").writeBytes(lyrics)
    docs.file("2024/山河.lrc").writeBytes(lyrics)
    docs.file("2024/封面.jpg").writeText("jpg")
    media.track(path, 14, artist = "乐队")
    val progress = mutableListOf<Int>()
    val result = library.scan { progress.add(it) }
    assertTrue(result.complete)
    assertTrue(result.freeBytes > 0)
    assertEquals(4, result.occupied.size)
    assertTrue(progress.isNotEmpty())
    val song = result.files.single { it.kind == "audio" }
    assertEquals("38cead019ce8c0a3b14c27b2ebdbcf417ef565c465f1503d3b3df8dd842fb93e", song.sha256)
    assertEquals(path, song.relativePath)
    assertEquals("2019加油/深 夜/山河.flac", song.targetPath)
    assertEquals("flac", song.format)
    assertEquals("乐队", song.artist)
    assertEquals(74000L, song.durationMs)
    assertEquals(song.id, result.files.single { it.kind == "lyrics" }.audioId)
    assertEquals(listOf("extension_mismatch", "unmatched_lyrics"), result.issues.map { it.code })
    assertEquals(result, library.scan {})
    assertArrayEquals(tone, library.open(song).use { it.readBytes() })
    assertFailure("unsafe_path") { library.open(song.copy(id = "content://other/track")).close() }
  }

  @Test fun reportsInaccessibleDirectoriesAndUnreadableFilesInsteadOfCountingThemAsDeleted() = runBlocking {
    docs.file("不可读/曲目.mp3").writeBytes(tone)
    for (name in listOf("不可读", "曲目.mp3")) {
      docs.unreadable = name
      val result = library.scan {}
      assertFalse(result.complete)
      assertTrue(result.issues.any { it.code in listOf("read_error", "directory_error") })
    }
    docs.unreadable = null
    docs.foreignId = "曲目.mp3"
    assertFalse(library.scan {}.complete)
  }

  @Test fun countsSmallFilesButBlocksHiddenAndFilteredMusicEvenWithMatchingLyrics() = runBlocking {
    val hidden = listOf(".hidden/song.flac", "skip/song.flac", "hidden.flac", "voice.flac", "private/song.flac")
    for (path in hidden + "small.flac") docs.file(path).writeBytes(tone)
    docs.file("skip/.nomedia").writeBytes(byteArrayOf())
    docs.file("hidden.lrc").writeBytes(lyrics)
    media.track("hidden.flac", 99)
    media.track("voice.flac", 102, music = false)
    prefs.deleteIds = setOf("99")
    prefs.blacklist = setOf(docs.absolute + "/private/")
    val result = library.scan {}
    assertTrue(result.complete)
    assertEquals(listOf("small.flac"), result.files.map { it.relativePath })
    assertTrue(result.occupied.containsAll(hidden))
    assertTrue(result.blocked.containsAll(listOf(".hidden", "skip", "hidden.flac", "voice.flac", "private")))
    prefs.filterNonMusic = false
    assertEquals(listOf("small.flac", "voice.flac"), library.scan {}.files.map { it.relativePath })
  }

  @Test fun requiresLocalPersistedReadWriteGrantAndMediaAccess() {
    val cloud = DocumentsContract.buildTreeDocumentUri("remote.documents", "primary:Music")
    val escaped = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "primary:Music/../Elsewhere")
    for (uri in listOf(cloud, escaped, Uri.parse("file:///tmp"))) {
      assertFailure("invalid_tree") { AndroidPhoneLibrary(app, uri, prefs).scan {} }
    }
    shadowOf(app).denyPermissions(Manifest.permission.READ_MEDIA_AUDIO)
    assertFailure("media_permission") { library.scan {} }
    shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)
    docs.canCreate = false
    assertFailure("permission_denied") { library.scan {} }
    docs.canCreate = true
    app.contentResolver.releasePersistableUriPermission(docs.tree, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    assertFailure("permission_denied") { library.scan {} }
  }

  @Test fun rejectsTraversalExistingPathsAndTargetsCreatedDuringCopy() = runBlocking {
    val song = file("song.flac")
    val existing = docs.file("case.flac").also { it.writeText("original") }
    for (path in listOf("C:/song.flac", "bad\\path.flac", "/song.flac", "../song.flac",
      "dir/../song.flac", ".hidden/song.flac", "AUX.flac", "dir//song.flac", "song.flac.")) {
      assertFailure("unsafe_path") { library.save(song, path) { error("must not copy") } }
    }
    for (path in listOf("case.flac", "Case.flac", "case.flac/song.flac")) {
      assertFailure("target_conflict") { library.save(song, path) { error("must not copy") } }
    }
    assertFailure("target_conflict") {
      library.save(song, song.targetPath) {
        docs.file(song.targetPath).writeText("concurrent")
        it.write(tone)
      }
    }
    assertEquals("concurrent", docs.file(song.targetPath).readText())
    assertEquals("original", existing.readText())
    assertEquals(2, docs.root.listFiles()!!.size)
  }

  private fun file(path: String, bytes: ByteArray = tone): SyncFile {
    val format = path.substringAfterLast('.')
    return SyncFile("0".repeat(64), path, path, if (format == "lrc") "lyrics" else "audio", format,
      bytes.size.toLong(), bytes.toByteString().sha256().hex())
  }

  @Test fun failedCopiesDiscardOnlyTheirOwnTemporaryFileAndCanRetry() = runBlocking {
    val song = file("2024/山河.flac")
    val existing = docs.file("2024/old.part").apply { writeText("untouched") }
    assertThrows(IOException::class.java) {
      runBlocking { library.save(song, song.targetPath) { it.write(tone, 0, 8); throw IOException() } }
    }
    assertFailure("length_mismatch") { library.save(song, song.targetPath) { it.write(tone, 0, 8) } }
    assertFailure("digest_mismatch") {
      library.save(song, song.targetPath) { it.write(tone.clone().apply { this[lastIndex]++ }) }
    }
    assertEquals("untouched", existing.readText())
    assertEquals(listOf(existing), existing.parentFile!!.listFiles()!!.toList())
    val published = library.save(song, song.targetPath) { it.write(tone) }
    assertArrayEquals(tone, docs.file(song.targetPath).readBytes())
    assertEquals(song.targetPath, published.path)
    assertEquals(docs.absolute + "/" + song.targetPath, published.absolutePath)
    media.track("2024/other.flac", 100)
    media.track(song.targetPath, 101)
    assertEquals(101L, library.index(published).mediaId)
    val words = file("2024/山河.lrc", lyrics)
    val saved = library.save(words, words.targetPath) { it.write(lyrics) }
    assertEquals(docs.absolute + "/" + words.targetPath, saved.absolutePath)
    assertEquals(AUTHORITY, Uri.parse(saved.uri).authority)
    assertArrayEquals(lyrics, docs.file(words.targetPath).readBytes())
  }

  @Test fun excludesDamagedTagsOnlyAndEncryptedFilesAndDetectsCorrectedTargetCollisions() = runBlocking {
    for (name in listOf("tone.flac", "tone.mp3", "tone.ogg", "tone.opus", "tone.wav", "tone.m4a", "legacy.mp3")) {
      docs.file(name).writeBytes(fixture(name))
    }
    docs.file("bad.mp3").writeText("ID3 garbage garbage garbage")
    docs.file("bad.lrc").writeBytes(byteArrayOf(0, 1, 2))
    docs.file("bad.mflac").writeBytes(tone)
    docs.file("same.mp3").writeBytes(tone)
    docs.file("same.flac").writeBytes(tone)
    val result = library.scan {}
    assertTrue(result.complete)
    assertEquals(9, result.files.size)
    assertEquals(result.files.sortedBy { it.relativePath }, result.files)
    assertTrue(result.issues.map { it.code }.containsAll(listOf(
      "invalid_lyrics", "invalid_audio", "unsupported_audio", "extension_mismatch", "target_conflict"
    )))
  }

  @Test fun publicMusicUsesPendingMediaAndOnlyPublishesVerifiedBytesAtExactPath() = runBlocking {
    installTree("Music/手机收藏")
    val song = file("2027/新歌.flac")
    val published = library.save(song, song.targetPath) {
      assertEquals(1, media.rows.single().getAsInteger(Media.IS_PENDING))
      assertFalse(docs.file(song.targetPath).exists())
      it.write(tone)
    }
    assertArrayEquals(tone, docs.file(song.targetPath).readBytes())
    assertEquals("Music/手机收藏/2027/", media.rows.single().getAsString(Media.RELATIVE_PATH))
    assertEquals(0, media.rows.single().getAsInteger(Media.IS_PENDING))
    assertEquals(1234L, published.mediaId)
    assertEquals(1234L, library.index(published).mediaId)
    val second = file("2027/未完成.flac")
    assertThrows(CancellationException::class.java) {
      runBlocking {
        library.save(second, second.targetPath) {
          it.write(tone)
          throw CancellationException()
        }
      }
    }
    assertEquals(1, media.rows.size)
    assertEquals(listOf("新歌.flac"), docs.file("2027").list()!!.toList())
  }

  @Test fun verifiesChangedContentsEvenWhenSizeAndModificationTimeMatch() = runBlocking {
    val path = "2024/山河.flac"
    val source = docs.file(path).also { it.writeBytes(tone) }
    val previous = library.scan {}.files.single()
    val modified = source.lastModified()
    source.writeBytes(tone.clone().apply { this[lastIndex]++ })
    source.setLastModified(modified)
    assertFailure("source_changed") { library.open(previous).close() }
    assertFalse(library.scan {}.files.single().sha256 == previous.sha256)
  }

  @Test fun rejectsUnsupportedDownloadsAndRechecksBlockedDirectoriesBeforePublishing() = runBlocking {
    val bad = file("bad.flac", lyrics)
    assertFailure("invalid_audio") { library.save(bad, bad.targetPath) { it.write(lyrics) } }
    val song = file("music/song.flac")
    assertFailure("blocked_path") {
      library.save(song, song.targetPath) {
        it.write(tone)
        docs.file("music/.nomedia").createNewFile()
      }
    }
    assertEquals(listOf(".nomedia"), docs.file("music").list()!!.toList())
    assertFalse(docs.file("bad.flac").exists())
    ShadowStatFs.registerStats(Environment.getExternalStorageDirectory(), 100, 0, 1)
    assertFailure("insufficient_space") { library.save(song, "new/song.flac") { error("full") } }
    assertFalse(File(docs.root, "new").exists())
  }

  @Test fun protectsBlacklistedFoldersWithoutExcludingSiblingsAndRechecksLyricsOnOpen() = runBlocking {
    val path = "music2/歌.flac"
    docs.file(path).writeBytes(tone)
    docs.file("music2/歌.lrc").writeBytes(lyrics)
    media.track(path, 456L)
    prefs.blacklist = setOf(docs.absolute + "/music/")
    val result = library.scan {}
    assertTrue("music" in result.blocked)
    val words = result.files.single { it.kind == "lyrics" }
    assertArrayEquals(lyrics, library.open(words).use { it.readBytes() })
    prefs.deleteIds = setOf("456")
    assertFailure("blocked_path") { library.open(words).close() }
  }

  @Test fun abortedSafTransferDoesNotDeleteAnotherFileAtTheTemporaryName() {
    val song = file("song.flac")
    lateinit var replacement: File
    assertThrows(IOException::class.java) {
      runBlocking {
        library.save(song, song.targetPath) { output ->
          output.write(tone, 0, 1024)
          output.close()
          replacement = docs.root.listFiles()!!.single()
          check(replacement.delete())
          replacement.writeText("not our temporary file")
          throw IOException("interrupted")
        }
      }
    }
    assertEquals("not our temporary file", replacement.readText())
  }
}
