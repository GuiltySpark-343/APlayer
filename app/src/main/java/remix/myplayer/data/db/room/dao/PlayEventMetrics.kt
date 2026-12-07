package remix.myplayer.data.db.room.dao

/**
 * 播放事件的统计口径 —— 单一事实来源。
 *
 * 历史问题：榜单曾用 `COUNT(*)` 统计次数，一次 5 秒的跳过也算「一次播放」，
 * 于是「某首歌总共只听了 33 分钟却被放了 20 次」能排到前面。
 *
 * **排序不看次数，也不看总时长，而是看 `SUM(playScore)`** ——
 * `playScore` 每条事件等于 `listenRatio`，求和即「百分比之和」，
 * 等价于 听的总时长 ÷ 单曲时长 = **相当于完整听了几遍**。
 * 这样既不会被「点了就切」刷榜，也不会让 10 分钟的长曲仅凭时长压过短歌。
 *
 * 凡「算不算一次有效播放」的判断必须引用下面的常量，不要在各条 SQL 里各写一个字面量。
 */
object PlayEventMetrics {

  /**
   * 有效播放：听完率 ≥ 60%。
   * 只用于「次数」这一列的计数（`plays`），**不参与排序**。
   */
  const val MIN_VALID_LISTEN_RATIO = 0.6

  /**
   * 兜底：实际听了 ≥ 2 分钟也算一次有效播放（用于时长未知、ratio 为 0 的文件）。
   */
  const val MIN_VALID_LISTENED_MS = 120_000L

  /**
   * 完整播放阈值：听完率 ≥ 90%。
   * 由 [remix.myplayer.service.playback.PlayEventRecorder] 直接引用，不要另立一份常量；
   * 注意录制器另有 NATURAL_END_MIN_RATIO（自然结束的下限），那是"事件是否算完整"的另一道判断。
   */
  const val COMPLETE_LISTEN_RATIO = 0.9
}
