package remix.myplayer.ui.screen.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import remix.myplayer.R
import remix.myplayer.data.model.misc.Library
import remix.myplayer.ui.nav.LocalNavController
import remix.myplayer.ui.nav.RouteLibrarySync
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.Skin
import remix.myplayer.ui.theme.themeBackdrop
import remix.myplayer.ui.widget.common.appBarColors
import remix.myplayer.ui.widget.common.defaultAppBarActions
import remix.myplayer.ui.widget.popup.ScreenPopupButton
import remix.myplayer.viewmodel.settingViewModel


@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun HomeAppBar(
  scrollBehavior: TopAppBarScrollBehavior,
  drawerState: DrawerState
) {
  val library by settingViewModel.currentLibrary.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  val nav = LocalNavController.current

  val theme = LocalTheme.current
  TopAppBar(
    modifier = if (theme.isClassic) Modifier else Modifier.themeBackdrop(theme),
    scrollBehavior = scrollBehavior,
    colors = appBarColors(),
    title = {
      LibraryTitle(library.tag == Library.TAG_SONG) {
        nav.navigate("$RouteLibrarySync?start=true") { launchSingleTop = true }
      }
    },
    navigationIcon = {
      IconButton(onClick = { scope.launch { drawerState.open() } }) {
        Icon(Icons.Filled.Menu, contentDescription = stringResource(R.string.appearance_menu))
      }
    },
    actions = {
      if (library.tag != Library.TAG_REMOTE) {
        ScreenPopupButton(library)
      }

      defaultAppBarActions.map {
        IconButton(onClick = {
          it.action()
        }) {
          Icon(
            painter = painterResource(it.icon),
            contentDescription = it.contentDescription
          )
        }
      }
    })
}

@Composable
internal fun LibraryTitle(showSync: Boolean, onSync: () -> Unit) {
  val theme = LocalTheme.current
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val fontScale = LocalDensity.current.fontScale
    val showTitle = !theme.isClassic && (!showSync || maxWidth >= 64.dp + 84.dp * fontScale)
    val syncLabel = maxWidth >= (if (showTitle) 180.dp else 86.dp) * fontScale
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      if (showTitle) {
        Text(
          stringResource(R.string.appearance_music), Modifier.weight(1f),
          fontSize = theme.titleSize, fontFamily = theme.headingFont, fontWeight = FontWeight.Bold,
          color = theme.barContent, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
      }
      if (showSync) {
        TextButton(
          onClick = onSync, shape = theme.controlShape, contentPadding = PaddingValues(horizontal = 8.dp),
          border = if (theme.skin == Skin.POP) BorderStroke(1.dp, theme.outline) else null,
          colors = ButtonDefaults.textButtonColors(
            contentColor = theme.barContent,
            containerColor = if (theme.isClassic) Color.Transparent else theme.selection
          )
        ) {
          val label = stringResource(R.string.sync_entry)
          Icon(painterResource(R.drawable.ic_library_sync), contentDescription = if (syncLabel) null else label,
            modifier = Modifier.size(20.dp))
          if (syncLabel) Text(" $label", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}
