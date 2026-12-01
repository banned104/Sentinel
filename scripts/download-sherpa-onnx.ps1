param(
    [string]$Version = "1.13.0",
    [string]$ProjectDir = (Resolve-Path "$PSScriptRoot\..").Path
)

$ErrorActionPreference = "Stop"
$ProgressPreference = "SilentlyContinue"

$LibsDir = Join-Path $ProjectDir "app\libs"
New-Item -ItemType Directory -Force -Path $LibsDir | Out-Null
$Dest = Join-Path $LibsDir "sherpa-onnx.aar"

if (Test-Path $Dest) {
    $SizeMB = [math]::Round((Get-Item $Dest).Length / 1MB, 2)
    Write-Host "sherpa-onnx.aar already present ($SizeMB MB): $Dest"
    exit 0
}

$Url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$Version/sherpa-onnx-$Version.aar"
Write-Host "Downloading sherpa-onnx $Version AAR from $Url ..."
Invoke-WebRequest -Uri $Url -OutFile $Dest
$SizeMB = [math]::Round((Get-Item $Dest).Length / 1MB, 2)
Write-Host "Saved sherpa-onnx.aar ($SizeMB MB) to $Dest"
