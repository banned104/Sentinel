# Plan 1（P0 紧急止血）：30s 长语音空文本根治与 VAD / ASR / 声纹核心修复

- 任务 ID：`20261211-p0-asr-long-audio-and-vad-fix`
- 总路线图：[20261211-remediation-roadmap/Plan.md](../20261211-remediation-roadmap/Plan.md)
- 当前状态：[Progress.md](Progress.md)

---

## 一、核心故障根因：为什么开会连续讲话超过 30 秒全部变成空文本？

经核对本项目代码与 `sherpa-onnx` C++ 源码，已锁定**确定性根因（非偶发问题）**：

1. **Fun-ASR-Nano-2512 触发 512 KV Cache 硬上限，第 0 步直接 `break` 返回空串**：
   - `AppConfig.hardMaxDurationMs` 默认为 `30000` ms（`AppConfig.kt:19`），Silero 32ms 帧长下触发 `HARD_LIMIT` 切出的 WAV 为 **`30.016s`**（480,256 samples）。
   - `sherpa-onnx-funasr-nano-int8-2025-12-30` 导出的模型 `max_total_len = 512`。其 LFR (`window_shift = 6`, 60ms/token) 将 30s 音频编码为 **~500 个 audio tokens**，加上系统与用户提示词（~23 tokens），总 `context_len ≈ 523 > 512`。
   - 核对 `sherpa-onnx/csrc/offline-recognizer-funasr-nano-impl.cc:496-576, 654-668`：当 `context_len > max_seq_len (512)` 时，代码把音频截断至 `keep_audio = 512 - 23 = 489`，使 **`context_len = 512`**、**`valid_len = 512`**；进入生成循环第 0 步即命中 **`if (valid_len >= max_seq_len) break;`**，**生成 0 个 token -> `result.text = ""`**！
   - 即使在 `22s ~ 29s` 区间，留给输出文本的 token 额度也所剩无几（28s 仅剩 ~22 tokens），导致会议长句被严重腰斩。
2. **Qwen3-ASR-0.6B 未覆盖默认 `maxTotalLen = 512 / maxNewTokens = 128`**：
   - `SenseVoiceEngine.kt:77` 构造 `OfflineQwen3AsrModelConfig` 未传 `maxTotalLen` / `maxNewTokens`，30s 音频占 `390 + 16 = 406` tokens，仅剩 `106` tokens 输出上限；超过 ~38s 或触发异常 EOS 时同样截断或输出空串。
3. **无长音频安全分段保护 + 空文本静默吞没**：
   - `SenseVoiceEngine.decodeSamplesSync` 将整段 WAV 无保护地一次性喂入底层引擎；
   - `TranscriptionWorker.kt:177-188` 对非静音长音频识别出 `""` 时不做切分重试或告警，直接写空记录入 `.jsonl` 并标为 `TRANSCRIBED`。

---

## 二、修复目标与范围

### WP-1.1：彻底根治长音频空文本与截断（P0）
- **`SenseVoiceEngine` 模型感知安全窗口分段解码**（`app/src/main/java/com/sentinel/recorder/asr/SenseVoiceEngine.kt`）：
  - 定义各引擎单次安全推理时长上限：
    - `funasr_nano`：**15 秒**（~250 audio tokens + 23 prompt，留足 ~239 tokens 输出，彻底远离 512 悬崖）；
    - `qwen3_asr`：**20 秒**（并检查模型能力适度上调 `maxNewTokens = 256`、`maxTotalLen` 按模型元数据上限放开）；
    - `sense_voice` / `paraformer`：**25 秒**。
  - 新增 `decodeWithSafetyWindow(samples: FloatArray)`：当 `samples.size > maxWindowSamples` 时，在切点附近（如目标点前后 ±1.5s）寻找最低 RMS 能量谷底（短停顿）进行子窗切分（无谷底时保留 `0.4s` 重叠），逐窗解码并平滑拼接结果。
  - 新增 `transcribeSamplesWithMetrics(samples: FloatArray)`，消除 `TranscriptionWorker` 重复读盘解码，并确保 `diarization` 模式下正确更新 `rtfWindow`。
- **VAD 默认硬切上限与模型对齐**（`AppConfig.kt`、`PresetStore.kt`、`SettingsSheet.kt`）：
  - 将默认 `softMinDurationMs` 调整为 `10000` ms、`hardMaxDurationMs` 默认调整为 `18000` ms（或 `20000` ms），在 UI 提示 LLM ASR 建议硬切 ≤ 20s；同时保留引擎侧安全窗兜底，即便用户调高至 30s 或恢复历史 30s WAV 也绝不空文本。
- **`TranscriptionWorker` 坏音频/空文本防线与重试修正**（`app/src/main/java/com/sentinel/recorder/asr/TranscriptionWorker.kt`）：
  - 增加前置校验：`!audioFile.isFile || samples.isEmpty()` 直接 `markFailed`（不写空 `.jsonl`）。
  - 增加非静音空文本兜底：若音频时长 `>= 3s` 且 RMS 能量高于静音门限但整段转写返回空串，自动用更小安全窗口（如 10s）重跑一次并记录 `WARN` 日志。
  - `CancellationException` 捕获后在 `NonCancellable` 中回滚 `retryCount`（补偿 `-1`），避免停止/重载耗尽重试把正常音频判 `FAILED`。
  - 最后一次重试（`attemptNumber == maxRetries`）彻底跳过所有 `SpeakerAnalyzer` JNI（包括 `lightweight`），保底完成纯 ASR。
  - 修正初始化异常路径：`SenseVoiceEngine.init` 与 `SpeakerAnalyzer.init` 构造中途失败时立即释放已创建的原生对象并 `executor.shutdownNow()`。

