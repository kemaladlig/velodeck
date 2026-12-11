"""Virtual DirectInput Steering Wheel engine backed by vJoy (vJoyInterface.dll)."""

from __future__ import annotations

import base64
import ctypes
import os
import shutil
import subprocess
import threading
import time
from pathlib import Path
from typing import Any

from .protocol import clamp_float

# HID Usage IDs expected by vJoyInterface.dll
HID_USAGE_X = 0x30
HID_USAGE_Y = 0x31
HID_USAGE_Z = 0x32
HID_USAGE_RX = 0x33
HID_USAGE_RY = 0x34
HID_USAGE_RZ = 0x35
HID_USAGE_SL0 = 0x36

# GetVJDStatus return codes
VJD_STAT_OWN = 0
VJD_STAT_FREE = 1
VJD_STAT_BUSY = 2
VJD_STAT_MISS = 3
VJD_STAT_UNKN = 4

# CRITICAL: In vJoy, 0 means North/Up; 0xFFFFFFFF is neutral.
POV_NEUTRAL = 0xFFFFFFFF

DEFAULT_AXIS_MIN = 1
DEFAULT_AXIS_MAX = 32768

# Deterministic mapping from XInput button bits to 1-based vJoy button numbers
XINPUT_TO_VJOY_BTN: tuple[tuple[int, int], ...] = (
    (0x1000, 1),   # A
    (0x2000, 2),   # B
    (0x4000, 3),   # X
    (0x8000, 4),   # Y
    (0x0100, 5),   # LB
    (0x0200, 6),   # RB
    (0x0020, 7),   # BACK
    (0x0010, 8),   # START
    (0x0040, 9),   # LEFT_THUMB
    (0x0080, 10),  # RIGHT_THUMB
    (0x0001, 11),  # DPAD_UP
    (0x0002, 12),  # DPAD_DOWN
    (0x0004, 13),  # DPAD_LEFT
    (0x0008, 14),  # DPAD_RIGHT
)

_DPAD_UP = 0x0001
_DPAD_DOWN = 0x0002
_DPAD_LEFT = 0x0004
_DPAD_RIGHT = 0x0008

_CONT_POV_DIR: dict[tuple[int, int], int] = {
    (0, 1): 0,        # Up
    (1, 1): 4500,     # Up-Right
    (1, 0): 9000,     # Right
    (1, -1): 13500,   # Down-Right
    (0, -1): 18000,   # Down
    (-1, -1): 22500,  # Down-Left
    (-1, 0): 27000,   # Left
    (-1, 1): 31500,   # Up-Left
}

_DISC_POV_DIR: dict[tuple[int, int], int] = {
    (0, 1): 0,   # North
    (1, 0): 1,   # East
    (0, -1): 2,  # South
    (-1, 0): 3,  # West
}

_AXIS_LIST: tuple[tuple[str, int], ...] = (
    ("X", HID_USAGE_X),
    ("Y", HID_USAGE_Y),
    ("Z", HID_USAGE_Z),
    ("RX", HID_USAGE_RX),
    ("RZ", HID_USAGE_RZ),
    ("SL0", HID_USAGE_SL0),
)


class JOYSTICK_POSITION_V2(ctypes.Structure):
    """Exact Windows x64 vJoy 2.1.9 JOYSTICK_POSITION_V2 layout (108 bytes)."""

    _fields_ = [
        ("bDevice", ctypes.c_ubyte),
        ("wThrottle", ctypes.c_long),
        ("wRudder", ctypes.c_long),
        ("wAileron", ctypes.c_long),
        ("wAxisX", ctypes.c_long),
        ("wAxisY", ctypes.c_long),
        ("wAxisZ", ctypes.c_long),
        ("wAxisXRot", ctypes.c_long),
        ("wAxisYRot", ctypes.c_long),
        ("wAxisZRot", ctypes.c_long),
        ("wSlider", ctypes.c_long),
        ("wDial", ctypes.c_long),
        ("wWheel", ctypes.c_long),
        ("wAxisVX", ctypes.c_long),
        ("wAxisVY", ctypes.c_long),
        ("wAxisVZ", ctypes.c_long),
        ("wAxisVBRX", ctypes.c_long),
        ("wAxisVBRY", ctypes.c_long),
        ("wAxisVBRZ", ctypes.c_long),
        ("lButtons", ctypes.c_long),
        ("bHats", ctypes.c_ulong),
        ("bHatsEx1", ctypes.c_ulong),
        ("bHatsEx2", ctypes.c_ulong),
        ("bHatsEx3", ctypes.c_ulong),
        ("lButtonsEx1", ctypes.c_long),
        ("lButtonsEx2", ctypes.c_long),
        ("lButtonsEx3", ctypes.c_long),
    ]


