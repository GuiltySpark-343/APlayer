@file:OptIn(ExperimentalMaterial3Api::class)

package remix.myplayer.ui.screen.report

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import remix.myplayer.R
import remix.myplayer.data.db.room.dao.DayCount
import remix.myplayer.data.model.report.AnnualReport
import remix.myplayer.data.model.report.SongMoment
import remix.myplayer.ui.component.report.StoryCard
import remix.myplayer.ui.component.report.chart.TrendLineChart
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.report.LocalReportTokens
import remix.myplayer.ui.theme.report.ReportTokenDefaults
import remix.myplayer.ui.widget.common.CommonAppBar
import remix.myplayer.ui.widget.common.TextPrimary
import remix.myplayer.ui.widget.common.TextSecondary
import remix.myplayer.viewmodel.annualReportViewModel
import java.util.Calendar

@Composable
fun AnnualReportScreen() {
  // 令牌默认值等于海报配色；T4.4 起改由专辑主色派生
  CompositionLocalProvider(LocalReportTokens provides ReportTokenDefaults.Dark) {
    AnnualReportContent()
  }
}

@Composable
private fun AnnualReportContent() {
  val tokens = LocalReportTokens.current
  val viewModel = annualReportViewModel
  val state by viewModel.state.collectAsStateWithLifecycle()
  val context = LocalContext.current

  val importLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.GetContent()
  ) { uri ->
    if (uri != null) {
      viewModel.importJsonl(uri)
    }
  }

  LaunchedEffect(Unit) {
    viewModel.load()
  }

  LaunchedEffect(state.exportIntent) {
    val intent = state.exportIntent
    if (intent != null) {
      context.startActivity(Intent.createChooser(intent, null))
      viewModel.consumeExportIntent()
    }
  }

  LaunchedEffect(state.sharePosterIntent) {
    val intent = state.sharePosterIntent
    if (intent != null) {
      context.startActivity(Intent.createChooser(intent, null))
      viewModel.consumeSharePosterIntent()
    }
  }

  state.posterBitmap?.let { poster ->
    Dialog(onDismissRequest = { viewModel.dismissPoster() }) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .background(LocalTheme.current.mainBackground)
          .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        Image(
          bitmap = poster.asImageBitmap(),
          contentDescription = null,
          contentScale = ContentScale.Fit,
          modifier = Modifier.fillMaxWidth().height(440.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
          SectionButton(text = stringResource(R.string.share)) { viewModel.sharePoster() }
          SectionButton(text = stringResource(R.string.close)) { viewModel.dismissPoster() }
        }
      }
    }
  }

  BackHandler { viewModel.consumeExportIntent() }

  Scaffold(
    topBar = { CommonAppBar(title = stringResource(R.string.annual_report), actions = emptyList()) },
    containerColor = LocalTheme.current.mainBackground,
  ) { contentPadding ->
    val report = state.report
    if (report == null) {
      Column(
        modifier = Modifier
          .padding(contentPadding)
          .fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        TextSecondary(text = stringResource(R.string.no_play_stat_data), fontSize = LocalReportTokens.current.titleSize)
      }
      return@Scaffold
    }

    LazyColumn(modifier = Modifier.padding(contentPadding)) {
      item {
        if (state.years.size > 1) {
          YearSelector(
            years = state.years,
            selected = state.year ?: report.year,
            onSelect = viewModel::selectYear
          )
        }
        Spacer(Modifier.height(tokens.sectionGap))
        // 这一页是"全部数据"附录，给个明确标识，避免和叙事流混淆
        TextSecondary(
          text = stringResource(R.string.story_all_data),
          fontSize = tokens.captionSize,
          modifier = Modifier.padding(horizontal = tokens.pagePadding)
        )
        Spacer(Modifier.height(tokens.sectionGap))
        MetricCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        ExtraMetricCard(report)
        state.previousReport?.let {
          Spacer(Modifier.height(tokens.sectionGap))
          CompareCard(report, it)
        }
        Spacer(Modifier.height(tokens.sectionGap))
        MomentsCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        TopSongsCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        TopArtistsCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        TopAlbumsCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        SkipCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        TrendCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        HourCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        WeekdayCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        HeatmapCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        LateNightCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        LoopCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        GenreCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        SourceCard(report)
        Spacer(Modifier.height(tokens.sectionGap))
        ActionRow(
          onGeneratePlaylist = viewModel::generatePlaylist,
          onShareCard = viewModel::generatePoster,
          onExport = viewModel::exportJsonl,
          onImport = { importLauncher.launch("*/*") },
          onClear = viewModel::clear
        )
        Spacer(Modifier.height(24.dp))
      }
    }
  }
}

