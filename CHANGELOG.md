# Changelog

本文件面向开发维护者，记录相对上一正式版本的累计行为与维护变化。

## 开发中

### 工程与构建

#### 新增
- 初始化 `Android_Record` Git 仓库，接入 `git-small-project-workflow` 工作流与项目级 `AGENTS.md` 约束。
- 建立纯原生 Kotlin + Jetpack Compose + Room + `sherpa-onnx` 预编译 AAR（仅 `arm64-v8a`）的 Android Gradle 工程脚手架，并提供 `scripts/setup-toolchain.ps1`、`scripts/download-sherpa-onnx.ps1` 与 `scripts/build.ps1`。
- 新增真机协作脚本集（`scripts/_device-common.ps1`、`deploy-phone.ps1`、`scrcpy.ps1`、`push-models.ps1`、`pull-transcripts.ps1`、`watch-logs.ps1`），支持一键覆盖更新 App、同源 ADB 启动 `scrcpy` 投屏、增量推模型、拉取 `.jsonl` 转写与实时日志过滤，并在 `.gitignore` 忽略 `_local_pulls/`。

### 采集与切分

#### 新增
- 实现纯 Kotlin `PreRollRingBuffer` 与 `VadSegmenter`（`app/src/main/java/com/sentinel/recorder/audio/`），支持 1.5s 预录、15–30s 静音软切、30s 硬切 0.5s 重叠与短句超时收尾，并补充 JVM 单元测试。
- 实现 `AudioCaptureLoop`（高优先级音频线程 16kHz Mono PCM16 采集与静音假死检测）。

### 存储与容灾

#### 新增
- 实现 Room `ChunkEntity` / `ChunkDao` / `AppDatabase` 状态机、`PcmDiskWriter`（边采边写 `.pcm.tmp` 每秒 `flush` + 原子封包 WAV）、`OrphanRecovery`（启动恢复孤儿 `.pcm.tmp`）与 `TranscriptWriter`（按天 `YYYY-MM-DD.jsonl` 追加 + `fsync`）。

### 离线推理

#### 新增
- 实现外置模型校验 `ModelFiles`、`SherpaVadAdapter`（Silero VAD v5 / TEN VAD）、单线程串行推理封装 `SenseVoiceEngine`（`numThreads = 2~4`）及 FIFO 消费队列 `TranscriptionWorker`。

### 服务与告警

#### 新增
- 实现 `SentinelService`（`foregroundServiceType="microphone"`、`PARTIAL_WAKE_LOCK`）、`BootReceiver` 与 `HealthMonitor`（通知栏 4 指标无打扰仪表盘、麦克风抢占回调恢复、10s 看门狗、低电/低空间/积压强震动告警）。

### 界面与配置

#### 新增
- 实现 `AppConfigStore`（`config.json` 读写与热改）与极简 Material 3 单页控制台 `MainScreen` / `MainViewModel` / `MainActivity`（启停、状态灯、模型缺失指引、最新 20 条转写流水与 `.jsonl` 本地导出）。
