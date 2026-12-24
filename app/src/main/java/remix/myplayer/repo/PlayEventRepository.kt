package remix.myplayer.repo

import android.content.Context
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import remix.myplayer.data.db.room.dao.GenreQuarterCount
import remix.myplayer.data.db.room.dao.ListeningYear
import remix.myplayer.data.db.room.dao.PlayEventDao
import remix.myplayer.data.db.room.dao.PlayEventMetrics
import remix.myplayer.data.db.room.entity.PlayEvent
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.model.report.AnnualReport
import remix.myplayer.data.model.report.SongMoment
import remix.myplayer.util.CanonicalIdProvider
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 播放事件仓库：负责写入原始事件以及按年聚合。
 */
interface PlayEventRepository {

  suspend fun record(event: PlayEvent)

  /** 若该 canonicalId 尚无 song_added 事件，则登记一条。 */
  suspend fun recordSongAddedIfAbsent(event: PlayEvent)

  /** M3：导入事件（按 eventId 幂等），返回实际写入条数。 */
  suspend fun importEvents(events: List<PlayEvent>): Int

  suspend fun availableYears(): List<Int>

  suspend fun annualReport(year: Int): AnnualReport

  suspend fun listeningFootprint(song: Song): List<ListeningYear>

  /** P3-6：按季度的曲风分布（用于"曲风进化史"）。 */
  suspend fun genreByQuarter(year: Int): List<GenreQuarterCount>

  suspend fun hasEvents(year: Int): Boolean

  suspend fun eventsOf(year: Int): List<PlayEvent>

  suspend fun clear()
}