@Composable
private fun YearSelector(years: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
  LazyRow(contentPadding = PaddingValues(horizontal = 12.dp)) {
    items(years) { year ->
      val isSelected = year == selected
      TextPrimary(
        text = year.toString(),
        fontSize = LocalReportTokens.current.titleSize,
        color = if (isSelected) LocalTheme.current.primary else LocalTheme.current.textSecondary,
        modifier = Modifier
          .padding(8.dp)
          .clickable { onSelect(year) }
      )
    }
  }
}

@Composable
private fun MetricCard(report: AnnualReport) {
  val context = LocalContext.current
  StoryCard {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      MetricItem(stringResource(R.string.stat_plays), report.plays.toString())
      MetricItem(stringResource(R.string.stat_listen_score), "%.1f".format(report.listenScore))
      MetricItem(stringResource(R.string.stat_completed), report.completedPlays.toString())
    }
    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      MetricItem(stringResource(R.string.stat_listen_ms), formatTime(context, report.listenMs))
      MetricItem(stringResource(R.string.stat_days), report.listenedDays.toString())
      MetricItem(stringResource(R.string.stat_first_listened), report.firstListenedSongs.toString())
    }
    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      MetricItem(stringResource(R.string.stat_songs), report.distinctSongs.toString())
      MetricItem(stringResource(R.string.stat_artists), report.distinctArtists.toString())
      MetricItem(stringResource(R.string.stat_albums), report.distinctAlbums.toString())
    }
    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      MetricItem(stringResource(R.string.stat_added_songs), report.addedSongs.toString())
    }
    // 统计起点晚于年初时，"首次收听/探索度"只能算下限，必须说明，否则会被当成真的
    if (!report.coverageComplete) {
      val from = report.trackingStartAt?.let { formatMonth(it) }
      if (from != null) {
        TextSecondary(
          text = stringResource(R.string.stat_coverage_note, from),
          fontSize = LocalReportTokens.current.captionSize,
          maxLine = 3,
          modifier = Modifier.padding(top = 10.dp)
        )
      }
    }
  }
}

@Composable
private fun ExtraMetricCard(report: AnnualReport) {
  val plays = report.plays
  val completeRate = if (plays > 0) report.completedPlays.toDouble() / plays else 0.0
  // 重复度与探索度都用"有效播放/首听"比"歌曲数"，与榜单口径一致（不再用总播放次数）
  val effectivePlays = if (report.validPlays > 0) report.validPlays else plays
  val repeat = if (report.distinctSongs > 0) effectivePlays.toDouble() / report.distinctSongs else 0.0
  val explore =
    if (report.distinctSongs > 0) report.firstListenedSongs.toDouble() / report.distinctSongs else 0.0

  StoryCard {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      MetricItem(stringResource(R.string.stat_complete_rate), formatPercent(completeRate))
      MetricItem(stringResource(R.string.stat_repeat), "%.2f".format(repeat))
    }
    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      MetricItem(stringResource(R.string.stat_explore), formatPercent(explore))
      MetricItem(
        stringResource(R.string.stat_streak),
        longestStreak(report.year, report.dailyDistribution).toString()
      )
    }
  }
}

