"""Windows SendInput engine for low-latency mouse, scroll, Unicode text, and safe macros."""

from __future__ import annotations

import ctypes
import math
import os
import subprocess
import sys
import threading
import time
from contextlib import nullcontext
from ctypes import wintypes

from .protocol import (
    MouseAbsPacket,
    MouseStatePacket,
    clamp_float,
    wrap_diff_i16,
    wrap_diff_i32,
    wrap_diff_u8,
    wrap_diff_u16,
)

IS_WINDOWS = sys.platform == "win32"

INPUT_MOUSE = 0
INPUT_KEYBOARD = 1

MOUSEEVENTF_MOVE = 0x0001
MOUSEEVENTF_LEFTDOWN = 0x0002
MOUSEEVENTF_LEFTUP = 0x0004
MOUSEEVENTF_RIGHTDOWN = 0x0008
MOUSEEVENTF_RIGHTUP = 0x0010
MOUSEEVENTF_MIDDLEDOWN = 0x0020
MOUSEEVENTF_MIDDLEUP = 0x0040
MOUSEEVENTF_WHEEL = 0x0800
MOUSEEVENTF_HWHEEL = 0x01000
MOUSEEVENTF_VIRTUALDESK = 0x4000
MOUSEEVENTF_ABSOLUTE = 0x8000

SM_XVIRTUALSCREEN = 76
SM_YVIRTUALSCREEN = 77
SM_CXVIRTUALSCREEN = 78
SM_CYVIRTUALSCREEN = 79

CURSOR_SHOWING = 0x00000001

KEYEVENTF_KEYUP = 0x0002
KEYEVENTF_UNICODE = 0x0004

VK_RETURN = 0x0D
VK_BACK = 0x08
VK_ESCAPE = 0x1B
VK_TAB = 0x09
VK_MENU = 0x12
VK_CONTROL = 0x11
VK_LWIN = 0x5B
VK_SHIFT = 0x10
VK_SNAPSHOT = 0x2C
VK_SPACE = 0x20
VK_PRIOR = 0x21  # Page Up
VK_NEXT = 0x22  # Page Down
VK_END = 0x23
VK_HOME = 0x24
VK_LEFT = 0x25
VK_UP = 0x26
VK_RIGHT = 0x27
VK_DOWN = 0x28
VK_INSERT = 0x2D
VK_DELETE = 0x2E
VK_CAPITAL = 0x14
VK_F4 = 0x73
VK_F5 = 0x74
VK_F11 = 0x7A
VK_VOLUME_MUTE = 0xAD
VK_VOLUME_DOWN = 0xAE
VK_VOLUME_UP = 0xAF
VK_MEDIA_NEXT_TRACK = 0xB0
VK_MEDIA_PREV_TRACK = 0xB1
VK_MEDIA_PLAY_PAUSE = 0xB3
VK_A = 0x41
VK_C = 0x43
VK_D = 0x44
VK_K = 0x4B
VK_S = 0x53
VK_V = 0x56
VK_Z = 0x5A
VK_OEM_PERIOD = 0xBE

SAFE_COMBOS: dict[str, tuple[int, ...]] = {
    "alt_tab": (VK_MENU, VK_TAB),
    "win_tab": (VK_LWIN, VK_TAB),
    "win_d": (VK_LWIN, VK_D),
    "alt_f4": (VK_MENU, VK_F4),
    "task_manager": (VK_CONTROL, VK_SHIFT, VK_ESCAPE),
    "screenshot": (VK_LWIN, VK_SHIFT, VK_S),
    "emoji": (VK_LWIN, VK_OEM_PERIOD),
    "mic_mute": (VK_LWIN, VK_MENU, VK_K),
    "browser_back": (VK_MENU, VK_LEFT),
    "browser_forward": (VK_MENU, VK_RIGHT),
    "enter": (VK_RETURN,),
    "backspace": (VK_BACK,),
    "escape": (VK_ESCAPE,),
    "tab": (VK_TAB,),
    "delete": (VK_DELETE,),
    "f5": (VK_F5,),
    "f11": (VK_F11,),
    "vol_up": (VK_VOLUME_UP,),
    "vol_down": (VK_VOLUME_DOWN,),
    "vol_mute": (VK_VOLUME_MUTE,),
    "media_play": (VK_MEDIA_PLAY_PAUSE,),
    "media_next": (VK_MEDIA_NEXT_TRACK,),
    "media_prev": (VK_MEDIA_PREV_TRACK,),
    "copy": (VK_CONTROL, VK_C),
    "paste": (VK_CONTROL, VK_V),
    "undo": (VK_CONTROL, VK_Z),
    "select_all": (VK_CONTROL, VK_A),
}

ALLOWLISTED_SYSTEM_ACTIONS = frozenset({
    "lock_pc",
    "open_explorer",
    "open_calc",
    "open_notepad",
    "open_settings",
    "open_steam",
    "open_browser",
})


def trigger_system_action(action_id: str) -> bool:
    """Execute an allowlisted OS convenience action without shell injection risk."""
    if action_id not in ALLOWLISTED_SYSTEM_ACTIONS:
        return False
    if not IS_WINDOWS:
        return True
    try:
        if action_id == "lock_pc":
            ctypes.windll.user32.LockWorkStation()
        elif action_id == "open_explorer":
            subprocess.Popen(["explorer.exe"])
        elif action_id == "open_calc":
            subprocess.Popen(["calc.exe"])
        elif action_id == "open_notepad":
            subprocess.Popen(["notepad.exe"])
        elif action_id == "open_settings":
            os.startfile("ms-settings:")
        elif action_id == "open_steam":
            os.startfile("steam://open/main")
        elif action_id == "open_browser":
            os.startfile("https://www.google.com")
        return True
    except Exception:
        return False

