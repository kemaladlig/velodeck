"""ADB discovery, USB reverse tunnel setup, and APK installer helper."""

from __future__ import annotations

import os
import re
import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class AdbDevice:
    serial: str
    state: str
    model: str = ""


def find_adb_executable() -> str | None:
    on_path = shutil.which("adb")
    if on_path:
        return on_path
    local_app = os.environ.get("LOCALAPPDATA", "")
    if local_app:
        sdk_adb = Path(local_app) / "Android" / "Sdk" / "platform-tools" / "adb.exe"
        if sdk_adb.is_file():
            return str(sdk_adb)
    return None


def parse_adb_devices(output: str) -> list[AdbDevice]:
    """Parse `adb devices -l` stdout lines into structured device entries."""
    devices: list[AdbDevice] = []
    for raw_line in output.splitlines():
        line = raw_line.strip()
        if not line or line.startswith("List of devices") or line.startswith("*"):
            continue
        parts = line.split()
        if len(parts) < 2:
            continue
        serial, state = parts[0], parts[1]
        model_match = re.search(r"model:([^\s]+)", line)
        model = model_match.group(1).replace("_", " ") if model_match else ""
        devices.append(AdbDevice(serial=serial, state=state, model=model))
    return devices


def list_devices() -> tuple[bool, list[AdbDevice], str]:
    adb = find_adb_executable()
    if not adb:
        return False, [], "adb.exe bulunamadi."
    try:
        proc = subprocess.run(
            [adb, "devices", "-l"],
            capture_output=True,
            text=True,
            timeout=5,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )
        if proc.returncode != 0:
            return True, [], proc.stderr.strip() or "ADB hatasi."
        return True, parse_adb_devices(proc.stdout), ""
    except Exception as exc:
        return True, [], str(exc)


def connect_usb_reverse(port: int = 8765, serial: str | None = None) -> tuple[bool, str]:
    adb = find_adb_executable()
    if not adb:
        return False, "adb.exe bulunamadi."
    found, devices, err = list_devices()
    if err:
        return False, err
    authorized = [d for d in devices if d.state == "device"]
    if not authorized:
        if any(d.state == "unauthorized" for d in devices):
            return False, "Telefonda USB Hata Ayiklama onay penceresini kabul et."
        return False, "USB ile bagli cihaz yok (USB Hata Ayiklama acik olmali)."

    target = serial or authorized[0].serial
    try:
        proc = subprocess.run(
            [adb, "-s", target, "reverse", f"tcp:{port}", f"tcp:{port}"],
            capture_output=True,
            text=True,
            timeout=5,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )
        if proc.returncode != 0:
            return False, proc.stderr.strip() or "adb reverse basarisiz."
        model = next((d.model for d in authorized if d.serial == target and d.model), target)
        return True, f"USB koprusu hazir ({model}, port {port})."
    except Exception as exc:
        return False, str(exc)


def default_apk_path() -> Path:
    pc_dir = Path(__file__).resolve().parents[1]
    repo_root = pc_dir.parent
    candidates = (
        repo_root / "android" / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk",
        pc_dir / "VeloDeck.apk",
        repo_root / "VeloDeck.apk",
    )
    for candidate in candidates:
        if candidate.is_file():
            return candidate
    return candidates[0]


def install_apk(apk_path: Path | None = None, serial: str | None = None) -> tuple[bool, str]:
    adb = find_adb_executable()
    if not adb:
        return False, "adb.exe bulunamadi."
    apk = apk_path or default_apk_path()
    if not apk.is_file():
        return False, f"APK henuz derlenmemis: {apk}"
    _, devices, err = list_devices()
    if err:
        return False, err
    authorized = [d for d in devices if d.state == "device"]
    if not authorized:
        return False, "USB ile yetkili Android cihaz bagli degil."
    target = serial or authorized[0].serial
    try:
        proc = subprocess.run(
            [adb, "-s", target, "install", "-r", str(apk)],
            capture_output=True,
            text=True,
            timeout=60,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )
        out = (proc.stdout + "\n" + proc.stderr).strip()
        if proc.returncode != 0 or "Failure" in out:
            return False, out or "APK kurulumu basarisiz."
        return True, "VeloDeck APK telefona kuruldu."
    except Exception as exc:
        return False, str(exc)
