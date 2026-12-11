<#
.SYNOPSIS
    一键把手机上的应用运行日志与崩溃日志（logs/）拉取到电脑本地，并突出显示 crash-*.log。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts/pull-logs.ps1
    powershell -ExecutionPolicy Bypass -File scripts/pull-logs.ps1 -BuildType release
#>
param(
    [ValidateSet("debug", "release")]
    [string]$BuildType = "debug",
    [string]$Serial = "",
    [string]$OutDir = ""
)

$ErrorActionPreference = "Stop"
$ProjectDir = (Resolve-Path "$PSScriptRoot\..").Path
. "$PSScriptRoot\_device-common.ps1"

$AdbPath = Resolve-AdbPath
$TargetSerial = Resolve-TargetDevice -AdbPath $AdbPath -Serial $Serial
$PackageId = Get-SentinelPackageId -BuildType $BuildType
$RemoteLogsDir = "/sdcard/Android/data/$PackageId/files/logs"

if (-not $OutDir) {
    $SafeSerial = ConvertTo-SafePathSegment -Value $TargetSerial
    $OutDir = Join-Path $ProjectDir "_local_pulls\$SafeSerial"
}
$LogsOut = Join-Path $OutDir "logs"

$exists = Test-AdbRemotePath -AdbPath $AdbPath -Serial $TargetSerial -RemotePath $RemoteLogsDir -Type Directory
if (-not $exists) {
    Write-Host "[Pull-Logs] 手机端暂无日志文件 ($RemoteLogsDir)。" -ForegroundColor Yellow
    exit 0
}
New-Item -ItemType Directory -Force -Path $LogsOut | Out-Null

Write-Host "[Pull-Logs] 拉取日志目录: $RemoteLogsDir/. -> $LogsOut" -ForegroundColor Cyan
Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @("pull", "$RemoteLogsDir/.", $LogsOut)

Write-Host "[Pull-Logs] 完成，本地目录: $LogsOut" -ForegroundColor Green
$allLogs = Get-ChildItem -Path $LogsOut -Filter "*.log" -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending
if ($allLogs) {
    Write-Host "[Pull-Logs] 共拉取 $($allLogs.Count) 个日志文件:" -ForegroundColor Cyan
    foreach ($file in $allLogs) {
        $sizeKb = [Math]::Round($file.Length / 1KB, 1)
        Write-Host ("  - {0} ({1} KB, 更新于 {2})" -f $file.Name, $sizeKb, $file.LastWriteTime.ToString("yyyy-MM-dd HH:mm:ss"))
    }
} else {
    Write-Host "[Pull-Logs] 未发现 .log 文件。" -ForegroundColor DarkGray
}

$crashLogs = Get-ChildItem -Path $LogsOut -Filter "crash-*.log" -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending
if ($crashLogs) {
    Write-Host ""
    Write-Host "============================================================" -ForegroundColor Red
    Write-Host "[ALERT] 检测到 $($crashLogs.Count) 个崩溃日志 (crash-*.log)!" -ForegroundColor Red
    Write-Host "============================================================" -ForegroundColor Red
    foreach ($crash in $crashLogs) {
        Write-Host ""
        Write-Host ">>> CRASH FILE: $($crash.FullName)" -ForegroundColor Yellow
        $content = Get-Content -Path $crash.FullName -Encoding UTF8 -Raw -ErrorAction SilentlyContinue
        if ($content) {
            Write-Host $content -ForegroundColor Red
        }
    }
} else {
    Write-Host "[Pull-Logs] 未发现崩溃日志 (crash-*.log)。" -ForegroundColor Green
}
