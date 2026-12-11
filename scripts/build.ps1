param(
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$GradleArgs = @(":app:testDebugUnitTest", ":app:assembleDebug")
)

$ErrorActionPreference = "Stop"
$ProjectDir = (Resolve-Path "$PSScriptRoot\..").Path

$savedEnv = @{
    JAVA_HOME        = $env:JAVA_HOME
    ANDROID_HOME     = $env:ANDROID_HOME
    ANDROID_SDK_ROOT = $env:ANDROID_SDK_ROOT
    GRADLE_USER_HOME = $env:GRADLE_USER_HOME
    PATH             = $env:PATH
}

Push-Location $ProjectDir
try {
    if (-not $env:JAVA_HOME -and (Test-Path "D:\AllSoftwares\jdk-17")) {
        $env:JAVA_HOME = "D:\AllSoftwares\jdk-17"
    }
    if (-not $env:ANDROID_HOME -and (Test-Path "D:\AllSoftwares\android-sdk")) {
        $env:ANDROID_HOME = "D:\AllSoftwares\android-sdk"
    }
    if (-not $env:ANDROID_SDK_ROOT) {
        if ($env:ANDROID_HOME) {
            $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
        } elseif (Test-Path "D:\AllSoftwares\android-sdk") {
            $env:ANDROID_SDK_ROOT = "D:\AllSoftwares\android-sdk"
        }
    }
    if (-not $env:GRADLE_USER_HOME -and (Test-Path "D:\AllSoftwares\gradle-home")) {
        $env:GRADLE_USER_HOME = "D:\AllSoftwares\gradle-home"
    }

    $extraPaths = @()
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin"))) {
        $extraPaths += (Join-Path $env:JAVA_HOME "bin")
    }
    if ($env:ANDROID_HOME -and (Test-Path (Join-Path $env:ANDROID_HOME "platform-tools"))) {
        $extraPaths += (Join-Path $env:ANDROID_HOME "platform-tools")
    }
    if ($extraPaths.Count -gt 0) {
        $currentParts = $env:PATH -split ';'
        $missingParts = $extraPaths | Where-Object { $currentParts -notcontains $_ }
        if ($missingParts) {
            $env:PATH = (($missingParts -join ';') + ";" + $env:PATH)
        }
    }

    & "$ProjectDir\gradlew.bat" @GradleArgs
    exit $LASTEXITCODE
} finally {
    Pop-Location
    foreach ($key in $savedEnv.Keys) {
        if ($null -eq $savedEnv[$key]) {
            Remove-Item -Path "Env:$key" -ErrorAction SilentlyContinue
        } else {
            Set-Item -Path "Env:$key" -Value $savedEnv[$key]
        }
    }
}
