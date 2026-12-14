# Changelog

本文件面向开发维护者，记录相对上一正式版本的累计行为与维护变化。

## 开发中

（暂无未发布变更）

## v0.2.1 (2026-12-14)

### 双语与 UI / 交互
- 修复切换至英文后设置弹窗（`ModalBottomSheet`）与全局 14 处 `AlertDialog` 无法热切回中文的缺陷：新增 `res/xml/locales_config.xml` 并接入 `AndroidManifest.xml`，实现基于 `applicationContext` 的 `ProvideAppLocale` / `LocalSystemLocaleEpoch` 全弹窗语言上下文注入，修复 `MainActivity.attachBaseContext` 在 `"system"` 模式下错误锁定系统语言及 `onConfigurationChanged` 不刷新问题，并在语言切换后通过 `SentinelService.ACTION_REFRESH_LOCALE` 即时刷新后台前台通知语言。
- 修复 `ModelHubScreen` 实时下载监控队列按 `updatedAtMs` 排序导致第 2/3 项每 400ms 来回跳动的问题，改为稳定排序（活跃态优先 + 目录顺序 + `modelId`）；修复 `MainViewModel.deleteDownloadedModel` 主线程 IO 与 `isProbingMirror` 异常卡死、`SettingsSheet` 主题模式同步、`TimelineTab` 左边缘手势与标签 32dp 独立删除区、`FileManagerScreen` 旋转状态丢失及 `TextViewerScreen` 搜索命中计数。

### 模型下载与应用内更新
- 修复 `ten-vad` 下载卡在 94% 反复失败的问题（对齐 HuggingFace 精确字节数 `315,449` 与 SHA-256，移除字节数不一致的 GitHub 回退源，并将连接超时收紧至 8s）。
- 全面加固多源断点续传与更新引擎：`ModelDownloadManager` 持久化 `activeRunIds` 并在启动时同步 WorkManager / `_staging` 断点状态、删除模型前先加锁取消任务并清整目录；`ModelDownloadWorker` 切换至 `Dispatchers.IO` 并用单调聚合进度与 `STOP_REASON_*` 区分手动暂停与约束挂起；`ResumableHttpDownloader` 校验 HTTP 206 `Content-Range` 起始偏移并对 404/403/410 立即切源；`NetworkMirrorResolver` 强制 HTTPS 自定义源与单飞探测；`AppUpdateManager` 校验下载 APK 签名证书与当前应用一致、清理旧缓存 APK 并支持 `SHA256SUMS.txt` 回退。

### 后台保活、离线推理与存储
- 根治 `HealthMonitor` 在录音被外部抢占后重连失败导致 `micPreempted` 永久死锁的问题，补齐 Watchdog 帧校验恢复与 `KeepAliveWorker` 对 `ERROR` 状态的重载自愈。
- 加固 `SentinelService`（取消排队 `reloadJob`、存储不可达不误报缺模型、隔离声纹 native 异常计数）、`SpeakerAnalyzer`（>10s 单人片段整段直通 ASR 与 1.5s 尾窗容错）、`SenseVoiceEngine`（中途关闭抛 `CancellationException`）、`AudioCaptureLoop`（线程卡死不强行释放）、`WavAudioPlayer` 音频焦点释放及 `ChunkDao`/`TagDao` 500 条分批查询与 SQL `LIKE` 转义。

### 工程与脚本
- 加固 `scripts/deploy-phone.ps1`（Release 覆盖安装省略 `-d` 规避 ColorOS 长时间卡顿）、`scripts/generate-keystore.ps1`（原子替换与密码环境变量传递）、`scripts/download-sherpa-onnx.ps1`（缓存命中复核 SHA-256）、`scripts/setup-toolchain.ps1`（无 BOM UTF-8 写 `local.properties`）、`app/build.gradle.kts`（签名参数 4 项完整性强校验）及 GitHub Actions `ci.yml`/`release.yml`。

## v0.2.0 (2026-12-14)

### 工程与构建

