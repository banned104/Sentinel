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
    [switch]$IncludeTenVad,
    [switch]$DownloadOnly,
    [switch]$Force
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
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
    Write-Host "[Download] $Url -> $Dest" -ForegroundColor Cyan
    $tmp = "$Dest.download"
    Invoke-WebRequest -Uri $Url -OutFile $tmp
    Move-Item -Force -Path $tmp -Destination $Dest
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
    Remove-Item -Recurse -Force $ExtractTmp
    Write-Host "[Extract] SenseVoice 模型就绪: $SenseVoiceLocalDir" -ForegroundColor Green
} else {
    Write-Host "[Cache] SenseVoice 模型已就绪: $SenseVoiceLocalDir" -ForegroundColor DarkGray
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

Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @("shell", "mkdir -p `"$RemoteModelsDir/sense-voice`"")

function Push-IfChanged {
    param([string]$LocalFile, [string]$RemoteFile)
    $localSize = (Get-Item $LocalFile).Length
    if (-not $Force) {
        $remoteSizeRaw = (& $AdbPath -s $TargetSerial shell "stat -c %s `"$RemoteFile`" 2>/dev/null" | Out-String).Trim()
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

Write-Host "[Models] 模型推送完成！如 App 已打开，点击界面“重新检测”即可生效。" -ForegroundColor Green
