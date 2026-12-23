"""YouTube playlist & single-track sync engine powered by external yt-dlp + ffmpeg."""

from __future__ import annotations

import json
import os
import re
import secrets
import shutil
import subprocess
import threading
import time
import unicodedata
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Callable
from urllib.parse import parse_qs, urlparse

from .adb_bridge import bundled_tools_dir
from .file_engine import sanitize_filename
from .paths import user_data_dir

ALLOWED_YOUTUBE_HOSTS = frozenset(
    {
        "youtube.com",
        "www.youtube.com",
        "m.youtube.com",
        "music.youtube.com",
        "youtu.be",
    }
)
VALID_AUDIO_FORMATS = ("mp3", "m4a", "opus")
AUDIO_EXTENSIONS = frozenset({".mp3", ".m4a", ".opus", ".webm", ".flac"})

_PLAYLIST_ID_RE = re.compile(r"^[A-Za-z0-9_-]{10,64}$")
_VIDEO_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
_EMBEDDED_YT_ID_RE = re.compile(rb"(?:youtube\.com/watch\?v=|youtu\.be/)([A-Za-z0-9_-]{11})")
_INDEX_PREFIX_RE = re.compile(r"^(?:\d{1,4}|NA)\s*-\s*", re.IGNORECASE)
_NOISE_TAG_RE = re.compile(
    r"[\(\[](?:official\s*(?:music\s*|lyric\s*)?video|official\s*audio|lyric\s*video|lyrics?|audio|video|hd|4k|hq|mv)[\)\]]",
    re.IGNORECASE,
)
_NON_WORD_RE = re.compile(r"[^\w\s]+", re.UNICODE)
_MULTI_SPACE_RE = re.compile(r"\s+")
_PROGRESS_RE = re.compile(r"^VDPROG\|([^|]*)\|([^|]*)\|([^|]*)\|([^|]*)\|([^|]*)\|(.*)$")
_NUMERIC_PCT_RE = re.compile(r"(\d+(?:\.\d+)?)")
_TEMP_ARTIFACT_EXTS = frozenset({".jpg", ".jpeg", ".webp", ".png", ".part", ".ytdl", ".temp"})
_UNAVAILABLE_TITLES = frozenset({"[private video]", "[deleted video]", "[unavailable]"})
_META_SCAN_BYTES = 262_144
_MAX_LOGS = 80
_CREATE_NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)
_DEFAULT_PHONE_ROOT = "/storage/emulated/0"


def default_playlists_path() -> Path:
    return user_data_dir() / "playlists.json"


def default_music_dir() -> Path:
    home = Path.home()
    music = home / "Music"
    return music if music.is_dir() else home


def list_music_subdirs() -> list[dict[str, str]]:
    """Return Music root and immediate subfolders for quick folder selection."""
    root = default_music_dir()
    items: list[dict[str, str]] = [{"label": root.name or str(root), "path": str(root)}]
    if root.is_dir():
        try:
            for child in sorted(root.iterdir(), key=lambda p: p.name.casefold()):
                if child.is_dir() and not child.name.startswith("."):
                    items.append({"label": child.name, "path": str(child)})
        except OSError:
            pass
    return items[:40]


def _ytdlp_candidates() -> list[Path]:
    env = os.environ
    candidates: list[Path] = [bundled_tools_dir() / "yt-dlp.exe"]
    local_app = env.get("LOCALAPPDATA", "")
    if local_app:
        base = Path(local_app)
        py_root = base / "Programs" / "Python"
        if py_root.is_dir():
            candidates.extend(sorted(py_root.glob("Python*/Scripts/yt-dlp.exe"), reverse=True))
        candidates.append(base / "Microsoft" / "WinGet" / "Links" / "yt-dlp.exe")
        winget_pkgs = base / "Microsoft" / "WinGet" / "Packages"
        if winget_pkgs.is_dir():
            candidates.extend(sorted(winget_pkgs.glob("yt-dlp.yt-dlp*/yt-dlp.exe")))
    user_profile = env.get("USERPROFILE", "")
    if user_profile:
        candidates.append(Path(user_profile) / "scoop" / "shims" / "yt-dlp.exe")
    prog_data = env.get("ProgramData", "")
    if prog_data:
        candidates.append(Path(prog_data) / "chocolatey" / "bin" / "yt-dlp.exe")
    return candidates


def _ffmpeg_candidates() -> list[Path]:
    env = os.environ
    candidates: list[Path] = [
        bundled_tools_dir() / "ffmpeg.exe",
        bundled_tools_dir() / "ffmpeg" / "bin" / "ffmpeg.exe",
        Path(r"C:\Program Files\ffmpeg\ffmpeg.exe"),
        Path(r"C:\Program Files\ffmpeg\bin\ffmpeg.exe"),
    ]
    local_app = env.get("LOCALAPPDATA", "")
    if local_app:
        base = Path(local_app)
        candidates.append(base / "Microsoft" / "WinGet" / "Links" / "ffmpeg.exe")
        winget_pkgs = base / "Microsoft" / "WinGet" / "Packages"
        if winget_pkgs.is_dir():
            candidates.extend(sorted(winget_pkgs.glob("Gyan.FFmpeg*/**/ffmpeg.exe")))
    user_profile = env.get("USERPROFILE", "")
    if user_profile:
        candidates.append(Path(user_profile) / "scoop" / "shims" / "ffmpeg.exe")
    prog_data = env.get("ProgramData", "")
    if prog_data:
        candidates.append(Path(prog_data) / "chocolatey" / "bin" / "ffmpeg.exe")
    return candidates


def _find_tool(name: str, extra_candidates: list[Path]) -> str | None:
    on_path = shutil.which(name)
    if on_path:
        return on_path
    for candidate in extra_candidates:
        if candidate.is_file():
            return str(candidate)
    return None


def find_ytdlp_executable() -> str | None:
    return _find_tool("yt-dlp", _ytdlp_candidates())


def find_ffmpeg_executable() -> str | None:
    return _find_tool("ffmpeg", _ffmpeg_candidates())


def find_node_executable() -> str | None:
    return shutil.which("node")


def get_tool_status() -> dict[str, Any]:
    ytdlp = find_ytdlp_executable()
    ffmpeg = find_ffmpeg_executable()
    node = find_node_executable()
    return {
        "ytdlp_ready": bool(ytdlp),
        "ytdlp_path": ytdlp or "",
        "ffmpeg_ready": bool(ffmpeg),
        "ffmpeg_path": ffmpeg or "",
        "node_ready": bool(node),
    }


def _extract_video_id_from_parsed(parsed: Any, query: dict[str, list[str]]) -> str:
    host = (parsed.hostname or "").lower()
    if host == "youtu.be":
        seg = parsed.path.strip("/").split("/", 1)[0]
        return seg if _VIDEO_ID_RE.match(seg) else ""
    v_vals = query.get("v") or []
    if v_vals and _VIDEO_ID_RE.match(v_vals[0]):
        return v_vals[0]
    parts = [p for p in parsed.path.split("/") if p]
    if len(parts) >= 2 and parts[0] in ("shorts", "live", "embed") and _VIDEO_ID_RE.match(parts[1]):
        return parts[1]
    return ""


