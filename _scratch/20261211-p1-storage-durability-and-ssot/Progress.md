# Progress — Plan 3（Disk-First 容灾闭环、存储自动回收与数据一致性）

- 关联计划：[Plan.md](Plan.md)
- 状态：`IN_PROGRESS`（本地实现、单测与 Release R8 构建通过，待真机 Room v3->v4 升级及清理验收）

## 工作包进度

- [x] WP-3.1 Disk-First 两阶段落盘解耦音频线程（`PcmDiskWriter.sealSegment` + 单 IO 协程）与 `OrphanRecovery` 孤儿 WAV 对账及坏文件隔离
- [x] WP-3.2 `keepAudio` 接入、`StorageInspector` 数据库名修正（`sentinel_recorder.db`）与 `maxAudioStorageMb` / `<1GB` 自动配额清理闭环
- [x] WP-3.3 说话人改名同步正文前缀与 `.jsonl` 原子合并重写（`TranscriptWriter.mergeRewriteDay`）、`SpeakerDao.updateEmbeddingStats` 防覆写竞态、删标原日期路由与 JSONL 容错流式读
- [x] WP-3.4 Room `MIGRATION_3_4` 复合索引（4 条索引与 Entity 精确匹配）、`AtomicFileWriter` 及 `AppConfig`/`PresetStore` 加锁原子写与 `sanitized()` 边界校验

## 验证记录

- 本地验证：`:app:testDebugUnitTest`（含 `StorageRecoveryTest`、`StorageInspectorTest`、`AnnotationAndQueryTest`、`AppConfigTest`、`PresetStoreTest`，全仓 11 suites / 70 tests 全过）、`:app:assembleDebug`、`:app:assembleRelease` 全部通过。
- 待验收：真机旧版 v3 数据库覆盖升级至 v4 无损验证、看板数据库体积非 0 显示验证、说话人改名与自动配额清理验证。

## 变更日志

- `2026-12-11`：完成存储与配置层审查，建立计划。
- `2026-12-11`：完成 WP-3.1 ~ WP-3.4 全部代码与单测落地，并通过 Hydrogen 跨模块复核（补充 `SpeakerDao.updateEmbeddingStats` 与 `TranscriptWriter.mergeRewriteDay` 彻底消除改名竞态）。
