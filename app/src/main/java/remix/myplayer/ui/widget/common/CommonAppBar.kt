package remix.myplayer.ui.widget.common

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import remix.myplayer.R
import remix.myplayer.helper.SleepTimer
import remix.myplayer.ui.nav.LocalNavController
import remix.myplayer.ui.nav.RouteSearch
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.themeBackdrop
import remix.myplayer.viewmodel.timerViewModel


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommonAppBar(
  title: String?,
  showBack: Boolean = true,
  onBack: (() -> Unit)? = null,
  actions: @Composable () -> Unit
) {
  val navController = LocalNavController.current
  val theme = LocalTheme.current

  TopAppBar(
    title = {
      if (!title.isNullOrEmpty()) {
        Text(
          title,
          color = theme.barContent,
          fontSize = theme.titleSize,
          fontFamily = theme.headingFont,
          fontWeight = if (theme.isClassic) FontWeight.Normal else FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.padding(start = if (theme.isClassic) 16.dp else 0.dp)
        )
      }
    },
    modifier = if (theme.isClassic) Modifier else Modifier.themeBackdrop(theme),
    navigationIcon = {
      if (showBack) {
        IconButton(onClick = {
          if (onBack != null) {
            onBack.invoke()
          } else {
            navController.popBackStack()
          }
        }) {
          Icon(
            painter = painterResource(R.drawable.ic_arrow_back_white_24dp),
            contentDescription = stringResource(R.string.back)
          )
        }
      }
    },
    actions = {
      actions()
    },
    colors = appBarColors(),
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommonAppBar(
  title: String,
  showBack: Boolean = true,
  onBack: (() -> Unit)? = null,
  actions: List<AppBarAction> = defaultAppBarActions
) {
  CommonAppBar(
    title,
    showBack,
    onBack,
    actions = {
      actions.map {
        IconButton(onClick = it.action) {
          Icon(
            painter = painterResource(it.icon),
            contentDescription = it.contentDescription
          )
        }
      }
    },
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun appBarColors(): androidx.compose.material3.TopAppBarColors {
  val theme = LocalTheme.current
  val fill = if (theme.isClassic) theme.barBackground else Color.Transparent
  return TopAppBarDefaults.topAppBarColors(
    containerColor = fill,
    scrolledContainerColor = fill,
    titleContentColor = theme.barContent,
    navigationIconContentColor = theme.barContent,
    actionIconContentColor = theme.barContent
  )
}

val defaultAppBarActions: List<AppBarAction>
  @Composable
  get() {
    val timerVM = timerViewModel
    val nav = LocalNavController.current
    val timerRunning by SleepTimer.runningState.collectAsStateWithLifecycle()
    val timerIcon = if (timerRunning) R.drawable.ic_timer_on_24dp else R.drawable.ic_timer_white_24dp

    return listOf(
      AppBarAction(timerIcon, "Timer") {
        timerVM.showTimerDialog()
      },
      AppBarAction(R.drawable.ic_search_white_24dp, "Search") {
        nav.navigate(RouteSearch)
      })
  }


class AppBarAction(
  val icon: Int,
  val contentDescription: String? = null,
  val action: () -> Unit
)