def parse_youtube_url(raw_url: str, mode: str = "auto") -> dict[str, str]:
    """Validate and normalize a YouTube playlist or single-track URL."""
    url = (raw_url or "").strip()
    if not url:
        raise ValueError("URL cannot be empty.")
    if url.startswith("-") or any(ord(ch) < 32 for ch in url):
        raise ValueError("Invalid URL.")
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https"):
        raise ValueError("Only http/https YouTube URLs are allowed.")
    host = (parsed.hostname or "").lower()
    if host not in ALLOWED_YOUTUBE_HOSTS:
        raise ValueError("Only YouTube or YouTube Music URLs are supported.")

    query = parse_qs(parsed.query)
    list_vals = query.get("list") or []
    playlist_id = list_vals[0] if list_vals and _PLAYLIST_ID_RE.match(list_vals[0]) else ""
    video_id = _extract_video_id_from_parsed(parsed, query)

    if mode == "playlist":
        if not playlist_id:
            if video_id:
                raise ValueError("This looks like a single song link. Use 'Quick Add Track' instead.")
            raise ValueError("No valid YouTube playlist ID (?list=...) found in URL.")
        return {
            "kind": "playlist",
            "id": playlist_id,
            "url": f"https://www.youtube.com/playlist?list={playlist_id}",
        }

    if mode == "track":
        if not video_id:
            if playlist_id:
                raise ValueError("This is a playlist URL. Add it in the Playlists section instead.")
            raise ValueError("No valid YouTube video ID found in URL.")
        return {
            "kind": "track",
            "id": video_id,
            "url": f"https://www.youtube.com/watch?v={video_id}",
        }

    if playlist_id:
        return {
            "kind": "playlist",
            "id": playlist_id,
            "url": f"https://www.youtube.com/playlist?list={playlist_id}",
        }
    if video_id:
        return {
            "kind": "track",
            "id": video_id,
            "url": f"https://www.youtube.com/watch?v={video_id}",
        }
    raise ValueError("Could not recognize a YouTube playlist or video ID in URL.")


def normalize_phone_dir(raw_dir: str) -> str:
    """Normalize a phone target directory under /storage/emulated/0."""
    cleaned = (raw_dir or "").strip().replace("\\", "/")
    if not cleaned:
        return f"{_DEFAULT_PHONE_ROOT}/Music"
    parts: list[str] = []
    if cleaned.startswith("/"):
        norm = cleaned.rstrip("/")
        if not norm.startswith(_DEFAULT_PHONE_ROOT):
            raise ValueError(f"Phone folder must be inside {_DEFAULT_PHONE_ROOT}.")
        rel = norm[len(_DEFAULT_PHONE_ROOT) :].strip("/")
        raw_parts = rel.split("/") if rel else []
    else:
        raw_parts = cleaned.strip("/").split("/")
    for part in raw_parts:
        if not part or part == ".":
            continue
        if part == "..":
            raise ValueError("Phone folder path cannot contain '..'.")
        parts.append(part)
    if not parts:
        return _DEFAULT_PHONE_ROOT
    return f"{_DEFAULT_PHONE_ROOT}/" + "/".join(parts)


def validate_local_dir(raw_dir: str) -> Path:
    """Resolve and validate a local PC music folder (rejecting UNC/empty/file paths)."""
    text = (raw_dir or "").strip()
    if not text:
        raise ValueError("Local PC folder cannot be empty.")
    if text.startswith("\\\\"):
        raise ValueError("Network UNC paths are not supported as sync targets.")
    target = Path(text).expanduser().resolve()
    if target.exists() and not target.is_dir():
        raise ValueError(f"Path is not a folder: {target}")
    return target


def strip_index_prefix(filename: str) -> str:
    """Remove leading playlist index prefix (`01 - `, `001 - `, `NA - `) from a filename."""
    p = Path(filename)
    stem = _INDEX_PREFIX_RE.sub("", p.stem).strip()
    return f"{stem}{p.suffix}" if stem else filename


def normalize_title(raw: str, is_filename: bool = False) -> str:
    """Normalize track title or filename for fallback duplicate/match comparisons."""
    text = Path(raw).stem if is_filename else (raw or "")
    text = _INDEX_PREFIX_RE.sub("", text)
    text = _NOISE_TAG_RE.sub(" ", text)
    # Normalize Turkish dotted I before folding case
    text = text.replace("İ", "i").replace("ı", "i")
    text = unicodedata.normalize("NFKD", text)
    text = "".join(ch for ch in text if not unicodedata.combining(ch))
    text = text.casefold()
    text = _NON_WORD_RE.sub(" ", text)
    return _MULTI_SPACE_RE.sub(" ", text).strip()


def extract_youtube_id(file_path: Path) -> str | None:
    """Read embedded YouTube video ID from ID3/MP4 metadata without external tools."""
    try:
        size = file_path.stat().st_size
        with file_path.open("rb") as fp:
            head = fp.read(_META_SCAN_BYTES)
            match = _EMBEDDED_YT_ID_RE.search(head)
            if match:
                return match.group(1).decode("ascii")
            if size > _META_SCAN_BYTES:
                fp.seek(max(0, size - _META_SCAN_BYTES))
                tail = fp.read(_META_SCAN_BYTES)
                match = _EMBEDDED_YT_ID_RE.search(tail)
                if match:
                    return match.group(1).decode("ascii")
    except OSError:
        return None
    return None


def index_pad_width(total_items: int) -> int:
    return max(2, len(str(max(total_items, 1))))


def format_track_filename(index: int, base_name: str, ext: str, pad: int) -> str:
    """Build a deterministic zero-padded track filename safe on Windows and Android."""
    prefix = f"{str(index).zfill(pad)} - "
    cleaned_base = _INDEX_PREFIX_RE.sub("", base_name).strip()
    # Replace path separators before sanitize_filename so titles like "A / B" aren't truncated.
    cleaned_base = cleaned_base.replace("/", "_").replace("\\", "_")
    cleaned_ext = ext if ext.startswith(".") else f".{ext}" if ext else ""
    max_stem_len = max(20, 175 - len(prefix) - len(cleaned_ext))
    safe_stem = sanitize_filename(f"{cleaned_base}{cleaned_ext}")
    stem_only = Path(safe_stem).stem[:max_stem_len].rstrip(". ")
    if not stem_only:
        stem_only = f"track_{index}"
    return f"{prefix}{stem_only}{cleaned_ext}"


def sanitize_playlist_m3u_name(title: str) -> str:
    clean = sanitize_filename(f"{title.strip() or 'playlist'}.m3u8")
    if not clean.lower().endswith(".m3u8"):
        clean = f"{Path(clean).stem}.m3u8"
    return clean


def _choose_canonical_file(files: list[Path], target_index: int, pad: int) -> Path:
    desired_prefix = f"{str(target_index).zfill(pad)} - "
    for f in files:
        if f.name.startswith(desired_prefix):
            return f
    numbered = [f for f in files if re.match(r"^\d{1,4}\s*-\s*", f.name)]
    if numbered:
        return sorted(numbered, key=lambda p: p.name.casefold())[0]
    return sorted(files, key=lambda p: p.name.casefold())[0]


