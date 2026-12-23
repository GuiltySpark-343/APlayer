package remix.myplayer.sync

import org.junit.Assert.*
import org.junit.Test

internal fun music(path: String, bytes: String = path, title: String? = null, artist: String? = null,
                   duration: Long? = null, target: String = path, size: Long = 16): SyncFile =
  SyncFile(path, path, target, "audio", target.substringAfterLast('.'), size, sha(bytes), title, artist,
    durationMs = duration)

internal fun words(song: SyncFile, bytes: String = "lyrics"): SyncFile {
  val path = song.relativePath.substringBeforeLast('.') + ".lrc"
  return SyncFile(path, path, path, "lyrics", "lrc", bytes.toByteArray().size.toLong(), sha(bytes), audioId = song.id)
}

internal fun sha(text: String) = java.security.MessageDigest.getInstance("SHA-256")
  .digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

internal fun local(vararg files: SyncFile, blocked: Set<String> = emptySet()): PhoneSnapshot =
  PhoneSnapshot(files.toList(), files.map { it.relativePath }.toSet(), blocked, Long.MAX_VALUE, true)

internal fun pc(vararg files: SyncFile) = Manifest("main", "version", true, files.toList())
internal fun status(receive: Boolean = false) =
  RemoteStatus("main", "version", true, 0, 0, Long.MAX_VALUE, receive)

class SyncPlanTest {
  private val a = music("初中/一.mp3")
  private val b = music("2019加油/二.flac")
  private val c = music("2026/三.wav")
  private val first = SyncHistory()
  private fun plan(remote: Manifest, phone: PhoneSnapshot, history: SyncHistory = first) =
    SyncPlanner.compare(remote, phone, history)

  @Test fun equalCountsDoNotMeanSameLibrary() {
    val list = (0..104).map { music("2020/$it.mp3") }
    val comparison = plan(pc(*list.take(100).toTypedArray()), local(*list.drop(5).toTypedArray()))
    assertTrue(comparison.initial)
    assertEquals(100, comparison.computerSongs)
    assertEquals(100, comparison.phoneSongs)
    assertEquals(95, comparison.common)
    assertEquals(5, comparison.downloads.size)
    assertEquals(5, comparison.uploads.size)
    assertEquals(80L, comparison.downloadBytes)
    assertEquals(80L, comparison.uploadBytes)
  }

  @Test fun identicalInitialLibraryStillAsksForConfirmation() {
    val p = plan(pc(a, b), local(a, b))
    assertTrue(p.initial)
    assertTrue(p.downloads.isEmpty())
    assertTrue(p.uploads.isEmpty())
  }

  @Test fun newYearsOldYearsRenamesAndDeletedFiles() {
    val last = first.record(listOf(a, b), initialDone = true)
    val renamed = a.copy(relativePath = "新名.mp3", targetPath = "新名.mp3")
    val old = music("2019加油/补收.mp3")
    val p = plan(pc(renamed, b, old, c), local(a, music("只在手机.mp3")), last)
    assertFalse(p.initial)
    assertEquals(setOf(old.sha256, c.sha256), p.downloads.map { it.file.sha256 }.toSet())
    assertTrue(p.uploads.isEmpty())
    assertEquals(b.sha256, p.restore.single().file.sha256)
    assertEquals(1, p.phoneOnly)
  }

  @Test fun changedVersionIsNotAnAutomaticDownloadEvenWhenOldCopyIsGone() {
    val p = plan(pc(a.copy(sha256 = sha("different")), b), local(), first.record(listOf(a), true))
    assertEquals(listOf(b), p.downloads.map { it.file })
    assertEquals(a.relativePath, p.review.single().path)
  }

  @Test fun differentContentOrLikelySamePerformanceIsNeverSilentlyMerged() {
    val x = music("2026/回家-现场.flac", "flac", "回 家", "Art", 201000)
    val y = music("2011/LIVE.mp3", "mp3", "回家", "art ", 200500)
    val p = plan(pc(a, x, c), local(a.copy(sha256 = sha("another")), y))
    assertEquals(listOf(c), p.downloads.map { it.file })
    assertTrue(p.uploads.isEmpty())
    assertEquals(2, p.review.size)
  }

