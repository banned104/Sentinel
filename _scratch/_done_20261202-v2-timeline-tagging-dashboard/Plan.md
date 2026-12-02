# Sentinel V2：三栏导航、时间线月历、框选打标与资源/模型看板开发计划

任务 ID：`20261202-v2-timeline-tagging-dashboard`
当前状态：[Progress.md](Progress.md)
本文定义范围和计划；当前实施与验证结果只在状态入口维护。

## 目标、范围与完成条件

- **目标**：在 Phase 1 本地自动录音与离线转写闭环已真机跑通的基础上，升级 App 交互与数据管理能力，解决“仅显示最新 20 条无法回溯历史、缺少会议/客户场景标记、看不清当前模型与存储/资源占用”四大痛点，形成完整好用的个人/出差/会议本地信息采集终端。
- **范围边界**：
  - **包含**：
    1. **三栏底部导航架构**：`采集` / `时间线` / `看板`。
    2. **时间线与月历热力图（`时间线` Tab）**：默认展示当天；顶部可展开/折叠月历热力图（类 GitHub 贡献格，按日记录条数深浅着色）；下方按小时分组展示全天转写列表 + 关键词搜索；点击单条可展开详情并回放对应本地 WAV 原音频。
    3. **手动框选区间打标（替代“会议模式”）**：在时间线支持长按进入多选/起止区间框选模式，对连续或离散的转写片段打上场景标签（预设 `会议` / `客户沟通` / `灵感备忘` + 自定义标题如“XX客户拜访”）；独立 Room 表 + `annotations/YYYY-MM-DD.jsonl` 持久化（不修改原始逐段 `transcripts/*.jsonl`），支持按标签筛选与合并导出整段文本。
    4. **存储与资源占用看板（`看板` Tab）**：实时展示 App 进程内存（PSS/RSS）、电量与充电状态、ASR 平均 RTF 推理耗时、机身剩余空间；展示本 App 存储分类占用（模型 / 原始 WAV / 转写 JSONL / 数据库）与文件明细列表；提供安全清理（一键清理 N 天前的原始 WAV，绝不删除 `.jsonl` 文本）。
    5. **模型状态展示与热切换**：`采集` 页常驻显示当前加载的 VAD + ASR 模型标识；`看板` 页自动扫描手机 `models/` 目录，列出已推送的 VAD（Silero v5 / TEN）与多套 ASR 模型目录（支持 SenseVoice 系列与 Paraformer），切换后写回 `config.json` 并通过 `ACTION_RELOAD_CONFIG` 平滑重启引擎生效（仍由电脑脚本推送模型，App 内不做大文件下载）。
  - **不包含**：内网上传同步（归属 Phase 2：[20261201-intranet-sync-extension](../20261201-intranet-sync-extension/Plan.md)）、App 内联网下载大模型、端侧说话人分离（Diarization）、独立“实时会议录音模式”。
- **任务完成条件**：满足 `AC-101` 至 `AC-106`；全部新增 JVM 单元测试与 Room 迁移测试通过，`:app:assembleDebug` 成功，且不破坏 Phase 1 既有后台采集与崩溃恢复行为。
- **已确认范围及来源**：2026-12-02 用户 `/grill-me` 逐项确认的 5 项设计决策。
- **仍需决定的问题**：无阻塞性未决项（细节默认值如热力图色阶阈值、预设标签文案可在实施后按实测微调）。

## 事实基线

