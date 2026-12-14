<#
.SYNOPSIS
    Generate an Android release keystore (.jks) outside the repository and display GitHub Actions Secrets instructions.
.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts/generate-keystore.ps1
    powershell -ExecutionPolicy Bypass -File scripts/generate-keystore.ps1 -OutputPath ..\sentinel-release.jks -Alias sentinel -ValidityDays 10000
    powershell -ExecutionPolicy Bypass -File scripts/generate-keystore.ps1 -WriteLocalProperties
#>
param(
    [string]$OutputPath = "..\sentinel-release.jks",
    [string]$Alias = "sentinel",
    [int]$ValidityDays = 10000,
    [string]$DName = "CN=Sentinel, OU=Android, O=Sentinel Open Source, L=Unknown, ST=Unknown, C=CN",
    [switch]$WriteLocalProperties,
    [switch]$Force
)

$ErrorActionPreference = "Stop"

$ProjectDir = (Resolve-Path "$PSScriptRoot\..").Path
if ([System.IO.Path]::IsPathRooted($OutputPath)) {
    $ResolvedOutputPath = [System.IO.Path]::GetFullPath($OutputPath)
} else {
    $ResolvedOutputPath = [System.IO.Path]::GetFullPath((Join-Path $ProjectDir $OutputPath))
}

if ([string]::IsNullOrWhiteSpace($Alias)) {
    throw "Alias cannot be empty."
}
if ($ValidityDays -le 0) {
    throw "ValidityDays must be a positive integer."
}

function Find-Keytool {
    $candidates = @()
    if ($env:JAVA_HOME) {
        $candidates += (Join-Path $env:JAVA_HOME "bin\keytool.exe")
        $candidates += (Join-Path $env:JAVA_HOME "bin\keytool")
    }
    if (Test-Path "D:\AllSoftwares\jdk-17\bin\keytool.exe") {
        $candidates += "D:\AllSoftwares\jdk-17\bin\keytool.exe"
    }
    foreach ($candidate in $candidates) {
        if (Test-Path $candidate) {
            return $candidate
        }
    }
    $cmd = Get-Command keytool -ErrorAction SilentlyContinue
    if ($cmd) {
        return $cmd.Source
    }
    throw "keytool not found. Please install JDK 17 or set JAVA_HOME (or run scripts/setup-toolchain.ps1)."
}

function New-RandomPassword {
    param([int]$Length = 24)
    $chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#%^&*-_=+"
    $bytes = New-Object byte[] $Length
    $rng = New-Object System.Security.Cryptography.RNGCryptoServiceProvider
    try {
        $rng.GetBytes($bytes)
    } finally {
        $rng.Dispose()
    }
    $sb = New-Object System.Text.StringBuilder
    for ($i = 0; $i -lt $Length; $i++) {
        [void]$sb.Append($chars[$bytes[$i] % $chars.Length])
    }
    return $sb.ToString()
}

