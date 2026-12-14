# Progress — GitHub Release 自动化、模型多源断点下载监控、应用内更新与全量双语化

- 关联计划：[Plan.md](Plan.md)
- 状态：`IN_PROGRESS`（本地全部开发、单测、Debug & Release R8 构建与 Hydrogen 跨模块复核均已通过，待真机实测验收）

## 阶段进度

- [x] 仓库现状盘点、全量模型 HuggingFace/`hf-mirror.com` HTTP 200 直链与 SHA-256 实测核验
- [x] Wave 1-A：Release CI（`ci.yml`/`release.yml`）、`generate-keystore.ps1`、`docs/RELEASE.md`、`models-manifest.json` 与双语 `README.md`/`README_zh-CN.md`
- [x] Wave 1-B：网络环境测速（`NetworkMirrorResolver`）、OkHttp 4.12 + WorkManager 2.10 `dataSync` 断点续传下载与监控引擎、GitHub Releases 应用内更新与安装引擎 + MockWebServer 单元测试
- [x] Wave 1-C：`AppLocaleManager` 与 650 条 1:1 对应的英文/简体中文 `strings.xml`
- [x] Wave 2-D：Gradle 依赖与 Release 签名、Manifest 权限与 `dataSync` 声明、ProGuard、`AppConfig`、`SentinelApplication`、`MainActivity`、`MainViewModel` 及服务通知双语接线
- [x] Wave 2-E：新建 `ModelHubScreen` 与 `AppUpdateDialog`，集成改造 `MainScreen` 与 `SettingsSheet` 全量双语化
- [x] Wave 2-F：完成剩余 7 个既有 Compose UI 页面全量双语迁移
- [x] Wave 3（本地）：全量验证 + Hydrogen 对抗复核与 8 处竞态/体验细节修复（含 `runId`+`Mutex`、`computeSha256Suspend`、`configChanges` 防切语言重建弹窗、`SHA256SUMS.txt` 严格校验、WorkManager 2.10.0 与 Worker 通知双语化）

## 验证证据

- 命令：`scripts/build.ps1 :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease --console=plain`
- 结果：`BUILD SUCCESSFUL`（13 个测试套件、80 项测试、0 失败 / 0 错误；`lintVitalRelease`、`minifyReleaseWithR8`、`shrinkReleaseRes` 全部通过）。
- 待验收：真机体验模型下载中心测速/断点续传/暂停恢复、切换 English/简体中文即时刷新、应用内检查更新提示与通知栏进度监控。

## 变更日志

- `2026-12-14`：实测验证全部 8 组核心模型在 `hf-mirror.com` 与 `huggingface.co` 的未打包散文件直链与 SHA-256，创建特性分支 `feat/release-updater-downloader-i18n` 与实施计划。
- `2026-12-14`：经两波 6 个并行 Hydrogen 子代理完成全部实施，通过 Hydrogen 上线前对抗复核并修复 8 项竞态与细节后，全量 80 项单元测试与 Debug/Release R8 构建通过。
