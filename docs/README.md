# APlayer 项目文档

## 曲库同步

[Android 使用说明](android-library-sync.md) · [Windows 曲库服务](../desktop/README.md) · [手机端接入协议](../desktop/PROTOCOL.md) · [局域网曲库同步设计](superpowers/specs/2026-12-22-local-music-sync-design.md)

第一次在 APlayer 核对两端的歌曲数、差异和空间，确认后双向补齐。之后由电脑管理主库。手机和电脑连接同一局域网时，在「歌曲」页点一次「同步」下载新歌。若只想检查差异，可从「设置 → 曲库同步」进入。

## 相关功能

| 主题 | 文档 |
| --- | --- |
| 播放记录 | [播放事件设计](play-event-design.md) · [跨平台协议](play-event-protocol-spec.md) |
| 年度总结 | [统计规则](annual-report-design.md) · [年报展示](annual-report-presentation-design.md) |
| 歌曲标签 | [标签系统设计](song-tag-system-design.md) · [开发进度](song-tag-progress.md) |
