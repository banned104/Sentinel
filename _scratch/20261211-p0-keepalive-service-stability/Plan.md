# Plan 2（P0 紧急止血）：24x7 后台保活重构、内存卸载与 Service 生命周期防崩

任务 ID：`20261211-p0-keepalive-service-stability`
总路线图：[20261211-remediation-roadmap/Plan.md](../20261211-remediation-roadmap/Plan.md)
当前状态：[Progress.md](Progress.md)

---

## 一、背景与要解决的核心问题

解决用户实测中**“在安卓最近任务锁住应用后，依然无法每天保持开启，仍会被清理或默默停摆”**的系统性失效：
1. Android 14/15（`targetSdk = 35`）禁止从后台/`BOOT_COMPLETED`/`START_STICKY` 直接启动 `microphone` FGS，导致进程一旦被杀就“永不复活”甚至二次崩溃；
2. 大模型（Fun-ASR-Nano / Qwen3-ASR + PyAnnote + 2×Embedding）永久常驻同一进程，RSS 达 `600MB ~ 1.5GB`，极易被 LMKD 精准强杀；
3. 无超时 `PARTIAL_WAKE_LOCK` + 夜间每 16/32ms 持续跑 ONNX 唤醒，触发国产 ROM 夜间省电/异常耗电强杀；
4. Watchdog 单次重启失败永久失明、瞬态错误直接 `stopSelf()` 自杀、热重载竞态导致 2 倍内存 OOM 与 JNI UAF；
5. 缺少 `desiredRunning` 持久化、`ApplicationExitInfo` 死因归因、`WorkManager` 巡检及国产 ROM 后台权限引导。

---

## 二、修复目标与范围

### WP-2.1：期望运行态持久化 + `ApplicationExitInfo` 死因归因 + 外部守护巡检（P0）
- **持久化 `desiredRunning` 与心跳时间戳**：
  - 存放于**内部私有目录 `context.filesDir`**（不依赖 `getExternalFilesDir(null)`，确保开机/锁屏恒可用），记录用户是否期望持续监听及最近活跃时间。
- **`ApplicationExitInfo` 死亡归因**（API 30+，`SentinelApplication.onCreate`）：
  - 启动时调用 `ActivityManager.getHistoricalProcessExitReasons(packageName, 0, 5)`，将上次退出原因（`REASON_LOW_MEMORY` / `REASON_CRASH_NATIVE` / `REASON_ANR` / `REASON_EXCESSIVE_RESOURCE_USAGE` / `REASON_USER_REQUESTED`）、RSS/PSS 与时间持久化写入运行日志及看板异常历史，彻底告别“默默消失却不知死因”。
- **Android 14/15 FGS 安全容错与分级恢复**（`SentinelService.kt`、`BootReceiver.kt`、`MainViewModel.kt`）：
  - 为 `startForegroundCompat()`、`BootReceiver`、`MainViewModel.startCapture()` 全部包裹 `ForegroundServiceStartNotAllowedException` / `SecurityException` 捕获；
  - 后台拉起 `microphone` FGS 被系统拒绝时，**不崩溃、不静默吞掉**，而是立即发送高优先级震动通知（点击直达 `MainActivity` 并通过 Intent extra 自动一键恢复监听）。
- **引入 `WorkManager` 周期存活巡检 + `onTaskRemoved()`**：
  - 添加 `androidx.work:work-runtime-ktx` 依赖，开启监听时调度 15 分钟周期巡检任务：若 `desiredRunning == true` 且服务已死亡，则记录死因，尝试恢复（受 Android 14/15 限制时立即推送强提醒恢复通知）。
  - 实现 `SentinelService.onTaskRemoved()` 记录事件并检查保活状态。

