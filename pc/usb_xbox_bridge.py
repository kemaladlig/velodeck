"""Ultra-low-latency (250 Hz) DirectInput/WinMM USB Gamepad -> ViGEmBus Xbox 360 bridge."""

from __future__ import annotations

import argparse
import ctypes
import json
import os
import sys
import time
from ctypes import wintypes
from pathlib import Path
from typing import Any

import vgamepad as vg

winmm = ctypes.WinDLL("winmm")

JOY_RETURNALL = 0x000000FF
JOY_POV_CENTERED = 65535

XUSB_BUTTONS: dict[str, int] = {
    "DPAD_UP": 0x0001,
    "DPAD_DOWN": 0x0002,
    "DPAD_LEFT": 0x0004,
    "DPAD_RIGHT": 0x0008,
    "START": 0x0010,
    "BACK": 0x0020,
    "LEFT_THUMB": 0x0040,
    "RIGHT_THUMB": 0x0080,
    "LB": 0x0100,
    "RB": 0x0200,
    "A": 0x1000,
    "B": 0x2000,
    "X": 0x4000,
    "Y": 0x8000,
}

# Standard Twin USB / Platoon (VID 0x0810 / PID 0x0001) mapping
DEFAULT_BUTTON_MAP: dict[str, int] = {
    "Y": 0,           # Ust tus (1 / Ucgen)
    "B": 1,           # Sag tus (2 / Daire)
    "A": 2,           # Alt tus (3 / Carpi)
    "X": 3,           # Sol tus (4 / Kare)
    "LT": 4,          # L2
    "RT": 5,          # R2
    "LB": 6,          # L1
    "RB": 7,          # R1
    "BACK": 8,        # SELECT
    "START": 9,       # START
    "LEFT_THUMB": 10, # L3
    "RIGHT_THUMB": 11 # R3
}


class JOYCAPSW(ctypes.Structure):
    _fields_ = [
        ("wMid", wintypes.WORD),
        ("wPid", wintypes.WORD),
        ("szPname", wintypes.WCHAR * 32),
        ("wXmin", wintypes.UINT),
        ("wXmax", wintypes.UINT),
        ("wYmin", wintypes.UINT),
        ("wYmax", wintypes.UINT),
        ("wZmin", wintypes.UINT),
        ("wZmax", wintypes.UINT),
        ("wNumButtons", wintypes.UINT),
        ("wPeriodMin", wintypes.UINT),
        ("wPeriodMax", wintypes.UINT),
        ("wRmin", wintypes.UINT),
        ("wRmax", wintypes.UINT),
        ("wUmin", wintypes.UINT),
        ("wUmax", wintypes.UINT),
        ("wVmin", wintypes.UINT),
        ("wVmax", wintypes.UINT),
        ("wCaps", wintypes.UINT),
        ("wMaxAxes", wintypes.UINT),
        ("wNumAxes", wintypes.UINT),
        ("wMaxButtons", wintypes.UINT),
        ("szRegKey", wintypes.WCHAR * 32),
        ("szOEMVxD", wintypes.WCHAR * 260),
    ]


class JOYINFOEX(ctypes.Structure):
    _fields_ = [
        ("dwSize", wintypes.DWORD),
        ("dwFlags", wintypes.DWORD),
        ("dwXpos", wintypes.DWORD),
        ("dwYpos", wintypes.DWORD),
        ("dwZpos", wintypes.DWORD),
        ("dwRpos", wintypes.DWORD),
        ("dwUpos", wintypes.DWORD),
        ("dwVpos", wintypes.DWORD),
        ("dwButtons", wintypes.DWORD),
        ("dwButtonNumber", wintypes.DWORD),
        ("dwPOV", wintypes.DWORD),
        ("dwReserved1", wintypes.DWORD),
        ("dwReserved2", wintypes.DWORD),
    ]


def _config_path() -> Path:
    base = Path(os.environ.get("LOCALAPPDATA") or Path.home())
    return base / "VeloDeck" / "usb_gamepad_map.json"


def _load_button_map() -> dict[str, int]:
    path = _config_path()
    mapping = dict(DEFAULT_BUTTON_MAP)
    if path.is_file():
        try:
            raw = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(raw, dict):
                for key in DEFAULT_BUTTON_MAP:
                    if key in raw and isinstance(raw[key], int) and 0 <= raw[key] < 32:
                        mapping[key] = raw[key]
        except Exception:
            pass
    return mapping


