# APlayer 全局主题 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**目标**　在 Android 实现八种全局外观、独立播放装扮、歌词、年份找歌和听歌足迹。

**架构**　沿用 AppTheme 的 Compose 状态和 ThemePrefs，播放页、曲库和年报只消费显示配置。媒体扫描、同步和年度数据沿用现有管线，增加只读查询或成功批次快照。

**技术栈**　Kotlin、Compose、Material 3、Room、Hilt、JUnit 和 Robolectric。

**设计依据**　[确认后的体验范围](../specs/2026-12-24-aplayer-themes.md)

## Global Constraints

以下 Kotlin 位置以 `app/src/main/java/remix/myplayer/` 为根，测试按同包名进入 `app/src/test/java`。新文案使用 `app/src/main/res/values/strings.xml` 和 `values-zh-rCN/strings.xml`，可按功能拆为同名资源文件。不得修改数据库结构、导入用户数据、打断播放、改变同步授权与写入规则。优先复用已有组件、路由、状态和依赖。新增逻辑先写可观察行为测试，在新工作区看见失败再实现。每项验证后仅提交该项文件，保持能构建。通用命令为 `./gradlew.bat --offline :app:testNormalDebugUnitTest :app:assembleNormalDebug`。

### Task 1: 全局外观、偏好、选择器和共用组件

- [ ] 在 `ui/theme/AppearanceTest.kt` 和选择器的 Compose 测试中先覆盖未知偏好、旧主辅色和系统明暗恢复、换主题保留固定播放样式、重建后仍生效、原版回退。运行 `:app:testNormalDebugUnitTest --tests '*Appearance*'` 确认缺少功能。
- [ ] 在 `ui/theme/Appearance.kt`、`LocalTheme.kt`、`ThemeController.kt`、`Theme.kt`、`data/prefs/ThemePrefs.kt` 及必要的主题辅助文件实现可持久化 `Appearance`。由 `LocalTheme.current.appearance` 读取、`LocalThemeController.current.setAppearance(value)` 原子保存。枚举稳定 ID，固定样式和材质独立保存，未知值回退。例子如下。

```kotlin
val base = Appearance()
val mixed = base.copy(skin = Skin.MEMO, player = PlayerLook.VINYL)
assertEquals(PlayerLook.VINYL, mixed.copy(skin = Skin.FLOW).resolvedPlayer)
```

- [ ] `Appearance` 含 skin、player、vinyl、photo、cover、motion 和明暗选择。Skin 使用 CLASSIC、FLOW、RECORD、MEMO、WHITE、PULSE、MIST、POP。PlayerLook 使用 AUTO、COVER、VINYL、INSTANT、PRINT、WAVE、MOON、STICKER、TAPE，可加内部原版映射。装扮支持黑胶、琥珀、海盐、晚霞，年签、邮戳、贴纸，原画、柔边、宽幅。主题拥有可读的主辅色、表面、文字、按钮前景、圆角、密度和字号层级。主题推荐、明暗手选、系统、纯黑与现有偏好协调，原版保留用户旧设置。
- [ ] 在 `ui/screen/setting/SettingScreen.kt`、新建 `AppearanceScreen.kt` 和 `ui/nav/AppNav.kt` 接入直观可点的缩略图选择页，含整套与独立样式、动效、回退。将主题接入 `ui/screen/home/HomeAppBar.kt`、`HomeScreen.kt`、`ui/widget/app/BottomBar.kt`、通用顶栏、列表和控件、`ui/screen/sync/LibrarySyncScreen.kt`。保留播放服务和同步行为。处理色彩对比、状态栏、缺封面、大小屏。流光沿用已有 playback swatch，避免进度频繁触发全局重组。
- [ ] 验证上述测试、八主题深浅可读性和旧设置不被覆盖。运行通用命令，提交 `feat(theme): add cohesive switchable app appearances`。

### Task 2: 播放器造型、装扮和歌词

- [ ] 对 `ui/screen/playing/PlayerAppearanceTest.kt` 编写撤销、提交、无目录、动效停转、手动翻阅和返回跟随的测试。运行 `:app:testNormalDebugUnitTest --tests '*PlayerAppearance*'` 确认现状不能满足。
- [ ] 在 `PlayingPanel.kt`、`PlayingContainer.kt`、`PlayingCover.kt`、`PlayingControl.kt`、`PlayingTopBar.kt`、`PlayingSeekbarWithText.kt` 和必要的播放器辅助文件中消费 Task 1 的配置，覆盖横竖屏。保留原版、切歌动画、队列、音量、手势、收藏等功能。为新主题实现有质感的造型、背景、歌词与控件，播放态和手势来自已有 ViewModel。旋转条件例如下。