  @Test fun pairedLyricsUseExistingSongLocationAndNeverReplaceConflictingLyrics() {
    val renamed = music("旧目录/另一个名字.mp3", a.relativePath)
    val lr = words(a)
    val p = plan(pc(a, lr), local(renamed))
    assertEquals("旧目录/另一个名字.lrc", p.downloads.single().path)
    assertTrue(p.uploads.isEmpty())
    val other = words(renamed, "other")
    val both = plan(pc(a, lr), local(renamed, other))
    assertTrue(both.downloads.isEmpty())
    assertTrue(both.uploads.isEmpty())
    assertEquals(1, both.review.size)
    val back = plan(pc(a), local(renamed, other))
    assertEquals("初中/一.lrc", back.uploads.single().path)
  }

  @Test fun commonAudioDoesNotGiveLyricsToAnotherVersionOnEitherReceiver() {
    val alternate = music("初中/一.flac")
    val lyric = words(a)
    val down = plan(pc(a, lyric, b), local(a, alternate))
    assertEquals(listOf(b), down.downloads.map { it.file })
    assertTrue(down.review.any { it.path == lyric.relativePath && it.reason == "unmatched_lyrics" })
    val up = plan(pc(a, alternate), local(a, lyric, b))
    assertEquals(listOf(b), up.uploads.map { it.file })
    assertTrue(up.review.any { it.path == lyric.relativePath && it.reason == "unmatched_lyrics" })
    val restore = plan(pc(a, lyric), local(a, alternate), first.record(listOf(a, lyric), true))
    assertTrue(restore.restore.isEmpty())
    assertTrue(restore.review.any { it.path == lyric.relativePath })
  }

  @Test fun newAudioOnTheReceiverMustAlsoHaveAUniqueStemBeforeSendingLyrics() {
    val alternate = music("初中/一.flac")
    val lyric = words(a)
    val items = arrayOf(a, alternate, lyric, b, words(b))
    for (p in listOf(plan(pc(*items), local()), plan(pc(), local(*items)))) {
      assertEquals(listOf(a, alternate, b, words(b)), (p.downloads + p.uploads).map { it.file })
      assertTrue(p.review.any { it.path == lyric.relativePath })
    }
  }

  @Test fun aRecordingInTheDestinationFolderAlsoMakesTheLyricAmbiguous() {
    val recording = "初中/一.wav"
    val phone = local(a, blocked = setOf(recording)).copy(occupied = setOf(a.relativePath, recording))
    val p = plan(pc(a, words(a)), phone)
    assertTrue(p.downloads.isEmpty())
    assertTrue(p.review.any { it.path == "初中/一.lrc" })
    assertTrue(p.uploads.isEmpty())
  }

  @Test fun oversizedUtf8ComponentsGoToReviewWhileValidSiblingsProceed() {
    val valid = music("歌".repeat(83) + "ab.mp3")
    val tooLong = music("歌".repeat(86) + ".mp3")
    val longFolder = music("册".repeat(86) + "/song.mp3")
    val p = plan(pc(tooLong, longFolder, valid, c), local())
    assertEquals(listOf(valid, c), p.downloads.map { it.file })
    assertEquals(setOf(tooLong.relativePath, longFolder.relativePath), p.review.map { it.path }.toSet())
  }

  @Test fun contentDuplicatesTransferOnceCorrectingOnlyTheNewCopyExtension() {
    val track = music("music/name.mp3", target = "music/name.flac")
    val other = music("copy.mp3", track.relativePath)
    val c = plan(pc(track, other, words(track)), local())
    assertEquals(1, c.downloads.count { it.file.kind == "audio" })
    assertEquals(listOf("music/name.flac", "music/name.lrc"), c.downloads.map { it.path })
    assertEquals(1, c.computerSongs)
    assertEquals(1, c.computerDuplicates)
    assertEquals(1, plan(pc(), local(track, other)).phoneDuplicates)
    assertEquals(1, plan(pc(), local(track, other)).uploads.size)
  }

