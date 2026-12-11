<#
.SYNOPSIS
    一键过滤查看手机上 Sentinel 的实时运行日志（按 Ctrl+C 退出）。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts/watch-logs.ps1
    powershell -ExecutionPolicy Bypass -File scripts/watch-logs.ps1 -Clear
#>
param(
    [string]$Serial = "",
    [switch]$Clear
)

$ErrorActionPreference = "Stop"
. "$PSScriptRoot\_device-common.ps1"

$AdbPath = Resolve-AdbPath
$TargetSerial = Resolve-TargetDevice -AdbPath $AdbPath -Serial $Serial

if ($Clear) {
    & $AdbPath -s $TargetSerial logcat -c
    if ($LASTEXITCODE -ne 0) {
        throw "清理 logcat 缓冲区失败（设备可能已断连，退出码 $LASTEXITCODE）。"
    }
}

Write-Host "[Logcat] 正在监听设备 $TargetSerial 的 Sentinel 日志（Ctrl+C 退出）..." -ForegroundColor Cyan
& $AdbPath -s $TargetSerial logcat -v time `
    SentinelService:V `
    AudioCaptureLoop:V `
    SherpaVadAdapter:V `
    SenseVoiceEngine:V `
    SpeakerAnalyzer:V `
    TranscriptionWorker:V `
    HealthMonitor:V `
    ExitReasonTracker:V `
    KeepAliveWorker:V `
    BootReceiver:V `
    MainViewModel:V `
    AndroidRuntime:E `
    *:S
if ($LASTEXITCODE -ne 0) {
    throw "adb logcat 异常退出（设备可能已断连，退出码 $LASTEXITCODE）。"
}
