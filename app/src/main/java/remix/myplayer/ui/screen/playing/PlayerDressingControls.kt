package remix.myplayer.ui.screen.playing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import remix.myplayer.R
import remix.myplayer.ui.theme.Appearance
import remix.myplayer.ui.theme.AppearanceMark
import remix.myplayer.ui.theme.AppearanceOption
import remix.myplayer.ui.theme.CoverStyle
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.PhotoStyle
import remix.myplayer.ui.theme.PlayerLook
import remix.myplayer.ui.theme.VinylMaterial

@Composable
internal fun PlayerActions(
  onDress: () -> Unit,
  lyricsVisible: Boolean,
  onToggleLyrics: () -> Unit,
  onFootprint: () -> Unit
) {
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val compact = !lyricsVisible && maxWidth < 330.dp * LocalDensity.current.fontScale
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
      verticalAlignment = Alignment.CenterVertically
    ) {
      PlayerAction(
        if (lyricsVisible) R.drawable.ic_album_24dp else R.drawable.ic_lyrics_24dp,
        if (lyricsVisible) R.string.player_cover else R.string.player_lyrics,
        compact, onToggleLyrics
      )
      if (!lyricsVisible) {
        PlayerAction(R.drawable.ic_history_24dp,
          if (compact) R.string.footprint_title else R.string.footprint_short, compact, onFootprint)
        PlayerAction(R.drawable.ic_palette_24dp, R.string.player_dress, compact, onDress)
      }
    }
  }
}

@Composable
private fun PlayerAction(icon: Int, label: Int, compact: Boolean, onClick: () -> Unit) {
  val theme = LocalTheme.current
  val text = stringResource(label)
  Row(
    Modifier.heightIn(min = 48.dp).widthIn(min = if (compact) 64.dp else 48.dp)
      .clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp)
      .clip(theme.controlShape).background(theme.textPrimary.copy(.065f))
      .border(1.dp, theme.outline, theme.controlShape).padding(horizontal = 10.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(painterResource(icon), text.takeIf { compact }, Modifier.size(if (compact) 20.dp else 16.dp),
      tint = theme.highlight)
    if (!compact) Text(text, color = theme.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
  }
}

@Composable
internal fun PlayerDressingControls(
  draft: Appearance,
  preview: (Appearance) -> Unit,
  onCancel: () -> Unit,
  onDone: () -> Unit,
  modifier: Modifier = Modifier
) {
  val theme = LocalTheme.current
  Column(
    modifier.fillMaxWidth().background(theme.surface, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
      .padding(horizontal = 14.dp, vertical = 6.dp)
  ) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.clickable(role = Role.Button, onClick = onCancel).heightIn(min = 48.dp)
        .padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.cancel), color = theme.textSecondary, fontSize = 14.sp)
      }
      Text(
        stringResource(R.string.player_dress_title), Modifier.weight(1f), textAlign = TextAlign.Center,
        color = theme.textPrimary, fontFamily = theme.headingFont, fontWeight = FontWeight.Bold,
        fontSize = 16.sp, lineHeight = 20.sp
      )
      Box(Modifier.clickable(role = Role.Button, onClick = onDone).heightIn(min = 48.dp)
        .padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(R.string.md_done_label), color = theme.highlight,
          fontSize = 14.sp, fontWeight = FontWeight.Bold)
      }
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        for (look in PlayerLook.entries) {
          val requester = remember { BringIntoViewRequester() }
          LaunchedEffect(draft.player) {
            if (look == draft.player) requester.bringIntoView()
          }
          Option(look, draft.player, Modifier.bringIntoViewRequester(requester),
            onSelect = { preview(draft.copy(player = look)) }) {
            AppearanceMark(look, Modifier.size(27.dp), vinyl = draft.vinyl)
          }
        }
      }

      val heading = when (draft.resolvedPlayer) {
        PlayerLook.VINYL -> R.string.appearance_vinyl
        PlayerLook.INSTANT -> R.string.appearance_photo
        PlayerLook.COVER -> if (!draft.isClassicPlayer) R.string.appearance_cover else null
        else -> null
      }
      if (heading != null) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
          Text(stringResource(heading), color = theme.textPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
          Text(stringResource(R.string.player_dress_preview), color = theme.textSecondary, fontSize = 12.sp)
        }
        when (draft.resolvedPlayer) {
          PlayerLook.VINYL -> Row(Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (vinyl in VinylMaterial.entries) {
              val selected = vinyl == draft.vinyl
              Column(
                Modifier.weight(1f).clip(theme.cardShape).selectable(selected, role = Role.RadioButton) {
                  preview(draft.copy(vinyl = vinyl))
                }, horizontalAlignment = Alignment.CenterHorizontally
              ) {
                Box(Modifier.size(52.dp).then(if (selected) Modifier.border(2.dp, theme.highlight,
                  CircleShape) else Modifier), contentAlignment = Alignment.Center) {
                  MiniRecord(vinyl, Modifier.size(46.dp))
                }
                Text(stringResource(vinyl.labelRes), color = if (selected) theme.highlight else theme.textPrimary,
                  fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                  textAlign = TextAlign.Center, fontSize = 13.sp, lineHeight = 17.sp)
              }
            }
          }
          PlayerLook.INSTANT -> Options(PhotoStyle.entries, draft.photo) { preview(draft.copy(photo = it)) }
          PlayerLook.COVER -> Options(CoverStyle.entries, draft.cover) { preview(draft.copy(cover = it)) }
          else -> Unit
        }
      }

      Row(
        Modifier.fillMaxWidth().toggleable(draft.motion, role = Role.Switch,
          onValueChange = { preview(draft.copy(motion = it)) }),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(stringResource(R.string.appearance_motion), Modifier.weight(1f), fontSize = 14.sp, color = theme.textPrimary)
        Switch(draft.motion, onCheckedChange = null)
      }
    }
  }
}

@Composable
private fun <T : AppearanceOption> Options(choices: List<T>, value: T, onSelect: (T) -> Unit) {
  Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    for (option in choices) Option(option, value, Modifier.weight(1f), onSelect = { onSelect(option) })
  }
}

@Composable
private fun Option(
  option: AppearanceOption, value: AppearanceOption, modifier: Modifier = Modifier,
  onSelect: () -> Unit, leading: @Composable () -> Unit = {}
) {
  val theme = LocalTheme.current
  val selected = option == value
  val shape = theme.cardShape
  Row(
    modifier.clip(shape).background(if (selected) theme.selection else theme.textPrimary.copy(.06f))
      .then(if (selected) Modifier.border(1.dp, theme.highlight, shape) else Modifier)
      .selectable(selected, role = Role.RadioButton, onClick = onSelect)
      .heightIn(min = 48.dp).padding(horizontal = 9.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    verticalAlignment = Alignment.CenterVertically
  ) {
    leading()
    Text(stringResource(option.labelRes), color = if (selected) theme.highlight else theme.textPrimary,
      fontSize = 13.sp, lineHeight = 17.sp, textAlign = TextAlign.Center,
      fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
  }
}
