# APlayer Android 曲库同步实施计划

> For agentic workers use superpowers:subagent-driven-development for the independent adapters, and superpowers:executing-plans for coordinated integration. Track each step below.

**目标** 在 Android 歌曲页完成首次确认、双向补齐与日常一键同步。只在临时测试数据上接收文件。

**架构** 通过两个 Kotlin 接口隔离 HTTPS 和 Android 文档存储。同步引擎根据两份清单和上次状态决定本次动作，Compose 展示同一任务。凭据、清单和进度存放在应用私有目录，独立于历史数据库。

**技术栈** Android 21–35，Kotlin 2.1.21，Compose，Hilt，OkHttp 4.12，kotlinx.serialization，JUnit 4 与 Robolectric。

**依据** [同步设计](../specs/2026-12-22-local-music-sync-design.md) 和 [已发布电脑端协议](../../../desktop/PROTOCOL.md)。

## Global Constraints

- 只实现 Android 客户端。首次点同步先显示两端数量、方向、空间和待核对明细，用户明确确认后才写文件，日常只从电脑取新增。
- 限定用户授权的本地目录，绝不覆盖、移动、删除原有音乐。测试不得接触用户手机或原备份。保留歌单、播放事件、歌曲标识、过滤设置和现有未提交改动。
- 只信任已核对的 TLS 证书和主机名，限本机测试或同一局域网。无全局网络例外。不得将密钥、完整曲库或播放数据写入日志。
- 以下 Kotlin 源码路径均相对 `app/src/main/java/remix/myplayer/`，测试相对 `app/src/test/java/remix/myplayer/`。以独立新增文件为主，只提交负责的文件。使用已有工作树和 Java 17。

---

### Task 1  手机到电脑的连接和传输协议

在 `sync/Protocol.kt`、`sync/LanClient.kt`、必要的 `sync/net/` 文件以及对应测试中完成。使用已有 OkHttp 和序列化依赖，不改 Gradle。提供下列契约，数据类型可补充防泄露 toString 或默认值，字段名、包名和顺序保持一致。

```kotlin
package remix.myplayer.sync

import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.Serializable

@Serializable data class Endpoint(val address: String, val port: Int, val host: String, val sha256: String)
@Serializable data class Computer(val endpoint: Endpoint, val libraryId: String, val deviceId: String, val token: String)
data class PairTicket(val endpoint: Endpoint, val code: String)
@Serializable data class SyncFile(
  val id: String, val relativePath: String, val targetPath: String,
  val kind: String, val format: String, val size: Long, val sha256: String,
  val title: String? = null, val artist: String? = null, val album: String? = null,
  val durationMs: Long? = null, val audioId: String? = null
)
@Serializable data class Receipt(val id: String, val completed: List<Int>, val total: Int)
@Serializable data class RemoteStatus(
  val libraryId: String, val version: String, val complete: Boolean, val audioCount: Int,
  val lyricsCount: Int, val freeBytes: Long, val receiveEnabled: Boolean,
  val receiving: Boolean = false, val merge: Receipt? = null, val issueCount: Int = 0
)
@Serializable data class RemoteIssue(val relativePath: String, val code: String)
@Serializable data class Manifest(
  val libraryId: String, val version: String, val complete: Boolean, val files: List<SyncFile>,
  val issues: List<RemoteIssue> = emptyList()
)
@Serializable data class Proposal(val relativePath: String, val size: Long, val sha256: String)

interface RemoteLibrary {
  suspend fun status(): RemoteStatus
  suspend fun manifest(version: String): Manifest
  suspend fun download(file: SyncFile, version: String, output: OutputStream, progress: (Long) -> Unit)
  suspend fun approve(version: String, files: List<Proposal>): Receipt
  suspend fun upload(batch: String, slot: Int, source: InputStream, item: Proposal, progress: (Long) -> Unit): Receipt
  suspend fun cancel(batch: String)
}
```

`LanClient` 为无参数构造。提供 `fun ticket(json: String): PairTicket`（校验二维码含过期时间，Android 21 可运行），`suspend fun inspect(address: String, port: Int, host: String): Endpoint`（仅手动核对指纹，不带令牌），`suspend fun pair(ticket: PairTicket, name: String): Computer`，`fun connect(computer: Computer): RemoteLibrary`。错误 `class RemoteFailure(val status: Int, val code: String): IOException`，协议变化、证书不符和身份变化能区分。进度是当前文件累计字节。连接方式与生命周期由上层管理，服务发现和存储不在本任务。