@Composable
private fun CompareCard(current: AnnualReport, previous: AnnualReport) {
  val context = LocalContext.current
  StoryCard(title = stringResource(R.string.stat_compare) + " (" + previous.year + ")") {
    CompareRow(stringResource(R.string.stat_plays), previous.plays.toLong(), current.plays.toLong())
    CompareRow(
      stringResource(R.string.stat_listen_ms),
      previous.listenMs,
      current.listenMs
    ) { formatTime(context, it) }
    CompareRow(
      stringResource(R.string.stat_completed),
      previous.completedPlays.toLong(),
      current.completedPlays.toLong()
    )
    CompareRow(
      stringResource(R.string.stat_songs),
      previous.distinctSongs.toLong(),
      current.distinctSongs.toLong()
    )
  }
}

@Composable
private fun CompareRow(
  label: String,
  lastValue: Long,
  thisValue: Long,
  format: (Long) -> String = { it.toString() }
) {
  val delta = thisValue - lastValue
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    TextSecondary(text = label, fontSize = LocalReportTokens.current.bodySize, modifier = Modifier.weight(1f))
    TextPrimary(text = format(lastValue), fontSize = LocalReportTokens.current.bodySize)
    TextSecondary(text = " -> ", fontSize = LocalReportTokens.current.bodySize)
    TextPrimary(text = format(thisValue), fontSize = LocalReportTokens.current.bodySize)
    TextSecondary(
      text = if (delta >= 0) "  +" + format(delta) else "  " + format(delta),
      fontSize = LocalReportTokens.current.captionSize
    )
  }
}

@Composable
private fun MomentsCard(report: AnnualReport) {
  if (report.firstPlay == null && report.lastPlay == null) return
  StoryCard {
    report.firstPlay?.let { MomentRow(stringResource(R.string.stat_first_song), it) }
    if (report.firstPlay != null && report.lastPlay != null) {
      Spacer(Modifier.height(8.dp))
    }
    report.lastPlay?.let { MomentRow(stringResource(R.string.stat_last_song), it) }
  }
}

/**
 * 标签缺失时库里存的是字面量 `<unknown>`，不要原样丢给用户。
 * 榜单、时刻卡、跳过榜都要走这里，别再各写一份（漏一处就会露出 `<unknown>`）。
 */
@Composable
private fun artistText(artist: String): String =
  if (isUnknownArtist(artist)) stringResource(R.string.unknown_artist) else artist

@Composable
private fun MomentRow(label: String, moment: SongMoment) {
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    TextSecondary(text = label, fontSize = LocalReportTokens.current.captionSize)
    Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
      TextPrimary(text = moment.title, fontSize = LocalReportTokens.current.bodySize)
      TextSecondary(text = artistText(moment.artist), fontSize = LocalReportTokens.current.captionSize)
    }
  }
}

@Composable
private fun MetricItem(label: String, value: String) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    TextPrimary(text = value, fontSize = 20.sp)
    TextSecondary(text = label, fontSize = LocalReportTokens.current.captionSize)
  }
}

@Composable
private fun TopSongsCard(report: AnnualReport) {
  StoryCard(title = stringResource(R.string.stat_top_songs)) {
    report.topSongs.forEachIndexed { index, item ->
      RankRow(index + 1, item.title, item.artist, item.listenedMs, item.plays, item.playScore)
    }
  }
}

@Composable
private fun TopArtistsCard(report: AnnualReport) {
  StoryCard(title = stringResource(R.string.stat_top_artists)) {
    report.topArtists.forEachIndexed { index, item ->
      RankRow(index + 1, item.name, "", item.listenedMs, item.plays, item.playScore)
    }
  }
}

@Composable
private fun TopAlbumsCard(report: AnnualReport) {
  StoryCard(title = stringResource(R.string.stat_top_albums)) {
    report.topAlbums.forEachIndexed { index, item ->
      RankRow(index + 1, item.name, "", item.listenedMs, item.plays, item.playScore)
    }
  }
}

