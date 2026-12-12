param(
    [switch]$NonInteractive,
    [switch]$SkipDrivers,
    [switch]$SkipFirewall,
    [switch]$SkipShortcut,
    [switch]$SkipAutostart,
    [switch]$NoLaunch,
    [switch]$DryRun
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$pcDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$rootDir = Split-Path -Parent $pcDir
$venvDir = Join-Path $pcDir ".venv"
$venvPy = Join-Path $venvDir "Scripts\python.exe"
$venvPyw = Join-Path $venvDir "Scripts\pythonw.exe"
$reqFile = Join-Path $pcDir "requirements.txt"

function Write-Info {
    param([string]$Message)
    Write-Host "[VeloDeck] $Message" -ForegroundColor Cyan
}

function Write-Ok {
    param([string]$Message)
    Write-Host "[OK]       $Message" -ForegroundColor Green
}

function Write-Warn {
    param([string]$Message)
    Write-Host "[UYARI]    $Message" -ForegroundColor Yellow
}

function Write-Err {
    param([string]$Message)
    Write-Host "[HATA]     $Message" -ForegroundColor Red
}

function Read-YesNo {
    param(
        [string]$Prompt,
        [bool]$DefaultYes = $true
    )
    if ($NonInteractive) {
        return $DefaultYes
    }
    $ans = Read-Host $Prompt
    if ([string]::IsNullOrWhiteSpace($ans)) {
        return $DefaultYes
    }
    $norm = $ans.Trim().ToLowerInvariant()
    if ($norm -eq "h" -or $norm -eq "n" -or $norm -eq "hayir" -or $norm -eq "no") {
        return $false
    }
    return ($norm -eq "e" -or $norm -eq "y" -or $norm -eq "evet" -or $norm -eq "yes")
}

function Test-PythonCandidate {
    param(
        [string]$ExePath,
        [string[]]$PrefixArgs = @()
    )
    if ([string]::IsNullOrWhiteSpace($ExePath)) {
        return $null
    }
    if ($ExePath -like "*\WindowsApps\*") {
        return $null
    }
    $prevPref = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $probeCode = "import sys; print(sys.executable); sys.exit(0 if sys.version_info >= (3, 11) else 1)"
        $argsList = @()
        if ($PrefixArgs.Count -gt 0) {
            $argsList += $PrefixArgs
        }
        $argsList += @("-c", $probeCode)
        $out = & $ExePath @argsList 2>$null
        if ($LASTEXITCODE -eq 0 -and $out) {
            $resolved = ($out | Select-Object -First 1).ToString().Trim()
            if ($resolved -and ($resolved -notlike "*\WindowsApps\*") -and (Test-Path -LiteralPath $resolved)) {
                return $resolved
            }
        }
    } catch {
        return $null
    } finally {
        $ErrorActionPreference = $prevPref
    }
    return $null
}

function Find-RealPython {
    $pyLauncher = Get-Command "py.exe" -ErrorAction SilentlyContinue
    if ($pyLauncher) {
        $found = Test-PythonCandidate -ExePath $pyLauncher.Source -PrefixArgs @("-3")
        if ($found) {
            return $found
        }
    }

    $allPython = @(Get-Command "python" -All -ErrorAction SilentlyContinue)
    foreach ($cmd in $allPython) {
        if ($cmd.Source -and ($cmd.Source -notlike "*\WindowsApps\*")) {
            $found = Test-PythonCandidate -ExePath $cmd.Source
            if ($found) {
                return $found
            }
        }
    }

    $patterns = @(
        (Join-Path $env:LOCALAPPDATA "Programs\Python\Python3*\python.exe"),
        (Join-Path $env:ProgramFiles "Python3*\python.exe"),
        "C:\Python3*\python.exe"
    )
    $candidates = @()
    foreach ($pattern in $patterns) {
        $items = Get-Item -Path $pattern -ErrorAction SilentlyContinue
        if ($items) {
            $candidates += $items
        }
    }
    $ordered = $candidates | Sort-Object -Property FullName -Descending
    foreach ($item in $ordered) {
        $found = Test-PythonCandidate -ExePath $item.FullName
        if ($found) {
            return $found
        }
    }

    return $null
}

