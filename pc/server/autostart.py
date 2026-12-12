"""Opt-in Windows per-user startup management via HKCU Run registry key."""

from __future__ import annotations

import sys
import time
from pathlib import Path

from .paths import is_frozen

try:
    import winreg
except ImportError:  # pragma: no cover
    winreg = None  # type: ignore[assignment]

IS_WINDOWS = sys.platform == "win32" and winreg is not None
RUN_KEY_PATH = r"Software\Microsoft\Windows\CurrentVersion\Run"
VALUE_NAME = "VeloDeck"

# build_status() runs at 20 Hz from the dashboard socket; opening the registry
# key 20x/sec on the asyncio loop is wasted work. Cache briefly and invalidate
# whenever set_autostart() changes the value.
_STATUS_CACHE_TTL_S = 5.0
_status_cache: dict[str, object] | None = None
_status_cache_ts: float = 0.0


def _invalidate_status_cache() -> None:
    global _status_cache, _status_cache_ts
    _status_cache = None
    _status_cache_ts = 0.0


def build_autostart_command(minimized: bool = True, pc_dir: Path | None = None) -> str:
    """Build the quoted HKCU Run command preferring frozen VeloDeck.exe or .venv pythonw.exe."""
    flag = " --minimized" if minimized else ""
    if pc_dir is None and is_frozen():
        return f'"{Path(sys.executable).resolve()}"{flag}'
    base_dir = (pc_dir or Path(__file__).resolve().parents[1]).resolve()
    venv_pyw = base_dir / ".venv" / "Scripts" / "pythonw.exe"
    venv_py = base_dir / ".venv" / "Scripts" / "python.exe"
    if venv_pyw.is_file():
        py_exe = venv_pyw
    elif venv_py.is_file():
        py_exe = venv_py
    else:
        py_exe = Path(sys.executable).resolve()

    script_path = base_dir / "velodeck.py"
    return f'"{py_exe}" "{script_path}"{flag}'


def get_autostart_status() -> dict[str, object]:
    """Read current HKCU Run auto-start status without modifying the registry."""
    global _status_cache, _status_cache_ts
    if _status_cache is not None and (time.monotonic() - _status_cache_ts) < _STATUS_CACHE_TTL_S:
        return dict(_status_cache)
    if not IS_WINDOWS:
        result: dict[str, object] = {"supported": False, "enabled": False, "command": ""}
    else:
        try:
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY_PATH, 0, winreg.KEY_READ) as key:
                value, _ = winreg.QueryValueEx(key, VALUE_NAME)
                cmd = str(value or "").strip()
                result = {"supported": True, "enabled": bool(cmd), "command": cmd}
        except FileNotFoundError:
            result = {"supported": True, "enabled": False, "command": ""}
        except OSError:
            result = {"supported": False, "enabled": False, "command": ""}
    _status_cache = dict(result)
    _status_cache_ts = time.monotonic()
    return result


def set_autostart(
    enabled: bool,
    minimized: bool = True,
    pc_dir: Path | None = None,
) -> dict[str, object]:
    """Enable or disable per-user Windows auto-start in HKCU\\...\\Run."""
    _invalidate_status_cache()
    if not IS_WINDOWS:
        return {
            "ok": False,
            "supported": False,
            "enabled": False,
            "command": "",
            "message": "Auto-start is only supported on Windows.",
        }

    try:
        if enabled:
            cmd = build_autostart_command(minimized=minimized, pc_dir=pc_dir)
            with winreg.CreateKeyEx(winreg.HKEY_CURRENT_USER, RUN_KEY_PATH, 0, winreg.KEY_SET_VALUE) as key:
                winreg.SetValueEx(key, VALUE_NAME, 0, winreg.REG_SZ, cmd)
            return {
                "ok": True,
                "supported": True,
                "enabled": True,
                "command": cmd,
                "message": "VeloDeck will start in the system tray at Windows login.",
            }

        try:
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY_PATH, 0, winreg.KEY_SET_VALUE) as key:
                try:
                    winreg.DeleteValue(key, VALUE_NAME)
                except FileNotFoundError:
                    pass
        except FileNotFoundError:
            pass
        return {
            "ok": True,
            "supported": True,
            "enabled": False,
            "command": "",
            "message": "Auto-start at Windows login disabled.",
        }
    except OSError as exc:
        cur = get_autostart_status()
        return {
            "ok": False,
            "supported": bool(cur.get("supported", True)),
            "enabled": bool(cur.get("enabled", False)),
            "command": str(cur.get("command", "")),
            "message": f"Could not update the startup setting: {exc}",
        }
