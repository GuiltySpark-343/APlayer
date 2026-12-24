package remix.myplayer.ui.screen.report

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import remix.myplayer.data.prefs.ThemePrefs
import remix.myplayer.ui.component.report.StoryPager
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.viewmodel.AnnualReportViewModel
import remix.myplayer.viewmodel.ReportUiState

/** Both views read the same selected year's report. Imported plays can lack album colours. */
@Composable
internal fun ReportStoryScreen(viewModel: AnnualReportViewModel, state: ReportUiState) {
  val report = state.report ?: return
  val context = LocalContext.current
  val story = remember(report) { ReportStory.analyze(report) }
  val pages = remember(report, state.paletteColors) {
    StoryPages.visible(report).filterNot { it.id == "colors" && state.paletteColors.isEmpty() }
  }
  // Classic starts on the poster. A themed report opens the story at its cover.
  val theme = LocalTheme.current
  val first = if (theme.isClassic) pages.lastIndex else 0
  val storyTheme = if (theme.isClassic) theme.copy(theme = ThemePrefs.DARK) else theme
  CompositionLocalProvider(LocalTheme provides storyTheme) {
    StoryPager(pageCount = pages.size, initialPage = first) { page ->
      renderStoryPage(
        page, report, story, context, viewModel, state.paletteColors, state.bestOverrides, pages
      )
    }
  }
}
