package remix.myplayer.ui.screen.setting

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import remix.myplayer.R
import remix.myplayer.data.prefs.ThemePrefs
import remix.myplayer.ui.theme.Appearance
import remix.myplayer.ui.theme.AppearanceMark
import remix.myplayer.ui.theme.AppearanceMode
import remix.myplayer.ui.theme.AppearanceOption
import remix.myplayer.ui.theme.CoverStyle
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.LocalThemeController
import remix.myplayer.ui.theme.PhotoStyle
import remix.myplayer.ui.theme.PlayerLook
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.theme.VinylMaterial
import remix.myplayer.ui.theme.readableForeground
import remix.myplayer.ui.theme.themeBackdrop
import remix.myplayer.ui.widget.common.CommonAppBar

@Composable
fun AppearanceScreen() {
  val theme = LocalTheme.current
  val controller = LocalThemeController.current
  val value = theme.appearance
  Scaffold(
    topBar = { CommonAppBar(stringResource(R.string.appearance_title), actions = emptyList()) },
    containerColor = theme.mainBackground
  ) { padding ->
    Column(
      Modifier.padding(padding).fillMaxWidth().verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 18.dp),
      horizontalAlignment = Alignment.CenterHorizontally
    ) {
      Column(Modifier.widthIn(max = 820.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(R.string.appearance_theme)
        OptionGrid(Skin.entries, minWidth = 128, maxColumns = 4) { skin ->
          SkinCard(skin, selected = skin == value.skin) {
            controller.setAppearance(value.copy(skin = skin))
          }
        }

        SectionTitle(R.string.appearance_mode)
        Choices(AppearanceMode.entries, value.mode) {
          controller.setAppearance(value.copy(mode = it))
        }
        if (theme.isClassic && value.mode == AppearanceMode.RECOMMENDED) {
          Explanation(R.string.appearance_auto_classic)
        }

        SectionTitle(R.string.appearance_player)
        Explanation(R.string.appearance_player_hint)
        OptionGrid(PlayerLook.entries, minWidth = 90, maxColumns = 5) { look ->
          val selected = look == value.player
          Column(
            Modifier.fillMaxWidth().choice(selected) { controller.setAppearance(value.copy(player = look)) }
              .padding(horizontal = 5.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
          ) {
            AppearanceMark(look, Modifier.size(46.dp), vinyl = value.vinyl)
            Spacer(Modifier.height(6.dp))
            ChoiceLabel(look, selected)
          }
        }
        DecorationChoices(value, controller::setAppearance)

        Row(
          Modifier.fillMaxWidth().toggleable(
            value = value.motion, role = Role.Switch,
            onValueChange = { controller.setAppearance(value.copy(motion = it)) }
          ).padding(vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(Modifier.weight(1f).padding(end = 12.dp)) {
            SectionTitle(R.string.appearance_motion)
            Explanation(R.string.appearance_motion_hint)
          }
          Switch(checked = value.motion, onCheckedChange = null)
        }

        OutlinedButton(
          onClick = { controller.setAppearance(value.restoreClassic()) },
          shape = theme.controlShape, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
          Text(stringResource(R.string.appearance_restore), color = theme.highlight)
        }
        Explanation(R.string.appearance_restore_hint)
      }
    }
  }
}

@Composable
private fun DecorationChoices(value: Appearance, save: (Appearance) -> Unit) {
  when (value.resolvedPlayer) {
    PlayerLook.VINYL -> {
      SectionTitle(R.string.appearance_vinyl)
      OptionGrid(VinylMaterial.entries, minWidth = 74, maxColumns = 4) { vinyl ->
        val selected = vinyl == value.vinyl
        Column(
          Modifier.fillMaxWidth().choice(selected) { save(value.copy(vinyl = vinyl)) }
            .padding(horizontal = 4.dp, vertical = 8.dp),
          horizontalAlignment = Alignment.CenterHorizontally
        ) {
          AppearanceMark(PlayerLook.VINYL, Modifier.size(46.dp), vinyl = vinyl)
          Spacer(Modifier.height(4.dp))
          ChoiceLabel(vinyl, selected)
        }
      }
    }
    PlayerLook.INSTANT -> {
      SectionTitle(R.string.appearance_photo)
      Choices(PhotoStyle.entries, value.photo) { save(value.copy(photo = it)) }
    }
    PlayerLook.COVER -> if (!value.isClassicPlayer) {
      SectionTitle(R.string.appearance_cover)
      Choices(CoverStyle.entries, value.cover) { save(value.copy(cover = it)) }
    }
    else -> Unit
  }
}

@Composable
private fun SectionTitle(@StringRes id: Int) {
  val theme = LocalTheme.current
  Text(
    stringResource(id), fontFamily = theme.headingFont, fontSize = theme.titleSize,
    fontWeight = FontWeight.Bold, color = theme.textPrimary, modifier = Modifier.padding(top = 6.dp)
  )
}

@Composable
private fun Explanation(@StringRes id: Int) {
  Text(stringResource(id), fontSize = 14.sp, lineHeight = 21.sp, color = LocalTheme.current.textSecondary)
}

@Composable
private fun <T> OptionGrid(
  options: List<T>, minWidth: Int, maxColumns: Int, cell: @Composable (T) -> Unit
) {
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val fit = ((maxWidth.value + 10) / (minWidth * scale + 10)).toInt().coerceIn(1, maxColumns)
    val columns = if (options.size == 4 && fit == 3) 2 else fit
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      for (line in options.chunked(columns)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          line.forEach { item -> Box(Modifier.weight(1f)) { cell(item) } }
          repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
        }
      }
    }
  }
}

