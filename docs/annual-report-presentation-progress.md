# 展示层实施进度台账

> ## ✅ 当前状态：已完成真机验收（2026-10-28）
>
> **⚠️ 后续追加修订（同日）**：榜单口径、完播判定、入口落点三项已改完并通过构建 + 本地数值验证，
> 但**尚未做真机复核**（设备断开）。详见文末「2026-10-28 追加修订」。
>
> - **代码侧 36 个任务全部落地并推送**（分支 `dev/play-event`，验收提交 `4878f73f`）。
> - **24 个 UI 任务已完成真机截图核对**：设备 `vivo V2425A / Android 16`，装包后逐页核对。
> - 验收中发现并修复 **13 个缺陷**（9 个 UI 缺陷 + 4 个数据展示缺陷），全部修复后重新截图确认，详见下方「真机验收记录」。
>
> ### 真机验收记录（2026-10-28 22:59–00:00）
>
> **叙事流 12 页全部核对**（`night` 深夜党因该账号深夜占比 <2% 被数据规则过滤，属预期行为）：
> cover / overview / colors / genre_evolution / year_best / peak_hour / calendar /
> loop_king / repeat_explore / sources / keywords / share。
>
> **附录页核对**：9 项指标卡 + 4 项次级指标 + 首/末首 + TOP 歌曲/歌手/专辑 + 跳过排行 +
> 月份时长趋势 + 时段/星期分布 + 听歌日历 + 流派分布 + 来源 + 5 个操作按钮。
>
> **其它路径核对**：设置页首项「年度听歌报告」→ 叙事流跳转；附录「分享卡片」海报弹窗（分享/关闭）；
> 深链 `aplayer://annual_report` 冷启动。
>
> ### 验收中发现并修复的缺陷
>
> | # | 现象 | 根因 | 修复 |
> | --- | --- | --- | --- |
> | 1 | 单曲循环王页曲名与歌手**叠在一起** | `FadeInStaggered` 用 `Box` 包裹多行内容 | 改 `Column` 并居中 |
> | 2 | 音乐颜色页十六进制标签被压成 `#…` | 9 个色块时每列仅约 110px | 去掉该行（信息量为零） |
> | 3 | 曲风进化史标题出现两次 | ChartFrame 标题 + 同名 Caption | 删除 Caption |
> | 4 | 探索/重复拿「6.11 次」和「100%」比长度 | 单位不一致 | 两条都改百分比，平均值移入说明文案 |
> | 5 | 时段分布像画坏的虚线圆 | 每小时画独立弧段 | 改径向辐条 + 全时段底轨 |
> | 6 | 日历月份标签 01–12 挤成一坨 | 字号写死 12sp，行高仅约 23px | 字号跟随行高 |
> | 7 | 海报/榜单出现 `<unknown>` 歌手 | 标签缺失时的字面量直接展示 | 查询层过滤 + `artistText()` 统一映射为「未知艺术家」 |
> | 8 | 每页都有明显横向接缝 | 包络斜坡 190px 线性，斜率折角 | 430px smoothstep |
> | 9 | 年度之最背后像有一排画坏的卡片 | rank 底图的圆角板块与正文抢视觉 | 改为纯柔光，无任何可辨认形状 |
> | 10 | 流派分布里有一行叫 `null` | `genreSnapshot` 存了字面量 `"null"` | 两条流派查询加过滤（本地 SQLite 对照验证） |
> | 11 | `TrendLineChart` 是死代码 | 附录用手搓柱子 | 附录月份趋势改用该组件 |
> | 12 | 趋势图标题贴到屏幕边缘被裁 | ChartFrame 不含外边距，附录未补 | 补 `pagePadding` |
> | 13 | 试点：`<unknown>` 还出现在 TOP 歌曲歌手列 | 只改了一处 | 抽 `artistText()`，榜单/时刻/跳过榜统一走它 |
>
> 代码与截图证据均已提交推送。