SAFE_KEYS: dict[str, int] = {
    "up": VK_UP,
    "down": VK_DOWN,
    "left": VK_LEFT,
    "right": VK_RIGHT,
    "tab": VK_TAB,
    "delete": VK_DELETE,
    "enter": VK_RETURN,
    "backspace": VK_BACK,
    "escape": VK_ESCAPE,
    "home": VK_HOME,
    "end": VK_END,
    "space": VK_SPACE,
    "pageup": VK_PRIOR,
    "pagedown": VK_NEXT,
    "insert": VK_INSERT,
    "capslock": VK_CAPITAL,
    "minus": 0xBD,
    "equal": 0xBB,
    "comma": 0xBC,
    "period": 0xBE,
    "slash": 0xBF,
    "backslash": 0xDC,
    "semicolon": 0xBA,
    "apostrophe": 0xDE,
    "lbracket": 0xDB,
    "rbracket": 0xDD,
    "grave": 0xC0,
    "f5": VK_F5,
    "f11": VK_F11,
    "ctrl": VK_CONTROL,
    "alt": VK_MENU,
    "shift": VK_SHIFT,
    "win": VK_LWIN,
    "vol_mute": VK_VOLUME_MUTE,
    "vol_down": VK_VOLUME_DOWN,
    "vol_up": VK_VOLUME_UP,
    "media_next": VK_MEDIA_NEXT_TRACK,
    "media_prev": VK_MEDIA_PREV_TRACK,
    "media_play": VK_MEDIA_PLAY_PAUSE,
    "printscreen": VK_SNAPSHOT,
}
# Letters, digits, F1-F12, and numpad digits so custom-controller keyboard
# buttons can mimic arbitrary keys (WASD racing layouts, F5, Shift+W, ...).
SAFE_KEYS.update({chr(ord("a") + i): 0x41 + i for i in range(26)})
SAFE_KEYS.update({str(i): 0x30 + i for i in range(10)})
SAFE_KEYS.update({f"f{i}": 0x70 + i - 1 for i in range(1, 13)})
SAFE_KEYS.update({f"numpad{i}": 0x60 + i for i in range(10)})

MODIFIER_VKS = frozenset({VK_CONTROL, VK_MENU, VK_SHIFT, VK_LWIN})


def apply_pointer_curve(
    dx: float,
    dy: float,
    sensitivity: float = 1.1,
    acceleration: bool = True,
    precision: bool = False,
) -> tuple[float, float]:
    """Dual-zone precision curve: sub-1x at slow speed for accuracy, smooth ramp on flicks."""
    raw_x = clamp_float(dx, -250.0, 250.0)
    raw_y = clamp_float(dy, -250.0, 250.0)
    sens = clamp_float(sensitivity, 0.2, 5.0)
    if precision or not acceleration:
        return raw_x * sens, raw_y * sens

    speed = math.hypot(raw_x, raw_y)
    if speed < 3.0:
        gain = 0.55 + (speed / 3.0) * 0.40  # 0.55..0.95
    elif speed < 10.0:
        gain = 0.95 + ((speed - 3.0) / 7.0) * 0.50  # 0.95..1.45
    else:
        gain = 1.45 + min((speed - 10.0) * 0.04, 0.80)  # 1.45..2.25
    return raw_x * sens * gain, raw_y * sens * gain


def enable_dpi_awareness() -> None:
    """No-op on non-Windows platforms."""


def is_process_elevated() -> bool:
    """Return True if the current Windows process holds an elevated token."""
    return False


def is_foreground_elevated() -> bool:
    """Return True if the foreground Windows window belongs to an elevated process."""
    return False


if IS_WINDOWS:
    ULONG_PTR = ctypes.c_uint64 if ctypes.sizeof(ctypes.c_void_p) == 8 else ctypes.c_uint32

    class MOUSEINPUT(ctypes.Structure):
        _fields_ = [
            ("dx", wintypes.LONG),
            ("dy", wintypes.LONG),
            ("mouseData", wintypes.DWORD),
            ("dwFlags", wintypes.DWORD),
            ("time", wintypes.DWORD),
            ("dwExtraInfo", ULONG_PTR),
        ]

    class KEYBDINPUT(ctypes.Structure):
        _fields_ = [
            ("wVk", wintypes.WORD),
            ("wScan", wintypes.WORD),
            ("dwFlags", wintypes.DWORD),
            ("time", wintypes.DWORD),
            ("dwExtraInfo", ULONG_PTR),
        ]

    class HARDWAREINPUT(ctypes.Structure):
        _fields_ = [
            ("uMsg", wintypes.DWORD),
            ("wParamL", wintypes.WORD),
            ("wParamH", wintypes.WORD),
        ]

    class _INPUT_UNION(ctypes.Union):
        _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT), ("hi", HARDWAREINPUT)]

    class INPUT(ctypes.Structure):
        _anonymous_ = ("union",)
        _fields_ = [("type", wintypes.DWORD), ("union", _INPUT_UNION)]

    _user32 = ctypes.WinDLL("user32", use_last_error=True)
    _SendInput = _user32.SendInput
    _SendInput.argtypes = (wintypes.UINT, ctypes.POINTER(INPUT), ctypes.c_int)
    _SendInput.restype = wintypes.UINT
    _GetSystemMetrics = _user32.GetSystemMetrics
    _GetSystemMetrics.argtypes = (ctypes.c_int,)
    _GetSystemMetrics.restype = ctypes.c_int
    _GetCursorPos = _user32.GetCursorPos
    _GetCursorPos.argtypes = (ctypes.POINTER(wintypes.POINT),)
    _GetCursorPos.restype = wintypes.BOOL
    _SetCursorPos = _user32.SetCursorPos
    _SetCursorPos.argtypes = (ctypes.c_int, ctypes.c_int)
    _SetCursorPos.restype = wintypes.BOOL

    class CURSORINFO(ctypes.Structure):
        _fields_ = [
            ("cbSize", wintypes.DWORD),
            ("flags", wintypes.DWORD),
            ("hCursor", wintypes.HANDLE),
            ("ptScreenPos", wintypes.POINT),
        ]

    _GetCursorInfo = _user32.GetCursorInfo
    _GetCursorInfo.argtypes = (ctypes.POINTER(CURSORINFO),)
    _GetCursorInfo.restype = wintypes.BOOL
    _GetForegroundWindow = _user32.GetForegroundWindow
    _GetForegroundWindow.argtypes = ()
    _GetForegroundWindow.restype = wintypes.HWND
    _GetWindowThreadProcessId = _user32.GetWindowThreadProcessId
    _GetWindowThreadProcessId.argtypes = (wintypes.HWND, ctypes.POINTER(wintypes.DWORD))
    _GetWindowThreadProcessId.restype = wintypes.DWORD

    _kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    _GetCurrentProcess = _kernel32.GetCurrentProcess
    _GetCurrentProcess.argtypes = ()
    _GetCurrentProcess.restype = wintypes.HANDLE
    _OpenProcess = _kernel32.OpenProcess
    _OpenProcess.argtypes = (wintypes.DWORD, wintypes.BOOL, wintypes.DWORD)
    _OpenProcess.restype = wintypes.HANDLE
    _CloseHandle = _kernel32.CloseHandle
    _CloseHandle.argtypes = (wintypes.HANDLE,)
    _CloseHandle.restype = wintypes.BOOL

    _advapi32 = ctypes.WinDLL("advapi32", use_last_error=True)
    _OpenProcessToken = _advapi32.OpenProcessToken
    _OpenProcessToken.argtypes = (wintypes.HANDLE, wintypes.DWORD, ctypes.POINTER(wintypes.HANDLE))
    _OpenProcessToken.restype = wintypes.BOOL
    _GetTokenInformation = _advapi32.GetTokenInformation
    _GetTokenInformation.argtypes = (
        wintypes.HANDLE,
        ctypes.c_int,
        ctypes.c_void_p,
        wintypes.DWORD,
        ctypes.POINTER(wintypes.DWORD),
    )
    _GetTokenInformation.restype = wintypes.BOOL

    class _TOKEN_ELEVATION(ctypes.Structure):
        _fields_ = [("TokenIsElevated", wintypes.DWORD)]

    _TOKEN_QUERY = 0x0008
    _TOKEN_ELEVATION_CLASS = 20
    _PROCESS_QUERY_LIMITED_INFORMATION = 0x1000
    _ERROR_ACCESS_DENIED = 5
    _CACHED_SELF_ELEVATED: bool | None = None

    try:
        _winmm = ctypes.WinDLL("winmm")
        _timeBeginPeriod = _winmm.timeBeginPeriod
        _timeEndPeriod = _winmm.timeEndPeriod
    except Exception:
        _timeBeginPeriod = None
        _timeEndPeriod = None


