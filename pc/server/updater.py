"""On-demand GitHub Releases update checker and safe PC self-updater (installer or dev ZIP)."""

from __future__ import annotations

import hashlib
import io
import re
import subprocess
import sys
import threading
import zipfile
from pathlib import Path, PurePosixPath
from typing import Any, Callable
from urllib.parse import urlparse

import httpx

from .paths import install_dir, is_frozen, user_data_dir
from .version import APP_VERSION, GITHUB_REPO

ALLOWED_DOWNLOAD_HOSTS = frozenset({
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "codeload.github.com",
})

ALLOWED_TOP_FILES = frozenset({
    "velodeck.py",
    "start_velodeck.bat",
    "install.bat",
    "setup.ps1",
    "bootstrap.ps1",
    "requirements.txt",
})

BUNDLE_IGNORED_FILES = frozenset({
    "velodeck.apk",
    "velodeck_kur.bat",
    "velodeck_baslat.bat",
    "oku_beni.txt",
})

MAX_UPDATE_BYTES = 60 * 1024 * 1024
MAX_INSTALLER_BYTES = 250 * 1024 * 1024


def parse_semver(tag: str) -> tuple[int, int, int]:
    """Parse 'v1.2.3' or '1.2.3' into a comparable 3-int tuple."""
    nums = [int(x) for x in re.findall(r"\d+", str(tag or ""))[:3]]
    while len(nums) < 3:
        nums.append(0)
    return nums[0], nums[1], nums[2]


def is_newer_version(latest: str, current: str) -> bool:
    return parse_semver(latest) > parse_semver(current)


def _is_allowed_https_url(url: str) -> bool:
    try:
        parsed = urlparse(url.strip())
    except Exception:
        return False
    host = (parsed.hostname or "").lower()
    return parsed.scheme == "https" and host in ALLOWED_DOWNLOAD_HOSTS


def parse_sha256sums(text: str, filename: str) -> str | None:
    """Extract lowercase SHA-256 hex digest matching filename from a SHA256SUMS.txt listing."""
    target = Path(filename).name.lower()
    if not target:
        return None
    for raw_line in text.splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        match = re.match(r"^([A-Fa-f0-9]{64})\s+[* ]?(.+)$", line)
        if not match:
            continue
        digest, entry_name = match.group(1), match.group(2).strip().strip('"')
        if Path(entry_name.replace("\\", "/")).name.lower() == target:
            return digest.lower()
    return None


def verify_sha256(path: Path, expected_hex: str) -> bool:
    """Return True if path's SHA-256 matches expected_hex (case-insensitive)."""
    expected = expected_hex.strip().lower()
    if not re.fullmatch(r"[0-9a-f]{64}", expected):
        return False
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        while True:
            chunk = fh.read(1024 * 1024)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest().lower() == expected


def check_latest_release(
    repo: str = GITHUB_REPO,
    current_version: str = APP_VERSION,
) -> dict[str, object]:
    """Fetch latest GitHub Release metadata on demand (no background polling)."""
    api_url = f"https://api.github.com/repos/{repo}/releases/latest"
    install_mode = "exe" if is_frozen() else "dev"
    try:
        with httpx.Client(timeout=8.0, follow_redirects=True) as client:
            resp = client.get(
                api_url,
                headers={"Accept": "application/vnd.github+json", "User-Agent": f"VeloDeck/{current_version}"},
            )
            if resp.status_code == 404:
                return {
                    "ok": True,
                    "current_version": current_version,
                    "latest_version": current_version,
                    "update_available": False,
                    "release_url": f"https://github.com/{repo}/releases",
                    "notes": "No release published yet.",
                    "pc_update_url": "",
                    "pc_installer_url": "",
                    "checksums_url": "",
                    "apk_url": "",
                    "install_mode": install_mode,
                }
            resp.raise_for_status()
            data = resp.json()
    except Exception as exc:
        return {
            "ok": False,
            "current_version": current_version,
            "latest_version": current_version,
            "update_available": False,
            "error": f"Update check failed: {exc}",
            "release_url": f"https://github.com/{repo}/releases",
            "notes": "",
            "pc_update_url": "",
            "pc_installer_url": "",
            "checksums_url": "",
            "apk_url": "",
            "install_mode": install_mode,
        }

    tag = str(data.get("tag_name") or current_version).lstrip("vV")
    assets = data.get("assets") if isinstance(data.get("assets"), list) else []
    installer_url = ""
    checksums_url = ""
    paket_url = ""
    delta_url = ""
    apk_url = ""
    for asset in assets:
        if not isinstance(asset, dict):
            continue
        name = str(asset.get("name") or "")
        url = str(asset.get("browser_download_url") or "")
        low = name.lower()
        if low.startswith("velodeck-setup") and low.endswith(".exe") and _is_allowed_https_url(url):
            installer_url = url
        elif low == "sha256sums.txt" and _is_allowed_https_url(url):
            checksums_url = url
        elif ((low.startswith("velodeck-") and low.endswith("-paket.zip")) or low == "velodeck-paket.zip") and _is_allowed_https_url(url):
            paket_url = url
        elif low.startswith("velodeck-pc-update-") and low.endswith(".zip") and _is_allowed_https_url(url):
            delta_url = url
        elif low.endswith(".apk") and _is_allowed_https_url(url):
            apk_url = url

    pc_url = installer_url if is_frozen() else (paket_url or delta_url)

    return {
        "ok": True,
        "current_version": current_version,
        "latest_version": tag,
        "update_available": is_newer_version(tag, current_version),
        "release_url": str(data.get("html_url") or f"https://github.com/{repo}/releases"),
        "notes": str(data.get("body") or "")[:600],
        "pc_update_url": pc_url,
        "pc_installer_url": installer_url,
        "checksums_url": checksums_url,
        "apk_url": apk_url,
        "install_mode": install_mode,
    }


