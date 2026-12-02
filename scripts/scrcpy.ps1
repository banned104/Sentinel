<#
.SYNOPSIS
    一键启动 scrcpy 投屏控制手机（默认关闭音频转发，避免与 Sentinel 抢占手机麦克风/音频焦点）。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts/scrcpy.ps1
    powershell -ExecutionPolicy Bypass -File scripts/scrcpy.ps1 -ScreenOff -StayAwake
#>
param(
    [string]$Serial = "",
    [string]$ScrcpyDir = "",
    [switch]$ScreenOff,
    [switch]$StayAwake,
    [switch]$WithAudio,
    [int]$MaxSize = 1280
)

$ErrorActionPreference = "Stop"
. "$PSScriptRoot\_device-common.ps1"

$AdbPath = Resolve-AdbPath
$ScrcpyPath = Resolve-ScrcpyPath -ScrcpyDir $ScrcpyDir
$TargetSerial = Resolve-TargetDevice -AdbPath $AdbPath -Serial $Serial

# 强制 scrcpy 复用同一份 adb.exe，防止不同版本 adb 互杀导致断连
$env:ADB = $AdbPath

$argsList = @(
    "-s", $TargetSerial,
    "--window-title", "Sentinel [$TargetSerial]",
    "--max-size", "$MaxSize"
)

if (-not $WithAudio) {
    # 默认不转发音频，避免测试录音时干扰手机音频通道
    $argsList += "--no-audio"
}
if ($ScreenOff) {
    $argsList += "--turn-screen-off"
}
if ($StayAwake) {
    $argsList += "--stay-awake"
}

Write-Host "[scrcpy] 启动投屏: $ScrcpyPath $($argsList -join ' ')" -ForegroundColor Cyan
Start-Process -FilePath $ScrcpyPath -ArgumentList $argsList -WorkingDirectory (Split-Path $ScrcpyPath -Parent)