def enable_dpi_awareness() -> None:
    """Ensure Windows reports physical pixel coordinates across scaled/multi-DPI displays."""
    if not IS_WINDOWS:
        return
    try:
        # DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2 = -4
        if _user32.SetProcessDpiAwarenessContext(ctypes.c_void_p(-4)):
            return
    except Exception:
        pass
    try:
        ctypes.WinDLL("shcore").SetProcessDpiAwareness(2)
        return
    except Exception:
        pass
    try:
        _user32.SetProcessDPIAware()
    except Exception:
        pass


def _query_handle_elevated(proc_handle: int) -> bool:
    token = wintypes.HANDLE()
    if not _OpenProcessToken(proc_handle, _TOKEN_QUERY, ctypes.byref(token)):
        return False
    try:
        elev = _TOKEN_ELEVATION()
        ret_len = wintypes.DWORD()
        if _GetTokenInformation(
            token,
            _TOKEN_ELEVATION_CLASS,
            ctypes.byref(elev),
            ctypes.sizeof(elev),
            ctypes.byref(ret_len),
        ):
            return bool(elev.TokenIsElevated)
        return False
    finally:
        _CloseHandle(token)


def is_process_elevated() -> bool:
    """Return True if the current Windows process holds an elevated token."""
    global _CACHED_SELF_ELEVATED
    if not IS_WINDOWS:
        return False
    if _CACHED_SELF_ELEVATED is not None:
        return _CACHED_SELF_ELEVATED
    try:
        _CACHED_SELF_ELEVATED = _query_handle_elevated(_GetCurrentProcess())
    except Exception:
        _CACHED_SELF_ELEVATED = False
    return _CACHED_SELF_ELEVATED


def is_foreground_elevated() -> bool:
    """Return True when the active foreground window belongs to a higher-privilege process."""
    if not IS_WINDOWS or is_process_elevated():
        return False
    hwnd = _GetForegroundWindow()
    if not hwnd:
        return False
    pid = wintypes.DWORD(0)
    _GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
    if not pid.value or pid.value == os.getpid():
        return False
    ctypes.set_last_error(0)
    proc = _OpenProcess(_PROCESS_QUERY_LIMITED_INFORMATION, False, pid.value)
    if not proc:
        return ctypes.get_last_error() == _ERROR_ACCESS_DENIED
    try:
        return _query_handle_elevated(proc)
    except Exception:
        return False
    finally:
        _CloseHandle(proc)


_MOUSE_BUTTON_SPECS = (
    (0x01, "left", MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP),
    (0x02, "right", MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP),
    (0x04, "middle", MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP),
)