def map_signed_axis(value: float, axis_min: int = DEFAULT_AXIS_MIN, axis_max: int = DEFAULT_AXIS_MAX) -> int:
    """Map normalized [-1.0, 1.0] into integer [axis_min, axis_max] centered at midpoint."""
    clamped = clamp_float(value, -1.0, 1.0)
    if axis_max <= axis_min:
        return axis_min
    center = (axis_min + axis_max) / 2.0
    half_span = (axis_max - axis_min) / 2.0
    mapped = round(center + clamped * half_span)
    return max(axis_min, min(axis_max, mapped))


def map_unsigned_axis(value: float, axis_min: int = DEFAULT_AXIS_MIN, axis_max: int = DEFAULT_AXIS_MAX) -> int:
    """Map normalized [0.0, 1.0] into integer [axis_min, axis_max]."""
    clamped = clamp_float(value, 0.0, 1.0)
    if axis_max <= axis_min:
        return axis_min
    mapped = round(axis_min + clamped * (axis_max - axis_min))
    return max(axis_min, min(axis_max, mapped))


def map_xinput_buttons_to_vjoy(mask: int, max_buttons: int = 32) -> int:
    """Convert XInput bitmask to vJoy 32-bit lButtons bitmask (up to max_buttons)."""
    limit = max(0, min(32, int(max_buttons)))
    out = 0
    for xbit, btn_num in XINPUT_TO_VJOY_BTN:
        if btn_num <= limit and (mask & xbit):
            out |= 1 << (btn_num - 1)
    return out


def _dpad_vector(mask: int) -> tuple[int, int]:
    dx = (1 if (mask & _DPAD_RIGHT) else 0) - (1 if (mask & _DPAD_LEFT) else 0)
    dy = (1 if (mask & _DPAD_UP) else 0) - (1 if (mask & _DPAD_DOWN) else 0)
    return dx, dy


def map_dpad_to_cont_pov(mask: int) -> int:
    """Map XInput D-Pad bits to vJoy continuous POV (1/100 degree or POV_NEUTRAL)."""
    return _CONT_POV_DIR.get(_dpad_vector(mask), POV_NEUTRAL)


def map_dpad_to_disc_pov(mask: int) -> int:
    """Map XInput D-Pad bits to vJoy discrete POV (0=N, 1=E, 2=S, 3=W, or POV_NEUTRAL)."""
    return _DISC_POV_DIR.get(_dpad_vector(mask), POV_NEUTRAL)


# shutil.which() scans every PATH entry and costs ~28 ms per call on Windows;
# it previously ran on EVERY vJoy probe (20x/s dashboard + per steering packet),
# stalling the asyncio event loop. Resolve once, check cheap paths first.
_vjoy_dll_cache: Path | None = None
_vjoy_dll_cache_resolved = False
_vjoy_config_cache: dict[str, Path | None] = {}


def _first_existing(candidates: list[Path]) -> Path | None:
    for cand in candidates:
        try:
            if cand.is_file():
                return cand
        except OSError:
            continue
    return None


