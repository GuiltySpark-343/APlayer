package remix.myplayer.data.db.room.dao

/**
 * 播放事件的统计口径 —— 单一事实来源。
 *
 * 历史问题：榜单用 `COUNT(*)` 统计次数，一次 5 秒的跳过也算「一次播放」，
 * 于是「某首歌总共只听了 33 分钟却被放了 20 次」能排到前面。
 * 凡是「算不算一次有效播放」的判断都必须引用这里的常量，不要在各条 SQL 里各写一个字面量。
 */
object PlayEventMetrics {

  /**
   * 有效播放：听完率 ≥ 60%。
   * 用于榜单排序与次数统计；5 秒跳过（ratio ≈ 0.02）会被自然排除。
   */
  const val MIN_VALID_LISTEN_RATIO = 0.6

  /**
   * 兜底：实际听了 ≥ 2 分钟也算有效播放。
   * 用于时长未知（durationMs = 0 → ratio = 0）的文件，否则它们会永久缺席榜单。
   */
  const val MIN_VALID_LISTENED_MS = 120_000L

  /** 完整播放阈值，必须与 PlayEventRecorder.COMPLETE_THRESHOLD 保持一致。 */
  const val COMPLETE_LISTEN_RATIO = 0.9
}