class InputEngine:
    """Thread-safe Windows input injection with immediate sub-pixel SendInput dispatch."""

    def __init__(self) -> None:
        enable_dpi_awareness()
        self._lock = threading.Lock()
        self._rem_x = 0.0
        self._rem_y = 0.0
        self._scroll_rem_x = 0.0
        self._scroll_rem_y = 0.0
        self._events_sent = 0
        self._last_action = ""
        self._last_error = 0
        self._uipi_blocked = False
        self._uipi_blocked_hwnd = 0
        self._held_modifiers: set[int] = set()
        self._held_mouse_buttons: set[str] = set()
        # Held key specs from custom-controller keyboard buttons ("shift+w" ->
        # (VK_SHIFT, VK_W) in press order) so press/release stay paired.
        self._held_combos: dict[str, tuple[int, ...]] = {}
        self._stream_epoch: int | None = None
        self._stream_seq = 0
        self._stream_dx10 = 0
        self._stream_dy10 = 0
        self._stream_sx10 = 0
        self._stream_sy10 = 0
        self._stream_left_taps = 0
        self._stream_right_taps = 0
        self._stream_middle_taps = 0
        self._abs_epoch: int | None = None
        self._abs_seq = 0
        self._timer_active = False
        if IS_WINDOWS and _timeBeginPeriod is not None:
            try:
                _timeBeginPeriod(1)
                self._timer_active = True
            except Exception:
                pass

    def close(self) -> None:
        self.release_held_mouse_buttons()
        self.release_all_modifiers()
        self.release_held_keys()
        self.reset_stream_state()
        if IS_WINDOWS and self._timer_active and _timeEndPeriod is not None:
            try:
                _timeEndPeriod(1)
            except Exception:
                pass
            self._timer_active = False

    def reset_stream_state(self) -> None:
        """Reset cumulative PKT_MOUSE_STATE sequence tracking on disconnect."""
        with self._lock:
            self._stream_epoch = None
            self._stream_seq = 0
            self._stream_dx10 = 0
            self._stream_dy10 = 0
            self._stream_sx10 = 0
            self._stream_sy10 = 0
            self._stream_left_taps = 0
            self._stream_right_taps = 0
            self._stream_middle_taps = 0
            self._abs_epoch = None
            self._abs_seq = 0
            self._rem_x = 0.0
            self._rem_y = 0.0
            self._scroll_rem_x = 0.0
            self._scroll_rem_y = 0.0
            self._uipi_blocked = False
            self._uipi_blocked_hwnd = 0
            if getattr(self, "_last_error", 0) == 5:
                self._last_error = 0

    def _send(self, items: list[INPUT], action_label: str = "") -> None:
        if not IS_WINDOWS or not items:
            return
        arr = (INPUT * len(items))(*items)
        ctypes.set_last_error(0)
        sent = _SendInput(len(items), arr, ctypes.sizeof(INPUT))
        err = ctypes.get_last_error() if sent == 0 else 0
        self._events_sent += int(sent)
        if action_label:
            self._last_action = action_label
        self._last_error = int(err)
        if sent == 0 and err == 5:
            self._uipi_blocked = True
            self._uipi_blocked_hwnd = int(_GetForegroundWindow() or 0) if IS_WINDOWS else 0
        elif sent > 0:
            self._uipi_blocked = False
            self._uipi_blocked_hwnd = 0

    def _append_rel_move_locked(self, items: list[INPUT], sx: float, sy: float) -> None:
        self._rem_x += sx
        self._rem_y += sy
        ix = int(self._rem_x)
        iy = int(self._rem_y)
        self._rem_x -= ix
        self._rem_y -= iy
        if ix != 0 or iy != 0:
            items.append(
                INPUT(
                    type=INPUT_MOUSE,
                    mi=MOUSEINPUT(dx=ix, dy=iy, mouseData=0, dwFlags=MOUSEEVENTF_MOVE, time=0, dwExtraInfo=0),
                )
            )

    def _append_scroll_locked(
        self,
        items: list[INPUT],
        dx: float,
        dy: float,
        sensitivity: float,
        natural: bool,
    ) -> None:
        scale = clamp_float(sensitivity, 0.2, 4.0) * (-1.0 if natural else 1.0)
        self._scroll_rem_y += clamp_float(dy, -40.0, 40.0) * 120.0 * scale
        self._scroll_rem_x += clamp_float(dx, -40.0, 40.0) * 120.0 * scale
        wy = int(self._scroll_rem_y)
        wx = int(self._scroll_rem_x)
        self._scroll_rem_y -= wy
        self._scroll_rem_x -= wx
        if wy != 0:
            items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, wy & 0xFFFFFFFF, MOUSEEVENTF_WHEEL, 0, 0)))
        if wx != 0:
            items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, wx & 0xFFFFFFFF, MOUSEEVENTF_HWHEEL, 0, 0)))

    def check_uipi_blocked(self) -> bool:
        """True if Windows UIPI is blocking input to an elevated foreground window."""
        if is_process_elevated():
            return False
        if is_foreground_elevated():
            return True
        lock = getattr(self, "_lock", None) or nullcontext()
        with lock:
            if not bool(getattr(self, "_uipi_blocked", False)):
                return False
            if IS_WINDOWS:
                cur_hwnd = int(_GetForegroundWindow() or 0)
                blocked_hwnd = int(getattr(self, "_uipi_blocked_hwnd", 0) or 0)
                if cur_hwnd != blocked_hwnd:
                    self._uipi_blocked = False
                    self._uipi_blocked_hwnd = 0
                    if getattr(self, "_last_error", 0) == 5:
                        self._last_error = 0
                    return False
            return True

    def get_stats(self) -> dict[str, object]:
        with self._lock:
            return {
                "events_sent": self._events_sent,
                "last_action": self._last_action,
                "last_error": self._last_error,
                "uipi_blocked": bool(getattr(self, "_uipi_blocked", False)),
                "elevated": is_process_elevated(),
            }

    def move_mouse(
        self,
        dx: float,
        dy: float,
        sensitivity: float = 1.1,
        acceleration: bool = True,
        precision: bool = False,
        apply_curve: bool = True,
    ) -> None:
        if apply_curve:
            sx, sy = apply_pointer_curve(
                dx,
                dy,
                sensitivity=sensitivity,
                acceleration=acceleration,
                precision=precision,
            )
        else:
            sens = clamp_float(sensitivity, 0.2, 5.0)
            sx = clamp_float(dx, -2000.0, 2000.0) * sens
            sy = clamp_float(dy, -2000.0, 2000.0) * sens
        items: list[INPUT] = []
        with self._lock:
            self._append_rel_move_locked(items, sx, sy)
            if items:
                self._send(items, "mouse_move")

    def apply_mouse_state(
        self,
        pkt: MouseStatePacket,
        sensitivity: float = 1.1,
        scroll_sensitivity: float = 1.0,
        natural_scroll: bool = False,
    ) -> bool:
        """Apply an ordered cumulative PKT_MOUSE_STATE packet atomically in one SendInput batch."""
        sens = clamp_float(sensitivity, 0.2, 5.0)
        items: list[INPUT] = []
        with self._lock:
            if self._stream_epoch != pkt.epoch:
                self._stream_epoch = pkt.epoch
                self._stream_seq = pkt.seq
                self._stream_dx10 = 0
                self._stream_dy10 = 0
                self._stream_sx10 = 0
                self._stream_sy10 = 0
                self._stream_left_taps = 0
                self._stream_right_taps = 0
                self._stream_middle_taps = 0
            else:
                seq_diff = wrap_diff_u16(pkt.seq, self._stream_seq)
                if seq_diff == 0 or seq_diff >= 32768:
                    return False
                self._stream_seq = pkt.seq

            dx = clamp_float(wrap_diff_i32(pkt.cum_dx10, self._stream_dx10) / 10.0, -2000.0, 2000.0)
            dy = clamp_float(wrap_diff_i32(pkt.cum_dy10, self._stream_dy10) / 10.0, -2000.0, 2000.0)
            sx = clamp_float(wrap_diff_i16(pkt.cum_sx10, self._stream_sx10) / 10.0, -40.0, 40.0)
            sy = clamp_float(wrap_diff_i16(pkt.cum_sy10, self._stream_sy10) / 10.0, -40.0, 40.0)
            self._stream_dx10 = pkt.cum_dx10
            self._stream_dy10 = pkt.cum_dy10
            self._stream_sx10 = pkt.cum_sx10
            self._stream_sy10 = pkt.cum_sy10

            left_taps = min(8, wrap_diff_u8(pkt.left_taps, self._stream_left_taps))
            right_taps = min(8, wrap_diff_u8(pkt.right_taps, self._stream_right_taps))
            middle_taps = min(8, wrap_diff_u8(pkt.middle_taps, self._stream_middle_taps))
            self._stream_left_taps = pkt.left_taps
            self._stream_right_taps = pkt.right_taps
            self._stream_middle_taps = pkt.middle_taps

            if dx != 0.0 or dy != 0.0:
                self._append_rel_move_locked(items, dx * sens, dy * sens)

            for bit, name, down_flag, up_flag in _MOUSE_BUTTON_SPECS:
                want_down = bool(pkt.held_mask & bit)
                is_down = name in self._held_mouse_buttons
                if want_down and not is_down:
                    items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, down_flag, 0, 0)))
                    self._held_mouse_buttons.add(name)
                elif not want_down and is_down:
                    items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, up_flag, 0, 0)))
                    self._held_mouse_buttons.discard(name)

            tap_counts = (
                ("left", left_taps, MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP),
                ("right", right_taps, MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP),
                ("middle", middle_taps, MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP),
            )
            for name, count, down_flag, up_flag in tap_counts:
                if count <= 0 or name in self._held_mouse_buttons:
                    continue
                for _ in range(count):
                    items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, down_flag, 0, 0)))
                    items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, up_flag, 0, 0)))

            if sx != 0.0 or sy != 0.0:
                self._append_scroll_locked(items, sx, sy, scroll_sensitivity, natural_scroll)

            if items:
                self._send(items, "mouse_state")
            return True

    def get_cursor_normalized(
        self,
        monitor_rect: tuple[int, int, int, int] | None = None,
    ) -> tuple[float, float]:
        if not IS_WINDOWS:
            return 0.5, 0.5
        pt = wintypes.POINT()
        if not _GetCursorPos(ctypes.byref(pt)):
            return 0.5, 0.5
        if monitor_rect is not None:
            mx, my, mw, mh = monitor_rect
            nx = (pt.x - mx) / max(1, mw - 1)
            ny = (pt.y - my) / max(1, mh - 1)
        else:
            vx = _GetSystemMetrics(SM_XVIRTUALSCREEN)
            vy = _GetSystemMetrics(SM_YVIRTUALSCREEN)
            vw = max(1, _GetSystemMetrics(SM_CXVIRTUALSCREEN))
            vh = max(1, _GetSystemMetrics(SM_CYVIRTUALSCREEN))
            nx = (pt.x - vx) / max(1, vw - 1)
            ny = (pt.y - vy) / max(1, vh - 1)
        return clamp_float(nx, 0.0, 1.0), clamp_float(ny, 0.0, 1.0)

    def get_cursor_state(
        self,
        monitor_rect: tuple[int, int, int, int] | None = None,
    ) -> tuple[float, float, bool]:
        """Normalized cursor position plus visibility (hidden by app/game or on another monitor)."""
        if not IS_WINDOWS:
            return 0.5, 0.5, True
        info = CURSORINFO()
        info.cbSize = ctypes.sizeof(CURSORINFO)
        if not _GetCursorInfo(ctypes.byref(info)):
            nx, ny = self.get_cursor_normalized(monitor_rect)
            return nx, ny, True
        px, py = info.ptScreenPos.x, info.ptScreenPos.y
        showing = bool(info.flags & CURSOR_SHOWING)
        if monitor_rect is None:
            nx, ny = self.get_cursor_normalized(None)
            return nx, ny, showing
        mx, my, mw, mh = monitor_rect
        inside = mx <= px < mx + mw and my <= py < my + mh
        nx = clamp_float((px - mx) / max(1, mw - 1), 0.0, 1.0)
        ny = clamp_float((py - my) / max(1, mh - 1), 0.0, 1.0)
        return nx, ny, showing and inside

    def apply_mouse_abs_packet(
        self,
        pkt: MouseAbsPacket,
        monitor_rect: tuple[int, int, int, int] | None = None,
    ) -> bool:
        """Apply an ordered binary PKT_MOUSE_ABS packet without blocking the UDP loop."""
        with self._lock:
            if getattr(self, "_abs_epoch", None) != pkt.epoch:
                self._abs_epoch = pkt.epoch
                self._abs_seq = pkt.seq
            else:
                seq_diff = wrap_diff_u16(pkt.seq, self._abs_seq)
                if seq_diff == 0 or seq_diff >= 32768:
                    return False
                self._abs_seq = pkt.seq
        self.move_mouse_abs(pkt.nx, pkt.ny, pkt.action, monitor_rect, non_blocking=True)
        return True

    def move_mouse_abs(
        self,
        nx: float,
        ny: float,
        action: str = "move",
        monitor_rect: tuple[int, int, int, int] | None = None,
        non_blocking: bool = False,
    ) -> None:
        ux = clamp_float(nx, 0.0, 1.0)
        uy = clamp_float(ny, 0.0, 1.0)

        if IS_WINDOWS:
            vx = _GetSystemMetrics(SM_XVIRTUALSCREEN)
            vy = _GetSystemMetrics(SM_YVIRTUALSCREEN)
            vw = max(1, _GetSystemMetrics(SM_CXVIRTUALSCREEN))
            vh = max(1, _GetSystemMetrics(SM_CYVIRTUALSCREEN))
        else:
            vx, vy, vw, vh = 0, 0, 1920, 1080

        if monitor_rect is not None:
            mx, my, mw, mh = monitor_rect
            px = mx + ux * max(1, mw - 1)
            py = my + uy * max(1, mh - 1)
        else:
            px = vx + ux * max(1, vw - 1)
            py = vy + uy * max(1, vh - 1)

        abs_x = int(max(0.0, min(65535.0, ((px - vx) * 65535.0) / max(1, vw - 1))))
        abs_y = int(max(0.0, min(65535.0, ((py - vy) * 65535.0) / max(1, vh - 1))))

        move_item = INPUT(
            type=INPUT_MOUSE,
            mi=MOUSEINPUT(
                dx=abs_x,
                dy=abs_y,
                mouseData=0,
                dwFlags=MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK,
                time=0,
                dwExtraInfo=0,
            ),
        )

        def _sync_cursor_pos() -> None:
            if IS_WINDOWS:
                _SetCursorPos(int(round(px)), int(round(py)))

        if action in ("down", "up"):
            flag = MOUSEEVENTF_LEFTDOWN if action == "down" else MOUSEEVENTF_LEFTUP
            btn_item = INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, flag, 0, 0))
            with self._lock:
                self._rem_x = 0.0
                self._rem_y = 0.0
                _sync_cursor_pos()
                self._send([move_item], f"mouse_abs_{action}_move")
                self._send([btn_item], f"mouse_abs_{action}")
                if action == "down":
                    self._held_mouse_buttons.add("left")
                else:
                    self._held_mouse_buttons.discard("left")
            return

        if action in ("click", "right_click"):
            down_flag, up_flag = (
                (MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP)
                if action == "right_click"
                else (MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP)
            )
            down_item = INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, down_flag, 0, 0))
            up_item = INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, up_flag, 0, 0))
            if non_blocking:
                with self._lock:
                    self._rem_x = 0.0
                    self._rem_y = 0.0
                    _sync_cursor_pos()
                    self._send([move_item], f"mouse_abs_{action}_move")
                    self._send([down_item], f"mouse_abs_{action}_down")
                    self._send([up_item], f"mouse_abs_{action}")
                return
            with self._lock:
                self._rem_x = 0.0
                self._rem_y = 0.0
                _sync_cursor_pos()
                self._send([move_item], f"mouse_abs_{action}_move")
            time.sleep(0.008)
            with self._lock:
                self._send([down_item], f"mouse_abs_{action}_down")
            time.sleep(0.010)
            with self._lock:
                self._send([up_item], f"mouse_abs_{action}")
            return

        with self._lock:
            self._rem_x = 0.0
            self._rem_y = 0.0
            _sync_cursor_pos()
            self._send([move_item], f"mouse_abs_{action}")

    def mouse_click(self, button: str = "left", action: str = "click") -> None:
        flags_map = {
            "left": (MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP),
            "right": (MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP),
            "middle": (MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP),
        }
        pair = flags_map.get(button)
        if not pair:
            return
        down_flag, up_flag = pair
        if action == "click":
            down_item = INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, down_flag, 0, 0))
            up_item = INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, up_flag, 0, 0))
            with self._lock:
                self._send([down_item], f"mouse_{button}_down")
            time.sleep(0.010)
            with self._lock:
                self._send([up_item], f"mouse_{button}_click")
            return

        items: list[INPUT] = []
        if action == "down":
            items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, down_flag, 0, 0)))
        elif action == "up":
            items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, up_flag, 0, 0)))
        with self._lock:
            self._send(items, f"mouse_{button}_{action}")
            if action == "down":
                self._held_mouse_buttons.add(button)
            elif action == "up":
                self._held_mouse_buttons.discard(button)

    def release_held_mouse_buttons(self) -> None:
        flags_map = {
            "left": MOUSEEVENTF_LEFTUP,
            "right": MOUSEEVENTF_RIGHTUP,
            "middle": MOUSEEVENTF_MIDDLEUP,
        }
        with self._lock:
            items = [
                INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, flags_map[button], 0, 0))
                for button in self._held_mouse_buttons
            ]
            self._held_mouse_buttons.clear()
            self._send(items, "mouse:release_all")

    def scroll_mouse(
        self,
        dx: float = 0.0,
        dy: float = 0.0,
        sensitivity: float = 1.0,
        natural: bool = False,
    ) -> None:
        items: list[INPUT] = []
        with self._lock:
            self._append_scroll_locked(items, dx, dy, sensitivity, natural)
            if items:
                self._send(items, "mouse_scroll")

    def key_action(self, key_name: str, action: str = "tap") -> bool:
        vk = SAFE_KEYS.get(key_name)
        if vk is None:
            return False
        items: list[INPUT] = []
        with self._lock:
            if action in ("down", "tap"):
                items.append(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, 0, 0, 0)))
                if action == "down" and vk in MODIFIER_VKS:
                    self._held_modifiers.add(vk)
            if action in ("up", "tap"):
                items.append(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, KEYEVENTF_KEYUP, 0, 0)))
                if vk in MODIFIER_VKS:
                    self._held_modifiers.discard(vk)
            self._send(items, f"key:{key_name}:{action}")
        return True

    @staticmethod
    def _parse_key_spec(spec: str) -> tuple[str, tuple[int, ...]] | None:
        """Parse "shift+w"-style specs into (normalized spec, VK codes in press order)."""
        tokens = [t.strip().lower() for t in str(spec or "").split("+")]
        tokens = [t for t in tokens if t]
        if not tokens or len(tokens) > 4:
            return None
        vks: list[int] = []
        unique: list[str] = []
        for token in tokens:
            vk = SAFE_KEYS.get(token)
            if vk is None:
                return None
            if vk in vks:
                continue
            vks.append(vk)
            unique.append(token)
        return "+".join(unique), tuple(vks)

    def key_combo_action(self, spec: str, action: str = "tap") -> bool:
        """Hold/release an arbitrary key spec (e.g. "w", "shift+w", "ctrl+f5").

        Validation is allowlist-based via SAFE_KEYS; unknown tokens and specs
        with more than 4 keys are rejected. Duplicate "down" events are
        ignored so touch-repeat cannot stack key-downs.
        """
        parsed = self._parse_key_spec(spec)
        if parsed is None:
            return False
        norm, vks = parsed
        act = str(action or "tap").strip().lower()
        if act not in ("down", "up", "tap"):
            return False
        with self._lock:
            if act == "down":
                if norm in self._held_combos:
                    return True
                items = [INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, 0, 0, 0)) for vk in vks]
                self._send(items, f"key_hold:{norm}:down")
                self._held_combos[norm] = vks
                for vk in vks:
                    if vk in MODIFIER_VKS:
                        self._held_modifiers.add(vk)
                return True
            if act == "up":
                held = self._held_combos.pop(norm, None)
                if held is None:
                    return True
                items = [
                    INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, KEYEVENTF_KEYUP, 0, 0))
                    for vk in reversed(held)
                ]
                self._send(items, f"key_hold:{norm}:up")
                remaining = {vk for combo in self._held_combos.values() for vk in combo}
                for vk in held:
                    if vk in MODIFIER_VKS and vk not in remaining:
                        self._held_modifiers.discard(vk)
                return True
            items = [INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, 0, 0, 0)) for vk in vks]
            items.extend(
                INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, KEYEVENTF_KEYUP, 0, 0))
                for vk in reversed(vks)
            )
            self._send(items, f"key_combo:{norm}")
            return True

    def release_held_keys(self) -> None:
        """Release every key/combo currently held via key_combo_action()."""
        with self._lock:
            if not self._held_combos:
                return
            items: list[INPUT] = []
            held_vks: list[int] = []
            for vks in reversed(list(self._held_combos.values())):
                items.extend(
                    INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, KEYEVENTF_KEYUP, 0, 0))
                    for vk in reversed(vks)
                )
                held_vks.extend(vks)
            self._held_combos.clear()
            for vk in held_vks:
                if vk in MODIFIER_VKS:
                    self._held_modifiers.discard(vk)
            self._send(items, "key_hold:release_all")

    def release_all_modifiers(self) -> None:
        with self._lock:
            if not self._held_modifiers:
                return
            items = [
                INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, KEYEVENTF_KEYUP, 0, 0))
                for vk in list(self._held_modifiers)
            ]
            self._held_modifiers.clear()
            self._send(items, "key:release_modifiers")

    def type_text(self, text: str) -> None:
        if not text:
            return
        safe_text = text[:256]
        items: list[INPUT] = []
        for ch in safe_text:
            if ch == "\n":
                items.append(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(VK_RETURN, 0, 0, 0, 0)))
                items.append(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(VK_RETURN, 0, KEYEVENTF_KEYUP, 0, 0)))
                continue
            code = ord(ch)
            items.append(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(0, code, KEYEVENTF_UNICODE, 0, 0)))
            items.append(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(0, code, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP, 0, 0)))
        with self._lock:
            self._send(items, "key_text")

    def trigger_combo(self, combo_id: str) -> bool:
        keys = SAFE_COMBOS.get(combo_id)
        if not keys:
            return False
        items: list[INPUT] = [
            INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, 0, 0, 0)) for vk in keys
        ]
        items.extend(
            INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, KEYEVENTF_KEYUP, 0, 0)) for vk in reversed(keys)
        )
        with self._lock:
            self._send(items, f"combo:{combo_id}")
        return True