def _save_button_map(mapping: dict[str, int]) -> None:
    path = _config_path()
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(mapping, indent=2), encoding="utf-8")


def _norm_axis(raw: int, lo: int, hi: int, invert: bool = False, deadzone: float = 0.06) -> float:
    span = max(1, hi - lo)
    val = ((raw - lo) / span) * 2.0 - 1.0
    if invert:
        val = -val
    if abs(val) <= deadzone:
        return 0.0
    scaled = (abs(val) - deadzone) / (1.0 - deadzone)
    clamped = max(0.0, min(1.0, scaled))
    return clamped if val >= 0.0 else -clamped


def _pov_to_dpad(pov: int) -> int:
    if pov == JOY_POV_CENTERED or pov > 36000:
        return 0
    mask = 0
    if pov <= 4500 or pov >= 31500:
        mask |= XUSB_BUTTONS["DPAD_UP"]
    if 4500 <= pov <= 13500:
        mask |= XUSB_BUTTONS["DPAD_RIGHT"]
    if 13500 <= pov <= 22500:
        mask |= XUSB_BUTTONS["DPAD_DOWN"]
    if 22500 <= pov <= 31500:
        mask |= XUSB_BUTTONS["DPAD_LEFT"]
    return mask


def find_usb_joystick(preferred_id: int | None = None) -> tuple[int, JOYCAPSW] | None:
    info = JOYINFOEX(dwSize=ctypes.sizeof(JOYINFOEX), dwFlags=JOY_RETURNALL)
    candidates: list[tuple[int, int, JOYCAPSW]] = []
    ids = [preferred_id] if preferred_id is not None else list(range(16))
    for jid in ids:
        if winmm.joyGetPosEx(jid, ctypes.byref(info)) != 0:
            continue
        caps = JOYCAPSW()
        if winmm.joyGetDevCapsW(jid, ctypes.byref(caps), ctypes.sizeof(caps)) != 0:
            continue
        # Skip Microsoft XInput virtual/native Xbox controllers if possible
        name_low = caps.szPname.lower()
        is_platoon = (caps.wMid == 0x0810 and caps.wPid == 0x0001)
        is_xbox = "xbox" in name_low or (caps.wMid == 0x045E)
        score = 100 if is_platoon else (0 if is_xbox else 50)
        candidates.append((score, jid, caps))
    if not candidates:
        return None
    candidates.sort(key=lambda item: item[0], reverse=True)
    _, best_id, best_caps = candidates[0]
    return best_id, best_caps


def _xinput_connected_slots() -> list[int]:
    for dll in ("xinput1_4", "xinput1_3", "xinput9_1_0"):
        try:
            xi = ctypes.WinDLL(dll)
            buf = (ctypes.c_ubyte * 16)()
            return [i for i in range(4) if xi.XInputGetState(i, buf) == 0]
        except Exception:
            continue
    return []


def _calibrate(jid: int, caps: JOYCAPSW) -> dict[str, int]:
    prompts = [
        ("A", "Bottom button (3 / X)"),
        ("B", "Right button (2 / Circle)"),
        ("X", "Left button (4 / Square)"),
        ("Y", "Top button (1 / Triangle)"),
        ("LB", "Left bumper (L1)"),
        ("RB", "Right bumper (R1)"),
        ("LT", "Left trigger (L2)"),
        ("RT", "Right trigger (R2)"),
        ("BACK", "SELECT button"),
        ("START", "START button"),
        ("LEFT_THUMB", "Left stick click (L3)"),
        ("RIGHT_THUMB", "Right stick click (R3)"),
    ]
    info = JOYINFOEX(dwSize=ctypes.sizeof(JOYINFOEX), dwFlags=JOY_RETURNALL)
    mapping = dict(DEFAULT_BUTTON_MAP)
    print("\n=== Platoon -> Xbox 360 Tus Kalibrasyonu ===")
    print("Her istenen tusa 1 kez basip birakin (gecmek icin Ctrl+C).\n")
    for xbox_key, desc in prompts:
        # Wait for release first
        while True:
            if winmm.joyGetPosEx(jid, ctypes.byref(info)) == 0 and info.dwButtons == 0:
                break
            time.sleep(0.01)
        print(f"Press -> {desc} ({xbox_key})...", end="", flush=True)
        pressed_bit = None
        while pressed_bit is None:
            if winmm.joyGetPosEx(jid, ctypes.byref(info)) == 0 and info.dwButtons:
                for b in range(32):
                    if info.dwButtons & (1 << b):
                        pressed_bit = b
                        break
            time.sleep(0.01)
        mapping[xbox_key] = pressed_bit
        print(f" OK (bit {pressed_bit})")
    _save_button_map(mapping)
    print(f"\nKaydedildi: {_config_path()}\n")
    return mapping


