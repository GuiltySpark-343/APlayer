# APlayer Windows 曲库服务实施计划

> **For agentic workers** Use superpowers:subagent-driven-development for the isolated library and superpowers:executing-plans for integrated delivery. Track the steps below.

**目标** 交付用户可以启动的 Windows 服务和中文控制台。手机应用开发另行进行。

**架构** 独立的文件层提供只读清单、稳定下载和受限的新文件接收。服务层在 HTTPS 上处理设备身份、差异检查和首次合并授权。Windows 桌面界面和无界面运行模式共用同一个服务实例与访问规则。

**技术选型** .NET 10、ASP.NET Core Kestrel、Windows WPF、xUnit。生成 Windows x64 发布包。

**依据** [曲库同步设计](../specs/2026-12-22-local-music-sync-design.md)

## Global Constraints

- 本次只开发电脑端，不改 Android。原备份永远用于只读测试，回传测试限定在自动创建的临时目录中。
- 服务默认仅监听回环地址。测试不开放本机防火墙、不接触手机、不设置开机启动。
- 只在用户明确选择接收时允许首次补齐，始终不覆盖、删除或改名现存文件。不向网络输出绝对路径、配对凭据或播放历史。
- 运行时状态与用户曲库、源码分离。测试只操作独立夹具。开发提交只包含本次相关文件。

---

### Task 1  曲库文件层

仅在 `desktop/APlayer.Library/` 和 `desktop/APlayer.Library.Tests/` 两个独立项目内实现。使用 net10.0-windows、xUnit 与必要的稳定 NuGet 音频解析库，隐式 using 和 nullable 开启，两个项目自行忽略 bin、obj。测试只对随机临时目录操作，不读取或写入用户真实文件夹。不要更改其他目录、根级配置或创建解决方案。使用下列公共契约，服务端会直接调用。

```csharp
namespace APlayer.Library;
public sealed record LibraryItem(string Id, string RelativePath, string TargetPath, string Kind,
    string Format, string ContentType, long Size, string Sha256, DateTimeOffset LastWriteUtc,
    string? Title, string? Artist, string? Album, long? DurationMs, string? AudioId);
public sealed record ScanIssue(string RelativePath, string Code);
public sealed record LibraryManifest(string Version, DateTimeOffset ScannedAt, bool Complete,
    IReadOnlyList<LibraryItem> Files, IReadOnlyList<ScanIssue> Issues);
public sealed record IncomingFile(string RelativePath, long Size, string Sha256);
```

- [x] 在 `CatalogTests.cs`、`IncomingTests.cs` 先用真实可识别短音频夹具验证以下行为。先运行 `dotnet test desktop/APlayer.Library.Tests` 记录失败。
- [x] 在 `MusicCatalog.cs` 暴露 `new MusicCatalog(string root)`、`Task<LibraryManifest> ScanAsync(CancellationToken cancellationToken = default)` 及 `Task<Stream> OpenReadAsync(LibraryItem item, CancellationToken cancellationToken = default)`。扫描递归、全路径排序确定、内存增量缓存、并发安全，同内容换名不混淆路径。文件 ID 为稳定不透明字符串，文件摘要为小写 SHA-256 十六进制。相对路径统一 /，Kind 为 audio 或 lyrics。文件系统不完整时用 Complete=false 或抛出 IOException，不能用空结果冒充成功。下载前验证仍是目标文件，流在读取期间不能被改写，变化或校验不符抛 IOException。无任何磁盘索引或原目录写入。
- [x] 在 `AudioProbe.cs` 等小文件里按真实格式识别 MP3、FLAC、Ogg Vorbis 和常见 WAV、M4A、Opus，真实曲名、歌手、专辑、毫秒时长尽量提取，缺标签可空。小文件不丢。仅配对同目录同主文件名 LRC，AudioId 指向音频 ID。文件格式小写，TargetPath 仅把错后缀修正到正确扩展名。Issues 记录 extension_mismatch、unsupported_audio（含 MFLAC）、unmatched_lyrics、invalid_audio 等，已知不支持和不匹配不使扫描失效。非音乐图片、播放列表不发布。相同文件数但内容变化也更新版本。
- [x] 在 `IncomingStore.cs` 暴露 `new IncomingStore(string root)`、`void Validate(IncomingFile item)`、`Task ReceiveAsync(IncomingFile item, Stream input, CancellationToken cancellationToken = default)`。Validate 只检查不创建，无效路径、摘要、扩展名或大小报 ArgumentException，目标已存在或文件变动报 IOException，拒绝越界报 UnauthorizedAccessException 或 ArgumentException。仅接收受支持音频和 LRC，完成前临时文件不入库。精确限制字节数、内容类型和摘要，不符报 InvalidDataException。验证后无覆盖地发布，异常清除本次自己的临时文件。并发同名只有一个能成功。接收权限在上层管理。不得信任传入的路径，拒绝 Windows 非法组件、绝对路径、保留名、数据流、链接或联接点越界，扫描和读取同样不跟随重解析点。
- [x] 验证实现，至少覆盖下列断言、中文路径、空目录、损坏文件、配套歌词、格式纠正、版本变化、取消、重试、无覆盖和路径边界。在两个项目内提交。

