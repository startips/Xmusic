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

# Prune unused Windows App SDK / .NET satellite language directories (keep only en / en-US / zh-CN / zh-Hans)
$KeepLocales = @("en", "en-us", "zh-cn", "zh-hans")
$ReservedNonLocales = @("assets", "visuals", "strings", "native", "runtimes", "x64", "win-x64", "ref", "microsoft.ui.xaml")
$LocalePattern = '^[a-z]{2,3}(-[a-z0-9]{2,8}){0,2}$'
$RemovedDirs = 0
$RemovedBytes = 0L

foreach ($Dir in (Get-ChildItem -Path $PublishDir -Directory)) {
    $LowerName = $Dir.Name.ToLowerInvariant()
    if ($KeepLocales -contains $LowerName -or $ReservedNonLocales -contains $LowerName) {
        continue
    }
    if ($LowerName -notmatch $LocalePattern) {
        continue
    }
    $Files = @(Get-ChildItem -Path $Dir.FullName -File -Recurse)
    $OnlyLocFiles = $true
    foreach ($F in $Files) {
        $FN = $F.Name.ToLowerInvariant()
        if (-not ($FN.EndsWith(".mui") -or $FN.EndsWith(".pri") -or $FN.EndsWith(".resw") -or $FN.EndsWith(".resources.dll"))) {
            $OnlyLocFiles = $false
            break
        }
    }
    if ($OnlyLocFiles) {
        foreach ($F in $Files) { $RemovedBytes += $F.Length }
        Remove-Item -Path $Dir.FullName -Recurse -Force
        $RemovedDirs++
    }
}
$RemovedMb = [Math]::Round($RemovedBytes / 1MB, 2)
$RemainingDirs = (Get-ChildItem -Path $PublishDir -Directory | Select-Object -ExpandProperty Name) -join ", "
Write-Host "==> Pruned $RemovedDirs unused language pack directories ($RemovedMb MB saved); remaining dirs: $RemainingDirs"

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

$SetupBaseName = "Xmusic-$TagName-win-x64-Setup"
$SetupDest = Join-Path $DistOutDir "$SetupBaseName.exe"

# Wrap Velopack Setup.exe in an interactive Inno Setup wizard so users can choose any install folder
# while preserving Velopack incremental in-app auto-updates (`--installto "{app}" -s`).
$WinRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
$IssScript = Join-Path $WinRoot "installer\XmusicSetup.iss"
$IsccPath = $null
foreach ($candidate in @(
    (Get-Command "iscc.exe" -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source -ErrorAction SilentlyContinue),
    "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe",
    "${env:ProgramFiles}\Inno Setup 6\ISCC.exe",
    "${env:LOCALAPPDATA}\Programs\Inno Setup 6\ISCC.exe"
)) {
    if ($candidate -and (Test-Path $candidate)) {
        $IsccPath = $candidate
        break
    }
}

if (-not $IsccPath -and (Get-Command "choco" -ErrorAction SilentlyContinue)) {
    Write-Host "==> Installing Inno Setup 6 via Chocolatey..."
    & choco install innosetup --no-progress -y | Out-Null
    foreach ($candidate in @(
        "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe",
        "${env:ProgramFiles}\Inno Setup 6\ISCC.exe"
    )) {
        if (Test-Path $candidate) { $IsccPath = $candidate; break }
    }
}

if ($IsccPath -and (Test-Path $IssScript)) {
    $AbsVelopackSetup = (Resolve-Path $SetupSrc).Path
    $AbsDistDir = (Resolve-Path $DistOutDir).Path
    $AbsIcon = if ($IconPath -and (Test-Path $IconPath)) { (Resolve-Path $IconPath).Path } else { "" }

    $IsccArgs = @(
        "/DMyAppVersion=$Version",
        "/DVelopackSetupExe=$AbsVelopackSetup",
        "/DMyOutputDir=$AbsDistDir",
        "/DMyOutputBaseName=$SetupBaseName"
    )
    if ($AbsIcon) {
        $IsccArgs += "/DMyIconFile=$AbsIcon"
    }
    $IsccDir = Split-Path -Parent $IsccPath
    if (Test-Path (Join-Path $IsccDir "Languages\ChineseSimplified.isl")) {
        $IsccArgs += "/DHasChineseIsl=1"
    }
    $IsccArgs += $IssScript

    Write-Host "==> Wrapping Velopack Setup.exe with Inno Setup folder-picker wizard ($IsccPath)..."
    & $IsccPath @IsccArgs
    if ($LASTEXITCODE -ne 0) {
        throw "ISCC failed with exit code $LASTEXITCODE"
    }
    if (-not (Test-Path $SetupDest)) {
        throw "Inno Setup did not produce expected output: $SetupDest"
    }
} else {
    Write-Warning "ISCC.exe not found; falling back to direct Velopack Setup.exe without custom folder picker."
    Copy-Item -Path $SetupSrc -Destination $SetupDest -Force
}

$hash = (Get-FileHash -Path $SetupDest -Algorithm SHA256).Hash.ToLowerInvariant()
$name = Split-Path -Leaf $SetupDest
"$hash  $name" | Out-File -FilePath "$SetupDest.sha256" -Encoding ascii -NoNewline
Write-Host "==> SHA256: $hash  $name"