def scan_local_audio_files(local_dir: Path) -> list[Path]:
    if not local_dir.is_dir():
        return []
    files: list[Path] = []
    try:
        for entry in os.scandir(local_dir):
            if entry.is_file(follow_symlinks=False):
                p = Path(entry.path)
                if p.suffix.lower() in AUDIO_EXTENSIONS:
                    files.append(p)
    except OSError:
        return []
    files.sort(key=lambda p: p.name.casefold())
    return files


def build_scan_report(
    playlist_meta: dict[str, Any],
    local_dir: Path,
    sync_order: bool = True,
) -> dict[str, Any]:
    """Compare a YouTube playlist dump against local audio files."""
    entries_raw = playlist_meta.get("entries") or []
    entries = [e for e in entries_raw if isinstance(e, dict)]
    total = len(entries)
    pad = index_pad_width(total)

    local_files = scan_local_audio_files(local_dir)
    local_by_id: dict[str, list[Path]] = {}
    local_no_id: list[Path] = []
    for f in local_files:
        vid = extract_youtube_id(f)
        if vid:
            local_by_id.setdefault(vid, []).append(f)
        else:
            local_no_id.append(f)

    duplicates: list[dict[str, Any]] = []
    for vid, files in sorted(local_by_id.items()):
        if len(files) > 1:
            duplicates.append({"id": vid, "files": [f.name for f in sorted(files, key=lambda p: p.name.casefold())]})

    no_id_norm: list[tuple[Path, str]] = [(f, normalize_title(f.name, is_filename=True)) for f in local_no_id]
    used_no_id: set[Path] = set()
    playlist_ids: set[str] = set()

    items: list[dict[str, Any]] = []
    matched_count = 0
    missing_count = 0
    unavailable_count = 0
    order_mismatch_count = 0
    renames_needed: list[dict[str, str]] = []

    for idx, entry in enumerate(entries, start=1):
        vid = str(entry.get("id") or "").strip()
        raw_title = str(entry.get("title") or "").strip()
        entry_url = str(entry.get("url") or "").strip()
        if vid:
            playlist_ids.add(vid)

        if not vid or raw_title.casefold() in _UNAVAILABLE_TITLES or (not entry_url and not raw_title):
            unavailable_count += 1
            items.append(
                {
                    "index": idx,
                    "id": vid,
                    "title": raw_title or f"Unavailable track #{idx}",
                    "status": "unavailable",
                    "matched_file": "",
                    "matched_by": "",
                    "target_name": "",
                    "needs_rename": False,
                }
            )
            continue

        display_title = raw_title or f"Track #{idx} ({vid})"
        canonical: Path | None = None
        matched_by = ""

        if vid in local_by_id:
            canonical = _choose_canonical_file(local_by_id[vid], idx, pad)
            matched_by = "id"
        elif raw_title:
            norm_target = normalize_title(raw_title, is_filename=False)
            if norm_target:
                for cand, cand_norm in no_id_norm:
                    if cand not in used_no_id and cand_norm == norm_target:
                        canonical = cand
                        matched_by = "title"
                        used_no_id.add(cand)
                        break

        if canonical is None:
            missing_count += 1
            items.append(
                {
                    "index": idx,
                    "id": vid,
                    "title": display_title,
                    "status": "missing",
                    "matched_file": "",
                    "matched_by": "",
                    "target_name": format_track_filename(idx, display_title, ".mp3", pad) if sync_order else "",
                    "needs_rename": False,
                }
            )
            continue

        matched_count += 1
        target_name = canonical.name
        needs_rename = False
        if sync_order:
            target_name = format_track_filename(idx, canonical.stem, canonical.suffix, pad)
            # Only compare exact expected prefix to keep existing titles stable while fixing order/padding.
            expected_prefix = f"{str(idx).zfill(pad)} - "
            if not canonical.name.startswith(expected_prefix):
                needs_rename = True
                order_mismatch_count += 1
                renames_needed.append(
                    {
                        "from": canonical.name,
                        "to": target_name,
                        "id": vid,
                    }
                )
            else:
                target_name = canonical.name

        items.append(
            {
                "index": idx,
                "id": vid,
                "title": display_title,
                "status": "present",
                "matched_file": canonical.name,
                "matched_by": matched_by,
                "target_name": target_name,
                "needs_rename": needs_rename,
            }
        )

    extra_local: list[dict[str, str]] = []
    for vid, files in sorted(local_by_id.items()):
        if vid not in playlist_ids:
            for f in files:
                extra_local.append({"name": f.name, "id": vid, "reason": "not_in_playlist"})
    for f in local_no_id:
        if f not in used_no_id:
            extra_local.append({"name": f.name, "id": "", "reason": "no_embedded_id"})

    title = str(playlist_meta.get("title") or "playlist").strip() or "playlist"
    return {
        "title": title,
        "playlist_id": str(playlist_meta.get("id") or ""),
        "local_dir": str(local_dir),
        "dir_exists": local_dir.is_dir(),
        "total": total,
        "pad": pad,
        "local_count": len(local_files),
        "matched_count": matched_count,
        "missing_count": missing_count,
        "unavailable_count": unavailable_count,
        "order_mismatch_count": order_mismatch_count,
        "duplicate_count": len(duplicates),
        "extra_count": len(extra_local),
        "duplicates": duplicates,
        "extra_local": extra_local,
        "renames_needed": renames_needed,
        "items": items,
        "m3u8_name": sanitize_playlist_m3u_name(title),
        "scanned_at": int(time.time()),
    }


