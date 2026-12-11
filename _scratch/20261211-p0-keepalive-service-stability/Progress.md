# Progress — Plan 2（24x7 后台保活重构、内存卸载与 Service 生命周期防崩）

- 关联计划：[Plan.md](Plan.md)
- 状态：`IN_PROGRESS`（本地实现、单测、Release R8 构建与复核通过，待真机保活/长时验收）

## 工作包进度

- [x] WP-2.1 `ServiceRuntimePrefs`（`desiredRunning`）、`ExitReasonTracker`（`ApplicationExitInfo`）、Android 14/15/16 FGS 容错与 `KeepAliveWorker`（WorkManager 15m 巡检）
- [x] WP-2.2 `TranscriptionWorker` 3 分钟空闲卸载、`onTrimMemory()` 降级、原生初始化崩溃熔断与 `SpeakerAnalyzer` <=10s 单窗 PyAnnote 防 `SIGSEGV`
- [x] WP-2.3 `SentinelService` `pipelineMutex` + `NonCancellable` 串行化、热重载同步等待释放、瞬态故障退避重连与 `onDestroy` 状态复位
- [x] WP-2.4 `HealthMonitor` Watchdog 断链退避自愈、后台 `HandlerThread` 占麦回调、`AudioCaptureLoop` 批量读与恢复、单调时钟与通知节流
- [x] WP-2.5 无锁 `CrashHandler` + 异步 4 份滚动 `SentinelLogger`、持久化 `MetricsHistoryStore` 与国产 ROM 后台受限/通知权限体检引导

## 验证记录

- 本地验证：`:app:testDebugUnitTest`（含 `SentinelLoggerTest`、`MetricsHistoryTest`，全仓 11 suites / 70 tests 全过）、`:app:assembleDebug`、`:app:assembleRelease`（含 R8 `seeds.txt` 验证 `KeepAliveWorker` 保留）全部通过。
- 待验收：真机连续运行、3 分钟静音空闲卸载观察、超过 10s 说话人分离零 `SIGSEGV` 实测、重启/覆盖更新后恢复通知点击测试。

## 变更日志

- `2026-12-11`：完成全链路保活失效根因审计（锁定 7 重失效机制及真机 `dumpsys activity exit-info` 7/7 `SIGSEGV` 证据），建立计划。
- `2026-12-11`：完成 WP-2.1 ~ WP-2.5 全部代码落地与 Hydrogen 跨模块复核修复（含 `NonCancellable` 清理防打断、`desiredRunning` 延后落盘回滚、`onDestroy` 状态复位）。
