package remix.myplayer.ui.screen.report

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import remix.myplayer.R
import remix.myplayer.data.model.report.AnnualReport
import remix.myplayer.ui.theme.report.ReportTokenDefaults
import remix.myplayer.ui.theme.report.ReportTokens

/**
 * P2：年度报告海报渲染器。
 *
 * 用 Canvas 离屏绘制固定尺寸的分享图（不依赖 Compose 生命周期）。
 * 海报和预览共享当前年度色与主题，原版保持既有样式。
 */
object ReportPoster {

  const val WIDTH = 1080
  const val HEIGHT = 1620

  private const val PAD = 80f

  /** 排名行距与段落节奏：两段榜单共用一套节奏，段落间距必须与指标卡之后的间距一致。 */
  private const val LIST_ROWS = 3
  private const val LIST_FIRST_ROW_OFFSET = 62f
  private const val LIST_ROW_PITCH = 58f
  private const val SECTION_GAP = 90f

  /** 指标卡：值文本超出可用宽度时按 2f 步进缩字，缩到下限仍放不下才省略。 */
  private const val METRIC_CARD_WIDTH = 215f
  private const val METRIC_CARD_GAP = 20f
  private const val METRIC_CARD_HEIGHT = 150f
  private const val METRIC_VALUE_SIZE = 50f
  private const val METRIC_VALUE_MIN_SIZE = 30f
  private const val METRIC_LABEL_SIZE = 26f
  private const val METRIC_LABEL_MIN_SIZE = 18f
  private const val METRIC_TEXT_INSET = 12f

  private const val HEATMAP_CELL = 8f
  private const val HEATMAP_GAP = 2f

  /** 榜单两列的起点与可用宽度：宽度必须由画布反推，否则副标题会冲出右边界。 */
  private const val LIST_RANK_X = PAD + 60f
  private const val LIST_SUB_X = PAD + 720f
  private const val LIST_COLUMN_GAP = 20f
  private const val LIST_TITLE_WIDTH = LIST_SUB_X - LIST_RANK_X - LIST_COLUMN_GAP
  private const val LIST_SUB_WIDTH = WIDTH - PAD - LIST_SUB_X

  /** 不得出现在行首的标点（中文避头点）。 */
  private const val NO_LINE_START = "，。、；：？！）］｝」』〉》”’·…—～%,.!?:;)]}"

  private const val SONGS_TOP = 880f

  /** 热力图是图块，与上方榜单的间距单独取，比文字段落略紧，避免底部压到页脚。 */
  private const val HEATMAP_GAP_ABOVE = 74f

  private val ARTISTS_TOP = nextSectionTop(SONGS_TOP)
  private val HEATMAP_TOP = lastRowBaseline(ARTISTS_TOP) + HEATMAP_GAP_ABOVE

  /** 一段榜单最后一行文字的基线。 */
  private fun lastRowBaseline(top: Float) =
    top + LIST_FIRST_ROW_OFFSET + LIST_ROW_PITCH * (LIST_ROWS - 1)

  /** 一段榜单结束后的下一个段落标题基线。 */
  private fun nextSectionTop(top: Float) = lastRowBaseline(top) + SECTION_GAP

  fun render(
    context: Context,
    report: AnnualReport,
    story: ReportStoryResult,
    tokens: ReportTokens = ReportTokenDefaults.Dark
  ): Bitmap {
    val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    drawBackground(canvas, tokens)

    canvas.drawText(report.year.toString(), PAD, 200f, heading(tokens, tokens.textPrimary, 132f))
    canvas.drawText(
      context.getString(R.string.poster_subtitle),
      PAD,
      272f,
      paint(tokens.textSecondary, 42f)
    )

    val keywordText = story.keywords.joinToString(" · ") { context.getString(it.titleRes) }
    val keywordPaint = heading(tokens, tokens.accent, 60f)
    val available = WIDTH - PAD * 2
    while (keywordPaint.textSize > 34f && keywordPaint.measureText(keywordText) > available) {
      keywordPaint.textSize -= 2f
    }
    canvas.drawText(ellipsize(keywordText, keywordPaint, available), PAD, 380f, keywordPaint)

    val storyPaint = paint(tokens.textPrimary, 34f)
    var y = 452f
    wrap(buildStory(context, report, story), storyPaint, WIDTH - PAD * 2).forEach { line ->
      canvas.drawText(line, PAD, y, storyPaint)
      y += 48f
    }

    drawMetrics(context, canvas, report, 640f, tokens)
    drawList(
      context,
      canvas,
      context.getString(R.string.poster_top_songs),
      report.topSongs.take(LIST_ROWS).map {
        it.title to if (isUnknownArtist(it.artist)) context.getString(R.string.unknown_artist) else it.artist
      },
      SONGS_TOP,
      tokens
    )
    drawList(
      context,
      canvas,
      context.getString(R.string.poster_top_artists),
      report.topArtists.take(LIST_ROWS).map { it.name to "" },
      ARTISTS_TOP,
      tokens
    )
    drawHeatmap(canvas, report, HEATMAP_TOP, tokens)

    canvas.drawText(
      context.getString(R.string.poster_footer),
      PAD,
      HEIGHT - 50f,
      paint(tokens.textFooter, 26f)
    )

    return bitmap
  }