def reorder_local_files(local_dir: Path, rename_pairs: list[tuple[str, str]]) -> dict[str, Any]:
    """Perform collision-free two-phase renames inside local_dir only."""
    root = local_dir.resolve()
    if not root.is_dir():
        return {"ok": False, "renamed": 0, "error": f"Folder does not exist: {root}"}

    plan: list[tuple[Path, Path]] = []
    reserved_targets: set[str] = set()
    used_sources: set[str] = set()

    for src_name, raw_target in rename_pairs:
        src = (root / src_name).resolve()
        if not src.is_relative_to(root) or not src.is_file():
            continue
        src_key = src.name.casefold()
        if src_key in used_sources:
            continue
        target_name = sanitize_filename(raw_target)
        cand = (root / target_name).resolve()
        if not cand.is_relative_to(root):
            continue
        if cand.name.casefold() == src_key:
            reserved_targets.add(cand.name.casefold())
            used_sources.add(src_key)
            continue

        # Disambiguate if two playlist rows map to the same target filename.
        base_stem = cand.stem
        suffix = cand.suffix
        idx = 2
        while cand.name.casefold() in reserved_targets:
            cand = (root / f"{base_stem} ({idx}){suffix}").resolve()
            idx += 1
        reserved_targets.add(cand.name.casefold())
        used_sources.add(src_key)
        plan.append((src, cand))

    if not plan:
        return {"ok": True, "renamed": 0, "error": ""}

    # Avoid clobbering unrelated files that aren't part of the rename set.
    existing_non_moving = {
        p.name.casefold()
        for p in scan_local_audio_files(root)
        if p.name.casefold() not in used_sources
    }
    adjusted_plan: list[tuple[Path, Path]] = []
    taken = set(existing_non_moving)
    for src, dst in plan:
        final_dst = dst
        if final_dst.name.casefold() in taken:
            stem = final_dst.stem
            suf = final_dst.suffix
            counter = 2
            while (root / f"{stem} ({counter}){suf}").name.casefold() in taken:
                counter += 1
            final_dst = root / f"{stem} ({counter}){suf}"
        taken.add(final_dst.name.casefold())
        adjusted_plan.append((src, final_dst))

    token = secrets.token_hex(4)
    staged: list[tuple[Path, Path, Path]] = []
    try:
        for i, (src, dst) in enumerate(adjusted_plan):
            tmp = root / f".vd_tmp_{token}_{i}{src.suffix}"
            src.replace(tmp)
            staged.append((src, tmp, dst))
    except OSError as exc:
        for src, tmp, _dst in reversed(staged):
            try:
                tmp.replace(src)
            except OSError:
                pass
        return {"ok": False, "renamed": 0, "error": f"Failed during staging rename: {exc}"}

    completed: list[tuple[Path, Path]] = []
    try:
        for src, tmp, dst in staged:
            tmp.replace(dst)
            completed.append((src, dst))
    except OSError as exc:
        # Roll back files that already moved and restore remaining staged temp files.
        for src, dst in reversed(completed):
            try:
                dst.replace(src)
            except OSError:
                pass
        for src, tmp, _dst in staged[len(completed) :]:
            try:
                tmp.replace(src)
            except OSError:
                pass
        return {"ok": False, "renamed": 0, "error": f"Failed during final rename: {exc}"}

    return {"ok": True, "renamed": len(completed), "error": ""}


def write_m3u8_file(local_dir: Path, playlist_title: str, ordered_filenames: list[str]) -> Path:
    """Write a relative UTF-8 .m3u8 playlist file inside local_dir."""
    local_dir.mkdir(parents=True, exist_ok=True)
    m3u_path = local_dir / sanitize_playlist_m3u_name(playlist_title)
    lines = ["#EXTM3U", f"#PLAYLIST:{playlist_title.strip() or 'Playlist'}"]
    for name in ordered_filenames:
        if name:
            lines.append(name)
    tmp = m3u_path.with_suffix(".m3u8.tmp")
    tmp.write_text("\n".join(lines) + "\n", encoding="utf-8")
    tmp.replace(m3u_path)
    return m3u_path


def compute_phone_sync_plan(
    local_dir: Path,
    phone_entries: list[dict[str, Any]],
    skip_renamed_matches: bool = True,
    m3u8_name: str = "",
) -> dict[str, Any]:
    """Compare PC audio files (+ optional .m3u8) with a phone folder listing."""
    raw_pc_audio = scan_local_audio_files(local_dir)
    # Deduplicate PC files sharing the same embedded YouTube ID so duplicates never sync to phone.
    audio_by_id: dict[str, list[Path]] = {}
    pc_no_id: list[Path] = []
    for f in raw_pc_audio:
        vid = extract_youtube_id(f)
        if vid:
            audio_by_id.setdefault(vid, []).append(f)
        else:
            pc_no_id.append(f)

    pc_files: list[Path] = []
    skipped_local_dupes: list[str] = []
    for _vid, group in audio_by_id.items():
        if len(group) == 1:
            pc_files.append(group[0])
        else:
            canonical = _choose_canonical_file(group, 1, 3)
            pc_files.append(canonical)
            for other in group:
                if other != canonical:
                    skipped_local_dupes.append(other.name)
    pc_files.extend(pc_no_id)
    pc_files.sort(key=lambda p: p.name.casefold())

    if m3u8_name:
        m3u_path = local_dir / sanitize_filename(m3u8_name)
        if m3u_path.is_file():
            pc_files.append(m3u_path)

    phone_files = [
        str(e.get("name") or "")
        for e in phone_entries
        if isinstance(e, dict) and not e.get("is_dir") and e.get("name")
    ]
    phone_dirs = [
        str(e.get("name") or "")
        for e in phone_entries
        if isinstance(e, dict) and e.get("is_dir") and e.get("name")
    ]
    matching_subfolder = next(
        (d for d in phone_dirs if d.casefold() == local_dir.name.casefold()),
        "",
    )
    phone_exact = {n.casefold(): n for n in phone_files}
    phone_by_base: dict[str, list[str]] = {}
    for n in phone_files:
        if Path(n).suffix.lower() in AUDIO_EXTENSIONS:
            base_key = normalize_title(n, is_filename=True)
            if base_key:
                phone_by_base.setdefault(base_key, []).append(n)
    existing_phone_dupes = sum(1 for names in phone_by_base.values() if len(names) > 1)

    to_push: list[dict[str, Any]] = []
    already_exact: list[str] = []
    renamed_conflicts: list[dict[str, Any]] = []

    for f in pc_files:
        fkey = f.name.casefold()
        if fkey in phone_exact:
            # Skip exact matches because PhoneFileProvider renames collisions into *_1 copies.
            already_exact.append(f.name)
            continue

        is_audio = f.suffix.lower() in AUDIO_EXTENSIONS
        base_matches = phone_by_base.get(normalize_title(f.name, is_filename=True), []) if is_audio else []
        if base_matches:
            conflict = {"local_name": f.name, "phone_names": base_matches}
            renamed_conflicts.append(conflict)
            if skip_renamed_matches:
                continue

        try:
            size = int(f.stat().st_size)
        except OSError:
            size = 0
        to_push.append({"name": f.name, "path": str(f), "size": size})

    return {
        "local_count": len(pc_files),
        "phone_file_count": len(phone_files),
        "phone_list_truncated": len(phone_entries) >= 500,
        "matching_subfolder": matching_subfolder,
        "skipped_local_dupes": skipped_local_dupes,
        "skipped_local_dupe_count": len(skipped_local_dupes),
        "existing_phone_dupe_groups": existing_phone_dupes,
        "to_push": to_push,
        "to_push_count": len(to_push),
        "to_push_bytes": sum(int(item["size"]) for item in to_push),
        "already_exact_count": len(already_exact),
        "renamed_conflicts": renamed_conflicts,
        "renamed_conflict_count": len(renamed_conflicts),
        "skip_renamed_matches": skip_renamed_matches,
    }