### WP-2.2：原生模型空闲卸载、内存水位降级与防 OOM 治理（P0）
- **ASR 与声纹引擎按需懒加载 + 空闲超时自动释放**（`TranscriptionWorker.kt`、`SenseVoiceEngine.kt`、`SpeakerAnalyzer.kt`）：
  - 录音常驻仅需轻量 VAD（几 MB），大模型（`Fun-ASR-Nano` / `Qwen3-ASR` / `PyAnnote` / `Embedding`）改为**队列有任务时懒加载、队列清空且静音持续 N 分钟（默认如 3~5 分钟）后彻底 `close()` 释放原生堆**。
  - 夜间无语音期间进程 RSS 从 `1GB+` 降至 `< 80MB`，大幅降低被 LMKD 查杀概率。
- **接入 `ComponentCallbacks2.onTrimMemory(level)` 内存压力自适应**：
  - 收到 `TRIM_MEMORY_RUNNING_LOW` / `TRIM_MEMORY_RUNNING_CRITICAL` / `TRIM_MEMORY_BACKGROUND` 时，在当前片转写完成后立即卸载重型 ASR & Diarization 模型，仅保留低内存 VAD 录音落盘（等内存恢复/充电后再批处理转写）。
- **原生初始化崩溃熔断保护**：
  - 在内部目录写入“模型初始化哨兵标记”，若原生加载阶段 `SIGABRT`/OOM 导致进程崩溃，下次启动检测到连续初始化崩溃计数超限则自动回退到轻量 `SenseVoice` 或暂停并告警，杜绝 `START_STICKY` 无限重启死循环。
- **架构演进预留**：评估并将独立 `:asr` 推理子进程拆分设计为后续阶段接口边界（先通过空闲卸载 + 单份模型解决 90% 的 LMKD 问题）。

### WP-2.3：Service 串行状态机、热重载安全与瞬态失败退避重连（P0）
- **串行化命令队列**（`SentinelService.kt`）：
  - 使用单线程/协程 `Mutex` 串行化 `ACTION_START`、`ACTION_RELOAD_CONFIG`、`ACTION_STOP`，消除一切并发竞态；`ACTION_STOP` 强制先 `cancelAndJoin()` `reloadJob` 与 `startJob`。
- **同步等待旧引擎彻底释放再加载新模型**：
  - `TranscriptionWorker.stop()` 改为 `suspend fun stopAndJoin()`；
  - `SenseVoiceEngine.close()` 与 `SpeakerAnalyzer.close()` 提供 `closeAndAwait(timeoutMs)` 等待单线程 `executor` 真正执行完 `release()` 后再返回，消灭热重载 2 倍内存峰值 OOM 与新旧 Worker 并发抢同一 chunk。
- **取消主线程阻塞销毁**：
  - `teardownPipeline()` 的 `captureLoop.stop()`、WAV 刷盘、native `release()` 全部移至 IO 协程执行；`onDestroy()` 同步取消 `chunkWriteScope`（先等待在途 DB 写入落库）。
- **瞬态故障不再 `stopSelf()` 自杀**：
  - `OrphanRecovery` 对单文件隔离 `try/catch`，坏文件移入 `queue/corrupted/` 而非炸毁启动链路；
  - `AudioCaptureLoop.start()` 失败（来电/微信占麦）或外部存储瞬态未就绪时，保留前台服务进入指数退避重连（5s -> 15s -> 30s -> 60s）并更新状态提示，不再直接 `stopSelf()`。

### WP-2.4：Watchdog、采集恢复、时钟基准与功耗优化（P0/P1）
- **修复 Watchdog 永久失明**（`HealthMonitor.kt`、`AudioCaptureLoop.kt`）：
  - 只要管线期望运行，`!captureLoop.isRunning()` 不再 `continue` 跳过，而是进入指数退避重启；
  - 仅在 `!restarted` 或重启后仍无新帧时累加连续失败计数；`micPreempted == true` 期间暂停误判重启失败，焦点恢复后校验并重试。
- **修复 `AudioCaptureLoop.restart()` 状态撕裂与快速自愈**：
  - `restart()` 前先执行 `vadSegmenter.flush(lastValidEndTs)` + `detector.reset()`；
  - `AudioRecord.read()` 连续返回错误码（如 `ERROR_DEAD_OBJECT` `-6`）超过 5 次（250ms）立即主动触发异步重建，不再干等 10 秒看门狗；
  - 全零静音超过 3 秒时同步更新 `SentinelRuntime.micPreempted`（或独立 `micMuted` 态）且避免无效持续喂入。
