# 任务进度

## 当前状态

- 任务 ID：`20261201-mvp-local-capture`
- 最后核实日期：2026-12-01
- 整体任务状态：进行中（阶段完成，等待后续真机验收授权）
- 当前授权范围与阶段：已获批包名 `com.sentinel.recorder`、在 `D:\AllSoftwares\` 安装工具链及完成 Phase 1 代码实施与本地构建/单测（P0–P5）；P6 真机安装、模型推送与实测需待用户接入测试机并授权。
- 实现状态：P0–P5 全部完成。
- 验证结论：本地构建（`:app:assembleDebug`）与 JVM 单元测试（`:app:testDebugUnitTest`，13/13）全部通过，APK 仅含 `arm64-v8a`；真机运行与离线 2 分钟播客实测（P6）尚未执行。
- 发布、安装与设备状态：已产出 Debug APK（`app/build/outputs/apk/debug/app-debug.apk`，43.1 MB），未安装到真机，未推送远程。
- 下一步或恢复条件：连接 Android 测试机并确认授权后，执行 P6（安装 APK、`adb push` Silero VAD + SenseVoice-Small int8 模型、断网锁屏 2 分钟播客实测与强杀重启零丢失验证）。
- 计划：[Plan.md](Plan.md)

## 基线与修改归属

- 分支和开工 HEAD：`feat/phase1-mvp-local-capture`，开工基线 `893e3d12fa0d5806bd605508111875678af24968`
- 本任务相关实现 Commit 或基线与差异范围：当前分支相对 `main` 包含 P0–P5 全部工程脚手架、核心模块、单元测试与文档更新。
- 开工时已有修改与暂存内容：开工时工作区干净。
- 本任务文件范围：`build.gradle.kts`、`settings.gradle.kts`、`gradle.properties`、`gradlew*`、`gradle/wrapper/*`、`scripts/*`、`app/*`、`README.md`、`AGENTS.md`、`CHANGELOG.md`、`_scratch/20261201-mvp-local-capture/*`。
- 任务记录是否纳入版本管理及其长期入口：是，`_scratch/` 下 Markdown 任务记录纳入 Git 精确跟踪；`local.properties` 与 `app/libs/sherpa-onnx.aar` 按 `.gitignore` 不入库。

## 工作包

| 工作包 | 状态 | 结果或阻塞 | 验收/证据 |
| --- | --- | --- | --- |
| P0 工具链与工程脚手架 | 已完成 | JDK 17 / Gradle 8.11.1 / Android SDK 已安装至 `D:\AllSoftwares\`，`sherpa-onnx` 1.13.0 AAR 已下载，Debug APK 构建通过 | AC-01（已通过） |
| P1 配置与纯 Kotlin 切分状态机 | 已完成 | `AppConfig`、`PreRollRingBuffer`、`VadSegmenter` 及 9 项单测通过 | AC-02（已通过） |
| P2 磁盘队列与崩溃恢复层 | 已完成 | Room 状态机、`PcmDiskWriter`、`OrphanRecovery`、`TranscriptWriter` 及 4 项单测通过 | AC-03（已通过） |
| P3 `sherpa-onnx` VAD 与离线 ASR 引擎 | 已完成（待真机验收） | `ModelFiles`、`SherpaVadAdapter`、`SenseVoiceEngine`、`TranscriptionWorker` 编译通过 | AC-04（未执行） |
| P4 前台保活服务与自检告警 | 已完成（待真机验收） | `AudioCaptureLoop`、`HealthMonitor`、`SentinelService`、`BootReceiver` 编译通过 | AC-05（未执行） |
| P5 极简单页控制台与本地导出 | 已完成（待真机验收） | `MainActivity`、`MainScreen`、`MainViewModel` 编译通过 | AC-06（未执行） |
| P6 离线闭环真机验收 | 未开始 | 待连接 Android 测试机并获批安装与推模型 | AC-07（未执行） |

## 验证证据

| 验收编号 | 状态 | 日期、命令、环境与输入 | 结果、代码对应关系或证据链接 |
| --- | --- | --- | --- |
| AC-01 | 已通过 | 2026-12-01，`powershell -File scripts/build.ps1 :app:testDebugUnitTest :app:assembleDebug`（Windows + JDK 17.0.21 + Android SDK 35 于 `D:\AllSoftwares\`） | `BUILD SUCCESSFUL`；产出 `app/build/outputs/apk/debug/app-debug.apk`（43.1 MB），APK `lib/` 仅含 `arm64-v8a`（`libonnxruntime.so` / `libsherpa-onnx-*.so` / `libandroidx.graphics.path.so`） |
| AC-02 | 已通过 | 2026-12-01，`:app:testDebugUnitTest` | `VadSegmenterTest` 6/6 通过、`AppConfigTest` 3/3 通过（0 失败 0 跳过） |
| AC-03 | 已通过 | 2026-12-01，`:app:testDebugUnitTest` | `StorageRecoveryTest` 4/4 通过（覆盖 WAV 头、WAL 封包、孤儿 `.pcm.tmp` 恢复、JSONL 追加与回读） |
| AC-04 | 未执行 | 尚未在真机加载外置模型运行 | 仅通过编译，需真机实测验证 |
| AC-05 | 未执行 | 尚未在真机测试前台保活与抢占/看门狗 | 仅通过编译，需真机实测验证 |
| AC-06 | 未执行 | 尚未在真机操作 UI 与导出 | 仅通过编译，需真机实测验证 |
| AC-07 | 未执行 | 尚未执行 2 分钟播客锁屏与强杀恢复实测 | 仅通过编译，需真机实测验证 |

## 问题与范围影响

| 问题 | 对本任务完成条件的影响 | 处理入口或下一步 |
| --- | --- | --- |
| 尚未连接真机且未下载 Silero VAD / SenseVoice-Small 模型权重 | 阻塞 P6 真机验收（AC-04~AC-07） | 待用户接入测试机并授权后执行模型下载、`adb push` 与真机实测 |

## 收尾记录

- 尚未整体收尾（P0–P5 阶段交付完成并准备提交至 `feat/phase1-mvp-local-capture`，等待 P6 真机验收）。
