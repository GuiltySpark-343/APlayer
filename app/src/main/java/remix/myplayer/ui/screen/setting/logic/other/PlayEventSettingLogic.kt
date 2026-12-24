package remix.myplayer.ui.screen.setting.logic.other

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import remix.myplayer.R
import remix.myplayer.ui.dialog.ClearPlayStatsDialog
import remix.myplayer.ui.dialog.rememberDialogState
import remix.myplayer.ui.screen.setting.Preference
import remix.myplayer.ui.screen.setting.SwitchPreference
import remix.myplayer.viewmodel.settingViewModel

/**
 * 播放统计设置：开关采集 + 清除统计数据。
 */
@Composable
fun PlayEventSettingLogic() {
  val settingVM = settingViewModel
  val clearState = rememberDialogState()

  SwitchPreference(
    title = stringResource(R.string.play_stat_enabled),
    content = stringResource(R.string.play_stat_enabled_desc),
    checked = settingVM.settingPrefs.playEventEnabled,
    onCheckedChange = {
      settingVM.settingPrefs.playEventEnabled = it
    }
  )

  Preference(
    onClick = { clearState.show() },
    title = stringResource(R.string.clear_play_stats)
  )

  ClearPlayStatsDialog(clearState, settingVM::clearPlayEvents)
}