def _compute_frame(
    info: JOYINFOEX,
    caps: JOYCAPSW,
    btn_map: dict[str, int],
    swap_rstick: bool,
    swap_sticks: bool = False,
) -> tuple[float, float, float, float, float, float, int]:
    lx = _norm_axis(info.dwXpos, caps.wXmin, caps.wXmax, invert=False)
    ly = _norm_axis(info.dwYpos, caps.wYmin, caps.wYmax, invert=True)
    if swap_rstick:
        rx = _norm_axis(info.dwZpos, caps.wZmin, caps.wZmax, invert=False)
        ry = _norm_axis(info.dwRpos, caps.wRmin, caps.wRmax, invert=True)
    else:
        rx = _norm_axis(info.dwRpos, caps.wRmin, caps.wRmax, invert=False)
        ry = _norm_axis(info.dwZpos, caps.wZmin, caps.wZmax, invert=True)

    raw_btns = info.dwButtons
    lt = 1.0 if (raw_btns & (1 << btn_map["LT"])) else 0.0
    rt = 1.0 if (raw_btns & (1 << btn_map["RT"])) else 0.0

    mask = _pov_to_dpad(info.dwPOV)
    for key in ("A", "B", "X", "Y", "LB", "RB", "BACK", "START", "LEFT_THUMB", "RIGHT_THUMB"):
        if raw_btns & (1 << btn_map[key]):
            mask |= XUSB_BUTTONS[key]
    if swap_sticks:
        # Bu kolda sag stick analog (Z/R), sol stick dijital (X/Y):
        # surus girdilerinde analog stick'i sol stick yerine kullan.
        lx, rx = rx, lx
        ly, ry = ry, ly
    return lx, ly, rx, ry, lt, rt, mask


def _apply_to_pad(
    pad: vg.VX360Gamepad,
    frame: tuple[float, float, float, float, float, float, int],
) -> None:
    lx, ly, rx, ry, lt, rt, mask = frame
    pad.report.wButtons = mask & 0xFFFF
    pad.report.bLeftTrigger = int(round(lt * 255))
    pad.report.bRightTrigger = int(round(rt * 255))
    pad.report.sThumbLX = int(round(lx * 32767))
    pad.report.sThumbLY = int(round(ly * 32767))
    pad.report.sThumbRX = int(round(rx * 32767))
    pad.report.sThumbRY = int(round(ry * 32767))
    pad.update()


# XInput bit -> DS4 button bit (uygulama: FH6 Xbox 360'i yok sayinca HID DS4 dener)
_DS4_BTN: tuple[tuple[int, int], ...] = (
    (0x1000, 1 << 5),   # A -> CROSS
    (0x2000, 1 << 6),   # B -> CIRCLE
    (0x4000, 1 << 4),   # X -> SQUARE
    (0x8000, 1 << 7),   # Y -> TRIANGLE
    (0x0100, 1 << 8),   # LB -> SHOULDER_LEFT
    (0x0200, 1 << 9),   # RB -> SHOULDER_RIGHT
    (0x0020, 1 << 12),  # BACK -> SHARE
    (0x0010, 1 << 13),  # START -> OPTIONS
    (0x0040, 1 << 14),  # LEFT_THUMB
    (0x0080, 1 << 15),  # RIGHT_THUMB
)
_DS4_DPAD: dict[tuple[int, int], int] = {
    (0, 1): 0x0, (1, 1): 0x1, (1, 0): 0x2, (1, -1): 0x3,
    (0, -1): 0x4, (-1, -1): 0x5, (-1, 0): 0x6, (-1, 1): 0x7, (0, 0): 0x8,
}