  @Test fun blockedOrUnrecognisedContentAndEscapesStayUntouched() {
    val hidden = music("私人/录音.mp3")
    val p = plan(pc(a, b, c), local(hidden, blocked = setOf("私人", "2019加油")).copy(
      occupied = setOf(a.relativePath, "私人", hidden.relativePath)))
    assertEquals(listOf(c), p.downloads.map { it.file })
    assertTrue(p.uploads.isEmpty())
    assertTrue(p.skipped.isNotEmpty())
    val blockedHash = plan(pc(a), local(music("私人/隐藏.mp3", a.relativePath), blocked = setOf("私人")))
    assertTrue(blockedHash.downloads.isEmpty())
    val bad = listOf("../bad.mp3", "C:/copy.mp3", "/abs.mp3", "a\\b.mp3", "a//b.mp3", "nul.mp3")
    bad.forEach { path ->
      val unsafe = plan(pc(music(path)), local())
      assertTrue(unsafe.downloads.isEmpty())
      assertTrue(unsafe.review.isNotEmpty())
    }
  }

  @Test fun partialScansAbortAndConflictingDestinationsRemainUnpublished() {
    assertThrows(SyncProblem::class.java) { plan(pc(a).copy(complete = false), local()) }
    assertThrows(SyncProblem::class.java) { plan(pc(a), local().copy(complete = false)) }
    val p = plan(pc(a, b.copy(targetPath = a.targetPath)), local())
    assertTrue(p.downloads.isEmpty())
    assertTrue(p.review.isNotEmpty())
  }

  @Test fun deletedLyricsAreRestorableAndNewLyricsCanArriveWithoutNewAudio() {
    val lyric = words(b)
    val old = first.record(listOf(a, b), true)
    assertEquals(lyric, plan(pc(a, b, lyric), local(a, b), old).downloads.single().file)
    val deleted = plan(pc(a, b, lyric), local(a, b), old.record(listOf(lyric), true))
    assertTrue(deleted.downloads.isEmpty())
    assertEquals(lyric, deleted.restore.single().file)
  }

  @Test fun aMissingSongAndItsLyricAreRestoredTogether() {
    val lr = words(b)
    val p = plan(pc(b, lr), local(), first.record(listOf(b, lr), true))
    assertEquals(listOf(b, lr), p.restore.map { it.file })
    assertTrue(p.downloads.isEmpty())
  }

  @Test fun preferTheVisibleCopyWhenDuplicateBytesAlsoHaveAHiddenCopy() {
    val hidden = music("private/copy.mp3", a.relativePath)
    val p = plan(pc(a, words(a)), local(hidden, a, blocked = setOf("private")))
    assertEquals("初中/一.lrc", p.downloads.single().path)
    val up = plan(pc(), local(hidden, a, blocked = setOf("private")))
    assertEquals(a, up.uploads.single().file)
    val other = music("private/name.mp3", b.relativePath)
    val share = plan(pc(other, b), local(blocked = setOf("private")))
    assertEquals(b, share.downloads.single().file)
  }

  @Test fun aFileInPlaceOfAParentBlocksThatSongAndItsLyrics() {
    val p = plan(pc(a, words(a), c), local().copy(occupied = setOf("初中")))
    assertEquals(listOf(c), p.downloads.map { it.file })
    assertEquals("occupied", p.review.single().reason)
  }

  @Test fun newFilesSharingANameWithARequiredDirectoryAreNotOffered() {
    val nested = music(a.relativePath + "/extra.mp3")
    val p = plan(pc(a, nested, c), local())
    assertEquals(listOf(c), p.downloads.map { it.file })
    assertEquals(2, p.review.size)
  }

  @Test fun theFilenameCannotOverrideAnotherSongWithTheSameStemAndDifferentExtension() {
    val sameStem = music("初中/一.flac")
    val p = plan(pc(a, words(a)), local(sameStem))
    assertTrue(p.uploads.isEmpty())
    assertTrue(p.downloads.isEmpty())
    assertEquals(1, p.review.size)
  }

