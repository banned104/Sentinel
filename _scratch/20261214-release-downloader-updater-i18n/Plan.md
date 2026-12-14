# Plan — GitHub Release 自动化、模型多源断点下载监控、应用内更新与全量双语化

- 任务 ID：`20261214-release-downloader-updater-i18n`
- 目标仓库：`https://github.com/banned104/Sentinel`
- 基线分支：`fix/p0-long-audio-asr-vad` -> `feat/release-updater-downloader-i18n`

## 核心架构决策

1. **GitHub Release 发布与签名（不打包/不重复上传模型）**
   - Release 仅上传已签名的 `arm64-v8a` Release APK + `SHA256SUMS.txt` + 发布说明。
   - `app/build.gradle.kts` 配置基于环境变量 / 本地未追踪 `keystore.properties` 的 `release` 签名，未提供密钥时安全回退无签名构建以免阻塞外部贡献者。
   - `.github/workflows/release.yml` 监听 `v*.*.*` Tag：自动下载并 SHA-256 校验 `sherpa-onnx.aar`、执行 `:app:testDebugUnitTest`、构建签名 Release APK 并自动发布 GitHub Release。
   - 提供 `scripts/generate-keystore.ps1` 与 `docs/RELEASE.md`。

2. **模型多源断点下载与实时监控（免解压散文件 + OkHttp 4.12 + WorkManager `dataSync`）**
   - 经实测，`sherpa-onnx` 全部 7 组核心模型均在 HuggingFace 官方仓库（`csukuangfj/*` / `csukuangfj2/*` / `TEN-framework/ten-vad`）提供**未打包散文件**及 LFS SHA-256，且 1:1 镜像于 `hf-mirror.com`（HTTP 200 实测通过）。
   - 相比下载 `.tar.bz2`，散文件下载具备**零双倍磁盘空间峰值、免手机端 bzip2 解压、按文件精确 HTTP Range (`206 Partial Content`) 断点续传**优势。
   - **网络环境自动探测（`NetworkMirrorResolver`）**：结合时区/地区初判 + 3 秒并发轻量 HEAD 探测 `hf-mirror.com` 与 `huggingface.co`（结果缓存 30 分钟），国内环境自动优先 `hf-mirror.com`，海外优先 `huggingface.co`，下载失败自动切源，并支持用户在设置页手动切换（自动 / 国内镜像 / 海外官方 / 自定义镜像前缀）。
   - **开源成熟技术栈**：采用 Maven Central 稳定维护的 `OkHttp 4.12.0` + 已集成的 `WorkManager 2.9.1`（Android 14/15/16 合规 `foregroundServiceType="dataSync"`），避免过时库（Fetch/OkDownload）在 API 35 触发前台服务崩溃。
   - **全链路监控**：`QUEUED -> CHECKING_SPACE -> CONNECTING -> DOWNLOADING -> VERIFYING -> INSTALLING -> INSTALLED / PAUSED / FAILED` 状态机，实时推送进度、网速、ETA、当前文件、活跃镜像源、磁盘预检、暂停/继续/取消、Wi-Fi 开关与静默通知栏进度条；下载至 `_staging/<id>/` 经 SHA-256 校验通过后原子移入 `models/`。

3. **应用内更新通知与一键下载安装**
   - 每日 `WorkManager` 静默检查 + 启动 24h 冷却检查 + 设置页手动检查 `banned104/Sentinel` 最新 GitHub Release（含国内防超时回退探测）。
   - 发现新版本推送低打扰通知与更新弹窗（展示版本号、变更日志、跳过该版本）。
   - 支持应用内直接断点下载 APK 到 `cache/updates/`、核对 `SHA256SUMS.txt`、通过 `FileProvider` + `REQUEST_INSTALL_PACKAGES` 唤起系统安装器（并保留浏览器打开兜底）。

4. **GitHub 英文主页与 App 完整双语模式（English / 简体中文）**
   - `README.md` 为英文主文档（顶部 `English | 简体中文` 主流切换栏），`README_zh-CN.md` 为简体中文文档。
   - App 内置标准 `res/values/strings.xml`（英文默认）+ `res/values-zh-rCN/strings.xml`（简体中文），配套 `AppLocaleManager` 与 `AppConfig.languageMode`（`system` / `en` / `zh`），支持应用内即时无重启切换并同步通知栏语言。

## 分波次实施计划

- **Wave 1-A**：CI 工作流（`release.yml`/`ci.yml`）、签名脚本、`docs/RELEASE.md`、`models-manifest.json`、英文 `README.md` 与中文 `README_zh-CN.md`。
- **Wave 1-B**：`download/` 与 `update/` 核心引擎 + 单元测试。
- **Wave 1-C**：`AppLocaleManager` + 全量 `res/values/strings.xml`（EN）与 `res/values-zh-rCN/strings.xml`（ZH-CN）。
- **Wave 2-D**：`build.gradle.kts` / `AndroidManifest.xml` / `file_paths.xml` / `proguard-rules.pro` / `AppConfig` / `SentinelApplication` / `MainActivity` / `MainViewModel` / Service 通知多语言接入。
- **Wave 2-E**：新建 `ModelHubScreen.kt` + `AppUpdateDialog.kt`，完成全量既有 UI 页面双语化与入口集成。
- **Wave 3**：全量单元测试 + Debug & Release R8 构建 + Hydrogen 跨模块回归复核 + 真机安装实测。
