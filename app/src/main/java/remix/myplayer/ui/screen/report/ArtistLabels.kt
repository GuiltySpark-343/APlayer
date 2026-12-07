package remix.myplayer.ui.screen.report

/**
 * 媒体标签缺失时库里存的是字面量 `<unknown>`（大小写/后缀不定），
 * 不要原样丢给用户。
 *
 * 只在这里定义一次「算不算未知歌手」：Compose 侧与海报绘制侧各自取自己的文案
 * （`stringResource` / `context.getString`），但判断规则必须同源，否则总有一处会漏。
 */
fun isUnknownArtist(artist: String): Boolean =
  artist.startsWith("<unknown", ignoreCase = true) || artist.equals("unknown", ignoreCase = true)