@Composable
private fun SkipCard(report: AnnualReport) {
  if (report.skipTop.isEmpty()) return
  StoryCard(title = stringResource(R.string.stat_skip_top)) {
    report.skipTop.take(5).forEachIndexed { index, item ->
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        TextPrimary(
          text = (index + 1).toString(),
          fontSize = LocalReportTokens.current.titleSize,
          color = LocalTheme.current.secondary
        )
        Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
          TextPrimary(text = item.title, fontSize = LocalReportTokens.current.bodySize)
          if (item.artist.isNotBlank()) {
            TextSecondary(text = artistText(item.artist), fontSize = LocalReportTokens.current.captionSize)
          }
        }
        Column(horizontalAlignment = Alignment.End) {
          TextPrimary(
            text = stringResource(R.string.stat_skip_count, item.skips),
            fontSize = LocalReportTokens.current.bodySize
          )
          TextSecondary(
            text = stringResource(R.string.stat_plays_unit, item.plays),
            fontSize = LocalReportTokens.current.captionSize
          )
        }
      }
    }
  }
}

/**
 * 榜单行。右侧主指标是**遍数**（百分比之和 = 相当于完整听了几遍），
 * 它才是排序依据；次数与时长退居说明行，否则用户看不出为什么这么排。
 */
@Composable
private fun RankRow(
  rank: Int,
  title: String,
  subtitle: String,
  listenMs: Long,
  plays: Int,
  rounds: Double
) {
  val context = LocalContext.current
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    TextPrimary(text = rank.toString(), fontSize = LocalReportTokens.current.titleSize, color = LocalTheme.current.secondary)
    Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
      TextPrimary(text = title, fontSize = LocalReportTokens.current.bodySize)
      if (subtitle.isNotBlank()) {
        TextSecondary(text = artistText(subtitle), fontSize = LocalReportTokens.current.captionSize)
      }
    }
    Column(horizontalAlignment = Alignment.End) {
      TextPrimary(
        text = stringResource(R.string.stat_rounds_unit, "%.1f".format(rounds)),
        fontSize = LocalReportTokens.current.bodySize
      )
      TextSecondary(
        text = stringResource(R.string.stat_plays_unit, plays) + " · " + formatTime(context, listenMs),
        fontSize = LocalReportTokens.current.captionSize
      )
    }
  }
}

@Composable
private fun TrendCard(report: AnnualReport) {
  if (report.monthDistribution.isEmpty()) return
  val tokens = LocalReportTokens.current
  // ChartFrame 不含外边距（它假设外层 StoryPage 已留白），附录页要自己补，否则标题会贴到屏幕边缘
  Box(modifier = Modifier.padding(horizontal = tokens.pagePadding)) {
    TrendLineChart(
      title = stringResource(R.string.stat_trend),
      months = report.monthDistribution,
      height = 120.dp
    )
  }
}

@Composable
private fun HourCard(report: AnnualReport) {
  if (report.hourDistribution.isEmpty()) return
  val counts = IntArray(24)
  report.hourDistribution.forEach { if (it.hour in 0..23) counts[it.hour] = it.plays }
  val maxPlays = counts.max().coerceAtLeast(1)

  StoryCard(title = stringResource(R.string.stat_hours)) {
    Row(
      modifier = Modifier.fillMaxWidth().height(64.dp),
      verticalAlignment = Alignment.Bottom,
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      counts.forEachIndexed { hour, count ->
        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
          Box(
            modifier = Modifier
              .width(5.dp)
              .height((44f * count / maxPlays).coerceAtLeast(if (count > 0) 2f else 1f).dp)
              .background(
                if (count > 0) LocalTheme.current.primary else LocalTheme.current.textSecondary
              )
          )
          TextSecondary(text = if (hour % 6 == 0) hour.toString() else "", fontSize = 9.sp)
        }
      }
    }
  }
}

