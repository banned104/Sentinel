<#
.SYNOPSIS
    一键下载（如本地缓存缺失）并推送 Silero VAD / TEN VAD 与 SenseVoice-Small (int8) 外置模型到手机。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts/push-models.ps1
    powershell -ExecutionPolicy Bypass -File scripts/push-models.ps1 -IncludeTenVad
    powershell -ExecutionPolicy Bypass -File scripts/push-models.ps1 -CacheDir D:\AllSoftwares\sentinel-models -Force
#>
param(
    [ValidateSet("debug", "release")]
    [string]$BuildType = "debug",
    [string]$Serial = "",
    [string]$CacheDir = "D:\AllSoftwares\sentinel-models",
    [string]$SenseVoiceArchiveName = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17",
    [string]$Qwen3AsrArchiveName = "sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
    [string]$FunAsrNanoArchiveName = "sherpa-onnx-funasr-nano-int8-2025-12-30",
    [string]$SpeakerEres2NetV2FileName = "3dspeaker_speech_eres2netv2_sv_zh-cn_16k-common.onnx",
    [string]$SpeakerCampplusFileName = "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
    [string]$PyannoteSegArchiveName = "sherpa-onnx-pyannote-segmentation-3-0",
    [switch]$IncludeTenVad,
    [switch]$IncludeQwen3Asr,
    [switch]$IncludeFunAsrNano,
    [switch]$IncludeSpeaker,
    [switch]$DownloadOnly,
    [switch]$Force
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
[Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
. "$PSScriptRoot\_device-common.ps1"

New-Item -ItemType Directory -Force -Path $CacheDir | Out-Null
$SenseVoiceLocalDir = Join-Path $CacheDir "sense-voice"
New-Item -ItemType Directory -Force -Path $SenseVoiceLocalDir | Out-Null

function Ensure-FileDownloaded {
    param([string]$Url, [string]$Dest)
    if ((Test-Path $Dest) -and ((Get-Item $Dest).Length -gt 0)) {
        Write-Host "[Cache] 已存在: $Dest" -ForegroundColor DarkGray
        return
    }
    if (Test-Path $Dest) {
        Remove-Item -Force $Dest
    }
    Write-Host "[Download] $Url -> $Dest" -ForegroundColor Cyan
    $tmp = "$Dest.tmp"
    if (Test-Path $tmp) { Remove-Item -Force $tmp }
    try {
        Invoke-WebRequest -Uri $Url -OutFile $tmp
        if (-not (Test-Path $tmp) -or ((Get-Item $tmp).Length -le 0)) {
            throw "下载文件为空或缺失: $Url"
        }
        Move-Item -Force -Path $tmp -Destination $Dest
    } finally {
        if (Test-Path $tmp) {
            Remove-Item -Force $tmp -ErrorAction SilentlyContinue
        }
    }
}

# 1. 下载 Silero VAD v5
$SileroLocal = Join-Path $CacheDir "silero_vad.onnx"
Ensure-FileDownloaded `
    -Url "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx" `
    -Dest $SileroLocal

# 2. 可选下载 TEN VAD
$TenLocal = Join-Path $CacheDir "ten-vad.onnx"
if ($IncludeTenVad) {
    Ensure-FileDownloaded `
        -Url "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/ten-vad.onnx" `
        -Dest $TenLocal
}

# 3. 下载并解压 SenseVoice-Small int8
$AsrModelLocal = Join-Path $SenseVoiceLocalDir "model.int8.onnx"
$TokensLocal = Join-Path $SenseVoiceLocalDir "tokens.txt"
if (-not ((Test-Path $AsrModelLocal) -and (Test-Path $TokensLocal))) {
    $ArchiveLocal = Join-Path $CacheDir "$SenseVoiceArchiveName.tar.bz2"
    Ensure-FileDownloaded `
        -Url "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$SenseVoiceArchiveName.tar.bz2" `
        -Dest $ArchiveLocal

    Write-Host "[Extract] 解压 $ArchiveLocal ..." -ForegroundColor Cyan
    $ExtractTmp = Join-Path $CacheDir "_extract_tmp"
    if (Test-Path $ExtractTmp) { Remove-Item -Recurse -Force $ExtractTmp }
    New-Item -ItemType Directory -Force -Path $ExtractTmp | Out-Null
    try {
        & tar -xjf $ArchiveLocal -C $ExtractTmp
        if ($LASTEXITCODE -ne 0) {
            throw "tar 解压失败（退出码 $LASTEXITCODE）。请确认系统 tar 支持 bzip2，或手动解压 $ArchiveLocal 中的 model.int8.onnx 与 tokens.txt 到 $SenseVoiceLocalDir。"
        }

        $ExtractedModel = Get-ChildItem -Recurse -File -Path $ExtractTmp -Filter "model.int8.onnx" | Select-Object -First 1
        $ExtractedTokens = Get-ChildItem -Recurse -File -Path $ExtractTmp -Filter "tokens.txt" | Select-Object -First 1
        if (-not $ExtractedModel -or -not $ExtractedTokens) {
            throw "解压包中未找到 model.int8.onnx 或 tokens.txt。"
        }
        Copy-Item -Force -Path $ExtractedModel.FullName -Destination $AsrModelLocal
        Copy-Item -Force -Path $ExtractedTokens.FullName -Destination $TokensLocal
        Write-Host "[Extract] SenseVoice 模型就绪: $SenseVoiceLocalDir" -ForegroundColor Green
    } finally {
        if (Test-Path $ExtractTmp) {
            Remove-Item -Recurse -Force $ExtractTmp -ErrorAction SilentlyContinue
        }
    }
} else {
    Write-Host "[Cache] SenseVoice 模型已就绪: $SenseVoiceLocalDir" -ForegroundColor DarkGray
}

# 3b. 可选下载并解压 Qwen3-ASR-0.6B int8
$Qwen3LocalDir = Join-Path $CacheDir "qwen3-asr"
if ($IncludeQwen3Asr) {
    New-Item -ItemType Directory -Force -Path $Qwen3LocalDir | Out-Null
    $QwenConv = Join-Path $Qwen3LocalDir "conv_frontend.onnx"
    $QwenEnc = Join-Path $Qwen3LocalDir "encoder.int8.onnx"
    $QwenDec = Join-Path $Qwen3LocalDir "decoder.int8.onnx"
    $QwenTok = Join-Path $Qwen3LocalDir "tokenizer"
    $qwenTokReady = (Test-Path $QwenTok -PathType Container) -and ((Get-ChildItem -Path $QwenTok -File -ErrorAction SilentlyContinue | Measure-Object).Count -gt 0)
    if (-not ((Test-Path $QwenConv) -and (Test-Path $QwenEnc) -and (Test-Path $QwenDec) -and $qwenTokReady)) {
        $QwenArchive = Join-Path $CacheDir "$Qwen3AsrArchiveName.tar.bz2"
        Ensure-FileDownloaded `
            -Url "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$Qwen3AsrArchiveName.tar.bz2" `
            -Dest $QwenArchive

        Write-Host "[Extract] 解压 $QwenArchive ..." -ForegroundColor Cyan
        $ExtractTmp = Join-Path $CacheDir "_extract_qwen3_tmp"
        $QwenTokTmp = "$QwenTok.tmp"
        if (Test-Path $ExtractTmp) { Remove-Item -Recurse -Force $ExtractTmp }
        if (Test-Path $QwenTokTmp) { Remove-Item -Recurse -Force $QwenTokTmp }
        New-Item -ItemType Directory -Force -Path $ExtractTmp | Out-Null
        try {
            & tar -xjf $QwenArchive -C $ExtractTmp
            if ($LASTEXITCODE -ne 0) {
                throw "tar 解压 Qwen3-ASR 失败（退出码 $LASTEXITCODE）。"
            }

            $InnerDir = Get-ChildItem -Directory -Path $ExtractTmp | Select-Object -First 1
            if (-not $InnerDir) { throw "解压包中未找到 Qwen3-ASR 目录。" }
            Copy-Item -Force -Path (Join-Path $InnerDir.FullName "conv_frontend.onnx") -Destination $QwenConv
            Copy-Item -Force -Path (Join-Path $InnerDir.FullName "encoder.int8.onnx") -Destination $QwenEnc
            Copy-Item -Force -Path (Join-Path $InnerDir.FullName "decoder.int8.onnx") -Destination $QwenDec
            Copy-Item -Recurse -Force -Path (Join-Path $InnerDir.FullName "tokenizer") -Destination $QwenTokTmp
            if (Test-Path $QwenTok) { Remove-Item -Recurse -Force $QwenTok }
            Move-Item -Force -Path $QwenTokTmp -Destination $QwenTok
            Write-Host "[Extract] Qwen3-ASR-0.6B 模型就绪: $Qwen3LocalDir" -ForegroundColor Green
        } finally {
            if (Test-Path $QwenTokTmp) {
                Remove-Item -Recurse -Force $QwenTokTmp -ErrorAction SilentlyContinue
            }
            if (Test-Path $ExtractTmp) {
                Remove-Item -Recurse -Force $ExtractTmp -ErrorAction SilentlyContinue
            }
        }
    } else {
        Write-Host "[Cache] Qwen3-ASR-0.6B 模型已就绪: $Qwen3LocalDir" -ForegroundColor DarkGray
    }
}

# 3b-2. 可选下载并解压 Fun-ASR-Nano-2512 int8
$FunAsrLocalDir = Join-Path $CacheDir "funasr-nano"
if ($IncludeFunAsrNano) {
    New-Item -ItemType Directory -Force -Path $FunAsrLocalDir | Out-Null
    $FunAdaptor = Join-Path $FunAsrLocalDir "encoder_adaptor.int8.onnx"
    $FunLlm = Join-Path $FunAsrLocalDir "llm.int8.onnx"
    $FunEmb = Join-Path $FunAsrLocalDir "embedding.int8.onnx"
    $FunTok = Join-Path $FunAsrLocalDir "Qwen3-0.6B"
    $funTokReady = (Test-Path $FunTok -PathType Container) -and ((Get-ChildItem -Path $FunTok -File -ErrorAction SilentlyContinue | Measure-Object).Count -gt 0)
    if (-not ((Test-Path $FunAdaptor) -and (Test-Path $FunLlm) -and (Test-Path $FunEmb) -and $funTokReady)) {
        $FunArchive = Join-Path $CacheDir "$FunAsrNanoArchiveName.tar.bz2"
        Ensure-FileDownloaded `
            -Url "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$FunAsrNanoArchiveName.tar.bz2" `
            -Dest $FunArchive

        Write-Host "[Extract] 解压 $FunArchive ..." -ForegroundColor Cyan
        $ExtractTmp = Join-Path $CacheDir "_extract_funasr_tmp"
        $FunTokTmp = "$FunTok.tmp"
        if (Test-Path $ExtractTmp) { Remove-Item -Recurse -Force $ExtractTmp }
        if (Test-Path $FunTokTmp) { Remove-Item -Recurse -Force $FunTokTmp }
        New-Item -ItemType Directory -Force -Path $ExtractTmp | Out-Null
        try {
            & tar -xjf $FunArchive -C $ExtractTmp
            if ($LASTEXITCODE -ne 0) {
                throw "tar 解压 Fun-ASR-Nano 失败（退出码 $LASTEXITCODE）。"
            }

            $InnerDir = Get-ChildItem -Directory -Path $ExtractTmp | Select-Object -First 1
            if (-not $InnerDir) { throw "解压包中未找到 Fun-ASR-Nano 目录。" }
            Copy-Item -Force -Path (Join-Path $InnerDir.FullName "encoder_adaptor.int8.onnx") -Destination $FunAdaptor
            Copy-Item -Force -Path (Join-Path $InnerDir.FullName "llm.int8.onnx") -Destination $FunLlm
            Copy-Item -Force -Path (Join-Path $InnerDir.FullName "embedding.int8.onnx") -Destination $FunEmb
            Copy-Item -Recurse -Force -Path (Join-Path $InnerDir.FullName "Qwen3-0.6B") -Destination $FunTokTmp
            if (Test-Path $FunTok) { Remove-Item -Recurse -Force $FunTok }
            Move-Item -Force -Path $FunTokTmp -Destination $FunTok
            Write-Host "[Extract] Fun-ASR-Nano-2512 模型就绪: $FunAsrLocalDir" -ForegroundColor Green
        } finally {
            if (Test-Path $FunTokTmp) {
                Remove-Item -Recurse -Force $FunTokTmp -ErrorAction SilentlyContinue
            }
            if (Test-Path $ExtractTmp) {
                Remove-Item -Recurse -Force $ExtractTmp -ErrorAction SilentlyContinue
            }
        }
    } else {
        Write-Host "[Cache] Fun-ASR-Nano-2512 模型已就绪: $FunAsrLocalDir" -ForegroundColor DarkGray
    }
}

# 3c. 可选下载说话人识别模型（3D-Speaker ERes2NetV2 + CAM++ 中英双语 + PyAnnote segmentation）
$SpeakerLocalDir = Join-Path $CacheDir "speaker"
if ($IncludeSpeaker) {
    New-Item -ItemType Directory -Force -Path $SpeakerLocalDir | Out-Null
    $Eres2NetV2Local = Join-Path $SpeakerLocalDir "eres2netv2.onnx"
    Ensure-FileDownloaded `
        -Url "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/$SpeakerEres2NetV2FileName" `
        -Dest $Eres2NetV2Local

    $CampplusLocal = Join-Path $SpeakerLocalDir "campplus.onnx"
    Ensure-FileDownloaded `
        -Url "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/$SpeakerCampplusFileName" `
        -Dest $CampplusLocal

    $SegLocal = Join-Path $SpeakerLocalDir "segmentation.onnx"
    if (-not ((Test-Path $SegLocal) -and ((Get-Item $SegLocal).Length -gt 0))) {
        $SegArchive = Join-Path $CacheDir "$PyannoteSegArchiveName.tar.bz2"
        Ensure-FileDownloaded `
            -Url "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-segmentation-models/$PyannoteSegArchiveName.tar.bz2" `
            -Dest $SegArchive

        Write-Host "[Extract] 解压 $SegArchive ..." -ForegroundColor Cyan
        $ExtractTmp = Join-Path $CacheDir "_extract_pyannote_tmp"
        if (Test-Path $ExtractTmp) { Remove-Item -Recurse -Force $ExtractTmp }
        New-Item -ItemType Directory -Force -Path $ExtractTmp | Out-Null
        try {
            & tar -xjf $SegArchive -C $ExtractTmp
            if ($LASTEXITCODE -ne 0) {
                throw "tar 解压 PyAnnote 分段模型失败（退出码 $LASTEXITCODE）。"
            }

            $ExtractedSeg = Get-ChildItem -Recurse -File -Path $ExtractTmp -Filter "model.int8.onnx" | Select-Object -First 1
            if (-not $ExtractedSeg) {
                $ExtractedSeg = Get-ChildItem -Recurse -File -Path $ExtractTmp -Filter "model.onnx" | Select-Object -First 1
            }
            if (-not $ExtractedSeg) { throw "解压包中未找到 PyAnnote segmentation onnx 模型。" }
            Copy-Item -Force -Path $ExtractedSeg.FullName -Destination $SegLocal
            Write-Host "[Extract] PyAnnote 分段模型就绪: $SegLocal" -ForegroundColor Green
        } finally {
            if (Test-Path $ExtractTmp) {
                Remove-Item -Recurse -Force $ExtractTmp -ErrorAction SilentlyContinue
            }
        }
    } else {
        Write-Host "[Cache] PyAnnote 分段模型已就绪: $SegLocal" -ForegroundColor DarkGray
    }
}

if ($DownloadOnly) {
    Write-Host "[Models] 仅下载模式完成，本地缓存位于 $CacheDir" -ForegroundColor Green
    exit 0
}

# 4. 推送至手机（按文件大小做增量跳过）
$AdbPath = Resolve-AdbPath
$TargetSerial = Resolve-TargetDevice -AdbPath $AdbPath -Serial $Serial
$PackageId = Get-SentinelPackageId -BuildType $BuildType
$RemoteModelsDir = "/sdcard/Android/data/$PackageId/files/models"

Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @("shell", "mkdir -p $(ConvertTo-ShSingleQuoted "$RemoteModelsDir/sense-voice")")

function Push-IfChanged {
    param([string]$LocalFile, [string]$RemoteFile)
    $localSize = (Get-Item $LocalFile).Length
    if (-not $Force) {
        $quotedRemote = ConvertTo-ShSingleQuoted -Value $RemoteFile
        $remoteSizeRaw = (& $AdbPath -s $TargetSerial shell "if [ -f $quotedRemote ]; then stat -c %s $quotedRemote; else echo MISSING; fi" | Out-String).Trim()
        if ($LASTEXITCODE -ne 0) {
            throw "adb 查询远端文件状态失败（设备可能已断连，退出码 $LASTEXITCODE）：$RemoteFile"
        }
        if ($remoteSizeRaw -match "^\d+$" -and ([long]$remoteSizeRaw -eq $localSize)) {
            Write-Host "[Skip] 手机端已是相同大小: $RemoteFile" -ForegroundColor DarkGray
            return
        }
    }
    $sizeMB = [math]::Round($localSize / 1MB, 2)
    Write-Host "[Push] $(Split-Path $LocalFile -Leaf) ($sizeMB MB) -> $RemoteFile" -ForegroundColor Cyan
    Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @("push", $LocalFile, $RemoteFile)
}

Push-IfChanged -LocalFile $SileroLocal -RemoteFile "$RemoteModelsDir/silero_vad.onnx"
if ($IncludeTenVad) {
    Push-IfChanged -LocalFile $TenLocal -RemoteFile "$RemoteModelsDir/ten-vad.onnx"
}
Push-IfChanged -LocalFile $AsrModelLocal -RemoteFile "$RemoteModelsDir/sense-voice/model.int8.onnx"
Push-IfChanged -LocalFile $TokensLocal -RemoteFile "$RemoteModelsDir/sense-voice/tokens.txt"

if ($IncludeQwen3Asr) {
    Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @("shell", "mkdir -p $(ConvertTo-ShSingleQuoted "$RemoteModelsDir/qwen3-asr/tokenizer")")
    Push-IfChanged -LocalFile (Join-Path $Qwen3LocalDir "conv_frontend.onnx") -RemoteFile "$RemoteModelsDir/qwen3-asr/conv_frontend.onnx"
    Push-IfChanged -LocalFile (Join-Path $Qwen3LocalDir "encoder.int8.onnx") -RemoteFile "$RemoteModelsDir/qwen3-asr/encoder.int8.onnx"
    Push-IfChanged -LocalFile (Join-Path $Qwen3LocalDir "decoder.int8.onnx") -RemoteFile "$RemoteModelsDir/qwen3-asr/decoder.int8.onnx"
    Get-ChildItem -File -Path (Join-Path $Qwen3LocalDir "tokenizer") | ForEach-Object {
        Push-IfChanged -LocalFile $_.FullName -RemoteFile "$RemoteModelsDir/qwen3-asr/tokenizer/$($_.Name)"
    }
}

if ($IncludeFunAsrNano) {
    Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @("shell", "mkdir -p $(ConvertTo-ShSingleQuoted "$RemoteModelsDir/funasr-nano/Qwen3-0.6B")")
    Push-IfChanged -LocalFile (Join-Path $FunAsrLocalDir "encoder_adaptor.int8.onnx") -RemoteFile "$RemoteModelsDir/funasr-nano/encoder_adaptor.int8.onnx"
    Push-IfChanged -LocalFile (Join-Path $FunAsrLocalDir "llm.int8.onnx") -RemoteFile "$RemoteModelsDir/funasr-nano/llm.int8.onnx"
    Push-IfChanged -LocalFile (Join-Path $FunAsrLocalDir "embedding.int8.onnx") -RemoteFile "$RemoteModelsDir/funasr-nano/embedding.int8.onnx"
    Get-ChildItem -File -Path (Join-Path $FunAsrLocalDir "Qwen3-0.6B") | ForEach-Object {
        Push-IfChanged -LocalFile $_.FullName -RemoteFile "$RemoteModelsDir/funasr-nano/Qwen3-0.6B/$($_.Name)"
    }
}

if ($IncludeSpeaker) {
    Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @("shell", "mkdir -p $(ConvertTo-ShSingleQuoted "$RemoteModelsDir/speaker")")
    Push-IfChanged -LocalFile (Join-Path $SpeakerLocalDir "eres2netv2.onnx") -RemoteFile "$RemoteModelsDir/speaker/eres2netv2.onnx"
    Push-IfChanged -LocalFile (Join-Path $SpeakerLocalDir "campplus.onnx") -RemoteFile "$RemoteModelsDir/speaker/campplus.onnx"
    Push-IfChanged -LocalFile (Join-Path $SpeakerLocalDir "segmentation.onnx") -RemoteFile "$RemoteModelsDir/speaker/segmentation.onnx"
}

Write-Host "[Models] 模型推送完成！如 App 已打开，点击界面“重新检测”即可生效。" -ForegroundColor Green
