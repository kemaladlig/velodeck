"""Opt-in Windows SYSTEM helper service for UAC Secure Desktop capture and input.

Security boundary:
- Installed ONLY after explicit user opt-in + UAC approval from the localhost PC Dashboard.
- Named pipe `\\\\.\\pipe\\VeloDeckUacHelper` uses SDDL `D:P(A;;GA;;;SY)(A;;GA;;;BA)`
  so only SYSTEM and elevated Administrators can connect (never standard processes).
- Connecting client PID executable path is verified against VeloDeck's install path.
- Service refuses ALL capture and input commands unless `is_secure_desktop_active()` is True.
- Child `--uac-worker` runs inside the active console session on `winsta0\\Winlogon`
  and communicates strictly over inherited anonymous stdin/stdout pipes.
- `key_text` payloads are bounded (<= 128 chars) and never logged.
"""

from __future__ import annotations

import ctypes
import io
import json
import os
import struct
import subprocess
import sys
import threading
import time
from ctypes import wintypes
from pathlib import Path
from typing import Any, BinaryIO

from PIL import Image

from . import autostart
from .input_engine import (
    INPUT,
    INPUT_KEYBOARD,
    INPUT_MOUSE,
    KEYBDINPUT,
    KEYEVENTF_KEYUP,
    KEYEVENTF_UNICODE,
    MOUSEEVENTF_ABSOLUTE,
    MOUSEEVENTF_LEFTDOWN,
    MOUSEEVENTF_LEFTUP,
    MOUSEEVENTF_MIDDLEDOWN,
    MOUSEEVENTF_MIDDLEUP,
    MOUSEEVENTF_MOVE,
    MOUSEEVENTF_RIGHTDOWN,
    MOUSEEVENTF_RIGHTUP,
    MOUSEEVENTF_VIRTUALDESK,
    MOUSEINPUT,
    SAFE_KEYS,
    SM_CXVIRTUALSCREEN,
    SM_CYVIRTUALSCREEN,
    SM_XVIRTUALSCREEN,
    SM_YVIRTUALSCREEN,
    enable_dpi_awareness,
    is_process_elevated,
)
from .paths import is_frozen
from .protocol import clamp_float
from .screen_engine import CursorRenderer, is_secure_desktop_active, pack_screen_frame

try:
    import numpy as np
except Exception:  # pragma: no cover
    np = None  # type: ignore[assignment]

try:
    import cv2
except Exception:  # pragma: no cover
    cv2 = None  # type: ignore[assignment]

IS_WINDOWS = sys.platform == "win32"

SERVICE_NAME = "VeloDeckUacHelper"
SERVICE_DISPLAY_NAME = "VeloDeck UAC Helper"
PIPE_NAME = r"\\.\pipe\VeloDeckUacHelper"
PIPE_SDDL = "D:P(A;;GA;;;SY)(A;;GA;;;BA)"
MAX_FRAME_BYTES = 8 * 1024 * 1024
FRAME_HDR = struct.Struct("<IB")
TAG_JSON = 1
TAG_FRAME = 2

_STATUS_CACHE_TTL_S = 5.0
_status_cache: dict[str, object] | None = None
_status_cache_ts: float = 0.0
_status_lock = threading.Lock()


def invalidate_uac_status_cache() -> None:
    global _status_cache, _status_cache_ts
    with _status_lock:
        _status_cache = None
        _status_cache_ts = 0.0


def encode_ipc_frame(tag: int, payload: bytes) -> bytes:
    """Encode a length-prefixed IPC message (<uint32 len><uint8 tag><payload>)."""
    if len(payload) > MAX_FRAME_BYTES:
        raise ValueError("IPC payload exceeds maximum allowed size")
    return FRAME_HDR.pack(len(payload), tag & 0xFF) + payload


def encode_ipc_json(obj: dict[str, Any]) -> bytes:
    return encode_ipc_frame(TAG_JSON, json.dumps(obj, separators=(",", ":")).encode("utf-8"))


def _read_exact(stream: BinaryIO, n: int) -> bytes | None:
    buf = bytearray()
    while len(buf) < n:
        chunk = stream.read(n - len(buf))
        if not chunk:
            return None
        buf.extend(chunk)
    return bytes(buf)


def read_ipc_frame(stream: BinaryIO) -> tuple[int, bytes] | None:
    """Read one length-prefixed IPC frame from a binary stream, returning (tag, payload)."""
    hdr = _read_exact(stream, FRAME_HDR.size)
    if hdr is None:
        return None
    length, tag = FRAME_HDR.unpack(hdr)
    if length > MAX_FRAME_BYTES:
        return None
    payload = _read_exact(stream, length) if length > 0 else b""
    if payload is None:
        return None
    return tag, payload


def _build_service_binpath() -> tuple[str, list[str]]:
    if is_frozen():
        exe = str(Path(sys.executable).resolve())
        return f'"{exe}" --uac-service', [exe]
    pc_dir = Path(__file__).resolve().parents[1].resolve()
    venv_py = pc_dir / ".venv" / "Scripts" / "python.exe"
    py_exe = str(venv_py.resolve() if venv_py.is_file() else Path(sys.executable).resolve())
    script = str((pc_dir / "velodeck.py").resolve())
    return f'"{py_exe}" "{script}" --uac-service', [py_exe]


def _allowed_client_exe_names_and_dirs() -> tuple[set[str], set[str]]:
    if is_frozen():
        exe = Path(sys.executable).resolve()
        return {str(exe).lower()}, set()
    pc_dir = Path(__file__).resolve().parents[1].resolve()
    scripts_dir = pc_dir / ".venv" / "Scripts"
    allowed_exact: set[str] = {str(Path(sys.executable).resolve()).lower()}
    allowed_dirs: set[str] = set()
    if scripts_dir.is_dir():
        allowed_dirs.add(str(scripts_dir.resolve()).lower())
        for name in ("python.exe", "pythonw.exe"):
            cand = scripts_dir / name
            if cand.is_file():
                allowed_exact.add(str(cand.resolve()).lower())
    return allowed_exact, allowed_dirs


def is_client_image_allowed(image_path: str) -> bool:
    """Defense-in-depth check ensuring pipe clients match VeloDeck's own executable."""
    if not image_path:
        return False
    norm = os.path.normcase(os.path.abspath(image_path)).lower()
    allowed_exact, allowed_dirs = _allowed_client_exe_names_and_dirs()
    if norm in allowed_exact:
        return True
    if allowed_dirs:
        parent = os.path.dirname(norm)
        base = os.path.basename(norm)
        if parent in allowed_dirs and base in ("python.exe", "pythonw.exe"):
            return True
    return False


