# VeloDeck Wire Protocol Specification (v1)

Single source of truth for communication between the Android client and Windows PC server on TCP port `8765`.

## 1. QR Pairing Payload (UTF-8 JSON)

```json
{
  "v": 1,
  "host": "192.168.1.100",
  "port": 8765,
  "pin": "482910",
  "name": "DESKTOP-PC"
}
```

## 2. REST API (`http://127.0.0.1:8765` — Localhost-Only Admin & Dashboard, plus Token-Gated `/api/files/*`)

Admin/dashboard endpoints require a loopback client IP (`127.0.0.1` / `::1`) and loopback `Origin` (`403` otherwise):
- `GET /api/status` — Current host info, session state, paired devices, connected client, active mode, ping ms, ViGEm & OBS Virtual Camera health.
- `GET /api/qr.png` — PNG QR code encoding the QR pairing payload.
- `POST /api/pin/regenerate` — Generates a fresh 6-digit PIN and session token; disconnects existing active control client cleanly.
- `GET /api/devices` — Lists paired trusted devices (`id`, `name`, `created_at`, `last_seen`).
- `POST /api/devices/{device_id}/revoke` — Revokes a paired device and disconnects it if currently active.
- `POST /api/devices/revoke-all` — Revokes all paired devices and disconnects any active session.
- `GET /api/adb/devices` — Lists connected ADB devices (`serial`, `state`, `model`).
- `POST /api/adb/connect` — Runs `adb reverse tcp:8765 tcp:8765` on selected/first authorized device.
- `POST /api/adb/install-apk` — Installs built `app-debug.apk` to connected Android device via ADB.
- `POST /api/adb/install-tools` — Downloads Google's official `platform-tools-latest-windows.zip` (HTTPS, `dl.google.com` only, size-capped) into `pc/tools/platform-tools` when no `adb.exe` is found.
- `GET /api/camera/preview.jpg` — Latest decoded virtual camera frame (JPEG) for optional PC UI preview.
- `POST /api/gamepad/reset` — Forces virtual Xbox 360 / vJoy steering inputs back to neutral.
- `POST /api/gamepad/disconnect` — Unplugs the virtual controller (ViGEm pad or vJoy wheel) and drops incoming phone input until reconnected; reports `gamepad.suspended: true`.
- `POST /api/gamepad/connect` — Re-attaches the virtual controller for the active race driver and clears `suspended`.
- `POST /api/gamepad/driver` — Switches Race mode backend (`"vjoy"` DirectInput Wheel vs `"xinput"` Xbox 360) with mutual exclusion and persistence.
- `POST /api/gamepad/vjoy/configure` — Runs elevated `vJoyConfig.exe` setup to enable and configure vJoy Device #1 (`X`, `Y`, `Z`, `RZ`, 16 buttons, 1 POV).
- `POST /api/gamepad/test-axis` — Starts a delayed single-axis test sweep (`"steer"`, `"throttle"`, `"brake"`) for easy in-game Forza wheel binding.
- `POST /api/race-settings` — Updates live steering/pedal/layout/custom-curve tuning (`preset`, `sensitivity`, `max_angle`, `deadzone`, `linearity`, `smoothing`, `invert`, `pedal_mode`, `layout`, `custom_curve_enabled`, `custom_curve`) and pushes `race_settings` to the connected Android client.
- `POST /api/race-presets` — Saves or updates a user-created custom race preset and pushes `custom_race_presets` to the connected Android client.
- `DELETE /api/race-presets/{preset_id}` — Deletes a saved custom race preset and syncs the updated list to the connected Android client.
- `POST /api/telemetry/config` — Enables/disables opt-in Forza UDP Data Out telemetry listener (`enabled`, `port`).
- `GET /api/audio/sessions` — Returns Windows master volume/mute and per-application Core Audio session levels.
- `POST /api/audio/master` — Sets Windows master volume (`0.0..1.0`) and/or mute flag.
- `POST /api/audio/app` — Sets volume (`0.0..1.0`) and/or mute flag for an application session (`id`).
- `GET /api/autostart` — Returns Windows auto-start status (`supported`, `enabled`, `command`, `method`: `"none"|"registry"|"task"`, `run_as_admin`, `runas_compat`, `warning`).
- `POST /api/autostart` — Enables or disables Windows auto-start (`enabled`, optional `run_as_admin`) launching VeloDeck minimized to tray; uses Task Scheduler (`RunLevel=HighestAvailable`) when elevated startup is requested or RunAsAdmin compatibility flag is detected, otherwise per-user `HKCU\...\Run`.
- `GET /api/uac-helper` — Returns status of the optional `SYSTEM` UAC Secure Desktop helper service (`VeloDeckUacHelper`).
- `POST /api/uac-helper/install` — Requests explicit UAC elevation on the PC to install/start the optional `SYSTEM` UAC helper service (restricted pipe SDDL `SY` + `BA`).
- `POST /api/uac-helper/uninstall` — Requests explicit UAC elevation on the PC to stop and remove the optional `SYSTEM` UAC helper service.
- `GET /api/update/check` — Checks GitHub Releases (`kemaladlig/velodeck`) on demand for newer PC/Android versions (returns `pc_update_url`, `pc_installer_url`, `checksums_url`, `apk_url`, `install_mode`).
- `GET /api/update/progress` — Returns live installer download/verification/launch progress (`state`, `percent`, `downloaded_bytes`, `total_bytes`, `message`).
- `POST /api/update/apply-pc` — Accepts `{download_url, checksums_url?}`; in frozen `.exe` mode downloads `VeloDeck-Setup-*.exe`, verifies SHA-256 against `SHA256SUMS.txt` when present, launches silent Inno Setup upgrade (`/SILENT /NORESTART /CLOSEAPPLICATIONS /RESTARTAPPLICATIONS`), and exits; in dev mode extracts a verified PC update ZIP.
- `GET /api/phone-files/list?path=...` — Requests directory listing + storage roots from the connected phone over `/ws/control`.
- `POST /api/phone-files/pull` — Requests the connected phone to stream a file to PC `Downloads/VeloDeck`.
- `POST /api/phone-files/push?dir=...&name=...` — Stages a PC file and instructs the connected phone to stream it into `dir`.
- `POST /api/phone-files/open-downloads` — Opens PC `Downloads/VeloDeck` in Windows Explorer.
- `POST /api/phone-files/open-local` — Opens a downloaded file located inside `Downloads/VeloDeck`.
- `GET /api/playlist/status` — Returns external `yt-dlp`/`ffmpeg`/`node` availability, saved playlist profiles, active job progress, last scan diff, and last phone sync plan.
- `POST /api/playlist/profiles` — Saves or updates a YouTube playlist sync profile (URL normalized to `playlist?list=...`, local PC dir, target phone dir, format, order/m3u8 flags).
- `POST /api/playlist/select` — Marks a saved playlist profile as active.
- `DELETE /api/playlist/profiles/{profile_id}` — Deletes a saved playlist profile.
- `POST /api/playlist/scan` — Fetches playlist metadata via external `yt-dlp --flat-playlist`, compares against embedded YouTube IDs (and normalized title fallback) in the local folder, and reports missing/out-of-order/duplicate tracks.
- `POST /api/playlist/sync` — Downloads only missing tracks (with metadata + thumbnail), optionally renumbers existing tracks to match current playlist order (two-phase atomic rename), and writes a relative `.m3u8` file.
- `POST /api/playlist/reorder` — Renumbers already-downloaded tracks to match current playlist order and updates `.m3u8` without downloading.
- `POST /api/playlist/add-track` — Downloads a single YouTube video URL (stripping `list=` if present) into the chosen folder if its video ID is not already present.
- `POST /api/playlist/cancel` — Cancels the active scan, download, reorder, or phone push task.
- `POST /api/playlist/open-dir` — Opens the validated local PC music folder in Windows Explorer.
- `POST /api/playlist/phone-preview` — Compares local audio files (plus optional `.m3u8`) against the connected phone's target folder via `phone_fs_list`, surfacing exact matches and renamed-number conflicts.
- `POST /api/playlist/phone-push` — Streams missing local audio files (and `.m3u8`) to the connected phone via the existing `phone_fs_push` / `/api/phone-files/relay-download` pipeline.