CF_UNICODETEXT = 13
GMEM_MOVEABLE = 0x0002
MAX_SHUTDOWN_MINUTES = 10080  # 7 days
_SHUTDOWN_LOCK = threading.Lock()
_shutdown_target_epoch: float | None = None


def _compute_shutdown_status(target_epoch: float | None, now: float | None = None) -> dict[str, object]:
    if target_epoch is None:
        return {"active": False, "remaining_seconds": 0, "target_epoch": None}
    cur = time.time() if now is None else now
    remaining = int(math.ceil(target_epoch - cur))
    if remaining <= 0:
        return {"active": False, "remaining_seconds": 0, "target_epoch": None}
    return {
        "active": True,
        "remaining_seconds": remaining,
        "target_epoch": round(target_epoch, 3),
    }


def get_shutdown_timer_status() -> dict[str, object]:
    """Return active shutdown countdown metadata (clears itself after expiry)."""
    global _shutdown_target_epoch
    with _SHUTDOWN_LOCK:
        st = _compute_shutdown_status(_shutdown_target_epoch)
        if not st["active"]:
            _shutdown_target_epoch = None
        return st


def _format_duration_label(mins: int) -> str:
    hours, rem = divmod(mins, 60)
    if hours and rem:
        return f"{hours}h {rem}m"
    if hours:
        return f"{hours}h"
    return f"{mins}m"