def get_uac_service_status() -> dict[str, object]:
    """Return cached status of the optional VeloDeckUacHelper Windows service."""
    global _status_cache, _status_cache_ts
    now = time.monotonic()
    with _status_lock:
        if _status_cache is not None and (now - _status_cache_ts) < _STATUS_CACHE_TTL_S:
            return dict(_status_cache)

    elevated = is_process_elevated()
    if not IS_WINDOWS:
        res: dict[str, object] = {
            "supported": False,
            "installed": False,
            "running": False,
            "elevated": elevated,
            "ready": False,
            "state": "unsupported",
        }
    else:
        try:
            proc = autostart._run_hidden(["sc.exe", "query", SERVICE_NAME], timeout=4.0)
            out = (proc.stdout or "") + "\n" + (proc.stderr or "")
            if proc.returncode != 0 and "1060" in out:
                installed = False
                running = False
                state = "not_installed"
            elif proc.returncode == 0:
                installed = True
                running = "RUNNING" in out.upper()
                state = "running" if running else "stopped"
            else:
                installed = False
                running = False
                state = "unknown"
            res = {
                "supported": True,
                "installed": installed,
                "running": running,
                "elevated": elevated,
                "ready": bool(installed and running and elevated),
                "state": state,
            }
        except Exception:
            res = {
                "supported": True,
                "installed": False,
                "running": False,
                "elevated": elevated,
                "ready": False,
                "state": "unknown",
            }
    with _status_lock:
        _status_cache = dict(res)
        _status_cache_ts = now
    return dict(res)


def _run_sc_command(args: list[str]) -> tuple[bool, str]:
    if is_process_elevated():
        proc = autostart._run_hidden(["sc.exe", *args], timeout=12.0)
        if proc.returncode == 0:
            return True, ""
        detail = (proc.stderr or proc.stdout or "").strip() or f"exit {proc.returncode}"
        return False, detail
    param_str = subprocess.list2cmdline(args)
    launched, code = autostart._run_elevated_and_wait("sc.exe", param_str)
    if not launched:
        return False, "Administrator approval was cancelled or denied."
    if code != 0:
        return False, f"sc.exe failed (exit {code})."
    return True, ""


def install_uac_service() -> dict[str, object]:
    """Install and start the opt-in VeloDeckUacHelper service (requires Admin approval once)."""
    invalidate_uac_status_cache()
    if not IS_WINDOWS:
        return {"ok": False, "message": "UAC Helper service is only supported on Windows.", "uac_helper": get_uac_service_status()}
    binpath, _ = _build_service_binpath()
    # Cleanly replace an existing registration if present
    cur = get_uac_service_status()
    if cur.get("installed"):
        _run_sc_command(["stop", SERVICE_NAME])
        time.sleep(0.4)
        _run_sc_command(["config", SERVICE_NAME, "binPath=", binpath, "start=", "auto", "obj=", "LocalSystem"])
    else:
        ok, err = _run_sc_command([
            "create",
            SERVICE_NAME,
            "binPath=",
            binpath,
            "type=",
            "own",
            "start=",
            "auto",
            "obj=",
            "LocalSystem",
            "DisplayName=",
            SERVICE_DISPLAY_NAME,
        ])
        if not ok:
            return {"ok": False, "message": f"Could not install UAC helper service: {err}", "uac_helper": get_uac_service_status()}
        _run_sc_command([
            "description",
            SERVICE_NAME,
            "Captures and forwards approved remote input on Windows Secure Desktop (UAC) for elevated VeloDeck sessions.",
        ])
    ok_start, start_err = _run_sc_command(["start", SERVICE_NAME])
    invalidate_uac_status_cache()
    status = get_uac_service_status()
    if not ok_start and not status.get("running"):
        return {"ok": False, "message": f"Service installed but could not start: {start_err}", "uac_helper": status}
    msg = (
        "UAC Remote Helper is active."
        if status.get("ready")
        else "UAC Remote Helper installed and running. Restart VeloDeck as Administrator to use it."
    )
    return {"ok": True, "message": msg, "uac_helper": status}


def uninstall_uac_service() -> dict[str, object]:
    """Stop and remove the optional VeloDeckUacHelper Windows service."""
    invalidate_uac_status_cache()
    if not IS_WINDOWS:
        return {"ok": False, "message": "Only supported on Windows.", "uac_helper": get_uac_service_status()}
    _run_sc_command(["stop", SERVICE_NAME])
    time.sleep(0.3)
    ok, err = _run_sc_command(["delete", SERVICE_NAME])
    invalidate_uac_status_cache()
    status = get_uac_service_status()
    if not ok and status.get("installed"):
        return {"ok": False, "message": f"Could not remove UAC helper service: {err}", "uac_helper": status}
    return {"ok": True, "message": "UAC Remote Helper service removed.", "uac_helper": status}