基线：`b6790aa9`（分支 `dev/play-event`）
实施包：`docs/annual-report-presentation-implementation.md`
设计文档：`docs/annual-report-presentation-design.md`

图例：✅ 完成且验证 ｜ ⚠️ 代码完成、**截图待补** ｜ ⬜ 未开始

| Task | 状态 | 提交 | 构建 | 截图/验证 | 备注 |
| --- | --- | --- | --- | --- | --- |
| T0.1 | ✅ | 8158f594 | 通过 | `docs/screenshots/t0.1-report-open.png`（冷启动+热启动两路径）、`t0.1-before-warm.png` | 计划原方案不可行（见"执行修正"1），改 `PendingRoute` 通道 + `onNewIntent` |
| T0.2 | ✅ | a0ccbd7e | — | `tools/shots.ps1` 实产出图 | `screencap` 落盘再 `pull`；本机无 `pwsh`，用 `& <path>` 调用 |
| T0.3 | ✅ | f4a13ac3 | — | 本文件 | 台账建立 |
| T1.1 | ✅ | 448d92be | 通过 | — | `ReportTokens` / `ReportTokenDefaults` / `LocalReportTokens` |
| T1.2 | ✅ | 4ec9b944 | 通过 | 已截图确认 | 海报改为消费 tokens；`android.graphics.Color` 冲突用别名 `ComposeColor` |
| T1.3 | ✅ | 76d9fad8 | 通过 | 已截图确认 | `StoryCard` 真卡片；`AnnualReportScreen` 拆为外壳（提供 tokens）+ 内容，避免整块重新缩进 |
| T1.4 | ⬜ 待做 | — | — | — | 字号收敛到 token；与截图批次一起做便于对比 |
| T2.1 | ✅ | c54d7ff2 | 通过 | 已截图确认 | `StoryPage` / `StoryPager`（背景只在 Pager 画） |
| T2.2 | ✅ | 1b3f5d18 | 通过 | 已截图确认 | `HeroNumber`（Animatable 800ms）/ `Caption` |
| T2.3 | ✅ | 350d534b | 通过 | 构建即验证 | 7 个字符串 key（en + zh-rCN） |
| T2.4 | ✅ | abc41df7 | 通过 | 已截图确认 | S0/S1 两页 + 2 个字符串。修掉计划里的编译错误（见"执行修正"2） |
| T2.5 | ✅ | fdaa1d3e | 通过 | 已截图确认 | `StoryPages` + `renderStoryPage` + `PagePlaceholder` + `ReportStoryScreen` + 路由/deep link/manifest/设置入口 |
| T2.6 | ✅ | 331ea648 | 通过 | 已截图确认 | S11 关键词页（复用 `story_template` 拼句）、S12 分享页 + `story_poster_loading`；P3-2 收尾 |
| T4.1 | ✅ | f25022b4 | 通过 | **静态验证通过**：Room 导出的 `11.json` 中 `album_colors` 的 `createSql` 与迁移 SQL **逐字节一致**，且只新增该表、其它表无漂移 | 不需设备即可确认迁移正确性；运行时升级路径仍待真机验证 |
| T4.2 | ✅ | d81a0481 | 通过 | 编译产物确认：`AlbumColorRepository.class`、`AlbumColorDao_Impl.class` 均生成 | 复用 `ColorUtil.getColor(Palette, int)`，未自造选色逻辑 |
| T7.1 | ✅ | 320ee0dc | — | 文档交付 | `docs/report-asset-spec.md`：画布/安全区/灰度/命名/体积/接入/验收清单 |
| T7.3 | ✅ | 02e521f1 | — | 文档交付 | `tools/report_assets/generate.md`：**从零搭建**（本机无 ComfyUI/无 torch）+ 锁定出图参数 + 后处理 + 禁止事项 |
| T7.2 | ✅ | 本次提交 | 通过 | **数值验证通过**：修正后的 scrim 反解公式在 19 档底图亮度下白字对比度恒为 **4.50:1（PASS）**；原插值公式 15/19 档不达标（已废弃并回写规格） | `Scrim.kt`：`alpha = 1 - 0.1833/mean`，`mean ≤ 0.1833` 时取 0.05；方差 > 0.15 再 +0.05。**端到端效果仍待有底图后实机确认** |
| T1.4 | ✅ | 本次提交 | 通过 | 已截图确认 | 附录页字号全部收敛到 token；剩余字面值正好只有文档标注的例外（图表内部 8/9/10.sp、指标值 20.sp） |
| T8.1 | ✅ | 本次提交 | 通过 | 已截图确认 | 附录页顶部加"查看全部数据"标识，与叙事流区分；`YearSelector`、16 个 section、`ActionRow` 全部保留 |
| T7.4 | ✅ | abfb018e | 通过 | 已截图确认；APK 内已确认打包 6 张底图 | `ThemedBackground`：灰度底图按 `accentSoft` 染色 + 压暗 0.55 + 上下文字区 scrim（走已验证的反解公式）；scrim 采样用 4 倍降采样解码，避免 15MB 整图常驻内存；`StoryPages` 按 6 个槽位映射 13 页 |
| 资产 | ✅ | 8fd5e0a5 | 通过 | **数值验证**：6 张底图全部满足资产规格（文字安全区均值 ≤0.20、主体中位明度 0.31–0.46、峰值 ≤0.92、最低 ≥0.055、单张 14.2–22.8KB）；合计 **100.1KB** 已确认打进 APK | `tools/report_assets/generate_procedural.py`（设计文档"方案 A"）。**修掉生成器自身的两个缺陷**：①约束顺序反了（先压安全区又整体缩放，把安全区顶回 0.20 以上）；②包络斜坡每像素≈1/255 导致明显色带，改为在包络**之后**加约 1 LSB 抖动。扩散模型出图与这些文件**同名**，可直接覆盖、代码零改动 |
| T6.1 | ✅ | 42c0c9e3 | 通过 | **双重验证**：①Room 编译期校验 `@Query` 通过；②用 Room 导出的 schema 在本机 sqlite3 真跑该 SQL，结果与期望**逐项一致**（Q1 Pop2/Rock1、Q2 Pop3、Q3 Jazz1、Q4 Pop1），且 `song_added`、NULL 流派、空流派、跨年记录全部被正确排除（计入总数 8） | `genreByQuarter` + `GenreQuarterCount` + 仓库方法 + `AnnualReport.genreByQuarter`（带默认值） |
| T6.2 | ✅ | 82da1434 | 通过 | **静态验证通过**：`12.json` 的 `createSql` 与迁移 SQL 逐字节一致，复合主键 `year,slot` 正确，仅新增 `report_overrides` | 实体 + DAO + `migration11to12` + `VERSION = 12` |
| T3.1 | ✅ | 88c17a4e | 通过 | 已截图确认 | `ChartFrame`：标题 + 固定高度画布 + 可选图例；横向内边距交给 StoryPage，避免双重留白 |
| T3.2 | ✅ | ff8238ba | 通过 | 已截图确认；几何已自检（0 点起始角 `-90°`、每小时 15°、缝隙 13.5°） | `PolarClockChart`：半径随播放量生长，圆心标峰值小时，0/6/12/18 刻度 |
| T3.3 | ✅ | b60121b4 | 通过 | 已截图确认；尺寸已数值自检：1080px 屏（density 2.75）下可用宽 970px、月标签 77px、gap 5.5px → `cell ≈ 23.5px`、`gridHeight ≈ 342px`（画布高 522px，**放得下**） | `CalendarHeatmap`：cell 由可用宽度反推（**不写死**，海报踩过此坑）、5 档色阶、逐月生长、月份标签 + legend；新增 `chart_legend_less/more` |
| T4.3 | ✅ | 本次提交 | 通过 | **配色可读性已数值验证**：复现 `fromAccent` 的 HSL 推导，对 24 个色相算 WCAG 对比度——白字/bgTop 最低 16.99、白字/bgBottom 最低 11.56、次要文字/bgTop 最低 9.12、**accent/bgTop 最低 5.13（hue240 蓝）**，全部 ≥ AA 4.5。已截图确认 | `AlbumColorRepository.colorsInOrder`（按听歌顺序）、`ReportUiState.paletteColors`、`PaletteStrip`、`PageColors`、`StoryPages` 新增 `colors` 页 |
| T4.4 | ✅ | 本次提交 | 通过 | 同上（配色已数值验证）；已截图确认 | 新增统一入口 `reportTokensFor(paletteColors)`，页面与海报共用；`generatePoster` 改为传同一套令牌 |
| — | ✅ | 332395d4 | 通过 | — | 补充 `DatabaseModule` 的 `AlbumColorDao` / `ReportOverrideDao` 提供（Hilt 缺 provider 会编译失败，属 T4.3/T6.2 的必要收尾） |
| T3.4 | ✅ | 本次提交 | 通过 | 已截图确认 | `TrendLineChart`：4 条网格线、Path + 渐变填充（alpha 0.18）、PathMeasure 生长、峰值点标注、X 轴 1/4/7/10 |
| T3.5 | ✅ | 本次提交 | 通过 | 已截图确认 | `DonutChart`：弧段留 1° 缝隙、圆心写最大项占比、右侧图例；弧形按 progress 生长 |
| T3.7 | ✅ | 51cff35b | 通过 | 已截图确认 | 四个图表页接线（S5 时段 / S7 年历 / S9 探索重复 / S10 来源）；把 `sourceLabel` 抽成 `SourceLabels.kt` 供附录页与叙事页共用，避免两处文案走偏 |
| T5.1 | ✅ | 本次提交 | 通过 | 已截图确认 | 翻页视差：`translationX = -offset * 40f`（`offset = (page - currentPage) + currentPageOffsetFraction`） |
| T5.2 | ✅ | 本次提交 | 通过 | 已截图确认 | `Motion.kt` 提供 `FadeInStaggered(index)`（80ms 间隔 + 400ms 淡入），已在 S0/S1/S2/S11 四个多元素页面应用 |
| T5.3 | ✅ | 本次提交 | 通过 | 逻辑可静态确认；已截图确认 | 新增 `LocalReduceMotion`，`ReportStoryScreen` 读 `Settings.Global.ANIMATOR_DURATION_SCALE == 0f`；所有图表动画改走 `reportTween()`、`HeroNumber` 与视差也在关动画时直接到终态 |
| T6.3 | ✅ | 054e0792 | 通过 | 已截图确认 | `PageGenreEvolution`：按季度聚合成 4 个 `GenreStage`，交给 `GenreBands`；新增 `chart_quarter` 文案 |
| T6.4 | ✅ | 本次提交 | 通过 | 已截图确认 | `PageYearBest`（歌手/专辑/单曲三卡 + 换一个）；ViewModel 增加 `bestOverrides`、`swapBest(slot)`（在前 5 候选里循环）并落 `report_overrides`；`StoryPages` 顺序重排为 S0–S12 |
| S6/S8 | ✅ | 本次提交 | 通过 | 已截图确认 | 补齐实施包 S 列表里未单列的两页：`PageNight`（0–6 点占比 + 深夜最常听 Top3）、`PageLoopKing`（循环次数大数字 + 曲名）。**至此 S0–S12 十三页全部有实现，流程内不再出现占位页** |

