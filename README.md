# Android_Record (Sentinel)

纯原生 Kotlin + Jetpack Compose 开发的 Android 现场语音自动采集与离线转写应用（包名 `com.sentinel.recorder`）。

## 核心能力（Phase 1 MVP）

- **15–30s 智能切片（`VadSegmenter`）**：1.5s 前置环形缓冲防吞字；15–30s 遇 1.0s 静音软切；30s 强切并保留 0.5s 重叠防跨段丢字；短句静音 4.0s 自动收尾。
- **磁盘优先与防丢失（`PcmDiskWriter` / `OrphanRecovery` / `TranscriptWriter`）**：边采边写 `queue/recording/*.pcm.tmp`（每秒 `flush`），封包原子重命名为 `queue/pending/*.wav` 并入 Room 状态机；异常断电/强杀重启后自动扫描恢复孤儿 `.pcm.tmp`；转写结果按天追加写入 `transcripts/YYYY-MM-DD.jsonl`（带 `fsync`）。
- **端侧离线推理（`sherpa-onnx` AAR）**：外置加载 Silero VAD v5（或 TEN VAD）与 SenseVoice-Small (int8)，单线程串行执行离线转写（`numThreads = 2~4`），仅打包 `arm64-v8a`。
- **后台保活与异常自检（`SentinelService` / `HealthMonitor`）**：`ForegroundService(microphone)` + `PARTIAL_WAKE_LOCK` + 开机自启；常驻通知栏 4 指标无打扰仪表盘；麦克风抢占回调自动恢复、10s 音频流假死看门狗及低电/低空间/积压强震动告警。
- **极简 Compose 单页控制台（`MainScreen`）**：启停控制、状态灯、模型缺失检查、最新 20 条转写流水、`config.json` 热改与 `.jsonl` 本地分享导出。

## 本地构建与测试

1. 首次配置工具链（默认安装至 `D:\AllSoftwares\`）并下载预编译 `sherpa-onnx` AAR：
   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts/setup-toolchain.ps1
   powershell -ExecutionPolicy Bypass -File scripts/download-sherpa-onnx.ps1
   ```
2. 运行单元测试与构建 Debug APK：
   ```powershell
   powershell -ExecutionPolicy Bypass -File scripts/build.ps1 :app:testDebugUnitTest :app:assembleDebug
   ```
   产物路径：`app/build/outputs/apk/debug/app-debug.apk`（仅含 `arm64-v8a`）。

## 外置模型目录结构（`adb push`）

模型不打进 APK，请推送至设备外部私有目录 `Android/data/com.sentinel.recorder.debug/files/models/`（Release 版去掉 `.debug`）：

```text
models/
├── silero_vad.onnx               # 或 ten-vad.onnx（在 config.json 中切换 vadModelType）
└── sense-voice/
    ├── model.int8.onnx           # SenseVoice-Small int8 量化模型
    └── tokens.txt
```

## 文档与计划入口

- 工程与协作规范：[AGENTS.md](AGENTS.md)
- 变更记录：[CHANGELOG.md](CHANGELOG.md)
- Phase 1 计划（本地离线 MVP）：[_scratch/20261201-mvp-local-capture/Plan.md](_scratch/20261201-mvp-local-capture/Plan.md)（状态：[_scratch/20261201-mvp-local-capture/Progress.md](_scratch/20261201-mvp-local-capture/Progress.md)）
- Phase 2 预案（内网同步扩展）：[_scratch/20261201-intranet-sync-extension/Plan.md](_scratch/20261201-intranet-sync-extension/Plan.md)（状态：[_scratch/20261201-intranet-sync-extension/Progress.md](_scratch/20261201-intranet-sync-extension/Progress.md)）