Token-authenticated phone file relay endpoints (`x-velodeck-token` header or `token` query parameter + one-time `transfer_id`):
- `POST /api/phone-files/relay-upload?transfer_id=...&name=...` — Streams a pulled phone file directly into PC `Downloads/VeloDeck`.
- `GET /api/phone-files/relay-download?transfer_id=...` — Streams a staged PC file to the connected phone.

## 3. Control WebSocket (`/ws/control`)

### Authentication (Mandatory First Message)
Client MUST send within 5s of opening:
```json
{
  "type": "auth",
  "pin": "482910",
  "device": "Redmi Note 9",
  "transport": "wifi",
  "remember": true,
  "device_key": "<optional_paired_device_key>"
}
```
- Invalid PIN/device key or missing auth closes the socket with WebSocket close code `4401`.
- 5 failed auth attempts from the same IP within 60 seconds trigger a 60s lockout (`4429`).
- Cross-origin browser WebSocket requests are rejected with `4403`.
- On success, server replies:
```json
{
  "type": "auth_ok",
  "token": "<session_token>",
  "pc_name": "DESKTOP-PC",
  "mouse_state": true,
  "device_id": "dev_...",
  "device_key": "<issued_on_pin_pairing>",
  "shutdown": {"active": false, "remaining_seconds": 0, "target_epoch": null},
  "uac_helper_ready": false
}
```
- Disconnecting rotates the ephemeral session `token` and `udp_key`; UDP control packets are also bound to the authenticated client IP.

