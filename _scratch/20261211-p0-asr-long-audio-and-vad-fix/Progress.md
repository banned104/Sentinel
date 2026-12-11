# Progress — Plan 1（30s 长语音空文本根治与 VAD / ASR / 声纹核心修复）

- 关联计划：[Plan.md](Plan.md)
- 当前分支：`fix/p0-long-audio-asr-vad`（基于 `main` `7f1add9b`）
- 状态：**阶段完成（本地实现、57 项 JVM 单测与 Debug APK 构建全部通过；待授权真机部署后完成 60s+ 连续讲话实测验收）**

## 工作包进度

- [x] WP-1.1 长音频安全窗口分段解码（`AsrAudioWindowSplitter` + `SenseVoiceEngine`）、`TranscriptionWorker` 空文本 10s 子窗兜底、坏音频判 `FAILED`、取消回滚 `retryCount`（`ChunkDao.decrementRetry`）与消除重复读盘
- [x] WP-1.2 `VadSegmenter` 静音临界点开口防误切、`preRoll < minSpeech` 保启音、`HARD_LIMIT` 防静音幽灵段、`try/finally` 异常安全、复用 `FloatArray`；`SherpaVadAdapter` Silero v5 64-sample 上下文、16kHz 校验与 JNI 互斥锁
- [x] WP-1.3 `SpeakerAnalyzer` 懒加载 PyAnnote 消除空闲/短句双份声纹占用、200ms Turn padding、异常清理；`SpeakerClusterMatcher` 过滤 `NaN`/`Inf`/全零、冻结永久声纹质心、防同日改名撞号
- [x] WP-1.4 `ModelFiles`/`ModelScanner`/`SenseVoiceEngine`/`SentinelService` 统一多文件校验与类型自动纠偏；默认切分时长收敛至 `10s / 20s`；修复内置预设重置声纹配置与阈值矛盾
- [x] 单元测试补齐与 `:app:testDebugUnitTest :app:assembleDebug` 全量验证通过
- [ ] 真机 45s~90s 连续讲话实测验收（待用户授权执行 `scripts/deploy-phone.ps1` 后完成归档）

## 验收与检查记录

| 验收编号 | 检查项 | 状态 | 证据 |
| --- | --- | --- | --- |
| AC-101 | 30s+ 长语音安全切窗（JVM） | **已通过** | `AsrAudioWindowSplitterTest` 5/5 通过（覆盖 30.016s Fun-ASR-Nano 切分、谷底切点、重叠去重拼接、非静音判定） |
| AC-101 (真机) | 真机 45s~90s 连续朗读 | **未执行** | 遵守设备操作授权边界，待用户授权部署真机验证 |
| AC-102 | VAD 真实帧长与边界 | **已通过** | `VadSegmenterTest` 12/12 通过（新增 Silero 512 静音临界点开口、TEN 256 `preRoll=0` 保启音、尾部静音硬切、异常恢复） |
| AC-103 | 声纹防污染与防漂移 | **已通过** | `SpeakerClusterMatcherTest` 6/6 通过（新增 `NaN`/`Inf`/全零拒绝、永久声纹 20 次噪声命中零漂移、同日改名不重号） |
| AC-104 | 模型校验一致性 | **已通过** | `ModelScannerTest` 7/7 通过（新增空 tokenizer 目录拒绝、0 字节 `.int8.onnx` 自动回退有效 `.onnx`、`resolvedAsrModelType`） |
| AC-105 | 回归构建与全量单测 | **已通过** | `2026-12-11` 执行 `powershell -ExecutionPolicy Bypass -File scripts/build.ps1 :app:testDebugUnitTest :app:assembleDebug`，11 个测试集共 57 tests 全部通过（0 failures, 0 errors），Debug APK 编译打包成功 |

## 变更日志

- `2026-12-11`：完成代码审查与 `sherpa-onnx` C++ 源码定位，建立计划。
- `2026-12-11`：在分支 `fix/p0-long-audio-asr-vad` 完成 WP-1.1 ~ WP-1.4 实现、新增 13 项单元测试并全量通过 57 项单测与 Debug APK 构建，同步更新 `CHANGELOG.md`。