```kotlin
val rotating = visible && playing && motionEnabled && systemMotionEnabled
```

- [ ] 以可复用 Compose 图形绘制四种材质的黑胶、唱臂、相纸和装饰、封面三形态、画册、波形、圆窗、贴纸和磁带。使用真实封面。年份来自最近可识别的年份目录段。支持在播放页直接预览装扮，只有完成才写入，返回与取消撤销。为 Task 4 留出方便接入的播放页操作行或菜单。
- [ ] 在 `LyricContainer.kt` 与 `PlayingLyric.kt` 等歌词组件中接入主题，改善正文焦点，提供快捷字号、暂停自动跟随和显式返回当前行。保留现有歌词时间轴、点句跳转和偏移逻辑。无歌词时提供可理解的状态并保留找歌词操作。
- [ ] 验证测试、运行通用命令并提交 `feat(player): add custom artwork, turntables and focused lyrics`。

### Task 3: 年份目录、最近同步、收藏和网格

- [ ] 在 `ui/screen/library/LibraryFilterTest.kt` 和 `sync/RecentImportsTest.kt` 建立跨卷同名目录、嵌套目录、本地文件夹带后缀、非年份、交集筛选、置顶稳定性、空结果、同步失败与重启的测试。运行 `:app:testNormalDebugUnitTest --tests '*LibraryFilter*' --tests '*RecentImports*'` 观察失败。
- [ ] 在 `sync/SyncController.kt`、`sync/SyncState.kt` 或独立的 `sync/RecentImports.kt` 从成功且可确认入库的结果读取最新非空歌曲批次。只在已验证的本地下行音乐确有新增时替换快照。保持连接隔离与解除配对清理，排除歌词、上传、失败及无变化。不要修改文件比较、数据库、授权或写入协议。
- [ ] 在 `ui/screen/library/SongScreen.kt`、`LibraryFilters.kt`、`viewmodel/LibraryViewModel.kt` 和必要组件中实现快捷目录、置顶、最近同步、真实收藏、列表和封面网格。按层级提取最近的年份目录，完整目录路径作为身份。没有年份的歌仍可从全部曲库访问。参考断言如下。

```kotlin
assertEquals("2019加油", yearFolder("/storage/volume/Music/2019加油/EP/song.mp3")?.name)
assertNull(yearFolder("/storage/volume/Music/EP/2025.mp3"))
```

- [ ] 使用主题化缩略图与高亮，支持多年份和窄屏。筛选后播放位置、随机、当前歌曲定位、多选、空状态和返回完整列表应一致。原版默认界面保留兼容入口。提供同步完成后可查看本批歌曲的路径，并告知 Task 4 用于打开指定目录的已有或新增接口。
- [ ] 运行通用命令与同步回归，提交 `feat(library): browse year folders and verified recent imports`。

### Task 4: 听歌足迹、指定年份跳转及主题化年报

- [ ] 在 `repo/ListeningFootprintTest.kt` 等测试中用真实 Room 测试库或已有聚合验证相同歌曲多年份、同名不同歌曲、无数据、未上榜、指定年份导航。运行 `:app:testNormalDebugUnitTest --tests '*Footprint*'` 确认缺口。
- [ ] 从 `repo/PlayEventRepository.kt`、`data/db/room/dao/PlayEventDao.kt` 和现有年报聚合获取只读的年度排名与播放次数。复用现有聚合标识和有效播放口径，避免对每一年重复构建整套复杂报告。目录与听歌年分别显示。例如缺失的排名通过可空值表达。

```kotlin
val place: Int? = ranked.indexOfFirst { it.canonicalId == canonicalId }
  .takeIf { it >= 0 }?.plus(1)
```

- [ ] 从 `ui/screen/playing/PlayingPanel.kt` 或相应操作栏直接访问 `ListeningFootprint.kt`。点击目录可回到实际目录，点击年份通过 `ui/nav/AppNav.kt`、`viewmodel/AnnualReportViewModel.kt`、`ui/screen/report/AnnualReportScreen.kt` 展开该期年报，避免面板遮住目标。无数据和不可用来源须明确，禁止清理或重写统计数据。
- [ ] 在 `ui/theme/report/ReportTokens.kt`、`ui/screen/report/ReportStoryScreen.kt` 与必要的报告页面统一主题、标题、图表和按钮样式，保留年度封面色、原版和海报一致性。运行通用命令，提交 `feat(report): link playback to yearly listening footprints`。