#### 新增
- 初始化 `Android_Record` Git 仓库，接入 `git-small-project-workflow` 工作流与项目级 `AGENTS.md` 约束。
- 建立纯原生 Kotlin + Jetpack Compose + Room + `sherpa-onnx` 预编译 AAR（仅 `arm64-v8a`）的 Android Gradle 工程脚手架，并提供 `scripts/setup-toolchain.ps1`、`scripts/download-sherpa-onnx.ps1` 与 `scripts/build.ps1`。
- 新增真机协作脚本集（`scripts/_device-common.ps1`、`deploy-phone.ps1`、`scrcpy.ps1`、`push-models.ps1`、`pull-transcripts.ps1`、`watch-logs.ps1`），支持一键覆盖更新 App、同源 ADB 启动 `scrcpy` 投屏、增量推模型、拉取 `.jsonl` 转写与实时日志过滤，并在 `.gitignore` 忽略 `_local_pulls/`。
- 开启 Release 构建 `isMinifyEnabled = true` 与 `isShrinkResources = true`，补全 `proguard-rules.pro`（`sherpa-onnx`、`kotlinx.serialization`、Room、`SourceFile/LineNumberTable`）；为 `gradle-wrapper.properties` 补齐 Gradle 8.11.1 `distributionSha256Sum`，并为自适应图标新增 Android 13+ `<monochrome>` 单色图层。
- 新增 GitHub Actions CI（`.github/workflows/ci.yml`）与 Tag 自动签名发版流水线（`.github/workflows/release.yml`）、本地签名证书生成脚本（`scripts/generate-keystore.ps1`）、`docs/RELEASE.md` 与 `models-manifest.json` 远端模型清单，并在 `app/build.gradle.kts` 接入环境变量 / `keystore.properties` Release 签名配置。
- 将仓库主页升级为中英双语文档（`README.md` 英文默认 + `README_zh-CN.md` 简体中文互链切换）。

#### 修复
- 修复 PowerShell 调试与构建脚本系列缺陷：`scrcpy.ps1` 窗口标题参数加引号与 `-PassThru` 存活校验、`pull-logs.ps1`/`pull-transcripts.ps1` 清洗无线 ADB 序列号非法字符、`download-sherpa-onnx.ps1`/`setup-toolchain.ps1`/`push-models.ps1` 启用 TLS 1.2 + `.tmp` 原子落盘 + SHA-256 校验与 `try/finally` 清理、`_device-common.ps1` 统一远端路径探测区分设备断连与目录缺失、`build.ps1` 环境变量非覆盖回退与恢复、`watch-logs.ps1` 补充退出码校验与新 Tag 白名单。

### 采集与切分

#### 新增
- 实现纯 Kotlin `PreRollRingBuffer` 与 `VadSegmenter`（`app/src/main/java/com/sentinel/recorder/audio/`），支持 1.5s 预录、15–30s 静音软切、30s 硬切 0.5s 重叠与短句超时收尾，并补充 JVM 单元测试。
- 修复 `VadSegmenter` 单帧毛刺误触发与静音倒计时被噪声打断的问题：新增 `minSpeechMs`（默认 320ms 连续人声起录防抖）与 `speechResumeMs`（默认 96ms 复声确认），并将默认 `vadThreshold` 调整为 `0.6`。
- 实现 `AudioCaptureLoop`（高优先级音频线程 16kHz Mono PCM16 采集与静音假死检测），支持在 `config.json` / 设置页切换麦克风音频源（默认 `VOICE_RECOGNITION` 规避厂商 AGC 吞字，支持 `UNPROCESSED` 安全回退与 `MIC`）。

#### 修复
- 修复 `VadSegmenter` 静音临界点开口误切、`preRollMs < minSpeechMs` 丢启音帧、`HARD_LIMIT` 拖入尾部纯静音生成幽灵段、监听器异常导致状态机卡死及热路径每帧堆分配 `FloatArray` 问题，并将默认切分时长收紧为 `softMinDurationMs = 10000` / `hardMaxDurationMs = 20000`。
- 修复 `SherpaVadAdapter` 未校验 16kHz 采样率及并发 `release()` 导致的 JNI Use-After-Free 风险（保留 Silero v4 兼容的 512-sample 输入）。
- 优化 `AudioCaptureLoop` 采集稳定性与功耗：扩大 `AudioRecord` 缓冲至 16 帧并 4 帧批量读取、`restart()` 先 flush 活跃段并重置 VAD 检测器、读错误连续 5 次立即触发快速恢复回调、静音 3s 触发状态提示并改用单调时钟 `elapsedRealtime()`。

### 存储与容灾

