param(
    [string]$BaseDir = "D:\AllSoftwares",
    [string]$ProjectDir = (Resolve-Path "$PSScriptRoot\..").Path
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

New-Item -ItemType Directory -Force -Path $BaseDir | Out-Null
$TmpDir = Join-Path $BaseDir "_downloads"
New-Item -ItemType Directory -Force -Path $TmpDir | Out-Null

# 1. Eclipse Temurin JDK 17
$JdkDir = Join-Path $BaseDir "jdk-17"
if (-not (Test-Path (Join-Path $JdkDir "bin\java.exe"))) {
    Write-Host "[1/4] Downloading Eclipse Temurin JDK 17..."
    $JdkZip = Join-Path $TmpDir "temurin-jdk17.zip"
    if (-not (Test-Path $JdkZip)) {
        Invoke-WebRequest -Uri "https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse?project=jdk" -OutFile $JdkZip
    }
    $JdkExtract = Join-Path $TmpDir "jdk-extract"
    if (Test-Path $JdkExtract) { Remove-Item -Recurse -Force $JdkExtract }
    Expand-Archive -Path $JdkZip -DestinationPath $JdkExtract -Force
    $InnerJdk = Get-ChildItem -Directory -Path $JdkExtract | Select-Object -First 1
    if (Test-Path $JdkDir) { Remove-Item -Recurse -Force $JdkDir }
    Move-Item -Path $InnerJdk.FullName -Destination $JdkDir
    Remove-Item -Recurse -Force $JdkExtract
    Write-Host "JDK 17 installed at $JdkDir"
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
    if (-not (Test-Path $GradleZip)) {
        Invoke-WebRequest -Uri "https://services.gradle.org/distributions/gradle-8.11.1-bin.zip" -OutFile $GradleZip
    }
    Expand-Archive -Path $GradleZip -DestinationPath $BaseDir -Force
    Write-Host "Gradle installed at $GradleDir"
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
    if (-not (Test-Path $CmdZip)) {
        Invoke-WebRequest -Uri "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip" -OutFile $CmdZip
    }
    $CmdExtract = Join-Path $TmpDir "cmdline-extract"
    if (Test-Path $CmdExtract) { Remove-Item -Recurse -Force $CmdExtract }
    Expand-Archive -Path $CmdZip -DestinationPath $CmdExtract -Force
    New-Item -ItemType Directory -Force -Path (Join-Path $SdkDir "cmdline-tools") | Out-Null
    if (Test-Path $CmdlineLatest) { Remove-Item -Recurse -Force $CmdlineLatest }
    Move-Item -Path (Join-Path $CmdExtract "cmdline-tools") -Destination $CmdlineLatest
    Remove-Item -Recurse -Force $CmdExtract
    Write-Host "Android cmdline-tools installed at $CmdlineLatest"
} else {
    Write-Host "[3/4] Android cmdline-tools already present"
}

$env:ANDROID_HOME = $SdkDir
$env:ANDROID_SDK_ROOT = $SdkDir

# 4. Install Android SDK packages (platform-tools, platforms;android-35, build-tools;35.0.0)
Write-Host "[4/4] Accepting Android SDK licenses & installing platform-tools, android-35, build-tools 35.0.0..."
$YesInput = ("y`n" * 30)
$YesInput | & $SdkManager --sdk_root="$SdkDir" --licenses | Out-Null
& $SdkManager --sdk_root="$SdkDir" "platform-tools" "platforms;android-35" "build-tools;35.0.0"

# Write local.properties in project root
$SdkEscaped = $SdkDir.Replace("\", "\\")
Set-Content -Path (Join-Path $ProjectDir "local.properties") -Value "sdk.dir=$SdkEscaped" -Encoding ASCII

Write-Host "=== Toolchain Setup Complete ==="
& (Join-Path $JdkDir "bin\java.exe") -version
& (Join-Path $SdkDir "platform-tools\adb.exe") version
