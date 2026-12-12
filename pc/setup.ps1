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
    Write-Host "[WARN]     $Message" -ForegroundColor Yellow
}

function Write-Err {
    param([string]$Message)
    Write-Host "[ERROR]    $Message" -ForegroundColor Red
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
    Write-Warn "Dry run is active; no system changes will be made."
}

if (-not $DryRun) {
    Get-ChildItem -Path $pcDir -Recurse -File -ErrorAction SilentlyContinue | Unblock-File -ErrorAction SilentlyContinue
}

# [1/5] Python 3.11+ tespiti ve gerekirse otomatik kurulum
Write-Info "[1/5] Checking for Python 3.11+..."
$pythonExe = Find-RealPython
if (-not $pythonExe) {
    if ($DryRun) {
        Write-Warn "Python 3.11+ was not found (a full setup would install Python 3.13 with winget)."
    } else {
        $wingetCmd = Get-Command "winget" -ErrorAction SilentlyContinue
        if ($wingetCmd) {
            Write-Warn "A compatible Python version was not found. Installing Python 3.13 with winget..."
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
            Write-Err "Python 3.11 or later was not found."
            Write-Host "Download Python from https://www.python.org/downloads/." -ForegroundColor Yellow
            Write-Host "Select 'Add python.exe to PATH' during setup, then run this installer again." -ForegroundColor Yellow
            exit 1
        }
    }
}

if ($pythonExe) {
    $pyVer = (& $pythonExe -c "import sys; print('{}.{}.{}'.format(*sys.version_info[:3]))").Trim()
    Write-Ok "Python is ready ($pyVer): $pythonExe"
}

# [2/5] Sanal ortam (.venv) ve bagimliliklar
Write-Info "[2/5] Checking the virtual environment (.venv) and Python packages..."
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
        Write-Ok "The existing .venv is healthy: $venvDir"
    } else {
        Write-Info "Dry run: .venv will be created and requirements.txt will be installed."
    }
} else {
    if (-not $venvHealthy) {
        if (Test-Path -LiteralPath $venvDir) {
            Write-Warn "The existing .venv is from another PC or is corrupted; recreating it..."
            Remove-Item -LiteralPath $venvDir -Recurse -Force
        }
        Write-Info "Creating a new .venv..."
        & $pythonExe -m venv "$venvDir"
        if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $venvPy)) {
            Write-Err "Could not create .venv."
            exit 1
        }
    } else {
        Write-Ok "Using the existing .venv."
    }

    Write-Info "Installing dependencies (requirements.txt)..."
    & $venvPy -m pip install --disable-pip-version-check -r "$reqFile"
    if ($LASTEXITCODE -ne 0) {
        Write-Err "Dependency installation failed. Check your internet connection and try again."
        exit 1
    }

    Write-Info "Verifying required modules..."
    & $venvPy -c "import fastapi, uvicorn, webview, pystray, PIL, qrcode, psutil, mss"
    if ($LASTEXITCODE -ne 0) {
        Write-Err "Could not load the required Python modules."
        exit 1
    }
    Write-Ok "All Python dependencies are ready."
}