- **相关现有入口与规则**：[AGENTS.md](../../AGENTS.md)、[git-small-project-workflow](../../.agents/skills/git-small-project-workflow/SKILL.md)。
- **建立计划时的代码基线**：分支 `feat/phase1-mvp-local-capture`，Commit `07908db`（Phase 1 P0–P5 离线闭环已在真机 `3260fbe` 跑通）。
- **已核实事实（2026-12-02）**：
  - 当前 `AppDatabase` 为 `version = 1`（仅含 `chunks` 表），`ChunkDao` 目前仅提供 `observeLatestTranscribed(limit = 20)`，尚未提供按日期范围查询、按天聚合统计、全文 LIKE 搜索与标注表。
  - 当前 `AppConfig` 已有 `vadModelType`（`"silero"` / `"ten"`），但尚无 `asrModelDir` 与 `asrModelType` 字段；`ModelFiles` 目前硬编码检查 `sense-voice/model.int8.onnx`。
  - 当前 `SentinelService` 已支持 `ACTION_RELOAD_CONFIG`，但 `SentinelStatus` 尚未携带当前激活的模型名称与最近/平均 RTF 统计。
  - `MainScreen` 目前为单页结构，无底部导航与音频播放能力。

## 设计与关键取舍

### 1. 数据模型与 Room 数据库升级（`version 1 -> 2`）
- **保留原始不可变事实**：`chunks` 表与 `transcripts/YYYY-MM-DD.jsonl` 保持 append-only，不因打标重写历史转写文件。
- **新增标注表**：
  - `TagGroupEntity`（表 `tag_groups`）：`id: String`（PK）、`category: String`（`会议` / `客户沟通` / `灵感备忘` / `自定义`）、`title: String`、`note: String`、`startTs: Long`、`endTs: Long`、`createdAt: Long`。
  - `TagGroupChunkCrossRef`（表 `tag_group_chunks`）：`groupId: String`、`chunkId: String`（联合主键 + 索引），支持连续区间或离散多选关联任意多个 `ChunkEntity`。
  - **磁盘双写**：每次新建/更新/删除标注同步追加写入 `annotations/YYYY-MM-DD.jsonl`（含 `fsync`），保证卸载重装或导出归档时标注不丢失。
- **Room 迁移**：编写显式 `MIGRATION_1_2`（创建 `tag_groups`、`tag_group_chunks` 表及索引），严禁 `fallbackToDestructiveMigration()`，保护用户手机上已有的 Phase 1 转写数据！

### 2. 扩展查询与时间线月历（`ChunkDao` + `TagDao`）
- `ChunkDao` 新增：
  - `observeByTimeRange(startMs: Long, endMs: Long): Flow<List<ChunkEntity>>`（按天浏览）
  - `searchByKeyword(query: String, limit: Int = 200): Flow<List<ChunkEntity>>`（关键词全文检索）
  - `observeDailyCounts(monthStartMs: Long, monthEndMs: Long): Flow<List<DailyCountRow>>`（驱动月历 GitHub 热力图色阶：0 / 1-5 / 6-20 / 21-50 / 50+）
  - `getAudioPathsOlderThan(cutoffMs: Long): List<String>` 与 `clearAudioPath(id: String)`（配合安全清理 WAV，保留文本）
- **原音频回放**：封装轻量 `WavAudioPlayer`（基于 Android `MediaPlayer`），单实例互斥播放（点新条自动停旧条），支持播放/暂停/进度条，若对应 WAV 已被清理则显示“音频已清理（仅保留文本）”。

### 3. 多模型扫描与热切换（`ModelScanner` + `AppConfig` + `SenseVoiceEngine`）
- `AppConfig` 新增字段（带默认值，向后兼容旧 `config.json`）：
  - `asrModelDir: String = "sense-voice"`（相对 `models/` 的子目录名）
  - `asrModelType: String = "sense_voice"`（`"sense_voice"` / `"paraformer"`，可由目录内文件特征自动识别）
- `ModelScanner` 扫描 `<externalFilesDir>/models/`：
  - VAD：发现 `silero_vad.onnx`、`ten-vad.onnx`，附带文件大小。
  - ASR：扫描一级子目录，凡包含 `tokens.txt` 且含 `*.onnx`（优先 `model.int8.onnx`，其次 `model.onnx`）的目录均列为可选 ASR 模型，按目录名或 `model_meta.json` 判断 `sense_voice` / `paraformer`。
