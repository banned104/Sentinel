param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$GradleArgs = @(":app:testDebugUnitTest", ":app:assembleDebug")
)

$ErrorActionPreference = "Stop"
$ProjectDir = (Resolve-Path "$PSScriptRoot\..").Path

$env:JAVA_HOME = "D:\AllSoftwares\jdk-17"
$env:ANDROID_HOME = "D:\AllSoftwares\android-sdk"
$env:ANDROID_SDK_ROOT = "D:\AllSoftwares\android-sdk"
$env:GRADLE_USER_HOME = "D:\AllSoftwares\gradle-home"
$env:PATH = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:PATH"

Push-Location $ProjectDir
try {
    & "$ProjectDir\gradlew.bat" @GradleArgs
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
