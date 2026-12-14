[English](README.md) | **简体中文**

<div align="center">

<img src="docs/assets/sentinel-icon.png" alt="Sentinel Icon" width="148" />

# Sentinel (Android_Record)

**纯本地、全离线、全天候运行的 Android 现场语音自动采集、转写与说话人声纹记录仪**

[![Release](https://img.shields.io/github/v/release/banned104/Sentinel?include_prereleases&label=Release&color=00A86B)](https://github.com/banned104/Sentinel/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![sherpa-onnx](https://img.shields.io/badge/ASR%20%2F%20VAD-sherpa--onnx-00A86B)](https://github.com/k2-fsa/sherpa-onnx)
[![ABI](https://img.shields.io/badge/ABI-arm64--v8a-555555)](#开发者快速开始)
[![License: MIT](https://img.shields.io/badge/License-MIT-F59E0B.svg)](LICENSE)

</div>

---

## 隐私声明

> **100% 本地离线录音与转写**：所有麦克风采集、VAD 人声切分、语音识别（ASR）、说话人声纹提取以及 `.wav` / `.jsonl` 存储均在手机端本地离线完成。
> 应用申请网络权限 **仅用于** 可选的 [GitHub Releases](https://github.com/banned104/Sentinel/releases) 版本更新检查与开源 ONNX 模型下载（HuggingFace / `hf-mirror.com`），**您的录音文件与转写文本永不上传至任何服务器。**

---

## 界面预览

<div align="center">
<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/assets/screenshot-capture.png" alt="采集主控台" width="260" /><br />
      <sub><b>采集主控台</b> · 低功耗监听、脉冲状态与实时出字</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/assets/screenshot-dashboard.png" alt="资源与存储看板" width="260" /><br />
      <sub><b>资源与存储看板</b> · PSS 内存/电量趋势与 RTF 监控</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/assets/screenshot-settings.png" alt="设置与模型热切换" width="260" /><br />
      <sub><b>设置与预设中心</b> · 自定义预设与多模型无缝热切换</sub>
    </td>
  </tr>
</table>
</div>

---

## 普通用户快速上手（无需电脑与 ADB）

1. **下载安装 APK**：前往 [GitHub Releases](https://github.com/banned104/Sentinel/releases) 下载最新 `Sentinel-v*-arm64-v8a.apk` 并安装到 `arm64-v8a` Android 手机（Android 8.0+ / API 26+）。
2. **应用内一键下载模型**：打开 App 进入 **「模型下载中心」**。
   - 点一下即可下载推荐基础组合（**Silero VAD v5** + **SenseVoice-Small INT8**），也可按需下载更高精度的 ASR 与说话人声纹模型。
   - 内置自动网络探测：国内自动走 `hf-mirror.com` 镜像、海外直连 HuggingFace，支持 HTTP `Range` 断点续传、实时网速/进度/ETA 监控与 SHA-256 完整性校验。
3. **授予权限并开始监听**：按提示允许麦克风与通知权限（建议在国产 ROM 中关闭电池优化），点击 **「开始监听」** 即可。
4. **应用内版本更新**：支持直接检查 [GitHub Releases](https://github.com/banned104/Sentinel/releases) 新版本并一键下载安装。

---

## 核心特性

- **100% 端侧离线推理，APK 精简轻量**：基于 [`sherpa-onnx`](https://github.com/k2-fsa/sherpa-onnx)（仅打包 `arm64-v8a`），大模型外置存放于 `Android/data/<pkg>/files/models/`，不打进 APK；单线程串行推理（`1–4` 核可调），有效防止 OOM 与温控杀进程。
- **内置模型下载中心 + 多模型无缝热切换**：
  - 自动探测镜像源（`hf-mirror.com` / `huggingface.co`）、断点续传、实时网速与 SHA-256 校验（模型目录清单见 [`models-manifest.json`](models-manifest.json)）。
  - 在右上角「设置」中集中切换 ASR、VAD 与声纹模型，内置精度/速度/内存分级提示，保存后后台无缝热重载，无需手动重启监听。
- **长语音安全分段解码 & 原生防崩保护**：
  - **安全窗口分段解码（`AsrAudioWindowSplitter`）**：自动按模型安全窗口对 >30s 连续长语音分段解码并做边界去重拼接（Fun-ASR-Nano 15s / Qwen3-ASR 20s / SenseVoice 25s），配合 10s 子窗自愈重试，彻底解决长对话返回空文本的问题。
  - **PyAnnote 10s 单窗防崩**：针对 `sherpa-onnx` v1.13.0 PyAnnote 在 >10s 多块聚类路径触发原生 `SIGSEGV` 的隐患，强制以 `<= 10.0s` 单窗独立推理并跨窗归并相邻同说话人片段。
- **3 分钟空闲自动卸载模型**：连续静默 3 分钟或收到系统 `onTrimMemory` 内存紧张回调时自动卸载重型 ASR 与声纹模型（`modelsUnloadedIdle` 状态指示），显著降低常驻内存占用、规避 LMKD 查杀。
- **低功耗 VAD 智能切片（`VadSegmenter`）**：
  - 支持 **Silero VAD v5** 与 **TEN VAD**，并可切换麦克风音频源（`VOICE_RECOGNITION` / `UNPROCESSED` / `MIC`）。
  - 1.5s 前置环形缓冲防吞字、连续人声防抖起录、15–30s 遇静音软切、30s 硬切保留 0.5s 重叠防跨段丢字、短句静音自动收尾。
- **免手动录入的说话人声纹识别（策略 C）**：
  - 支持 **关闭 / 轻量模式（整段识别）/ 进阶模式（PyAnnote 段内多人轮流切分）**。
  - 支持 **3D-Speaker ERes2NetV2 (200k 中文)** 与 **CAM++ (200k 中英双语)** 等进阶声纹模型；未命名说话人按天自动编号，点击任意标签改名即升级为永久声纹、跨天自动认出，并在独立「声纹库管理」页集中维护。
- **Disk-First 容灾防丢失**：
  - 边采边写 `queue/recording/*.pcm.tmp`（每秒 `flush`），封包原子重命名为 `queue/pending/*.wav` 入 Room 状态机；异常断电/强杀重启后自动扫描恢复孤儿录音。
  - 转写结果按天追加写入 `transcripts/YYYY-MM-DD.jsonl`（带 `fsync`）；原生崩溃重试前先落盘计数，自动跳过异常切分防止重启死循环。
- **24x7 保活与 `ApplicationExitInfo` 退出诊断**：
  - `ForegroundService(microphone)` + `PARTIAL_WAKE_LOCK` + 开机自启、`KeepAliveWorker`（WorkManager 15 分钟巡检）、麦克风抢占自动恢复、音频假死看门狗、API 30+ `ApplicationExitInfo` 中文死因归因（`ExitReasonTracker`）与按天轮转日志/崩溃捕获。
- **时间线、标注、文件工作台与双语界面**：
  - **倒序时间线 + 跨日自动切换**：默认展示当天最新记录，跨过 00:00 自动联动日历与内容容器切至新一天；支持可折叠月历热力图、缩小快选/放大明细双视图、全局搜索、WAV 原声回放、长按连选打场景标签与合并导出纯文本。
  - **独立文件管理 + 内置文本查看器**：按分类/体积/时间浏览所有本地文件，支持 `.jsonl` 阅读模式/原始模式切换、页内搜索、音频试听与分享；支持自定义场景预设（`presets.json`）及 **English / 简体中文** 双语切换。

---

## 支持的端侧模型

| 类别 | 模型 | 推荐等级 | 特点与适用场景 |
| --- | --- | --- | --- |
| **ASR 语音识别** | **SenseVoice-Small (INT8)** | 轻量推荐 · 极速 | 中英粤日韩多语种、体积小（~228MB）、RTF 极低最省电 |
| **ASR 语音识别** | **Fun-ASR-Nano-2512 (INT8)** | 高精度推荐 | 通义新一代端侧大模型，中文口语、中英混说、标点与抗噪表现均衡 |
| **ASR 语音识别** | **Qwen3-ASR-0.6B (INT8)** | 高精度旗舰 | 长句语义理解与专有名词识别强，建议搭配 3–4 核推理 |
| **ASR 语音识别** | **Paraformer (INT8)** | 中文均衡 | 普通话识别稳定、内存占用适中 |
| **VAD 人声检测** | **Silero VAD v5** / **TEN VAD** | 稳健推荐 / 低延迟 | Silero 抗误触发稳定；TEN VAD 16ms 帧长响应更快 |
| **说话人声纹** | **ERes2NetV2 (200k 中文)** / **CAM++ (200k 中英)** | 中文最强 / 双语快 | 搭配 **PyAnnote Segmentation 3.0** 实现段内多人切分 |

---

## 开发者快速开始

### 1. 环境准备与下载 `sherpa-onnx` AAR

首次构建可运行脚本配置工具链（默认安装至 `D:\AllSoftwares\`）并拉取经 SHA-256 校验的预编译 `sherpa-onnx` Android AAR（`v1.13.0`）：

```powershell
powershell -ExecutionPolicy Bypass -File scripts/setup-toolchain.ps1
powershell -ExecutionPolicy Bypass -File scripts/download-sherpa-onnx.ps1
```

### 2. 编译与单元测试

```powershell
powershell -ExecutionPolicy Bypass -File scripts/build.ps1 :app:testDebugUnitTest :app:assembleDebug
```

产物路径：`app/build/outputs/apk/debug/app-debug.apk`（仅含 `arm64-v8a`）。

### 3. 一键部署至手机并推送外置模型（ADB 调试可选）

外置模型不打进 APK，会自动下载缓存并增量推送至 `/sdcard/Android/data/com.sentinel.recorder.debug/files/models/`（Release 版去掉 `.debug`）：

```powershell
# 编译、覆盖安装（保留模型与历史记录）并拉起 App
powershell -ExecutionPolicy Bypass -File scripts/deploy-phone.ps1 -RunTests

# 推送基础模型（Silero VAD + SenseVoice）+ TEN VAD + Fun-ASR-Nano + 进阶声纹模型
powershell -ExecutionPolicy Bypass -File scripts/push-models.ps1 -IncludeTenVad -IncludeFunAsrNano -IncludeSpeaker
```

<details>
<summary><b>外置模型目录结构（展开查看）</b></summary>

```text
Android/data/com.sentinel.recorder.debug/files/models/
├── silero_vad.onnx               # Silero VAD v5
├── ten-vad.onnx                  # TEN VAD（可选）
├── sense-voice/
│   ├── model.int8.onnx           # SenseVoice-Small int8
│   └── tokens.txt
├── funasr-nano/                  # Fun-ASR-Nano-2512 int8（可选）
│   ├── encoder_adaptor.int8.onnx
│   ├── llm.int8.onnx
│   ├── embedding.int8.onnx
│   └── Qwen3-0.6B/
├── qwen3-asr/                    # Qwen3-ASR-0.6B int8（可选）
│   ├── conv_frontend.onnx
│   ├── encoder.int8.onnx
│   ├── decoder.int8.onnx
│   └── tokenizer/
└── speaker/                      # 说话人声纹模型（可选）
    ├── eres2netv2.onnx           # 3D-Speaker ERes2NetV2 (200k 中文)
    ├── campplus.onnx             # 3D-Speaker CAM++ (200k 中英双语)
    └── segmentation.onnx         # PyAnnote Segmentation 3.0
```

</details>

---

## 常用真机调试与发版脚本（ADB + scrcpy）

所有真机脚本自动探测 `adb` 与 `scrcpy`（支持环境变量 `ADB` / `SCRCPY_DIR` 覆盖），并强制 `scrcpy` 复用同一份 `adb.exe` 防止断连：

| 脚本 | 用途 | 常用示例 |
| --- | --- | --- |
| `scripts/deploy-phone.ps1` | 一键编译、覆盖安装（保留数据与模型）并拉起 App | `powershell -ExecutionPolicy Bypass -File scripts/deploy-phone.ps1 -Scrcpy` |
| `scripts/push-models.ps1` | 下载缓存并增量推送 VAD / ASR / 声纹模型 | `powershell -ExecutionPolicy Bypass -File scripts/push-models.ps1 -IncludeFunAsrNano -IncludeSpeaker` |
| `scripts/generate-keystore.ps1` | 在仓库外生成 Release `.jks` 签名密钥并输出 CI Secrets 指引 | `powershell -ExecutionPolicy Bypass -File scripts/generate-keystore.ps1` |
| `scripts/scrcpy.ps1` | 一键投屏控制手机（默认 `--no-audio` 不干扰麦克风） | `powershell -ExecutionPolicy Bypass -File scripts/scrcpy.ps1 -StayAwake` |
| `scripts/pull-transcripts.ps1` | 拉取手机端 `.jsonl` 转写记录至 `_local_pulls/` | `powershell -ExecutionPolicy Bypass -File scripts/pull-transcripts.ps1` |
| `scripts/pull-logs.ps1` | 拉取手机端运行日志与崩溃日志 | `powershell -ExecutionPolicy Bypass -File scripts/pull-logs.ps1` |
| `scripts/watch-logs.ps1` | 过滤查看 Sentinel 各模块实时日志与堆栈 | `powershell -ExecutionPolicy Bypass -File scripts/watch-logs.ps1 -Clear` |

---

## 文档与工程入口

- **发版与签名指南**：[docs/RELEASE.md](docs/RELEASE.md)
- **用户使用与调参手册**：[docs/USER_GUIDE.md](docs/USER_GUIDE.md)
- **远程模型清单**：[models-manifest.json](models-manifest.json)
- **变更记录**：[CHANGELOG.md](CHANGELOG.md)
- **工程与协作规范**：[AGENTS.md](AGENTS.md)

## 致谢与开源许可

- 离线语音识别、VAD 与声纹推理引擎基于 [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx)（Apache-2.0）。
- 本项目源码采用 [MIT License](LICENSE) 开源。