def schedule_shutdown_timer(minutes: int) -> tuple[bool, str]:
    """Schedule or cancel a Windows shutdown timer for 0 (cancel) or 1..10080 minutes."""
    global _shutdown_target_epoch
    try:
        mins = int(minutes)
    except (TypeError, ValueError):
        return False, "Invalid timer duration."
    if mins < 0 or mins > MAX_SHUTDOWN_MINUTES:
        return False, f"Duration must be 0 (cancel) or between 1 and {MAX_SHUTDOWN_MINUTES} minutes."

    label = _format_duration_label(mins)
    if not IS_WINDOWS:
        with _SHUTDOWN_LOCK:
            _shutdown_target_epoch = None if mins == 0 else time.time() + mins * 60
        return True, "PC shutdown timer cancelled." if mins == 0 else f"PC will shut down in {label}."

    try:
        if mins == 0:
            subprocess.run(["shutdown", "/a"], capture_output=True, text=True, timeout=5, check=False)
            with _SHUTDOWN_LOCK:
                _shutdown_target_epoch = None
            return True, "PC shutdown timer cancelled."
        proc = subprocess.run(
            ["shutdown", "/s", "/t", str(mins * 60)],
            capture_output=True,
            text=True,
            timeout=5,
            check=False,
        )
        if proc.returncode == 0:
            with _SHUTDOWN_LOCK:
                _shutdown_target_epoch = time.time() + mins * 60
            return True, f"PC will shut down in {label}."
        # Replace an existing timer if one was already active
        subprocess.run(["shutdown", "/a"], capture_output=True, text=True, timeout=5, check=False)
        proc2 = subprocess.run(
            ["shutdown", "/s", "/t", str(mins * 60)],
            capture_output=True,
            text=True,
            timeout=5,
            check=False,
        )
        if proc2.returncode == 0:
            with _SHUTDOWN_LOCK:
                _shutdown_target_epoch = time.time() + mins * 60
            return True, f"PC will shut down in {label}."
        return False, "Could not set the shutdown timer."
    except Exception as exc:
        return False, f"Timer error: {exc}"


