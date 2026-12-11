# Plan 4（P2 中优）：安全边界收紧、UI 架构解耦与交互体验打磨

任务 ID：`20261211-p2-ui-security-and-ux`
总路线图：[20261211-remediation-roadmap/Plan.md](../20261211-remediation-roadmap/Plan.md)
当前状态：[Progress.md](Progress.md)

---

## 一、背景与要解决的核心问题

解决安全暴露、UI 闪退、交互状态撕裂、性能卡顿以及长期可维护性障碍：
1. `FileProvider` 配置 `path="."` 暴露整个外部目录（含明文 `authToken` 的 `config.json` 与原始录音）；
2. `TextViewerScreen` 一键复制最大 512KB 文本易触发 `TransactionTooLargeException` 闪退，且有 UTF-8 截断乱码、`SelectionContainer` 复用异常和行号错位；
3. Release 构建 `isMinifyEnabled = false` 且 `proguard-rules.pro` 严重残缺；
4. 内置预设在「预设管理」与「设置」入口行为矛盾（前者会静默关掉声纹并把阈值降到 `0.48f`）；设置页默认覆写自定义预设；
5. `WavAudioPlayer` 跨线程竞态、主线程同步 `prepare()`、异常 `MediaPlayer` 泄漏及外放回声自录回环；
6. 跨零点自动切日破坏用户多选上下文、时区变更不刷新、标签组导出丢失跨日片段、主线程同步磁盘 IO、搜索无防抖、主题切换子页面对比度错乱；
7. `MainViewModel` 膨胀为 561 行上帝类，`MainScreen` 采用非可恢复 early-return 伪导航。

---

## 二、修复目标与范围

### WP-4.1：安全边界加固与 Release ProGuard 完善（P0）
- **收紧 `FileProvider` 白名单与路径校验**（`app/src/main/res/xml/file_paths.xml`、`MainViewModel.kt`）：
  - 删除 `<external-files-path name="config" path="." />`；若需分享 WAV 显式声明 `<external-files-path name="audio" path="queue/pending/" />`；
  - `exportFileIntent` / `openFileExternallyIntent` 前强校验 `file.canonicalPath` 位于允许导出的白名单目录；
  - 将 `authToken` 等敏感凭据迁移至内部加密存储（Android Keystore / `EncryptedSharedPreferences`）。
- **Release 构建混淆与规则补全**（`app/build.gradle.kts`、`app/proguard-rules.pro`）：
  - Release 开启 `isMinifyEnabled = true` 与 `isShrinkResources = true`；
  - 补充 `kotlinx.serialization`（`AppConfig`、`CapturePreset`、`TranscriptRecord`、`AnnotationRecord`）、Room 实体/DAO、`-keepattributes SourceFile,LineNumberTable` 完整规则并实测 Release 包启动与序列化。

### WP-4.2：修复 `TextViewerScreen` 闪退/乱码与 `WavAudioPlayer` 线程安全（P0/P1）
- **`TextViewerScreen.kt`**：
  - 限制一键复制到剪贴板的字节上限（如 `<= 128 KB`，超限引导走「分享文件」），并对 `clipboard.setText` 包裹 `runCatching` 防 `TransactionTooLargeException`；
  - 按 UTF-8 续字节边界（`0x80..0xBF`）对齐 `RandomAccessFile.seek` 偏移消除 `` 乱码；
  - 移除包裹整个 `LazyColumn` 的 `SelectionContainer`（改单条长按复制）；为每行绑定原始 `lineNumber` 作稳定 `key` 修复搜索后行号错位。
- **`WavAudioPlayer.kt` & 声学回环防护**：
  - 统一在主线程/串行锁保护生命周期（消除 `cleanOldAudio` IO 线程并发 `stop()` 竞态）；
  - `setDataSource`/`prepare` 异常路径显式 `runCatching { player.release() }` 杜绝解码器/FD 泄漏；
  - 改用 `prepareAsync()`（或 IO prepare），补充 `AudioFocus` 与 `ACTION_AUDIO_BECOMING_NOISY` 拔耳机自动暂停；轮询退出同步 `_state`；
  - 正在录制且外放回放时给出提示或临时静音/暂停采集防止“外放 -> 麦克风再录 -> 再转写”声学回环污染。