def _default_profile_dict(profile_id: str, data: dict[str, Any]) -> dict[str, Any]:
    fmt = str(data.get("audio_format") or "mp3").lower()
    if fmt not in VALID_AUDIO_FORMATS:
        fmt = "mp3"
    return {
        "id": profile_id,
        "name": str(data.get("name") or "Playlist").strip()[:80] or "Playlist",
        "url": str(data.get("url") or "").strip(),
        "playlist_id": str(data.get("playlist_id") or "").strip(),
        "local_dir": str(data.get("local_dir") or "").strip(),
        "phone_dir": str(data.get("phone_dir") or f"{_DEFAULT_PHONE_ROOT}/Music").strip(),
        "audio_format": fmt,
        "sync_order": bool(data.get("sync_order", True)),
        "write_m3u8": bool(data.get("write_m3u8", True)),
        "last_scan_ts": int(data.get("last_scan_ts") or 0),
        "last_sync_ts": int(data.get("last_sync_ts") or 0),
        "last_summary": dict(data["last_summary"]) if isinstance(data.get("last_summary"), dict) else {},
    }


class PlaylistStore:
    """JSON store for saved YouTube playlist sync profiles."""

    def __init__(self, path: Path | None = None) -> None:
        self._path = path or default_playlists_path()
        self._lock = threading.Lock()
        self._profiles: list[dict[str, Any]] = []
        self._active_id = ""
        self._load()

    def _load(self) -> None:
        try:
            if not self._path.is_file():
                return
            raw = json.loads(self._path.read_text(encoding="utf-8"))
            if not isinstance(raw, dict):
                return
            loaded: list[dict[str, Any]] = []
            for item in raw.get("profiles") or []:
                if isinstance(item, dict) and item.get("id"):
                    loaded.append(_default_profile_dict(str(item["id"]), item))
            self._profiles = loaded
            self._active_id = str(raw.get("active_id") or (loaded[0]["id"] if loaded else ""))
        except Exception:
            self._profiles = []
            self._active_id = ""

    def _save_locked(self) -> None:
        self._path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self._path.with_suffix(".tmp")
        payload = {"active_id": self._active_id, "profiles": self._profiles}
        tmp.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
        tmp.replace(self._path)

    def list_all(self) -> tuple[list[dict[str, Any]], str]:
        with self._lock:
            return [dict(p) for p in self._profiles], self._active_id

    def get(self, profile_id: str) -> dict[str, Any] | None:
        with self._lock:
            for p in self._profiles:
                if p["id"] == profile_id:
                    return dict(p)
        return None

    def set_active(self, profile_id: str) -> bool:
        with self._lock:
            if not any(p["id"] == profile_id for p in self._profiles):
                return False
            self._active_id = profile_id
            self._save_locked()
            return True

    def upsert(self, data: dict[str, Any]) -> dict[str, Any]:
        parsed = parse_youtube_url(str(data.get("url") or ""), mode="playlist")
        local_dir = validate_local_dir(str(data.get("local_dir") or ""))
        phone_dir = normalize_phone_dir(str(data.get("phone_dir") or f"{_DEFAULT_PHONE_ROOT}/Music"))

        with self._lock:
            existing_id = str(data.get("id") or "").strip()
            target_idx = -1
            if existing_id:
                for i, p in enumerate(self._profiles):
                    if p["id"] == existing_id:
                        target_idx = i
                        break
            pid = existing_id if target_idx >= 0 else f"pl_{secrets.token_hex(4)}"
            prev = self._profiles[target_idx] if target_idx >= 0 else {}
            profile = _default_profile_dict(
                pid,
                {
                    **prev,
                    **data,
                    "url": parsed["url"],
                    "playlist_id": parsed["id"],
                    "local_dir": str(local_dir),
                    "phone_dir": phone_dir,
                },
            )
            if target_idx >= 0:
                self._profiles[target_idx] = profile
            else:
                self._profiles.append(profile)
            self._active_id = pid
            self._save_locked()
            return dict(profile)

    def update_meta(self, profile_id: str, **fields: Any) -> None:
        with self._lock:
            for p in self._profiles:
                if p["id"] == profile_id:
                    p.update(fields)
                    self._save_locked()
                    return

    def delete(self, profile_id: str) -> bool:
        with self._lock:
            before = len(self._profiles)
            self._profiles = [p for p in self._profiles if p["id"] != profile_id]
            if len(self._profiles) == before:
                return False
            if self._active_id == profile_id:
                self._active_id = self._profiles[0]["id"] if self._profiles else ""
            self._save_locked()
            return True


def _build_ytdlp_base_args(ytdlp: str, ffmpeg: str | None, node: str | None) -> list[str]:
    args = [ytdlp, "--no-color"]
    if ffmpeg:
        args.extend(["--ffmpeg-location", str(Path(ffmpeg).parent)])
    if node:
        args.extend(["--js-runtimes", f"node:{node}"])
    return args


def _parse_pct(raw: str) -> float | None:
    m = _NUMERIC_PCT_RE.search(raw or "")
    if not m:
        return None
    try:
        return max(0.0, min(100.0, float(m.group(1))))
    except ValueError:
        return None


def _parse_progress_line(line: str) -> tuple[float | None, str, str] | None:
    """Parse VDPROG progress line into (percent_0_100, speed, eta)."""
    m = _PROGRESS_RE.match(line)
    if not m:
        return None
    dl_s, tot_s, est_s, pct_s, speed_s, eta_s = (g.strip() for g in m.groups())
    pct = _parse_pct(pct_s)
    if pct is None:
        try:
            dl_b = float(dl_s)
            total_b = float(tot_s) if tot_s and tot_s != "NA" else float(est_s)
            if total_b > 0:
                pct = max(0.0, min(100.0, (dl_b / total_b) * 100.0))
        except ValueError:
            pct = None
    speed = "" if speed_s in ("", "NA", "Unknown", "Unknown B/s") else speed_s
    eta = "" if eta_s in ("", "NA", "Unknown") else eta_s
    return pct, speed, eta


def _cleanup_new_artifacts(local_dir: Path, before_names: set[str]) -> None:
    """Remove orphaned thumbnail/part files created by a failed or cancelled yt-dlp run."""
    try:
        for entry in list(local_dir.iterdir()):
            if entry.name in before_names or not entry.is_file():
                continue
            low = entry.name.lower()
            if entry.suffix.lower() in _TEMP_ARTIFACT_EXTS or low.endswith(".part"):
                try:
                    entry.unlink(missing_ok=True)
                except OSError:
                    pass
    except OSError:
        pass


@dataclass
class _JobSnapshot:
    state: str = "idle"
    action: str = ""
    profile_id: str = ""
    percent: float = 0.0
    track_percent: float = 0.0
    track_speed: str = ""
    track_eta: str = ""
    stage: str = ""
    done_count: int = 0
    total_count: int = 0
    current_item: str = ""
    message: str = ""
    errors: list[str] = field(default_factory=list)
    logs: list[str] = field(default_factory=list)
    last_downloaded_path: str = ""


