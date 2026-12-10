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
$appVersion = "1.2.0"
if (Test-Path -LiteralPath $versionFile) {
    $verText = Get-Content -LiteralPath $versionFile -Raw
    if ($verText -match 'APP_VERSION\s*=\s*"([^"]+)"') {
        $appVersion = $Matches[1]
    }
}

$releaseApk = Join-Path $repoRoot "android\app\build\outputs\apk\release\app-release.apk"
$debugApk = Join-Path $repoRoot "android\app\build\outputs\apk\debug\app-debug.apk"
$apkSource = if (Test-Path -LiteralPath $releaseApk) { $releaseApk } elseif (Test-Path -LiteralPath $debugApk) { $debugApk } else { "" }
if (-not $apkSource) {
    Write-Error "APK bulunamadi (release veya debug). Once Android APK derleyin."
    exit 1
}

$stageDir = Join-Path $OutputDir $BundleName
$zipPath = Join-Path $OutputDir "$BundleName.zip"
$verZipPath = Join-Path $OutputDir "VeloDeck-v$appVersion-Paket.zip"
$pcDeltaStage = Join-Path $OutputDir "_pc_delta_stage"
$pcDeltaZip = Join-Path $OutputDir "VeloDeck-PC-Update-v$appVersion.zip"
$outApkPath = Join-Path $OutputDir "VeloDeck-v$appVersion.apk"

foreach ($p in @($stageDir, $zipPath, $verZipPath, $pcDeltaStage, $pcDeltaZip, $outApkPath)) {
    if (Test-Path -LiteralPath $p) {
        Remove-Item -LiteralPath $p -Recurse -Force
    }
}

$stagePc = Join-Path $stageDir "pc"
$stageServer = Join-Path $stagePc "server"
$stageUi = Join-Path $stagePc "ui"
New-Item -ItemType Directory -Path $stageServer -Force | Out-Null
New-Item -ItemType Directory -Path $stageUi -Force | Out-Null

$deltaServer = Join-Path $pcDeltaStage "server"
$deltaUi = Join-Path $pcDeltaStage "ui"
New-Item -ItemType Directory -Path $deltaServer -Force | Out-Null
New-Item -ItemType Directory -Path $deltaUi -Force | Out-Null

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
        Write-Error "Eksik PC dosyasi: $src"
        exit 1
    }
    Copy-Item -LiteralPath $src -Destination (Join-Path $stagePc $f) -Force
    Copy-Item -LiteralPath $src -Destination (Join-Path $pcDeltaStage $f) -Force
}

Get-ChildItem -Path (Join-Path $pcDir "server") -Filter "*.py" -File | ForEach-Object {
    Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $stageServer $_.Name) -Force
    Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $deltaServer $_.Name) -Force
}

Get-ChildItem -Path (Join-Path $pcDir "ui") -File | ForEach-Object {
    Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $stageUi $_.Name) -Force
    Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $deltaUi $_.Name) -Force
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
[System.IO.File]::WriteAllText((Join-Path $stageDir "VeloDeck_Kur.bat"), $kurBat, $utf8NoBom)

$baslatBat = @"
@echo off
chcp 65001 >nul
call "%~dp0pc\start_velodeck.bat"
"@
[System.IO.File]::WriteAllText((Join-Path $stageDir "VeloDeck_Baslat.bat"), $baslatBat, $utf8NoBom)

$readmeTxt = @"
VeloDeck v$appVersion - Hızlı Kurulum Rehberi (Windows 10/11 + Android)
========================================================================

1. Klasöre Çıkarın:
   Bu ZIP dosyasını doğrudan içinden açmayın; önce bir klasöre çıkarın
   (Sağ tık -> Tümünü Ayıkla...).

2. Telefon Uygulamasını Kurun:
   "VeloDeck.apk" dosyasını Android telefonunuza atıp kurun.
   (Sabit imzalı sürüm sayesinde yeni sürümler veriler silinmeden üzerine kurulur.)

3. Bilgisayar Kurulumunu Çalıştırın (Tek Tık):
   "VeloDeck_Kur.bat" dosyasına çift tıklayın.
   - Python 3.11+ yoksa otomatik kurmayı dener.
   - Gerekli paketleri (.venv), Masaüstü ve Başlat Menüsü kısayollarını oluşturur.
   - Direksiyon / Gamepad için ViGEmBus sürücüsünü kurmak isteyip istemediğinizi sorar.
   - Wi-Fi bağlantısı için Güvenlik Duvarı (Özel ağ, port 8765/8766) izni ister.

4. Başlatın ve Bağlanın:
   Masaüstündeki "VeloDeck" kısayoluna çift tıklayın.
   Telefon uygulamasından "Kamerayı Aç ve Tara" ile PC ekranındaki QR kodu okutun.

Notlar:
- Direksiyon / Xbox 360 Gamepad kullanmayacaksanız ViGEmBus şart değildir.
- Forza / ETS 2'de Xbox kolu yerine gerçek DirectInput direksiyon olarak görünmesi için Windows 11 uyumlu vJoy 2.1.9.1 sürücüsünü kurup VeloDeck panelinden tek tıkla etkinleştirebilirsiniz (kurulu değilse otomatik Xbox 360 modunda çalışır).
- Yeni sürümler çıktığında VeloDeck PC panelindeki "Güncelleme" butonuyla mevcut kurulumu bozmadan tek tıkta güncelleyebilirsiniz.
- Sanal Kamera (Webcam) özelliği için bilgisayarda OBS Studio kurulu olmalıdır.
- Program bilgisayar açılışında otomatik başlamaz; tepsiden "Çıkış" deyince tamamen kapanır.
"@
[System.IO.File]::WriteAllText((Join-Path $stageDir "OKU_BENI.txt"), $readmeTxt, $utf8Bom)

Compress-Archive -Path (Join-Path $stageDir "*") -DestinationPath $zipPath -CompressionLevel Optimal -Force
Copy-Item -LiteralPath $zipPath -Destination $verZipPath -Force
Compress-Archive -Path (Join-Path $pcDeltaStage "*") -DestinationPath $pcDeltaZip -CompressionLevel Optimal -Force
Remove-Item -LiteralPath $pcDeltaStage -Recurse -Force

$zipInfo = Get-Item -LiteralPath $zipPath
$sizeMb = [Math]::Round($zipInfo.Length / 1MB, 2)
$deltaKb = [Math]::Round((Get-Item -LiteralPath $pcDeltaZip).Length / 1KB, 1)
Write-Host "[OK] Paylasilabilir paket hazir: $verZipPath ($sizeMb MB)" -ForegroundColor Green
Write-Host "[OK] PC Delta guncelleme paketi: $pcDeltaZip ($deltaKb KB)" -ForegroundColor Green
Write-Host "[OK] Tekil APK: $outApkPath" -ForegroundColor Green