### Keepalive / Latency Measurement
Client -> Server: `{"type": "ping", "ts": 1733610000123}`
Server -> Client: `{"type": "pong", "ts": 1733610000123}`

### Mode Switching
- Mode Switching: `{"type": "mode", "mode": "home" | "race" | "gamepad" | "custom_pad" | "touchpad" | "camera" | "pc_media" | "screen" | "files" | "macros" | "monitor" | "mixer"}`
- Switching away from `race`, `gamepad`, or `custom_pad` immediately resets virtual Xbox 360 / vJoy axes/buttons to neutral.

### Compact Binary Packets (Little-Endian, 100 Hz Zero-GC Streaming)

#### `0x01` — Race Wheel Packet (9 bytes: `<BhHHH`)
Format: `struct.pack("<BhHHH", 0x01, steer_i16, throttle_u16, brake_u16, buttons_u16)` -> **9 bytes**:
- Byte 0 (`uint8`): `0x01`
- Bytes 1..2 (`int16`): `steer` in `[-32767, 32767]` mapped to `[-1.0, 1.0]`
- Bytes 3..4 (`uint16`): `throttle` in `[0, 65535]` mapped to `[0.0, 1.0]`
- Bytes 5..6 (`uint16`): `brake` in `[0, 65535]` mapped to `[0.0, 1.0]`
- Bytes 7..8 (`uint16`): `buttons` bitmask

#### `0x02` — Full Xbox 360 Gamepad Packet (15 bytes: `<BhhhhHHH`)
- Byte 0 (`uint8`): `0x02`
- Bytes 1..2 (`int16`): `lx` `[-32767, 32767]`
- Bytes 3..4 (`int16`): `ly` `[-32767, 32767]`
- Bytes 5..6 (`int16`): `rx` `[-32767, 32767]`
- Bytes 7..8 (`int16`): `ry` `[-32767, 32767]`
- Bytes 9..10 (`uint16`): `lt` `[0, 65535]`
- Bytes 11..12 (`uint16`): `rt` `[0, 65535]`
- Bytes 13..14 (`uint16`): `buttons` bitmask

#### `0x03` — Compact Relative Mouse Move Packet (5 bytes: `<Bhh`)
- Byte 0 (`uint8`): `0x03`
- Bytes 1..2 (`int16`): `dx * 10` clamped to `[-32767, 32767]`
- Bytes 3..4 (`int16`): `dy * 10` clamped to `[-32767, 32767]`

#### `0x04` — UDP Fast-Path Probe Packet (5 bytes: `<BI`)
- Byte 0 (`uint8`): `0x04`
- Bytes 1..4 (`uint32`): client `nonce` echoed back verbatim (with the 4-byte `udp_key` prefix) so the client can verify UDP reachability before routing binary mouse/controller packets over UDP.

