@echo off
setlocal
cd /d "%~dp0"
if not exist ".venv\Scripts\python.exe" (
    echo [HATA] .venv bulunamadi. Once install.bat calistirin.
    pause
    exit /b 1
)
".venv\Scripts\python.exe" "usb_xbox_bridge.py" %*
pause
