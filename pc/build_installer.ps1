param(
    [switch]$SkipAndroidBuild
)

$ErrorActionPreference = "Stop"

$pcDir = $PSScriptRoot
$repoRoot = Split-Path -Parent $pcDir
$venvPython = Join-Path $pcDir ".venv\Scripts\python.exe"
$pyinstaller = Join-Path $pcDir ".venv\Scripts\pyinstaller.exe"

if (-not (Test-Path $venvPython)) {
    throw "Python venv not found at $venvPython"
}
if (-not (Test-Path $pyinstaller)) {
    throw "PyInstaller not found at $pyinstaller. Run: pc\.venv\Scripts\pip.exe install pyinstaller"
}

$version = (& $venvPython -c "import sys; sys.path.insert(0, r'$pcDir'); from server.version import APP_VERSION; print(APP_VERSION)").Trim()
if (-not $version) {
    throw "Could not read APP_VERSION from pc/server/version.py"
}
Write-Host "Building VeloDeck Installer v$version..." -ForegroundColor Cyan

$distDir = Join-Path $repoRoot "dist"
$workDir = Join-Path $repoRoot "build\pyinstaller"
$specFile = Join-Path $pcDir "installer\velodeck.spec"
$issFile = Join-Path $pcDir "installer\velodeck.iss"
$appDistDir = Join-Path $distDir "VeloDeck"
$exePath = Join-Path $appDistDir "VeloDeck.exe"

if (Test-Path $appDistDir) {
    Remove-Item -Recurse -Force $appDistDir
}

& $pyinstaller --clean --noconfirm --distpath $distDir --workpath $workDir $specFile
if ($LASTEXITCODE -ne 0 -or -not (Test-Path $exePath)) {
    throw "PyInstaller build failed."
}

$releaseApk = Join-Path $repoRoot "android\app\build\outputs\apk\release\app-release.apk"
$debugApk = Join-Path $repoRoot "android\app\build\outputs\apk\debug\app-debug.apk"
$apkSrc = if (Test-Path $releaseApk) { $releaseApk } elseif (Test-Path $debugApk) { $debugApk } else { "" }
if ($apkSrc) {
    Copy-Item -Force $apkSrc (Join-Path $appDistDir "VeloDeck.apk")
    Copy-Item -Force $apkSrc (Join-Path $distDir "VeloDeck.apk")
    Copy-Item -Force $apkSrc (Join-Path $distDir "VeloDeck-v$version.apk")
    Write-Host "Staged VeloDeck.apk from $apkSrc" -ForegroundColor DarkGray
} elseif (-not $SkipAndroidBuild) {
    Write-Host "Note: Android APK not found (skipping APK staging)." -ForegroundColor Yellow
}

Write-Host "Smoke testing $exePath --headless --port 18765..." -ForegroundColor Cyan
$proc = Start-Process -FilePath $exePath -ArgumentList "--headless", "--port", "18765" -PassThru -WindowStyle Hidden
$smokeOk = $false
try {
    $deadline = (Get-Date).AddSeconds(14)
    while ((Get-Date) -lt $deadline) {
        if ($proc.HasExited) {
            throw "VeloDeck.exe exited unexpectedly with code $($proc.ExitCode)"
        }
        try {
            $resp = Invoke-RestMethod -Uri "http://127.0.0.1:18765/api/status" -TimeoutSec 2
            if ($resp.version) {
                Write-Host "Smoke test passed (reported version $($resp.version))." -ForegroundColor Green
                $smokeOk = $true
                break
            }
        } catch {
            Start-Sleep -Milliseconds 350
        }
    }
    if (-not $smokeOk) {
        throw "Timed out waiting for VeloDeck.exe /api/status during smoke test."
    }
} finally {
    if ($proc -and -not $proc.HasExited) {
        Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
        $proc.WaitForExit(3000) | Out-Null
    }
}

$isccCandidates = @(
    "C:\Program Files (x86)\Inno Setup 6\ISCC.exe",
    "C:\Program Files\Inno Setup 6\ISCC.exe",
    (Join-Path $env:LOCALAPPDATA "Programs\Inno Setup 6\ISCC.exe")
)
$iscc = $isccCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $iscc) {
    $cmd = Get-Command ISCC.exe -ErrorAction SilentlyContinue
    if ($cmd) { $iscc = $cmd.Source }
}
if (-not $iscc) {
    throw "Inno Setup 6 compiler (ISCC.exe) not found."
}

& $iscc "/DMyAppVersion=$version" $issFile
if ($LASTEXITCODE -ne 0) {
    throw "ISCC.exe failed with exit code $LASTEXITCODE"
}

$setupExe = Join-Path $distDir "VeloDeck-Setup-v$version.exe"
if (-not (Test-Path $setupExe)) {
    throw "Expected installer output missing: $setupExe"
}

$checksumLines = @()
$setupHash = (Get-FileHash -Algorithm SHA256 $setupExe).Hash.ToLower()
$checksumLines += "$setupHash  $(Split-Path -Leaf $setupExe)"
$verApk = Join-Path $distDir "VeloDeck-v$version.apk"
$distApk = Join-Path $distDir "VeloDeck.apk"
if (Test-Path $verApk) {
    $apkHash = (Get-FileHash -Algorithm SHA256 $verApk).Hash.ToLower()
    $checksumLines += "$apkHash  $(Split-Path -Leaf $verApk)"
} elseif (Test-Path $distApk) {
    $apkHash = (Get-FileHash -Algorithm SHA256 $distApk).Hash.ToLower()
    $checksumLines += "$apkHash  $(Split-Path -Leaf $distApk)"
}
$checksumPath = Join-Path $distDir "SHA256SUMS.txt"
Set-Content -Path $checksumPath -Value ($checksumLines -join "`n") -Encoding ASCII

Write-Host "Build complete:" -ForegroundColor Green
Write-Host "  Installer : $setupExe"
Write-Host "  Checksums : $checksumPath"