#### `0x05` — Ordered Cumulative Mouse State Packet (20 bytes: `<BBHiihhBBBB`)
- Byte 0 (`uint8`): `0x05`
- Byte 1 (`uint8`): `epoch` (resets server cumulative baselines to `0` on change)
- Bytes 2..3 (`uint16`): wrapping `seq` (out-of-order / duplicate packets are discarded)
- Bytes 4..7 (`int32`): cumulative `dx * 10` (recovering any dropped UDP deltas on the next packet)
- Bytes 8..11 (`int32`): cumulative `dy * 10`
- Bytes 12..13 (`int16`): wrapping cumulative `scroll_x * 10`
- Bytes 14..15 (`int16`): wrapping cumulative `scroll_y * 10`
- Byte 16 (`uint8`): `held_mask` (`0x01` left, `0x02` right, `0x04` middle)
- Byte 17 (`uint8`): wrapping `left_taps` counter
- Byte 18 (`uint8`): wrapping `right_taps` counter
- Byte 19 (`uint8`): wrapping `middle_taps` counter

#### `0x07` — Ordered Absolute Touch/Mouse Packet (10 bytes: `<BBHHHBB`)
- Byte 0 (`uint8`): `0x07`
- Byte 1 (`uint8`): `epoch`
- Bytes 2..3 (`uint16`): wrapping `seq` (stale out-of-order `move` packets are discarded)
- Bytes 4..5 (`uint16`): normalized monitor `nx` in `[0, 65535]`
- Bytes 6..7 (`uint16`): normalized monitor `ny` in `[0, 65535]`
- Byte 8 (`uint8`): 1-based `monitor` index
- Byte 9 (`uint8`): `action` (`0` = `move`, `1` = `down`, `2` = `up`, `3` = `click`, `4` = `right_click`)

### Xbox 360 Button Bitmask (`uint16`, matches XInput bit positions)
- `0x0001` DPAD_UP
- `0x0002` DPAD_DOWN
- `0x0004` DPAD_LEFT
- `0x0008` DPAD_RIGHT
- `0x0010` START
- `0x0020` BACK
- `0x0040` LEFT_THUMB
- `0x0080` RIGHT_THUMB
- `0x0100` LB (LEFT_SHOULDER)
- `0x0200` RB (RIGHT_SHOULDER)
- `0x1000` A
- `0x2000` B
- `0x4000` X
- `0x8000` Y