def find_vjoy_dll() -> Path | None:
    """Locate vJoyInterface.dll on Windows (result cached for the process lifetime)."""
    global _vjoy_dll_cache, _vjoy_dll_cache_resolved
    if _vjoy_dll_cache_resolved:
        return _vjoy_dll_cache
    candidates: list[Path] = []
    env_dll = os.environ.get("VELODECK_VJOY_DLL", "").strip()
    if env_dll:
        candidates.append(Path(env_dll))
    for env_key in ("PROGRAMFILES", "ProgramW6432", "PROGRAMFILES(X86)"):
        base = os.environ.get(env_key, "").strip()
        if base:
            candidates.append(Path(base) / "vJoy" / "x64" / "vJoyInterface.dll")
    candidates.append(Path(r"C:\Program Files\vJoy\x64\vJoyInterface.dll"))

    found = _first_existing(candidates)
    if found is None:
        which_dll = shutil.which("vJoyInterface.dll")
        if which_dll:
            found = Path(which_dll)
    _vjoy_dll_cache = found
    _vjoy_dll_cache_resolved = True
    return found


def find_vjoy_config_exe(dll_path: Path | None = None) -> Path | None:
    """Locate vJoyConfig.exe next to vJoyInterface.dll or in standard Program Files path (cached)."""
    cache_key = str(dll_path) if dll_path is not None else ""
    if cache_key in _vjoy_config_cache:
        return _vjoy_config_cache[cache_key]
    candidates: list[Path] = []
    if dll_path is not None:
        candidates.append(dll_path.parent / "vJoyConfig.exe")
    for env_key in ("PROGRAMFILES", "ProgramW6432", "PROGRAMFILES(X86)"):
        base = os.environ.get(env_key, "").strip()
        if base:
            candidates.append(Path(base) / "vJoy" / "x64" / "vJoyConfig.exe")
    candidates.append(Path(r"C:\Program Files\vJoy\x64\vJoyConfig.exe"))

    found = _first_existing(candidates)
    if found is None:
        which_exe = shutil.which("vJoyConfig.exe")
        if which_exe:
            found = Path(which_exe)
    _vjoy_config_cache[cache_key] = found
    return found


