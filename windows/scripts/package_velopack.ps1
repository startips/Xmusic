param(
    [Parameter(Mandatory=$true)][string]$Version,
    [Parameter(Mandatory=$true)][string]$Channel,
    [Parameter(Mandatory=$true)][string]$PublishDir,
    [Parameter(Mandatory=$true)][string]$FeedOutDir,
    [Parameter(Mandatory=$true)][string]$DistOutDir,
    [string]$TagName = "",
    [string]$IconPath = ""
)

$ErrorActionPreference = "Stop"

if (-not $TagName) {
    $TagName = "windows-v$Version"
}

if (-not $IconPath) {
    $DefaultIcon = Join-Path (Resolve-Path (Join-Path $PSScriptRoot "..")) "src\Xmusic.App\Assets\Xmusic.ico"
    if (Test-Path $DefaultIcon) {
        $IconPath = $DefaultIcon
    }
}

New-Item -ItemType Directory -Force -Path $FeedOutDir | Out-Null
New-Item -ItemType Directory -Force -Path $DistOutDir | Out-Null

Write-Host "==> Running vpk pack (version=$Version, channel=$Channel, icon=$IconPath)"
$VpkArgs = @(
    "pack",
    "--packId", "Xmusic",
    "--packTitle", "Xmusic",
    "--packVersion", $Version,
    "--packDir", $PublishDir,
    "--mainExe", "Xmusic.exe",
    "--channel", $Channel,
    "--outputDir", $FeedOutDir
)
if ($IconPath -and (Test-Path $IconPath)) {
    $VpkArgs += @("--icon", $IconPath)
}

& vpk @VpkArgs
if ($LASTEXITCODE -ne 0) {
    throw "vpk pack failed with exit code $LASTEXITCODE"
}

$SetupSrc = Join-Path $FeedOutDir "Xmusic-$Channel-Setup.exe"
if (-not (Test-Path $SetupSrc)) {
    $Found = Get-ChildItem -Path $FeedOutDir -Filter "*Setup.exe" | Select-Object -First 1
    if (-not $Found) {
        throw "Velopack Setup.exe not found in $FeedOutDir"
    }
    $SetupSrc = $Found.FullName
}

$SetupDest = Join-Path $DistOutDir "Xmusic-$TagName-win-x64-Setup.exe"
Copy-Item -Path $SetupSrc -Destination $SetupDest -Force

$hash = (Get-FileHash -Path $SetupDest -Algorithm SHA256).Hash.ToLowerInvariant()
$name = Split-Path -Leaf $SetupDest
"$hash  $name" | Out-File -FilePath "$SetupDest.sha256" -Encoding ascii -NoNewline
Write-Host "==> SHA256: $hash  $name"
