<#
.SYNOPSIS
    一键把手机上的 .jsonl 转写记录（以及可选原始音频/配置）拉取到电脑本地。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts/pull-transcripts.ps1
    powershell -ExecutionPolicy Bypass -File scripts/pull-transcripts.ps1 -Date 2026-12-02 -IncludeAudio
#>
param(
    [ValidateSet("debug", "release")]
    [string]$BuildType = "debug",
    [string]$Serial = "",
    [string]$OutDir = "",
    [string]$Date = "",
    [switch]$IncludeAudio,
    [switch]$IncludeConfig
)

$ErrorActionPreference = "Stop"
$ProjectDir = (Resolve-Path "$PSScriptRoot\..").Path
. "$PSScriptRoot\_device-common.ps1"

$AdbPath = Resolve-AdbPath
$TargetSerial = Resolve-TargetDevice -AdbPath $AdbPath -Serial $Serial
$PackageId = Get-SentinelPackageId -BuildType $BuildType
$RemoteRoot = "/sdcard/Android/data/$PackageId/files"

if (-not $OutDir) {
    $SafeSerial = ConvertTo-SafePathSegment -Value $TargetSerial
    $OutDir = Join-Path $ProjectDir "_local_pulls\$SafeSerial"
}
$TranscriptsOut = Join-Path $OutDir "transcripts"
New-Item -ItemType Directory -Force -Path $TranscriptsOut | Out-Null

if ($Date) {
    $remoteFile = "$RemoteRoot/transcripts/$Date.jsonl"
    Write-Host "[Pull] 拉取单日转写: $remoteFile -> $TranscriptsOut" -ForegroundColor Cyan
    Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @("pull", $remoteFile, $TranscriptsOut)
} else {
    $exists = Test-AdbRemotePath -AdbPath $AdbPath -Serial $TargetSerial -RemotePath "$RemoteRoot/transcripts" -Type Directory
    if (-not $exists) {
        Write-Host "[Pull] 手机端暂无转写文件 ($RemoteRoot/transcripts)。" -ForegroundColor Yellow
    } else {
        Write-Host "[Pull] 拉取全部转写记录 -> $TranscriptsOut" -ForegroundColor Cyan
        Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @("pull", "$RemoteRoot/transcripts/.", $TranscriptsOut)
    }

    $annoExists = Test-AdbRemotePath -AdbPath $AdbPath -Serial $TargetSerial -RemotePath "$RemoteRoot/annotations" -Type Directory
    if ($annoExists) {
        $AnnoOut = Join-Path $OutDir "annotations"
        New-Item -ItemType Directory -Force -Path $AnnoOut | Out-Null
        Write-Host "[Pull] 拉取场景标注记录 -> $AnnoOut" -ForegroundColor Cyan
        Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @("pull", "$RemoteRoot/annotations/.", $AnnoOut)
    }
}

if ($IncludeAudio) {
    $audioExists = Test-AdbRemotePath -AdbPath $AdbPath -Serial $TargetSerial -RemotePath "$RemoteRoot/queue/pending" -Type Directory
    if ($audioExists) {
        $AudioOut = Join-Path $OutDir "audio_pending"
        New-Item -ItemType Directory -Force -Path $AudioOut | Out-Null
        Write-Host "[Pull] 拉取原始音频切片 -> $AudioOut" -ForegroundColor Cyan
        Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @("pull", "$RemoteRoot/queue/pending/.", $AudioOut)
    } else {
        Write-Host "[Pull] 手机端暂无待处理音频切片。" -ForegroundColor DarkGray
    }
}

if ($IncludeConfig) {
    $cfgExists = Test-AdbRemotePath -AdbPath $AdbPath -Serial $TargetSerial -RemotePath "$RemoteRoot/config.json" -Type File
    if ($cfgExists) {
        Write-Host "[Pull] 拉取 config.json -> $OutDir" -ForegroundColor Cyan
        Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @("pull", "$RemoteRoot/config.json", (Join-Path $OutDir "config.json"))
    }
}

Write-Host "[Pull] 完成，本地目录: $OutDir" -ForegroundColor Green
Get-ChildItem -Path $TranscriptsOut -Filter "*.jsonl" -ErrorAction SilentlyContinue | ForEach-Object {
    $lines = (Get-Content -Path $_.FullName -Encoding UTF8 | Measure-Object -Line).Lines
    Write-Host ("  - {0} ({1} 条记录)" -f $_.Name, $lines)
}
