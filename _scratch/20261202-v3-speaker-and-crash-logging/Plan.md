# Sentinel V3：本地崩溃/运行日志系统与免录入自动说话人识别

任务 ID：`20261202-v3-speaker-and-crash-logging`
当前状态：[Progress.md](Progress.md)

## 目标与范围

1. **本地崩溃与运行日志系统**：
   - 全局 `UncaughtExceptionHandler` 同步 `fsync` 写入 `logs/crash-YYYY-MM-DD.log`（含堆栈、机型/系统、App 版本、激活模型、PSS 内存）。
   - 按天轮转运行日志 `SentinelLogger`（`logs/app-YYYY-MM-DD.log`，单文件 2MB 上限、保留 7 天），在看板文件明细可一键分享，并提供电脑端 `scripts/pull-logs.ps1` 一键拉取。
2. **免手动录声纹的自动 `Speaker 1 / Speaker 2` 识别（策略 C + 双模式可选）**：
   - **策略 C 声纹库（Room `version 3`，显式无损 `MIGRATION_2_3`）**：默认按当天自动编号 `Speaker 1 / 2 / 3...`（每天自动清理未命名的临时路人声纹）；用户点击任意 Speaker 气泡**手动改名**（如“我”、“张总”）后自动升级为**永久声纹**，跨天、下周见面直接认出名字。
   - **双模式可选（设置页带清晰中文说明）**：
     - `off`：关闭（零额外开销）
     - `lightweight`（轻量模式，仅需 `models/speaker/embedding.onnx` ~38MB）：整段提声纹（~30ms），标主说话人，最省电。
     - `diarization`（进阶模式，需 `embedding.onnx` + `segmentation.onnx` ~1.5–5.7MB）：先用 PyAnnote 做段内多人切分，再分别转写与匹配说话人，支持 15–30s 切片内多人插话分段标出。

## 工作包与验收

| 工作包 | 交付物 | 验收编号 |
| --- | --- | --- |
| V3-P1 崩溃与轮转日志 | `SentinelLogger`、`CrashHandler`、`StorageCategory.LOGS`、`scripts/pull-logs.ps1` + 单元测试 | AC-301 |
| V3-P2 声纹库与策略 C 聚类 | Room `MIGRATION_2_3`、`SpeakerEntity`、`SpeakerDao`、`ChunkEntity` 扩展、`SpeakerClusterMatcher` + 单元测试 | AC-302 |
| V3-P3 `sherpa-onnx` 说话人引擎接入 | `SpeakerModelFiles`、`SpeakerAnalyzer`（轻量 + 进阶双模式）、`SenseVoiceEngine.transcribeSamples`、`TranscriptionWorker` / `SentinelService` 集成 | AC-303 |
| V3-P4 设置说明、改名交互与脚本/文档 | `SettingsSheet` 说话人模式卡片与说明、采集/时间线 Speaker 气泡点击改名、看板日志与声纹库管理、`push-models.ps1 -IncludeSpeaker`、`docs/USER_GUIDE.md` 同步 | AC-304 |
