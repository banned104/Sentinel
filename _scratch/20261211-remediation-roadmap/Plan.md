# Sentinel (Android_Record) 全仓缺陷治理与可用性修复总路线图

任务 ID：`20261211-remediation-roadmap`
当前状态：[Progress.md](Progress.md)
制定日期：`2026-12-11`

---

## 一、背景与现状诊断

本次基于全仓 75/76 可审查文件（6 组 Antigravity Hydrogen 深度审查 + `sherpa-onnx` C++/JNI 交叉核查）定位了导致目前 App **“无法正常使用”** 的三大核心症结：

1. **开会连续讲话 >30 秒全部变空文本**：`AppConfig.hardMaxDurationMs = 30000` 切出的 `30.016s` 音频在 `Fun-ASR-Nano-2512`（`max_total_len = 512`）下编码为 ~500 audio tokens + ~23 prompt tokens = 523 > 512，被截断后 **`valid_len == max_seq_len (512)`，在 `sherpa-onnx` 生成循环第 0 步直接 `break` 返回空串 `""`**；`Qwen3-ASR` 同样未覆盖 `maxTotalLen=512/maxNewTokens=128` 导致长句截断/空串；引擎层与 Worker 层均无长音频自动安全切窗与空文本自愈。
2. **安卓最近任务加锁后仍无法跨天保持开启**：Android 14/15 (`targetSdk = 35`) 封杀后台/`START_STICKY`/`BOOT_COMPLETED` 拉起 `microphone` FGS 导致“一死永不复活”；大模型同进程永久常驻且声纹模型加载 2 份极易触发 LMKD；永久无超时 `PARTIAL_WAKE_LOCK` + 16/32ms 持续跑 ONNX 触发国产 ROM 夜间查杀；外加 Watchdog 单次重启失败永久失明、瞬态异常直接 `stopSelf()` 自杀与热重载竞态 OOM/UAF。
3. **容灾断点、存储膨胀与安全隐患**：`PcmDiskWriter` 先删 `.pcm.tmp` 再异步写 Room 且 `OrphanRecovery` 不扫 `queue/pending/*.wav`；`keepAudio` 未接入；数据库名统计写错为 `sentinel.db` 永远为 `0 B`；Room 与 `.jsonl` 改名/删标双写割裂；`FileProvider` `path="."` 暴露整个外部目录（含明文 `authToken`）。

---

## 二、分阶段专项 Plan 清单（按执行优先级排序）

为降低风险并快速恢复日常可用性，全仓治理拆分为 **5 份可独立建短期分支、独立验证合入的专项 Plan**：

| 优先级 | 专项 Plan | 目标与核心收益 | 预计阻塞关系 |
| --- | --- | --- | --- |
| **P0-1（最先执行）** | [Plan 1：30s 长语音空文本根治与 VAD / ASR / 声纹核心修复](../20261211-p0-asr-long-audio-and-vad-fix/Plan.md) | 彻底根治开会 >30s 变空文本/截断；修 VAD 句首误切与 Silero v5 上下文；消除声纹双份加载、`NaN` 污染与永久声纹漂移 | 无前置依赖，立刻恢复“能准确录完一整场会” |
| **P0-2（紧随执行）** | [Plan 2：24x7 后台保活重构、内存卸载与 Service 生命周期防崩](../20261211-p0-keepalive-service-stability/Plan.md) | 解决“锁住应用仍掉后台”：大模型空闲卸载压降 RSS 至 `<100MB`、`ApplicationExitInfo` 死因归因、Android 14/15 FGS 容错 + `WorkManager` 巡检、修 Watchdog 失明与 Service 竞态 | 建议在 Plan 1 之后执行（复用了单份声纹与 `SherpaVadAdapter` 锁） |
| **P1（高优）** | [Plan 3：Disk-First 容灾闭环、存储自动回收与数据一致性（SSOT）](../20261211-p1-storage-durability-and-ssot/Plan.md) | 消灭暗孤儿 WAV 与音频线程 `fsync` 丢帧；落地 `keepAudio` 与自动存储配额回收；修复数据库 `0 B` 监控；Room `MIGRATION_3_4` 建索引/FTS4；统一 Room 与 `.jsonl` 改名/删标一致性 | 与 Plan 2 衔接（服务退场等待串行落盘流水线） |
| **P2（中优）** | [Plan 4：安全边界收紧、UI 架构解耦与交互体验打磨](../20261211-p2-ui-security-and-ux/Plan.md) | 收紧 `FileProvider` 安全暴露；修 `TextViewerScreen` 剪贴板闪退与 `WavAudioPlayer` 泄漏；启用 Release ProGuard；统一内置预设行为；修跨零点/主题错乱；拆分上帝 `MainViewModel` 与伪导航 | 依赖 Plan 3 的部分 DAO 批量接口与结构化 turns |
| **P3（工具链）** | [Plan 5：PowerShell 调试脚本修复与构建供应链加固](../20261211-p3-scripts-and-build-hygiene/Plan.md) | 修 `scrcpy.ps1` 拆参失败、无线 ADB 冒号路径崩溃、断网污染缓存；补齐退出码校验、TLS 1.2、SHA-256 与图标 `<monochrome>` | 完全独立，随时可并行穿插执行 |

---

## 三、推进原则

1. **严格按 `AGENTS.md` 分支规范执行**：每份 Plan（或大 Plan 内按阶段）从 `main` 切短期分支（如 `fix/p0-long-audio-asr-vad`、`fix/p0-keepalive-memory-lifecycle`），每步跑通 `:app:testDebugUnitTest :app:assembleDebug` 并更新对应 `Progress.md` 后合回 `main`。
2. **先止血后重构**：Plan 1 + Plan 2 落地后，App 即可恢复「开会长句完整识别 + 跨天高存活稳定监听」两大核心可用性；随后再依次落地 Plan 3（防丢防撑爆）与 Plan 4/5（安全/架构/体验/工具链）。