function Refresh-ProcessPath {
    $machinePath = [Environment]::GetEnvironmentVariable("Path", "Machine")
    $userPath = [Environment]::GetEnvironmentVariable("Path", "User")
    $parts = @()
    if ($machinePath) { $parts += $machinePath }
    if ($userPath) { $parts += $userPath }
    if ($parts.Count -gt 0) {
        $env:Path = ($parts -join ";")
    }
}

Write-Host ""
Write-Host "========================================" -ForegroundColor DarkCyan
Write-Host "  VeloDeck PC Setup Wizard" -ForegroundColor Cyan
Write-Host "========================================" -ForegroundColor DarkCyan
if ($DryRun) {
    Write-Warn "DryRun modu aktif: sistemde degisiklik yapilmayacak."
}

if (-not $DryRun) {
    Get-ChildItem -Path $pcDir -Recurse -File -ErrorAction SilentlyContinue | Unblock-File -ErrorAction SilentlyContinue
}

# [1/5] Python 3.11+ tespiti ve gerekirse otomatik kurulum
Write-Info "[1/5] Python 3.11+ kontrol ediliyor..."
$pythonExe = Find-RealPython
if (-not $pythonExe) {
    if ($DryRun) {
        Write-Warn "Python 3.11+ bulunamadi (gercek kurulumda winget ile Python 3.13 kurulur)."
    } else {
        $wingetCmd = Get-Command "winget" -ErrorAction SilentlyContinue
        if ($wingetCmd) {
            Write-Warn "Uygun Python bulunamadi. winget ile Python 3.13 kuruluyor..."
            $prevPref = $ErrorActionPreference
            $ErrorActionPreference = "Continue"
            & $wingetCmd.Source install -e --id Python.Python.3.13 --scope user --accept-package-agreements --accept-source-agreements
            $wingetExit = $LASTEXITCODE
            $ErrorActionPreference = $prevPref
            if ($wingetExit -eq 0) {
                Refresh-ProcessPath
                $pythonExe = Find-RealPython
            }
        }
        if (-not $pythonExe) {
            Write-Err "Python 3.11 veya uzeri bulunamadi."
            Write-Host "Lutfen https://www.python.org/downloads/ adresinden Python indirin." -ForegroundColor Yellow
            Write-Host "Kurulumda 'Add python.exe to PATH' secenegini isaretleyin, sonra kurulumu tekrar calistirin." -ForegroundColor Yellow
            exit 1
        }
    }
}

if ($pythonExe) {
    $pyVer = (& $pythonExe -c "import sys; print('{}.{}.{}'.format(*sys.version_info[:3]))").Trim()
    Write-Ok "Python hazir ($pyVer): $pythonExe"
}

# [2/5] Sanal ortam (.venv) ve bagimliliklar
Write-Info "[2/5] Sanal ortam (.venv) ve Python paketleri kontrol ediliyor..."
$venvHealthy = $false
if (Test-Path -LiteralPath $venvPy) {
    $prevPref = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    & $venvPy -c "import sys; print(sys.version)" *> $null
    if ($LASTEXITCODE -eq 0) {
        $venvHealthy = $true
    }
    $ErrorActionPreference = $prevPref
}

if ($DryRun) {
    if ($venvHealthy) {
        Write-Ok "Mevcut .venv saglikli: $venvDir"
    } else {
        Write-Info "DryRun: .venv olusturulacak ve requirements.txt kurulacak."
    }
} else {
    if (-not $venvHealthy) {
        if (Test-Path -LiteralPath $venvDir) {
            Write-Warn "Mevcut .venv baska bilgisayardan kalma veya bozuk, yeniden olusturuluyor..."
            Remove-Item -LiteralPath $venvDir -Recurse -Force
        }
        Write-Info "Yeni .venv olusturuluyor..."
        & $pythonExe -m venv "$venvDir"
        if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $venvPy)) {
            Write-Err ".venv olusturulamadi."
            exit 1
        }
    } else {
        Write-Ok "Mevcut .venv kullanilacak."
    }

    Write-Info "Bagimliliklar yukleniyor (requirements.txt)..."
    & $venvPy -m pip install --disable-pip-version-check -r "$reqFile"
    if ($LASTEXITCODE -ne 0) {
        Write-Err "Paket kurulumu basarisiz oldu. Internet baglantinizi kontrol edip tekrar deneyin."
        exit 1
    }

    Write-Info "Temel moduller dogrulaniyor..."
    & $venvPy -c "import fastapi, uvicorn, webview, pystray, PIL, qrcode, psutil, mss"
    if ($LASTEXITCODE -ne 0) {
        Write-Err "Temel Python modulleri yuklenemedi."
        exit 1
    }
    Write-Ok "Tum Python bagimliliklari hazir."
}