## 阻塞

- **USB 设备断开**（`adb devices` 为空；Windows 只枚举到通用 USB 复合设备，无 ADB 接口）。
  受影响：**全部 26 个 ⚠️ 任务的截图核对**——代码已 100% 完成，但"编译通过"不等于"看着对"。
  恢复方式：重插数据线并确认已授权 USB 调试；`adb devices` 能看到设备后，按下面的批次计划一次核完。

**代码侧已无待办**：36 个任务全部落地（T0.1–T8.1 + S6/S8 补页），`P3-7` 的资产管线也已产出可用底图。剩下的只有"看图验证"这一件事。

## 截图批次计划（设备恢复后按此顺序执行）

1. `adb install -r app/build/outputs/apk/normal/debug/APlayer-v2.1.1.0-normal-debug.apk`
2. T1.3/T1.4 附录页：`& tools\shots.ps1 -Name t1.3-cards -Uri "aplayer://annual_report"`
3. T2.4/T2.5 叙事流：`-Uri "aplayer://annual_report_story"`，逐页滑动截图（S0/S1/S11/S12 至少各一张）
4. T1.2 海报：附录页点「分享卡片」→ 截图对比 `docs/samples/poster-preview.png`
5. 极端数据复核：超长歌名、5 位数播放次数、`1234.5 小时`、超长歌手名
6. 每张图人工看过再回填本台账

