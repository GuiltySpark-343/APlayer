package remix.myplayer.sync

import android.Manifest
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.sync.storage.AUTHORITY
import remix.myplayer.sync.storage.TestDocuments
import remix.myplayer.sync.storage.TestFileIdentity
import remix.myplayer.sync.storage.TestMedia
import remix.myplayer.sync.storage.register

@Config(shadows = [TestFileIdentity::class])
class AndroidPhoneLibraryTest : SyncAndroidTest() {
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

  @Test fun systemThumbnailsDoNotCountAsSkippedTracksOrBecomeTransferCandidates() = runBlocking {
    installTree("Music")
    docs.file(".thumbnails/.database_uuid").writeText("synthetic")
    docs.file(".thumbnails/9.jpg").writeText("thumbnail")
    docs.file("2027/新歌.flac").writeBytes(tone)
    val result = library.scan {}
    assertTrue(result.complete)
    assertEquals(listOf("2027/新歌.flac"), result.files.map { it.relativePath })
    assertTrue(".thumbnails" in result.blocked)
    assertTrue(result.issues.isEmpty())
  }

  @Test fun aDirectoryReservesItsOwnNameButAllowsValidChildren() = runBlocking {
    val folder = "already.mp3"
    assertTrue(docs.file(folder).mkdir())
    val child = music("$folder/child.mp3")
    val other = music("other.mp3")
    val plan = SyncPlanner.compare(pc(music(folder), child, other), library.scan {}, SyncHistory())
    assertEquals(listOf(child, other), plan.downloads.map { it.file })
    assertEquals(folder, plan.review.single().path)
  }

  @Test fun aCaseAliasOfAnExistingParentIsRejectedBeforeTheTransfer() = runBlocking {
    assertTrue(docs.file("Album").mkdir())
    val wrong = music("album/first.mp3")
    val other = music("Album/second.mp3")
    val plan = SyncPlanner.compare(pc(wrong, other), library.scan {}, SyncHistory())
    assertEquals(listOf(other), plan.downloads.map { it.file })
    assertEquals(wrong.relativePath, plan.review.single().path)
  }