#### 新增
- 实现 Room `ChunkEntity` / `ChunkDao` / `AppDatabase` 状态机、`PcmDiskWriter`（边采边写 `.pcm.tmp` 每秒 `flush` + 原子封包 WAV）、`OrphanRecovery`（启动恢复孤儿 `.pcm.tmp`）与 `TranscriptWriter`（按天 `YYYY-MM-DD.jsonl` 追加 + `fsync`）。
- 升级 Room 数据库至 `version = 3`（显式无损 `MIGRATION_1_2` + `MIGRATION_2_3`），新增 `tag_groups`/`tag_group_chunks` 标注表、`AnnotationWriter`、`speakers` 本地声纹库表与 `chunks.speakerId`/`speakerLabel` 字段，以及按天/按月聚合与关键词搜索查询。
- 新增本地崩溃捕获 `CrashHandler`（`logs/crash-YYYY-MM-DD.log` 同步 `fsync`）与按天轮转日志 `SentinelLogger`（2MB 轮转、保留 7 天）、看板日志分享与电脑端 `scripts/pull-logs.ps1`。
- 升级 Room 数据库至 `version = 4`（显式无损 `MIGRATION_3_4`），为 `chunks(status, startTs)`、`tag_groups(startTs)`、`speakers(isPermanent, dayKey)` 补齐高频查询复合索引；新增 `AtomicFileWriter` 统一原子写盘。

#### 修复
- 重构音频落盘为两阶段 Disk-First 流水线（音频线程 `PcmDiskWriter.sealSegment()` 仅 flush/close，后台单 IO 协程完成 WAV 转换与 Room 入库后再删 `.pcm.tmp`），补全 `OrphanRecovery` 对孤儿 `.wav` 对账与单坏文件移入 `queue/corrupted/` 隔离，`WavHeaderUtil` 支持标准 RIFF/WAVE 解析与 4GB 上限校验。
- 修复 `StorageInspector` 数据库文件名硬编码错误导致显示 0 B 的问题，接通 `keepAudio` 开关在转写持久化后自动删 WAV，新增 `maxAudioStorageMb` 配额与低空间（<1GB）自动清理闭环及 <200MB 严重告警。
- 修复说话人改名未同步旧多说话人正文前缀、未重写历史 `.jsonl` 及与 `SpeakerAnalyzer`/`TranscriptionWorker` 并发覆写竞态（`SpeakerDao.updateEmbeddingStats` + `TranscriptWriter.mergeRewriteDay`）；修复删标签组跨日归档错误；为 `AppConfigStore`/`PresetStore` 加锁、原子写盘与 `sanitized()` 边界收敛。
- 重构 `SentinelLogger` 为有界队列异步写盘与 4 份编号滚动，拆分完全无锁的 `writeCrashSync` 与 OOM 低分配崩溃写盘，防止异常栈二次 OOM 或与主业务日志死锁。

### 离线推理

#### 新增
- 实现外置模型校验 `ModelFiles`、`SherpaVadAdapter`（Silero VAD v5 / TEN VAD）、单线程串行推理封装 `SenseVoiceEngine`（`numThreads = 2~4`）及 FIFO 消费队列 `TranscriptionWorker`。
- 新增 `ModelScanner` 自动扫描 `models/` 下多个 VAD 与 ASR 模型目录，扩展 `SenseVoiceEngine` 支持 SenseVoice、Paraformer、**Qwen3-ASR-0.6B-int8** 与 **Fun-ASR-Nano-2512-int8** 离线模型热切换及滑动窗口 RTF 指标上报；`scripts/push-models.ps1` 新增 `-IncludeQwen3Asr`、`-IncludeFunAsrNano` 与 `-IncludeSpeaker` 一键下载推送。
- 新增免手动录声纹的自动说话人识别模块（`SpeakerAnalyzer` + `SpeakerClusterMatcher`）：支持「关闭 / 轻量模式 / 进阶模式（PyAnnote 段内多人切分）」可选，采用策略 C（按天自动编号 + 点击改名永久记住跨天识别）；支持多声纹 Embedding 模型扫描与热切换（`ERes2NetV2` 200k 中文通用版、`CAM++` 200k 中英双语进阶版及基础版），`scripts/push-models.ps1 -IncludeSpeaker` 默认推送上述两款进阶模型。

