package remix.myplayer.ui.screen.report

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import remix.myplayer.R
import remix.myplayer.data.model.report.AnnualReport
import remix.myplayer.ui.component.report.StoryCard
import remix.myplayer.ui.screen.playing.MiniRecord
import remix.myplayer.ui.screen.playing.paperGrain
import remix.myplayer.ui.screen.playing.postmark
import remix.myplayer.ui.screen.playing.smileSticker
import remix.myplayer.ui.theme.AppearanceMark
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.theme.report.LocalReportTokens
import remix.myplayer.ui.theme.report.reportLocale
import java.text.DateFormatSymbols
import java.text.NumberFormat

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun YearSummary(report: AnnualReport) {
  val theme = LocalTheme.current
  val tokens = LocalReportTokens.current
  val fill = when (theme.skin) {
    Skin.POP -> theme.accent
    Skin.MEMO -> Color(0xfffff3da)
    else -> tokens.cardBg
  }
  val ink = when (theme.skin) {
    Skin.POP -> theme.onAccent
    Skin.MEMO -> Color(0xff173b38)
    Skin.PULSE -> tokens.accent
    else -> tokens.textPrimary
  }
  val paper = theme.skin == Skin.RECORD || theme.skin == Skin.MEMO
  BoxWithConstraints(
    Modifier.fillMaxWidth().padding(horizontal = tokens.pagePadding)
      .clip(theme.cardShape).background(fill).border(if (theme.skin == Skin.POP) 2.dp else 1.dp,
        if (theme.skin == Skin.POP) ink else theme.outline, theme.cardShape)
      .then(if (paper) Modifier.paperGrain() else Modifier)
      .padding(tokens.cardPadding)
  ) {
    val small = maxWidth < 248.dp * LocalDensity.current.fontScale
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.report_total), color = ink, fontSize = tokens.captionSize)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          val total = NumberFormat.getIntegerInstance(reportLocale()).format(report.listenMs / 60_000)
          Text(total, Modifier.alignByBaseline(), fontFamily = tokens.headingFont,
            fontSize = if (small || total.length > 6) 32.sp else 42.sp, fontWeight = FontWeight.Bold, color = ink)
          Text(stringResource(R.string.report_minutes), Modifier.alignByBaseline(), color = ink,
            fontSize = tokens.captionSize)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(pluralStringResource(R.plurals.report_days, report.listenedDays, report.listenedDays),
            color = ink, fontSize = tokens.captionSize)
          Text(pluralStringResource(R.plurals.report_plays, report.plays, report.plays),
            color = ink, fontSize = tokens.captionSize)
        }
      }
      if (!small) YearEmblem(report.year)
    }
  }
}

