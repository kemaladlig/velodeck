@echo off
chcp 65001 >nul
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0setup.ps1" %*
if errorlevel 1 (
    echo.
    echo [VeloDeck] Setup failed. Check the message above.
    pause
    exit /b 1
)
exit /b 0
