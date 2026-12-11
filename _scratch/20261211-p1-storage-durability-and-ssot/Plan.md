# Plan 3（P1 高优）：Disk-First 容灾闭环、存储自动回收与数据一致性（SSOT）

任务 ID：`20261211-p1-storage-durability-and-ssot`
总路线图：[20261211-remediation-roadmap/Plan.md](../20261211-remediation-roadmap/Plan.md)
当前状态：[Progress.md](Progress.md)

---

## 一、背景与要解决的核心问题

解决存储层、数据库与配置持久化中的致命数据丢失与长期运行膨胀隐患：
1. `PcmDiskWriter` 先删 `.pcm.tmp` 再异步写 Room，且 `OrphanRecovery` 不扫 `queue/pending/*.wav`，造成不可恢复的“暗孤儿 WAV”；
2. 实时音频线程同步执行整段 WAV 拷贝与 `fd.sync()` 引发丢帧；
3. `AppConfig.keepAudio` 为彻底未接入的死配置，且 24x7 无自动存储配额清理闭环；
4. `StorageInspector` 数据库文件名硬编码错误导致监控永远为 `0 B`；
5. Room 与多天 `.jsonl` 双写失步（说话人改名、跨天删标签、崩溃重跑重复写入）；
6. Room 核心表无二级索引，长期运行后全表扫描严重拖慢 UI 与功耗；
7. `AppConfigStore` / `PresetStore` 存在异常覆写用户配置与非原子写损坏风险。

---

## 二、修复目标与范围

### WP-3.1：重构 Disk-First 两阶段落盘流水线与孤儿对账（P0）
- **采集线程与 WAV 封包解耦**（`PcmDiskWriter.kt`、`SentinelService.kt`、`WavHeaderUtil.kt`）：
  - `URGENT_AUDIO` 采集线程仅做内存缓冲写入/切出当前 `.pcm.tmp` 流（复用 `ByteArray` 避免每帧分配）；
  - 将“`.pcm.tmp` -> 封包 `.wav.tmp` -> `fd.sync()` -> 原子重命名 `.wav` -> **Room `chunkDao.upsert` 成功** -> **最后删除 `.pcm.tmp`**”整体收敛到单线程串行 IO 流水线，彻底消灭“已删 tmp 未入库”窗口，同时消除音频线程阻塞丢帧。
  - 修复 `SentinelService` `chunkWriteScope` 闭包捕获旧 `worker` 引用的竞态，始终唤醒当前活跃 `transcriptionWorker`。
- **完善 `OrphanRecovery` 与 `WavHeaderUtil`**（`OrphanRecovery.kt`、`WavHeaderUtil.kt`）：
  - 加同步锁；按 2 字节对齐 16-bit PCM 长度；清理残留 `queue/pending/*.wav.tmp`；
  - 启动时增加对 `queue/pending/*.wav` 与 Room `chunks` 表的对账扫描，自动补录任何漏入库的孤儿 `.wav`；
  - 孤儿入库改用 `OnConflictStrategy.IGNORE`（新增 `insertIfAbsent`）防覆盖已转写记录；
  - `WavHeaderUtil` 补充 4GB 溢出校验与标准 RIFF/WAVE/`data` 块解析供 `SenseVoiceEngine` 复用。

### WP-3.2：接入 `keepAudio` 与 24x7 存储自动回收闭环（P0）
- **真正落地 `AppConfig.keepAudio`**（`TranscriptionWorker.kt`）：
  - 当 `keepAudio == false` 且转写结果落盘/入库成功后，自动删除对应 WAV 文件并调用 `chunkDao.clearAudioPath(chunk.id)`。
- **修复数据库体积统计硬编码**（`AppDatabase.kt`、`StorageInspector.kt`、`MainViewModel.kt`）：
  - 统一引用 `AppDatabase.DATABASE_NAME`（`sentinel_recorder.db`），准确统计 `.db` / `-wal` / `-shm`，同步修正 `StorageInspectorTest`。
- **建立自动化存储配额与低空间保护闭环**（`StorageInspector.kt`、`HealthMonitor.kt`、`ChunkDao.kt`）：
  - 在 `AppConfig` 增加可选配额参数（如 `maxAudioStorageMb` / `audioRetentionDays`）；
  - `HealthMonitor` 巡检发现超配额或剩余空间 `< 1GB` 时自动按时间顺序清理已转写/已失败过期 WAV（统一使用 `chunk.endTs` 基准，采用 `clearAudioPaths(ids)` 批量 `@Transaction` 更新）；
  - 剩余空间跌破紧急水位（如 `< 200MB`）时暂停录音落盘并强告警，防止 `SQLiteFullException` 损坏数据库。
  - 跨零点定时任务周期执行过期临时声纹清理与过期日志清理（不再仅绑定冷启动）。

