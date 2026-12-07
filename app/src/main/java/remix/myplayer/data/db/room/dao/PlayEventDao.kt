package remix.myplayer.data.db.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.OnConflictStrategy.Companion.IGNORE
import androidx.room.OnConflictStrategy.Companion.REPLACE
import remix.myplayer.data.db.room.entity.PlayEvent

@Dao
interface PlayEventDao {

  @Insert(onConflict = REPLACE)
  suspend fun insert(event: PlayEvent): Long

  /** 导入用：按 eventId 幂等插入（冲突忽略）。返回 rowId，-1 表示已存在被忽略。 */
  @Insert(onConflict = IGNORE)
  suspend fun insertIgnore(event: PlayEvent): Long

  // 导出用：包税全部事件类型（playback + song_added）
  @Query("SELECT * FROM play_events WHERE year = :year ORDER BY startedAt DESC")
  suspend fun selectByYear(year: Int): List<PlayEvent>

  // 报告年份选择：只统计播放事件
  @Query("SELECT DISTINCT year FROM play_events WHERE eventType = 'playback' ORDER BY year DESC")
  suspend fun distinctYears(): List<Int>

  // ---- 播放类聚合（只统计 playback）----
  @Query("SELECT COUNT(*) FROM play_events WHERE eventType = 'playback' AND year = :year")
  suspend fun countByYear(year: Int): Int

  @Query("SELECT COUNT(*) FROM play_events WHERE eventType = 'song_added' AND canonicalId = :canonicalId")
  suspend fun countSongAdded(canonicalId: String): Int

  @Query("SELECT COUNT(*) FROM play_events WHERE eventType = 'playback' AND year = :year")
  suspend fun countPlayable(year: Int): Int

  @Query("SELECT COALESCE(SUM(playScore), 0) FROM play_events WHERE eventType = 'playback' AND year = :year")
  suspend fun sumPlayScore(year: Int): Double

  @Query("SELECT COALESCE(SUM(listenedMs), 0) FROM play_events WHERE eventType = 'playback' AND year = :year")
  suspend fun sumListenMs(year: Int): Long

  @Query("SELECT COUNT(*) FROM play_events WHERE eventType = 'playback' AND year = :year AND completed = 1")
  suspend fun countCompleted(year: Int): Int

  @Query("SELECT COUNT(DISTINCT day) FROM play_events WHERE eventType = 'playback' AND year = :year")
  suspend fun countListenDays(year: Int): Int

  @Query("SELECT COUNT(DISTINCT canonicalId) FROM play_events WHERE eventType = 'playback' AND year = :year")
  suspend fun countDistinctSongs(year: Int): Int

  @Query("SELECT COUNT(DISTINCT artistSnapshot) FROM play_events WHERE eventType = 'playback' AND year = :year")
  suspend fun countDistinctArtists(year: Int): Int

  @Query("SELECT COUNT(DISTINCT albumSnapshot) FROM play_events WHERE eventType = 'playback' AND year = :year")
  suspend fun countDistinctAlbums(year: Int): Int

  // 当年首次收听的歌曲数（该歌曲最早一次播放落在 [startMs, endMs) 内）。
  // 年边界由仓库用本地时区算好传进来，不用 SQL 的 'localtime'——平台 SQLite 的时区处理不可靠。
  @Query(
    """
    SELECT COUNT(*) FROM (
      SELECT canonicalId, MIN(startedAt) AS firstAt
      FROM play_events
      WHERE eventType = 'playback'
      GROUP BY canonicalId
      HAVING firstAt >= :minFirstAt AND firstAt < :endMs
    )
    """
  )
  suspend fun countFirstListenedSongs(minFirstAt: Long, endMs: Long): Int

  /** 统计起点（最早一条播放事件的时间），用于判断某年是否被完整覆盖。 */
  @Query("SELECT MIN(startedAt) FROM play_events WHERE eventType = 'playback'")
  suspend fun earliestPlaybackAt(): Long?

  // 跳过次数：手动切歌（下一首/上一首）且发生在曲目前 [skipRatio] 以内
  @Query(
    """
    SELECT COUNT(*) FROM play_events
    WHERE eventType = 'playback' AND year = :year
      AND endReason IN ('SKIP_TO_NEXT', 'SKIP_TO_PREVIOUS')
      AND listenRatio < :skipRatio
    """
  )
  suspend fun countSkipped(year: Int, skipRatio: Double): Int