## 设备与环境

- 设备：vivo V2425A（Android 16，SDK 36），序列号 `10AEBU1SK3000LB`
- adb：`D:/Application2/Android/Sdk/platform-tools/adb.exe`
- 构建：`$env:JAVA_HOME="D:\Application2\jdk-17.0.3.1"; $env:ANDROID_HOME="D:\Application2\Android\Sdk"; .\gradlew.bat :app:assembleNormalDebug`
- 产物：`app/build/outputs/apk/normal/debug/APlayer-v2.1.1.0-normal-debug.apk`
- 出图 GPU：NVIDIA RTX 4060 Ti 16GB，驱动 610.88；**ComfyUI 未安装**，python 3.11.5（anaconda），无 torch

## 执行修正（计划文档已同步回写）

1. **T0.1 deep link 方案不可行**：`NavDeepLink(uri)` 构造函数在该 navigation 版本是 `internal`；`LocalNavController` 在 composition 内创建，Activity 拿不到；且热启动不触发 `onResume`。改为 `PendingRoute` 状态通道 + `onNewIntent`。
2. **T2.4 示例代码编译不过**：`joinToString { stringResource(...) }`——`joinToString` 的 transform 不是 inline lambda，不能调 `@Composable`。改为先 `forEach`（inline）解析字符串。