### JSON Fallback / Control Messages
- Race JSON: `{"type":"race","steer":0.0,"throttle":0.0,"brake":0.0,"buttons":0}`
- Gamepad JSON: `{"type":"gamepad","lx":0,"ly":0,"rx":0,"ry":0,"lt":0,"rt":0,"buttons":0}`
- Mouse Move: `{"type":"mouse_move","dx":4.5,"dy":-2.0}`
- Mouse Absolute Touch: `{"type":"mouse_abs","nx":0.5,"ny":0.5,"action":"move"|"down"|"up"|"click"|"right_click","monitor":1}`
- Mouse Click: `{"type":"mouse_click","button":"left"|"right"|"middle","action":"click"|"down"|"up"}`
- On control disconnect, the PC releases mouse buttons held by that remote session, as well as held keyboard keys and gamepad state.
- Mouse Scroll: `{"type":"mouse_scroll","dx":0.0,"dy":-1.5}`
- Input Settings: `{"type":"input_settings","mouse_sensitivity":1.1,"scroll_sensitivity":1.0,"acceleration":true,"natural_scroll":false,"precision":false,"cursor_monitor":1}`
- Input UIPI / Desktop Notices (Server -> Client): `{"type":"input_notice","code":"uipi_blocked","blocked":true|false}` (elevated foreground window) and `{"type":"input_notice","code":"secure_desktop","active":true|false,"uac_live":true|false}` (Windows UAC / Secure Desktop active; `uac_live: true` indicates live capture/input via the optional elevated `VeloDeckUacHelper` service).
- Race Settings (bidirectional Client <-> Server): `{"type":"race_settings","preset":"forza_race","sensitivity":1.0,"max_angle":55.0,"deadzone":0.03,"linearity":1.35,"smoothing":0.25,"invert":false,"pedal_mode":"analog_up"|"analog_down"|"stepped_3"|"digital","pedal_steps":[25,50,100],"layout":"forza","custom_curve_enabled":false,"custom_curve":[0.25,0.5,0.75,1.0]}`
- Custom Race Presets Sync (bidirectional Client <-> Server): `{"type":"custom_race_presets","mode":"replace"|"merge","presets":[{"id":"user_a1b2c3d4","name":"Forza GT3",...}]}`
- Keyboard Unicode Text: `{"type":"key_text","text":"merhaba"}`
- Keyboard Key Action: `{"type":"key_action","key":"up"|"down"|"left"|"right"|"tab"|"delete"|"enter"|"backspace"|"escape"|"home"|"end"|"f5"|"f11"|"ctrl"|"alt"|"shift"|"win","action":"tap"|"down"|"up"}`
- Keyboard Safe Macro: `{"type":"key_combo","combo":"alt_tab"|"win_tab"|"win_d"|"alt_f4"|"screenshot"|"enter"|"backspace"|"escape"|"tab"|"delete"|"f5"|"f11"|"vol_up"|"vol_down"|"vol_mute"|"media_play"|"media_next"|"media_prev"|"copy"|"paste"|"undo"|"select_all"}`
- Keyboard Held Key (custom-controller key buttons): `{"type":"key_hold","keys":"shift+w","action":"down"|"up"|"tap"}` — `keys` is a `+`-joined spec of up to 4 allowlisted tokens (letters `a`-`z`, digits `0`-`9`, `f1`-`f12`, numpad, punctuation, navigation, media, and modifiers `ctrl`/`shift`/`alt`/`win`); unknown tokens are rejected. Duplicate `down` events are ignored, and held keys are released on mode change/disconnect.
- Camera Config: `{"type":"camera_config","width":1280,"height":720,"fps":30,"active":true}`
- Opt-in Forza Telemetry Config & Stream: Client -> Server `{"type":"telemetry_config","enabled":true,"port":5300}`; Server -> Client `{"type":"telemetry","is_race_on":true,"rpm":6500,"max_rpm":8500,"rpm_ratio":0.76,"speed_kmh":184.2,"gear":"4","tire_slip":0.2}`
- Clipboard Sync: Client -> Server `{"type":"clipboard_set","text":"..."}` / `{"type":"clipboard_get"}`; Server -> Client `{"type":"clipboard_text","text":"..."}`
- System Monitor (On-Demand): Client -> Server `{"type":"sys_stats_req"}`; Server -> Client `{"type":"sys_stats","data":{...}}`
- Real Cursor (On-Demand): Client -> Server `{"type":"cursor_req","monitor":1}`; Server -> Client `{"type":"cursor_pos","nx":0.42,"ny":0.61,"monitor":1}` (normalized to the selected monitor rect, used by the touchpad cursor map)
- Virtual Pad Link: Client -> Server `{"type":"virtual_disconnect"}` / `{"type":"virtual_connect"}`; Server -> Client `{"type":"virtual_state","gamepad":{...},"message":"..."}` where `gamepad.suspended` reports the disconnected state
- Volume Mixer (On-Demand): Client -> Server `{"type":"audio_mixer_req"}` / `{"type":"audio_set_master","volume":0.8,"muted":false}` / `{"type":"audio_set_app","id":"app:chrome.exe","volume":0.5,"muted":false}`; Server -> Client `{"type":"audio_mixer","data":{"available":true,"master":{"volume":0.8,"muted":false},"sessions":[...]}}`
- Safe Shutdown Timer: Client -> Server `{"type":"shutdown_timer","minutes":0..10080}` (`0` cancels, max 7 days) or `{"type":"shutdown_status_req"}`; Server -> Client `{"type":"action_feedback","ok":true,"message":"..."}` and `{"type":"shutdown_status","active":true|false,"remaining_seconds":0,"target_epoch":null}`.
- Phone File List RPC (Server -> Client): `{"type":"phone_fs_list","req_id":"...","path":""}`
- Phone File Pull RPC (Server -> Client): `{"type":"phone_fs_pull","transfer_id":"...","path":"/storage/emulated/0/Download/photo.jpg"}`
- Phone File Push RPC (Server -> Client): `{"type":"phone_fs_push","transfer_id":"...","dir":"/storage/emulated/0/Download","name":"doc.pdf","size":1024}`
- Phone File RPC Response (Client -> Server): `{"type":"phone_fs_res","req_id":"...","ok":true,"needs_permission":false,"path":"...","parent":"...","roots":[...],"entries":[...]}`

