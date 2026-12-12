"""ADB discovery, USB reverse tunnel setup, and APK installer helper."""

from __future__ import annotations

import io
import os
import re
import shutil
import subprocess
import zipfile
from dataclasses import dataclass
from pathlib import Path, PurePosixPath
from urllib.parse import urlparse

import httpx

from .paths import install_dir, is_frozen, resource_dir, user_data_dir

# Official Google platform-tools build; only this host is trusted for the ADB download.
PLATFORM_TOOLS_URL = "https://dl.google.com/android/repository/platform-tools-latest-windows.zip"
PLATFORM_TOOLS_HOST = "dl.google.com"
MAX_PLATFORM_TOOLS_BYTES = 40 * 1024 * 1024
ADB_NOT_FOUND = "adb.exe not found. Click 'Install ADB' to download Google platform-tools."


@dataclass(frozen=True)
class AdbDevice:
    serial: str
    state: str
    model: str = ""


def bundled_tools_dir() -> Path:
    """Per-user/per-install tools folder used when no system-wide ADB exists."""
    if is_frozen():
        return user_data_dir() / "tools"
    return Path(__file__).resolve().parents[1] / "tools"


def _adb_candidates() -> list[Path]:
    """Well-known ADB locations so a PC without Android Studio on PATH still finds it."""
    env = os.environ
    candidates: list[Path] = [bundled_tools_dir() / "platform-tools" / "adb.exe"]
    for var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        root = env.get(var, "")
        if root:
            candidates.append(Path(root) / "platform-tools" / "adb.exe")
    local_app = env.get("LOCALAPPDATA", "")
    if local_app:
        base = Path(local_app)
        candidates.append(base / "Android" / "Sdk" / "platform-tools" / "adb.exe")
        candidates.append(base / "Microsoft" / "WinGet" / "Links" / "adb.exe")
        winget_pkgs = base / "Microsoft" / "WinGet" / "Packages"
        if winget_pkgs.is_dir():
            candidates.extend(sorted(winget_pkgs.glob("Google.PlatformTools*/platform-tools/adb.exe")))
    user_profile = env.get("USERPROFILE", "")
    if user_profile:
        candidates.append(Path(user_profile) / "scoop" / "shims" / "adb.exe")
    program_data = env.get("ProgramData", "")
    if program_data:
        candidates.append(Path(program_data) / "chocolatey" / "bin" / "adb.exe")
    return candidates


def find_adb_executable() -> str | None:
    on_path = shutil.which("adb")
    if on_path:
        return on_path
    for candidate in _adb_candidates():
        if candidate.is_file():
            return str(candidate)
    return None


def extract_platform_tools(archive_bytes: bytes, tools_dir: Path) -> tuple[bool, str]:
    """Safely unpack only `platform-tools/*` members of the official ZIP into tools_dir."""
    if len(archive_bytes) > MAX_PLATFORM_TOOLS_BYTES:
        return False, "platform-tools download exceeds the size limit."
    try:
        zf = zipfile.ZipFile(io.BytesIO(archive_bytes))
    except zipfile.BadZipFile:
        return False, "platform-tools archive is corrupt."
    root = tools_dir.resolve()
    plan: list[tuple[zipfile.ZipInfo, Path]] = []
    with zf:
        for info in zf.infolist():
            if info.is_dir():
                continue
            norm = info.filename.replace("\\", "/")
            posix = PurePosixPath(norm)
            if norm.startswith("/") or ":" in norm or ".." in posix.parts:
                return False, f"Unsafe archive path: {info.filename}"
            if posix.parts[0] != "platform-tools":
                continue
            dest = (root / Path(*posix.parts)).resolve()
            if not dest.is_relative_to(root):
                return False, f"Unsafe archive path: {info.filename}"
            plan.append((info, dest))
        if not any(dest.name.lower() == "adb.exe" for _, dest in plan):
            return False, "adb.exe is missing from the platform-tools archive."
        for info, dest in plan:
            dest.parent.mkdir(parents=True, exist_ok=True)
            tmp = dest.with_suffix(dest.suffix + ".part")
            tmp.write_bytes(zf.read(info.filename))
            tmp.replace(dest)
    return True, "ADB installed."


def install_platform_tools(tools_dir: Path | None = None) -> tuple[bool, str]:
    """Download Google's official platform-tools into pc/tools (user-triggered, no admin needed)."""
    target = tools_dir or bundled_tools_dir()
    try:
        with httpx.Client(timeout=30.0, follow_redirects=True) as client:
            resp = client.get(PLATFORM_TOOLS_URL)
            resp.raise_for_status()
            final = urlparse(str(resp.url))
            if final.scheme != "https" or (final.hostname or "").lower() != PLATFORM_TOOLS_HOST:
                return False, "Download redirected to an untrusted host."
            data = resp.content
    except Exception as exc:
        return False, f"Could not download platform-tools: {exc}"
    ok, msg = extract_platform_tools(data, target)
    if not ok:
        return False, msg
    return True, f"ADB installed: {target / 'platform-tools' / 'adb.exe'}"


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
        return False, [], ADB_NOT_FOUND
    try:
        proc = subprocess.run(
            [adb, "devices", "-l"],
            capture_output=True,
            text=True,
            timeout=5,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )
        if proc.returncode != 0:
            return True, [], proc.stderr.strip() or "ADB error."
        return True, parse_adb_devices(proc.stdout), ""
    except Exception as exc:
        return True, [], str(exc)


def connect_usb_reverse(port: int = 8765, serial: str | None = None) -> tuple[bool, str]:
    adb = find_adb_executable()
    if not adb:
        return False, ADB_NOT_FOUND
    found, devices, err = list_devices()
    if err:
        return False, err
    authorized = [d for d in devices if d.state == "device"]
    if not authorized:
        if any(d.state == "unauthorized" for d in devices):
            return False, "Accept the USB debugging prompt on the phone."
        return False, "No USB-connected device (USB debugging must be on)."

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
            return False, proc.stderr.strip() or "adb reverse failed."
        model = next((d.model for d in authorized if d.serial == target and d.model), target)
        return True, f"USB bridge ready ({model}, port {port})."
    except Exception as exc:
        return False, str(exc)


def default_apk_path() -> Path:
    pc_dir = Path(__file__).resolve().parents[1]
    repo_root = pc_dir.parent
    candidates = (
        repo_root / "android" / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk",
        install_dir() / "VeloDeck.apk",
        resource_dir() / "VeloDeck.apk",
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
        return False, ADB_NOT_FOUND
    apk = apk_path or default_apk_path()
    if not apk.is_file():
        return False, f"APK has not been built yet: {apk}"
    _, devices, err = list_devices()
    if err:
        return False, err
    authorized = [d for d in devices if d.state == "device"]
    if not authorized:
        return False, "No authorized Android device connected over USB."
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
            return False, out or "APK install failed."
        return True, "VeloDeck APK installed on the phone."
    except Exception as exc:
        return False, str(exc)