class VJoyWheel:
    """Thread-safe virtual DirectInput steering wheel backed by vJoy."""

    def __init__(
        self,
        device_id: int = 1,
        dll: Any = None,
        dll_path: Path | None = None,
    ) -> None:
        self._device_id = max(1, min(16, int(device_id)))
        self._lock = threading.Lock()
        self._dll_injected = dll is not None
        self._dll: Any = dll
        self._dll_path: Path | None = dll_path
        self._acquired = False
        self._axes: list[str] = []
        self._axis_ranges: dict[int, tuple[int, int]] = {}
        self._throttle_usage: int | None = None
        self._brake_usage: int | None = None
        self._button_count = 0
        self._cont_pov_count = 0
        self._disc_pov_count = 0
        self._last_error = ""
        # Last full probe() result + timestamp; get_live_state() (20 Hz dashboard
        # polling) reuses it for a couple of seconds instead of re-inspecting the
        # device (~20 native calls) on every status build.
        self._probe_cache: dict[str, object] | None = None
        self._probe_ts: float = 0.0
        if self._dll is not None:
            self._bind_signatures(self._dll)

    @property
    def device_id(self) -> int:
        return self._device_id

    @property
    def last_error(self) -> str:
        with self._lock:
            return self._last_error

    @staticmethod
    def _bind_signatures(dll: Any) -> None:
        specs: dict[str, tuple[list[Any], Any]] = {
            "vJoyEnabled": ([], ctypes.c_bool),
            "GetvJoyVersion": ([], ctypes.c_short),
            "GetVJDStatus": ([ctypes.c_uint], ctypes.c_int),
            "AcquireVJD": ([ctypes.c_uint], ctypes.c_bool),
            "RelinquishVJD": ([ctypes.c_uint], None),
            "ResetVJD": ([ctypes.c_uint], ctypes.c_bool),
            "UpdateVJD": ([ctypes.c_uint, ctypes.POINTER(JOYSTICK_POSITION_V2)], ctypes.c_bool),
            "GetVJDAxisExist": ([ctypes.c_uint, ctypes.c_uint], ctypes.c_bool),
            "GetVJDAxisMin": ([ctypes.c_uint, ctypes.c_uint, ctypes.POINTER(ctypes.c_long)], ctypes.c_bool),
            "GetVJDAxisMax": ([ctypes.c_uint, ctypes.c_uint, ctypes.POINTER(ctypes.c_long)], ctypes.c_bool),
            "GetVJDButtonNumber": ([ctypes.c_uint], ctypes.c_int),
            "GetVJDContPovNumber": ([ctypes.c_uint], ctypes.c_int),
            "GetVJDDiscPovNumber": ([ctypes.c_uint], ctypes.c_int),
        }
        for name, (argtypes, restype) in specs.items():
            fn = getattr(dll, name, None)
            if fn is not None:
                try:
                    fn.argtypes = argtypes
                    fn.restype = restype
                except (AttributeError, TypeError):
                    pass

    def _load_dll_locked(self) -> Any:
        if self._dll is not None:
            return self._dll
        path = self._dll_path if (self._dll_path is not None and self._dll_path.is_file()) else find_vjoy_dll()
        if path is None:
            return None
        self._dll_path = path
        try:
            loaded = ctypes.WinDLL(str(path))
            self._bind_signatures(loaded)
            self._dll = loaded
            return loaded
        except OSError as exc:
            self._last_error = f"vJoyInterface.dll yuklenemedi: {exc}"
            return None

    def _read_axis_range_locked(self, dll: Any, usage: int) -> tuple[int, int]:
        lo = ctypes.c_long(DEFAULT_AXIS_MIN)
        hi = ctypes.c_long(DEFAULT_AXIS_MAX)
        ok_min = bool(dll.GetVJDAxisMin(self._device_id, usage, ctypes.byref(lo)))
        ok_max = bool(dll.GetVJDAxisMax(self._device_id, usage, ctypes.byref(hi)))
        lo_val = int(lo.value) if ok_min else DEFAULT_AXIS_MIN
        hi_val = int(hi.value) if ok_max else DEFAULT_AXIS_MAX
        if hi_val <= lo_val:
            return DEFAULT_AXIS_MIN, DEFAULT_AXIS_MAX
        return lo_val, hi_val

    def _inspect_device_locked(self, dll: Any) -> tuple[bool, dict[str, object]]:
        cfg_exe = find_vjoy_config_exe(self._dll_path)
        if not bool(dll.vJoyEnabled()):
            err = "vJoy surucusu kapali veya etkin degil."
            self._last_error = err
            return False, {
                "dll_found": True,
                "driver_enabled": False,
                "acquired": False,
                "axes": [],
                "throttle_axis": "",
                "brake_axis": "",
                "button_count": 0,
                "can_configure": cfg_exe is not None,
                "error": err,
            }

        status = int(dll.GetVJDStatus(self._device_id))
        if status == VJD_STAT_MISS:
            err = f"vJoy Cihaz #{self._device_id} tanimli degil."
            self._last_error = err
            return False, {
                "dll_found": True,
                "driver_enabled": True,
                "acquired": False,
                "axes": [],
                "throttle_axis": "",
                "brake_axis": "",
                "button_count": 0,
                "can_configure": cfg_exe is not None,
                "error": err,
            }
        if status == VJD_STAT_BUSY:
            err = f"vJoy Cihaz #{self._device_id} baska bir uygulama tarafindan kullaniliyor."
            self._last_error = err
            return False, {
                "dll_found": True,
                "driver_enabled": True,
                "acquired": False,
                "axes": [],
                "throttle_axis": "",
                "brake_axis": "",
                "button_count": 0,
                "can_configure": cfg_exe is not None,
                "error": err,
            }
        if status not in (VJD_STAT_OWN, VJD_STAT_FREE):
            err = f"vJoy Cihaz #{self._device_id} durumu bilinmiyor ({status})."
            self._last_error = err
            return False, {
                "dll_found": True,
                "driver_enabled": True,
                "acquired": False,
                "axes": [],
                "throttle_axis": "",
                "brake_axis": "",
                "button_count": 0,
                "can_configure": cfg_exe is not None,
                "error": err,
            }

        axes: list[str] = []
        ranges: dict[int, tuple[int, int]] = {}
        for name, usage in _AXIS_LIST:
            if bool(dll.GetVJDAxisExist(self._device_id, usage)):
                axes.append(name)
                ranges[usage] = self._read_axis_range_locked(dll, usage)

        # Steering requires X; throttle prefers Y (fallback RX); brake picks ONE axis (Z -> RZ -> SL0).
        throttle_usage = HID_USAGE_Y if HID_USAGE_Y in ranges else (HID_USAGE_RX if HID_USAGE_RX in ranges else None)
        if HID_USAGE_Z in ranges:
            brake_usage = HID_USAGE_Z
        elif HID_USAGE_RZ in ranges:
            brake_usage = HID_USAGE_RZ
        elif HID_USAGE_SL0 in ranges:
            brake_usage = HID_USAGE_SL0
        else:
            brake_usage = None

        btn_count = max(0, int(dll.GetVJDButtonNumber(self._device_id)))
        cont_pov = max(0, int(dll.GetVJDContPovNumber(self._device_id)))
        disc_pov = max(0, int(dll.GetVJDDiscPovNumber(self._device_id)))

        self._axes = axes
        self._axis_ranges = ranges
        self._throttle_usage = throttle_usage
        self._brake_usage = brake_usage
        self._button_count = btn_count
        self._cont_pov_count = cont_pov
        self._disc_pov_count = disc_pov

        usage_names = {
            HID_USAGE_X: "X",
            HID_USAGE_Y: "Y",
            HID_USAGE_Z: "Z",
            HID_USAGE_RX: "RX",
            HID_USAGE_RZ: "RZ",
            HID_USAGE_SL0: "SL0",
        }
        throttle_name = usage_names.get(throttle_usage, "") if throttle_usage is not None else ""
        brake_name = usage_names.get(brake_usage, "") if brake_usage is not None else ""

        missing_axes: list[str] = []
        if HID_USAGE_X not in ranges:
            missing_axes.append("X (Direksiyon)")
        if throttle_usage is None:
            missing_axes.append("Y (Gaz)")
        if brake_usage is None:
            missing_axes.append("Z/RZ (Fren)")

        err = ""
        if missing_axes:
            err = f"vJoy eksenleri eksik: {', '.join(missing_axes)}."
        self._last_error = err

        return len(missing_axes) == 0, {
            "dll_found": True,
            "driver_enabled": True,
            "acquired": self._acquired,
            "axes": list(axes),
            "throttle_axis": throttle_name,
            "brake_axis": brake_name,
            "button_count": btn_count,
            "can_configure": cfg_exe is not None,
            "error": err,
        }

    def probe(self, max_age_s: float = 0.0) -> dict[str, object]:
        """Inspect vJoy availability, driver status, and configured axes without modifying OS state.

        With ``max_age_s > 0`` a recently cached result is returned instead of
        re-running the full device inspection (the ``acquired`` flag is always
        refreshed from live state). Explicit callers that need ground truth
        keep the default fresh probe.
        """
        with self._lock:
            if (
                max_age_s > 0
                and self._probe_cache is not None
                and (time.monotonic() - self._probe_ts) < max_age_s
            ):
                cached = dict(self._probe_cache)
                cached["axes"] = list(self._probe_cache.get("axes") or [])  # type: ignore[arg-type]
                cached["acquired"] = self._acquired
                return cached
            dll = self._load_dll_locked()
            if dll is None:
                cfg_exe = find_vjoy_config_exe(self._dll_path)
                err = self._last_error or "vJoy surucusu kurulu degil (vJoyInterface.dll bulunamadi)."
                result: dict[str, object] = {
                    "dll_found": False,
                    "driver_enabled": False,
                    "acquired": False,
                    "axes": [],
                    "throttle_axis": "",
                    "brake_axis": "",
                    "button_count": 0,
                    "can_configure": cfg_exe is not None,
                    "error": err,
                }
                self._cache_probe_locked(result)
                return result
            _, info = self._inspect_device_locked(dll)
            self._cache_probe_locked(info)
            return info

    def _cache_probe_locked(self, info: dict[str, object]) -> None:
        cached = dict(info)
        cached["axes"] = list(info.get("axes") or [])  # type: ignore[arg-type]
        self._probe_cache = cached
        self._probe_ts = time.monotonic()

    def _build_position_locked(
        self,
        steer: float,
        throttle: float,
        brake: float,
        buttons: int,
    ) -> JOYSTICK_POSITION_V2:
        pos = JOYSTICK_POSITION_V2()
        pos.bDevice = self._device_id
        pos.bHats = POV_NEUTRAL
        pos.bHatsEx1 = POV_NEUTRAL
        pos.bHatsEx2 = POV_NEUTRAL
        pos.bHatsEx3 = POV_NEUTRAL

        x_min, x_max = self._axis_ranges.get(HID_USAGE_X, (DEFAULT_AXIS_MIN, DEFAULT_AXIS_MAX))
        pos.wAxisX = map_signed_axis(steer, x_min, x_max)

        if self._throttle_usage is not None:
            t_min, t_max = self._axis_ranges.get(self._throttle_usage, (DEFAULT_AXIS_MIN, DEFAULT_AXIS_MAX))
            t_val = map_unsigned_axis(throttle, t_min, t_max)
            if self._throttle_usage == HID_USAGE_Y:
                pos.wAxisY = t_val
            elif self._throttle_usage == HID_USAGE_RX:
                pos.wAxisXRot = t_val

        # Drive strictly ONE brake axis so Forza never sees conflicting Z + RZ pedals
        if self._brake_usage is not None:
            b_min, b_max = self._axis_ranges.get(self._brake_usage, (DEFAULT_AXIS_MIN, DEFAULT_AXIS_MAX))
            b_val = map_unsigned_axis(brake, b_min, b_max)
            if self._brake_usage == HID_USAGE_Z:
                pos.wAxisZ = b_val
            elif self._brake_usage == HID_USAGE_RZ:
                pos.wAxisZRot = b_val
            elif self._brake_usage == HID_USAGE_SL0:
                pos.wSlider = b_val

        pos.lButtons = map_xinput_buttons_to_vjoy(buttons, self._button_count or 16)
        if self._cont_pov_count > 0:
            pos.bHats = map_dpad_to_cont_pov(buttons)
        elif self._disc_pov_count > 0:
            pos.bHats = map_dpad_to_disc_pov(buttons)
        return pos

    def _ensure_acquired_locked(self) -> bool:
        # Fast path: once acquired, skip the full device inspection. Re-inspecting
        # on every 60 Hz packet (~20 native driver calls per packet, on the asyncio
        # loop) was the main source of lag spikes during play. A failed UpdateVJD
        # clears _acquired, which falls back to the slow path below. One cheap
        # vJoyEnabled() call keeps mid-session driver disables detectable.
        if self._acquired and self._dll is not None:
            if bool(self._dll.vJoyEnabled()):
                return True
            self._acquired = False
        dll = self._load_dll_locked()
        if dll is None:
            self._acquired = False
            self._last_error = self._last_error or "vJoy surucusu kurulu degil (vJoyInterface.dll bulunamadi)."
            return False

        ready, info = self._inspect_device_locked(dll)
        if not ready:
            self._acquired = False
            return False

        if self._acquired:
            return True

        if not bool(dll.AcquireVJD(self._device_id)):
            self._acquired = False
            self._last_error = f"vJoy Cihaz #{self._device_id} alinamadi (AcquireVJD basarisiz)."
            return False

        self._acquired = True
        self._last_error = ""
        neutral = self._build_position_locked(0.0, 0.0, 0.0, 0)
        dll.UpdateVJD(self._device_id, ctypes.byref(neutral))
        return True

    def ensure_acquired(self) -> bool:
        """Probe and acquire the vJoy device, centering all axes on success."""
        with self._lock:
            return self._ensure_acquired_locked()

    def update(self, steer: float, throttle: float, brake: float, buttons: int) -> bool:
        """Update vJoy steering, pedal axes, buttons, and POV hat."""
        with self._lock:
            if not self._ensure_acquired_locked():
                return False
            pos = self._build_position_locked(steer, throttle, brake, buttons)
            ok = bool(self._dll.UpdateVJD(self._device_id, ctypes.byref(pos)))
            if not ok:
                self._acquired = False
                self._last_error = f"vJoy UpdateVJD basarisiz (Cihaz #{self._device_id})."
            return ok

    def reset_neutral(self) -> None:
        """Center steering and release pedals/buttons without unplugging vJoy."""
        with self._lock:
            if not self._acquired or self._dll is None:
                return
            try:
                neutral = self._build_position_locked(0.0, 0.0, 0.0, 0)
                self._dll.UpdateVJD(self._device_id, ctypes.byref(neutral))
            except Exception:
                pass

    def close(self) -> None:
        """Center vJoy inputs and relinquish Device #1."""
        with self._lock:
            if self._acquired and self._dll is not None:
                try:
                    neutral = self._build_position_locked(0.0, 0.0, 0.0, 0)
                    self._dll.UpdateVJD(self._device_id, ctypes.byref(neutral))
                except Exception:
                    pass
                try:
                    self._dll.RelinquishVJD(self._device_id)
                except Exception:
                    pass
            self._acquired = False

    def configure_elevated(self) -> tuple[bool, str]:
        """Enable Windows vJoy device and configure Device #1 with X, Y, Z, RZ, 16 buttons, 1 POV."""
        self.close()
        with self._lock:
            cfg_exe = find_vjoy_config_exe(self._dll_path)
        if cfg_exe is None:
            return (
                False,
                "vJoyConfig.exe bulunamadi. Windows 11 uyumlu imzali vJoy 2.1.9.1 surucusunu kurun.",
            )

        cfg_str = str(cfg_exe).replace("'", "''")
        ps_cmd = (
            "$devs = Get-PnpDevice -ErrorAction SilentlyContinue | "
            "Where-Object { $_.FriendlyName -eq 'vJoy Device' -or $_.Service -eq 'vjoy' }; "
            "foreach ($d in $devs) { Enable-PnpDevice -InstanceId $d.InstanceId -Confirm:$false -ErrorAction SilentlyContinue }; "
            f"& '{cfg_str}' enable on | Out-Null; "
            f"& '{cfg_str}' {self._device_id} -f -a x y z rz -b 16 -p 1 | Out-Null"
        )
        encoded = base64.b64encode(ps_cmd.encode("utf-16le")).decode("ascii")

        try:
            proc = subprocess.run(
                [
                    "powershell.exe",
                    "-NoProfile",
                    "-ExecutionPolicy",
                    "Bypass",
                    "-Command",
                    (
                        "$p = Start-Process -FilePath 'powershell.exe' "
                        f"-ArgumentList @('-NoProfile','-ExecutionPolicy','Bypass','-EncodedCommand','{encoded}') "
                        "-Verb RunAs -Wait -PassThru -WindowStyle Hidden; "
                        "exit $p.ExitCode"
                    ),
                ],
                capture_output=True,
                text=True,
                timeout=35,
                check=False,
            )
        except subprocess.TimeoutExpired:
            return False, "vJoy yonetici yapilandirmasi zaman asimina ugradi."
        except Exception as exc:
            return False, f"vJoy yapilandirmasi baslatilamadi: {exc}"

        if proc.returncode != 0:
            return False, "Yonetici izni iptal edildi veya vJoy yapilandirmasi basarisiz oldu."

        # Give Windows PnP a brief moment to enumerate the refreshed HID device
        deadline = time.monotonic() + 3.0
        last_info: dict[str, object] = {}
        while time.monotonic() < deadline:
            last_info = self.probe()
            if last_info.get("driver_enabled") and not last_info.get("error"):
                return True, f"vJoy Cihaz #{self._device_id} DirectInput direksiyon olarak yapilandirildi."
            time.sleep(0.25)

        err = str(last_info.get("error") or "vJoy surucusu etkinlestirilemedi.")
        return False, err