def _apply_to_ds4(
    pad: vg.VDS4Gamepad,
    frame: tuple[float, float, float, float, float, float, int],
) -> None:
    lx, ly, rx, ry, lt, rt, mask = frame
    # DS4 HID eksenleri: 128 merkez, Y yukari = deger azalir (frame ly yukari pozitif)
    pad.report.bThumbLX = max(0, min(255, 128 + round(lx * 127)))
    pad.report.bThumbLY = max(0, min(255, 128 - round(ly * 127)))
    pad.report.bThumbRX = max(0, min(255, 128 + round(rx * 127)))
    pad.report.bThumbRY = max(0, min(255, 128 - round(ry * 127)))
    buttons = 0
    for xbit, dbit in _DS4_BTN:
        if mask & xbit:
            buttons |= dbit
    if lt > 0:
        buttons |= 1 << 10  # TRIGGER_LEFT (dijital)
    if rt > 0:
        buttons |= 1 << 11  # TRIGGER_RIGHT (dijital)
    dx = (1 if mask & XUSB_BUTTONS["DPAD_RIGHT"] else 0) - (1 if mask & XUSB_BUTTONS["DPAD_LEFT"] else 0)
    dy = (1 if mask & XUSB_BUTTONS["DPAD_UP"] else 0) - (1 if mask & XUSB_BUTTONS["DPAD_DOWN"] else 0)
    buttons |= _DS4_DPAD[(dx, dy)] & 0xF
    pad.report.wButtons = buttons & 0xFFFF
    pad.report.bTriggerL = int(round(lt * 255))
    pad.report.bTriggerR = int(round(rt * 255))
    pad.update()


def _apply_frame(
    pad: vg.VX360Gamepad,
    info: JOYINFOEX,
    caps: JOYCAPSW,
    btn_map: dict[str, int],
    swap_rstick: bool,
) -> tuple[float, float, float, float, float, float, int]:
    frame = _compute_frame(info, caps, btn_map, swap_rstick)
    _apply_to_pad(pad, frame)
    return frame


def _format_buttons(mask: int) -> str:
    pressed = [name for name, bit in XUSB_BUTTONS.items() if mask & bit]
    return " ".join(pressed) if pressed else "-"


def _lock_path() -> Path:
    base = Path(os.environ.get("LOCALAPPDATA") or Path.home())
    return base / "VeloDeck" / "usb_bridge.lock"


def _pid_alive(pid: int) -> bool:
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    kernel32.OpenProcess.restype = wintypes.HANDLE
    handle = kernel32.OpenProcess(0x1000, False, pid)  # PROCESS_QUERY_LIMITED_INFORMATION
    if not handle:
        return False
    try:
        code = wintypes.DWORD(0)
        kernel32.GetExitCodeProcess.argtypes = [wintypes.HANDLE, ctypes.POINTER(wintypes.DWORD)]
        return bool(kernel32.GetExitCodeProcess(handle, ctypes.byref(code))) and code.value == 259  # STILL_ACTIVE
    finally:
        kernel32.CloseHandle(handle)


def _acquire_single_instance() -> bool:
    """Ikinci kopru ayni cikisi (sanal kol) ikinci kez yaratmasin."""
    path = _lock_path()
    try:
        if path.is_file():
            pid = int(path.read_text(encoding="utf-8").strip() or 0)
            if pid and pid != os.getpid() and _pid_alive(pid):
                print(f"[ERROR] Bridge is already running (PID {pid}). Close that window first.")
                return False
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(str(os.getpid()), encoding="utf-8")
    except Exception:
        return True  # kilit yazilamazsa kopruyu bloklama
    import atexit

    def _release() -> None:
        try:
            if path.is_file() and path.read_text(encoding="utf-8").strip() == str(os.getpid()):
                path.unlink()
        except Exception:
            pass

    atexit.register(_release)
    return True


def _disable_quick_edit() -> None:
    """Konsol penceresine yanlislikla tiklayinca Windows sureci dondurmesin.

    QuickEdit acikken tiklama, sureci "Select" modunda askıya alir; kopru
    Forza'ya sifir deger gondermeye devam etmis gibi gorunur ve tuslar
    algilanmaz. Mod yoksa (pythonw) sessizce gec.
    """
    try:
        kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
        kernel32.GetStdHandle.argtypes = [wintypes.DWORD]
        kernel32.GetStdHandle.restype = wintypes.HANDLE
        kernel32.GetConsoleMode.argtypes = [wintypes.HANDLE, ctypes.POINTER(wintypes.DWORD)]
        kernel32.SetConsoleMode.argtypes = [wintypes.HANDLE, wintypes.DWORD]
        handle = kernel32.GetStdHandle(0xFFFFFFF6)  # STD_INPUT_HANDLE
        mode = wintypes.DWORD(0)
        if kernel32.GetConsoleMode(handle, ctypes.byref(mode)):
            kernel32.SetConsoleMode(handle, mode.value & ~0x0040)  # ENABLE_QUICK_EDIT_MODE
    except Exception:
        pass