## 4. Camera Binary WebSocket (`/ws/camera?token=<session_token>`)

- Requires valid `token` query parameter matching `/ws/control` session token (otherwise closes with `4401`).
- Binary frames: either raw JPEG (`0xFF 0xD8...`) or prefixed with 4-byte header `b"VD" + uint8(rot_quarters) + uint8(flags)` (`flags & 1` = horizontal mirror) followed by raw JPEG bytes.
- Server rotates/mirrors on PC, uses latest-frame-wins queue (size 1) to prevent latency accumulation, and outputs RGB frames to `OBS Virtual Camera`.

## 5. Remote Desktop Screen Stream WebSocket (`/ws/screen?token=<session_token>`)

- Requires valid `token` query parameter matching `/ws/control` session token (otherwise closes with `4401`).
- Client may send JSON config messages: `{"width":1280,"height":720,"quality":72,"fps":30,"monitor":1,"draw_cursor":true}` (`draw_cursor` optional, defaults to `true`; clients drawing a local 120 Hz pointer overlay may send `false` to prevent double cursors), as well as 1-byte binary `0x06` (`ACK`) or `{"type":"ack"}` messages for credit-based flow control (up to 2 frames in flight to eliminate TCP bufferbloat).
- Server streams binary frames prefixed with a 6-byte cursor header `b"VS" + uint16(cursor_x_0_65535) + uint16(cursor_y_0_65535)` followed by raw JPEG bytes of the selected Windows monitor with the native Windows cursor composited directly into the frame (still backwards-compatible with plain `0xFF 0xD8` JPEG). Unchanged desktop frames (including unchanged cursor position/shape) are skipped between 0.75s keyframes; when Windows Secure Desktop (UAC) is active, the server attempts live capture via the optional `VeloDeckUacHelper` service and otherwise emits a keepalive status frame instead of stalling.
- Between frames the server also sends a 7-byte cursor packet `b"VC" + uint16(cursor_x_0_65535) + uint16(cursor_y_0_65535) + uint8(flags)` at up to ~120 Hz, only when the value changes. `flags` bit 0 = cursor visible (shown by Windows and inside the selected monitor). When the client has verified the UDP fast path on Wi-Fi, the server sends authenticated 11-byte cursor packets (`4-byte udp_key` + 7-byte `VC`) directly over UDP in `screen` and `touchpad` modes so cursor updates never queue behind `/ws/screen` JPEG frames; otherwise `/ws/screen` delivers `VC` over WebSocket. Clients route `VC` packets outside the latest-frame-wins frame queue and render the overlay from them; the `VS` header is a fallback for clients/servers without `VC`.
- `/ws/screen-audio?token=<session_token>` — Streams default Windows playback audio (WASAPI loopback) while Remote Desktop is active, using the same `b"PA" + uint16(sample_rate_hz / 100) + uint16(level_0_65535)` + 24 kHz 16-bit mono PCM framing as `/ws/pc-audio`. Requires valid `/ws/control` session `token` (`4401` otherwise) and closes automatically when switching away from `screen` mode or disconnecting.

## 6. PC Camera & Microphone Remote Access (`/ws/pc-camera`, `/ws/pc-audio`, `/ws/phone-mic`)

- Opt-in privacy gate on PC Dashboard (`POST /api/pc-media/permission`, `POST /api/pc-media/stop`, `GET/POST /api/pc-media/outputs`) and token-authenticated device discovery (`GET /api/pc-media/devices`).
- `/ws/pc-camera?token=<session_token>` — Requires `allow_remote_media == true` (`4403` otherwise). Client sends config JSON (`camera_index`, `width`, `height`, `fps`, `quality`); server streams `b"PM" + uint8(flags) + uint8(0)` + JPEG bytes.
- `/ws/pc-audio?token=<session_token>` — Requires `allow_remote_media == true` (`4403` otherwise). Client sends config JSON (`mic_index`, `sample_rate`); server streams `b"PA" + uint16(sample_rate_hz / 100) + uint16(level_0_65535)` + 16-bit mono PCM bytes.
- `/ws/phone-mic?token=<session_token>` — Client streams 24 kHz 16-bit mono PCM bytes from phone microphone to the selected PC playback/VB-Cable device.
