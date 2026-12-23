param(
    [string]$OutputDir = "",
    [string]$BundleName = "VeloDeck-Paket"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$pcDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$repoRoot = Split-Path -Parent $pcDir
if ([string]::IsNullOrWhiteSpace($OutputDir)) {
    $OutputDir = Join-Path $repoRoot "dist"
}

$versionFile = Join-Path $pcDir "server\version.py"
if (-not (Test-Path -LiteralPath $versionFile)) {
    throw "Version file not found at $versionFile"
}
$verText = Get-Content -LiteralPath $versionFile -Raw
if ($verText -notmatch 'APP_VERSION\s*=\s*"([^"]+)"') {
    throw "Could not read APP_VERSION from $versionFile"
}
$appVersion = $Matches[1]

$releaseApk = Join-Path $repoRoot "android\app\build\outputs\apk\release\app-release.apk"
$debugApk = Join-Path $repoRoot "android\app\build\outputs\apk\debug\app-debug.apk"
$apkSource = if (Test-Path -LiteralPath $releaseApk) { $releaseApk } elseif (Test-Path -LiteralPath $debugApk) { $debugApk } else { "" }
if (-not $apkSource) {
    Write-Error "APK not found (release or debug). Build the Android APK first."
    exit 1
}

$stageDir = Join-Path $OutputDir $BundleName
$zipPath = Join-Path $OutputDir "$BundleName.zip"
$verZipPath = Join-Path $OutputDir "VeloDeck-v$appVersion-Paket.zip"
$outApkPath = Join-Path $OutputDir "VeloDeck-v$appVersion.apk"

foreach ($p in @($stageDir, $zipPath, $verZipPath, $outApkPath)) {
    if (Test-Path -LiteralPath $p) {
        Remove-Item -LiteralPath $p -Recurse -Force
    }
}

$stagePc = Join-Path $stageDir "pc"
$stageServer = Join-Path $stagePc "server"
$stageUi = Join-Path $stagePc "ui"
New-Item -ItemType Directory -Path $stageServer -Force | Out-Null
New-Item -ItemType Directory -Path $stageUi -Force | Out-Null

$pcFiles = @(
    "velodeck.py",
    "start_velodeck.bat",
    "install.bat",
    "setup.ps1",
    "bootstrap.ps1",
    "requirements.txt"
)
foreach ($f in $pcFiles) {
    $src = Join-Path $pcDir $f
    if (-not (Test-Path -LiteralPath $src)) {
        Write-Error "Missing PC file: $src"
        exit 1
    }
    Copy-Item -LiteralPath $src -Destination (Join-Path $stagePc $f) -Force
}

Get-ChildItem -Path (Join-Path $pcDir "server") -Filter "*.py" -File | ForEach-Object {
    Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $stageServer $_.Name) -Force
}

Get-ChildItem -Path (Join-Path $pcDir "ui") -File | ForEach-Object {
    Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $stageUi $_.Name) -Force
}

Copy-Item -LiteralPath $apkSource -Destination (Join-Path $stageDir "VeloDeck.apk") -Force
Copy-Item -LiteralPath $apkSource -Destination $outApkPath -Force

$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$utf8Bom = New-Object System.Text.UTF8Encoding($true)

$kurBat = @"
@echo off
chcp 65001 >nul
call "%~dp0pc\install.bat" %*
"@
[System.IO.File]::WriteAllText((Join-Path $stageDir "Install_VeloDeck.bat"), $kurBat, $utf8NoBom)

$baslatBat = @"
@echo off
chcp 65001 >nul
call "%~dp0pc\start_velodeck.bat"
"@
[System.IO.File]::WriteAllText((Join-Path $stageDir "Start_VeloDeck.bat"), $baslatBat, $utf8NoBom)

$readmeTxt = @"
VeloDeck v$appVersion - Quick Start Guide (Windows 10/11 + Android)
====================================================================

1. Extract the ZIP:
   Do not run files from inside the ZIP; extract it to a folder first
   (right click -> Extract All...).

2. Install the phone app:
   Copy "VeloDeck.apk" to your Android phone and install it.
   (The stable signing key lets new versions install over the old ones
   without losing data.)

3. Run the PC installer (one tap):
   Double click "Install_VeloDeck.bat".
   - Installs Python 3.11+ automatically if missing.
   - Creates the .venv, Desktop and Start Menu shortcuts.
   - Asks whether to install the ViGEmBus driver for Xbox 360 / wheel output.
   - Requests a Private-network firewall rule for Wi-Fi (ports 8765/8766).

4. Launch and connect:
   Double click the "VeloDeck" shortcut on the Desktop.
   In the phone app use "Open Camera & Scan" and scan the QR code on the
   PC screen.

Notes:
- ViGEmBus is optional if you do not use the wheel / Xbox 360 Gamepad.
- For Forza / ETS 2, install the Windows 11 compatible vJoy 2.1.9.1 driver to
  appear as a real DirectInput wheel and enable it from the VeloDeck panel
  (falls back to Xbox 360 mode automatically when vJoy is missing).
- Use the "Update" button in the VeloDeck PC panel to update in place
  without breaking your current install.
- The Virtual Camera feature requires OBS Studio on the PC.
- Auto-start at Windows login is optional: enable it during setup, from the
  "Startup & Trusted Devices" section of the PC panel, or from the tray menu.
  Tray "Quit" fully closes the program.
"@
[System.IO.File]::WriteAllText((Join-Path $stageDir "QUICK_START.txt"), $readmeTxt, $utf8Bom)

Compress-Archive -Path (Join-Path $stageDir "*") -DestinationPath $zipPath -CompressionLevel Optimal -Force
Copy-Item -LiteralPath $zipPath -Destination $verZipPath -Force

$zipInfo = Get-Item -LiteralPath $zipPath
$sizeMb = [Math]::Round($zipInfo.Length / 1MB, 2)
Write-Host "[OK] Shareable package ready: $verZipPath ($sizeMb MB)" -ForegroundColor Green
Write-Host "[OK] Standalone APK: $outApkPath" -ForegroundColor Green