@Composable
private fun WeekdayCard(report: AnnualReport) {
  if (report.weekdayDistribution.isEmpty()) return
  val labels = listOf(
    stringResource(R.string.weekday_sun),
    stringResource(R.string.weekday_mon),
    stringResource(R.string.weekday_tue),
    stringResource(R.string.weekday_wed),
    stringResource(R.string.weekday_thu),
    stringResource(R.string.weekday_fri),
    stringResource(R.string.weekday_sat)
  )
  val byWeekday = HashMap<Int, Int>()
  report.weekdayDistribution.forEach { byWeekday[it.weekday] = it.plays }
  val maxPlays = (1..7).maxOf { byWeekday[it] ?: 0 }.coerceAtLeast(1)

  StoryCard(title = stringResource(R.string.stat_weekday)) {
    Row(
      modifier = Modifier.fillMaxWidth().height(56.dp),
      verticalAlignment = Alignment.Bottom,
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      (1..7).forEach { weekday ->
        val count = byWeekday[weekday] ?: 0
        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
          Box(
            modifier = Modifier
              .width(14.dp)
              .height((36f * count / maxPlays).coerceAtLeast(if (count > 0) 2f else 1f).dp)
              .background(
                if (count > 0) LocalTheme.current.primary else LocalTheme.current.textSecondary
              )
          )
          TextSecondary(text = labels[weekday - 1], fontSize = 10.sp)
        }
      }
    }
  }
}

@Composable
private fun HeatmapCard(report: AnnualReport) {
  if (report.dailyDistribution.isEmpty()) return
  val byDay = HashMap<Pair<Int, Int>, Long>()
  report.dailyDistribution.forEach { byDay[it.month to it.day] = it.listenedMs }
  val maxMs = report.dailyDistribution.maxOf { it.listenedMs }.coerceAtLeast(1L)
  val daysInMonth = intArrayOf(31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)

  StoryCard(title = stringResource(R.string.stat_heatmap)) {
    for (month in 1..12) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        TextSecondary(
          text = "%02d".format(month),
          fontSize = 9.sp,
          modifier = Modifier.width(20.dp)
        )
        for (day in 1..daysInMonth[month - 1]) {
          val ms = byDay[month to day] ?: 0L
          val alpha = if (ms <= 0) 0.08f else (0.25f + 0.75f * ms / maxMs).toFloat()
          Box(
            modifier = Modifier
              .padding(0.5.dp)
              .size(7.dp)
              .background(LocalTheme.current.primary.copy(alpha = alpha))
          )
        }
      }
    }
  }
}

@Composable
private fun LateNightCard(report: AnnualReport) {
  val context = LocalContext.current
  val late = report.hourDistribution.filter { it.hour in 0..5 }
  val latePlays = late.sumOf { it.plays }
  val lateMs = late.sumOf { it.listenedMs }
  if (latePlays == 0) return
  val ratio = if (report.plays > 0) latePlays.toDouble() / report.plays else 0.0

  StoryCard(title = stringResource(R.string.stat_late_night)) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      MetricItem(stringResource(R.string.stat_late_night_ratio), formatPercent(ratio))
      MetricItem(stringResource(R.string.stat_listen_ms), formatTime(context, lateMs))
      MetricItem(stringResource(R.string.stat_plays), latePlays.toString())
    }
    if (report.lateNightTopSongs.isNotEmpty()) {
      Spacer(Modifier.height(8.dp))
      TextSecondary(text = stringResource(R.string.stat_late_night_top), fontSize = LocalReportTokens.current.captionSize)
      report.lateNightTopSongs.take(3).forEachIndexed { index, item ->
        RankRow(index + 1, item.title, item.artist, item.listenedMs, item.plays, item.playScore)
      }
    }
  }
}