  /** 「有效播放」总次数：供重复度等比率指标使用，口径与榜单的 plays 列一致。 */
  @Query(
    """
    SELECT COUNT(*) FROM play_events
    WHERE eventType = 'playback' AND year = :year
      AND (listenRatio >= :minRatio OR listenedMs >= :minListenedMs)
    """
  )
  suspend fun countValidPlays(year: Int, minRatio: Double, minListenedMs: Long): Int

  // 年度第一首 / 最后一首（按开始时间）
  @Query("SELECT * FROM play_events WHERE eventType = 'playback' AND year = :year ORDER BY startedAt ASC LIMIT 1")
  suspend fun firstEvent(year: Int): PlayEvent?

  @Query("SELECT * FROM play_events WHERE eventType = 'playback' AND year = :year ORDER BY startedAt DESC LIMIT 1")
  suspend fun lastEvent(year: Int): PlayEvent?

  @Query(
    """
    SELECT canonicalId AS canonicalId,
      MAX(audioId) AS audioId,
      (SELECT titleSnapshot FROM play_events e2 WHERE e2.canonicalId = e1.canonicalId AND e2.eventType = 'playback' AND e2.year = :year ORDER BY e2.startedAt DESC LIMIT 1) AS title,
      (SELECT artistSnapshot FROM play_events e2 WHERE e2.canonicalId = e1.canonicalId AND e2.eventType = 'playback' AND e2.year = :year ORDER BY e2.startedAt DESC LIMIT 1) AS artist,
      (SELECT albumSnapshot FROM play_events e2 WHERE e2.canonicalId = e1.canonicalId AND e2.eventType = 'playback' AND e2.year = :year ORDER BY e2.startedAt DESC LIMIT 1) AS album,
      SUM(listenedMs) AS listenedMs,
      COALESCE(SUM(playScore), 0) AS playScore,
      SUM(CASE WHEN (e1.listenRatio >= :minRatio OR e1.listenedMs >= :minListenedMs) THEN 1 ELSE 0 END) AS plays
    FROM play_events e1
    WHERE e1.eventType = 'playback' AND e1.year = :year
    GROUP BY canonicalId
    ORDER BY playScore DESC, listenedMs DESC
    LIMIT :limit
    """
  )
  suspend fun topSongs(
    year: Int,
    limit: Int,
    minRatio: Double,
    minListenedMs: Long
  ): List<TopPlayItem>

  @Query(
    """
    SELECT artistSnapshot AS name,
      SUM(listenedMs) AS listenedMs,
      COALESCE(SUM(playScore), 0) AS playScore,
      SUM(CASE WHEN (listenRatio >= :minRatio OR listenedMs >= :minListenedMs) THEN 1 ELSE 0 END) AS plays,
      COUNT(DISTINCT canonicalId) AS songs
    FROM play_events
    WHERE eventType = 'playback' AND year = :year
      AND artistSnapshot IS NOT NULL
      AND TRIM(artistSnapshot) != ''
      AND LOWER(TRIM(artistSnapshot)) NOT IN ('<unknown>', 'unknown', 'unknown artist', '<unknown artist>')
    GROUP BY artistSnapshot
    ORDER BY playScore DESC, listenedMs DESC
    LIMIT :limit
    """
  )
  suspend fun topArtists(
    year: Int,
    limit: Int,
    minRatio: Double,
    minListenedMs: Long
  ): List<TopArtistItem>

  @Query(
    """
    SELECT albumSnapshot AS name,
      SUM(listenedMs) AS listenedMs,
      COALESCE(SUM(playScore), 0) AS playScore,
      SUM(CASE WHEN (listenRatio >= :minRatio OR listenedMs >= :minListenedMs) THEN 1 ELSE 0 END) AS plays,
      COUNT(DISTINCT canonicalId) AS songs
    FROM play_events
    WHERE eventType = 'playback' AND year = :year
    GROUP BY albumSnapshot
    ORDER BY playScore DESC, listenedMs DESC
    LIMIT :limit
    """
  )
  suspend fun topAlbums(
    year: Int,
    limit: Int,
    minRatio: Double,
    minListenedMs: Long
  ): List<TopAlbumItem>

  @Query(
    """
    SELECT month AS month, COUNT(*) AS plays, COALESCE(SUM(listenedMs), 0) AS listenedMs
    FROM play_events
    WHERE eventType = 'playback' AND year = :year
    GROUP BY month
    ORDER BY month
    """
  )
  suspend fun monthDistribution(year: Int): List<MonthCount>

  @Query(
    """
    SELECT hour AS hour, COUNT(*) AS plays, COALESCE(SUM(listenedMs), 0) AS listenedMs
    FROM play_events
    WHERE eventType = 'playback' AND year = :year
    GROUP BY hour
    ORDER BY hour
    """
  )
  suspend fun hourDistribution(year: Int): List<HourCount>