function ConvertFrom-SecureStringPlain {
    param([System.Security.SecureString]$SecureValue)
    $bstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($SecureValue)
    try {
        return [System.Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr)
    } finally {
        if ($bstr -ne [IntPtr]::Zero) {
            [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
        }
    }
}

function Read-PasswordOrGenerate {
    param([string]$PromptLabel)
    $sec = Read-Host -Prompt "$PromptLabel (leave empty to auto-generate)" -AsSecureString
    $plain = ConvertFrom-SecureStringPlain -SecureValue $sec
    if ([string]::IsNullOrEmpty($plain)) {
        $generated = New-RandomPassword -Length 24
        return @{
            Value     = $generated
            Generated = $true
        }
    }
    if ($plain.Length -lt 6) {
        throw "Keystore password must be at least 6 characters (keytool requirement)."
    }
    return @{
        Value     = $plain
        Generated = $false
    }
}

function Escape-PropertiesValue {
    param([string]$Value)
    if ($null -eq $Value) { return "" }
    $escaped = $Value.Replace('\', '\\')
    $escaped = $escaped.Replace("`r", '\r').Replace("`n", '\n').Replace("`t", '\t')
    $escaped = $escaped.Replace('=', '\=').Replace(':', '\:').Replace('#', '\#').Replace('!', '\!')
    if ($escaped.StartsWith(' ')) {
        $escaped = '\' + $escaped
    }
    return $escaped
}

$keytool = Find-Keytool
Write-Host "Using keytool: $keytool" -ForegroundColor DarkGray
Write-Host "Target keystore: $ResolvedOutputPath" -ForegroundColor Cyan

# Warn if the output path sits inside the git repository
$repoPrefix = $ProjectDir.TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar
if ($ResolvedOutputPath.StartsWith($repoPrefix, [System.StringComparison]::OrdinalIgnoreCase)) {
    Write-Warning "OutputPath is inside the repository directory. Keep private keystores outside the repo whenever possible!"
}

if ((Test-Path $ResolvedOutputPath) -and (-not $Force)) {
    throw "Keystore already exists at $ResolvedOutputPath. Use -Force to overwrite or specify another -OutputPath."
}

$parentDir = Split-Path -Path $ResolvedOutputPath -Parent
if ($parentDir -and -not (Test-Path $parentDir)) {
    New-Item -ItemType Directory -Force -Path $parentDir | Out-Null
}

$storePassResult = Read-PasswordOrGenerate -PromptLabel "Enter keystore password"
$storePassword = $storePassResult.Value

$samePassAnswer = Read-Host -Prompt "Use the same password for key alias '$Alias'? [Y/n]"
if ([string]::IsNullOrWhiteSpace($samePassAnswer) -or $samePassAnswer.Trim().ToLowerInvariant() -eq "y") {
    $keyPassword = $storePassword
    $keyPassGenerated = $storePassResult.Generated
} else {
    $keyPassResult = Read-PasswordOrGenerate -PromptLabel "Enter key password"
    $keyPassword = $keyPassResult.Value
    $keyPassGenerated = $keyPassResult.Generated
}

Write-Host ""
Write-Host "Generating RSA 2048-bit keystore (alias='$Alias', validity=$ValidityDays days)..." -ForegroundColor Cyan

$tempKeystorePath = "$ResolvedOutputPath.tmp"
if (Test-Path $tempKeystorePath) {
    Remove-Item -Force $tempKeystorePath
}

$env:SENTINEL_KEYTOOL_STOREPASS = $storePassword
$env:SENTINEL_KEYTOOL_KEYPASS = $keyPassword
try {
    & $keytool -genkeypair -v `
        -keystore $tempKeystorePath `
        -keyalg RSA `
        -keysize 2048 `
        -validity $ValidityDays `
        -alias $Alias `
        -storepass:env SENTINEL_KEYTOOL_STOREPASS `
        -keypass:env SENTINEL_KEYTOOL_KEYPASS `
        -dname $DName

    if ($LASTEXITCODE -ne 0) {
        throw "keytool failed with exit code $LASTEXITCODE."
    }

    if (-not (Test-Path $tempKeystorePath)) {
        throw "Expected keystore was not created at $tempKeystorePath."
    }

    Move-Item -Force -Path $tempKeystorePath -Destination $ResolvedOutputPath
} finally {
    Remove-Item Env:SENTINEL_KEYTOOL_STOREPASS -ErrorAction SilentlyContinue
    Remove-Item Env:SENTINEL_KEYTOOL_KEYPASS -ErrorAction SilentlyContinue
    if (Test-Path $tempKeystorePath) {
        Remove-Item -Force $tempKeystorePath -ErrorAction SilentlyContinue
    }
}

if (-not (Test-Path $ResolvedOutputPath)) {
    throw "Expected keystore was not created at $ResolvedOutputPath."
}

Write-Host ""
Write-Host "Keystore created successfully: $ResolvedOutputPath" -ForegroundColor Green

if ($storePassResult.Generated) {
    Write-Host "Generated KEYSTORE_PASSWORD: $storePassword" -ForegroundColor Yellow
}
if ($keyPassGenerated -and ($keyPassword -ne $storePassword)) {
    Write-Host "Generated KEY_PASSWORD:      $keyPassword" -ForegroundColor Yellow
}

$shouldWriteProps = $WriteLocalProperties.IsPresent
if (-not $shouldWriteProps) {
    $propAnswer = Read-Host -Prompt "Write untracked local keystore.properties in project root for local release builds? [y/N]"
    if (-not [string]::IsNullOrWhiteSpace($propAnswer) -and $propAnswer.Trim().ToLowerInvariant() -eq "y") {
        $shouldWriteProps = $true
    }
}

if ($shouldWriteProps) {
    $propsPath = Join-Path $ProjectDir "keystore.properties"
    $escapedStoreFile = Escape-PropertiesValue -Value $ResolvedOutputPath
    $escapedStorePass = Escape-PropertiesValue -Value $storePassword
    $escapedAlias = Escape-PropertiesValue -Value $Alias
    $escapedKeyPass = Escape-PropertiesValue -Value $keyPassword
    $propsContent = @(
        "# Local release signing configuration (gitignored - NEVER commit)",
        "storeFile=$escapedStoreFile",
        "storePassword=$escapedStorePass",
        "keyAlias=$escapedAlias",
        "keyPassword=$escapedKeyPass"
    ) -join "`n"
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($propsPath, $propsContent + "`n", $utf8NoBom)
    Write-Host "Wrote local keystore.properties: $propsPath" -ForegroundColor Green
}

$base64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($ResolvedOutputPath))
$b64Snippet = "[Convert]::ToBase64String([IO.File]::ReadAllBytes(`"$ResolvedOutputPath`"))"

Write-Host ""
Write-Host "================ GitHub Actions Secrets Setup ================" -ForegroundColor Cyan
Write-Host "Go to: GitHub Repo -> Settings -> Secrets and variables -> Actions -> New repository secret"
Write-Host ""
Write-Host "1. KEYSTORE_BASE64" -ForegroundColor White
Write-Host "   Run the command below to copy the Base64 string to your clipboard:"
Write-Host "   $b64Snippet | Set-Clipboard" -ForegroundColor DarkCyan
Write-Host "   (Encoded length: $($base64.Length) chars)" -ForegroundColor DarkGray
Write-Host ""
Write-Host "2. KEYSTORE_PASSWORD" -ForegroundColor White
Write-Host "   Value: your keystore password (storepass)"
Write-Host ""
Write-Host "3. KEY_ALIAS" -ForegroundColor White
Write-Host "   Value: $Alias"
Write-Host ""
Write-Host "4. KEY_PASSWORD" -ForegroundColor White
Write-Host "   Value: your key password (keypass)"
Write-Host ""
Write-Host "IMPORTANT: Back up '$ResolvedOutputPath' and its passwords in a password manager." -ForegroundColor Yellow
Write-Host "           Losing the keystore means future APKs cannot upgrade existing installs." -ForegroundColor Yellow
Write-Host "==============================================================" -ForegroundColor Cyan