@Composable
private fun YearEmblem(year: Int) {
  val theme = LocalTheme.current
  val tokens = LocalReportTokens.current
  val modifier = Modifier.size(76.dp)
  val label = stringResource(R.string.player_stamp)
  when (theme.skin) {
    Skin.RECORD -> MiniRecord(theme.appearance.vinyl, modifier)
    Skin.MEMO -> Canvas(modifier) {
      scale(size.width / 82f, Offset.Zero) { translate(-210f, -208f) { postmark(year, label) } }
    }
    Skin.POP -> Canvas(modifier) { smileSticker(center, size.width * .39f) }
    Skin.WHITE -> Canvas(modifier) {
      // Printed catalogue number. Its fixed artboard keeps the digits clear of the metrics.
      scale(size.width / 76f, Offset.Zero) {
        val ink = tokens.accent
        drawRect(ink, Offset(6f, 10f), Size(64f, 1.5f))
        repeat(24) { i ->
          val x = 6f + i * 2.7f
          val width = when (i % 5) {
            0, 2 -> 2f
            1 -> 1.25f
            else -> .65f
          }
          drawRect(ink, Offset(x, 16f), Size(width, if (i == 0 || i == 23) 28f else 24f))
        }
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
          color = ink.toArgb()
          typeface = android.graphics.Typeface.MONOSPACE
          textAlign = android.graphics.Paint.Align.CENTER
          textSize = 15f
        }
        drawContext.canvas.nativeCanvas.drawText(year.toString().toCharArray().joinToString(" "), 38f, 58f, paint)
        drawRect(ink, Offset(6f, 65f), Size(64f, 1.5f))
      }
    }
    else -> AppearanceMark(theme.skin.player, modifier)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListeningMonths(report: AnnualReport) {
  val theme = LocalTheme.current
  val tokens = LocalReportTokens.current
  var byTime by rememberSaveable { mutableStateOf(true) }
  val byMonth = report.monthDistribution.associateBy { it.month }
  val values = (1..12).map { month ->
    val item = byMonth[month]
    if (byTime) item?.listenedMs ?: 0L else item?.plays?.toLong() ?: 0L
  }
  val peak = values.indices.maxBy { values[it] }
  val maximum = values[peak].coerceAtLeast(1L)
  var selected by rememberSaveable(report.year, byTime) { mutableIntStateOf(peak) }
  val names = DateFormatSymbols(reportLocale()).shortMonths
  val labels = values.mapIndexed { index, value ->
    val count = if (byTime) stringResource(R.string.poster_minutes, (value / 60_000).toInt())
      else pluralStringResource(R.plurals.report_plays, value.toInt(), value.toInt())
    stringResource(R.string.report_month_value, names[index], count)
  }

  StoryCard {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
      itemVerticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.report_months), fontSize = tokens.titleSize,
        color = tokens.textPrimary, fontWeight = FontWeight.Bold, fontFamily = tokens.headingFont)
      Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (time in listOf(true, false)) {
          val active = time == byTime
          Text(stringResource(if (time) R.string.report_time else R.string.report_count),
            Modifier.heightIn(min = 44.dp).selectable(active, role = Role.Tab) { byTime = time }
              .padding(vertical = 7.dp).background(if (active) theme.accent else theme.selection, theme.controlShape)
              .padding(horizontal = 12.dp, vertical = 6.dp),
            color = if (active) theme.onAccent else theme.textPrimary, fontSize = tokens.captionSize,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
        }
      }
    }
    Text(labels[selected], color = tokens.accent, fontSize = tokens.captionSize, fontWeight = FontWeight.Medium)
    Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.Bottom) {
      values.forEachIndexed { i, value ->
        val active = i == selected
        val color = if (active) tokens.accent else tokens.accent.copy(.50f)
        Column(Modifier.weight(1f).selectable(active, role = Role.Tab) { selected = i }
          .semantics { contentDescription = labels[i] }, horizontalAlignment = Alignment.CenterHorizontally) {
          Canvas(Modifier.height(76.dp).fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
            if (value <= 0 || size.width <= 0) return@Canvas
            val height = (size.height * (value.toDouble() / maximum).toFloat()).coerceAtLeast(2.dp.toPx())
            val pos = Offset(0f, size.height - height)
            val bar = Size(size.width, height)
            val round = CornerRadius(size.width * .4f)
            when (theme.skin) {
              Skin.PULSE -> {
                val step = 4.dp.toPx()
                var y = size.height
                while (y > pos.y) {
                  drawLine(color, Offset(0f, y), Offset(size.width, y), step * .60f)
                  y -= step
                }
              }
              Skin.POP -> {
                drawRoundRect(if (active) theme.secondary else color, pos, bar, round)
                drawRoundRect(theme.textPrimary, pos, bar, round, style = Stroke(1.dp.toPx()))
              }
              Skin.MIST -> drawRoundRect(Brush.verticalGradient(listOf(color, color.copy(.12f)), pos.y, size.height),
                pos, bar, round)
              Skin.FLOW -> drawRoundRect(color, pos, bar, round)
              else -> drawRect(color, pos, bar)
            }
          }
          Text((i + 1).toString(), fontSize = 10.sp, color = if (active) tokens.accent else tokens.textSecondary,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
        }
      }
    }
  }
}