# [3/5] Opsiyonel suruculer (ViGEmBus + OBS ipucu)
Write-Info "[3/5] Checking drivers..."
$vigemInstalled = Test-Path "HKLM:\SYSTEM\CurrentControlSet\Services\ViGEmBus"
if ($vigemInstalled) {
    Write-Ok "ViGEmBus (virtual Xbox 360 controller) is already installed."
} elseif ($SkipDrivers) {
    Write-Warn "ViGEmBus check skipped (-SkipDrivers)."
} elseif ($DryRun) {
    Write-Warn "ViGEmBus is not installed (a full setup would offer to install it)."
} else {
    $wantVigem = Read-YesNo -Prompt "Install the ViGEmBus driver for Wheel/Gamepad control? [Y/n]" -DefaultYes $true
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
                Write-Info "Launching the bundled ViGEmBusSetup_x64.msi..."
                Start-Process -FilePath "msiexec.exe" -ArgumentList @("/i", "`"$bundledMsi`"") -Wait
            } else {
                Write-Warn "ViGEmBus could not be installed automatically. Download it manually: https://github.com/nefarius/ViGEmBus/releases/latest"
            }
        }
        if (Test-Path "HKLM:\SYSTEM\CurrentControlSet\Services\ViGEmBus") {
            Write-Ok "ViGEmBus installation is complete."
        } else {
            Write-Warn "ViGEmBus was not detected yet; you can complete the installation manually if needed."
        }
    } else {
        Write-Info "ViGEmBus skipped (Touchpad, Keyboard, and Remote Screen features will still work)."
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
    Write-Ok "ADB (USB cable bridge) is ready."
} elseif ($SkipDrivers) {
    Write-Warn "ADB check skipped (-SkipDrivers)."
} elseif ($DryRun) {
    Write-Warn "ADB was not found (a full setup would offer to download Google platform-tools)."
} else {
    $wantAdb = Read-YesNo -Prompt "Download Google ADB (platform-tools, ~7 MB) for USB connections? [Y/n]" -DefaultYes $true
    if ($wantAdb) {
        Push-Location $pcDir
        $prevPref = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        & $venvPy -c "from server.adb_bridge import install_platform_tools as i; import sys; ok, m = i(); print(m); sys.exit(0 if ok else 1)"
        $adbExit = $LASTEXITCODE
        $ErrorActionPreference = $prevPref
        Pop-Location
        if ($adbExit -eq 0) {
            Write-Ok "ADB installed (pc\tools\platform-tools)."
        } else {
            Write-Warn "ADB could not be downloaded; try again with the 'Install ADB' button in the VeloDeck panel."
        }
    } else {
        Write-Info "ADB skipped (Wi-Fi connections will still work)."
    }
}

$vjoyDll = Join-Path $env:ProgramFiles "vJoy\x64\vJoyInterface.dll"
if (Test-Path -LiteralPath $vjoyDll) {
    $vjoyDev = Get-PnpDevice -ErrorAction SilentlyContinue | Where-Object { $_.FriendlyName -eq "vJoy Device" -or $_.Service -eq "vjoy" } | Select-Object -First 1
    if ($vjoyDev -and $vjoyDev.Status -eq "OK") {
        Write-Ok "The vJoy (DirectInput Wheel) driver is ready."
    } else {
        Write-Warn "vJoy is installed but its device is disabled; enable it from the VeloDeck panel."
    }
} elseif ($SkipDrivers) {
    Write-Warn "vJoy check skipped (-SkipDrivers)."
} else {
    Write-Info "Tip: install signed vJoy 2.1.9.1 for Windows 11 to use a DirectInput wheel in Forza."
}

$obsInstalled = (Test-Path "C:\Program Files\obs-studio\bin\64bit\obs64.exe") -or (Test-Path "HKLM:\SOFTWARE\OBS Studio")
if ($obsInstalled) {
    Write-Ok "OBS Studio detected (Virtual Camera is supported)."
} else {
    Write-Info "Tip: OBS Studio is required to use the Virtual Camera feature."
}

# [4/5] Windows Guvenlik Duvari (Yalnizca Ozel ag / Private)
Write-Info "[4/5] Checking Windows Firewall..."
$tcpRule = Get-NetFirewallRule -DisplayName "VeloDeck TCP 8765" -ErrorAction SilentlyContinue
$udpRule = Get-NetFirewallRule -DisplayName "VeloDeck UDP 8766" -ErrorAction SilentlyContinue
if ($tcpRule -and $udpRule) {
    Write-Ok "Windows Firewall rules are ready."
} elseif ($SkipFirewall) {
    Write-Warn "Firewall rule setup skipped (-SkipFirewall)."
} elseif ($DryRun) {
    Write-Warn "VeloDeck Firewall rules are missing (a full setup would request access to ports 8765/8766 on Private networks)."
} else {
    $wantFw = Read-YesNo -Prompt "Allow VeloDeck through Windows Firewall for Wi-Fi (Private network, ports 8765/8766)? [Y/n]" -DefaultYes $true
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
                Write-Ok "Firewall access for ports 8765/8766 was added to the Private network profile."
            } else {
                Write-Warn "Could not add the Firewall rule (allow Private networks if Windows asks on the first Wi-Fi connection)."
            }
        } catch {
            Write-Warn "Administrator approval was cancelled; allow Private networks if Windows asks on the first Wi-Fi connection."
        }
    } else {
        Write-Info "Firewall setup skipped."
    }
}

# [5/5] Masaustu, Baslat Menusu kisayollari ve istege bagli Windows baslangici
Write-Info "[5/5] Checking Desktop and Start Menu shortcuts..."
$desktopDir = [Environment]::GetFolderPath("Desktop")
$startMenuDir = [Environment]::GetFolderPath("Programs")
$shortcutPaths = @(
    (Join-Path $desktopDir "VeloDeck.lnk"),
    (Join-Path $startMenuDir "VeloDeck.lnk")
)
if ($SkipShortcut) {
    Write-Warn "Shortcut creation skipped (-SkipShortcut)."
} elseif ($DryRun) {
    Write-Info "Dry run: shortcuts will be created -> $($shortcutPaths -join ', ')"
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
        $sc.Description = "VeloDeck Local PC Control Center"
        $sc.Save()
        Write-Ok "Shortcut created: $scPath"
    }
}

$runKeyPath = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Run"
if ($SkipAutostart) {
    Write-Warn "Auto-start setup skipped (-SkipAutostart)."
} elseif ($DryRun) {
    Write-Info "Dry run: you will be asked whether to start VeloDeck minimized to the system tray at sign-in."
} else {
    $wantAutostart = Read-YesNo -Prompt "Start VeloDeck minimized to the system tray when Windows starts? [Y/n]" -DefaultYes $true
    if ($wantAutostart) {
        if (-not (Test-Path -LiteralPath $runKeyPath)) {
            New-Item -Path $runKeyPath -Force | Out-Null
        }
        $autoCmd = "`"$venvPyw`" `"$pcDir\velodeck.py`" --minimized"
        Set-ItemProperty -Path $runKeyPath -Name "VeloDeck" -Value $autoCmd
        Write-Ok "Auto-start enabled (VeloDeck will start in the system tray)."
    } else {
        if (Test-Path -LiteralPath $runKeyPath) {
            Remove-ItemProperty -Path $runKeyPath -Name "VeloDeck" -ErrorAction SilentlyContinue
        }
        Write-Info "Auto-start skipped (you can enable it from the VeloDeck panel later)."
    }
}

Write-Host ""
Write-Host "========================================" -ForegroundColor DarkGreen
Write-Host "  Setup Complete!" -ForegroundColor Green
Write-Host "========================================" -ForegroundColor DarkGreen
Write-Host "- Start VeloDeck from the desktop shortcut."
$apkCandidates = @(
    (Join-Path $rootDir "VeloDeck.apk"),
    (Join-Path $pcDir "VeloDeck.apk"),
    (Join-Path $rootDir "android\app\build\outputs\apk\debug\app-debug.apk")
)
$foundApk = $apkCandidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
if ($foundApk) {
    Write-Host "- APK ready to install on your Android phone: $foundApk"
}
Write-Host ""

if (-not $NoLaunch -and -not $NonInteractive -and -not $DryRun) {
    $wantLaunch = Read-YesNo -Prompt "Launch VeloDeck now? [Y/n]" -DefaultYes $true
    if ($wantLaunch) {
        $startBat = Join-Path $pcDir "start_velodeck.bat"
        Start-Process -FilePath $startBat -WorkingDirectory $pcDir
    }
}
