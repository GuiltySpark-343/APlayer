package remix.myplayer.data.db.room.dao

/**
 * 播放事件的统计口径 —— 单一事实来源。
 *
 * **排行榜不掺任何阈值。** 排序只看 `SUM(playScore)`（= Σ 单次听完率），
 * 也就是"百分比之和 / 等效完整遍数"；`plays` 列就是 `COUNT(*)`，不做筛选。
 * 这样 5 秒跳过只会贡献极小的分数，自然沉底，不需要靠阈值把整首歌踢掉。
 *
 * 阈值只用于**指标口径**，两个概念分开：
 * - `PLAY_THRESHOLD = 0.25`：≥25% 算一次有效播放，<25% 的手动切歌算一次跳过；
 * - `COMPLETE_LISTEN_RATIO = 0.9`（自然结束另有 0.8 下限）：完整播放，只喂"完整率"。
 */
object PlayEventMetrics {

  /** 时长已知时，≥25% 有效播放，<25% 的手动切歌算跳过。 */
  const val PLAY_THRESHOLD = 0.25

  /** 完整播放阈值；自然结束还需 ratio ≥ [COMPLETE_NATURAL_MIN_RATIO]。 */
  const val COMPLETE_LISTEN_RATIO = 0.9

  /**
   * 自然结束时认定"完整"的听完率下限。
   * `NATURAL_END` 也包含「用户把进度拖回开头」，所以必须再加一道下限。
   */
  const val COMPLETE_NATURAL_MIN_RATIO = 0.8

  /**
   * 仅在时长未知时，实听满 2 分钟算有效播放，不足 2 分钟的手动切歌算跳过。
   * 不影响录制器保存原始事件的门槛或按遍数排序的榜单。
   */
  const val MIN_VALID_LISTENED_MS = 120_000L

  /**
   * 「首次收听」的宽限期。
   *
   * 统计起点之后这段时间内首次出现的歌，无法判断是"新歌"还是"本就在库里、只是刚开始记录"，
   * 一律不计入首次收听。没有这道宽限，开始记录的那一年会把**整个曲库**都算成新歌
   * （实测出现过 494 / 494 首、探索度 100% 的假象）。
   */
  const val FIRST_LISTEN_GRACE_MS = 7L * 24 * 60 * 60 * 1000
}
