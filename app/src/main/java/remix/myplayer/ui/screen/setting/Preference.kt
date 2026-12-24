package remix.myplayer.ui.screen.setting

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import remix.myplayer.R
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.widget.common.TextPrimary
import remix.myplayer.ui.widget.common.TextSecondary
import remix.myplayer.util.ext.clickWithRipple


@Composable
fun ArrowPreference(res: Int, onClick: () -> Unit) {
  val title = stringResource(res)
  Preference(onClick = onClick, title) {
    Icon(
      painter = painterResource(R.drawable.ic_navigate_next_white_24dp), contentDescription = title,
      tint = LocalTheme.current.secondary
    )
  }
}

@Composable
fun NormalPreference(title: String, content: String = "", onClick: () -> Unit) {
  Preference(onClick = onClick, title, content)
}

@Composable
fun ThemePreference(title: String, content: String, primary: Boolean = true, onClick: () -> Unit) {
  Preference(onClick = onClick, title, content) {
    Box(modifier = Modifier
      .size(32.dp)
      .background(if (primary) LocalTheme.current.classicPrimary else LocalTheme.current.classicSecondary,
        CircleShape))
  }
}

@Composable
fun SwitchPreference(
  title: String,
  content: String? = null,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit
) {
  Preference(onClick = {
    onCheckedChange(!checked)
  }, title, content) {
    Switch(
      modifier = Modifier.scale(0.9f),
      checked = checked,
      colors = SwitchDefaults.colors().copy(
        checkedTrackColor = LocalTheme.current.accent,
        checkedThumbColor = LocalTheme.current.onAccent,
        uncheckedTrackColor = Color.Transparent
      ),
      onCheckedChange = {
        onCheckedChange(it)
      })
  }
}

@Composable
fun Preference(
  onClick: () -> Unit,
  title: String,
  content: String? = null,
  leading: (@Composable (() -> Unit))? = null,
  trailing: (@Composable (() -> Unit))? = null
) {
  val theme = LocalTheme.current
  val panel = if (theme.isClassic) Modifier.background(theme.mainBackground) else {
    Modifier.padding(horizontal = 12.dp, vertical = 3.dp).clip(theme.cardShape).background(theme.surface)
  }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .wrapContentHeight()
      .then(panel)
      .clickWithRipple(false) { onClick() }
      .heightIn(min = 48.dp)
      .padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically) {
    leading?.invoke()

    Column(
      modifier = Modifier
        .padding(end = 16.dp)
        .weight(1f),
      verticalArrangement = Arrangement.Center
    ) {
      TextPrimary(
        title, modifier = Modifier.padding(bottom = 4.dp), maxLine = Int.MAX_VALUE,
        fontSize = if (theme.isClassic) 16.sp else theme.bodySize,
        fontWeight = if (theme.isClassic) FontWeight.Normal else FontWeight.SemiBold
      )
      if (content != null) {
        TextSecondary(content, fontSize = 14.sp, maxLine = Int.MAX_VALUE)
      }
    }

    trailing?.invoke()
  }
}
