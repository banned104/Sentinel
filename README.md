**English** | [简体中文](README_zh-CN.md)

<div align="center">

<img src="docs/assets/sentinel-icon.png" alt="Sentinel Icon" width="148" />

# Sentinel (Android_Record)

**100% local, privacy-first, 24/7 Android field audio capture, offline ASR transcription & speaker diarization recorder**

[![Release](https://img.shields.io/github/v/release/banned104/Sentinel?include_prereleases&label=Release&color=00A86B)](https://github.com/banned104/Sentinel/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![sherpa-onnx](https://img.shields.io/badge/ASR%20%2F%20VAD-sherpa--onnx-00A86B)](https://github.com/k2-fsa/sherpa-onnx)
[![ABI](https://img.shields.io/badge/ABI-arm64--v8a-555555)](#quick-start-for-developers)
[![License: MIT](https://img.shields.io/badge/License-MIT-F59E0B.svg)](LICENSE)

</div>

---

## Privacy Commitment

> **Zero Telemetry & 100% On-Device Audio Processing**: All microphone capture, VAD segmentation, speech recognition (ASR), speaker embedding extraction, and `.wav` / `.jsonl` storage run completely offline on your phone.
> Network permissions are used **strictly** for optional in-app [GitHub Releases](https://github.com/banned104/Sentinel/releases) update checks and downloading open-source ONNX models from HuggingFace / `hf-mirror.com`. **Your audio recordings and transcripts never leave your device.**

---

## Screenshots

<div align="center">
<table>
  <tr>
    <td align="center" width="33%">
      <img src="docs/assets/screenshot-capture.png" alt="Capture Console" width="260" /><br />
      <sub><b>Capture Console</b> · Low-power VAD listening, pulse status & live transcripts</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/assets/screenshot-dashboard.png" alt="Resource & Storage Dashboard" width="260" /><br />
      <sub><b>Resource & Storage Dashboard</b> · PSS memory/battery charts & RTF metrics</sub>
    </td>
    <td align="center" width="33%">
      <img src="docs/assets/screenshot-settings.png" alt="Settings & Model Hot-Swap" width="260" /><br />
      <sub><b>Settings & Presets</b> · Custom presets & seamless model hot-swapping</sub>
    </td>
  </tr>
</table>
</div>

---

## Get Started (End Users — No PC or ADB Required)

1. **Install the APK**: Download the latest `Sentinel-v*-arm64-v8a.apk` from [GitHub Releases](https://github.com/banned104/Sentinel/releases) and install it on your `arm64-v8a` Android device (Android 8.0+ / API 26+).
2. **Download Models In-App**: Open Sentinel and go to the **Model Download Center**.
   - Tap once to download the recommended lightweight bundle (**Silero VAD v5** + **SenseVoice-Small INT8**), or pick higher-accuracy ASR and speaker diarization models on demand.
   - Sentinel automatically probes your network and selects `hf-mirror.com` in mainland China or `huggingface.co` globally, with HTTP `Range` resumable downloads, real-time speed/progress/ETA monitoring, and SHA-256 verification.
3. **Grant Permissions & Start Listening**: Allow Microphone and Notification permissions (disable battery optimization if prompted by OEM ROMs) and tap **Start Listening**.
4. **Stay Updated In-App**: Check for new versions directly inside the app via [GitHub Releases](https://github.com/banned104/Sentinel/releases) with one-tap APK download and install.

---

## Key Features

- **100% On-Device Inference & Lightweight APK**: Powered by [`sherpa-onnx`](https://github.com/k2-fsa/sherpa-onnx) (`arm64-v8a`). Large ONNX models are stored externally in `Android/data/<pkg>/files/models/` rather than bundled inside the APK, and inference runs serially on `1–4` configurable CPU threads to prevent OOM and thermal throttling.
- **Built-In Model Download Center & Seamless Hot-Swap**:
  - Automatic mirror selection (`hf-mirror.com` / `huggingface.co`), HTTP `Range` resume, live speed/ETA display, and SHA-256 checksum validation (catalog tracked in [`models-manifest.json`](models-manifest.json)).
  - Switch ASR, VAD, and speaker models from **Settings** with accuracy/speed/memory badges and live background reload—no manual restart needed.
- **Long-Speech Safe Decoding & Native Crash Guards**:
  - **Windowed ASR Decoding (`AsrAudioWindowSplitter`)**: Automatically chunks continuous >30s speech into model-safe windows (Fun-ASR-Nano 15s, Qwen3-ASR 20s, SenseVoice 25s) with overlap deduplication and 10s sub-window fallback retries—eliminating empty transcripts on long meetings.
  - **PyAnnote 10s Single-Window Guard**: Runs PyAnnote Segmentation 3.0 in `<= 10.0s` windows and merges adjacent same-speaker segments across windows, preventing upstream `SIGSEGV` crashes in `sherpa-onnx` v1.13.0 multi-chunk clustering.
- **3-Minute Idle Model Unload**: Automatically unloads heavy ASR and speaker models after 3 minutes of silence (and responds to `onTrimMemory`) to keep background RAM minimal and avoid Android LMKD kills.
- **Low-Power VAD Segmentation (`VadSegmenter`)**:
  - Supports **Silero VAD v5** and **TEN VAD** with selectable microphone sources (`VOICE_RECOGNITION` / `UNPROCESSED` / `MIC`).
  - 1.5s pre-roll ring buffer prevents clipped starts; speech debounce, 15–30s silence soft-cut, 30s hard-cut with 0.5s overlap, and short-utterance timeout flushing.
- **Zero-Enrollment Speaker Diarization (Strategy C)**:
  - Modes: **Off / Lightweight (segment-level) / Advanced (PyAnnote in-segment multi-speaker split)**.
  - Supports **3D-Speaker ERes2NetV2 (200k Chinese)** and **CAM++ (200k ZH/EN)**. Unnamed speakers get daily auto-IDs; renaming any tag promotes it to a persistent voiceprint recognized across days in **Speaker Library**.
- **Disk-First Crash Resilience**:
  - Streams audio to `queue/recording/*.pcm.tmp` (flushed every second), atomically seals to `queue/pending/*.wav` in Room, and recovers orphaned recordings after power loss or force-stop.
  - Appends transcripts daily to `transcripts/YYYY-MM-DD.jsonl` with `fsync`, persists retry counts before JNI calls, and isolates corrupted chunks.
- **24/7 Keep-Alive & Exit Diagnostics**:
  - `ForegroundService(microphone)` + `PARTIAL_WAKE_LOCK`, `BootReceiver` auto-recovery, `KeepAliveWorker` (15-min WorkManager patrol), audio stall watchdog, microphone preemption recovery, and API 30+ `ApplicationExitInfo` diagnostics (`ExitReasonTracker`).
- **Reverse-Chronological Timeline, File Workbench & Bilingual UI**:
  - Reverse-chronological timeline with automatic midnight day switching, collapsible monthly heatmap, zoomed summary/detail views, global search, WAV playback, multi-select scene tagging & text export.
  - Built-in **File Manager** & **Text Viewer** (`.jsonl` reading/raw mode, in-page search, WAV audition), custom scenario presets (`presets.json`), and **English / 简体中文** language toggle.

---

## Supported On-Device Models

| Category | Model | Tier | Notes & Use Cases |
| --- | --- | --- | --- |
| **ASR** | **SenseVoice-Small (INT8)** | Recommended · Fast | ZH/EN/Yue/JA/KO multilingual, compact (~228 MB), lowest RTF & battery usage |
| **ASR** | **Fun-ASR-Nano-2512 (INT8)** | High Accuracy | Strong colloquial Mandarin, code-switching, punctuation & noise robustness |
| **ASR** | **Qwen3-ASR-0.6B (INT8)** | Flagship Accuracy | Strong long-context semantics & proper nouns; recommended with 3–4 threads |
| **ASR** | **Paraformer (INT8)** | Balanced ZH | Stable Mandarin recognition with moderate memory footprint |
| **VAD** | **Silero VAD v5** / **TEN VAD** | Recommended / Low-Latency | Silero resists false triggers; TEN VAD offers 16ms frame responsiveness |
| **Speaker** | **ERes2NetV2 (200k ZH)** / **CAM++ (200k ZH/EN)** | Best ZH / Bilingual | Pairs with **PyAnnote Segmentation 3.0** for intra-segment speaker turns |

---

## Quick Start (For Developers)

### 1. Set Up Toolchain & Download `sherpa-onnx` AAR

First-time setup installs local toolchain dependencies (default `D:\AllSoftwares\`) and downloads the verified prebuilt `sherpa-onnx` Android AAR (`v1.13.0`):

```powershell
powershell -ExecutionPolicy Bypass -File scripts/setup-toolchain.ps1
powershell -ExecutionPolicy Bypass -File scripts/download-sherpa-onnx.ps1
```

### 2. Run Unit Tests & Build Debug APK

```powershell
powershell -ExecutionPolicy Bypass -File scripts/build.ps1 :app:testDebugUnitTest :app:assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk` (`arm64-v8a` only).

### 3. Deploy to Device & Push Models via ADB (Optional)

External models are stored at `/sdcard/Android/data/com.sentinel.recorder.debug/files/models/` (omit `.debug` for Release builds):

```powershell
# Build, upgrade-install (preserving models & history), and launch Sentinel
powershell -ExecutionPolicy Bypass -File scripts/deploy-phone.ps1 -RunTests

# Push base models (Silero VAD + SenseVoice) + TEN VAD + Fun-ASR-Nano + speaker models
powershell -ExecutionPolicy Bypass -File scripts/push-models.ps1 -IncludeTenVad -IncludeFunAsrNano -IncludeSpeaker
```

<details>
<summary><b>External Model Directory Layout (Click to expand)</b></summary>

```text
Android/data/com.sentinel.recorder.debug/files/models/
├── silero_vad.onnx               # Silero VAD v5
├── ten-vad.onnx                  # TEN VAD (optional)
├── sense-voice/
│   ├── model.int8.onnx           # SenseVoice-Small int8
│   └── tokens.txt
├── funasr-nano/                  # Fun-ASR-Nano-2512 int8 (optional)
│   ├── encoder_adaptor.int8.onnx
│   ├── llm.int8.onnx
│   ├── embedding.int8.onnx
│   └── Qwen3-0.6B/
├── qwen3-asr/                    # Qwen3-ASR-0.6B int8 (optional)
│   ├── conv_frontend.onnx
│   ├── encoder.int8.onnx
│   ├── decoder.int8.onnx
│   └── tokenizer/
└── speaker/                      # Speaker diarization models (optional)
    ├── eres2netv2.onnx           # 3D-Speaker ERes2NetV2 (200k ZH)
    ├── campplus.onnx             # 3D-Speaker CAM++ (200k ZH/EN)
    └── segmentation.onnx         # PyAnnote Segmentation 3.0
```

</details>

---

## Developer Debugging Scripts (ADB + scrcpy)

All scripts auto-detect `adb` and `scrcpy` (overridable via `ADB` / `SCRCPY_DIR` environment variables) and force `scrcpy` to share the same `adb.exe`:

| Script | Purpose | Example |
| --- | --- | --- |
| `scripts/deploy-phone.ps1` | Build, upgrade-install (keeping data & models), and launch app | `powershell -ExecutionPolicy Bypass -File scripts/deploy-phone.ps1 -Scrcpy` |
| `scripts/push-models.ps1` | Download, cache, and incrementally push VAD / ASR / speaker models | `powershell -ExecutionPolicy Bypass -File scripts/push-models.ps1 -IncludeFunAsrNano -IncludeSpeaker` |
| `scripts/generate-keystore.ps1` | Generate an external release `.jks` keystore and print CI Secrets setup | `powershell -ExecutionPolicy Bypass -File scripts/generate-keystore.ps1` |
| `scripts/scrcpy.ps1` | Mirror and control device (`--no-audio` by default to leave mic free) | `powershell -ExecutionPolicy Bypass -File scripts/scrcpy.ps1 -StayAwake` |
| `scripts/pull-transcripts.ps1` | Pull `.jsonl` transcripts from phone to `_local_pulls/` | `powershell -ExecutionPolicy Bypass -File scripts/pull-transcripts.ps1` |
| `scripts/pull-logs.ps1` | Pull runtime and crash logs from phone | `powershell -ExecutionPolicy Bypass -File scripts/pull-logs.ps1` |
| `scripts/watch-logs.ps1` | Filter live Sentinel module logs and stack traces | `powershell -ExecutionPolicy Bypass -File scripts/watch-logs.ps1 -Clear` |

---

## Documentation & Release Engineering

- **Release & Signing Guide**: [docs/RELEASE.md](docs/RELEASE.md)
- **User & Tuning Guide (ZH)**: [docs/USER_GUIDE.md](docs/USER_GUIDE.md)
- **Model Download Manifest**: [models-manifest.json](models-manifest.json)
- **Changelog**: [CHANGELOG.md](CHANGELOG.md)
- **Engineering Guidelines**: [AGENTS.md](AGENTS.md)

## Acknowledgments & License

- Offline ASR, VAD, and speaker embedding inference is powered by [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache-2.0).
- Sentinel source code is licensed under the [MIT License](LICENSE).