def get_clipboard_text(max_chars: int = 16384) -> str:
    """Read Unicode text from Windows clipboard safely."""
    if not IS_WINDOWS:
        return ""
    user32 = ctypes.WinDLL("user32", use_last_error=True)
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    user32.OpenClipboard.argtypes = (wintypes.HWND,)
    user32.OpenClipboard.restype = wintypes.BOOL
    user32.CloseClipboard.argtypes = ()
    user32.CloseClipboard.restype = wintypes.BOOL
    user32.IsClipboardFormatAvailable.argtypes = (wintypes.UINT,)
    user32.IsClipboardFormatAvailable.restype = wintypes.BOOL
    user32.GetClipboardData.argtypes = (wintypes.UINT,)
    user32.GetClipboardData.restype = ctypes.c_void_p
    kernel32.GlobalLock.argtypes = (ctypes.c_void_p,)
    kernel32.GlobalLock.restype = ctypes.c_void_p
    kernel32.GlobalUnlock.argtypes = (ctypes.c_void_p,)
    kernel32.GlobalUnlock.restype = wintypes.BOOL

    if not user32.IsClipboardFormatAvailable(CF_UNICODETEXT):
        return ""
    if not user32.OpenClipboard(None):
        return ""
    try:
        handle = user32.GetClipboardData(CF_UNICODETEXT)
        if not handle:
            return ""
        ptr = kernel32.GlobalLock(handle)
        if not ptr:
            return ""
        try:
            text = ctypes.wstring_at(ptr)
            return text[:max_chars]
        finally:
            kernel32.GlobalUnlock(handle)
    finally:
        user32.CloseClipboard()


