<#
.SYNOPSIS
    一键编译并覆盖更新手机上的 Sentinel App（保留本地模型、配置与历史转写数据）。
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts/deploy-phone.ps1
    powershell -ExecutionPolicy Bypass -File scripts/deploy-phone.ps1 -RunTests -Scrcpy
    powershell -ExecutionPolicy Bypass -File scripts/deploy-phone.ps1 -SkipBuild -Serial R5CT12345
#>
param(
    [ValidateSet("debug", "release")]
    [string]$BuildType = "debug",
    [string]$Serial = "",
    [switch]$SkipBuild,
    [switch]$RunTests,
    [switch]$NoLaunch,
    [switch]$Scrcpy,
    [string]$ScrcpyDir = ""
)

$ErrorActionPreference = "Stop"
$ProjectDir = (Resolve-Path "$PSScriptRoot\..").Path
. "$PSScriptRoot\_device-common.ps1"

$AdbPath = Resolve-AdbPath
$TargetSerial = Resolve-TargetDevice -AdbPath $AdbPath -Serial $Serial
$PackageId = Get-SentinelPackageId -BuildType $BuildType

Write-Host "[Deploy] 目标设备: $TargetSerial | 包名: $PackageId | 构建类型: $BuildType" -ForegroundColor Cyan

# 1. 可选单测与构建
if (-not $SkipBuild) {
    $gradleTasks = @()
    if ($RunTests) {
        $gradleTasks += ":app:testDebugUnitTest"
    }
    $gradleTasks += if ($BuildType -eq "release") { ":app:assembleRelease" } else { ":app:assembleDebug" }
    Write-Host "[Deploy] 执行 Gradle: $($gradleTasks -join ' ')" -ForegroundColor Cyan
    & "$PSScriptRoot\build.ps1" @gradleTasks
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle 构建失败（退出码 $LASTEXITCODE），已中止安装。"
    }
}

$ApkPath = if ($BuildType -eq "release") {
    Join-Path $ProjectDir "app\build\outputs\apk\release\app-release.apk"
} else {
    Join-Path $ProjectDir "app\build\outputs\apk\debug\app-debug.apk"
}

if (-not (Test-Path $ApkPath)) {
    throw "未找到 APK：$ApkPath（如使用了 -SkipBuild，请先执行一次构建）。"
}

$ApkSizeMB = [math]::Round((Get-Item $ApkPath).Length / 1MB, 2)
Write-Host "[Deploy] 覆盖安装 APK ($ApkSizeMB MB，保留应用数据与模型)..." -ForegroundColor Cyan
$installArgs = if ($BuildType -eq "release") {
    @("install", "-r", $ApkPath)
} else {
    @("install", "-r", "-d", $ApkPath)
}
Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments $installArgs

# 2. 检查外置模型是否已在手机上就位
$RemoteModelsDir = "/sdcard/Android/data/$PackageId/files/models"
$hasModelsDir = Test-AdbRemotePath -AdbPath $AdbPath -Serial $TargetSerial -RemotePath $RemoteModelsDir -Type Directory
$hasVad = if ($hasModelsDir) { Test-AdbRemotePath -AdbPath $AdbPath -Serial $TargetSerial -RemotePath "$RemoteModelsDir/silero_vad.onnx" -Type File } else { $false }
$hasTokens = if ($hasVad) { Test-AdbRemotePath -AdbPath $AdbPath -Serial $TargetSerial -RemotePath "$RemoteModelsDir/sense-voice/tokens.txt" -Type File } else { $false }
if (-not ($hasModelsDir -and $hasVad -and $hasTokens)) {
    Write-Host "[提醒] 手机端尚未检测到外置模型目录 ($RemoteModelsDir)。" -ForegroundColor Yellow
    Write-Host "       可运行: powershell -ExecutionPolicy Bypass -File scripts/push-models.ps1 -BuildType $BuildType" -ForegroundColor Yellow
} else {
    Write-Host "[Deploy] 外置模型检测就绪: $RemoteModelsDir" -ForegroundColor Green
}

# 3. 启动主界面
if (-not $NoLaunch) {
    Write-Host "[Deploy] 启动 Sentinel 主界面..." -ForegroundColor Cyan
    Invoke-AdbChecked -AdbPath $AdbPath -Serial $TargetSerial -Arguments @(
        "shell", "am", "start", "-n", "$PackageId/com.sentinel.recorder.MainActivity"
    )
}

# 4. 可选启动 scrcpy 投屏
if ($Scrcpy) {
    $scrcpyParams = @{ Serial = $TargetSerial }
    if ($ScrcpyDir) { $scrcpyParams.ScrcpyDir = $ScrcpyDir }
    & "$PSScriptRoot\scrcpy.ps1" @scrcpyParams
}

Write-Host "[Deploy] 更新完成。" -ForegroundColor Green