  @Query(
    """
    SELECT source AS source, COUNT(*) AS plays, COALESCE(SUM(listenedMs), 0) AS listenedMs
    FROM play_events
    WHERE eventType = 'playback' AND year = :year
    GROUP BY source
    ORDER BY plays DESC
    """
  )
  suspend fun sourceBreakdown(year: Int): List<SourceCount>

  // P1：星期分布
  @Query(
    """
    SELECT weekday AS weekday, COUNT(*) AS plays, COALESCE(SUM(listenedMs), 0) AS listenedMs
    FROM play_events
    WHERE eventType = 'playback' AND year = :year
    GROUP BY weekday
    ORDER BY weekday
    """
  )
  suspend fun weekdayDistribution(year: Int): List<WeekdayCount>

  // P1：按天分布（日历热力图 / 连续听歌天数）
  @Query(
    """
    SELECT month AS month, day AS day, COUNT(*) AS plays, COALESCE(SUM(listenedMs), 0) AS listenedMs
    FROM play_events
    WHERE eventType = 'playback' AND year = :year
    GROUP BY month, day
    ORDER BY month, day
    """
  )
  suspend fun dailyDistribution(year: Int): List<DayCount>

  // P1：单曲循环王（loopCount > 1 的轮数）
  @Query(
    """
    SELECT canonicalId AS canonicalId,
      MAX(audioId) AS audioId,
      (SELECT titleSnapshot FROM play_events e2 WHERE e2.canonicalId = e1.canonicalId AND e2.eventType = 'playback' AND e2.year = :year ORDER BY e2.startedAt DESC LIMIT 1) AS title,
      (SELECT artistSnapshot FROM play_events e2 WHERE e2.canonicalId = e1.canonicalId AND e2.eventType = 'playback' AND e2.year = :year ORDER BY e2.startedAt DESC LIMIT 1) AS artist,
      (SELECT albumSnapshot FROM play_events e2 WHERE e2.canonicalId = e1.canonicalId AND e2.eventType = 'playback' AND e2.year = :year ORDER BY e2.startedAt DESC LIMIT 1) AS album,
      COUNT(*) AS loops,
      COALESCE(SUM(listenedMs), 0) AS listenedMs
    FROM play_events e1
    WHERE e1.eventType = 'playback' AND e1.year = :year AND e1.loopCount > 1
    GROUP BY canonicalId
    ORDER BY loops DESC, listenedMs DESC
    LIMIT :limit
    """
  )
  suspend fun loopRanking(year: Int, limit: Int): List<LoopItem>

  // 跳过排行：前 5% 内被手动切掉的歌曲，按跳过次数降序；同次数时播放次数少的排前面
  @Query(
    """
    SELECT canonicalId AS canonicalId,
      MAX(audioId) AS audioId,
      (SELECT titleSnapshot FROM play_events e2 WHERE e2.canonicalId = e1.canonicalId AND e2.eventType = 'playback' AND e2.year = :year ORDER BY e2.startedAt DESC LIMIT 1) AS title,
      (SELECT artistSnapshot FROM play_events e2 WHERE e2.canonicalId = e1.canonicalId AND e2.eventType = 'playback' AND e2.year = :year ORDER BY e2.startedAt DESC LIMIT 1) AS artist,
      (SELECT albumSnapshot FROM play_events e2 WHERE e2.canonicalId = e1.canonicalId AND e2.eventType = 'playback' AND e2.year = :year ORDER BY e2.startedAt DESC LIMIT 1) AS album,
      COUNT(*) AS skips,
      (SELECT COUNT(*) FROM play_events e3 WHERE e3.canonicalId = e1.canonicalId AND e3.eventType = 'playback' AND e3.year = :year) AS plays
    FROM play_events e1
    WHERE e1.eventType = 'playback' AND e1.year = :year
      AND e1.endReason IN ('SKIP_TO_NEXT', 'SKIP_TO_PREVIOUS')
      AND e1.listenRatio < :skipRatio
    GROUP BY canonicalId
    ORDER BY skips DESC, plays ASC
    LIMIT :limit
    """
  )
  suspend fun skipRanking(year: Int, limit: Int, skipRatio: Double): List<SkipItem>

