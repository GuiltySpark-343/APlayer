package remix.myplayer.ui.screen.setting.logic.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import remix.myplayer.R
import remix.myplayer.ui.screen.setting.SwitchPreference
import remix.myplayer.viewmodel.libraryViewModel
import remix.myplayer.viewmodel.settingViewModel

/**
 * 只显示音乐：过滤录音 / 语音备忘 / 通话录音（MediaStore `IS_MUSIC = 0`）。
 *
 * 关掉后曲库会重新包含这些音频，用于个别被 MediaStore 误判成"非音乐"的歌曲。
 */
@Composable
fun FilterNonMusicLogic() {
  val libraryVM = libraryViewModel
  val settingVM = settingViewModel
  val settingState by settingVM.settingsState.collectAsStateWithLifecycle()

  SwitchPreference(
    stringResource(R.string.filter_non_music),
    stringResource(R.string.filter_non_music_tip),
    settingState.common.filterNonMusic
  ) {
    settingVM.setFilterNonMusic(it)
    libraryVM.fetchMedia()
  }
}