def set_clipboard_text(text: str, max_chars: int = 16384) -> bool:
    """Write Unicode text to Windows clipboard safely."""
    if not IS_WINDOWS:
        return True
    clean = str(text or "")[:max_chars]
    raw = (clean + "\x00").encode("utf-16-le")

    user32 = ctypes.WinDLL("user32", use_last_error=True)
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    user32.OpenClipboard.argtypes = (wintypes.HWND,)
    user32.OpenClipboard.restype = wintypes.BOOL
    user32.EmptyClipboard.argtypes = ()
    user32.EmptyClipboard.restype = wintypes.BOOL
    user32.SetClipboardData.argtypes = (wintypes.UINT, ctypes.c_void_p)
    user32.SetClipboardData.restype = ctypes.c_void_p
    user32.CloseClipboard.argtypes = ()
    user32.CloseClipboard.restype = wintypes.BOOL
    kernel32.GlobalAlloc.argtypes = (wintypes.UINT, ctypes.c_size_t)
    kernel32.GlobalAlloc.restype = ctypes.c_void_p
    kernel32.GlobalLock.argtypes = (ctypes.c_void_p,)
    kernel32.GlobalLock.restype = ctypes.c_void_p
    kernel32.GlobalUnlock.argtypes = (ctypes.c_void_p,)
    kernel32.GlobalUnlock.restype = wintypes.BOOL
    kernel32.GlobalFree.argtypes = (ctypes.c_void_p,)
    kernel32.GlobalFree.restype = ctypes.c_void_p

    if not user32.OpenClipboard(None):
        return False
    h_mem = None
    try:
        if not user32.EmptyClipboard():
            return False
        h_mem = kernel32.GlobalAlloc(GMEM_MOVEABLE, len(raw))
        if not h_mem:
            return False
        ptr = kernel32.GlobalLock(h_mem)
        if not ptr:
            kernel32.GlobalFree(h_mem)
            h_mem = None
            return False
        ctypes.memmove(ptr, raw, len(raw))
        kernel32.GlobalUnlock(h_mem)
        if not user32.SetClipboardData(CF_UNICODETEXT, h_mem):
            kernel32.GlobalFree(h_mem)
            h_mem = None
            return False
        # Ownership transferred to Windows clipboard on success
        h_mem = None
        return True
    finally:
        if h_mem:
            kernel32.GlobalFree(h_mem)
        user32.CloseClipboard()



