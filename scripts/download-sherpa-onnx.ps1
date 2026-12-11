param(
    [string]$Version = "1.13.0",
    [string]$ProjectDir = (Resolve-Path "$PSScriptRoot\..").Path,
    [string]$ExpectedSha256 = ""
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"
[Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12

$LibsDir = Join-Path $ProjectDir "app\libs"
New-Item -ItemType Directory -Force -Path $LibsDir | Out-Null
$Dest = Join-Path $LibsDir "sherpa-onnx.aar"

if ((Test-Path $Dest) -and ((Get-Item $Dest).Length -gt 0)) {
    $SizeMB = [math]::Round((Get-Item $Dest).Length / 1MB, 2)
    Write-Host "sherpa-onnx.aar already present ($SizeMB MB): $Dest"
    exit 0
}
if (Test-Path $Dest) {
    Remove-Item -Force $Dest
}

$Url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$Version/sherpa-onnx-$Version.aar"
$TmpDest = "$Dest.tmp"
if (Test-Path $TmpDest) { Remove-Item -Force $TmpDest }

Write-Host "Downloading sherpa-onnx $Version AAR from $Url ..."
try {
    Invoke-WebRequest -Uri $Url -OutFile $TmpDest
    if (-not (Test-Path $TmpDest) -or ((Get-Item $TmpDest).Length -le 0)) {
        throw "Downloaded sherpa-onnx.aar is missing or empty: $Url"
    }
    if ($ExpectedSha256) {
        $actual = (Get-FileHash -Path $TmpDest -Algorithm SHA256).Hash
        if ($actual -ne $ExpectedSha256.ToUpperInvariant()) {
            throw "SHA-256 mismatch for $Url (expected $ExpectedSha256, got $actual)"
        }
    }
    Move-Item -Force -Path $TmpDest -Destination $Dest
} finally {
    if (Test-Path $TmpDest) {
        Remove-Item -Force $TmpDest -ErrorAction SilentlyContinue
    }
}

$SizeMB = [math]::Round((Get-Item $Dest).Length / 1MB, 2)
Write-Host "Saved sherpa-onnx.aar ($SizeMB MB) to $Dest"
