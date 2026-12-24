package remix.myplayer.ui.widget.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import remix.myplayer.data.model.audio.APlayerModel
import remix.myplayer.ui.theme.ArtworkPlaceholder
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.Skin

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
fun GlideCover(
  modifier: Modifier = Modifier,
  model: APlayerModel,
  circle: Boolean = true,
  album: Boolean = true
) {
  val theme = LocalTheme.current
  val coverModifier = when {
    circle && theme.skin == Skin.MEMO -> modifier.background(Color(0xfff9efdb), theme.artworkShape)
      .padding(start = 2.dp, end = 2.dp, top = 2.dp, bottom = 6.dp)
    circle && theme.skin == Skin.POP -> modifier.clip(theme.artworkShape)
      .border(1.dp, theme.textPrimary, theme.artworkShape)
    circle && theme.skin == Skin.RECORD -> modifier.clip(CircleShape).border(2.dp, theme.textPrimary, CircleShape)
    circle -> modifier.clip(if (theme.isClassic) CircleShape else theme.artworkShape)
    !theme.isClassic -> modifier.clip(theme.cardShape)
    else -> modifier
  }
  val placeHolder = remember(theme, album) {
    when {
      !album -> placeholder(theme.artistPlaceHolder)
      theme.isClassic -> placeholder(theme.albumPlaceHolder)
      else -> placeholder(ArtworkPlaceholder(theme))
    }
  }
  // A lazy row can reattach with the same model but a new placeholder. Glide Compose
  // beta01 then queues a request from both onAttach and onNewRequest on the same node.
  // Reuse the image node only for the lifetime of this remembered placeholder.
  key(placeHolder) {
    GlideImage(
      model = model,
      failure = placeHolder,
      loading = placeHolder,
      contentDescription = null,
      contentScale = ContentScale.Crop,
      modifier = coverModifier
    )
  }
}
