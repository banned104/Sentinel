# Android_Record (Sentinel) 项目代理指南

本项目为纯原生 Kotlin + Jetpack Compose 开发的 Android 现场语音自动采集与离线转写应用（端侧 VAD + SenseVoice-Small 离线 ASR，本地 Disk-First 存储，后续按需扩展内网同步）。

## 项目工作流与约定入口

### 通用流程来源

通用流程统一引用本项目已安装的 `git-small-project-workflow` Skill；执行相关任务前读取 [SKILL.md](.agents/skills/git-small-project-workflow/SKILL.md)。
复杂任务记录按需参考 [task-records.md](.agents/skills/git-small-project-workflow/references/task-records.md)，本文件只维护项目级约定及必要入口。
不在本文件另抄一套设计检查、Git、验证、发布或收尾流程；最新用户指令和本文件明确规则按各自权限层级执行，既有授权在原适用范围内继续有效。

### 项目约定

| 项目项 | 当前约定 |
| --- | --- |
| 任务记录 | 项目根 `_scratch/YYYYMMDD-short-topic/`，使用 `Plan.md` 与 `Progress.md`；`_scratch/` 下 Markdown 记录纳入 Git 精确跟踪，临时文件、日志、模型与真实录音不提交；整体完成后同层加 `_done_` 前缀并核对入链 |
| CHANGELOG | 项目根 [CHANGELOG.md](CHANGELOG.md)，维护主题：`采集与切分`、`离线推理`、`存储与容灾`、`服务与告警`、`界面与配置`、`内网同步`、`工程与构建` |
| 债务 | 需要时在项目根维护 `TODO.md`（无债务时不建空文件） |
| 正式文档 | 项目根 [README.md](README.md) |
| 分支与提交 | `main -> 短期任务分支 -> 验证 -> main`，使用 `<type>(<scope>): <中文简述>`；精确暂存，禁止 `git add .` / `git add -A` |
| 版本权威来源 | [app/build.gradle.kts](app/build.gradle.kts) 中的 `versionCode` / `versionName`（当前 `1` / `0.1.0`） |
| 构建与验证 | `powershell -ExecutionPolicy Bypass -File scripts/build.ps1 :app:testDebugUnitTest :app:assembleDebug`（依赖本机 `local.properties` 指向 Android SDK）；真机安装与设备操作需明确授权 |

## 工程硬约束（MVP 与架构红线）

在编写或修改任何产品代码前，必须遵守以下硬规则：

1. **先跑通离线核心闭环，再接网络同步**：Phase 1 聚焦纯本地采集、切分、离线转写、防丢失和告警；在离线闭环经实测跑稳前，不引入内网上传逻辑。
2. **模型文件外置加载，不打进 APK**：VAD 与 SenseVoice-Small（int8，约 230MB）模型放置在设备外部私有目录 `Android/data/<pkg>/files/models/`，启动时校验文件存在性并通过 `sherpa-onnx` 文件路径方式加载（`assetManager = null`），严禁将大模型打包进 `assets/`。
3. **切分状态机强制纯单元测试**：`VadSegmenter` 与前置环形缓冲必须与 Android `Context`、`AudioRecord` 及 JNI 彻底解耦，通过接口注入帧级 VAD 判定，使用纯 JVM JUnit 测试覆盖 4 类边界条件（1.5s 预录不吞字、15–30s 停顿软切、30s 硬切 0.5s 重叠、短句 3–5s 超时收尾）。
4. **配置与代码解耦**：VAD 阈值、静音时长、15/30s 切分窗口、线程数、是否保留音频、后续内网 Endpoint 等参数统一通过可读写的 `config.json` 加载，支持现场热改，禁止写死在业务逻辑中。
5. **磁盘优先与串行推理**：音频采集线程与推理/上传线程物理隔离；采集边采边写 `.pcm.tmp` 落盘，严禁将未落盘音频缓存在内存中等待推理；ONNX 离线推理必须单线程串行执行（`numThreads` 限制为 2–4）以防 OOM 与温控杀进程。
6. **许可证边界**：`k2-fsa/sherpa-onnx` 为 Apache-2.0，可直接集成官方预编译 Android AAR（仅打包 `arm64-v8a`）；同级目录的 `Scrib` 仓库为 GPLv3，仅作工程思路参考，不得复制粘贴其源码。
