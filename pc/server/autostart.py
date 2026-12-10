"""Opt-in Windows per-user startup management via HKCU Run registry key."""

from __future__ import annotations

import sys
from pathlib import Path

try:
    import winreg
except ImportError:  # pragma: no cover
    winreg = None  # type: ignore[assignment]

IS_WINDOWS = sys.platform == "win32" and winreg is not None
RUN_KEY_PATH = r"Software\Microsoft\Windows\CurrentVersion\Run"
VALUE_NAME = "VeloDeck"


def build_autostart_command(minimized: bool = True, pc_dir: Path | None = None) -> str:
    """Build the quoted HKCU Run command preferring .venv pythonw.exe."""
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
    flag = " --minimized" if minimized else ""
    return f'"{py_exe}" "{script_path}"{flag}'


def get_autostart_status() -> dict[str, object]:
    """Read current HKCU Run auto-start status without modifying the registry."""
    if not IS_WINDOWS:
        return {"supported": False, "enabled": False, "command": ""}
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY_PATH, 0, winreg.KEY_READ) as key:
            value, _ = winreg.QueryValueEx(key, VALUE_NAME)
            cmd = str(value or "").strip()
            return {"supported": True, "enabled": bool(cmd), "command": cmd}
    except FileNotFoundError:
        return {"supported": True, "enabled": False, "command": ""}
    except OSError:
        return {"supported": False, "enabled": False, "command": ""}


def set_autostart(
    enabled: bool,
    minimized: bool = True,
    pc_dir: Path | None = None,
) -> dict[str, object]:
    """Enable or disable per-user Windows auto-start in HKCU\\...\\Run."""
    if not IS_WINDOWS:
        return {
            "ok": False,
            "supported": False,
            "enabled": False,
            "command": "",
            "message": "Windows dışında otomatik başlatma desteklenmiyor.",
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
                "message": "VeloDeck Windows açılışında sistem tepsisinde başlayacak.",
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
            "message": "Windows açılışında otomatik başlatma kapatıldı.",
        }
    except OSError as exc:
        cur = get_autostart_status()
        return {
            "ok": False,
            "supported": bool(cur.get("supported", True)),
            "enabled": bool(cur.get("enabled", False)),
            "command": str(cur.get("command", "")),
            "message": f"Başlangıç ayarı güncellenemedi: {exc}",
        }
