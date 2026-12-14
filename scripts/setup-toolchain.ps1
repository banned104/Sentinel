param(
    [string]$BaseDir = "D:\AllSoftwares",
    [string]$ProjectDir = (Resolve-Path "$PSScriptRoot\..").Path
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
[Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12

New-Item -ItemType Directory -Force -Path $BaseDir | Out-Null
$TmpDir = Join-Path $BaseDir "_downloads"
New-Item -ItemType Directory -Force -Path $TmpDir | Out-Null

function Invoke-CachedDownload {
    param(
        [Parameter(Mandatory = $true)][string]$Url,
        [Parameter(Mandatory = $true)][string]$Dest,
        [string]$ExpectedSha256 = ""
    )

    if ((Test-Path $Dest) -and ((Get-Item $Dest).Length -gt 0)) {
        if (-not $ExpectedSha256) {
            return
        }
        $cachedHash = (Get-FileHash -Path $Dest -Algorithm SHA256).Hash
        if ($cachedHash -eq $ExpectedSha256.ToUpperInvariant()) {
            return
        }
        Write-Warning "Cached file SHA-256 mismatch for $Dest (got $cachedHash); re-downloading..."
        Remove-Item -Force $Dest
    } elseif (Test-Path $Dest) {
        Remove-Item -Force $Dest
    }

    $tmp = "$Dest.tmp"
    if (Test-Path $tmp) { Remove-Item -Force $tmp }
    try {
        Invoke-WebRequest -Uri $Url -OutFile $tmp
        if (-not (Test-Path $tmp) -or ((Get-Item $tmp).Length -le 0)) {
            throw "Downloaded file is missing or empty: $Url"
        }
        if ($ExpectedSha256) {
            $actual = (Get-FileHash -Path $tmp -Algorithm SHA256).Hash
            if ($actual -ne $ExpectedSha256.ToUpperInvariant()) {
                throw "SHA-256 mismatch for $Url (expected $ExpectedSha256, got $actual)"
            }
        }
        Move-Item -Force -Path $tmp -Destination $Dest
    } finally {
        if (Test-Path $tmp) {
            Remove-Item -Force $tmp -ErrorAction SilentlyContinue
        }
    }
}

# 1. Eclipse Temurin JDK 17
$JdkDir = Join-Path $BaseDir "jdk-17"
if (-not (Test-Path (Join-Path $JdkDir "bin\java.exe"))) {
    Write-Host "[1/4] Downloading Eclipse Temurin JDK 17..."
    $JdkZip = Join-Path $TmpDir "temurin-jdk17.zip"
    Invoke-CachedDownload `
        -Url "https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse?project=jdk" `
        -Dest $JdkZip

    $JdkExtract = Join-Path $TmpDir "jdk-extract"
    if (Test-Path $JdkExtract) { Remove-Item -Recurse -Force $JdkExtract }
    try {
        Expand-Archive -Path $JdkZip -DestinationPath $JdkExtract -Force
        $InnerJdk = Get-ChildItem -Directory -Path $JdkExtract | Select-Object -First 1
        if (-not $InnerJdk) {
            throw "JDK archive did not contain an inner directory: $JdkZip"
        }
        if (Test-Path $JdkDir) { Remove-Item -Recurse -Force $JdkDir }
        Move-Item -Path $InnerJdk.FullName -Destination $JdkDir
        Write-Host "JDK 17 installed at $JdkDir"
    } finally {
        if (Test-Path $JdkExtract) {
            Remove-Item -Recurse -Force $JdkExtract -ErrorAction SilentlyContinue
        }
    }
} else {
    Write-Host "[1/4] JDK 17 already present at $JdkDir"
}

$env:JAVA_HOME = $JdkDir
$env:PATH = "$JdkDir\bin;$env:PATH"

# 2. Gradle 8.11.1
$GradleDir = Join-Path $BaseDir "gradle-8.11.1"
if (-not (Test-Path (Join-Path $GradleDir "bin\gradle.bat"))) {
    Write-Host "[2/4] Downloading Gradle 8.11.1..."
    $GradleZip = Join-Path $TmpDir "gradle-8.11.1-bin.zip"
    Invoke-CachedDownload `
        -Url "https://services.gradle.org/distributions/gradle-8.11.1-bin.zip" `
        -Dest $GradleZip `
        -ExpectedSha256 "F397B287023ACDBA1E9F6FC5EA72D22DD63669D59ED4A289A29B1A76EEE151C6"

    $GradleExtract = Join-Path $TmpDir "gradle-extract"
    if (Test-Path $GradleExtract) { Remove-Item -Recurse -Force $GradleExtract }
    try {
        Expand-Archive -Path $GradleZip -DestinationPath $GradleExtract -Force
        $InnerGradle = Join-Path $GradleExtract "gradle-8.11.1"
        if (-not (Test-Path $InnerGradle)) {
            throw "Gradle archive did not contain gradle-8.11.1 directory: $GradleZip"
        }
        if (Test-Path $GradleDir) { Remove-Item -Recurse -Force $GradleDir }
        Move-Item -Path $InnerGradle -Destination $GradleDir
        Write-Host "Gradle installed at $GradleDir"
    } finally {
        if (Test-Path $GradleExtract) {
            Remove-Item -Recurse -Force $GradleExtract -ErrorAction SilentlyContinue
        }
    }
} else {
    Write-Host "[2/4] Gradle already present at $GradleDir"
}

# 3. Android SDK Command-Line Tools
$SdkDir = Join-Path $BaseDir "android-sdk"
$CmdlineLatest = Join-Path $SdkDir "cmdline-tools\latest"
$SdkManager = Join-Path $CmdlineLatest "bin\sdkmanager.bat"
if (-not (Test-Path $SdkManager)) {
    Write-Host "[3/4] Downloading Android SDK Command-Line Tools..."
    $CmdZip = Join-Path $TmpDir "commandlinetools-win.zip"
    Invoke-CachedDownload `
        -Url "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip" `
        -Dest $CmdZip `
        -ExpectedSha256 "4D6931209EEBB1BFB7C7E8B240A6A3CB3AB24479EA294F3539429574B1EEC862"

    $CmdExtract = Join-Path $TmpDir "cmdline-extract"
    if (Test-Path $CmdExtract) { Remove-Item -Recurse -Force $CmdExtract }
    try {
        Expand-Archive -Path $CmdZip -DestinationPath $CmdExtract -Force
        New-Item -ItemType Directory -Force -Path (Join-Path $SdkDir "cmdline-tools") | Out-Null
        if (Test-Path $CmdlineLatest) { Remove-Item -Recurse -Force $CmdlineLatest }
        Move-Item -Path (Join-Path $CmdExtract "cmdline-tools") -Destination $CmdlineLatest
        Write-Host "Android cmdline-tools installed at $CmdlineLatest"
    } finally {
        if (Test-Path $CmdExtract) {
            Remove-Item -Recurse -Force $CmdExtract -ErrorAction SilentlyContinue
        }
    }
} else {
    Write-Host "[3/4] Android cmdline-tools already present"
}

$env:ANDROID_HOME = $SdkDir
$env:ANDROID_SDK_ROOT = $SdkDir

# 4. Install Android SDK packages (platform-tools, platforms;android-35, build-tools;35.0.0)
Write-Host "[4/4] Accepting Android SDK licenses & installing platform-tools, android-35, build-tools 35.0.0..."
$YesInput = ("y`n" * 30)
$YesInput | & $SdkManager --sdk_root="$SdkDir" --licenses | Out-Null
if ($LASTEXITCODE -ne 0) {
    throw "sdkmanager --licenses 失败（退出码 $LASTEXITCODE）。"
}
& $SdkManager --sdk_root="$SdkDir" "platform-tools" "platforms;android-35" "build-tools;35.0.0"
if ($LASTEXITCODE -ne 0) {
    throw "sdkmanager 安装 SDK 组件失败（退出码 $LASTEXITCODE）。"
}

# Write local.properties in project root
$SdkEscaped = $SdkDir.Replace("\", "\\")
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText((Join-Path $ProjectDir "local.properties"), "sdk.dir=$SdkEscaped`n", $Utf8NoBom)

Write-Host "=== Toolchain Setup Complete ==="
& (Join-Path $JdkDir "bin\java.exe") -version
& (Join-Path $SdkDir "platform-tools\adb.exe") version