- **热切换链路**：用户在看板选择新模型 -> `configStore.save(...)` -> 若服务运行中发送 `ACTION_RELOAD_CONFIG` -> `SentinelService` 串行等待当前转写段完成、安全释放旧 VAD/ASR 实例并加载新模型 -> 更新 `SentinelRuntime.status` 中的 `activeVadModel` / `activeAsrModel`。

### 4. 资源与存储看板（`SystemMetricsCollector` + `StorageInspector`）
- `SystemMetricsCollector`：
  - 进程内存：`Debug.getMemoryInfo()` 获取 `totalPss`（MB）与 Java Heap 使用量。
  - 电量与充电：`BatteryManager` 读取当前百分比、是否在充电、电池温度（°C）。
  - 推理性能：`SenseVoiceEngine` 记录每次转写的 `audioDurationMs` 与 `inferenceDurationMs`，维护滑动窗口平均 RTF（`inference / audio`）推送到 `SentinelRuntime.status`。
  - 机身剩余空间：`StatFs(storageRoot.path)`。
- `StorageInspector`：
  - 扫描统计 4 类目录字节数与文件数：`models/`、`queue/pending/`（原始 WAV）、`transcripts/`（JSONL）、`databases/`（Room DB）+ `annotations/`。
  - 提供安全清理函数 `cleanOldAudio(olderThanDays: Int): CleanupSummary`：仅删除 `queue/pending/` 下 `lastModified < cutoff` 且对应 Room 记录状态为 `TRANSCRIBED` / `SYNCED` 的 `.wav` 文件（绝不碰 `RECORDED` 待转写音频，也绝不碰 `.jsonl` 文本）。

### 5. UI 导航与交互设计
- `MainScreen` 重构为 `Scaffold(bottomBar = NavigationBar)` 三栏结构：
  - **Tab 1 `采集`（`CaptureTab`）**：保留现有启停大按钮、状态指示灯、4 指标卡片、告警条、模型状态胶囊（显示当前 VAD + ASR 模型名，点击可跳看板切换）与最新 20 条实时流水。
  - **Tab 2 `时间线`（`TimelineTab`）**：
    - 顶部日期栏 + 展开/折叠按钮 -> 月历热力图卡片（支持切换上下月，类似 GitHub 贡献格，高亮当前选中日）。
    - 关键词搜索框 + 标签筛选芯片（全部 / 会议 / 客户沟通 / 灵感备忘 / 已打标）。
    - 按小时分组的 `LazyColumn`（如 `09:00 - 10:00`），每条展示时间、时长、已关联标签芯片、文本；单击展开详情与 WAV 播放条；长按进入多选/区间框选模式（支持“选起点+选终点一键全选中间片段”），底部弹出操作栏“打标签 / 合并导出文本 / 取消”。
  - **Tab 3 `看板`（`DashboardTab`）**：
    - 资源监控卡片（内存 PSS、电量/温度、平均 RTF、机身剩余空间，定时刷新）。
    - 模型管理卡片（当前激活模型 + 扫描出的可用 VAD/ASR 列表一键切换 + 重新扫描按钮）。
    - 存储占用与文件明细卡片（分类进度条 + 可展开文件列表支持分享导出 + “清理 N 天前原始 WAV”带二次确认弹窗）。

## 工作包与验收