  // P1：流派占比
  @Query(
    """
    SELECT genreSnapshot AS genre, COUNT(*) AS plays, COALESCE(SUM(listenedMs), 0) AS listenedMs
    FROM play_events
    WHERE eventType = 'playback' AND year = :year
      AND genreSnapshot IS NOT NULL AND genreSnapshot != ''
      AND LOWER(TRIM(genreSnapshot)) != 'null'
    GROUP BY genreSnapshot
    ORDER BY listenedMs DESC
    LIMIT :limit
    """
  )
  suspend fun genreBreakdown(year: Int, limit: Int): List<GenreCount>

  // P1：深夜最常听（0-5 点）
  @Query(
    """
    SELECT canonicalId AS canonicalId,
      MAX(audioId) AS audioId,
      (SELECT titleSnapshot FROM play_events e2 WHERE e2.canonicalId = e1.canonicalId AND e2.eventType = 'playback' AND e2.year = :year ORDER BY e2.startedAt DESC LIMIT 1) AS title,
      (SELECT artistSnapshot FROM play_events e2 WHERE e2.canonicalId = e1.canonicalId AND e2.eventType = 'playback' AND e2.year = :year ORDER BY e2.startedAt DESC LIMIT 1) AS artist,
      (SELECT albumSnapshot FROM play_events e2 WHERE e2.canonicalId = e1.canonicalId AND e2.eventType = 'playback' AND e2.year = :year ORDER BY e2.startedAt DESC LIMIT 1) AS album,
      COALESCE(SUM(listenedMs), 0) AS listenedMs,
      COALESCE(SUM(playScore), 0) AS playScore,
      SUM(CASE WHEN (e1.listenRatio >= :minRatio OR e1.listenedMs >= :minListenedMs) THEN 1 ELSE 0 END) AS plays
    FROM play_events e1
    WHERE e1.eventType = 'playback' AND e1.year = :year AND e1.hour BETWEEN 0 AND 5
    GROUP BY canonicalId
    ORDER BY playScore DESC, listenedMs DESC
    LIMIT :limit
    """
  )
  suspend fun lateNightTopSongs(
    year: Int,
    limit: Int,
    minRatio: Double,
    minListenedMs: Long
  ): List<TopPlayItem>

  @Query("SELECT COUNT(*) FROM play_events")
  suspend fun countAll(): Int

  @Query("DELETE FROM play_events")
  suspend fun clear()

  @Query("DELETE FROM play_events WHERE year = :year")
  suspend fun deleteByYear(year: Int)

  @Query(
    """
    SELECT ((month - 1) / 3 + 1) AS quarter, genreSnapshot AS genre,
      COUNT(*) AS plays, COALESCE(SUM(listenedMs), 0) AS listenedMs
    FROM play_events
    WHERE eventType = 'playback' AND year = :year
      AND genreSnapshot IS NOT NULL AND genreSnapshot != ''
      AND LOWER(TRIM(genreSnapshot)) != 'null'
    GROUP BY quarter, genreSnapshot
    ORDER BY quarter ASC, plays DESC
    """
  )
  suspend fun genreByQuarter(year: Int): List<GenreQuarterCount>
}

data class TopPlayItem(
  val canonicalId: String,
  val audioId: Long?,
  val title: String,
  val artist: String,
  val album: String,
  val listenedMs: Long,
  val playScore: Double,
  val plays: Int
)

data class TopArtistItem(
  val name: String,
  val listenedMs: Long,
  val playScore: Double,
  val plays: Int,
  val songs: Int
)

data class TopAlbumItem(
  val name: String,
  val listenedMs: Long,
  val playScore: Double,
  val plays: Int,
  val songs: Int
)

data class MonthCount(
  val month: Int,
  val plays: Int,
  val listenedMs: Long
)

data class HourCount(
  val hour: Int,
  val plays: Int,
  val listenedMs: Long
)

data class WeekdayCount(
  val weekday: Int,
  val plays: Int,
  val listenedMs: Long
)

data class DayCount(
  val month: Int,
  val day: Int,
  val plays: Int,
  val listenedMs: Long
)

data class LoopItem(
  val canonicalId: String,
  val audioId: Long?,
  val title: String,
  val artist: String,
  val album: String,
  val loops: Int,
  val listenedMs: Long
)

data class GenreCount(
  val genre: String,
  val plays: Int,
  val listenedMs: Long
)

data class SkipItem(
  val canonicalId: String,
  val audioId: Long?,
  val title: String,
  val artist: String,
  val album: String,
  val skips: Int,
  val plays: Int
)

data class SourceCount(
  val source: String,
  val plays: Int,
  val listenedMs: Long
)

data class GenreQuarterCount(
  val quarter: Int,
  val genre: String,
  val plays: Int,
  val listenedMs: Long
)