## 注意事项（执行中积累）

1. **设备锁屏会导致 `adb install` 卡住**（vivo 需亮屏解锁）：先 `adb shell input keyevent KEYCODE_WAKEUP`，必要时 `adb shell input swipe 540 2000 540 700 200`。
2. **本机没有 `pwsh` 命令**（shell 是 Windows PowerShell 5.1）：脚本用 `& <path>\xxx.ps1` 调用。
3. **不要用 `Select-Object -First N` 接 gradle 的输出**：会提前掐断管道把 gradle 杀掉，表现为莫名其妙的 exit 1。改为先 `$out = ... 2>&1` 再过滤。
4. **报告页数据已就绪**：2026 年真实数据（1531 次播放 / 90.6 小时 / 465 首歌 / 210 歌手 / 257 专辑 / Blues 347 次），截图有真实内容可看。
5. `/app/schemas` 虽被 gitignore，但**是验证 Room 迁移的最好工具**：`app/schemas/remix.myplayer.data.db.room.AppDatabase/<version>.json` 里的 `createSql` 就是 Room 期望的建表语句。
6. **不要用 `Add-Content` 往仓库里的中文文档追加内容**：Windows PowerShell 5.1 默认按 GBK 写，会把 UTF-8 文件变成混合编码（本次已踩，`read` 直接报 `invalid UTF-8`）。用编辑工具，或显式 `[IO.File]::WriteAllText($p, $t, (New-Object System.Text.UTF8Encoding($false)))`。