| 工作包 | 交付物和依赖 | 验收编号 |
| --- | --- | --- |
| V2-P1 数据层升级与标注持久化 | Room `MIGRATION_1_2`、`TagGroupEntity` / `TagGroupChunkCrossRef` / `TagDao`、`AnnotationWriter`（`annotations/YYYY-MM-DD.jsonl` + `fsync`）、`ChunkDao` 按天/月聚合/关键词搜索查询 + JVM 单元测试 | AC-101 |
| V2-P2 多模型扫描、热切换与 RTF 采集 | `AppConfig` 扩展（`asrModelDir` / `asrModelType`）、`ModelScanner`、`SenseVoiceEngine`（兼容 SenseVoice & Paraformer 离线模型 + RTF 指标上报）、`SentinelStatus` 扩展 + 单元测试 | AC-102 |
| V2-P3 资源监控、存储盘点与安全清理 | `SystemMetricsCollector`、`StorageInspector`（分类统计 + 文件列表 + 安全清理 N 天前已转写 WAV，保护 `RECORDED` 与 `.jsonl`）+ 单元测试 | AC-103 |
| V2-P4 三栏导航与时间线/月历/音频回放 | `MainScreen` 底部 3 Tab 框架、`CaptureTab` 模型胶囊、`TimelineTab`（可折叠月历热力图、按小时分组、关键词搜索、`WavAudioPlayer` 回放） | AC-104 |
| V2-P5 时间线框选打标与合并导出 | 长按进入多选/起止区间一键框选、打标弹窗（预设+自定义标题）、标签筛选与整段合并文本分享导出 | AC-105 |
| V2-P6 看板页集成、构建与真机验收 | `DashboardTab`（资源/模型切换/存储文件/安全清理）、更新 `push-models.ps1` 支持推送多模型、全量单测 + `:app:assembleDebug` + 真机升级安装验证数据零丢失 | AC-106 |

| 编号 | 完成条件 | 验证方法 |
| --- | --- | --- |
| AC-101 | Room 从 v1 升级到 v2 不丢旧记录；新建/查询/删除标注组正确写入 Room 与 `annotations/YYYY-MM-DD.jsonl`，原始 `transcripts/*.jsonl` 字节不变；按天/月统计与关键词搜索准确 | `./scripts/build.ps1 :app:testDebugUnitTest` |
| AC-102 | `ModelScanner` 正确识别 `models/` 下多个 VAD 与 ASR 子目录；旧版 `config.json` 缺新字段可平滑加载默认值；切换模型后 `SentinelService` 无崩溃重建引擎并刷新当前模型名与 RTF | 单元测试 + 真机切换模型日志核查 |
| AC-103 | `StorageInspector` 统计各目录大小准确；执行“清理 N 天前音频”后仅删除超期且已转写的 `.wav`，未转写 `RECORDED` 音频与全部 `.jsonl` 文件完好无损 | 单元测试（临时目录模拟） |
| AC-104 | 底部 3 Tab 切换流畅；时间线默认展示当天，展开月历热力图显示每日深浅色块，点击历史日期切换列表，关键词搜索过滤生效，点击条目可播放/暂停本地 WAV | `:app:assembleDebug` + 真机交互实测 |
| AC-105 | 长按进入多选并支持起止区间一键框选，打标后列表即时显示标签芯片，重开 App 后标注仍在，且可将标注区间合并导出为纯文本分享 | 真机交互实测 + `pull-transcripts.ps1` 核查 `annotations/` |
| AC-106 | 看板实时显示内存/电量/RTF/存储分类与文件明细；覆盖安装至已有 Phase 1 数据的测试机无崩溃、历史数据完整保留 | `deploy-phone.ps1 -RunTests -Scrcpy` 真机验收 |

## 验证与交付边界

- **必须执行的验证**：V2-P1 至 V2-P3 对应纯 JVM 单元测试；全部模块完成后执行 `:app:testDebugUnitTest :app:assembleDebug`；真机覆盖安装与功能实测需在构建通过后执行。
- **当前授权边界**：本计划文档已基于 `/grill-me` 需求对齐编写完成，处于**待确认**状态；**尚未开始修改产品代码或构建安装**，待用户确认计划后按工作包分阶段实施（可并行派出子代理推进 V2-P1/P2/P3）。
- **正式文档更新入口**：实施完成后同步更新 [README.md](../../README.md) 与 [CHANGELOG.md](../../CHANGELOG.md)。
