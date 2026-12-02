# 任务进度

## 当前状态

- 任务 ID：`20261202-v2-timeline-tagging-dashboard`
- 最后核实日期：2026-12-02
- 整体任务状态：进行中（代码实现与本地单测/构建完成，等待真机覆盖安装实测）
- 当前授权范围与阶段：已获批执行 V2-P1 至 V2-P6 代码实施与本地构建验证；真机覆盖安装由用户通过 `deploy-phone.ps1 -SkipBuild` 实测验收。
- 实现状态：V2-P1 至 V2-P6 全部完成。
- 验证结论：`:app:testDebugUnitTest`（25/25 全部通过）与 `:app:assembleDebug`（`app-debug.apk`，43.36 MB）均已通过；真机交互与无损升级实测（AC-104~AC-106 真机部分）待执行。
- 发布、安装与设备状态：已产出最新 Debug APK，未安装到真机，未推送远程。
- 下一步或恢复条件：用户在测试机执行 `.\scripts\deploy-phone.ps1 -SkipBuild` 覆盖更新，核验历史数据保留、月历热力图、长按框选打标、原音频回放与看板模型切换/清理功能。
- 计划：[Plan.md](Plan.md)

## 基线与修改归属

- 分支和开工 HEAD：`feat/phase1-mvp-local-capture`（基线 `07908db`）
- 本任务相关实现 Commit 或基线与差异范围：相对 `07908db` 新增 Room `MIGRATION_1_2`、标注持久化、多模型扫描与热切换、RTF 采集、资源与存储看板、WAV 回放、三栏导航与时间线/月历/框选打标 UI 及 12 项新增单元测试。
- 开工时已有修改与暂存内容：工作区干净。
- 本任务文件范围：`app/src/main/java/com/sentinel/recorder/{storage,asr,config,service,monitor,audio,ui}/*`、`MainActivity.kt`、`SentinelApplication.kt`、`file_paths.xml`、`app/src/test/...`、`scripts/pull-transcripts.ps1`、`README.md`、`CHANGELOG.md`、`_scratch/20261202-v2-timeline-tagging-dashboard/*`。
- 任务记录是否纳入版本管理及其长期入口：是，纳入 Git 精确跟踪。

## 工作包

| 工作包 | 状态 | 结果或阻塞 | 验收/证据 |
| --- | --- | --- | --- |
| V2-P1 数据层升级与标注持久化 | 已完成 | Room v2 `MIGRATION_1_2`、`TagDao`、`AnnotationWriter`、`ChunkDao` 扩展查询 + 4 项单测通过 | AC-101（已通过） |
| V2-P2 多模型扫描、热切换与 RTF 采集 | 已完成 | `ModelScanner`、`AppConfig` 兼容扩展、`SenseVoiceEngine`（SenseVoice/Paraformer + RTF）+ 4 项单测通过 | AC-102（单测已通过，真机切换待实测） |
| V2-P3 资源监控、存储盘点与安全清理 | 已完成 | `SystemMetricsCollector`、`StorageInspector`、`WavAudioPlayer` + 4 项单测通过 | AC-103（已通过） |
| V2-P4 三栏导航与时间线/月历/音频回放 | 已完成（待真机验收） | 底部 3 Tab、`CaptureTab` 模型胶囊、`TimelineTab`（月历热力图、按小时分组、搜索、WAV 回放）编译通过 | AC-104（构建已通过，真机待测） |
| V2-P5 时间线框选打标与合并导出 | 已完成（待真机验收） | 长按多选/一键连选区间、打标弹窗、标签筛选与合并导出纯文本编译通过 | AC-105（构建已通过，真机待测） |
| V2-P6 看板页集成、构建与真机验收 | 已完成（待真机验收） | `DashboardTab`（资源/模型切换/存储分类与安全清理）与 `pull-transcripts.ps1` 标注拉取完成，APK 构建通过 | AC-106（构建已通过，真机待测） |

## 验证证据

| 验收编号 | 状态 | 日期、命令、环境与输入 | 结果、代码对应关系或证据链接 |
| --- | --- | --- | --- |
| AC-101 | 已通过 | 2026-12-02，`scripts/build.ps1 :app:testDebugUnitTest :app:assembleDebug` | `AnnotationAndQueryTest` 4/4 通过、`StorageRecoveryTest` 4/4 通过，Room KSP 编译校验通过 |
| AC-102 | 已通过（离线部分） | 2026-12-02，`:app:testDebugUnitTest` | `ModelScannerTest` 4/4 通过、`AppConfigTest` 3/3 通过；真机热切换待实测 |
| AC-103 | 已通过 | 2026-12-02，`:app:testDebugUnitTest` | `StorageInspectorTest` 4/4 通过（验证安全清理仅删超期已转写 WAV，保护未转写音频与 JSONL） |
| AC-104 | 未执行（真机） | 2026-12-02，`:app:assembleDebug` 通过（43.36 MB） | 编译打包通过，待真机交互验收 |
| AC-105 | 未执行（真机） | 2026-12-02，`:app:assembleDebug` 通过 | 编译打包通过，待真机交互验收 |
| AC-106 | 未执行（真机） | 2026-12-02，`:app:assembleDebug` 通过 | 编译打包通过，待真机覆盖安装验收 |

## 问题与范围影响

| 问题 | 对本任务完成条件的影响 | 处理入口或下一步 |
| --- | --- | --- |
| 真机覆盖升级与交互验收尚未执行 | 阻塞 AC-104~AC-106 真机确认与归档 | 用户运行 `.\scripts\deploy-phone.ps1 -SkipBuild` 后反馈实测结果 |

## 收尾记录

- 尚未整体归档（等待真机实测验收）。
