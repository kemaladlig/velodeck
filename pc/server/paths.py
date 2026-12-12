"""Path resolution helpers that work identically in source dev mode and frozen PyInstaller builds."""

from __future__ import annotations

import os
import sys
from pathlib import Path


def is_frozen() -> bool:
    """Return True when running from a packaged PyInstaller binary."""
    return bool(getattr(sys, "frozen", False))


def resource_dir() -> Path:
    """Return directory containing read-only bundled assets (`_MEIPASS` when frozen, `pc/` in dev)."""
    if is_frozen():
        meipass = getattr(sys, "_MEIPASS", None)
        if meipass:
            return Path(meipass).resolve()
        return Path(sys.executable).resolve().parent
    return Path(__file__).resolve().parents[1]


def install_dir() -> Path:
    """Return application install root (directory of VeloDeck.exe when frozen, `pc/` in dev)."""
    if is_frozen():
        return Path(sys.executable).resolve().parent
    return Path(__file__).resolve().parents[1]


def user_data_dir() -> Path:
    """Return writable per-user app data directory (`%LOCALAPPDATA%\\VeloDeck`)."""
    base = Path(os.environ.get("LOCALAPPDATA") or Path.home())
    return base / "VeloDeck"


def bundled_ui_dir() -> Path:
    """Return path to the bundled WebView2 UI assets."""
    res_ui = resource_dir() / "ui"
    if res_ui.is_dir():
        return res_ui
    return install_dir() / "ui"