### WP-4.3：预设/设置一致化、过渡状态与时间线交互修复（P1）
- **预设与热重载交互**（`PresetStore.kt`、`SettingsSheet.kt`、`MainScreen.kt`、`MainViewModel.kt`、`SentinelState.kt`）：
  - `CapturePreset.applyTo` 在 `isBuiltIn == true` 时仅覆盖预设明确声明的核心参数，不重置用户的 `speakerMode` 与 `speakerSimilarityThreshold`（与 `SettingsSheet` 和 `matches()` 统一）；
  - `SettingsSheet` 的 `syncActivePresetOnSave` 默认改为 `false`；保存前阻断指向缺失模型的配置提交；
  - 区分轻量配置更新（如 `themeMode`/`keepAudio`/`autoStartOnBoot`）与引擎级重载，避免无谓销毁 ASR/VAD 导致漏录空窗；
  - 增加 `CaptureState.STARTING` 过渡态消除模型加载数秒期间的“按钮仍显示未开始”假象；
  - `MainViewModel` 配置与预设写操作使用 `Mutex` 串行化防竞态覆盖。
- **时间线、跨零点、搜索与文件管理**（`MainScreen.kt`、`TimelineTab.kt`、`MainViewModel.kt`、`FileManagerScreen.kt`）：
  - 跨零点时若用户正在多选（`selectionMode`）或浏览非顶部位置，保留当前视图并弹出“已跨入新的一天，点击切换”横幅，不再强行清空勾选；将 `ZoneId` 纳入状态流响应时区变更；
  - `onExportTagGroup` 改为通过 `tagDao.getChunkIdsForGroup` + `chunkDao.getChunksByIds` 从数据库查完整片段，修复跨日/筛选状态下导出漏数据；
  - 消除 `MainViewModel` 构造与 Composable 主线程磁盘 IO（`File.exists/length/listFiles` 全部移至 IO 协程预处理）；
  - 为 `searchQuery` 增加 `debounce(300)`、UI 显式提示 200 条上限（或接入 Paging），将 `observeAllChunkBadges` 改为按可见范围订阅，将 `buildConversationBlocks` 下沉 `Dispatchers.Default`；
  - `FileManagerScreen` 补充可控删除能力（删 WAV 同步清库，禁删活跃 DB）；移除终端 UI 中的 `scripts/push-models.ps1` / `adb` 硬编码提示，提供基于 SAF 的应用内模型导入入口。

### WP-4.4：主题一致性、冷启动防闪白与 UI 架构渐进解耦（P2）
- **主题与冷启动**（`SentinelTheme.kt`、`themes.xml`、`values-night/themes.xml`）：
  - `SentinelTheme` 提供 `LocalIsDarkTheme` `CompositionLocal`，替换 5 个子页面所有裸调 `isSystemInDarkTheme()`；
  - 新增 `res/values-night/themes.xml` 消除深色模式冷启动白屏闪烁。
- **架构拆分与导航重构**（`MainViewModel.kt`、`MainScreen.kt`、`MetricsCharts.kt`）：
  - 按域拆分 `MainViewModel` 为 `CaptureViewModel`、`TimelineViewModel`、`DashboardViewModel`、`SettingsViewModel`，收敛 19 个零散 `StateFlow` 为页面级 `UiState` + `SharedFlow` `UiEvent`；
  - 将状态收集下沉到各 Tab，图表 `Canvas` 使用 `Modifier.drawWithCache` 缓存几何路径；
  - `MainScreen` 引入 `navigation-compose`（或 `rememberSaveable` 返回栈）替代 early-return 伪导航，支持屏幕旋转与进程重建恢复。

---

## 三、验证与验收标准

| 验收项 | 验收方式 | 预期结果 |
| --- | --- | --- |
| AC-401 FileProvider 安全 | 单元测试校验非白名单路径（`config.json`）被拒绝导出 | 抛出安全异常，外部无法通过 FileProvider 读取配置与敏感凭据 |
| AC-402 Release 混淆实测 | 构建 `assembleRelease`（开启 minify）并真机启动全链路验证 | JSON 配置/预设/Room/sherpa-onnx JNI 均正常运行，堆栈保留行号 |
| AC-403 文本查看器与播放器 | 打开 >1MB 日志点击复制 + 播放损坏 WAV + 播放中清理旧音频 | 无 `TransactionTooLargeException`、无乱码、无并发崩溃与 FD 泄漏 |
| AC-404 主题与预设一致性 | 系统浅色 + App 深色切换全页面巡检；两入口应用内置预设 | 所有页面配色对比度正常、无闪白；声纹模式与阈值不被意外重置 |
| AC-405 性能与跨零点 | 模拟 23:59 多选跨 00:00；StrictMode 检测主线程磁盘 IO | 多选上下文不丢失；零主线程磁盘 IO 违规 |