class PlaylistSyncManager:
    """Coordinates saved playlists, scanning, yt-dlp downloads, reordering, and phone sync state."""

    def __init__(self, store: PlaylistStore | None = None) -> None:
        self.store = store or PlaylistStore()
        self._lock = threading.Lock()
        self._cancel_event = threading.Event()
        self._worker: threading.Thread | None = None
        self._active_proc: subprocess.Popen[str] | None = None
        self._job = _JobSnapshot()
        self._last_scan: dict[str, Any] | None = None
        self._last_phone_plan: dict[str, Any] | None = None

    def is_busy(self) -> bool:
        with self._lock:
            worker_alive = self._worker is not None and self._worker.is_alive()
            return worker_alive or self._job.state == "running"

    def cancel_requested(self) -> bool:
        return self._cancel_event.is_set()

    def begin_external_job(self, action: str, profile_id: str, total_count: int, message: str) -> bool:
        with self._lock:
            worker_alive = self._worker is not None and self._worker.is_alive()
            if worker_alive or self._job.state == "running":
                return False
            self._cancel_event.clear()
            self._job = _JobSnapshot(
                state="running",
                action=action,
                profile_id=profile_id,
                total_count=total_count,
                message=message,
            )
            return True

    def update_external_job(self, **kwargs: Any) -> None:
        self._update_job(**kwargs)

    def log_external(self, msg: str) -> None:
        self._log(msg)

    def add_external_error(self, msg: str) -> None:
        self._add_error(msg)

    def _log(self, msg: str) -> None:
        ts = time.strftime("%H:%M:%S")
        line = f"[{ts}] {msg}"
        with self._lock:
            self._job.logs.append(line)
            if len(self._job.logs) > _MAX_LOGS:
                self._job.logs = self._job.logs[-_MAX_LOGS:]

    def _update_job(self, **kwargs: Any) -> None:
        with self._lock:
            for k, v in kwargs.items():
                setattr(self._job, k, v)

    def _add_error(self, msg: str) -> None:
        with self._lock:
            self._job.errors.append(msg)
        self._log(f"ERROR: {msg}")

    def cancel(self) -> dict[str, Any]:
        self._cancel_event.set()
        proc: subprocess.Popen[str] | None
        with self._lock:
            proc = self._active_proc
        if proc is not None and proc.poll() is None:
            try:
                proc.terminate()
            except OSError:
                pass
        self._log("Cancel requested.")
        return {"ok": True}

    def close(self) -> None:
        self.cancel()
        worker = self._worker
        if worker is not None and worker.is_alive():
            worker.join(timeout=2.0)

    def get_status(self) -> dict[str, Any]:
        profiles, active_id = self.store.list_all()
        with self._lock:
            job = {
                "state": self._job.state,
                "action": self._job.action,
                "profile_id": self._job.profile_id,
                "percent": round(self._job.percent, 1),
                "track_percent": round(self._job.track_percent, 1),
                "track_speed": self._job.track_speed,
                "track_eta": self._job.track_eta,
                "stage": self._job.stage,
                "done_count": self._job.done_count,
                "total_count": self._job.total_count,
                "current_item": self._job.current_item,
                "message": self._job.message,
                "errors": list(self._job.errors),
                "logs": list(self._job.logs),
                "last_downloaded_path": self._job.last_downloaded_path,
                "busy": (self._worker is not None and self._worker.is_alive()) or self._job.state == "running",
            }
            last_scan = self._last_scan
            last_phone_plan = self._last_phone_plan
        return {
            "tools": get_tool_status(),
            "music_dirs": list_music_subdirs(),
            "active_id": active_id,
            "profiles": profiles,
            "job": job,
            "last_scan": last_scan,
            "last_phone_plan": last_phone_plan,
        }

    def set_last_phone_plan(self, plan: dict[str, Any] | None) -> None:
        with self._lock:
            self._last_phone_plan = plan

    def _start_worker(self, action: str, profile_id: str, target: Callable[[], None]) -> bool:
        with self._lock:
            if self._worker is not None and self._worker.is_alive():
                return False
            self._cancel_event.clear()
            self._job = _JobSnapshot(
                state="running",
                action=action,
                profile_id=profile_id,
                message="Starting...",
            )
            t = threading.Thread(target=target, name=f"VeloDeckPlaylist-{action}", daemon=True)
            self._worker = t
            t.start()
            return True

    def _fetch_playlist_metadata(self, playlist_url: str, ytdlp: str, node: str | None) -> dict[str, Any]:
        args = _build_ytdlp_base_args(ytdlp, None, node) + [
            "--flat-playlist",
            "--dump-single-json",
            "--no-warnings",
            "--",
            playlist_url,
        ]
        proc = subprocess.Popen(
            args,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            encoding="utf-8",
            errors="replace",
            creationflags=_CREATE_NO_WINDOW,
        )
        with self._lock:
            self._active_proc = proc
        try:
            stdout, stderr = proc.communicate(timeout=90)
        except subprocess.TimeoutExpired:
            proc.kill()
            raise RuntimeError("Playlist metadata fetch timed out.")
        finally:
            with self._lock:
                if self._active_proc is proc:
                    self._active_proc = None

        if self._cancel_event.is_set():
            raise InterruptedError("Cancelled.")
        if proc.returncode != 0:
            err = (stderr or "").strip().splitlines()
            raise RuntimeError(err[-1] if err else f"yt-dlp exited with code {proc.returncode}.")
        return json.loads(stdout)

    def _download_single_video(
        self,
        ytdlp: str,
        ffmpeg: str,
        node: str | None,
        video_url: str,
        local_dir: Path,
        output_template: str,
        audio_format: str,
        on_progress: Callable[[str, float, str, str], None],
    ) -> tuple[bool, str, str]:
        """Download one video as tagged audio; returns (ok, filepath, error)."""
        local_dir.mkdir(parents=True, exist_ok=True)
        before_all = {p.name for p in local_dir.iterdir()} if local_dir.is_dir() else set()
        before_files = {p.name: p for p in scan_local_audio_files(local_dir)}
        out_path = str(local_dir / output_template)
        args = _build_ytdlp_base_args(ytdlp, ffmpeg, node) + [
            "--no-playlist",
            "--extract-audio",
            "--audio-format",
            audio_format,
            "--audio-quality",
            "0",
            "--embed-metadata",
            "--embed-thumbnail",
            "--convert-thumbnails",
            "jpg",
            "--windows-filenames",
            "--no-overwrites",
            "--newline",
            "--progress",
            "--progress-template",
            "download:VDPROG|%(progress.downloaded_bytes)s|%(progress.total_bytes)s|%(progress.total_bytes_estimate)s|%(progress._percent_str)s|%(progress._speed_str)s|%(progress._eta_str)s",
            "--print",
            "after_move:VDFILE|%(filepath)s",
            "-o",
            out_path,
            "--",
            video_url,
        ]
        # Force unbuffered stdout so yt-dlp progress lines stream live over pipes on Windows.
        sub_env = dict(os.environ)
        sub_env["PYTHONUNBUFFERED"] = "1"
        proc = subprocess.Popen(
            args,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            bufsize=1,
            encoding="utf-8",
            errors="replace",
            env=sub_env,
            creationflags=_CREATE_NO_WINDOW,
        )
        with self._lock:
            self._active_proc = proc

        downloaded_path = ""
        last_err_line = ""
        fmt_upper = audio_format.upper()
        on_progress("Fetching info...", 0.0, "", "")
        try:
            assert proc.stdout is not None
            for raw_line in proc.stdout:
                if self._cancel_event.is_set():
                    proc.terminate()
                    break
                line = raw_line.strip()
                if not line:
                    continue
                prog = _parse_progress_line(line)
                if prog is not None:
                    pct, speed, eta = prog
                    if pct is not None:
                        on_progress("Downloading...", pct, speed, eta)
                    continue
                if line.startswith("VDFILE|"):
                    downloaded_path = line[7:].strip()
                    continue
                if line.startswith("[info] Downloading video thumbnail") or line.startswith("[ThumbnailsConvertor]"):
                    on_progress("Preparing cover art...", 3.0, "", "")
                    continue
                if line.startswith("[ExtractAudio]"):
                    on_progress(f"Converting to {fmt_upper}...", 100.0, "", "")
                    continue
                if line.startswith("[Metadata]") or line.startswith("[EmbedThumbnail]"):
                    on_progress("Embedding tags & cover art...", 100.0, "", "")
                    continue
                if line.startswith("ERROR:"):
                    last_err_line = line[6:].strip()
            rc = proc.wait(timeout=30)
        except subprocess.TimeoutExpired:
            proc.kill()
            _cleanup_new_artifacts(local_dir, before_all)
            return False, "", "Download timed out."
        finally:
            with self._lock:
                if self._active_proc is proc:
                    self._active_proc = None

        if self._cancel_event.is_set():
            _cleanup_new_artifacts(local_dir, before_all)
            return False, "", "Cancelled."
        if rc != 0:
            _cleanup_new_artifacts(local_dir, before_all)
            return False, "", last_err_line or f"yt-dlp exited with code {rc}."
        if not downloaded_path:
            after_files = scan_local_audio_files(local_dir)
            new_files = [p for p in after_files if p.name not in before_files]
            if new_files:
                downloaded_path = str(new_files[0])
        return True, downloaded_path, ""

    def start_scan(self, profile_id: str) -> tuple[bool, str]:
        profile = self.store.get(profile_id)
        if not profile:
            return False, "Playlist profile not found."
        ytdlp = find_ytdlp_executable()
        if not ytdlp:
            return False, "yt-dlp not found on this PC."
        node = find_node_executable()

        def _run() -> None:
            try:
                self._update_job(message=f"Scanning playlist '{profile['name']}'...")
                self._log(f"Scanning {profile['url']}")
                meta = self._fetch_playlist_metadata(profile["url"], ytdlp, node)
                local_dir = validate_local_dir(profile["local_dir"])
                report = build_scan_report(meta, local_dir, sync_order=bool(profile.get("sync_order", True)))
                report["profile_id"] = profile_id
                with self._lock:
                    self._last_scan = report
                summary = {
                    "title": report["title"],
                    "total": report["total"],
                    "matched_count": report["matched_count"],
                    "missing_count": report["missing_count"],
                    "order_mismatch_count": report["order_mismatch_count"],
                    "duplicate_count": report["duplicate_count"],
                    "unavailable_count": report["unavailable_count"],
                }
                self.store.update_meta(profile_id, last_scan_ts=report["scanned_at"], last_summary=summary)
                msg = (
                    f"Scan complete: {report['matched_count']}/{report['total']} present, "
                    f"{report['missing_count']} missing, {report['order_mismatch_count']} out of order."
                )
                self._log(msg)
                self._update_job(state="done", percent=100.0, message=msg)
            except InterruptedError:
                self._update_job(state="cancelled", message="Scan cancelled.")
            except Exception as exc:
                self._add_error(str(exc))
                self._update_job(state="error", message=f"Scan failed: {exc}")

        ok = self._start_worker("scan", profile_id, _run)
        return (True, "Scan started.") if ok else (False, "Another music sync task is already running.")

    def start_sync(self, profile_id: str, apply_order: bool | None = None) -> tuple[bool, str]:
        profile = self.store.get(profile_id)
        if not profile:
            return False, "Playlist profile not found."
        ytdlp = find_ytdlp_executable()
        ffmpeg = find_ffmpeg_executable()
        if not ytdlp:
            return False, "yt-dlp not found on this PC."
        if not ffmpeg:
            return False, "ffmpeg not found on this PC (needed for audio conversion & tags)."
        node = find_node_executable()
        do_order = bool(profile.get("sync_order", True)) if apply_order is None else bool(apply_order)
        do_m3u8 = bool(profile.get("write_m3u8", True))
        fmt = str(profile.get("audio_format") or "mp3")
        if fmt not in VALID_AUDIO_FORMATS:
            fmt = "mp3"

        def _run() -> None:
            try:
                local_dir = validate_local_dir(profile["local_dir"])
                local_dir.mkdir(parents=True, exist_ok=True)
                self._update_job(message=f"Fetching playlist '{profile['name']}'...")
                self._log(f"Sync started for {profile['name']} -> {local_dir}")
                meta = self._fetch_playlist_metadata(profile["url"], ytdlp, node)
                report = build_scan_report(meta, local_dir, sync_order=do_order)
                report["profile_id"] = profile_id
                with self._lock:
                    self._last_scan = report

                missing_items = [it for it in report["items"] if it["status"] == "missing"]
                pad = int(report["pad"])
                total_steps = len(missing_items)
                self._update_job(total_count=total_steps, done_count=0)

                if do_order and report["renames_needed"]:
                    pairs = [(r["from"], r["to"]) for r in report["renames_needed"]]
                    res = reorder_local_files(local_dir, pairs)
                    if res["ok"]:
                        self._log(f"Renumbered {res['renamed']} existing tracks to match playlist order.")
                    else:
                        self._add_error(f"Could not reorder existing files: {res['error']}")

                downloaded_ok = 0
                for idx_pos, item in enumerate(missing_items, start=1):
                    if self._cancel_event.is_set():
                        raise InterruptedError("Cancelled.")
                    pl_idx = int(item["index"])
                    vid = str(item["id"])
                    title = str(item["title"])
                    self._update_job(
                        current_item=f"#{pl_idx} {title}",
                        message=f"Downloading ({idx_pos}/{total_steps}): {title}",
                        done_count=idx_pos - 1,
                    )
                    self._log(f"Downloading [{pl_idx}] {title} ({vid})")
                    tmpl = (
                        f"{str(pl_idx).zfill(pad)} - %(title).140B.%(ext)s"
                        if do_order
                        else "%(title).155B.%(ext)s"
                    )

                    def _on_prog(stage: str, file_pct: float, speed: str, eta: str, pos: int = idx_pos) -> None:
                        if stage.startswith("Converting"):
                            weight = 0.90
                        elif stage.startswith("Embedding"):
                            weight = 0.96
                        elif stage.startswith("Downloading"):
                            weight = 0.06 + (file_pct / 100.0) * 0.80
                        else:
                            weight = 0.04
                        overall = ((pos - 1) + weight) / max(1, total_steps) * 100.0
                        self._update_job(
                            percent=overall,
                            track_percent=file_pct,
                            track_speed=speed,
                            track_eta=eta,
                            stage=stage,
                        )

                    ok, fpath, err = self._download_single_video(
                        ytdlp=ytdlp,
                        ffmpeg=ffmpeg,
                        node=node,
                        video_url=f"https://www.youtube.com/watch?v={vid}",
                        local_dir=local_dir,
                        output_template=tmpl,
                        audio_format=fmt,
                        on_progress=_on_prog,
                    )
                    if self._cancel_event.is_set():
                        raise InterruptedError("Cancelled.")
                    done_overall = (idx_pos / max(1, total_steps)) * 100.0
                    if ok:
                        downloaded_ok += 1
                        self._update_job(done_count=idx_pos, percent=done_overall, last_downloaded_path=fpath)
                    else:
                        self._add_error(f"#{pl_idx} {title} ({vid}): {err}")
                        self._update_job(done_count=idx_pos, percent=done_overall)

                final_report = build_scan_report(meta, local_dir, sync_order=do_order)
                final_report["profile_id"] = profile_id
                with self._lock:
                    self._last_scan = final_report

                if do_m3u8:
                    ordered = [it["matched_file"] for it in final_report["items"] if it["status"] == "present" and it["matched_file"]]
                    m3u_path = write_m3u8_file(local_dir, final_report["title"], ordered)
                    self._log(f"Updated playlist file: {m3u_path.name}")

                summary = {
                    "title": final_report["title"],
                    "total": final_report["total"],
                    "matched_count": final_report["matched_count"],
                    "missing_count": final_report["missing_count"],
                    "order_mismatch_count": final_report["order_mismatch_count"],
                    "duplicate_count": final_report["duplicate_count"],
                    "unavailable_count": final_report["unavailable_count"],
                }
                self.store.update_meta(
                    profile_id,
                    last_scan_ts=final_report["scanned_at"],
                    last_sync_ts=int(time.time()),
                    last_summary=summary,
                )
                msg = (
                    f"Sync complete: downloaded {downloaded_ok}/{total_steps} missing tracks. "
                    f"Now {final_report['matched_count']}/{final_report['total']} present."
                )
                self._log(msg)
                self._update_job(state="done", percent=100.0, track_percent=100.0, track_speed="", track_eta="", stage="", current_item="", message=msg)
            except InterruptedError:
                self._update_job(state="cancelled", current_item="", message="Sync cancelled.")
            except Exception as exc:
                self._add_error(str(exc))
                self._update_job(state="error", current_item="", message=f"Sync failed: {exc}")

        ok = self._start_worker("sync", profile_id, _run)
        return (True, "Sync started.") if ok else (False, "Another music sync task is already running.")

    def start_reorder(self, profile_id: str) -> tuple[bool, str]:
        profile = self.store.get(profile_id)
        if not profile:
            return False, "Playlist profile not found."
        ytdlp = find_ytdlp_executable()
        if not ytdlp:
            return False, "yt-dlp not found on this PC."
        node = find_node_executable()

        def _run() -> None:
            try:
                local_dir = validate_local_dir(profile["local_dir"])
                self._update_job(message="Scanning playlist order...")
                meta = self._fetch_playlist_metadata(profile["url"], ytdlp, node)
                report = build_scan_report(meta, local_dir, sync_order=True)
                pairs = [(r["from"], r["to"]) for r in report["renames_needed"]]
                res = reorder_local_files(local_dir, pairs)
                if not res["ok"]:
                    raise RuntimeError(res["error"])
                final_report = build_scan_report(meta, local_dir, sync_order=True)
                final_report["profile_id"] = profile_id
                with self._lock:
                    self._last_scan = final_report
                if profile.get("write_m3u8", True):
                    ordered = [it["matched_file"] for it in final_report["items"] if it["status"] == "present" and it["matched_file"]]
                    write_m3u8_file(local_dir, final_report["title"], ordered)
                msg = f"Reordered {res['renamed']} tracks to match current playlist order."
                self._log(msg)
                self._update_job(state="done", percent=100.0, message=msg)
            except InterruptedError:
                self._update_job(state="cancelled", message="Reorder cancelled.")
            except Exception as exc:
                self._add_error(str(exc))
                self._update_job(state="error", message=f"Reorder failed: {exc}")

        ok = self._start_worker("reorder", profile_id, _run)
        return (True, "Reorder started.") if ok else (False, "Another music sync task is already running.")

    def start_add_track(self, url: str, local_dir_str: str, audio_format: str = "mp3", profile_id: str = "") -> tuple[bool, str]:
        parsed = parse_youtube_url(url, mode="track")
        local_dir = validate_local_dir(local_dir_str)
        fmt = audio_format.lower() if audio_format.lower() in VALID_AUDIO_FORMATS else "mp3"
        ytdlp = find_ytdlp_executable()
        ffmpeg = find_ffmpeg_executable()
        if not ytdlp:
            return False, "yt-dlp not found on this PC."
        if not ffmpeg:
            return False, "ffmpeg not found on this PC."
        node = find_node_executable()

        def _run() -> None:
            try:
                local_dir.mkdir(parents=True, exist_ok=True)
                for existing in scan_local_audio_files(local_dir):
                    if extract_youtube_id(existing) == parsed["id"]:
                        msg = f"Track already exists in folder: {existing.name}"
                        self._log(msg)
                        self._update_job(
                            state="done",
                            percent=100.0,
                            message=msg,
                            last_downloaded_path=str(existing),
                        )
                        return

                def _on_track_prog(stage: str, file_pct: float, speed: str, eta: str) -> None:
                    if stage.startswith("Converting"):
                        overall = 90.0
                    elif stage.startswith("Embedding"):
                        overall = 96.0
                    elif stage.startswith("Downloading"):
                        overall = 6.0 + (file_pct / 100.0) * 80.0
                    else:
                        overall = 4.0
                    self._update_job(
                        percent=overall,
                        track_percent=file_pct,
                        track_speed=speed,
                        track_eta=eta,
                        stage=stage,
                    )

                self._update_job(message="Downloading track...", current_item=parsed["url"], total_count=1, done_count=0)
                self._log(f"Downloading single track {parsed['url']} -> {local_dir}")
                ok, fpath, err = self._download_single_video(
                    ytdlp=ytdlp,
                    ffmpeg=ffmpeg,
                    node=node,
                    video_url=parsed["url"],
                    local_dir=local_dir,
                    output_template="%(title).155B.%(ext)s",
                    audio_format=fmt,
                    on_progress=_on_track_prog,
                )
                if self._cancel_event.is_set():
                    raise InterruptedError("Cancelled.")
                if not ok:
                    raise RuntimeError(err)
                name = Path(fpath).name if fpath else parsed["id"]
                msg = f"Added track: {name}"
                self._log(msg)
                self._update_job(
                    state="done",
                    percent=100.0,
                    current_item="",
                    message=msg,
                    last_downloaded_path=fpath,
                )
            except InterruptedError:
                self._update_job(state="cancelled", current_item="", message="Download cancelled.")
            except Exception as exc:
                self._add_error(str(exc))
                self._update_job(state="error", current_item="", message=f"Track download failed: {exc}")

        ok = self._start_worker("add_track", profile_id, _run)
        return (True, "Track download started.") if ok else (False, "Another music sync task is already running.")