#### 修复
- 修复开会连续讲话 ≥30s 导致 Fun-ASR-Nano-2512 触发 512 KV Cache 上限第 0 步退出返回空文本及 Qwen3-ASR 上下文截断的问题：新增 `AsrAudioWindowSplitter` 并在 `SenseVoiceEngine` 内按模型安全窗口自动分段解码与边界去重拼接（Fun-ASR-Nano 15s / Qwen3-ASR 20s + `maxTotalLen=1024, maxNewTokens=256` / SenseVoice 25s），同时在 `TranscriptionWorker` 增加非静音空文本 10s 子窗自愈重试、缺失/空 WAV 判 `FAILED`、取消回滚重试次数、最终重试跳过全部声纹 JNI 与消除重复读盘。
- 修复 `SpeakerAnalyzer` 进阶模式懒加载 PyAnnote 避免空闲/短句双份常驻声纹模型、增加 200ms 边界上下文 padding 与异常释放；修复 `SpeakerClusterMatcher` 过滤 `NaN`/`Inf`/全零向量、冻结永久声纹质心防漂移及同日改名后 `Speaker N` 撞号问题。
- 统一 `ModelFiles`、`ModelScanner` 与 `SenseVoiceEngine` 对多文件模型（0 字节文件跳过、非空 tokenizer 目录校验）的解析逻辑，并由 `ModelCheckResult.resolvedAsrModelType` 自动纠偏 `SentinelService` 加载类型。

### 服务与告警

#### 新增
- 实现 `SentinelService`（`foregroundServiceType="microphone"`、`PARTIAL_WAKE_LOCK`）、`BootReceiver` 与 `HealthMonitor`（通知栏 4 指标无打扰仪表盘、麦克风抢占回调恢复、10s 看门狗、低电/低空间/积压强震动告警）。

#### 修复
- 修复 `sherpa-onnx` v1.13.0 PyAnnote `OfflineSpeakerDiarization.process()` 在音频长度 > 10s 多块聚类路径触发原生 `SIGSEGV`（上游 #4288）的根因：`SpeakerAnalyzer.runDiarization` 改为 `<= 10.0s` 单窗独立推理并通过 `SpeakerClusterMatcher` 跨窗归并相邻同说话人文本，同时在 `TranscriptionWorker` 执行 JNI 前持久化 `retryCount` 并配合 `ServiceRuntimePrefs` 原生初始化崩溃熔断降级。
- 重构 `SentinelService` 24x7 保活与生命周期：`pipelineMutex` + `NonCancellable` 严格串行化启停与热重载、`startForegroundCompat` 捕获 Android 14/15/16 `ForegroundServiceStartNotAllowedException` 推送一键恢复通知、接入 `KeepAliveWorker`（WorkManager 15 分钟巡检）、`ExitReasonTracker`（API 30+ `ApplicationExitInfo` 中文死因归因）、`BootReceiver` 覆盖更新自恢复、瞬态启动失败退避重连及 `onDestroy` 状态复位。
- 新增 `TranscriptionWorker` 3 分钟空闲自动卸载重型 ASR/声纹模型与 `onTrimMemory` 主动降级卸载（`modelsUnloadedIdle` 状态指示），大幅降低长驻内存占用规避 LMKD 查杀。
- 修复 `HealthMonitor` Watchdog 在 `!captureLoop.isRunning()` 时永久失明、主线程 `AudioRecordingCallback` 阻塞与墙钟跳变问题，改用 `elapsedRealtime()` 单调时钟与 1.5s 通知节流；`MetricsHistoryStore` 支持线程安全采集、磁盘环形持久化（`metrics-history.jsonl`）与系统可用内存监控。
- 修复 `SentinelService` `ACTION_RELOAD_CONFIG` 热切换时误将状态重置为 `STOPPED` 导致需要用户手动重新点开始，以及 `MainViewModel` 停机切模型后顶部模型标签未即时刷新的问题；新增 `isReloading` 与 `CaptureState.STARTING` 过渡状态。
- 修复 `SentinelService` 跨夜运行后 `todayCount` 仍停留在服务启动当天的问题，改用 `ACTION_DATE_CHANGED` / `TIME_CHANGED` / `TIMEZONE_CHANGED` 系统广播驱动刷新。

### 界面与配置