if IS_WINDOWS:
    _advapi32 = ctypes.WinDLL("advapi32", use_last_error=True)
    _kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    _user32 = ctypes.WinDLL("user32", use_last_error=True)
    _gdi32 = ctypes.WinDLL("gdi32", use_last_error=True)

    _GENERIC_READ = 0x80000000
    _GENERIC_WRITE = 0x40000000
    _OPEN_EXISTING = 3
    _PIPE_ACCESS_DUPLEX = 0x00000003
    _PIPE_TYPE_BYTE = 0x00000000
    _PIPE_WAIT = 0x00000000
    _PIPE_REJECT_REMOTE_CLIENTS = 0x00000008
    _INVALID_HANDLE_VALUE = wintypes.HANDLE(-1).value
    _CREATE_NO_WINDOW = 0x08000000
    _STARTF_USESTDHANDLES = 0x00000100
    _HANDLE_FLAG_INHERIT = 0x00000001
    _PROCESS_QUERY_LIMITED_INFORMATION = 0x1000
    _TOKEN_DUPLICATE = 0x0002
    _TOKEN_ASSIGN_PRIMARY = 0x0001
    _TOKEN_QUERY = 0x0008
    _TOKEN_ADJUST_SESSIONID = 0x0100
    _TOKEN_ALL_ACCESS = 0x000F01FF
    _TokenSessionId = 12
    _SecurityImpersonation = 2
    _TokenPrimary = 1
    _DESKTOP_ALL = 0x01FF
    _SRCCOPY = 0x00CC0020

    class _SECURITY_ATTRIBUTES(ctypes.Structure):
        _fields_ = [
            ("nLength", wintypes.DWORD),
            ("lpSecurityDescriptor", ctypes.c_void_p),
            ("bInheritHandle", wintypes.BOOL),
        ]

    class _STARTUPINFOW(ctypes.Structure):
        _fields_ = [
            ("cb", wintypes.DWORD),
            ("lpReserved", wintypes.LPWSTR),
            ("lpDesktop", wintypes.LPWSTR),
            ("lpTitle", wintypes.LPWSTR),
            ("dwX", wintypes.DWORD),
            ("dwY", wintypes.DWORD),
            ("dwXSize", wintypes.DWORD),
            ("dwYSize", wintypes.DWORD),
            ("dwXCountChars", wintypes.DWORD),
            ("dwYCountChars", wintypes.DWORD),
            ("dwFillAttribute", wintypes.DWORD),
            ("dwFlags", wintypes.DWORD),
            ("wShowWindow", wintypes.WORD),
            ("cbReserved2", wintypes.WORD),
            ("lpReserved2", ctypes.POINTER(ctypes.c_byte)),
            ("hStdInput", wintypes.HANDLE),
            ("hStdOutput", wintypes.HANDLE),
            ("hStdError", wintypes.HANDLE),
        ]

    class _PROCESS_INFORMATION(ctypes.Structure):
        _fields_ = [
            ("hProcess", wintypes.HANDLE),
            ("hThread", wintypes.HANDLE),
            ("dwProcessId", wintypes.DWORD),
            ("dwThreadId", wintypes.DWORD),
        ]

    class _BITMAPINFOHEADER(ctypes.Structure):
        _fields_ = [
            ("biSize", wintypes.DWORD),
            ("biWidth", wintypes.LONG),
            ("biHeight", wintypes.LONG),
            ("biPlanes", wintypes.WORD),
            ("biBitCount", wintypes.WORD),
            ("biCompression", wintypes.DWORD),
            ("biSizeImage", wintypes.DWORD),
            ("biXPelsPerMeter", wintypes.LONG),
            ("biYPelsPerMeter", wintypes.LONG),
            ("biClrUsed", wintypes.DWORD),
            ("biClrImportant", wintypes.DWORD),
        ]

    class _MONITORINFO(ctypes.Structure):
        _fields_ = [
            ("cbSize", wintypes.DWORD),
            ("rcMonitor", wintypes.RECT),
            ("rcWork", wintypes.RECT),
            ("dwFlags", wintypes.DWORD),
        ]

    class _SERVICE_STATUS(ctypes.Structure):
        _fields_ = [
            ("dwServiceType", wintypes.DWORD),
            ("dwCurrentState", wintypes.DWORD),
            ("dwControlsAccepted", wintypes.DWORD),
            ("dwWin32ExitCode", wintypes.DWORD),
            ("dwServiceSpecificExitCode", wintypes.DWORD),
            ("dwCheckPoint", wintypes.DWORD),
            ("dwWaitHint", wintypes.DWORD),
        ]

    _LPSERVICE_MAIN_FUNCTIONW = ctypes.WINFUNCTYPE(None, wintypes.DWORD, ctypes.POINTER(wintypes.LPWSTR))
    _LPHANDLER_FUNCTION_EX = ctypes.WINFUNCTYPE(wintypes.DWORD, wintypes.DWORD, wintypes.DWORD, ctypes.c_void_p, ctypes.c_void_p)
    _MONITORENUMPROC = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HMONITOR, wintypes.HDC, ctypes.POINTER(wintypes.RECT), wintypes.LPARAM)

    class _SERVICE_TABLE_ENTRYW(ctypes.Structure):
        _fields_ = [
            ("lpServiceName", wintypes.LPWSTR),
            ("lpServiceProc", _LPSERVICE_MAIN_FUNCTIONW),
        ]

    _advapi32.ConvertStringSecurityDescriptorToSecurityDescriptorW.argtypes = (
        wintypes.LPCWSTR,
        wintypes.DWORD,
        ctypes.POINTER(ctypes.c_void_p),
        ctypes.POINTER(wintypes.DWORD),
    )
    _advapi32.ConvertStringSecurityDescriptorToSecurityDescriptorW.restype = wintypes.BOOL
    _advapi32.StartServiceCtrlDispatcherW.argtypes = (ctypes.POINTER(_SERVICE_TABLE_ENTRYW),)
    _advapi32.StartServiceCtrlDispatcherW.restype = wintypes.BOOL
    _advapi32.RegisterServiceCtrlHandlerExW.argtypes = (wintypes.LPCWSTR, _LPHANDLER_FUNCTION_EX, ctypes.c_void_p)
    _advapi32.RegisterServiceCtrlHandlerExW.restype = wintypes.HANDLE
    _advapi32.SetServiceStatus.argtypes = (wintypes.HANDLE, ctypes.POINTER(_SERVICE_STATUS))
    _advapi32.SetServiceStatus.restype = wintypes.BOOL
    _advapi32.OpenProcessToken.argtypes = (wintypes.HANDLE, wintypes.DWORD, ctypes.POINTER(wintypes.HANDLE))
    _advapi32.OpenProcessToken.restype = wintypes.BOOL
    _advapi32.DuplicateTokenEx.argtypes = (
        wintypes.HANDLE,
        wintypes.DWORD,
        ctypes.c_void_p,
        ctypes.c_int,
        ctypes.c_int,
        ctypes.POINTER(wintypes.HANDLE),
    )
    _advapi32.DuplicateTokenEx.restype = wintypes.BOOL
    _advapi32.SetTokenInformation.argtypes = (wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p, wintypes.DWORD)
    _advapi32.SetTokenInformation.restype = wintypes.BOOL
    _advapi32.CreateProcessAsUserW.argtypes = (
        wintypes.HANDLE,
        wintypes.LPCWSTR,
        wintypes.LPWSTR,
        ctypes.c_void_p,
        ctypes.c_void_p,
        wintypes.BOOL,
        wintypes.DWORD,
        ctypes.c_void_p,
        wintypes.LPCWSTR,
        ctypes.POINTER(_STARTUPINFOW),
        ctypes.POINTER(_PROCESS_INFORMATION),
    )
    _advapi32.CreateProcessAsUserW.restype = wintypes.BOOL

    _kernel32.CreateNamedPipeW.argtypes = (
        wintypes.LPCWSTR,
        wintypes.DWORD,
        wintypes.DWORD,
        wintypes.DWORD,
        wintypes.DWORD,
        wintypes.DWORD,
        wintypes.DWORD,
        ctypes.POINTER(_SECURITY_ATTRIBUTES),
    )
    _kernel32.CreateNamedPipeW.restype = wintypes.HANDLE
    _kernel32.ConnectNamedPipe.argtypes = (wintypes.HANDLE, ctypes.c_void_p)
    _kernel32.ConnectNamedPipe.restype = wintypes.BOOL
    _kernel32.DisconnectNamedPipe.argtypes = (wintypes.HANDLE,)
    _kernel32.GetNamedPipeClientProcessId.argtypes = (wintypes.HANDLE, ctypes.POINTER(wintypes.ULONG))
    _kernel32.GetNamedPipeClientProcessId.restype = wintypes.BOOL
    _kernel32.CreateFileW.argtypes = (
        wintypes.LPCWSTR,
        wintypes.DWORD,
        wintypes.DWORD,
        ctypes.c_void_p,
        wintypes.DWORD,
        wintypes.DWORD,
        wintypes.HANDLE,
    )
    _kernel32.CreateFileW.restype = wintypes.HANDLE
    _kernel32.ReadFile.argtypes = (wintypes.HANDLE, ctypes.c_void_p, wintypes.DWORD, ctypes.POINTER(wintypes.DWORD), ctypes.c_void_p)
    _kernel32.ReadFile.restype = wintypes.BOOL
    _kernel32.WriteFile.argtypes = (wintypes.HANDLE, ctypes.c_void_p, wintypes.DWORD, ctypes.POINTER(wintypes.DWORD), ctypes.c_void_p)
    _kernel32.WriteFile.restype = wintypes.BOOL
    _kernel32.CreatePipe.argtypes = (
        ctypes.POINTER(wintypes.HANDLE),
        ctypes.POINTER(wintypes.HANDLE),
        ctypes.POINTER(_SECURITY_ATTRIBUTES),
        wintypes.DWORD,
    )
    _kernel32.CreatePipe.restype = wintypes.BOOL
    _kernel32.SetHandleInformation.argtypes = (wintypes.HANDLE, wintypes.DWORD, wintypes.DWORD)
    _kernel32.SetHandleInformation.restype = wintypes.BOOL
    _kernel32.LocalFree.argtypes = (ctypes.c_void_p,)
    _kernel32.CloseHandle.argtypes = (wintypes.HANDLE,)
    _kernel32.TerminateProcess.argtypes = (wintypes.HANDLE, wintypes.UINT)
    _kernel32.OpenProcess.argtypes = (wintypes.DWORD, wintypes.BOOL, wintypes.DWORD)
    _kernel32.OpenProcess.restype = wintypes.HANDLE
    _kernel32.QueryFullProcessImageNameW.argtypes = (wintypes.HANDLE, wintypes.DWORD, wintypes.LPWSTR, ctypes.POINTER(wintypes.DWORD))
    _kernel32.QueryFullProcessImageNameW.restype = wintypes.BOOL
    _kernel32.GetCurrentProcess.argtypes = ()
    _kernel32.GetCurrentProcess.restype = wintypes.HANDLE
    _kernel32.GetStdHandle.argtypes = (wintypes.DWORD,)
    _kernel32.GetStdHandle.restype = wintypes.HANDLE
    _kernel32.WTSGetActiveConsoleSessionId.argtypes = ()
    _kernel32.WTSGetActiveConsoleSessionId.restype = wintypes.DWORD

    _user32.OpenDesktopW.argtypes = (wintypes.LPCWSTR, wintypes.DWORD, wintypes.BOOL, wintypes.DWORD)
    _user32.OpenDesktopW.restype = wintypes.HANDLE
    _user32.SetThreadDesktop.argtypes = (wintypes.HANDLE,)
    _user32.SetThreadDesktop.restype = wintypes.BOOL
    _user32.CloseDesktop.argtypes = (wintypes.HANDLE,)
    _user32.GetDC.argtypes = (wintypes.HWND,)
    _user32.GetDC.restype = wintypes.HDC
    _user32.ReleaseDC.argtypes = (wintypes.HWND, wintypes.HDC)
    _user32.EnumDisplayMonitors.argtypes = (wintypes.HDC, ctypes.c_void_p, _MONITORENUMPROC, wintypes.LPARAM)
    _user32.EnumDisplayMonitors.restype = wintypes.BOOL
    _user32.GetMonitorInfoW.argtypes = (wintypes.HMONITOR, ctypes.POINTER(_MONITORINFO))
    _user32.GetMonitorInfoW.restype = wintypes.BOOL
    _user32.GetSystemMetrics.argtypes = (ctypes.c_int,)
    _user32.GetSystemMetrics.restype = ctypes.c_int
    _user32.SetCursorPos.argtypes = (ctypes.c_int, ctypes.c_int)
    _user32.SendInput.argtypes = (wintypes.UINT, ctypes.POINTER(INPUT), ctypes.c_int)
    _user32.SendInput.restype = wintypes.UINT

    _gdi32.CreateCompatibleDC.argtypes = (wintypes.HDC,)
    _gdi32.CreateCompatibleDC.restype = wintypes.HDC
    _gdi32.CreateCompatibleBitmap.argtypes = (wintypes.HDC, ctypes.c_int, ctypes.c_int)
    _gdi32.CreateCompatibleBitmap.restype = wintypes.HBITMAP
    _gdi32.SelectObject.argtypes = (wintypes.HDC, wintypes.HANDLE)
    _gdi32.SelectObject.restype = wintypes.HANDLE
    _gdi32.BitBlt.argtypes = (wintypes.HDC, ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int, wintypes.HDC, ctypes.c_int, ctypes.c_int, wintypes.DWORD)
    _gdi32.BitBlt.restype = wintypes.BOOL
    _gdi32.GetDIBits.argtypes = (wintypes.HDC, wintypes.HBITMAP, wintypes.UINT, wintypes.UINT, ctypes.c_void_p, ctypes.POINTER(_BITMAPINFOHEADER), wintypes.UINT)
    _gdi32.GetDIBits.restype = ctypes.c_int
    _gdi32.DeleteObject.argtypes = (wintypes.HANDLE,)
    _gdi32.DeleteDC.argtypes = (wintypes.HDC,)

    def _pipe_write_all(handle: int, data: bytes) -> bool:
        total = len(data)
        sent = 0
        while sent < total:
            chunk = data[sent:]
            written = wintypes.DWORD(0)
            if not _kernel32.WriteFile(handle, chunk, len(chunk), ctypes.byref(written), None) or written.value == 0:
                return False
            sent += int(written.value)
        return True

    def _pipe_read_exact(handle: int, count: int) -> bytes | None:
        buf = bytearray()
        tmp = ctypes.create_string_buffer(min(65536, max(1, count)))
        while len(buf) < count:
            want = min(len(tmp), count - len(buf))
            read = wintypes.DWORD(0)
            if not _kernel32.ReadFile(handle, tmp, want, ctypes.byref(read), None) or read.value == 0:
                return None
            buf.extend(tmp.raw[: int(read.value)])
        return bytes(buf)

    def _pipe_read_frame(handle: int) -> tuple[int, bytes] | None:
        hdr = _pipe_read_exact(handle, FRAME_HDR.size)
        if hdr is None:
            return None
        length, tag = FRAME_HDR.unpack(hdr)
        if length > MAX_FRAME_BYTES:
            return None
        payload = _pipe_read_exact(handle, length) if length > 0 else b""
        if payload is None:
            return None
        return tag, payload

    def _get_pipe_client_image(pipe_handle: int) -> str:
        pid = wintypes.ULONG(0)
        if not _kernel32.GetNamedPipeClientProcessId(pipe_handle, ctypes.byref(pid)) or not pid.value:
            return ""
        proc = _kernel32.OpenProcess(_PROCESS_QUERY_LIMITED_INFORMATION, False, pid.value)
        if not proc:
            return ""
        try:
            buf_len = wintypes.DWORD(1024)
            buf = ctypes.create_unicode_buffer(1024)
            if _kernel32.QueryFullProcessImageNameW(proc, 0, buf, ctypes.byref(buf_len)):
                return buf.value
            return ""
        finally:
            _kernel32.CloseHandle(proc)

    def _enum_monitors_rect(monitor_idx: int) -> tuple[int, int, int, int]:
        rects: list[tuple[int, int, int, int]] = []

        @_MONITORENUMPROC
        def _cb(hmon, _hdc, _lprect, _lparam):
            mi = _MONITORINFO()
            mi.cbSize = ctypes.sizeof(_MONITORINFO)
            if _user32.GetMonitorInfoW(hmon, ctypes.byref(mi)):
                r = mi.rcMonitor
                rects.append((int(r.left), int(r.top), int(r.right - r.left), int(r.bottom - r.top)))
            return True

        _user32.EnumDisplayMonitors(None, None, _cb, 0)
        if rects:
            idx = max(1, min(int(monitor_idx), len(rects))) - 1
            return rects[idx]
        vx = int(_user32.GetSystemMetrics(SM_XVIRTUALSCREEN))
        vy = int(_user32.GetSystemMetrics(SM_YVIRTUALSCREEN))
        vw = max(1, int(_user32.GetSystemMetrics(SM_CXVIRTUALSCREEN)))
        vh = max(1, int(_user32.GetSystemMetrics(SM_CYVIRTUALSCREEN)))
        return vx, vy, vw, vh


