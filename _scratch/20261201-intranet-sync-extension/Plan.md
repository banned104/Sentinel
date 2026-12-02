# 内网同步与后端扩展预案（Phase 2）

任务 ID：`20261201-intranet-sync-extension`
当前状态：[Progress.md](Progress.md)
本文定义 Phase 1 离线闭环跑稳后的内网同步与归档扩展计划；当前实施与验证结果只在状态入口维护。

## 目标、范围与完成条件

- **目标**：在 Phase 1 本地采集与离线转写稳定运行的基础上，增加 `WorkManager` + `OkHttp` 断网续传同步能力，将本地已转写切片（JSONL 文本元数据 + 可选压缩音频）可靠回传至公司内网 Server（`raw/meetings/`），并实现基于 `SYNCED` 状态的本地音频自动清理与后端离线说话人分离对接预留。
- **范围边界**：
  - **包含**：`ChunkUploadWorker`（`WorkManager` 周期/触发式同步 + 指数退避重试）、HTTP 200 ACK 后状态流转 `TRANSCRIBED -> SYNCED`、`.jsonl` 对应记录状态或独立同步回执维护、手动触发同步按钮、基于保留天数/磁盘空间的已同步音频自动清理（文本永久保留）、音频可选压缩（Opus/WAV 开关）。
  - **不包含**：公网云服务托管、内网服务端本身的完整开发（本计划仅定义 Android 客户端契约与联调验证，服务端接口需在开工前对齐）。
- **任务完成条件**：满足 `AC-201` 至 `AC-204`；断网积压多条记录后连回内网/VPN 自动补传成功且幂等不重复，清理策略仅删除已 `SYNCED` 音频而完整保留本地文本。
- **前置依赖**：Phase 1（[20261201-mvp-local-capture](../_done_20261201-mvp-local-capture/Plan.md)）已完成并归档。
- **仍需决定的问题**（Phase 2 开工前确认）：
  1. 内网 Server 的具体上传接口契约（URL、鉴权方式 Token/mTLS、multipart 格式、幂等 `chunk_id` 去重规则）。
  2. 是否需要客户端在上传前将 WAV 转为 Opus 以节省出差/VPN 带宽。
  3. 已 `SYNCED` 音频的默认本地保留天数（如 7 天或 14 天）与剩余空间触发阈值。

## 事实基线

- **相关现有入口与规则**：[AGENTS.md](../../AGENTS.md)、Phase 1 计划 [Plan.md](../_done_20261201-mvp-local-capture/Plan.md)。
- **建立计划时的代码基线**：2026-12-01 空白初始化仓库；Phase 1 会在 `AppConfig` 中预留 `serverUrl` / `authToken` / `keepAudio` 字段，在 `ChunkEntity` 与 `.jsonl` 中预留 `sync_status` 字段，以降低 Phase 2 迁移成本。

## 设计与关键取舍

- **状态流转**：`RECORDED` -> `TRANSCRIBED` -> `UPLOADING` -> `SYNCED`（失败则递增 `retryCount` 并回退为 `TRANSCRIBED`，由 `WorkManager` 指数退避重试）。
- **幂等与防丢**：每个切片携带全局唯一 `chunk_id`（UUID / 时间戳组合），客户端仅在收到内网 Server 明确 HTTP 200 ACK 后更新为 `SYNCED`；服务端按 `chunk_id` 幂等去重，避免弱网超时重传造成重复入库。
- **存储保留策略**：文本（`transcripts/YYYY-MM-DD.jsonl`）永久保留；仅对状态为 `SYNCED` 的原始音频执行按天或按空间上限的 FIFO 清理，未同步音频绝不自动删除。
- **后端说话人分离预留**：当 `config.json` 开启音频随文本回传时，音频随 `chunk_id` 上传至公司内网/RTX 5090 服务器做离线 Diarization 与会议纪要汇总，手机端不承担高内存开销。

## 工作包与验收

| 工作包 | 交付物和依赖 | 验收编号 |
| --- | --- | --- |
| P2-1 内网接口契约与配置对接 | 对齐 `raw/meetings/` API 契约；启用 `config.json` 内网字段与认证头校验 | AC-201 |
| P2-2 `ChunkUploadWorker` 断网续传 | 基于 `WorkManager` + `OkHttp` 实现离线积压队列上传、指数退避、HTTP 200 ACK 状态流转与 UI 手动同步入口 | AC-202 |
| P2-3 本地音频保留与清理策略 | 实现仅清理已 `SYNCED` 音频的定时/阈值清理器，确保 `.jsonl` 文本永久保留 | AC-203 |
| P2-4 弱网/断网补传集成验收 | 在无网积压 -> 恢复内网/VPN -> 重复触发场景下验证幂等上传与清理行为 | AC-204 |

| 编号 | 完成条件 | 验证方法 |
| --- | --- | --- |
| AC-201 | `config.json` 配置 `serverUrl` / `token` 后可校验连接并正确构造 multipart 请求，缺少配置时静默保持纯本地模式不报错 | 单元测试（MockWebServer） |
| AC-202 | 模拟断网/500 错误时任务指数退避不丢数据；恢复 200 ACK 后 Room 状态更新为 `SYNCED` 且通知栏待同步计数归零 | MockWebServer 集成测试 + UI 状态核查 |
| AC-203 | 触发清理后仅删除超过保留期且已 `SYNCED` 的音频文件；未同步音频与所有 `.jsonl` 文本保持完好 | 单元测试与文件目录检查 |
| AC-204 | 真机连入内网测试端，断网录制多段后恢复联网自动补传，服务端收到完整且无重复的记录 | 内网联调实测记录 |

## 验证与交付边界

- **执行时机**：本计划处于**规划挂起状态**，严格遵守“先跑通离线核心闭环，再接网络同步”原则，须在 Phase 1 验收通过并明确内网服务端接口后再获批启动。
- **交付物及正式文档更新入口**：实施完成后同步更新 [README.md](../../README.md) 与 [CHANGELOG.md](../../CHANGELOG.md)（`内网同步` 主题）。