@Singleton
class PlayEventRepoImpl @Inject constructor(
  private val playEventDao: PlayEventDao,
  @param:ApplicationContext private val context: Context,
  private val canonicalIdProvider: CanonicalIdProvider = CanonicalIdProvider(),
) : PlayEventRepository {

  override suspend fun record(event: PlayEvent) {
    playEventDao.insert(event)
  }

  override suspend fun recordSongAddedIfAbsent(event: PlayEvent) {
    if (playEventDao.countSongAdded(event.canonicalId) == 0) {
      playEventDao.insert(event)
    }
  }

  override suspend fun importEvents(events: List<PlayEvent>): Int {
    var imported = 0
    events.forEach { event ->
      // 入口净化：旧版导出的数据里 completed 是按旧规则（含"拖回开头"）写死的，
      // 直接导进来会重新污染完整率，并破坏「完整 ⊆ 有效」的不变量。
      // 同时把 playScore 归一到 listenRatio（录制器就是这么写的），保证榜单口径一致。
      val sanitized = event.copy(
        completed = event.completed &&
          event.listenRatio >= PlayEventMetrics.COMPLETE_NATURAL_MIN_RATIO,
        playScore = event.listenRatio
      )
      if (playEventDao.insertIgnore(sanitized) != -1L) {
        imported++
      }
    }
    return imported
  }

  override suspend fun availableYears(): List<Int> = playEventDao.distinctYears()

  override suspend fun hasEvents(year: Int): Boolean = playEventDao.hasEvents(year)

  override suspend fun eventsOf(year: Int): List<PlayEvent> = playEventDao.selectByYear(year)

  override suspend fun listeningFootprint(song: Song): List<ListeningYear> =
    withContext(Dispatchers.IO) {
      // CanonicalIdProvider may read a missing local duration from the media file.
      playEventDao.listeningFootprint(canonicalIdProvider.canonicalId(song), TOP_LIMIT)
    }

  override suspend fun annualReport(year: Int): AnnualReport {
    val (yearStart, yearEnd) = localYearRange(year)
    // 统计起点之前的收听没有被记录，因此"首次收听"要从「起点 + 宽限期」之后才开始算，
    // 否则第一年会把整个曲库都算成新歌。见 PlayEventMetrics.FIRST_LISTEN_GRACE_MS。
    val trackingStartAt = playEventDao.earliestPlaybackAt()
    val firstListenFrom = maxOf(
      yearStart,
      (trackingStartAt ?: yearStart) + PlayEventMetrics.FIRST_LISTEN_GRACE_MS
    )
    return AnnualReport(
      year = year,
      plays = playEventDao.countByYear(year),
      validPlays = playEventDao.countValidPlays(year),
      completedPlays = playEventDao.countCompleted(year),
      listenScore = playEventDao.sumPlayScore(year),
      listenMs = playEventDao.sumListenMs(year),
      distinctSongs = playEventDao.countDistinctSongs(year),
      distinctArtists = playEventDao.countDistinctArtists(year),
      distinctAlbums = playEventDao.countDistinctAlbums(year),
      firstListenedSongs = playEventDao.countFirstListenedSongs(firstListenFrom, yearEnd),
      addedSongs = countLibraryAdded(yearStart, yearEnd),
      trackingStartAt = trackingStartAt,
      coverageComplete = trackingStartAt == null || trackingStartAt <= yearStart,
      skippedPlays = playEventDao.countSkipped(year),
      firstPlay = playEventDao.firstEvent(year)?.toMoment(),
      lastPlay = playEventDao.lastEvent(year)?.toMoment(),
      topSongs = playEventDao.topSongs(year, TOP_LIMIT),
      topArtists = playEventDao.topArtists(year, TOP_LIMIT),
      topAlbums = playEventDao.topAlbums(year, TOP_LIMIT),
      monthDistribution = playEventDao.monthDistribution(year),
      hourDistribution = playEventDao.hourDistribution(year),
      sourceBreakdown = playEventDao.sourceBreakdown(year),
      weekdayDistribution = playEventDao.weekdayDistribution(year),
      dailyDistribution = playEventDao.dailyDistribution(year),
      loopTop = playEventDao.loopRanking(year, TOP_LIMIT),
      genreBreakdown = playEventDao.genreBreakdown(year, TOP_LIMIT),
      lateNightTopSongs = playEventDao.lateNightTopSongs(year, TOP_LIMIT),
      skipTop = playEventDao.skipRanking(year, TOP_LIMIT),
      genreByQuarter = playEventDao.genreByQuarter(year)
    )
  }

  override suspend fun genreByQuarter(year: Int): List<GenreQuarterCount> =
    playEventDao.genreByQuarter(year)

  override suspend fun clear() {
    playEventDao.clear()
  }

  /**
   * 当年**真正新增进曲库**的歌曲数：MediaStore 的 `DATE_ADDED` 落在该年区间内。
   *
   * 这和「首次收听」是两件事：
   * - 「首次收听」= 我们第一次看到你播它（受统计起点影响，老库会虚高）；
   * - 「新增歌曲」= 文件真正被加进曲库的时间（先装库后记账时才是 0，符合直觉）。
   *
   * **必须过滤 `IS_MUSIC`**：MediaStore 的 audio 表也收录音/语音备忘。
   * 实测不过滤时 66 条里混进了 12 条会议录音（最长 61 分钟），"新增歌曲"会虚报。
   */
  private suspend fun countLibraryAdded(startMs: Long, endMs: Long): Int =
    withContext(Dispatchers.IO) {
      runCatching {
        val selection = "${MediaStore.Audio.Media.DATE_ADDED} >= ? AND " +
          "${MediaStore.Audio.Media.DATE_ADDED} < ? AND " +
          "(${MediaStore.Audio.Media.IS_MUSIC} IS NULL OR ${MediaStore.Audio.Media.IS_MUSIC} != 0)"
        context.contentResolver.query(
          MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
          arrayOf("_id"),
          selection,
          arrayOf((startMs / 1000).toString(), (endMs / 1000).toString()),
          null
        )?.use { it.count } ?: 0
      }.getOrDefault(0)
    }

  private fun PlayEvent.toMoment(): SongMoment = SongMoment(
    title = titleSnapshot,
    artist = artistSnapshot,
    album = albumSnapshot,
    at = startedAt
  )

  /** 某年的本地时区区间 [start, end)，用于“当年首次收听”这类需要跨年边界的判断。 */
  private fun localYearRange(year: Int): Pair<Long, Long> {
    val calendar = Calendar.getInstance().apply {
      clear()
      set(year, Calendar.JANUARY, 1)
    }
    val start = calendar.timeInMillis
    calendar.set(year + 1, Calendar.JANUARY, 1)
    return start to calendar.timeInMillis
  }

  companion object {
    private const val TOP_LIMIT = 10
  }
}