## 运行时崩溃风险审计（无需设备，已完成）

对 `ui/**/report/**` 全量扫描 `!!`、`.first()`、`.last()`、`.reduce()`、`.maxOf()` 与所有除法：

- **无非空断言**（`!!` 0 处）；
- `.first()/.last()` 共 5 处，全部在 `isEmpty()` 早返回之后（`PageYearBest` 2 处），或由 `(1..12)` 定长构造保证（`TrendLineChart` 3 处）；
- 除法 20 余处，分母全部有 `coerceAtLeast(1)` / `if (x > 0)` / 早返回保护（`maxMs`、`total`、`grand`、`totals[index]`、`max`、`plays`）。

结论：**未发现可在真机触发的崩溃点**。
## 2026-10-28 追加修订（用户反馈：排序不该按次数 + 不要划半天才看到结果）

背景：用户发现「某首歌总共只听 33 分钟、却被放了 20 次」排在很前面，并质疑完播阈值。

### 改动

| # | 问题 | 修复 | 提交 |
| --- | --- | --- | --- |
| 1 | 三条榜单查询都是 `ORDER BY plays DESC`，且 `COUNT(*)` 把 5 秒跳过也算一次播放 | 只统计**有效播放**（`listenRatio ≥ 0.6` 或 `listenedMs ≥ 2min`），按**累计时长**降序，次数作次序键；阈值收进 `PlayEventMetrics` | `87bf31cf` |
| 2 | 进入报告要划 12 页才看到结果 | `StoryPager` 增加 `initialPage`，报告默认停在**最后一页**（汇总/海报页） | `87bf31cf` |
| 3 | `completed = ratio ≥ 0.9 \|\| NATURAL_END`，而 `NATURAL_END` 包含「用户把进度拖回开头」 | 自然结束再加 `ratio ≥ 0.8` 下限 | `ae6d03d2` |

### 验证证据（均为本地可复现）

1. **榜单 SQL 语义**：从 `PlayEventDao.kt` 抠出 `topSongs` 的 SQL 原文，在内存 SQLite（按 `12.json` 建表）里跑新旧两版：
   - 旧口径第一名 = `skips-33min-20plays`（33 分钟 / 20 次）→ **精确复刻用户反馈**
   - 新口径下该歌**不进榜**；第一名变为 `real-49min-13plays`（48 分钟 / 13 次）；时长严格降序
   - 时长未知但实听 3 分钟的歌靠兜底规则保留（未被误杀）
2. **完播真值表**：9 个场景，"拖回开头"由 `True` → `False`，"真播完"/"自动切歌听满"仍为 `True`，5 秒跳过与时长未知仍为 `False`。

### 真机复核结果（2026-10-28，vivo V2425A / Android 16）

- ✅ **入口落点**：打开报告直接停在最后一页（海报/汇总），进度点最后一格亮起；首屏可读文本只有「分享 / 查看全部数据」。
- ✅ **榜单已按时长排序**（附录 TOP 歌曲实测）：

  | # | 歌曲 | 次数 | 时长 |
  | --- | --- | --- | --- |
  | 1 | All Too Well (Ten Minute Version) | 9 次 | 1.5 小时 |
  | 2 | 00993Brand New Days | 15 次 | 1.5 小时 |
  | 3 | 009Full Moon Full Life | **17 次** | 1.4 小时 |
  | 4 | Winter Contingency | 9 次 | 1.4 小时 |

  时长严格降序、次数完全乱序 —— 第 3 名听了 17 次却排在第 1 名（9 次）之后，旧口径下正好相反，验证生效。
- ✅ **染色随数据变化**：数据更新后整体配色由蓝变金棕（`paletteColors` 重算令牌），可读性无问题。
- ⚠️ **完整率 80%**（此前 86%）：这是**历史数据**，旧规则写入的 `completed` 不会被新逻辑改写；
  如需纠正存量数据可执行一次性回填（见下），本次未擅自修改用户数据。