def main() -> int:
    parser = argparse.ArgumentParser(description="USB Gamepad -> Xbox 360 Bridge")
    parser.add_argument("--joy-id", type=int, default=None)
    parser.add_argument("--swap-lr", action="store_true", help="Swap L1/L2 and R1/R2")
    parser.add_argument("--swap-rstick", action="store_true", help="Swap Right Stick Z/R axes")
    parser.add_argument("--calibrate", action="store_true", help="Interactive button calibration")
    parser.add_argument("--test-once", action="store_true", help="Verify controller & output once and exit")
    parser.add_argument("--vjoy", action="store_true", help="Output via vJoy steering wheel (DirectInput) instead of ViGEm Xbox 360")
    parser.add_argument("--ds4", action="store_true", help="Output via ViGEm DualShock 4 (HID) instead of Xbox 360")
    parser.add_argument("--swap-sticks", action="store_true", help="Swap left/right stick axes (this pad: right stick analog, left stick digital)")
    args = parser.parse_args()

    _disable_quick_edit()

    found = find_usb_joystick(args.joy_id)
    if found is None:
        print("[ERROR] USB gamepad not found. Make sure the pad is plugged in.")
        print(" -> Start the bridge from the 'Platoon Xbox Controller' desktop shortcut.")
        return 1
    jid, caps = found
    print(f"[OK] Pad detected: {caps.szPname} (Slot {jid}, VID={hex(caps.wMid)}, PID={hex(caps.wPid)}, {caps.wNumAxes} axes, {caps.wNumButtons} buttons)")

    if args.calibrate:
        _calibrate(jid, caps)
        return 0

    btn_map = _load_button_map()
    if args.swap_lr:
        btn_map["LB"], btn_map["LT"] = btn_map["LT"], btn_map["LB"]
        btn_map["RB"], btn_map["RT"] = btn_map["RT"], btn_map["RB"]

    if not args.test_once and not args.calibrate and not _acquire_single_instance():
        return 3

    # Cikis yolu tek secilir: Forza'da vJoy direksiyon ile sanal Xbox ayni anda
    # takili olursa oyun sanal Xbox'u yok sayiyor (VeloDeck gamepad_engine notu).
    wheel = None
    pad = None
    ds4pad = None
    if args.vjoy:
        from server.vjoy_wheel import VJoyWheel

        wheel = VJoyWheel()
        probe = wheel.probe()
        if not probe.get("driver_enabled") or probe.get("error"):
            print("[INFO] vJoy is not ready, configuring (admin permission may be requested)...")
            ok, msg = wheel.configure_elevated()
            print(f" -> {msg}")
            if not ok:
                print("[ERROR] vJoy could not be configured. Retry from the desktop shortcut.")
                return 2
        if not wheel.ensure_acquired():
            print(f"[ERROR] Could not acquire vJoy device: {wheel.last_error}")
            return 2
        print("[OK] Virtual vJoy wheel active (Device #1, DirectInput)!")
    elif args.ds4:
        last_exc_ds4: Exception | None = None
        for _attempt in range(10):
            try:
                ds4pad = vg.VDS4Gamepad()
                break
            except Exception as exc:
                last_exc_ds4 = exc
                time.sleep(0.5)
        if ds4pad is None:
            print(f"[ERROR] Could not create the virtual DualShock 4: {last_exc_ds4}")
            return 2
        time.sleep(0.2)
        print("[OK] Virtual DualShock 4 (HID) active!")
    else:
        # ViGEmBus, ozellikle restart sonrasi ilk denemede TARGET_NOT_PLUGGED_IN
        # dondurebiliyor; kisa araliklarla tekrar dene.
        occupied = _xinput_connected_slots()
        if occupied:
            print(f"[WARN] XInput slot {occupied[0]} is already occupied (Steam Input or the VeloDeck phone module?).")
            print(" -> Forza only listens to the pad in SLOT 0, so it may not appear in-game.")
            print(" -> Close Steam Input / the phone module and restart the bridge.")
        last_exc: Exception | None = None
        for _attempt in range(10):
            try:
                pad = vg.VX360Gamepad()
                break
            except Exception as exc:
                last_exc = exc
                time.sleep(0.5)
        if pad is None:
            print(f"[ERROR] Could not create the virtual Xbox 360 pad: {last_exc}")
            print(" -> Make sure the ViGEmBus driver is loaded (reboot the PC if needed).")
            return 2
        time.sleep(0.2)
        slots = _xinput_connected_slots()
        print(f"[OK] Virtual Xbox 360 (XInput) active! Occupied XInput slots: {slots}")

    info = JOYINFOEX(dwSize=ctypes.sizeof(JOYINFOEX), dwFlags=JOY_RETURNALL)
    if args.test_once:
        if winmm.joyGetPosEx(jid, ctypes.byref(info)) == 0:
            frame = _compute_frame(info, caps, btn_map, args.swap_rstick, swap_sticks=args.swap_sticks)
            if wheel is not None:
                wheel.update(frame[0], frame[5], frame[4], frame[6])
            elif ds4pad is not None:
                _apply_to_ds4(ds4pad, frame)
            elif pad is not None:
                _apply_to_pad(pad, frame)
        if wheel is not None:
            wheel.reset_neutral()
            wheel.close()
            return 0
        if ds4pad is not None:
            ds4pad.reset()
            ds4pad.update()
            return 0
        assert pad is not None
        pad.reset()
        pad.update()
        return 0 if _xinput_connected_slots() else 2

    print(" -> Keep the red ANALOG light on the pad lit.")
    if wheel is not None:
        print(" -> Left stick = steering, RT = throttle, LT = brake. D-pad navigates menus.")
        print(" -> Forza'da Ayarlar > Kontroller > Direksiyon (vJoy) tuslarini baglayin. Durdurmak icin Ctrl+C.\n")
    elif ds4pad is not None:
        print(" -> Kol artik DualShock 4 (HID) olarak gorunur. Durdurmak icin Ctrl+C.\n")
    else:
        print(" -> Forza'da kontrolcu artik Xbox 360 Gamepad olarak gorunur. Durdurmak icin Ctrl+C.\n")

    winmm.timeBeginPeriod(1)
    last_print = 0.0
    try:
        while True:
            t0 = time.monotonic()
            rc = winmm.joyGetPosEx(jid, ctypes.byref(info))
            if rc == 0:
                frame = _compute_frame(info, caps, btn_map, args.swap_rstick, swap_sticks=args.swap_sticks)
                lx, ly, rx, ry, lt, rt, mask = frame
                if wheel is not None:
                    # update(steer, throttle, brake, xinput_mask): RT=gaz ekseni, LT=fren ekseni
                    wheel.update(lx, rt, lt, mask)
                elif ds4pad is not None:
                    _apply_to_ds4(ds4pad, frame)
                elif pad is not None:
                    _apply_to_pad(pad, frame)
                if t0 - last_print >= 0.08:
                    last_print = t0
                    line = (
                        f"L({lx:+.2f},{ly:+.2f}) R({rx:+.2f},{ry:+.2f}) "
                        f"LT:{int(lt*100):3d}% RT:{int(rt*100):3d}% Btn:[{_format_buttons(mask)}]"
                    )
                    print(f"\r{line:<82}", end="", flush=True)
            else:
                if wheel is not None:
                    wheel.reset_neutral()
                elif ds4pad is not None:
                    ds4pad.reset()
                    ds4pad.update()
                elif pad is not None:
                    pad.reset()
                    pad.update()
            elapsed = time.monotonic() - t0
            sleep_for = 0.004 - elapsed
            if sleep_for > 0:
                time.sleep(sleep_for)
    except KeyboardInterrupt:
        pass
    finally:
        winmm.timeEndPeriod(1)
        if wheel is not None:
            wheel.reset_neutral()
            wheel.close()
            print("\n[OK] Sanal vJoy direksiyonu kapatildi.")
        elif ds4pad is not None:
            ds4pad.reset()
            ds4pad.update()
            print("\n[OK] Sanal DualShock 4 kolu kapatildi.")
        elif pad is not None:
            pad.reset()
            pad.update()
            print("\n[OK] Sanal Xbox 360 kolu kapatildi.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