def _safe_rel_member(name: str) -> Path | None:
    """Validate a ZIP member path and return a safe relative path under pc/, or None if disallowed."""
    norm = name.replace("\\", "/").lstrip("/")
    if norm.startswith("pc/"):
        norm = norm[3:]
    if not norm or ":" in norm:
        return None
    posix = PurePosixPath(norm)
    if posix.is_absolute() or ".." in posix.parts:
        return None
    first = posix.parts[0]
    if first in ("server", "ui") and len(posix.parts) >= 2:
        return Path(*posix.parts)
    if len(posix.parts) == 1 and first in ALLOWED_TOP_FILES:
        return Path(first)
    return None


def apply_pc_update_archive(archive_bytes: bytes, pc_dir: Path) -> tuple[bool, str]:
    """Validate and extract a PC delta update ZIP into pc_dir without touching .venv or settings."""
    if len(archive_bytes) > MAX_UPDATE_BYTES:
        return False, "Update package exceeds the allowed size limit."

    try:
        zf = zipfile.ZipFile(io.BytesIO(archive_bytes))
    except zipfile.BadZipFile:
        return False, "Update archive is corrupt or invalid."

    root_resolved = pc_dir.resolve()
    plan: list[tuple[zipfile.ZipInfo, Path]] = []
    with zf:
        for info in zf.infolist():
            if info.is_dir():
                continue
            raw_norm = info.filename.replace("\\", "/")
            raw_posix = PurePosixPath(raw_norm)
            if raw_norm.startswith("/") or ":" in raw_norm or ".." in raw_posix.parts:
                return False, f"Unsafe or disallowed archive path: {info.filename}"
            if len(raw_posix.parts) == 1 and raw_norm.lower() in BUNDLE_IGNORED_FILES:
                continue
            rel = _safe_rel_member(info.filename)
            if rel is None:
                return False, f"Unsafe or disallowed archive path: {info.filename}"
            dest = (root_resolved / rel).resolve()
            if not dest.is_relative_to(root_resolved):
                return False, f"Destination path limit violation: {info.filename}"
            plan.append((info, dest))

        if not plan:
            return False, "No valid files found in the update package."

        for info, dest in plan:
            dest.parent.mkdir(parents=True, exist_ok=True)
            tmp = dest.with_suffix(dest.suffix + ".upd")
            tmp.write_bytes(zf.read(info.filename))
            tmp.replace(dest)

    return True, "Update downloaded. Restart VeloDeck to apply it."


def apply_pc_update(download_url: str, pc_dir: Path | None = None) -> tuple[bool, str]:
    """Download a verified GitHub Release PC update ZIP and extract safely into pc_dir."""
    if not _is_allowed_https_url(download_url):
        return False, "Only GitHub Releases HTTPS URLs are accepted."

    target_dir = pc_dir or Path(__file__).resolve().parents[1]
    try:
        with httpx.Client(timeout=20.0, follow_redirects=True) as client:
            resp = client.get(download_url, headers={"User-Agent": f"VeloDeck/{APP_VERSION}"})
            resp.raise_for_status()
            if not _is_allowed_https_url(str(resp.url)):
                return False, "Redirect target is not a trusted GitHub domain."
            data = resp.content
    except Exception as exc:
        return False, f"Could not download update: {exc}"

    return apply_pc_update_archive(data, target_dir)