  @Test fun previewAccountsForTheSelectedRootInTheAndroidAbsoluteByteLimit() = runBlocking {
    val available = 4095 - (docs.absolute + "/").toByteArray().size - ".mp3".length
    val parent = ("年".repeat(65) + "/").repeat((available - 1) / 196)
    val valid = music(parent + "a".repeat(available - parent.toByteArray().size) + ".mp3")
    val tooLong = music("b" + valid.relativePath)
    val plan = SyncPlanner.compare(pc(tooLong, valid), library.scan {}, SyncHistory())
    assertEquals(listOf(valid), plan.downloads.map { it.file })
    assertEquals(tooLong.relativePath, plan.review.single().path)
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
    assertEquals((hidden - "voice.flac" + "small.flac").sorted(), result.files.map { it.relativePath })
    assertTrue(result.files.all { it.kind == "audio" })
    assertTrue(result.occupied.containsAll(hidden))
    assertTrue(result.blocked.containsAll(listOf(".hidden", "skip", "hidden.flac", "voice.flac", "private")))
    prefs.filterNonMusic = false
    assertEquals(result.files, library.scan {}.files)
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
          docs.substitute(replacement, "not our temporary file".toByteArray())
          throw IOException("interrupted")
        }
      }
    }
    assertEquals("not our temporary file", replacement.readText())
  }

  @Test fun rejectsIdenticalReplacementDuringLastDirectoryWalkAndLeavesItAlone() {
    val song = file("song.flac")
    lateinit var replaced: File
    assertFailure("source_changed") {
      library.save(song, song.targetPath) { output ->
        output.write(tone)
        output.close()
        docs.nextListing = {
          replaced = docs.root.listFiles()!!.single()
          docs.substitute(replaced, tone)
        }
      }
    }
    assertFalse(docs.file(song.targetPath).exists())
    assertArrayEquals(tone, replaced.readBytes())
  }

  @Test fun interruptionCannotDeleteAnEmptyReplacement() {
    val song = file("song.flac")
    lateinit var replacement: File
    assertThrows(IOException::class.java) {
      runBlocking {
        library.save(song, song.targetPath) {
          replacement = docs.root.listFiles()!!.single()
          docs.substitute(replacement, byteArrayOf())
          throw IOException("cancelled")
        }
      }
    }
    assertTrue(replacement.isFile)
  }

  @Test fun noInodeMeansNoPublicationOrCleanup() {
    docs.noIdentity = true
    val song = file("song.flac")
    assertFailure("source_changed") { library.save(song, song.targetPath) { it.write(tone) } }
    assertFalse(docs.file(song.targetPath).exists())
    assertEquals(1, docs.root.listFiles()!!.size)
  }

  @Test fun detectsProviderDisambiguationAndRollsBackOnlyItsNewFile() {
    val song = file("song.flac")
    val old = docs.file("other.flac").apply { writeText("original") }
    docs.renamedTo = "song (1).flac"
    assertFailure("target_conflict") { library.save(song, song.targetPath) { it.write(tone) } }
    assertEquals(listOf(old), docs.root.listFiles()!!.toList())
    assertEquals("original", old.readText())
    for (atRelease in listOf(false, true)) {
      installTree("Music/collection")
      val keep = docs.file("other.flac").apply { writeText("keep") }
      if (atRelease) media.normalizeOnRelease = "song (2).flac"
      else media.normalizeOnRename = "song (1).flac"
      assertFailure("target_conflict") { library.save(song, song.targetPath) { it.write(tone) } }
      assertTrue(media.rows.isEmpty())
      assertEquals(listOf(keep), docs.root.listFiles()!!.toList())
      assertEquals("keep", keep.readText())
    }
  }

  @Test fun alwaysExcludesRecordingsAndTheirLyricsAtScanAndOpen() = runBlocking {
    docs.file("meeting.flac").writeBytes(tone)
    docs.file("meeting.lrc").writeBytes(lyrics)
    val before = library.scan {}.files
    assertEquals(2, before.size)
    media.track("meeting.flac", 431L, music = false)
    for (filter in listOf(true, false)) {
      prefs.filterNonMusic = filter
      assertTrue(library.scan {}.files.isEmpty())
      for (item in before) assertFailure("blocked_path") { library.open(item).close() }
    }
  }

  @Test fun nonMusicCannotReceiveAnImportExceptionWithTheDisplayFilterDisabled() = runBlocking {
    val song = file("voice.flac")
    val published = library.save(song, song.targetPath) { it.write(tone) }
    media.track(song.targetPath, 99L, music = false)
    prefs.filterNonMusic = false
    val entry = ImportEntry(song, published)
    var history = SyncHistory(indexing = listOf(entry), additions = listOf(entry))
    val engine = SyncEngine(offline, library, { history }, { history = it },
      SyncScope("main", "local", docs.tree.toString()), prefs.syncMedia::remember)
    engine.refreshIndex()
    assertTrue(history.indexing.isEmpty())
    assertTrue(history.additions.isEmpty())
    assertFalse(prefs.syncMedia.sizeFilter(1048576).contains("_id = 99"))
  }

  @Test fun missingMusicClassificationWaitsForAnExplicitMusicRow() = runBlocking {
    val song = file("small.flac")
    val published = library.save(song, song.targetPath) { it.write(tone) }
    media.track(song.targetPath, 100L)
    media.rows.single().putNull(Media.IS_MUSIC)
    assertEquals(null, library.index(published).mediaId)
    media.rows.single().put(Media.IS_MUSIC, 1)
    assertEquals(100L, library.index(published).mediaId)
  }

  @Test fun anEqualSizeEditAfterTheBatchScanCannotBeRegistered() = runBlocking {
    val song = file("small.flac")
    val published = library.save(song, song.targetPath) { it.write(tone) }
    media.track(song.targetPath, 101L)
    val entry = ImportEntry(song, published)
    val edited = tone.clone().apply { this[lastIndex]++ }
    var history = SyncHistory(indexing = listOf(entry), additions = listOf(entry))
    val engine = SyncEngine(offline, library, { history }, { history = it },
      SyncScope("main", "local", docs.tree.toString()), prefs.syncMedia::remember) { step ->
      if (step.phase == SyncPhase.INDEX) docs.substitute(docs.file(song.targetPath), edited)
    }
    engine.refreshIndex()
    assertFalse(prefs.syncMedia.sizeFilter(1048576).contains("_id = 101"))
    assertTrue(history.indexing.isEmpty())
    assertTrue(history.additions.isEmpty())
    assertEquals("source_changed", history.indexIssues.single().reason)
    assertArrayEquals(edited, docs.file(song.targetPath).readBytes())
  }

  @Test fun aNewRecordingAfterTheBatchScanPreventsLateLyricRegistration() = runBlocking {
    val song = file("shared.flac")
    docs.file(song.targetPath).writeBytes(tone)
    val lyric = file("shared.lrc", lyrics)
    val published = library.save(lyric, lyric.targetPath) { it.write(lyrics) }
    val entry = ImportEntry(lyric, published, song.sha256)
    var history = SyncHistory(indexing = listOf(entry), additions = listOf(entry))
    val received = mutableListOf<ImportEntry>()
    val engine = SyncEngine(offline, library, { history }, { history = it },
      SyncScope("main", "local", docs.tree.toString()), { received.add(it) }) { step ->
      if (step.phase == SyncPhase.INDEX) {
        docs.file("shared.wav").writeBytes(fixture("tone.wav"))
        media.track("shared.wav", 109L, music = false)
      }
    }
    engine.refreshIndex()
    assertTrue(received.isEmpty())
    assertTrue(history.indexing.isEmpty())
    assertEquals("unmatched_lyrics", history.indexIssues.single().reason)
  }

  private class ProcessDeath : Error()

  @Test fun aPublicationReceiptRecoversOurFileButNotAnIdenticalExternalReplacement() = runBlocking {
    val song = file("new.flac")
    val computer = object : RemoteLibrary by offline {
      override suspend fun status() = status(false)
      override suspend fun manifest(version: String) = pc(song)
      override suspend fun download(file: SyncFile, version: String, output: java.io.OutputStream,
                                    progress: (Long) -> Unit) = output.write(tone)
    }
    for (replace in listOf(false, true)) {
      installTree("收藏")
      var history = SyncHistory()
      val scope = SyncScope("main", "local", docs.tree.toString())
      val worker = SyncEngine(computer, library, { history }, { next ->
        if (next.indexing.isNotEmpty()) throw ProcessDeath()
        history = next
      }, scope)
      assertThrows(ProcessDeath::class.java) {
        runBlocking { worker.transfer(worker.inspect(), SyncMode.RECEIVE) }
      }
      assertArrayEquals(tone, docs.file(song.targetPath).readBytes())
      if (replace) docs.substitute(docs.file(song.targetPath), tone)
      media.track(song.targetPath, 100L)
      val received = mutableListOf<ImportEntry>()
      val restarted = SyncEngine(computer, library, { history }, { history = it }, scope, { received += it })
      restarted.transfer(restarted.inspect(), SyncMode.RECEIVE)
      assertEquals(if (replace) emptyList() else listOf(100L), received.map { it.local.mediaId })
      assertTrue(history.indexing.isEmpty())
      assertArrayEquals(tone, docs.file(song.targetPath).readBytes())
    }
  }

  private val offline = object : RemoteLibrary {
    override suspend fun status(): RemoteStatus = error("offline")
    override suspend fun manifest(version: String): remix.myplayer.sync.Manifest = error("offline")
    override suspend fun download(file: SyncFile, version: String, output: java.io.OutputStream,
                                  progress: (Long) -> Unit): Unit = error("offline")
    override suspend fun approve(version: String, files: List<Proposal>): Receipt = error("offline")
    override suspend fun upload(batch: String, slot: Int, source: java.io.InputStream, item: Proposal,
                                progress: (Long) -> Unit): Receipt = error("offline")
    override suspend fun cancel(batch: String): Unit = error("offline")
  }

  @Test fun blacklistUsesDirectoryBoundaryAndUnreadableHiddenDescendantCannotBlockOtherSongs() = runBlocking {
    docs.file("Music/private.flac").writeBytes(tone)
    docs.file("Music/private.lrc").writeBytes(lyrics)
    docs.file("Music/no-access/file.flac").writeBytes(tone)
    docs.file("MusicBackup/kept.flac").writeBytes(fixture("tone.wav"))
    docs.unreadable = "no-access"
    for (suffix in listOf("", "/")) {
      prefs.blacklist = setOf(docs.absolute + "/Music" + suffix)
      val result = library.scan {}
      assertTrue(result.complete)
      assertTrue("Music" in result.blocked)
      assertFalse("MusicBackup" in result.blocked)
      assertEquals(2, result.files.size)
      assertTrue(result.files.all { it.kind == "audio" })
      val hashOnly = result.files.single { it.relativePath == "Music/private.flac" }
      assertEquals(file("private.flac").sha256, hashOnly.sha256)
      assertFailure("blocked_path") { library.open(hashOnly).close() }
    }
  }

  @Test fun refusesLyricsSharedWithARecordingEvenWhenAMatchingSongExists() = runBlocking {
    docs.file("shared.flac").writeBytes(tone)
    docs.file("shared.lrc").writeBytes(lyrics)
    val words = library.scan {}.files.single { it.kind == "lyrics" }
    docs.file("shared.wav").writeBytes(fixture("tone.wav"))
    media.track("shared.wav", 99L, music = false)
    prefs.filterNonMusic = false
    assertEquals(listOf("shared.flac"), library.scan {}.files.map { it.relativePath })
    assertFailure("blocked_path") { library.open(words).close() }
  }

  @Test fun caseOnlyFilenameChangeCannotHideARecordingFlag() = runBlocking {
    docs.file("meeting.flac").writeBytes(tone)
    val song = library.scan {}.files.single()
    media.track("Meeting.FLAC", 1290L, music = false)
    assertTrue(library.scan {}.files.isEmpty())
    assertFailure("blocked_path") { library.open(song).close() }
  }

  @Test fun neverDeletesAReplacementAtTheProvidersAutoRenamedLocation() {
    val song = file("song.flac")
    for (viaMedia in listOf(false, true)) {
      if (viaMedia) installTree("Music/collection")
      val alias = "song (1).flac"
      if (viaMedia) media.normalizeOnRelease = alias else docs.renamedTo = alias
      docs.afterMove = {
        if (it.name == alias) docs.substitute(it, "concurrent".toByteArray())
      }
      assertFailure("target_conflict") { library.save(song, song.targetPath) { it.write(tone) } }
      assertEquals("concurrent", docs.file(alias).readText())
      assertFalse(docs.file(song.targetPath).exists())
    }
  }
}