- [ ] 先用 `LanClientTest.kt` 等验证 `assertFails { LanClient().ticket(expiredJson) }`、非法地址与主机、配对码前导零、错误指纹、无效清单、响应长度和摘要。运行 `./gradlew.bat :app:testNormalDebugUnitTest --tests "*LanClient*"` 记录失败。
- [ ] 按电脑协议实现连接。服务名为 `aplayer-<12个小写十六进制>.local`，连接地址是指定的私有 IPv4 或本机。禁代理、禁重定向、请求和令牌只交给匹配的证书。禁止全局放行；首次人工核对只获取该端点的证书信息，不发送任何秘密。校验响应大小、文件和批次标识，传输有取消和超时。不要关闭调用方流。
- [ ] 使用隔离的本机 HTTPS 实例或真实电脑服务临时目录验证状态、清单和传输，覆盖拒绝或撤销、403/409、错误摘要。再跑协议测试并提交。

### Task 2  Android 本地文件夹

在 `sync/PhoneLibrary.kt`、`sync/AndroidPhoneLibrary.kt`、`sync/storage/` 和相应测试中实现下列接口。复用 Task 1 的 SyncFile 和 RemoteIssue，不修改其他项目。提供 `AndroidPhoneLibrary(context: Context, tree: Uri, settings: SettingPrefs)`。

```kotlin
package remix.myplayer.sync

import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.Serializable

data class PhoneSnapshot(
  val files: List<SyncFile>, val occupied: Set<String>, val blocked: Set<String>,
  val freeBytes: Long, val complete: Boolean, val issues: List<RemoteIssue> = emptyList()
)
@Serializable data class Published(val path: String, val uri: String, val mediaId: Long? = null, val absolutePath: String? = null)
interface PhoneLibrary {
  suspend fun scan(progress: (Int) -> Unit): PhoneSnapshot
  fun open(file: SyncFile): InputStream
  suspend fun save(file: SyncFile, path: String, copy: suspend (OutputStream) -> Unit): Published
  suspend fun index(file: Published): Published
}
```

- [ ] 在临时文档提供器或测试替身中验证 `assertFalse(result.complete)`（不可读目录），`assertEquals(expectedHash, song.sha256)`，隐藏目录、ACL、错后缀、中文、多层目录和文件名碰撞，先运行失败测试。
- [ ] 系统树限本地 ExternalStorageProvider，获取可用空间并核实权限，路径、大小和内容摘要校验，歌手标签按可用信息补齐。枚举与显示过滤分开，排除隐藏、非音乐和黑名单的回传，保留同名歌词关联。确保现有文件阻挡创建，失败只清理本次新建的临时文件。优先使用 MediaStore 待发布或 SAF 临时文件，校验后发布并通知系统索引。保留准确的媒体 ID 和歌词 URI 供上层使用。
- [ ] 验证中断、重试、只新建、非法路径和已存在文件不变，重跑文件测试并提交。

### Task 3  差异比对和首次确认

在 `sync/SyncPlan.kt`、`sync/SyncEngine.kt`、`sync/SyncState.kt` 及对应测试实现。引擎消费 RemoteLibrary 和 PhoneLibrary，测试用内存端点和临时文件。采用下列断言作为验收。

```kotlin
assertEquals(5, preview.downloads.count { it.file.kind == "audio" })
assertEquals(5, preview.uploads.count { it.file.kind == "audio" })
assertTrue(next.uploads.isEmpty())
```

- [ ] 先编写数量相同内容不同、同内容改名、不同版本、歌词缺失、首次取消、空间不足、手机删除、电脑新增、断线和索引延迟测试，运行观察失败。
- [ ] 按内容去重并按相对目录配套歌词，版本冲突单列，显式确认后只对当前检查的目标执行下载和回传。重试重查实物和服务进度，完成后保留补齐的主库基线，明确恢复项单独处理。
- [ ] 为配对身份和目录隔离存储，凭据使用 Android KeyStore 保护。缓存和状态缺失强制首次检查，不修改 AppDatabase。回归测试通过后提交。

### Task 4  用户入口、媒体库接入和交付

修改 `ui/screen/home/HomeAppBar.kt`、`ui/screen/setting/SettingScreen.kt`、`ui/nav/AppNav.kt`、`repo/AbstractRepository.kt`、`lyric/provider/LocalFileProvider.kt`。在 `ui/screen/sync/` 和 `sync/` 新增联调代码，使用独立资源文件和屏幕状态。必要的摄像头和扫码依赖仅用于本机二维码识别。

- [ ] 测试未配对、设备核对、首次确认和日常状态。通过 `RouteLibrarySync` 进入统一页面，扫码或手动配对、局域网发现、目录授权、进度、取消、重试和结果明细都可见。
- [ ] 只对已验证同步的音频提供小文件例外，保留手动隐藏和黑名单；优先精确读取本目录的歌词。刷新原有 LibraryViewModel 并独立展示本次入库结果。
- [ ] 用临时曲库对接电脑服务，运行 `./gradlew.bat :app:testNormalDebugUnitTest :app:assembleNormalDebug`，验证 APK 包名与签名，更新用户说明。实际能力与未验证部分分别记录。