  private fun drawBackground(canvas: Canvas, tokens: ReportTokens) {
    val paint = Paint().apply {
      shader = LinearGradient(
        0f, 0f, 0f, HEIGHT.toFloat(),
        tokens.bgTop.toArgb(),
        tokens.bgBottom.toArgb(),
        Shader.TileMode.CLAMP
      )
    }
    canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), paint)
  }

  private fun drawMetrics(
    context: Context,
    canvas: Canvas,
    report: AnnualReport,
    top: Float,
    tokens: ReportTokens
  ) {
    val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tokens.cardBg.toArgb() }
    val radius = tokens.cardRadius.value * 1.5f
    val valuePaint = paint(tokens.textPrimary, METRIC_VALUE_SIZE, true)
    val labelPaint = paint(tokens.textSecondary, METRIC_LABEL_SIZE)

    val plays = report.plays.toString()
    val time = formatDuration(context, report.listenMs)
    val days = report.listenedDays.toString()
    val complete = String.format("%.0f%%", if (report.plays > 0) {
      report.completedPlays * 100.0 / report.plays
    } else {
      0.0
    })

    val items = listOf(
      plays to context.getString(R.string.poster_metric_plays),
      time to context.getString(R.string.poster_metric_time),
      days to context.getString(R.string.poster_metric_days),
      complete to context.getString(R.string.poster_metric_complete)
    )

    val textWidth = METRIC_CARD_WIDTH - METRIC_TEXT_INSET * 2f

    items.forEachIndexed { index, item ->
      val left = PAD + index * (METRIC_CARD_WIDTH + METRIC_CARD_GAP)
      canvas.drawRoundRect(
        RectF(left, top, left + METRIC_CARD_WIDTH, top + METRIC_CARD_HEIGHT),
        radius, radius, cardPaint
      )
      val centerX = left + METRIC_CARD_WIDTH / 2f
      drawCenteredFitted(
        canvas, item.first, centerX, top + 72f, valuePaint, textWidth, METRIC_VALUE_MIN_SIZE
      )
      drawCenteredFitted(
        canvas, item.second, centerX, top + 118f, labelPaint, textWidth, METRIC_LABEL_MIN_SIZE
      )
    }
  }

  private fun drawList(
    context: Context,
    canvas: Canvas,
    title: String,
    items: List<Pair<String, String>>,
    top: Float,
    tokens: ReportTokens
  ) {
    canvas.drawText(title, PAD, top, heading(tokens, tokens.accent, 36f))

    val rankPaint = paint(tokens.accent, 34f, true)
    val titlePaint = paint(tokens.textPrimary, 36f)
    val subPaint = paint(tokens.textSecondary, 28f)

    items.forEachIndexed { index, item ->
      val baseline = top + LIST_FIRST_ROW_OFFSET + index * LIST_ROW_PITCH
      canvas.drawText((index + 1).toString(), PAD, baseline, rankPaint)
      canvas.drawText(ellipsize(item.first, titlePaint, LIST_TITLE_WIDTH), LIST_RANK_X, baseline, titlePaint)
      if (item.second.isNotEmpty()) {
        canvas.drawText(ellipsize(item.second, subPaint, LIST_SUB_WIDTH), LIST_SUB_X, baseline, subPaint)
      }
    }
  }

  private fun drawHeatmap(canvas: Canvas, report: AnnualReport, top: Float, tokens: ReportTokens) {
    val byDay = HashMap<Pair<Int, Int>, Long>()
    report.dailyDistribution.forEach { byDay[it.month to it.day] = it.listenedMs }
    val maxMs = report.dailyDistribution.maxOfOrNull { it.listenedMs }?.coerceAtLeast(1L) ?: 1L

    val cell = HEATMAP_CELL
    val gap = HEATMAP_GAP
    val baseColor = tokens.accent.toArgb()
    val cellPaint = Paint()

    for (month in 1..12) {
      for (day in 1..report.daysInMonth[month - 1]) {
        val ms = byDay[month to day] ?: 0L
        val alpha = if (ms <= 0) 22 else (60 + 195 * ms / maxMs).toInt().coerceAtMost(255)
        cellPaint.color = Color.argb(
          alpha,
          Color.red(baseColor),
          Color.green(baseColor),
          Color.blue(baseColor)
        )
        val left = PAD + (day - 1) * (cell + gap)
        val cellTop = top + (month - 1) * (cell + gap)
        canvas.drawRect(left, cellTop, left + cell, cellTop + cell, cellPaint)
      }
    }
  }

  private fun buildStory(context: Context, report: AnnualReport, story: ReportStoryResult): String {
    return context.getString(
      R.string.story_template,
      formatDuration(context, report.listenMs),
      report.distinctSongs,
      story.peakHour,
      report.firstListenedSongs
    )
  }

  private fun formatDuration(context: Context, ms: Long): String {
    val hours = ms / 3600000.0
    return if (hours >= 1) {
      context.getString(R.string.poster_hours, hours)
    } else {
      context.getString(R.string.poster_minutes, (ms / 60000L).toInt())
    }
  }

  private fun heading(tokens: ReportTokens, color: ComposeColor, size: Float) =
    paint(color, size, bold = true).apply {
      val base = when (tokens.headingFont) {
        FontFamily.Serif -> Typeface.SERIF
        FontFamily.Monospace -> Typeface.MONOSPACE
        else -> Typeface.DEFAULT
      }
      typeface = Typeface.create(base, Typeface.BOLD)
    }

  private fun paint(color: ComposeColor, size: Float, bold: Boolean = false): Paint =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
      this.color = color.toArgb()
      textSize = size
      typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

  private fun drawCentered(canvas: Canvas, text: String, centerX: Float, baseline: Float, paint: Paint) {
    canvas.drawText(text, centerX - paint.measureText(text) / 2f, baseline, paint)
  }

  /**
   * 居中绘制，超出 [maxWidth] 时按 2f 步进缩字，缩到 [minTextSize] 仍放不下才加省略号。
   * 指标卡宽度固定，动态数值（如 1234.5 小时）必须靠这条规则兜住，否则会压到相邻卡片。
   */
  private fun drawCenteredFitted(
    canvas: Canvas,
    text: String,
    centerX: Float,
    baseline: Float,
    paint: Paint,
    maxWidth: Float,
    minTextSize: Float
  ) {
    val baseTextSize = paint.textSize
    var size = baseTextSize
    while (size > minTextSize && paint.measureText(text) > maxWidth) {
      size -= 2f
      paint.textSize = size
    }
    val fitted = if (paint.measureText(text) > maxWidth) ellipsize(text, paint, maxWidth) else text
    drawCentered(canvas, fitted, centerX, baseline, paint)
    paint.textSize = baseTextSize
  }

  private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
    if (paint.measureText(text) <= maxWidth) return text
    var end = text.length
    while (end > 0 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
      end--
    }
    return text.substring(0, end) + "…"
  }

  /**
   * 按宽度折行，并对中文做避头点处理：标点不落在行首（挤在上一行行尾，即标点悬挂）。
   */
  private fun wrap(text: String, paint: Paint, maxWidth: Float): List<String> {
    val lines = ArrayList<String>()
    val sb = StringBuilder()
    for (ch in text) {
      val hangsAtLineEnd = NO_LINE_START.indexOf(ch) >= 0
      val candidate = sb.toString() + ch
      if (sb.isNotEmpty() && !hangsAtLineEnd && paint.measureText(candidate) > maxWidth) {
        lines.add(sb.toString())
        sb.setLength(0)
      }
      sb.append(ch)
    }
    if (sb.isNotEmpty()) lines.add(sb.toString())
    return lines
  }
}
