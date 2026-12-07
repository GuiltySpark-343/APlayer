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

  /**
   * 早跳过判定：手动切歌且听完率 < 5%。
   *
   * 录制器据此把「点了就切」单独落库（否则跳过统计永远是 0），跳过次数与跳过排行也用它。
   * **不要再在 SQL 里写 0.05** —— 之前两条 SQL 各写一份字面量，靠注释提醒保持一致。
   */
  const val SKIP_RATIO_THRESHOLD = 0.05

  /**
   * 「首次收听」的宽限期。
   *
   * 统计起点之后这段时间内首次出现的歌，无法判断是"新歌"还是"本就在库里、只是刚开始记录"，
   * 一律不计入首次收听。没有这道宽限，开始记录的那一年会把**整个曲库**都算成新歌
   * （实测出现过 492 / 494 首、探索度 100% 的假象）。
   */
  const val FIRST_LISTEN_GRACE_MS = 7L * 24 * 60 * 60 * 1000
}
