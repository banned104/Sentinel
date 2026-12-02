# Android 本地自动录音与离线转写 MVP（Phase 1）

任务 ID：`20261201-mvp-local-capture`
当前状态：[Progress.md](Progress.md)
本文定义范围和计划；当前实施与验证结果只在状态入口维护。

## 目标、范围与完成条件

- **目标**：构建纯原生 Kotlin + Jetpack Compose 的 Android 应用（`Sentinel`），在手机端常驻低功耗 VAD 监听，自动触发 15–30s 智能切片录音，采用 Disk-First 磁盘队列与端侧 `SenseVoice-Small (int8)` 串行离线转写，全程先本地落盘保存（`transcripts/YYYY-MM-DD.jsonl`），并提供防断电/防杀进程恢复与异常自检告警。
- **范围边界**：
  - **包含**：本机 Android 工具链配置（安装至 `D:\Allsoftware\`）、Android 工程脚手架、`sherpa-onnx` 预编译 AAR 集成（仅 `arm64-v8a`）、外置模型校验与加载、`config.json` 配置热加载、1.5s 预录 + 15–30s 三态切分状态机及纯 JVM 单元测试、边采边写 `.pcm.tmp` 与 Room 状态机、单线程 SenseVoice 离线推理、前台保活服务与健康看门狗告警、极简 Compose 单页控制台与本地导出。
  - **不包含**：内网上传与 `WorkManager` 同步（归属 Phase 2：[20261201-intranet-sync-extension](../20261201-intranet-sync-extension/Plan.md)）、端侧说话人分离（Diarization）、实时流式逐字上屏、云端/外部 API 转写。
- **任务完成条件**：满足 `AC-01` 至 `AC-07`；在断网模式下锁屏放兜里录制 2 分钟播客，自动产出 4–8 段带时间戳与标点的 `.jsonl` 记录，强杀进程重启后无数据丢失。
- **已确认范围及来源**：2026-12-01 用户架构规格书与需求说明（本地优先、先离线闭环、工具链安装到 `D:\Allsoftware\`）。
- **仍需决定的问题**：
  1. 最终包名（暂定 `com.sentinel.recorder`）与应用显示名。
  2. Phase 1 保留原始音频的默认格式：WAV（实现零依赖、最稳）还是后续增加 Opus 压缩。
  3. 实际测试备用机的 Android 版本与厂商 ROM（用于针对性确认后台保活设置指引）。

## 事实基线

- **相关现有入口与规则**：[AGENTS.md](../../AGENTS.md)、[git-small-project-workflow](../../.agents/skills/git-small-project-workflow/SKILL.md)。
- **建立计划时的代码基线**：2026-12-01 空白初始化仓库（`main` 分支）。
- **已核实事实（2026-12-01）**：
  - 本机已安装 `git 2.55.0`，但默认 PATH 中无 `java`，`ANDROID_HOME` / `ANDROID_SDK_ROOT` 均未配置；用户要求后续安装 Android 工具链时统一放入 `D:\Allsoftware\`。
  - 同级参考仓库 `sherpa-onnx`（Apache-2.0）已验证支持：
    - 预编译 Android AAR 直接下载集成（例如 `v1.13.0`），无需本地 NDK 编译。
    - `Vad(assetManager = null, config)` 与 `OfflineRecognizer` 原生支持从外部文件系统加载模型（`newFromFile`），同时支持 `SileroVadModelConfig`（`windowSize=512`）和 `TenVadModelConfig`（`windowSize=256`），并提供逐帧 `compute(samples: FloatArray): Float` 接口。
  - 同级参考仓库 `Scrib`（GPLv3，仅作思路参考，不复制代码）验证了 `compileSdk 35` / `minSdk 26` / `arm64-v8a` + Jetpack Compose + `scripts/download-sherpa-onnx.sh` + ADB 真机测试脚本的工程可行性。
- **待验证假设**：
  - `SenseVoice-Small (int8)` 在目标测试机上 `numThreads = 2~4` 时的实际 RTF（目标 `< 0.1`）与峰值内存（目标 `<= 500MB`）。
  - Android 14+ 锁屏后台 `ForegroundService(microphone)` + `PARTIAL_WAKE_LOCK` 在目标厂商 ROM 下的连续保活表现。

## 设计与关键取舍

- **实际入口、输入输出与数据流**：
  - 入口：`MainActivity`（Compose 控制台）与 `BootReceiver`（开机自启）启动 `SentinelService`（`ForegroundService`）。
  - 音频流：`AudioRecord`（16kHz / 16-bit / Mono PCM，高优先级 `HandlerThread` `THREAD_PRIORITY_URGENT_AUDIO`） -> 1.5s `PreRollRingBuffer` -> `VadSegmenter` 状态机 -> 边采边追加写入 `queue/recording/current.pcm.tmp`（每秒 `flush`） -> 封包原子重命名为 `queue/pending/<chunk_id>.wav` 并在 Room 写入 `RECORDED`。
  - 推理流：单线程 `Executors.newSingleThreadExecutor()` Worker 按 FIFO 拉取 `RECORDED` -> `SenseVoiceEngine` 转写 -> `TranscriptWriter` 追加写入 `transcripts/YYYY-MM-DD.jsonl`（含 `fsync`） -> Room 更新为 `TRANSCRIBED`（Phase 1 终态；`sync_status = "LOCAL_ONLY"` / `"PENDING"` 预留给 Phase 2）。
- **模块职责与包结构**（目标 `app/src/main/java/com/sentinel/recorder/`）：
  - `config/AppConfig.kt`：统一读写 `config.json`（VAD 模型类型/阈值、静音时长、15/30s 窗口、重叠时长、线程数、保留音频开关、预留内网配置字段）。
  - `audio/PreRollRingBuffer.kt` & `audio/VadSegmenter.kt`：纯 Kotlin，零 Android 依赖；通过 `VadFrameDetector` 接口注入 VAD 概率判定，便于纯 JVM 单测。
  - `audio/AudioCaptureLoop.kt`：`AudioRecord` 采集循环、帧投递、`.pcm.tmp` 顺序写盘与原子封包。
  - `asr/SenseVoiceEngine.kt`：`sherpa-onnx` 单例封装（外置模型路径校验、单线程串行推理、`numThreads = 2~4`）。
  - `storage/ChunkEntity.kt`、`ChunkDao.kt`、`AppDatabase.kt`、`TranscriptWriter.kt`：Room 状态机、启动孤儿 `.pcm.tmp` 恢复补 WAV 头、JSONL 追加写（`fsync`）。
  - `service/SentinelService.kt` & `service/HealthMonitor.kt`：前台服务、WakeLock、常驻通知栏 4 指标仪表盘、`AudioRecordingCallback` 麦克风抢占检测与重建、10s 音频流假死看门狗、低电（<15%）/低空间（<1GB）/积压（>20 条）强震动告警。
  - `ui/MainScreen.kt`：启停大按钮、状态指示灯、模型就绪检查、最新 20 条转写流水、按天查看与本地导出 `.jsonl`、配置参数页。
- **关键取舍**：
  - **纯原生 Kotlin + Compose vs 跨平台（Flutter/RN）**：选纯原生，避免后台保活、`AudioRecord` 线程调度与 ONNX JNI 绑定踩坑。
  - **外置模型 vs 打包进 APK**：选外置 `Android/data/<pkg>/files/models/` + `adb push`，大幅缩短调试编译安装时间。
  - **Silero VAD v5 首选 + TEN VAD 预留**：二者均由 `sherpa-onnx` 原生支持，通过 `config.json` 切换，无需改代码。
  - **Phase 1 保留原始 WAV 切片**：便于本地复听核对与 Phase 2 回传后端做说话人分离；空间清理策略在 Phase 2 结合 `SYNCED` 状态联动（Phase 1 仅做低空间预警与手动清理）。
- **最小完整调用链**：`AudioRecord` -> `VadSegmenter` -> `.pcm.tmp` / `pending/*.wav` + Room `RECORDED` -> `SenseVoiceEngine` -> `YYYY-MM-DD.jsonl` + Room `TRANSCRIBED` -> 通知栏 & UI 刷新。

## 工作包与验收

| 工作包 | 交付物和依赖 | 验收编号 |
| --- | --- | --- |
| P0 工具链与工程脚手架 | 在 `D:\Allsoftware\` 安装 JDK 17 与 Android SDK（commandline-tools / platform-tools / build-tools / platforms-35）；创建 Gradle + Kotlin + Compose + Room 工程、`scripts/download-sherpa-onnx.ps1`（拉取预编译 AAR，`arm64-v8a`）、`local.properties`（不提交） | AC-01 |
| P1 配置与纯 Kotlin 切分状态机 | `AppConfig`（`config.json` 读写与默认值）、`PreRollRingBuffer`、`VadSegmenter`、`VadFrameDetector` 接口及完整 JVM JUnit 单元测试 | AC-02 |
| P2 磁盘队列与崩溃恢复层 | Room `ChunkEntity` / `ChunkDao`、`AudioCaptureLoop`（边采边写 `.pcm.tmp` 每秒 `flush` + 原子重命名）、启动孤儿 `.pcm.tmp` 扫描补 WAV 头、`TranscriptWriter`（JSONL 追加 + `fsync`） | AC-03 |
| P3 `sherpa-onnx` VAD 与离线 ASR 引擎 | 外部模型目录校验、`SherpaVadAdapter`（支持 Silero v5 / TEN VAD）、`SenseVoiceEngine`（单线程串行推理、`numThreads=2~4`）及离线音频集成测试 | AC-04 |
| P4 前台保活服务与自检告警 | `SentinelService`（`foregroundServiceType="microphone"`、`PARTIAL_WAKE_LOCK`、通知栏 4 指标仪表盘）、`BootReceiver`、电池优化引导、`HealthMonitor`（麦克风抢占回调恢复、10s 看门狗、低电/低空间/积压告警） | AC-05 |
| P5 极简单页控制台与本地导出 | `MainScreen`（启停、状态灯、模型检测、最新 20 条转写流水、队列统计、按天查看/导出 `.jsonl`、配置热改） | AC-06 |
| P6 离线闭环真机验收 | `adb push` 模型至测试机，执行断网锁屏 2 分钟播客实测 + 强杀重启零丢失验证 + RTF/内存/日志证据归档 | AC-07 |

| 编号 | 完成条件 | 验证方法 |
| --- | --- | --- |
| AC-01 | 工具链位于 `D:\Allsoftware\`，拉取 `sherpa-onnx` AAR 后 `./gradlew assembleDebug` 零报错产出仅含 `arm64-v8a` 的 APK | 本地执行 `./gradlew :app:assembleDebug` 并检查 APK 内 `lib/` 目录 |
| AC-02 | `VadSegmenter` 单元测试全部通过：1.5s 预录不吞字、15–30s 静音软切、30s 强制硬切含 0.5s 重叠、不足 15s 静音 3–5s 短句收尾；修改 `config.json` 阈值立即生效 | `./gradlew :app:testDebugUnitTest` |
| AC-03 | 模拟写入未封包 `.pcm.tmp` 后重启恢复流程，自动补齐有效 WAV 头并入队 `RECORDED`；转写落盘后 `.jsonl` 每行含 `chunk_id/start_ts/end_ts/text/audio_file/sync_status` 且经 `fsync` | 单元/仪器测试验证孤儿恢复与 JSONL 格式解析 |
| AC-04 | 从外部模型目录成功初始化 Silero VAD 与 SenseVoice-Small (int8)，单线程串行转写测试音频，输出带中文标点与 ITN 文本，无并发推理 OOM | 测试机/模拟器运行音频转写验证并检查 logcat 线程名与耗时 |
| AC-05 | 通知栏实时显示 4 项指标且出字无声音震动打扰；模拟来电/麦克风被占触发告警并在释放后自动重建 `AudioRecord`；模拟无帧输入 >10s 触发看门狗重启；低电/低空间/积压阈值触发高优先级告警 | 真机/模拟回调与状态注入测试 |
| AC-06 | 单页 UI 可启停服务、显示模型缺失引导、实时刷新最新 20 条记录、导出当日 `.jsonl` 并在线修改 `config.json` 参数 | 真机 UI 交互与导出文件核查 |
| AC-07 | 断网模式下放 2 分钟播客、锁屏放兜里，自动切出 4–8 段并准确写入 `.jsonl`；中途 `adb shell am force-stop` 强杀重启后孤儿音频恢复且无丢失 | 真机离线实测并记录日志与输出样本 |

## 验证与交付边界

- **必须执行的验证**：P1–P5 对应 JVM 单元测试与 `./gradlew :app:assembleDebug`；P6 为 D 级设备/运行链验收，需真机实测并分别记录实现、构建、测试与真机结果。
- **已批准的验证范围及必要环境**：当前仅授权完成工程初始化与开发计划编制；**工具链安装（`D:\Allsoftware\`）、产品代码实施、APK 构建及真机安装/测试均需在用户确认计划后分阶段执行**。
- **交付物及正式文档更新入口**：各阶段完成后同步更新 [README.md](../../README.md)、[AGENTS.md](../../AGENTS.md)（补充构建命令与版本来源）及 [CHANGELOG.md](../../CHANGELOG.md)。