@Composable
private fun LoopCard(report: AnnualReport) {
  if (report.loopTop.isEmpty()) return
  StoryCard(title = stringResource(R.string.stat_loop_top)) {
    report.loopTop.take(5).forEachIndexed { index, item ->
      Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        TextPrimary(
          text = (index + 1).toString(),
          fontSize = LocalReportTokens.current.titleSize,
          color = LocalTheme.current.secondary
        )
        Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
          TextPrimary(text = item.title, fontSize = LocalReportTokens.current.bodySize)
          if (item.artist.isNotBlank()) {
            TextSecondary(text = artistText(item.artist), fontSize = LocalReportTokens.current.captionSize)
          }
        }
        TextPrimary(text = item.loops.toString() + " x", fontSize = LocalReportTokens.current.bodySize)
      }
    }
  }
}

@Composable
private fun GenreCard(report: AnnualReport) {
  if (report.genreBreakdown.isEmpty()) return
  val context = LocalContext.current
  StoryCard(title = stringResource(R.string.stat_genre)) {
    report.genreBreakdown.forEach { g ->
      Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        TextPrimary(text = g.genre, fontSize = LocalReportTokens.current.bodySize)
        TextSecondary(
          text = g.plays.toString() + "  ·  " + formatTime(context, g.listenedMs),
          fontSize = LocalReportTokens.current.captionSize
        )
      }
    }
  }
}

@Composable
private fun SourceCard(report: AnnualReport) {
  StoryCard(title = stringResource(R.string.stat_sources)) {
    report.sourceBreakdown.forEach { s ->
      Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        TextPrimary(text = sourceLabel(s.source), fontSize = LocalReportTokens.current.bodySize)
        TextSecondary(text = s.plays.toString(), fontSize = LocalReportTokens.current.bodySize)
      }
    }
  }
}

@Composable
private fun ActionRow(
  onGeneratePlaylist: () -> Unit,
  onShareCard: () -> Unit,
  onExport: () -> Unit,
  onImport: () -> Unit,
  onClear: () -> Unit
) {
  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      SectionButton(text = stringResource(R.string.generate_playlist), onClick = onGeneratePlaylist)
      SectionButton(text = stringResource(R.string.share_card), onClick = onShareCard)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      SectionButton(text = stringResource(R.string.export_jsonl), onClick = onExport)
      SectionButton(text = stringResource(R.string.import_jsonl), onClick = onImport)
      SectionButton(text = stringResource(R.string.clear_play_stats), onClick = onClear)
    }
  }
}

@Composable
private fun SectionButton(text: String, onClick: () -> Unit) {
  androidx.compose.material3.Text(
    text = text,
    color = LocalTheme.current.primary,
    fontSize = LocalReportTokens.current.bodySize,
    modifier = Modifier
      .padding(vertical = 12.dp)
      .clickable { onClick() }
  )
}

private fun formatTime(context: Context, ms: Long): String {
  val hours = ms / 3600000.0
  return if (hours >= 1) {
    context.getString(R.string.poster_hours, hours)
  } else {
    context.getString(R.string.poster_minutes, (ms / 60000L).toInt())
  }
}

private fun formatPercent(value: Double): String = "%.0f%%".format(value * 100)

/** 只取「年月」用于"统计自 X"这类说明文字。 */
private fun formatMonth(ms: Long): String {
  val cal = Calendar.getInstance().apply { timeInMillis = ms }
  return "%d 年 %d 月".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
}

private fun longestStreak(year: Int, days: List<DayCount>): Int {
  if (days.isEmpty()) return 0
  val set = days.map { it.month to it.day }.toHashSet()
  val cal = Calendar.getInstance().apply {
    clear()
    set(year, Calendar.JANUARY, 1)
  }
  val daysInYear = if (cal.getActualMaximum(Calendar.DAY_OF_YEAR) >= 366) 366 else 365
  var best = 0
  var current = 0
  repeat(daysInYear) {
    val key = (cal.get(Calendar.MONTH) + 1) to cal.get(Calendar.DAY_OF_MONTH)
    if (set.contains(key)) {
      current++
      if (current > best) best = current
    } else {
      current = 0
    }
    cal.add(Calendar.DAY_OF_MONTH, 1)
  }
  return best
}