### 复核中新发现的缺陷（已修）

| # | 现象 | 根因 | 修复 | 提交 |
| --- | --- | --- | --- | --- |
| 14 | 海报 TOP 歌曲仍显示 `<unknown>` | 海报是 Canvas 绘制、直接读字段，绕过了 Compose 侧的 `artistText()` | 抽出纯函数 `isUnknownArtist()`，两条渲染路径各自取文案 | `d52fc5c3` |

> 教训：「同一个展示规则存在两套渲染路径（Compose + Canvas）」时，只修一处必然漏。判断逻辑要抽成与渲染无关的纯函数。

### 建议但未执行

1. **存量 `completed` 回填**（改动用户数据，需你确认）：
   `UPDATE play_events SET completed = (listenRatio >= 0.9) WHERE completed = 1 AND listenRatio < 0.8`
2. **长曲子偏差**：按时长排序后，10 分钟的长曲 9 次即 1.5 小时，容易压过短歌。若你不喜欢，
   可加"单曲计数上限"或改成"平均每次时长 × 有效次数"加权。当前按你选的 (B) 口径执行。
3. **`重复度` 指标口径**：附录的 10.53 仍是 `总播放次数 / 歌曲数`，含短跳过；
   若要和榜单一致，应改为 `有效播放次数 / 歌曲数`。

### 三个阈值不要混用

| 常量 | 值 | 管什么 |
| --- | --- | --- |
| `PlayEventRecorder.EFFECTIVE_THRESHOLD` | 0.1 | **事件是否落库** |
| `PlayEventMetrics.MIN_VALID_LISTEN_RATIO` | 0.6 | **是否进榜单** |
| `PlayEventMetrics.COMPLETE_LISTEN_RATIO` | 0.9 | **是否算完整**（自然结束另有 0.8 下限） |
## 2026-10-28 夜间收尾：明天（装机后）需要做的验证

代码与 APK 已就绪，提交 `91b618b8`（分支 `dev/play-event`）。手机已拔出，以下三项**未做真机复核**：

1. **排行榜不含阈值**：TOP 歌曲/歌手/专辑应仍按「遍数」(`Σ playScore`) 降序，
   但「次数」会变大（回到 `COUNT(*)`，包含短跳过）。重点看：次数乱序、遍数严格降序。
2. **阈值收敛后的指标**：有效播放/跳过分界变成 0.25，
   预期「跳过次数」明显变多、`重复度 = 有效播放(≥25%) / 歌曲数` 随之变化。
3. **完整播放/完整率**：0.9 + 自然结束 0.8 保留，应与迁移后的 3628 / 70% 一致。

### 装机命令

```powershell
adb install -r "S:\Workplace\APlayer\app\build\outputs\apk\normal\debug\APlayer-v2.1.1.0-normal-debug.apk"
```

vivo 会弹「继续安装」，需手点（自动化时坐标约为 540,2246）。

### 导出「新增的 66 首」清单（用户问过）

```powershell
# 2026 年内 DATE_ADDED 的全部音频（即「新增歌曲」的来源）
$s=1704038400; $e=1735689600   # 2026-01-01 / 2027-01-01 (UTC 秒)
adb shell content query --uri content://media/external/audio/media `
  --projection _display_name:date_added --where "date_added>=$s AND date_added<$e"
```

若想直接按名字排序：`--sort "date_added DESC"`。

### 最终口径一览

| 概念 | 值 | 作用 |
| --- | --- | --- |
| `PLAY_THRESHOLD` | 0.25 | ≥25% 有效播放；<25% 手动切歌 = 跳过 |
| `COMPLETE_LISTEN_RATIO` | 0.9 | 完整播放 |
| `NATURAL_END_MIN_RATIO` | 0.8 | 自然结束的额外下限 |
| 排行榜 | 无阈值 | `ORDER BY SUM(playScore) DESC`，次数 `COUNT(*)` |