"""Persistent SHA-256 hashed trusted device pairing store."""

from __future__ import annotations

import hashlib
import json
import os
import secrets
import threading
import time
from pathlib import Path
from typing import Any


MAX_PAIRED_DEVICES = 16


def default_paired_devices_path() -> Path:
    base = Path(os.environ.get("LOCALAPPDATA") or Path.home())
    return base / "VeloDeck" / "paired_devices.json"


class PairedDeviceStore:
    """Thread-safe JSON store mapping SHA-256 hashed device keys to paired mobile devices."""

    def __init__(self, path: Path | None = None) -> None:
        self._path = path or default_paired_devices_path()
        self._lock = threading.Lock()
        self._devices: list[dict[str, Any]] = self._load()

    def _load(self) -> list[dict[str, Any]]:
        if not self._path.is_file():
            return []
        try:
            raw = json.loads(self._path.read_text(encoding="utf-8"))
            if isinstance(raw, list):
                return [
                    entry
                    for entry in raw
                    if isinstance(entry, dict)
                    and isinstance(entry.get("id"), str)
                    and isinstance(entry.get("key_hash"), str)
                ]
        except Exception:
            pass
        return []

    def _save_locked(self) -> None:
        self._path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self._path.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(self._devices, indent=2), encoding="utf-8")
        tmp.replace(self._path)

    @staticmethod
    def _hash_key(raw_key: str) -> str:
        return hashlib.sha256(raw_key.encode("utf-8")).hexdigest()

    @staticmethod
    def _public_entry(entry: dict[str, Any]) -> dict[str, object]:
        return {
            "id": str(entry["id"]),
            "name": str(entry.get("name", "Android")),
            "created_at": int(entry.get("created_at", 0)),
            "last_seen": int(entry.get("last_seen", 0)),
        }

    def issue_device(self, device_name: str) -> tuple[str, str]:
        clean_name = (device_name or "Android").strip()[:48] or "Android"
        dev_id = f"dev_{secrets.token_hex(6)}"
        raw_key = secrets.token_urlsafe(32)
        now = int(time.time())
        record: dict[str, Any] = {
            "id": dev_id,
            "name": clean_name,
            "key_hash": self._hash_key(raw_key),
            "created_at": now,
            "last_seen": now,
        }
        with self._lock:
            self._devices.append(record)
            if len(self._devices) > MAX_PAIRED_DEVICES:
                self._devices.sort(key=lambda d: int(d.get("last_seen", 0)), reverse=True)
                self._devices = self._devices[:MAX_PAIRED_DEVICES]
            self._save_locked()
        return dev_id, raw_key

    def verify_device(self, raw_key: str, device_name: str | None = None) -> dict[str, object] | None:
        candidate = raw_key.strip()
        if not candidate:
            return None
        candidate_hash = self._hash_key(candidate)
        now = int(time.time())
        with self._lock:
            matched: dict[str, Any] | None = None
            for entry in self._devices:
                stored_hash = str(entry.get("key_hash", ""))
                if stored_hash and secrets.compare_digest(stored_hash, candidate_hash):
                    matched = entry
            if matched is None:
                return None
            matched["last_seen"] = now
            if device_name:
                clean = device_name.strip()[:48]
                if clean:
                    matched["name"] = clean
            self._save_locked()
            return self._public_entry(matched)

    def list_devices(self) -> list[dict[str, object]]:
        with self._lock:
            ordered = sorted(self._devices, key=lambda d: int(d.get("last_seen", 0)), reverse=True)
            return [self._public_entry(d) for d in ordered]

    def revoke_device(self, device_id: str) -> bool:
        with self._lock:
            before = len(self._devices)
            self._devices = [d for d in self._devices if d.get("id") != device_id]
            changed = len(self._devices) != before
            if changed:
                self._save_locked()
            return changed

    def revoke_all(self) -> int:
        with self._lock:
            count = len(self._devices)
            if count:
                self._devices = []
                self._save_locked()
            return count
