# Shared helper for Android device & scrcpy scripts (dot-sourced by other scripts)

function Resolve-AdbPath {
    param([string]$PreferredAdb = "")

    $candidates = @()
    if ($PreferredAdb) { $candidates += $PreferredAdb }
    if ($env:ADB) { $candidates += $env:ADB }
    if ($env:ANDROID_HOME) { $candidates += (Join-Path $env:ANDROID_HOME "platform-tools\adb.exe") }
    if ($env:ANDROID_SDK_ROOT) { $candidates += (Join-Path $env:ANDROID_SDK_ROOT "platform-tools\adb.exe") }
    $candidates += "D:\AllSoftwares\android-sdk\platform-tools\adb.exe"
    $candidates += "D:\AllSoftwares\platform-tools\adb.exe"
    $candidates += "D:\AllSoftwares\scrcpy-win64-v5.0.1\adb.exe"

    foreach ($path in $candidates) {
        if ($path -and (Test-Path $path)) {
            return (Resolve-Path $path).Path
        }
    }

    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }

    throw "未找到 adb.exe。请先运行 scripts/setup-toolchain.ps1，或设置环境变量 ADB / ANDROID_HOME。"
}

function Resolve-ScrcpyPath {
    param([string]$ScrcpyDir = "")

    $candidates = @()
    if ($ScrcpyDir) { $candidates += (Join-Path $ScrcpyDir "scrcpy.exe") }
    if ($env:SCRCPY_DIR) { $candidates += (Join-Path $env:SCRCPY_DIR "scrcpy.exe") }
    $candidates += "D:\AllSoftwares\scrcpy-win64-v5.0.1\scrcpy.exe"

    foreach ($path in $candidates) {
        if ($path -and (Test-Path $path)) {
            return (Resolve-Path $path).Path
        }
    }

    $cmd = Get-Command scrcpy -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }

    throw "未找到 scrcpy.exe。请通过 -ScrcpyDir 指定目录，或设置环境变量 SCRCPY_DIR。"
}

function Resolve-TargetDevice {
    param(
        [Parameter(Mandatory = $true)][string]$AdbPath,
        [string]$Serial = ""
    )

    $rawLines = & $AdbPath devices -l
    if ($LASTEXITCODE -ne 0) {
        throw "执行 `"$AdbPath devices -l`" 失败（退出码 $LASTEXITCODE）。请检查 adb 服务状态或连接。"
    }
    $lines = $rawLines | Where-Object { $_ -and ($_ -notmatch "^List of devices") -and ($_ -notmatch "^\*") }
    $online = @()
    $others = @()

    foreach ($line in $lines) {
        if ($line -match "^(\S+)\s+(\S+)(.*)$") {
            $id = $Matches[1]
            $state = $Matches[2]
            $detail = $Matches[3].Trim()
            if ($state -eq "device") {
                $online += [PSCustomObject]@{ Serial = $id; State = $state; Detail = $detail }
            } else {
                $others += [PSCustomObject]@{ Serial = $id; State = $state; Detail = $detail }
            }
        }
    }

    if ($Serial) {
        $match = $online | Where-Object { $_.Serial -eq $Serial } | Select-Object -First 1
        if (-not $match) {
            throw "指定设备 '$Serial' 未在线。请运行 `"$AdbPath devices`" 检查 USB 调试连接与授权状态。"
        }
        return $match.Serial
    }

    if ($online.Count -eq 1) {
        return $online[0].Serial
    }

    if ($online.Count -eq 0) {
        if ($others.Count -gt 0) {
            $summary = ($others | ForEach-Object { "  - $($_.Serial) ($($_.State))" }) -join "`n"
            throw "检测到设备但未就绪（请在手机上确认 USB 调试授权）：`n$summary"
        }
        throw "未检测到已连接的 Android 设备。请连接数据线并开启开发者选项 -> USB 调试。"
    }

    $list = ($online | ForEach-Object { "  - $($_.Serial)  $($_.Detail)" }) -join "`n"
    throw "检测到多台在线设备，请通过 -Serial <设备号> 明确指定目标：`n$list"
}

function Get-SentinelPackageId {
    param(
        [ValidateSet("debug", "release")]
        [string]$BuildType = "debug"
    )
    if ($BuildType -eq "release") {
        return "com.sentinel.recorder"
    }
    return "com.sentinel.recorder.debug"
}

function Invoke-AdbChecked {
    param(
        [Parameter(Mandatory = $true)][string]$AdbPath,
        [Parameter(Mandatory = $true)][string]$Serial,
        [Parameter(Mandatory = $true)][string[]]$Arguments
    )
    & $AdbPath -s $Serial @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "adb 命令执行失败（退出码 $LASTEXITCODE）：adb -s $Serial $($Arguments -join ' ')"
    }
}

function ConvertTo-SafePathSegment {
    param([Parameter(Mandatory = $true)][string]$Value)
    return ($Value -replace '[:/\\*?"<>|]', '_')
}

function ConvertTo-ShSingleQuoted {
    param([Parameter(Mandatory = $true)][string]$Value)
    return ("'" + ($Value -replace "'", "'\''") + "'")
}

function Test-AdbRemotePath {
    param(
        [Parameter(Mandatory = $true)][string]$AdbPath,
        [Parameter(Mandatory = $true)][string]$Serial,
        [Parameter(Mandatory = $true)][string]$RemotePath,
        [ValidateSet("Directory", "File", "Any")]
        [string]$Type = "Directory"
    )

    $flag = switch ($Type) {
        "Directory" { "-d" }
        "File" { "-f" }
        default { "-e" }
    }
    $quoted = ConvertTo-ShSingleQuoted -Value $RemotePath
    $out = & $AdbPath -s $Serial shell "test $flag $quoted && echo EXISTS || echo MISSING"
    if ($LASTEXITCODE -ne 0) {
        throw "adb 检测远端路径失败（设备可能已断连，退出码 $LASTEXITCODE）：$RemotePath"
    }
    $status = ($out | Out-String).Trim()
    if ($status -eq "EXISTS") { return $true }
    if ($status -eq "MISSING") { return $false }
    throw "adb 检测远端路径返回异常状态 '$status'：$RemotePath"
}