class UacHelperClient:
    """Thread-safe pipe client used by elevated VeloDeck PC during active Secure Desktop."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._pipe_handle: int | None = None
        self._last_fail_ts: float = 0.0

    def close(self) -> None:
        with self._lock:
            self._close_locked()

    def _close_locked(self) -> None:
        if IS_WINDOWS and self._pipe_handle is not None:
            try:
                _kernel32.CloseHandle(self._pipe_handle)
            except Exception:
                pass
        self._pipe_handle = None

    def _ensure_connected_locked(self) -> int | None:
        if not IS_WINDOWS or not is_process_elevated():
            return None
        if self._pipe_handle is not None:
            return self._pipe_handle
        if (time.monotonic() - self._last_fail_ts) < 0.75:
            return None
        h = _kernel32.CreateFileW(
            PIPE_NAME,
            _GENERIC_READ | _GENERIC_WRITE,
            0,
            None,
            _OPEN_EXISTING,
            0,
            None,
        )
        if not h or h == _INVALID_HANDLE_VALUE:
            self._last_fail_ts = time.monotonic()
            return None
        self._pipe_handle = h
        return h

    def _roundtrip(self, payload: dict[str, Any]) -> tuple[int, bytes] | None:
        encoded = encode_ipc_json(payload)
        with self._lock:
            h = self._ensure_connected_locked()
            if h is None:
                return None
            if not _pipe_write_all(h, encoded):
                self._close_locked()
                self._last_fail_ts = time.monotonic()
                return None
            resp = _pipe_read_frame(h)
            if resp is None:
                self._close_locked()
                self._last_fail_ts = time.monotonic()
                return None
            return resp

    def capture_secure_frame(self, width: int, height: int, quality: int, monitor: int = 1) -> bytes | None:
        if not IS_WINDOWS or not is_process_elevated():
            return None
        resp = self._roundtrip({
            "cmd": "capture",
            "width": max(480, min(1920, int(width))),
            "height": max(270, min(1080, int(height))),
            "quality": max(40, min(92, int(quality))),
            "monitor": max(1, int(monitor)),
        })
        if resp is None:
            return None
        tag, body = resp
        if tag != TAG_FRAME or len(body) < 8:
            return None
        return body

    def send_action(self, payload: dict[str, Any]) -> bool:
        if not IS_WINDOWS or not is_process_elevated():
            return False
        resp = self._roundtrip(payload)
        if resp is None or resp[0] != TAG_JSON:
            return False
        try:
            data = json.loads(resp[1].decode("utf-8"))
            return bool(data.get("ok"))
        except Exception:
            return False


class _WinlogonWorkerProcess:
    """Manages an on-demand `--uac-worker` subprocess in the active console Winlogon desktop."""

    def __init__(self) -> None:
        self._proc_handle: int | None = None
        self._stdin_w: int | None = None
        self._stdout_r: int | None = None
        self._session_id: int = -1

    def close(self) -> None:
        if not IS_WINDOWS:
            return
        for h in (self._stdin_w, self._stdout_r):
            if h is not None:
                try:
                    _kernel32.CloseHandle(h)
                except Exception:
                    pass
        self._stdin_w = None
        self._stdout_r = None
        if self._proc_handle is not None:
            try:
                _kernel32.TerminateProcess(self._proc_handle, 0)
                _kernel32.CloseHandle(self._proc_handle)
            except Exception:
                pass
            self._proc_handle = None
        self._session_id = -1

    def _spawn(self, session_id: int) -> bool:
        self.close()
        sa = _SECURITY_ATTRIBUTES(ctypes.sizeof(_SECURITY_ATTRIBUTES), None, True)
        in_r = wintypes.HANDLE()
        in_w = wintypes.HANDLE()
        out_r = wintypes.HANDLE()
        out_w = wintypes.HANDLE()
        if not _kernel32.CreatePipe(ctypes.byref(in_r), ctypes.byref(in_w), ctypes.byref(sa), 0):
            return False
        if not _kernel32.CreatePipe(ctypes.byref(out_r), ctypes.byref(out_w), ctypes.byref(sa), 0):
            _kernel32.CloseHandle(in_r)
            _kernel32.CloseHandle(in_w)
            return False
        _kernel32.SetHandleInformation(in_w, _HANDLE_FLAG_INHERIT, 0)
        _kernel32.SetHandleInformation(out_r, _HANDLE_FLAG_INHERIT, 0)

        h_self_tok = wintypes.HANDLE()
        h_dup_tok = wintypes.HANDLE()
        try:
            if not _advapi32.OpenProcessToken(
                _kernel32.GetCurrentProcess(),
                _TOKEN_DUPLICATE | _TOKEN_ASSIGN_PRIMARY | _TOKEN_QUERY | _TOKEN_ADJUST_SESSIONID,
                ctypes.byref(h_self_tok),
            ):
                return False
            if not _advapi32.DuplicateTokenEx(
                h_self_tok,
                _TOKEN_ALL_ACCESS,
                None,
                _SecurityImpersonation,
                _TokenPrimary,
                ctypes.byref(h_dup_tok),
            ):
                return False
            sid_dw = wintypes.DWORD(session_id)
            if not _advapi32.SetTokenInformation(h_dup_tok, _TokenSessionId, ctypes.byref(sid_dw), ctypes.sizeof(sid_dw)):
                return False

            if is_frozen():
                exe = str(Path(sys.executable).resolve())
                cmdline = ctypes.create_unicode_buffer(f'"{exe}" --uac-worker')
                work_dir = str(Path(exe).parent)
            else:
                pc_dir = Path(__file__).resolve().parents[1].resolve()
                venv_py = pc_dir / ".venv" / "Scripts" / "python.exe"
                exe = str(venv_py.resolve() if venv_py.is_file() else Path(sys.executable).resolve())
                script = str((pc_dir / "velodeck.py").resolve())
                cmdline = ctypes.create_unicode_buffer(f'"{exe}" "{script}" --uac-worker')
                work_dir = str(pc_dir)

            si = _STARTUPINFOW()
            si.cb = ctypes.sizeof(_STARTUPINFOW)
            si.lpDesktop = "winsta0\\Winlogon"
            si.dwFlags = _STARTF_USESTDHANDLES
            si.hStdInput = in_r
            si.hStdOutput = out_w
            si.hStdError = out_w
            pi = _PROCESS_INFORMATION()

            ok = _advapi32.CreateProcessAsUserW(
                h_dup_tok,
                exe,
                cmdline,
                None,
                None,
                True,
                _CREATE_NO_WINDOW,
                None,
                work_dir,
                ctypes.byref(si),
                ctypes.byref(pi),
            )
            if not ok:
                return False
            _kernel32.CloseHandle(pi.hThread)
            self._proc_handle = pi.hProcess
            self._stdin_w = in_w.value
            self._stdout_r = out_r.value
            self._session_id = session_id
            in_w = wintypes.HANDLE()
            out_r = wintypes.HANDLE()
            return True
        finally:
            if h_dup_tok.value:
                _kernel32.CloseHandle(h_dup_tok)
            if h_self_tok.value:
                _kernel32.CloseHandle(h_self_tok)
            for h in (in_r, out_w):
                if h.value:
                    _kernel32.CloseHandle(h)
            for h in (in_w, out_r):
                if h.value:
                    _kernel32.CloseHandle(h)

    def request(self, payload: dict[str, Any]) -> tuple[int, bytes] | None:
        if not IS_WINDOWS:
            return None
        active_sid = int(_kernel32.WTSGetActiveConsoleSessionId())
        if active_sid < 0 or active_sid == 0xFFFFFFFF:
            return None
        if self._proc_handle is None or self._session_id != active_sid:
            if not self._spawn(active_sid):
                return None
        assert self._stdin_w is not None and self._stdout_r is not None
        if not _pipe_write_all(self._stdin_w, encode_ipc_json(payload)):
            self.close()
            return None
        resp = _pipe_read_frame(self._stdout_r)
        if resp is None:
            self.close()
            return None
        return resp


def _capture_desktop_gdi_jpeg(
    width: int,
    height: int,
    quality: int,
    monitor_idx: int,
    cursor: CursorRenderer,
) -> bytes | None:
    mx, my, mw, mh = _enum_monitors_rect(monitor_idx)
    hdc_screen = _user32.GetDC(None)
    if not hdc_screen:
        return None
    hdc_mem = _gdi32.CreateCompatibleDC(hdc_screen)
    hbmp = _gdi32.CreateCompatibleBitmap(hdc_screen, mw, mh)
    old_bmp = _gdi32.SelectObject(hdc_mem, hbmp) if (hdc_mem and hbmp) else None
    try:
        if not hdc_mem or not hbmp:
            return None
        if not _gdi32.BitBlt(hdc_mem, 0, 0, mw, mh, hdc_screen, mx, my, _SRCCOPY):
            return None
        bmi = _BITMAPINFOHEADER(
            biSize=ctypes.sizeof(_BITMAPINFOHEADER),
            biWidth=mw,
            biHeight=-mh,
            biPlanes=1,
            biBitCount=32,
            biCompression=0,
        )
        raw = ctypes.create_string_buffer(mw * mh * 4)
        rows = _gdi32.GetDIBits(hdc_mem, hbmp, 0, mh, raw, ctypes.byref(bmi), 0)
        if rows <= 0:
            return None

        cursor_state = cursor.get_cursor_state((mx, my, mw, mh))
        cx, cy = cursor_state[4], cursor_state[5]

        out_w, out_h = mw, mh
        if mw > width or mh > height:
            scale = min(width / mw, height / mh)
            out_w = max(1, int(round(mw * scale)))
            out_h = max(1, int(round(mh * scale)))

        if cv2 is not None and np is not None:
            arr = np.frombuffer(raw, dtype=np.uint8).reshape((mh, mw, 4))
            if out_w != mw or out_h != mh:
                bgr = cv2.resize(arr[:, :, :3], (out_w, out_h), interpolation=cv2.INTER_LINEAR)
                cursor.draw_on_bgr(bgr, (mx, my, mw, mh), cursor_state=cursor_state, scale_x=out_w / mw, scale_y=out_h / mh)
            else:
                bgr = arr[:, :, :3].copy()
                cursor.draw_on_bgr(bgr, (mx, my, mw, mh), cursor_state=cursor_state)
            ok, enc = cv2.imencode(".jpg", bgr, [int(cv2.IMWRITE_JPEG_QUALITY), int(quality)])
            if not ok:
                return None
            return pack_screen_frame(enc.tobytes(), cx, cy)

        img = Image.frombytes("RGB", (mw, mh), raw.raw, "raw", "BGRX")
        if out_w != mw or out_h != mh:
            img = img.resize((out_w, out_h), Image.Resampling.BILINEAR)
        buf = io.BytesIO()
        img.save(buf, format="JPEG", quality=int(quality), subsampling="4:2:0")
        return pack_screen_frame(buf.getvalue(), cx, cy)
    finally:
        if hdc_mem and old_bmp:
            _gdi32.SelectObject(hdc_mem, old_bmp)
        if hbmp:
            _gdi32.DeleteObject(hbmp)
        if hdc_mem:
            _gdi32.DeleteDC(hdc_mem)
        _user32.ReleaseDC(None, hdc_screen)


def _worker_send_input(items: list[INPUT]) -> bool:
    if not items:
        return True
    arr = (INPUT * len(items))(*items)
    return _user32.SendInput(len(items), arr, ctypes.sizeof(INPUT)) > 0


def _worker_handle_action(msg: dict[str, Any]) -> bool:
    cmd = str(msg.get("cmd", ""))
    if cmd == "mouse_abs":
        ux = clamp_float(float(msg.get("nx", 0.5)), 0.0, 1.0)
        uy = clamp_float(float(msg.get("ny", 0.5)), 0.0, 1.0)
        mon = max(1, int(msg.get("monitor", 1)))
        action = str(msg.get("action", "move"))
        mx, my, mw, mh = _enum_monitors_rect(mon)
        vx = int(_user32.GetSystemMetrics(SM_XVIRTUALSCREEN))
        vy = int(_user32.GetSystemMetrics(SM_YVIRTUALSCREEN))
        vw = max(1, int(_user32.GetSystemMetrics(SM_CXVIRTUALSCREEN)))
        vh = max(1, int(_user32.GetSystemMetrics(SM_CYVIRTUALSCREEN)))
        px = mx + ux * max(1, mw - 1)
        py = my + uy * max(1, mh - 1)
        abs_x = int(max(0.0, min(65535.0, ((px - vx) * 65535.0) / max(1, vw - 1))))
        abs_y = int(max(0.0, min(65535.0, ((py - vy) * 65535.0) / max(1, vh - 1))))
        _user32.SetCursorPos(int(round(px)), int(round(py)))
        items = [INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(abs_x, abs_y, 0, MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK, 0, 0))]
        if action == "down":
            items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, MOUSEEVENTF_LEFTDOWN, 0, 0)))
        elif action == "up":
            items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, MOUSEEVENTF_LEFTUP, 0, 0)))
        elif action == "click":
            items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, MOUSEEVENTF_LEFTDOWN, 0, 0)))
            items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, MOUSEEVENTF_LEFTUP, 0, 0)))
        elif action == "right_click":
            items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, MOUSEEVENTF_RIGHTDOWN, 0, 0)))
            items.append(INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, MOUSEEVENTF_RIGHTUP, 0, 0)))
        return _worker_send_input(items)

    if cmd == "mouse_click":
        btn = str(msg.get("button", "left"))
        action = str(msg.get("action", "click"))
        flags = {
            "left": (MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP),
            "right": (MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP),
            "middle": (MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP),
        }.get(btn)
        if not flags:
            return False
        down_f, up_f = flags
        if action == "click":
            return _worker_send_input([
                INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, down_f, 0, 0)),
                INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, up_f, 0, 0)),
            ])
        if action == "down":
            return _worker_send_input([INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, down_f, 0, 0))])
        if action == "up":
            return _worker_send_input([INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(0, 0, 0, up_f, 0, 0))])
        return False

    if cmd == "mouse_move":
        dx = int(round(clamp_float(float(msg.get("dx", 0.0)), -500.0, 500.0)))
        dy = int(round(clamp_float(float(msg.get("dy", 0.0)), -500.0, 500.0)))
        if dx == 0 and dy == 0:
            return True
        return _worker_send_input([INPUT(type=INPUT_MOUSE, mi=MOUSEINPUT(dx, dy, 0, MOUSEEVENTF_MOVE, 0, 0))])

    if cmd == "key_action":
        vk = SAFE_KEYS.get(str(msg.get("key", "")))
        if vk is None:
            return False
        act = str(msg.get("action", "tap"))
        items: list[INPUT] = []
        if act in ("down", "tap"):
            items.append(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, 0, 0, 0)))
        if act in ("up", "tap"):
            items.append(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(vk, 0, KEYEVENTF_KEYUP, 0, 0)))
        return _worker_send_input(items)

    if cmd == "key_text":
        # Strictly bounded, never logged (may contain UAC credentials).
        text = str(msg.get("text", ""))[:128]
        if not text:
            return True
        items = []
        for ch in text:
            if ch == "\n":
                items.append(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(0x0D, 0, 0, 0, 0)))
                items.append(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(0x0D, 0, KEYEVENTF_KEYUP, 0, 0)))
            else:
                code = ord(ch)
                items.append(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(0, code, KEYEVENTF_UNICODE, 0, 0)))
                items.append(INPUT(type=INPUT_KEYBOARD, ki=KEYBDINPUT(0, code, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP, 0, 0)))
        return _worker_send_input(items)

    return False


def run_uac_worker() -> int:
    """Entry point for `--uac-worker` running on winsta0\\Winlogon over anonymous pipes."""
    if not IS_WINDOWS:
        return 1
    enable_dpi_awareness()
    hdesk = _user32.OpenDesktopW("Winlogon", 0, False, _DESKTOP_ALL)
    if not hdesk:
        return 2
    if not _user32.SetThreadDesktop(hdesk):
        _user32.CloseDesktop(hdesk)
        return 3

    # Use raw Win32 std handles so console=False / pythonw.exe builds never fail on None stdio.
    h_in = _kernel32.GetStdHandle(wintypes.DWORD(-10 & 0xFFFFFFFF).value)
    h_out = _kernel32.GetStdHandle(wintypes.DWORD(-11 & 0xFFFFFFFF).value)
    if not h_in or h_in == _INVALID_HANDLE_VALUE or not h_out or h_out == _INVALID_HANDLE_VALUE:
        _user32.CloseDesktop(hdesk)
        return 4

    cursor = CursorRenderer()
    try:
        while True:
            msg_raw = _pipe_read_frame(h_in)
            if msg_raw is None:
                break
            tag, body = msg_raw
            if tag != TAG_JSON:
                continue
            try:
                msg = json.loads(body.decode("utf-8"))
            except Exception:
                _pipe_write_all(h_out, encode_ipc_json({"ok": False, "error": "invalid_json"}))
                continue
            if not isinstance(msg, dict) or not is_secure_desktop_active():
                _pipe_write_all(h_out, encode_ipc_json({"ok": False, "error": "not_secure_desktop"}))
                break
            cmd = str(msg.get("cmd", ""))
            if cmd == "capture":
                w = max(480, min(1920, int(msg.get("width", 1280))))
                h = max(270, min(1080, int(msg.get("height", 720))))
                q = max(40, min(92, int(msg.get("quality", 72))))
                mon = max(1, int(msg.get("monitor", 1)))
                frame = _capture_desktop_gdi_jpeg(w, h, q, mon, cursor)
                if frame is None:
                    _pipe_write_all(h_out, encode_ipc_json({"ok": False, "error": "capture_failed"}))
                else:
                    _pipe_write_all(h_out, encode_ipc_frame(TAG_FRAME, frame))
            else:
                ok = _worker_handle_action(msg)
                _pipe_write_all(h_out, encode_ipc_json({"ok": ok}))
    finally:
        cursor.close()
        _user32.CloseDesktop(hdesk)
    return 0


def _serve_pipe_forever(stop_event: threading.Event) -> None:
    sd_ptr = ctypes.c_void_p()
    if not _advapi32.ConvertStringSecurityDescriptorToSecurityDescriptorW(
        PIPE_SDDL,
        1,  # SDDL_REVISION_1
        ctypes.byref(sd_ptr),
        None,
    ):
        return
    sa = _SECURITY_ATTRIBUTES(ctypes.sizeof(_SECURITY_ATTRIBUTES), sd_ptr, False)
    worker = _WinlogonWorkerProcess()
    try:
        while not stop_event.is_set():
            pipe = _kernel32.CreateNamedPipeW(
                PIPE_NAME,
                _PIPE_ACCESS_DUPLEX,
                _PIPE_TYPE_BYTE | _PIPE_WAIT | _PIPE_REJECT_REMOTE_CLIENTS,
                1,
                MAX_FRAME_BYTES,
                65536,
                500,
                ctypes.byref(sa),
            )
            if not pipe or pipe == _INVALID_HANDLE_VALUE:
                time.sleep(0.5)
                continue
            try:
                connected = bool(_kernel32.ConnectNamedPipe(pipe, None)) or ctypes.get_last_error() == 535  # ERROR_PIPE_CONNECTED
                if not connected or stop_event.is_set():
                    continue
                if not is_client_image_allowed(_get_pipe_client_image(pipe)):
                    continue
                while not stop_event.is_set():
                    req = _pipe_read_frame(pipe)
                    if req is None:
                        break
                    tag, body = req
                    if tag != TAG_JSON:
                        continue
                    try:
                        msg = json.loads(body.decode("utf-8"))
                    except Exception:
                        _pipe_write_all(pipe, encode_ipc_json({"ok": False, "error": "invalid_json"}))
                        continue
                    if not isinstance(msg, dict):
                        continue
                    cmd = str(msg.get("cmd", ""))
                    if cmd == "ping":
                        _pipe_write_all(
                            pipe,
                            encode_ipc_json({
                                "ok": True,
                                "secure_desktop": is_secure_desktop_active(),
                                "version": 1,
                            }),
                        )
                        continue
                    if not is_secure_desktop_active():
                        worker.close()
                        _pipe_write_all(pipe, encode_ipc_json({"ok": False, "error": "not_secure_desktop"}))
                        continue
                    resp = worker.request(msg)
                    if resp is None:
                        _pipe_write_all(pipe, encode_ipc_json({"ok": False, "error": "worker_failed"}))
                    else:
                        _pipe_write_all(pipe, encode_ipc_frame(resp[0], resp[1]))
            finally:
                _kernel32.DisconnectNamedPipe(pipe)
                _kernel32.CloseHandle(pipe)
    finally:
        worker.close()
        if sd_ptr.value:
            _kernel32.LocalFree(sd_ptr)


def run_uac_service() -> int:
    """Windows SCM entry point for `--uac-service` running as NT AUTHORITY\\SYSTEM."""
    if not IS_WINDOWS:
        return 1
    stop_event = threading.Event()
    status_handle = wintypes.HANDLE()

    def _report_status(state: int, wait_hint: int = 0, exit_code: int = 0) -> None:
        if not status_handle.value:
            return
        accepted = 0x0001 | 0x0004 if state == 4 else 0  # SERVICE_ACCEPT_STOP | SERVICE_ACCEPT_SHUTDOWN
        st = _SERVICE_STATUS(
            dwServiceType=0x0010,  # SERVICE_WIN32_OWN_PROCESS
            dwCurrentState=state,
            dwControlsAccepted=accepted,
            dwWin32ExitCode=exit_code,
            dwServiceSpecificExitCode=0,
            dwCheckPoint=0,
            dwWaitHint=wait_hint,
        )
        _advapi32.SetServiceStatus(status_handle, ctypes.byref(st))

    @_LPHANDLER_FUNCTION_EX
    def _ctrl_handler(control: int, _event_type: int, _event_data, _ctx) -> int:
        if control in (1, 5):  # STOP, SHUTDOWN
            _report_status(3, wait_hint=2000)  # SERVICE_STOP_PENDING
            stop_event.set()
            return 0
        return 0

    @_LPSERVICE_MAIN_FUNCTIONW
    def _service_main(_argc: int, _argv) -> None:
        nonlocal status_handle
        status_handle = _advapi32.RegisterServiceCtrlHandlerExW(SERVICE_NAME, _ctrl_handler, None)
        if not status_handle:
            return
        _report_status(2, wait_hint=2000)  # SERVICE_START_PENDING
        _report_status(4)  # SERVICE_RUNNING
        try:
            _serve_pipe_forever(stop_event)
        finally:
            _report_status(1)  # SERVICE_STOPPED

    table = (_SERVICE_TABLE_ENTRYW * 2)(
        _SERVICE_TABLE_ENTRYW(SERVICE_NAME, _service_main),
        _SERVICE_TABLE_ENTRYW(None, _LPSERVICE_MAIN_FUNCTIONW()),
    )
    if not _advapi32.StartServiceCtrlDispatcherW(table):
        return 1
    return 0