```csharp
var a = await catalog.ScanAsync();
Assert.True(a.Complete);
Assert.Equal(a.Version, (await catalog.ScanAsync()).Version);
Assert.Equal(a.Files.Single(x => x.Kind == "audio").Id, a.Files.Single(x => x.Kind == "lyrics").AudioId);
await Assert.ThrowsAsync<IOException>(() => store.ReceiveAsync(existing, input));
```

### Task 2  配对和局域网传输

在 `desktop/APlayer.Service/` 和 `desktop/APlayer.Service.Tests/` 实现与文件层紧密耦合的服务及真实回环集成测试。使用 `MusicCatalog`、`IncomingStore`，上层提供 `SyncServer` 的启停、本机配对、撤销、清单刷新、首次写入开关和只读状态。

- [x] 在 `ServerTests.cs` 创建隔离曲库、状态目录与临时端口，先运行 `dotnet test desktop/APlayer.Service.Tests` 验证未配对、配对过期或撤销后无法读清单。
- [x] `Identity.cs` 保存本机证书与仅含凭据摘要的设备记录。一次性配对票据限时限次，禁止通过日志或 URL 泄露密钥。显式绑定指定网卡，默认回环。可发现的服务只广播配对所需的网络位置。
- [x] `SyncServer.cs` 和路由层实现服务状态、清单版本、下载、局部读取、变化检测。首次接收需本机限时开启、绑定设备和已确认清单、预检查空间，完成或取消后关闭。只读启动时禁止通过网络启用。验证代表性 HTTP 结果。

```csharp
Assert.Equal(HttpStatusCode.Unauthorized, (await client.GetAsync("/v1/manifest")).StatusCode);
Assert.Equal(HttpStatusCode.PartialContent, rangeResponse.StatusCode);
Assert.Equal(HttpStatusCode.Forbidden, readOnlyMerge.StatusCode);
```

- [x] 再跑集成测试，验证重启后配对、重复票据、撤销、清单变化、断开重试、错误摘要、跨设备授权和只读边界。提交服务和相关测试。

### Task 3  Windows 用户入口和交付验证

在 `desktop/APlayer.Sync/` 交付程序，在 `desktop/README.md` 和 `desktop/PROTOCOL.md` 记录使用方式与手机协议。控制台直接使用 `SyncServer`，无网络管理接口。

- [x] 测试默认本机只读、路径选择、错误参数。WPF 提供文件夹、统计、清单预览、接收确认、配对与撤销。命令行支持回环无界面验证。确认退出释放端口，未做防火墙和自启操作。
- [x] 验证桌面渲染与启动，执行测试和发布。

```powershell
dotnet test desktop/APlayer.Library.Tests -c Release
dotnet test desktop/APlayer.Service.Tests -c Release
dotnet publish desktop/APlayer.Sync -c Release -r win-x64 --self-contained true -o desktop/dist/win-x64
```

- [x] 只读扫描原备份，测试 HTTPS 检查、重复检查、下载与拒绝回传。对比全部文件内容和时间戳。用临时夹具测试首次双向补齐和后续只读。提交入口与使用文档，发布包保留在构建目录，排除曲库清单与凭据。
