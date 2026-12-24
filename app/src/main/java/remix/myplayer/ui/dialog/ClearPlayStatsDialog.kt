package remix.myplayer.ui.dialog

import androidx.compose.runtime.Composable
import remix.myplayer.R

/** 清除范围是所有年份，年报和设置页共用同一处确认。 */
@Composable
internal fun ClearPlayStatsDialog(dialogState: DialogState, onConfirm: () -> Unit) {
  NormalDialog(
    dialogState = dialogState,
    titleRes = R.string.confirm_clear_play_stats,
    contentRes = R.string.clear_play_stats_warning,
    positiveRes = R.string.clear,
    onPositive = onConfirm
  )
}