def apply_pc_installer_update(
    download_url: str,
    checksums_url: str = "",
    target_dir: Path | None = None,
    on_progress: Callable[[dict[str, Any]], None] | None = None,
    on_ready_to_exit: Callable[[], None] | None = None,
) -> tuple[bool, str]:
    """Stream-download a signed/GitHub-hosted Setup.exe, verify SHA-256, and run silent upgrade."""
    def _emit(state: str, percent: int, message: str, downloaded: int = 0, total: int = 0) -> None:
        if on_progress is not None:
            on_progress(
                {
                    "state": state,
                    "percent": max(0, min(100, int(percent))),
                    "downloaded_bytes": downloaded,
                    "total_bytes": total,
                    "message": message,
                }
            )

    if not _is_allowed_https_url(download_url):
        _emit("error", 0, "Only GitHub Releases HTTPS URLs are accepted.")
        return False, "Only GitHub Releases HTTPS URLs are accepted."

    url_name = Path(urlparse(download_url).path).name
    if not url_name.lower().endswith(".exe"):
        _emit("error", 0, "Installer URL must point to a .exe file.")
        return False, "Installer URL must point to a .exe file."
    safe_name = re.sub(r"[^A-Za-z0-9._-]", "_", url_name) or "VeloDeck-Setup.exe"

    updates_dir = user_data_dir() / "updates"
    updates_dir.mkdir(parents=True, exist_ok=True)
    final_exe = updates_dir / safe_name
    part_exe = updates_dir / f"{safe_name}.part"

    _emit("downloading", 0, "Connecting to GitHub Releases...")
    try:
        with httpx.Client(timeout=60.0, follow_redirects=True) as client:
            with client.stream("GET", download_url, headers={"User-Agent": f"VeloDeck/{APP_VERSION}"}) as resp:
                resp.raise_for_status()
                if not _is_allowed_https_url(str(resp.url)):
                    _emit("error", 0, "Redirect target is not a trusted GitHub domain.")
                    return False, "Redirect target is not a trusted GitHub domain."
                total = int(resp.headers.get("content-length") or 0)
                if total > MAX_INSTALLER_BYTES:
                    _emit("error", 0, "Installer exceeds the allowed size limit.")
                    return False, "Installer exceeds the allowed size limit."
                downloaded = 0
                last_pct = -1
                with open(part_exe, "wb") as fh:
                    for chunk in resp.iter_bytes(chunk_size=128 * 1024):
                        if not chunk:
                            continue
                        downloaded += len(chunk)
                        if downloaded > MAX_INSTALLER_BYTES:
                            raise ValueError("Installer exceeds the allowed size limit.")
                        fh.write(chunk)
                        pct = int(downloaded * 100 / total) if total > 0 else 0
                        if pct != last_pct:
                            last_pct = pct
                            mb = downloaded / (1024 * 1024)
                            msg = f"Downloading installer ({pct}% · {mb:.1f} MB)..." if total > 0 else f"Downloading installer ({mb:.1f} MB)..."
                            _emit("downloading", pct, msg, downloaded, total)
        part_exe.replace(final_exe)
    except Exception as exc:
        try:
            part_exe.unlink(missing_ok=True)
        except Exception:
            pass
        err_msg = f"Could not download installer: {exc}"
        _emit("error", 0, err_msg)
        return False, err_msg

    if checksums_url and _is_allowed_https_url(checksums_url):
        _emit("verifying", 100, "Verifying SHA-256 checksum...")
        try:
            with httpx.Client(timeout=15.0, follow_redirects=True) as client:
                chk_resp = client.get(checksums_url, headers={"User-Agent": f"VeloDeck/{APP_VERSION}"})
                chk_resp.raise_for_status()
                if _is_allowed_https_url(str(chk_resp.url)):
                    expected_hex = parse_sha256sums(chk_resp.text, safe_name)
                    if expected_hex and not verify_sha256(final_exe, expected_hex):
                        try:
                            final_exe.unlink(missing_ok=True)
                        except Exception:
                            pass
                        _emit("error", 0, "Installer SHA-256 verification failed.")
                        return False, "Installer SHA-256 verification failed."
        except Exception as exc:
            _emit("error", 0, f"Checksum download failed: {exc}")
            return False, f"Checksum download failed: {exc}"

    dest = (target_dir or install_dir()).resolve()
    cmd = [
        str(final_exe),
        "/SILENT",
        "/NORESTART",
        "/CLOSEAPPLICATIONS",
        "/RESTARTAPPLICATIONS",
        f"/DIR={dest}",
    ]
    creationflags = 0
    if sys.platform == "win32":
        creationflags = getattr(subprocess, "DETACHED_PROCESS", 0) | getattr(subprocess, "CREATE_NEW_PROCESS_GROUP", 0)

    _emit("launching", 100, "Starting VeloDeck Setup and restarting...")
    try:
        subprocess.Popen(cmd, creationflags=creationflags, close_fds=True)
    except Exception as exc:
        err_msg = f"Could not launch installer: {exc}"
        _emit("error", 0, err_msg)
        return False, err_msg

    if on_ready_to_exit is not None:
        threading.Timer(0.6, on_ready_to_exit).start()
    return True, "Installer launched. VeloDeck will close and restart shortly."
