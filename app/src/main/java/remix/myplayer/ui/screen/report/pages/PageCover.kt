package remix.myplayer.ui.screen.report.pages

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import remix.myplayer.R
import remix.myplayer.data.model.report.AnnualReport
import remix.myplayer.ui.component.report.Caption
import remix.myplayer.ui.component.report.FadeInStaggered
import remix.myplayer.ui.component.report.StoryPage
import remix.myplayer.ui.screen.report.ReportStoryResult
import remix.myplayer.ui.theme.report.LocalReportTokens

/** S0 开场：年份 + 主题词 + 开始提示。 */
@Composable
fun PageCover(report: AnnualReport, story: ReportStoryResult) {
  val tokens = LocalReportTokens.current

  // joinToString 的 transform 不是 inline  lambda，不能在里面调 stringResource，
  // 因此先用 forEach（inline）把资源解析成字符串。
  val keywordLabels = ArrayList<String>(story.keywords.size)
  story.keywords.forEach { keywordLabels.add(stringResource(it.titleRes)) }

  StoryPage {
    FadeInStaggered(0) {
      Text(
        text = report.year.toString(),
        fontSize = minOf(112f, (LocalConfiguration.current.screenWidthDp - 40) /
          (2.8f * LocalDensity.current.fontScale)).coerceAtLeast(28f).sp,
        fontFamily = tokens.headingFont,
        fontWeight = FontWeight.Bold,
        color = tokens.textPrimary
      )
    }
    Spacer(Modifier.height(48.dp))
    FadeInStaggered(1) {
      Text(
        text = keywordLabels.joinToString(" · "),
        fontSize = tokens.titleSize * 1.35f,
        fontFamily = tokens.headingFont, textAlign = TextAlign.Center,
        fontWeight = FontWeight.Bold,
        color = tokens.accent
      )
    }
    Spacer(Modifier.height(24.dp))
    FadeInStaggered(2) {
      Caption(stringResource(R.string.story_start_hint), color = tokens.textFooter)
    }
  }
}
