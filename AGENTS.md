# VeloDeck — Project Map

Local-only, ad-free Android + Windows 11 PC companion suite (Steering Wheel, Xbox 360 Gamepad, Touchpad/Keyboard/Macros, 1080p60 Virtual Camera).

## Directory Structure

- `protocol/schema.md` — Single source of truth for REST, WebSocket JSON, and binary wire protocol.
- `pc/` — Windows 11 Python 3.14 backend + Edge WebView2 desktop control panel + system tray.
  - `pc/velodeck.py` — Native desktop launcher (`--headless` supported).
  - `pc/start_velodeck.bat` — One-click Windows launcher (auto-invokes `install.bat` if `.venv` is missing).
  - `pc/install.bat` / `pc/setup.ps1` — One-click Windows 10/11 installer (Python, `.venv`, optional ViGEmBus, Private Firewall rules, Desktop shortcut).
  - `pc/build_installer.ps1` / `pc/installer/` — Builds self-contained PyInstaller `VeloDeck.exe`, Inno Setup 6 `VeloDeck-Setup-v<version>.exe` wizard, and `SHA256SUMS.txt`.
  - `pc/build_bundle.ps1` — Builds shareable `dist/VeloDeck-Paket.zip` containing `VeloDeck.apk` + PC installer.
  - `pc/server/` — Vertical-slice backend (`version.py`, `paths.py`, `config.py`, `custom_presets.py`, `protocol.py`, `gamepad_engine.py`, `vjoy_wheel.py`, `telemetry_engine.py`, `system_monitor.py`, `audio_mixer.py`, `autostart.py`, `updater.py`, `input_engine.py`, `camera_engine.py`, `pc_media_engine.py`, `playlist_sync.py`, `adb_bridge.py`, `paired_devices.py`, `app.py`).
  - `pc/ui/` — Obsidian Cockpit WebView2 UI (`index.html`, `styles.css`, `app.js`).
  - `pc/tests/` — Pytest suite (`test_protocol.py`, `test_engines.py`).
- `android/` — Native Kotlin + Jetpack Compose Android app (minSdk 26, targetSdk 35).
  - `android/app/src/main/java/com/velodeck/app/core/` — `Protocol.kt`, `ConnectionClient.kt`, `SteeringSensor.kt`, `CustomControllerModel.kt`, `ScreenMath.kt`, `PhoneFileProvider.kt`.
  - `android/app/src/main/java/com/velodeck/app/ui/theme/` — Obsidian Cockpit tokens (`Color.kt`, `Theme.kt`).
  - `android/app/src/main/java/com/velodeck/app/features/` — `ConnectScreen.kt`, `HomeScreen.kt`, `RaceWheelScreen.kt`, `RaceSettingsSheet.kt`, `GamepadScreen.kt`, `CustomControllerScreen.kt`, `TouchpadScreen.kt`, `CameraStreamScreen.kt`, `SystemMonitorScreen.kt`, `VolumeMixerScreen.kt`.

## Commands

- **PC Tests:** `pc\.venv\Scripts\pytest.exe pc/tests -v`
- **PC Installer Build:** `powershell -ExecutionPolicy Bypass -File pc\build_installer.ps1`
- **PC Run (UI):** `pc\.venv\Scripts\python.exe pc\velodeck.py` (or `pc\start_velodeck.bat`)
- **PC Run (Headless):** `pc\.venv\Scripts\python.exe pc\velodeck.py --headless`
- **Android Tests:** `gradle testDebugUnitTest` (inside `android/`)
- **Android Build:** `gradle assembleDebug` (inside `android/`)
- **ADB Install:** `adb install -r android\app\build\outputs\apk\debug\app-debug.apk`
- **ADB USB Bridge:** `adb reverse tcp:8765 tcp:8765`

## Guardrails

- Android screens use `VeloDeckTheme`, `VeloColors`, and shared components from `ui/components`. Apply `VeloBackdrop` or `veloScreenBackground` to each screen root; use `VeloScreenHeader`, `VeloGlassCard`, and `VeloSectionLabel` where the interaction model fits. Full-screen controller surfaces may stay immersive, but must share the same tokens.
- Never force Windows auto-start silently; only register `HKCU\...\Run` when the user opts in via the installer prompt, PC UI, or tray toggle.
- Always reset virtual Xbox 360 inputs to neutral on disconnect or mode change.
- Keep all tokens and wire protocol constants aligned with `protocol/schema.md`.

## Forza Horizon 6 (Xbox build) Controller Gotchas

- FH6 GameInput only listens to the pad in **XInput slot 0**. Steam Input or the phone gamepad module holding slot 0 makes any later pad (e.g. `usb_xbox_bridge.py`) invisible in-game. Close them before launching the bridge.
- FH6 classifies every visible DirectInput joystick as a **wheel** and then ignores XInput pads. Hide the real pad with **HidHide** (cloak on, device `HID\VID_0810&PID_0001\...` hidden, the bridge's `python.exe`/`pythonw.exe` whitelisted) or the pad is never treated as a gamepad.
- A ViGEm DualShock 4 pad and Steam's virtual pad are both ignored by FH6; only the ViGEm Xbox 360 pad in slot 0 works.
- vJoy wheel mode works in FH6 but the Platoon's left stick is digital (-1/0/+1): use `--swap-sticks` to steer with the analog right stick.
