param(
    [string]$SdkTag = "core-v0.3.0",
    [string]$Repo = "startips/xmusic-sdk",
    [switch]$GenerateBindings
)

$ErrorActionPreference = "Stop"

$RootDir = Split-Path -Parent $PSScriptRoot
$NativeDir = Join-Path $RootDir "src\Xmusic.App\Native"
$OutDll = Join-Path $NativeDir "xmusic_sdk_ffi.dll"
New-Item -ItemType Directory -Force -Path $NativeDir | Out-Null

$AssetName = "xmusic_sdk_ffi-windows-x86_64.dll"
$Url = "https://github.com/$Repo/releases/download/$SdkTag/$AssetName"

Write-Host "==> Downloading $AssetName ($SdkTag) from $Repo"
Invoke-WebRequest -Uri $Url -OutFile $OutDll -UseBasicParsing
$SizeMb = [Math]::Round((Get-Item $OutDll).Length / 1MB, 2)
Write-Host "==> Saved $OutDll ($SizeMb MB)"

if ($GenerateBindings) {
    $Bindgen = Get-Command "uniffi-bindgen-cs" -ErrorAction SilentlyContinue
    if (-not $Bindgen) {
        throw "uniffi-bindgen-cs not found in PATH. Install NordSecurity/uniffi-bindgen-cs v0.9.2+v0.28.3."
    }
    $OutDir = Join-Path $RootDir "src\Xmusic.Core\Native\Generated"
    New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
    Write-Host "==> Generating UniFFI C# bindings into $OutDir"
    & $Bindgen.Source --library $OutDll --out-dir $OutDir
}
