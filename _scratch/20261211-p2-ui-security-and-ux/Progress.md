# Progress — Plan 4（安全边界收紧、UI 架构解耦与交互体验打磨）

- 关联计划：[Plan.md](Plan.md)
- 状态：`IN_PROGRESS`（本地实现、Release R8 ProGuard 与单测验证通过，待真机 UI/主题/播放器验收）

## 工作包进度

- [x] WP-4.1 `file_paths.xml` 白名单收紧、`MainViewModel` 导出路径白名单校验与 Release ProGuard/R8 完整规则启用
- [x] WP-4.2 `TextViewerScreen` 128KB 剪贴板保护/UTF-8 边界对齐/移除 `SelectionContainer`/真实行号，与 `WavAudioPlayer` 线程安全/`prepareAsync`/音频焦点/拔耳机暂停
- [x] WP-4.3 预设与设置一致化（保存前模型校验、无损不误重载）、`CaptureState.STARTING` 过渡态、主线程 IO 清理、搜索防抖、跨零点多选保护、标签组完整导出与文件安全删除
- [x] WP-4.4 `LocalIsDarkTheme` 全局透传、`values-night/themes.xml` 防冷启动白屏、`MetricsCharts` `drawWithCache` 与通知/永久拒绝权限引导

## 验证记录

- 本地验证：`:app:testDebugUnitTest`（11 suites / 70 tests）、`:app:assembleDebug`、`:app:assembleRelease`（含 `minifyReleaseWithR8`、`shrinkReleaseRes` 与 `seeds.txt` 交叉核验）全部通过。
- 待验收：真机应用内深浅色切换对比度、深色冷启动无闪白、文件分享/删除、大日志查看器复制保护、音频播放与拔耳机暂停实测。

## 变更日志

- `2026-12-11`：完成 UI、权限引导与安全配置审查，建立计划。
- `2026-12-11`：完成 WP-4.1 ~ WP-4.4 全部核心改造及 Release R8 验证。