  @Test fun optInForBothVersionsUsesFreshNamesAndKeepsEachLyricWithItsSong() {
    val mobile = a.copy(sha256 = sha("phone edit"))
    val other = music("初中/一 (PC).mp3")
    val home = pc(a, words(a))
    val handset = local(mobile, words(mobile, "other")).copy(occupied = setOf(other.relativePath))
    val ask = plan(home, handset)
    val option = ask.versions.single()
    assertEquals(a, option.computer)
    assertEquals(mobile, option.phone)
    val approved = SyncPlanner.compare(home, handset, first, setOf(option.key))
    assertEquals(2, approved.downloads.size)
    assertEquals(2, approved.uploads.size)
    assertEquals("初中/一 (PC 2).mp3", approved.downloads.first().path)
    assertEquals("初中/一 (PC 2).lrc", approved.downloads.last().path)
    assertEquals("初中/一 (APlayer).mp3", approved.uploads.first().path)
    assertEquals("初中/一 (APlayer).lrc", approved.uploads.last().path)
    assertTrue(approved.review.isEmpty())
    val daily = SyncPlanner.compare(home, handset, first.copy(initialized = true), setOf(option.key))
    assertTrue(daily.uploads.isEmpty())
    assertEquals(2, daily.downloads.size)
  }

  @Test fun aHiddenConflictCannotBecomeAnUploadChoice() {
    val hidden = music("private/one.flac", "edit", "record", "artist", 10000L)
    val song = music("初中/one.mp3", "original", "record", "artist", 10000L)
    val p = plan(pc(song), local(hidden, blocked = setOf("private")))
    assertTrue(p.versions.isEmpty())
    assertTrue(p.downloads.isEmpty())
    assertTrue(p.uploads.isEmpty())
  }

  @Test fun aRemovedSongIsNotBroughtBackByAPairedLyricOrAnotherPhoneRecording() {
    val another = a.copy(sha256 = sha("edited"))
    val old = first.record(listOf(a), true)
    val p = plan(pc(a, words(a)), local(another), old)
    assertTrue(p.downloads.isEmpty())
    assertTrue(p.uploads.isEmpty())
  }

  @Test fun deletingLyricsAndRenamingTheComputerSourceDoesNotRestoreThemAutomatically() {
    val lyric = words(a)
    val last = first.record(listOf(a, lyric), true)
    val moved = music("2026/新名字.mp3", a.relativePath)
    val p = plan(pc(moved, words(moved), b, words(b)), local(a, b), last)
    assertEquals(listOf(words(b)), p.downloads.map { it.file })
    assertEquals(listOf(words(moved)), p.restore.map { it.file })
    assertEquals("初中/一.lrc", p.restore.single().path)
  }

  @Test fun sidecarsOfRejectedNewAudioAreNotSentEvenWhenTheyHaveNoConflict() {
    val audio = music("a.mp3", target = "a.flac")
    val nested = music("a.flac/inner.mp3")
    val p = plan(pc(audio, words(audio), nested, b, words(b)), local(b))
    assertEquals(listOf(words(b)), p.downloads.map { it.file })
    val upload = plan(pc(b), local(audio, words(audio), nested, b, words(b)))
    assertEquals(listOf(words(b)), upload.uploads.map { it.file })
  }

  @Test fun aPathConflictDoesNotSilentlySuppressAnAdditionalTagMatch() {
    val a1 = a.copy(title = "song", artist = "artist", durationMs = 100000L)
    val x = music(a.relativePath, "phone copy")
    val y = music("live.flac", "alternate", "song", "artist", 100500L)
    val p = plan(pc(a1), local(x, y))
    assertEquals(setOf(x, y), p.versions.map { it.phone }.toSet())
    val selected = SyncPlanner.compare(pc(a1), local(x, y), first, setOf(SongVersions(a1, x).key))
    assertEquals(listOf(x), selected.uploads.map { it.file })
    assertTrue(selected.versions.any { it.phone == y && it.key !in selected.chosen })
  }
}
