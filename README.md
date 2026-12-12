# VeloDeck

A wireless/wired control hub that connects your phone (Android) to your PC (Windows 10/11) over your **local network/USB only** - zero ads, no quality caps, nothing leaves your network.

## Features

- **Wheel (Race Mode):** 100 Hz gyro/sensor fusion, stepped analog pedals, a **real DirectInput wheel via vJoy** (Forza Horizon / Motorsport & ETS 2 compatible) or **ViGEmBus Xbox 360** output.
- **Custom Profiles & Manual Response Curve:** Saved custom profiles, two-way PC ↔ phone sync, JSON share/import and a 4-point draggable PCHIP response-curve editor.
- **Custom Home Dashboard:** Pin favorite modules to Quick Access, hide modules you do not use, and reorder pinned shortcuts; preferences are saved on the phone.
- **Optional Racing Extras:** Paddle shifting with the physical volume keys, Forza UDP 5300 live telemetry HUD (RPM LEDs + gear + speed) and redline/ABS haptics.
- **Xbox 360 Gamepad:** Dual analog sticks, D-pad, analog triggers and full button support.
- **Remote Screen, Touchpad & Macro Deck:** Multi-monitor live screen stream, automatic reconnect with stuck-input reset, 144 Hz smoothed mouse, precision mode, Unicode text input (Turkish characters supported), media/system shortcuts, two-way clipboard sync and a scheduled PC shutdown.
- **System Monitor (Optional):** CPU, RAM, NVIDIA GPU, disk, network speed and top memory processes.
- **Unlimited Virtual Camera & Phone File Explorer:** 720p/1080p 30-60 FPS **OBS Virtual Camera** streaming and unlimited two-way file transfer.

## Quick Start

### 1. One-Line PC Setup (Windows PowerShell)

```powershell
irm https://raw.githubusercontent.com/kemaladlig/velodeck/main/pc/bootstrap.ps1 | iex
```

Or download `VeloDeck-v*-Paket.zip` from [GitHub Releases](https://github.com/kemaladlig/velodeck/releases), extract it and run `VeloDeck_Kur.bat`.

### 2. Android APK

- Install `VeloDeck-v*.apk` from [GitHub Releases](https://github.com/kemaladlig/velodeck/releases) (or use the **Install APK** button in the PC panel over USB).
- Future versions update in place via the **Update** button in the PC panel or **Check for Updates** in the Android app - your settings and profiles are kept.

## Real Steering Wheel for Forza Horizon / Motorsport (vJoy)

1. Install the Windows 11 compatible **vJoy 2.1.9.1** driver.
2. In the VeloDeck PC panel choose **Wheel & Pad → DirectInput Wheel (vJoy)** and click **Enable & Configure vJoy** (VeloDeck hides its virtual Xbox 360 pad automatically).
3. On Steam, open Forza Properties → Controller → **Disable Steam Input**.
4. In-game, on **Controls → Wheel**, press **Right Arrow** on the keyboard to open **Custom Wheel Profile 1**, then bind the axes with the **3 s** test buttons in the panel.

## Privacy & Security

- **Fully Local:** All traffic stays on your home Wi-Fi or the USB ADB bridge; there is no cloud server and no telemetry.
- **Local Admin & Pairing:** The PC panel is reachable only via `127.0.0.1`, PIN attempts are rate-limited (`60 s` lock after `5` failures) and device keys are stored as SHA-256 hashes.
- **Opt-in Auto-Start:** Nothing is added to the Windows startup key unless you enable it (PC panel or tray menu); tray **Quit** fully closes the program.