- **解除主线程阻塞与统一单调时钟**：
  - `AudioRecordingCallback` 注册到专用后台 `HandlerThread`；收紧 `preemptedNow` 判定防止 `restart()` 瞬间震荡误判。
  - Watchdog、静音冷却、帧超时全部改用 `SystemClock.elapsedRealtime()`，彻底免疫 NTP/时区跳变。
  - `SentinelService` 监听 `ACTION_DATE_CHANGED`/`TIME_CHANGED`/`TIMEZONE_CHANGED` 替代 60s 轮询。
- **降低后台唤醒功耗与优化 WakeLock**：
  - `AudioRecord` 改用较大批次读取（如 128ms 批量读后在用户态分帧给 VAD），将内核-用户态唤醒频次降低 4~8 倍；
  - 对状态栏通知 `notificationManager.notify` 增加节流（例如 1.5s 合并 + 关键字段 diff），防止触发系统通知限流；
  - 合理管理 `PARTIAL_WAKE_LOCK`（在确认无需持续全醒场景支持按需租约刷新或低功耗策略，结合 ROM 电池策略避免触发异常耗电查杀）。

### WP-2.5：无锁崩溃链路、异步滚动日志、持久化指标与保活体检引导（P1）
- **`CrashHandler` & `SentinelLogger`**（`CrashHandler.kt`、`SentinelLogger.kt`）：
  - 崩溃写盘走独立无锁路径（不竞争普通日志 `lock`，且避免 OOM 时分配大对象）；
  - 普通日志改为异步单线程有界队列写入，支持多份滚动文件（`.1`~`.5`），崩溃日志增加单日上限，跨天运行定期清理过期日志。
- **`MetricsHistoryStore` & `SystemMetricsCollector`**：
  - `recordNow()` 全流程加锁串行化并持久化最近 24h 环形指标（重启不丢事故前内存/电量/温度曲线）；
  - 补采 `ActivityManager.MemoryInfo`（`availMem`/`lowMemory`）与 `getMyMemoryState().lastTrimLevel`，移除 `400f` CPU 硬截断，放宽拔电回弹估算；复用电池采样消除重复读取。
- **权限与国产 ROM 保活体检引导**（`MainActivity.kt`、`MainScreen.kt`）：
  - 显式检查并警示 `POST_NOTIFICATIONS` 缺失（跳转应用通知设置）；
  - 录音权限永久拒绝时提供跳转 `ACTION_APPLICATION_DETAILS_SETTINGS` 引导；
  - 检测 `ActivityManager.isBackgroundRestricted()`，并在首页/设置提供分厂商（小米/HyperOS、OPPO/一加/ColorOS、vivo/OriginOS、华为/荣耀）的「自启动 + 后台无限制省电 + 关闭睡眠待机优化」分步体检卡片。

---

## 三、验证与验收标准

| 验收项 | 验收方式 | 预期结果 |
| --- | --- | --- |
| AC-201 空闲内存压降 | 真机开启 Fun-ASR-Nano + Diarization，静音 5 分钟后观察 PSS | PSS 自动回落至 `< 100 MB`，再次开口自动懒加载恢复转写 |
| AC-202 来电/微信占麦恢复 | 录音期间拨打/接听语音通话 30 秒后挂断 | 期间不崩溃不假死，挂断后自动分段恢复录音，无拼接错乱 |
| AC-203 强杀与死因归因 | `adb shell am kill` / 模拟重启后打开 App 或等待巡检 | 日志与看板准确记录 `ApplicationExitInfo` 原因，受限时收到高优一键恢复通知 |
| AC-204 热重载压力测试 | 正在转写长段时连续 5 次切换模型/配置并紧接点击停止 | 零 OOM、零 `SIGSEGV`、无旧任务幽灵复活 |
| AC-205 连续 48h 真机过夜测试 | 配合国产 ROM 无限制+自启动设置，连续跨 2 个凌晨运行 | 服务持续存活或被杀后第一时间明确告警归因，零静默假死 |