#### 新增
- 实现 `AppConfigStore`（`config.json` 读写与热改）与 Material 3 三栏控制台（`采集` / `时间线` / `看板`）：引入基于 Neo Kinpaku 漆黑暖金/铜绿松石与暖纸浅色双主题的 `SentinelTheme`（支持顶栏与设置页一键切换深色/浅色/跟随系统 + Edge-to-Edge 沉浸状态栏）；全量替换为 Lucide 风格矢量图标（`SentinelIcons`，零 Emoji）；重构采集页圆形脉冲主控台与滑块式 `SettingsSheet`（含 4 套一键场景预设）；支持可折叠月历热力图、时间线「缩小·时间段快选 ⇄ 放大·详细内容」缩放切换、全局搜索、`WavAudioPlayer` 原音频回放、长按区间框选打标与合并导出纯文本，以及进程内存/电量/CPU 30s 采样折线图（`MetricsHistoryStore` + `MetricsCharts`）、RTF/分类存储占用看板与安全清理旧 WAV 功能。
- 新增独立二级全屏页面「声纹库管理」（`SpeakerLibraryScreen`）、「文件管理」（`FileManagerScreen`）与内置「文本查看器」（`TextViewerScreen`），支持声纹按永久/临时筛选与搜索、完整显示说话人名称不被截断、文件按分类/排序/搜索浏览、`.jsonl` 阅读模式/原始模式切换、WAV 内置试听，以及通过系统 `ACTION_VIEW` 调用本地文本查看器打开文件。
- 新增自定义场景预设持久化（`PresetStore` / `presets.json`）与独立「场景预设管理」页（`PresetManagerScreen`），支持在设置面板将当前参数存为自定义预设、覆盖更新、编辑备注、另存副本与一键热生效。
- 将全部模型切换（ASR 语音识别 / VAD 检测 / 声纹 Embedding）统一收归至右上角「设置」面板（带模型等级徽章、精度/速度/内存指标与选型提示），看板改为「当前运行模型」只读状态卡片与设置跳转入口。
- 新增应用内「模型下载中心与实时监控」（`ModelHubScreen` + `ModelDownloadManager` + `ModelDownloadWorker` + `ResumableHttpDownloader` + `NetworkMirrorResolver`）：基于 OkHttp 4.12 + WorkManager 2.10（Android 15 合规 `dataSync` 前台服务）实现未打包散文件 HTTP `Range` 断点续传、智能网络环境测速（国内自动优先 `hf-mirror.com`、海外直连 HuggingFace，支持手动切换与自定义镜像）、磁盘空间预检、SHA-256 校验与 `_staging/` 原子安装，提供网速/ETA/当前文件/阶段状态/暂停继续取消监控面板与静默通知栏进度条，以及首次无模型一键下载推荐包引导。
- 新增应用内 GitHub Releases（`banned104/Sentinel`）更新检查、通知与一键下载安装（`AppUpdateManager` + `AppUpdateWorker` + `AppUpdateDialog`）：支持每日静默巡检、启动 24h 冷却检测、APK 断点下载、`SHA256SUMS.txt` 严格校验与 `FileProvider` 唤起安装（含未知来源权限引导与浏览器兜底）。
- 新增全应用 English / 简体中文双语模式（`AppLocaleManager` + 650 条 1:1 对齐的 `res/values/strings.xml` 与 `res/values-zh-rCN/strings.xml`），支持设置页即时无闪烁切换（`跟随系统 / English / 简体中文`）并同步前后台通知文案。

#### 修复
- 收紧 `file_paths.xml`（移除外部私有根目录 `.` 防止分享暴露含 `authToken` 的 `config.json`，仅开放 `transcripts/`、`annotations/`、`logs/`、`queue/pending/`）并在 `MainViewModel` 增加导出/外部打开白名单路径校验。
- 修复 `TextViewerScreen` 全量复制超 128KB 触发 `TransactionTooLargeException` 闪退、大文件 UTF-8 截断乱码、`SelectionContainer` 包裹 `LazyColumn` 滑动异常、搜索过滤行号错乱与主线程 `file.length()`；修复 `WavAudioPlayer` 并发锁、`prepareAsync()`、音频焦点管理与拔耳机自动暂停。
- 修复应用内深浅色主题与系统主题不一致时的配色错位（`SentinelTheme` 新增 `LocalIsDarkTheme` 全局透传、补齐 `values-night/themes.xml` 消除深色冷启动白屏闪烁、`MetricsCharts` 接入 `drawWithCache` 降低重绘开销）。
- 修复 `MainViewModel` 主线程磁盘 IO、搜索缺防抖、跨零点多选丢失上下文、标签组导出缺失与无效模型保存，新增通知权限与国产 ROM 后台受限一键体检引导卡片、永久拒绝权限弹窗引导及文件管理器安全删除（禁止删除活跃数据库）。

#### 修复
- 修复时间线（详细列表与缩小对话块模式）改为倒序展示（最新在最上，合并导出与打标保持正序阅读），并修复跨日 00:00 后日历与下方内容容器未同步自动切到新一天的问题（`MainViewModel.syncTodayIfNeeded` + `ACTION_DATE_CHANGED` 监听 + 切日自动归顶）。
- 修复 `CapturePreset.applyTo` 应用内置预设时意外把 `speakerMode` 重置为 `"off"` 并将阈值降到 `0.48f` 的问题，统一设置面板硬切上限滑块范围至 15–30 秒并补充模型安全窗口提示。
