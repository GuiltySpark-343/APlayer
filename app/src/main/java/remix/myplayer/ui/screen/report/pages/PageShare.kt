package remix.myplayer.ui.screen.report.pages

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import remix.myplayer.R
import remix.myplayer.ui.component.report.Caption
import remix.myplayer.ui.component.report.StoryPage
import remix.myplayer.ui.screen.report.SectionButton
import remix.myplayer.ui.theme.report.LocalReportTokens
import remix.myplayer.viewmodel.AnnualReportViewModel

@Composable
fun PageShare(viewModel: AnnualReportViewModel) {
  val tokens = LocalReportTokens.current
  val state by viewModel.state.collectAsStateWithLifecycle()
  LaunchedEffect(state.year, tokens) { viewModel.generatePoster(tokens) }

  StoryPage {
    val bitmap = state.posterBitmap?.takeIf { state.posterTokens == tokens }
    if (bitmap == null) {
      Caption(stringResource(R.string.story_poster_loading))
    } else {
      Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = stringResource(R.string.share_card),
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxWidth().height(360.dp)
      )
      Spacer(Modifier.height(16.dp))
      SectionButton(text = stringResource(R.string.share), onClick = viewModel::sharePoster)
    }
  }
}