@Composable
private fun SkinCard(skin: Skin, selected: Boolean, onSelect: () -> Unit) {
  val app = LocalTheme.current
  // Show the preset's recommended palette, with the live palette on the active tile.
  val sample = remember(app, skin) {
    if (selected) app else app.copy(
      theme = if (skin.prefersDark) ThemePrefs.DARK else ThemePrefs.LIGHT,
      appearance = Appearance(skin = skin)
    )
  }
  Column(Modifier.fillMaxWidth().choice(selected, onSelect)) {
    Row(
      Modifier.fillMaxWidth().themeBackdrop(sample).padding(10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
      AppearanceMark(skin.player, Modifier.size(58.dp), sample)
      Canvas(Modifier.weight(1f).height(46.dp)) {
        val w = size.width
        val h = size.height
        val radius = CornerRadius(2.dp.toPx())
        drawRoundRect(sample.textPrimary, Offset(0f, h * .12f), Size(w, h * .1f), radius)
        drawRoundRect(sample.textSecondary, Offset(0f, h * .34f), Size(w * .65f, h * .07f), radius)
        drawRoundRect(sample.accent, Offset(0f, h * .62f), Size(w * .9f, h * .28f), radius)
        drawRoundRect(sample.onAccent, Offset(w * .22f, h * .73f), Size(w * .46f, h * .06f), radius)
      }
    }
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      ChoiceLabel(skin, selected, Modifier.weight(1f), TextAlign.Start)
      if (selected) {
        Icon(Icons.Default.Check, null, Modifier.size(20.dp).background(app.highlight, CircleShape)
          .padding(3.dp), tint = app.highlight.readableForeground())
      }
    }
  }
}

@Composable
private fun <T : AppearanceOption> Choices(options: List<T>, selected: T, onSelected: (T) -> Unit) {
  FlowRow(
    modifier = Modifier.fillMaxWidth().selectableGroup(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp)
  ) {
    for (option in options) {
      val active = option == selected
      Box(
        Modifier.heightIn(min = 48.dp).choice(active) { onSelected(option) }
          .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
      ) { ChoiceLabel(option, active) }
    }
  }
}

@Composable
private fun ChoiceLabel(
  option: AppearanceOption,
  selected: Boolean,
  modifier: Modifier = Modifier,
  align: TextAlign = TextAlign.Center
) {
  val theme = LocalTheme.current
  Text(
    stringResource(option.labelRes), modifier,
    color = if (selected) theme.highlight else theme.textPrimary,
    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
    fontSize = 14.sp, lineHeight = 19.sp, textAlign = align
  )
}

@Composable
private fun Modifier.choice(selected: Boolean, onSelect: () -> Unit): Modifier {
  val theme = LocalTheme.current
  return clip(theme.cardShape)
    .background(if (selected) theme.selection else theme.surface)
    .border(if (selected) 2.dp else 1.dp, if (selected) theme.highlight else theme.outline, theme.cardShape)
    .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
}