# [3/5] Opsiyonel suruculer (ViGEmBus + OBS ipucu)
Write-Info "[3/5] Suruculer kontrol ediliyor..."
$vigemInstalled = Test-Path "HKLM:\SYSTEM\CurrentControlSet\Services\ViGEmBus"
if ($vigemInstalled) {
    Write-Ok "ViGEmBus (Xbox 360 sanal kol) zaten kurulu."
} elseif ($SkipDrivers) {
    Write-Warn "ViGEmBus kontrolu atlandi (-SkipDrivers)."
} elseif ($DryRun) {
    Write-Warn "ViGEmBus kurulu degil (gercek kurulumda kurulum secenegi sunulur)."
} else {
    $wantVigem = Read-YesNo -Prompt "Direksiyon / Gamepad icin ViGEmBus surucusu kurulsun mu? [E/h]" -DefaultYes $true
    if ($wantVigem) {
        $installedViaWinget = $false
        $wingetCmd = Get-Command "winget" -ErrorAction SilentlyContinue
        if ($wingetCmd) {
            $prevPref = $ErrorActionPreference
            $ErrorActionPreference = "Continue"
            & $wingetCmd.Source install -e --id ViGEm.ViGEmBus --accept-package-agreements --accept-source-agreements
            if ($LASTEXITCODE -eq 0) {
                $installedViaWinget = $true
            }
            $ErrorActionPreference = $prevPref
        }
        if (-not $installedViaWinget) {
            $bundledMsi = Join-Path $venvDir "Lib\site-packages\vgamepad\win\vigem\install\x64\ViGEmBusSetup_x64.msi"
            if (Test-Path -LiteralPath $bundledMsi) {
                Write-Info "Paket icindeki ViGEmBusSetup_x64.msi baslatiliyor..."
                Start-Process -FilePath "msiexec.exe" -ArgumentList @("/i", "`"$bundledMsi`"") -Wait
            } else {
                Write-Warn "ViGEmBus otomatik kurulamadi. Manuel indirmek icin: https://github.com/nefarius/ViGEmBus/releases/latest"
            }
        }
        if (Test-Path "HKLM:\SYSTEM\CurrentControlSet\Services\ViGEmBus") {
            Write-Ok "ViGEmBus kurulumu tamamlandi."
        } else {
            Write-Warn "ViGEmBus henuz algilanmadi; gerekiyorsa kurulumu manuel tamamlayabilirsiniz."
        }
    } else {
        Write-Info "ViGEmBus atlandi (Touchpad, Klavye ve Ekran ozellikleri yine de calisir)."
    }
}

$adbProbe = "from server.adb_bridge import find_adb_executable as f; import sys; sys.exit(0 if f() else 1)"
$adbFound = $false
if (Test-Path -LiteralPath $venvPy) {
    Push-Location $pcDir
    $prevPref = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    & $venvPy -c $adbProbe *> $null
    $adbFound = ($LASTEXITCODE -eq 0)
    $ErrorActionPreference = $prevPref
    Pop-Location
}
if ($adbFound) {
    Write-Ok "ADB (USB kablo koprusu) hazir."
} elseif ($SkipDrivers) {
    Write-Warn "ADB kontrolu atlandi (-SkipDrivers)."
} elseif ($DryRun) {
    Write-Warn "ADB bulunamadi (gercek kurulumda Google platform-tools indirme secenegi sunulur)."
} else {
    $wantAdb = Read-YesNo -Prompt "USB kablo baglantisi icin Google ADB (platform-tools, ~7 MB) indirilsin mi? [E/h]" -DefaultYes $true
    if ($wantAdb) {
        Push-Location $pcDir
        $prevPref = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        & $venvPy -c "from server.adb_bridge import install_platform_tools as i; import sys; ok, m = i(); print(m); sys.exit(0 if ok else 1)"
        $adbExit = $LASTEXITCODE
        $ErrorActionPreference = $prevPref
        Pop-Location
        if ($adbExit -eq 0) {
            Write-Ok "ADB kuruldu (pc\tools\platform-tools)."
        } else {
            Write-Warn "ADB indirilemedi; VeloDeck panelindeki 'Install ADB' butonuyla tekrar deneyebilirsiniz."
        }
    } else {
        Write-Info "ADB atlandi (Wi-Fi baglantisi yine de calisir)."
    }
}

$vjoyDll = Join-Path $env:ProgramFiles "vJoy\x64\vJoyInterface.dll"
if (Test-Path -LiteralPath $vjoyDll) {
    $vjoyDev = Get-PnpDevice -ErrorAction SilentlyContinue | Where-Object { $_.FriendlyName -eq "vJoy Device" -or $_.Service -eq "vjoy" } | Select-Object -First 1
    if ($vjoyDev -and $vjoyDev.Status -eq "OK") {
        Write-Ok "vJoy (DirectInput Direksiyon) surucusu hazir."
    } else {
        Write-Warn "vJoy kurulu fakat cihaz devre disi; VeloDeck panelinden tek tikla etkinlestirebilirsiniz."
    }
} elseif ($SkipDrivers) {
    Write-Warn "vJoy kontrolu atlandi (-SkipDrivers)."
} else {
    Write-Info "Ipucu: Forza'da gercek DirectInput direksiyon algilamasi icin Windows 11 imzali vJoy 2.1.9.1 kurabilirsiniz."
}

$obsInstalled = (Test-Path "C:\Program Files\obs-studio\bin\64bit\obs64.exe") -or (Test-Path "HKLM:\SOFTWARE\OBS Studio")
if ($obsInstalled) {
    Write-Ok "OBS Studio algilandi (Sanal Kamera destekleniyor)."
} else {
    Write-Info "Ipucu: Sanal Kamera (Webcam) ozelligini kullanacaksaniz OBS Studio kurulu olmalidir."
}

# [4/5] Windows Guvenlik Duvari (Yalnizca Ozel ag / Private)
Write-Info "[4/5] Windows Guvenlik Duvari kontrol ediliyor..."
$tcpRule = Get-NetFirewallRule -DisplayName "VeloDeck TCP 8765" -ErrorAction SilentlyContinue
$udpRule = Get-NetFirewallRule -DisplayName "VeloDeck UDP 8766" -ErrorAction SilentlyContinue
if ($tcpRule -and $udpRule) {
    Write-Ok "Windows Guvenlik Duvari kurallari hazir."
} elseif ($SkipFirewall) {
    Write-Warn "Guvenlik Duvari kurali atlandi (-SkipFirewall)."
} elseif ($DryRun) {
    Write-Warn "VeloDeck Guvenlik Duvari kurallari eksik (gercek kurulumda Ozel ag icin 8765/8766 izni sorulur)."
} else {
    $wantFw = Read-YesNo -Prompt "Wi-Fi baglantisi icin Windows Guvenlik Duvari (Ozel ag, port 8765/8766) izni eklensin mi? [E/h]" -DefaultYes $true
    if ($wantFw) {
        $cmds = @()
        if (-not $tcpRule) {
            $cmds += 'netsh advfirewall firewall add rule name="VeloDeck TCP 8765" dir=in action=allow protocol=TCP localport=8765 profile=private | Out-Null'
        }
        if (-not $udpRule) {
            $cmds += 'netsh advfirewall firewall add rule name="VeloDeck UDP 8766" dir=in action=allow protocol=UDP localport=8766 profile=private | Out-Null'
        }
        $fwScript = $cmds -join "; "
        try {
            $proc = Start-Process -FilePath "powershell.exe" -ArgumentList @("-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", $fwScript) -Verb RunAs -Wait -PassThru
            if ($proc.ExitCode -eq 0) {
                Write-Ok "Ozel ag (Private) icin port 8765/8766 izni eklendi."
            } else {
                Write-Warn "Guvenlik Duvari kurali eklenemedi (ilk Wi-Fi baglantisinda Windows sorarsa Ozel aglara izin verin)."
            }
        } catch {
            Write-Warn "Yonetici izni iptal edildi; ilk Wi-Fi baglantisinda Windows sorarsa Ozel aglara izin verin."
        }
    } else {
        Write-Info "Guvenlik Duvari adimi atlandi."
    }
}

# [5/5] Masaustu, Baslat Menusu kisayollari ve istege bagli Windows baslangici
Write-Info "[5/5] Masaustu ve Baslat Menusu kisayollari kontrol ediliyor..."
$desktopDir = [Environment]::GetFolderPath("Desktop")
$startMenuDir = [Environment]::GetFolderPath("Programs")
$shortcutPaths = @(
    (Join-Path $desktopDir "VeloDeck.lnk"),
    (Join-Path $startMenuDir "VeloDeck.lnk")
)
if ($SkipShortcut) {
    Write-Warn "Kisayollar atlandi (-SkipShortcut)."
} elseif ($DryRun) {
    Write-Info "DryRun: Kisayollar olusturulacak -> $($shortcutPaths -join ', ')"
} else {
    $shell = New-Object -ComObject WScript.Shell
    $iconPath = Join-Path $pcDir "ui\icon.ico"
    foreach ($scPath in $shortcutPaths) {
        $sc = $shell.CreateShortcut($scPath)
        $sc.TargetPath = $venvPyw
        $sc.Arguments = "velodeck.py"
        $sc.WorkingDirectory = $pcDir
        if (Test-Path -LiteralPath $iconPath) {
            $sc.IconLocation = $iconPath
        }
        $sc.Description = "VeloDeck Yerel PC Kontrol Merkezi"
        $sc.Save()
        Write-Ok "Kisayol olusturuldu: $scPath"
    }
}

$runKeyPath = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Run"
if ($SkipAutostart) {
    Write-Warn "Otomatik baslatma adimi atlandi (-SkipAutostart)."
} elseif ($DryRun) {
    Write-Info "DryRun: Istek halinde HKCU Run otomatik baslatma sorulacak (sistem tepsisinde gizli baslatma)."
} else {
    $wantAutostart = Read-YesNo -Prompt "Bilgisayar acildiginda VeloDeck sistem tepsisinde otomatik baslasin mi? [E/h]" -DefaultYes $true
    if ($wantAutostart) {
        if (-not (Test-Path -LiteralPath $runKeyPath)) {
            New-Item -Path $runKeyPath -Force | Out-Null
        }
        $autoCmd = "`"$venvPyw`" `"$pcDir\velodeck.py`" --minimized"
        Set-ItemProperty -Path $runKeyPath -Name "VeloDeck" -Value $autoCmd
        Write-Ok "Windows acilisinda otomatik baslatma etkinlestirildi (sistem tepsisi)."
    } else {
        if (Test-Path -LiteralPath $runKeyPath) {
            Remove-ItemProperty -Path $runKeyPath -Name "VeloDeck" -ErrorAction SilentlyContinue
        }
        Write-Info "Otomatik baslatma atlandi (istediginiz zaman VeloDeck panelinden acabilirsiniz)."
    }
}

Write-Host ""
Write-Host "========================================" -ForegroundColor DarkGreen
Write-Host "  Kurulum Tamamlandi!" -ForegroundColor Green
Write-Host "========================================" -ForegroundColor DarkGreen
Write-Host "- PC'yi baslatmak icin Masaustundeki 'VeloDeck' kisayolunu kullanabilirsiniz."
$apkCandidates = @(
    (Join-Path $rootDir "VeloDeck.apk"),
    (Join-Path $pcDir "VeloDeck.apk"),
    (Join-Path $rootDir "android\app\build\outputs\apk\debug\app-debug.apk")
)
$foundApk = $apkCandidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
if ($foundApk) {
    Write-Host "- Android telefona kurmak icin APK hazir: $foundApk"
}
Write-Host ""

if (-not $NoLaunch -and -not $NonInteractive -and -not $DryRun) {
    $wantLaunch = Read-YesNo -Prompt "VeloDeck simdi baslatilsin mi? [E/h]" -DefaultYes $true
    if ($wantLaunch) {
        $startBat = Join-Path $pcDir "start_velodeck.bat"
        Start-Process -FilePath $startBat -WorkingDirectory $pcDir
    }
}
