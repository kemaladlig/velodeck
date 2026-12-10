# VeloDeck Tek Satirlik Windows Kurucu
# Kullanim: irm https://raw.githubusercontent.com/kemaladlig/velodeck/main/pc/bootstrap.ps1 | iex

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$repo = "kemaladlig/velodeck"
$installRoot = Join-Path $env:LOCALAPPDATA "VeloDeckApp"
$tempZip = Join-Path $env:TEMP "VeloDeck-Paket-bootstrap.zip"

Write-Host "[VeloDeck] Son surum GitHub Releases uzerinden kontrol ediliyor..." -ForegroundColor Cyan
$headers = @{
    "Accept"     = "application/vnd.github+json"
    "User-Agent" = "VeloDeck-Bootstrap"
}
$release = Invoke-RestMethod -Uri "https://api.github.com/repos/$repo/releases/latest" -Headers $headers -TimeoutSec 15

$asset = $release.assets | Where-Object { $_.name -like "VeloDeck*-Paket.zip" } | Select-Object -First 1
if (-not $asset) {
    throw "Son surumde VeloDeck Paket ZIP dosyasi bulunamadi."
}

$dlUrl = [string]$asset.browser_download_url
if (-not $dlUrl.StartsWith("https://github.com/") -and -not $dlUrl.StartsWith("https://objects.githubusercontent.com/") -and -not $dlUrl.StartsWith("https://release-assets.githubusercontent.com/")) {
    throw "Guvenilir olmayan indirme adresi reddedildi: $dlUrl"
}

Write-Host "[VeloDeck] Indiriliyor: $($asset.name)..." -ForegroundColor Cyan
Invoke-WebRequest -Uri $dlUrl -OutFile $tempZip -UseBasicParsing -TimeoutSec 60

New-Item -ItemType Directory -Path $installRoot -Force | Out-Null
Write-Host "[VeloDeck] Klasore cikariliyor: $installRoot" -ForegroundColor Cyan
Expand-Archive -Path $tempZip -DestinationPath $installRoot -Force
Remove-Item -LiteralPath $tempZip -Force -ErrorAction SilentlyContinue

$setupPs1 = Join-Path $installRoot "pc\setup.ps1"
if (-not (Test-Path -LiteralPath $setupPs1)) {
    throw "Beklenen kurulum betigi bulunamadi: $setupPs1"
}

& powershell.exe -NoProfile -ExecutionPolicy Bypass -File $setupPs1