### WP-1.2：修复 VAD 与切分状态机丢字/误切/卡死缺陷（P0/P1）
- **`VadSegmenter` 逻辑修复**（`app/src/main/java/com/sentinel/recorder/audio/VadSegmenter.kt`）：
  - 修复静音临界点开口反向累加 Bug：`isSpeech == true` 但未达 `speechResumeSamples` 时**冻结** `consecutiveSilenceSamples`（不再累加），并在 `SOFT_PAUSE` / `SHORT_SILENCE` 判定增加 `!isSpeech` 门控。
  - 修复 `preRollMs < minSpeechMs` 启音丢字：环形缓冲实际容量取 `maxOf(preRollCapacitySamples, minSpeechSamples)`。
  - 修复 `HARD_LIMIT` 抢占 `SOFT_PAUSE` 生成 4.5s 纯静音幽灵段：达到 `hardMaxDurationMs` 时若当前已处于明显静音尾声，直接按 `SOFT_PAUSE` 结束回 `IDLE`。
  - 修复监听器异常状态机卡死：`onSegmentComplete` 外包 `try/finally` 保证状态必然正确流转。
  - 消除热路径每帧堆分配：预分配并复用单个 `FloatArray`。
  - 统一使用单调时钟锚点 + 采样点数推算段内时间戳，消除 NTP/GC 抖动导致的时间戳漂移或倒挂。
- **`SherpaVadAdapter` 精度与原生安全修复**（`app/src/main/java/com/sentinel/recorder/asr/SherpaVadAdapter.kt`）：
  - 针对 Silero VAD v5 维护上一帧尾部 64 samples，拼接 576 samples 送入 `compute()`，恢复完整声学上下文。
  - 构造器强制校验 `require(sampleRate == 16000)`，防止触发 C++ `SHERPA_ONNX_EXIT(-1)`。
  - 对 `speechProbability()` / `reset()` / `close()` 加互斥锁，彻底消除 JNI Use-After-Free (`SIGSEGV`)。

### WP-1.3：修复说话人声纹双份加载、脏向量污染、质心漂移与分段转写失误（P0/P1）
- **消除双份声纹模型内存占用**（`app/src/main/java/com/sentinel/recorder/speaker/SpeakerAnalyzer.kt`）：
  - `MODE_DIARIZATION` 不再同时常驻两份相同 `embedding.onnx`（按需加载或仅保留单份可用模型，详见与 Plan 2 的空闲卸载联动）。
- **过滤 `NaN` / `Inf` / 全零向量**（`SpeakerClusterMatcher.kt`、`SpeakerAnalyzer.kt`）：
  - 入口强制校验 `embedding.all { it.isFinite() }` 且 `normSq > 1e-12`，杜绝脏档案污染 SQLite。
- **冻结/高门控永久声纹防漂移 & 修复重号**（`SpeakerClusterMatcher.kt`）：
  - `isPermanent == true` 默认冻结质心（或仅允许 `>= 4s` 且 `sim >= threshold + 0.15f` 以极小步长微调）。
  - 同日临时编号改用单调计数器/查表防改名后 `Speaker 1` 撞号。
- **改进 Diarization 与 ASR 耦合**（`SpeakerAnalyzer.kt`）：
  - 同说话人短间隔（`< 0.8s`）合并并保留前后 `200~300ms` 声学上下文 padding；缩短/放宽极短插话被直接丢弃或错归上一说话人的问题；删除未读取死代码 `labelBySpeaker`；统一兜底命名 `Speaker N`。
  - 统一默认相似度阈值为 `0.62f`（对齐 `AppConfig`、`SpeakerAnalyzer`、`CapturePreset`）。

### WP-1.4：统一模型扫描与校验边界（P1）
- **`ModelFiles.kt`、`ModelScanner.kt`、`SenseVoiceEngine.kt`、`SpeakerModelFiles.kt`**：
  - 将 Fun-ASR-Nano / Qwen3-ASR / SenseVoice / Paraformer 路径解析统一收敛到 `ModelFiles`，全部使用 `isValidFile()`（`isFile && length() > 0`），消除 0 字节文件崩溃。
  - Tokenizer 目录校验至少存在 `tokenizer.json` 或 `vocab.json`。
  - `ModelCheckResult` 返回探测到的 `resolvedModelType`，由 `SentinelService` 自动纠偏 `asrModelType` 与 `asrModelDir` 不一致问题。
  - 声纹档案记录模型维度/标识，切换不兼容维度模型时避免静默错配。

---

## 三、验证与验收标准

| 验收项 | 验收方式 | 预期结果 |
| --- | --- | --- |
| AC-101 30s+ 连续讲话不空文本 | 纯 JVM 单测 + 真机连续朗读 45s~90s 测试（Fun-ASR-Nano / Qwen3-ASR / SenseVoice） | 每段均完整出字，零空文本，无明显尾部截断 |
| AC-102 VAD 真实帧长与边界 | 扩充 `VadSegmenterTest`（覆盖 Silero `512` / TEN `256` 帧长、静音临界点开口、`preRoll < minSpeech`、60s 连续硬切、音频拼接连续性断言、异常恢复） | 全部单测通过 |
| AC-103 声纹防污染与防漂移 | 扩充 `SpeakerClusterMatcherTest`（`NaN`/`Inf`/全零输入、永久声纹 20 次噪声命中不漂移、改名后不重号） | 全部单测通过 |
| AC-104 模型校验一致性 | 扩充 `ModelScannerTest`（0 字节 `.int8.onnx`、空 `tokenizer/`、`asrModelDir` 与 `asrModelType` 错配） | 全部单测通过 |
| AC-105 回归构建 | `powershell -ExecutionPolicy Bypass -File scripts/build.ps1 :app:testDebugUnitTest :app:assembleDebug` | 零错误通过 |