### WP-3.3：确立 Room 单一事实源（SSOT）与 JSONL 一致性修复（P1）
- **修复说话人改名与多说话人结构化存储**（`AppDatabase.kt`、`ChunkEntity.kt`、`MainViewModel.kt`、`TranscriptWriter.kt`）：
  - 改名说话人时，除更新 Room 主表外，按受影响日期原子重建对应 `transcripts/YYYY-MM-DD.jsonl`（或从 DB 导出最新视图）；
  - 对 `diarization` 多人对话结构化保存 `turns`（如 `turnsJson` 或关联子表 `chunk_turns(chunkId, startMs, endMs, speakerId, text)`），展示与导出时动态映射最新 `displayName`，彻底解决改名后正文里仍残留 `[Speaker 1]` 的分裂问题。
- **修复标签跨天删除错位**（`MainViewModel.kt`、`AnnotationWriter.kt`）：
  - `deleteTagGroup` 先查原 `TagGroupEntity.startTs` 作为路由时间戳，确保 `DELETE` 写入与 `CREATE` 同一日期的 `annotations/YYYY-MM-DD.jsonl`。
- **加固 JSONL 读写原子性与容错**（`TranscriptWriter.kt`、`AnnotationWriter.kt`）：
  - 读写共享锁；`readRecords()` 改为 `bufferedReader().useLines` 流式读取，单行解析失败跳过并记告警日志而非整天崩溃；写入端防崩溃重复追加（按 `chunk_id` 幂等保护）。

### WP-3.4：Room 索引迁移与配置持久化加固（P1）
- **Room `MIGRATION_3_4` 性能优化**（`AppDatabase.kt`、`ChunkEntity.kt`、`TagGroupEntity.kt`、`SpeakerEntity.kt`、`ChunkDao.kt`、`TagDao.kt`）：
  - 为 `chunks` 新增复合索引 `Index(value = ["status", "startTs"])`；为 `tag_groups` 新增 `Index(value = ["startTs"])`；为 `speakers` 新增 `Index(value = ["isPermanent", "dayKey"])`；
  - 引入 FTS4 虚表加速关键词搜索，消除全表 `LIKE '%...%'` 扫描；
  - 开启 `exportSchema = true` 导出 Room schema JSON；为标签交叉表补充级联清理机制。
- **配置与预设原子写及边界校验屏障**（`AppConfig.kt`、`PresetStore.kt`）：
  - 抽离公共原子文件写工具（唯一临时名 + `FileOutputStream` + `flush()` + `fd.sync()` + `Files.move(REPLACE_EXISTING, ATOMIC_MOVE)`）并加锁保护；
  - 区分 `SerializationException` 与 `IOException`，I/O 异常绝不覆写重置 `config.json`；`PresetStore` 损坏时保留 `.bak` 并记录日志且禁止用空列表覆写磁盘；
  - 新增 `AppConfig.sanitized()` 强制收敛所有阈值/时长边界与约束（如 `hardMaxDurationMs >= softMinDurationMs`、`hardOverlapMs < hardMaxDurationMs`、`preRollMs in 0..10000`）。

---

## 三、验证与验收标准

| 验收项 | 验收方式 | 预期结果 |
| --- | --- | --- |
| AC-301 零暗孤儿 WAV | 单元测试模拟 `.wav` 生成后崩溃未入库场景，执行 `OrphanRecovery` | 孤儿 `.wav` 自动补录且不覆盖已有 `TRANSCRIBED` 记录 |
| AC-302 `keepAudio` 与空间统计 | 关闭 `keepAudio` 转写测试 + 打开存储看板 | 转写后自动删 WAV 且清 `audioPath`；数据库体积显示真实大小非 `0 B` |
| AC-303 改名/删标一致性 | 改名说话人、跨天删除标签后核对 Room 与 `.jsonl` | Room UI、Diarization 正文、`.jsonl` 导出三方完全一致 |
| AC-304 Room 无损迁移 | `MIGRATION_3_4` 迁移测试 + `EXPLAIN QUERY PLAN` 核验索引命中 | 旧库无损升级，核心查询命中索引无全表扫描 |
| AC-305 配置抗损坏 | 注入非法 `config.json` 数值与并发读写单测 | 边界值自动 sanitize，并发写入无损坏、无配置丢失 |
