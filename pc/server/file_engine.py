"""Safe, unlimited-size two-way PC file explorer & transfer helpers."""

from __future__ import annotations

import os
import re
import string
from pathlib import Path
from typing import Any


_SAFE_NAME_RE = re.compile(r'[<>:"/\\|?*\x00-\x1f]')


def sanitize_filename(raw_name: str) -> str:
    """Strip directory traversal and invalid Windows filename characters."""
    base = Path(raw_name.replace("\\", "/")).name.strip()
    cleaned = _SAFE_NAME_RE.sub("_", base).strip(". ")
    if not cleaned or cleaned in (".", ".."):
        return "dosya.bin"
    return cleaned[:180]


def default_upload_dir() -> Path:
    target = Path.home() / "Downloads" / "VeloDeck"
    target.mkdir(parents=True, exist_ok=True)
    return target


def get_roots() -> list[dict[str, str]]:
    roots: list[dict[str, str]] = []
    home = Path.home()
    for label, sub in (
        ("Masaüstü", home / "Desktop"),
        ("İndirilenler", home / "Downloads"),
        ("Belgeler", home / "Documents"),
        ("Resimler", home / "Pictures"),
    ):
        if sub.is_dir():
            roots.append({"label": label, "path": str(sub)})

    if os.name == "nt":
        for letter in string.ascii_uppercase:
            drive = Path(f"{letter}:\\")
            if drive.exists():
                roots.append({"label": f"{letter}:\\", "path": str(drive)})
    else:
        roots.append({"label": "/", "path": "/"})
    return roots


def list_directory(path_str: str | None = None) -> dict[str, Any]:
    target = Path(path_str).expanduser() if path_str else Path.home() / "Downloads"
    if not target.exists() or not target.is_dir():
        raise FileNotFoundError(f"Klasor bulunamadi: {target}")
    resolved = target.resolve()

    entries: list[dict[str, Any]] = []
    try:
        with os.scandir(resolved) as it:
            for item in it:
                try:
                    is_dir = item.is_dir(follow_symlinks=False)
                    st = item.stat(follow_symlinks=False)
                    entries.append(
                        {
                            "name": item.name,
                            "path": item.path,
                            "is_dir": is_dir,
                            "size": 0 if is_dir else int(st.st_size),
                            "mtime": int(st.st_mtime),
                        }
                    )
                except OSError:
                    continue
    except PermissionError as exc:
        raise PermissionError(f"Erisim izni yok: {resolved}") from exc

    entries.sort(key=lambda e: (not e["is_dir"], e["name"].casefold()))
    parent = str(resolved.parent) if resolved.parent != resolved else ""
    return {
        "path": str(resolved),
        "parent": parent,
        "entries": entries[:500],
    }


def resolve_safe_file(path_str: str) -> Path:
    if not path_str:
        raise FileNotFoundError("Dosya yolu bos.")
    target = Path(path_str).expanduser().resolve()
    if not target.is_file():
        raise FileNotFoundError(f"Dosya bulunamadi: {target}")
    return target


def resolve_upload_dest(dir_str: str | None, filename: str) -> Path:
    clean_name = sanitize_filename(filename)
    if dir_str:
        base_dir = Path(dir_str).expanduser().resolve()
        if not base_dir.is_dir():
            base_dir = default_upload_dir()
    else:
        base_dir = default_upload_dir()

    candidate = base_dir / clean_name
    if not candidate.exists():
        return candidate
    stem = candidate.stem
    suffix = candidate.suffix
    for idx in range(1, 1000):
        alt = base_dir / f"{stem}_{idx}{suffix}"
        if not alt.exists():
            return alt
    return base_dir / f"{stem}_{os.getpid()}{suffix}"
