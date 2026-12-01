# Android_Record (Sentinel)

纯原生 Kotlin + Jetpack Compose 开发的 Android 现场语音自动采集与离线转写应用。

## 核心目标

- **日常/会议/出差现场自动采集**：后台常驻低功耗 VAD 监听，自动捕获容易忽略的口头信息、会议内容与客户沟通记录。
- **全本地优先（Local-First / Disk-First）**：音频边采边落盘，端侧使用 `sherpa-onnx` 运行 Silero VAD v5（或 TEN VAD）+ SenseVoice-Small (int8) 离线转写，结果按天追加写入本地 `transcripts/YYYY-MM-DD.jsonl`（带 `fsync`）。
- **容灾与自检**：支持断电/杀进程孤儿音频恢复、麦克风被抢占检测与恢复、音频流假死看门狗及低电/低空间/积压告警。
- **分阶段演进**：Phase 1 完成纯离线采集与转写闭环；Phase 2 在本地稳定后按需接入内网同步与后端归档。

## 项目状态

当前处于**工程初始化与规划阶段**，尚未生成 Android 应用代码。详见：

- 工程与协作规范：[AGENTS.md](AGENTS.md)
- Phase 1 计划（本地离线 MVP）：[_scratch/20261201-mvp-local-capture/Plan.md](_scratch/20261201-mvp-local-capture/Plan.md)（状态：[_scratch/20261201-mvp-local-capture/Progress.md](_scratch/20261201-mvp-local-capture/Progress.md)）
- Phase 2 预案（内网同步扩展）：[_scratch/20261201-intranet-sync-extension/Plan.md](_scratch/20261201-intranet-sync-extension/Plan.md)（状态：[_scratch/20261201-intranet-sync-extension/Progress.md](_scratch/20261201-intranet-sync-extension/Progress.md)）
