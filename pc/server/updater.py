"""On-demand GitHub Releases update checker and safe PC delta self-updater."""

from __future__ import annotations

import io
import re
import zipfile
from pathlib import Path, PurePosixPath
from urllib.parse import urlparse

import httpx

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


def check_latest_release(
    repo: str = GITHUB_REPO,
    current_version: str = APP_VERSION,
) -> dict[str, object]:
    """Fetch latest GitHub Release metadata on demand (no background polling)."""
    api_url = f"https://api.github.com/repos/{repo}/releases/latest"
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
                    "notes": "Henüz yayınlanmış sürüm yok.",
                    "pc_update_url": "",
                    "apk_url": "",
                }
            resp.raise_for_status()
            data = resp.json()
    except Exception as exc:
        return {
            "ok": False,
            "current_version": current_version,
            "latest_version": current_version,
            "update_available": False,
            "error": f"Güncelleme kontrolü başarısız: {exc}",
            "release_url": f"https://github.com/{repo}/releases",
            "notes": "",
            "pc_update_url": "",
            "apk_url": "",
        }

    tag = str(data.get("tag_name") or current_version).lstrip("vV")
    assets = data.get("assets") if isinstance(data.get("assets"), list) else []
    paket_url = ""
    delta_url = ""
    apk_url = ""
    for asset in assets:
        if not isinstance(asset, dict):
            continue
        name = str(asset.get("name") or "")
        url = str(asset.get("browser_download_url") or "")
        low = name.lower()
        if ((low.startswith("velodeck-") and low.endswith("-paket.zip")) or low == "velodeck-paket.zip") and _is_allowed_https_url(url):
            paket_url = url
        elif low.startswith("velodeck-pc-update-") and low.endswith(".zip") and _is_allowed_https_url(url):
            delta_url = url
        elif low.endswith(".apk") and _is_allowed_https_url(url):
            apk_url = url

    pc_url = paket_url or delta_url

    return {
        "ok": True,
        "current_version": current_version,
        "latest_version": tag,
        "update_available": is_newer_version(tag, current_version),
        "release_url": str(data.get("html_url") or f"https://github.com/{repo}/releases"),
        "notes": str(data.get("body") or "")[:600],
        "pc_update_url": pc_url,
        "apk_url": apk_url,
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
        return False, "Güncelleme paketi izin verilen boyut sınırını aşıyor."

    try:
        zf = zipfile.ZipFile(io.BytesIO(archive_bytes))
    except zipfile.BadZipFile:
        return False, "Güncelleme arşivi bozuk veya geçersiz."

    root_resolved = pc_dir.resolve()
    plan: list[tuple[zipfile.ZipInfo, Path]] = []
    with zf:
        for info in zf.infolist():
            if info.is_dir():
                continue
            raw_norm = info.filename.replace("\\", "/")
            raw_posix = PurePosixPath(raw_norm)
            if raw_norm.startswith("/") or ":" in raw_norm or ".." in raw_posix.parts:
                return False, f"Güvensiz veya izin verilmeyen arşiv yolu: {info.filename}"
            if len(raw_posix.parts) == 1 and raw_norm.lower() in BUNDLE_IGNORED_FILES:
                continue
            rel = _safe_rel_member(info.filename)
            if rel is None:
                return False, f"Güvensiz veya izin verilmeyen arşiv yolu: {info.filename}"
            dest = (root_resolved / rel).resolve()
            if not dest.is_relative_to(root_resolved):
                return False, f"Hedef yol sınırı ihlali: {info.filename}"
            plan.append((info, dest))

        if not plan:
            return False, "Güncelleme paketinde geçerli dosya bulunamadı."

        for info, dest in plan:
            dest.parent.mkdir(parents=True, exist_ok=True)
            tmp = dest.with_suffix(dest.suffix + ".upd")
            tmp.write_bytes(zf.read(info.filename))
            tmp.replace(dest)

    return True, "Güncelleme indirildi. Uygulamak için VeloDeck'i yeniden başlatın."


def apply_pc_update(download_url: str, pc_dir: Path | None = None) -> tuple[bool, str]:
    """Download a verified GitHub Release PC update ZIP and extract safely into pc_dir."""
    if not _is_allowed_https_url(download_url):
        return False, "Yalnızca GitHub Releases HTTPS bağlantıları kabul edilir."

    target_dir = pc_dir or Path(__file__).resolve().parents[1]
    try:
        with httpx.Client(timeout=20.0, follow_redirects=True) as client:
            resp = client.get(download_url, headers={"User-Agent": f"VeloDeck/{APP_VERSION}"})
            resp.raise_for_status()
            if not _is_allowed_https_url(str(resp.url)):
                return False, "Yönlendirme adresi güvenilir GitHub alan adına ait değil."
            data = resp.content
    except Exception as exc:
        return False, f"Güncelleme indirilemedi: {exc}"

    return apply_pc_update_archive(data, target_dir)
