package remix.myplayer.data.model.report

import remix.myplayer.data.db.room.dao.DayCount
import remix.myplayer.data.db.room.dao.GenreCount
import remix.myplayer.data.db.room.dao.GenreQuarterCount
import remix.myplayer.data.db.room.dao.HourCount
import remix.myplayer.data.db.room.dao.LoopItem
import remix.myplayer.data.db.room.dao.MonthCount
import remix.myplayer.data.db.room.dao.SkipItem
import remix.myplayer.data.db.room.dao.SourceCount
import remix.myplayer.data.db.room.dao.TopAlbumItem
import remix.myplayer.data.db.room.dao.TopArtistItem
import remix.myplayer.data.db.room.dao.TopPlayItem
import remix.myplayer.data.db.room.dao.WeekdayCount
import java.util.GregorianCalendar

/**
 * 某一年度的听歌报告聚合结果。
 */
data class AnnualReport(
  val year: Int,
  val plays: Int,
  /** 有效播放次数（已知时长 ≥25%，未知时长实听 ≥2 分钟）。用于重复度，不参与排行榜排序。 */
  val validPlays: Int,
  val completedPlays: Int,
  val listenScore: Double,
  val listenMs: Long,
  val distinctSongs: Int,
  val distinctArtists: Int,
  val distinctAlbums: Int,
  val firstListenedSongs: Int,
  /** 当年**真正新增到曲库**的歌曲数（MediaStore DATE_ADDED 落在当年），与"首次收听"不是一回事。 */
  val addedSongs: Int = 0,
  /** 统计起点：最早一条播放事件的时间；null 表示库里还没有事件。 */
  val trackingStartAt: Long? = null,
  /** 该年是否被完整覆盖（统计起点不晚于当年 1 月 1 日）。false 时"首听/探索度"只能算下限。 */
  val coverageComplete: Boolean = true,
  val skippedPlays: Int,
  val firstPlay: SongMoment?,
  val lastPlay: SongMoment?,
  val topSongs: List<TopPlayItem>,
  val topArtists: List<TopArtistItem>,
  val topAlbums: List<TopAlbumItem>,
  val monthDistribution: List<MonthCount>,
  val hourDistribution: List<HourCount>,
  val sourceBreakdown: List<SourceCount>,
  // ---- P1 ----
  val weekdayDistribution: List<WeekdayCount>,
  val dailyDistribution: List<DayCount>,
  val loopTop: List<LoopItem>,
  val genreBreakdown: List<GenreCount>,
  val lateNightTopSongs: List<TopPlayItem>,
  /** 跳过排行：最常被手动切掉的歌曲。 */
  val skipTop: List<SkipItem>,
  // ---- P3-6 ----
  /** 按季度的曲风分布（曲风进化史）。默认空，避免破坏其它构造点。 */
  val genreByQuarter: List<GenreQuarterCount> = emptyList()
) {
  /** 年历已按月、日分组。跨月的同一日号要分别计数。 */
  val listenedDays: Int get() = dailyDistribution.size

  /** 叙事页、数据页和分享海报按报告年份使用同一份月历。 */
  val daysInMonth = listOf(
    31, if (GregorianCalendar().isLeapYear(year)) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31
  )
}

/**
 * 年度某个时刻的歌曲（用于“年度第一首/最后一首”）。
 */
data class SongMoment(
  val title: String,
  val artist: String,
  val album: String,
  val at: Long
)

/**
 * 排行榜单项。
 */
data class TopItem(
  val name: String,
  val listenedMs: Long,
  val plays: Int
)
