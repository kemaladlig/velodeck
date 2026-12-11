"""Custom race presets store and monotone cubic Hermite (PCHIP) steering curve helpers."""

from __future__ import annotations

import json
import math
import os
import re
import secrets
import threading
from pathlib import Path
from typing import Any

DEFAULT_CUSTOM_CURVE: list[float] = [0.25, 0.50, 0.75, 1.00]
DEFAULT_PEDAL_STEPS: list[int] = [25, 50, 100]
MAX_CUSTOM_PRESETS = 16

VALID_RACE_PRESETS = frozenset({"forza_race", "forza_drift", "forza_highway", "arcade", "ets2", "custom"})
VALID_PEDAL_MODES = frozenset({"analog_up", "analog_down", "stepped_3", "digital"})
VALID_RACE_LAYOUTS = frozenset({"forza", "classic"})

CUSTOM_PRESET_ID_RE = re.compile(r"^user_[A-Za-z0-9_-]{1,24}$")

NUMERIC_TUNING_SPECS: dict[str, tuple[float, float, int]] = {
    "sensitivity": (0.5, 2.0, 2),
    "max_angle": (25.0, 90.0, 1),
    "deadzone": (0.0, 0.20, 3),
    "linearity": (0.7, 2.5, 2),
    "smoothing": (0.0, 0.65, 2),
}


def clamp_finite(value: object, low: float, high: float, digits: int) -> float | None:
    if isinstance(value, bool):
        return None
    try:
        num = float(value)  # type: ignore[arg-type]
    except (TypeError, ValueError):
        return None
    if not math.isfinite(num):
        return None
    return round(max(low, min(high, num)), digits)


def is_valid_preset_id(preset_id: str) -> bool:
    return preset_id in VALID_RACE_PRESETS or bool(CUSTOM_PRESET_ID_RE.match(preset_id))


def sanitize_custom_curve(raw: object) -> list[float]:
    """Validate and enforce non-decreasing monotonicity on 4 steering curve control points."""
    if not isinstance(raw, (list, tuple)) or len(raw) != 4:
        return list(DEFAULT_CUSTOM_CURVE)

    pts: list[float] = []
    for item in raw:
        if isinstance(item, bool):
            return list(DEFAULT_CUSTOM_CURVE)
        try:
            val = float(item)
        except (TypeError, ValueError):
            return list(DEFAULT_CUSTOM_CURVE)
        if not math.isfinite(val):
            return list(DEFAULT_CUSTOM_CURVE)
        pts.append(max(0.0, min(1.0, val)))

    for i in range(1, 4):
        if pts[i] < pts[i - 1]:
            pts[i] = pts[i - 1]
    pts[3] = max(0.35, min(1.0, pts[3]))
    return [round(v, 4) for v in pts]


def evaluate_custom_curve(norm: float, curve: list[float]) -> float:
    """Evaluate Fritsch-Carlson PCHIP monotone cubic Hermite spline for norm in [0, 1]."""
    if not math.isfinite(norm) or norm <= 0.0:
        return 0.0
    pts = sanitize_custom_curve(curve)
    ys = [0.0, pts[0], pts[1], pts[2], pts[3]]
    if norm >= 1.0:
        return ys[4]

    h = 0.25
    d = [(ys[k + 1] - ys[k]) / h for k in range(4)]
    m = [0.0] * 5
    m[0] = d[0]
    m[4] = d[3]
    for k in range(1, 4):
        if d[k - 1] <= 0.0 or d[k] <= 0.0:
            m[k] = 0.0
        else:
            m[k] = (2.0 * d[k - 1] * d[k]) / (d[k - 1] + d[k])

    if m[0] > 3.0 * d[0]:
        m[0] = 3.0 * d[0]
    if m[4] > 3.0 * d[3]:
        m[4] = 3.0 * d[3]

    idx = min(3, max(0, int(norm / h)))
    x0 = idx * h
    t = (norm - x0) / h
    t2 = t * t
    t3 = t2 * t
    h00 = 2.0 * t3 - 3.0 * t2 + 1.0
    h10 = t3 - 2.0 * t2 + t
    h01 = -2.0 * t3 + 3.0 * t2
    h11 = t3 - t2
    val = h00 * ys[idx] + h10 * h * m[idx] + h01 * ys[idx + 1] + h11 * h * m[idx + 1]
    return max(0.0, min(1.0, val))


def sanitize_pedal_steps(raw: object) -> list[int]:
    """Validate, clamp (5..100), deduplicate, and sort ascending up to 6 pedal steps."""
    if not isinstance(raw, (list, tuple)):
        return list(DEFAULT_PEDAL_STEPS)
    cleaned: set[int] = set()
    for item in raw:
        if isinstance(item, bool):
            continue
        try:
            num = int(round(float(item)))
        except (TypeError, ValueError):
            continue
        if 5 <= num <= 100:
            cleaned.add(num)
    ordered = sorted(cleaned)[:6]
    if len(ordered) < 2:
        return list(DEFAULT_PEDAL_STEPS)
    return ordered


def default_race_tuning_dict() -> dict[str, object]:
    """Return default Forza-oriented steering, pedal, layout, and curve settings."""
    return {
        "preset": "forza_race",
        "sensitivity": 1.0,
        "max_angle": 55.0,
        "deadzone": 0.03,
        "linearity": 1.35,
        "smoothing": 0.25,
        "invert": False,
        "pedal_mode": "analog_up",
        "pedal_steps": list(DEFAULT_PEDAL_STEPS),
        "layout": "forza",
        "custom_curve_enabled": False,
        "custom_curve": list(DEFAULT_CUSTOM_CURVE),
    }


def sanitize_race_profile_fields(
    payload: dict[str, object],
    base: dict[str, object] | None = None,
) -> dict[str, object]:
    """Merge and clamp race tuning + custom curve fields into a copy of base."""
    out = dict(base) if base is not None else default_race_tuning_dict()
    for key, (low, high, digits) in NUMERIC_TUNING_SPECS.items():
        if key in payload and payload[key] is not None:
            clamped = clamp_finite(payload[key], low, high, digits)
            if clamped is not None:
                out[key] = clamped

    if "pedal_mode" in payload and payload["pedal_mode"] is not None:
        val = str(payload["pedal_mode"]).strip()
        if val in VALID_PEDAL_MODES:
            out["pedal_mode"] = val

    if "pedal_steps" in payload and payload["pedal_steps"] is not None:
        out["pedal_steps"] = sanitize_pedal_steps(payload["pedal_steps"])

    if "layout" in payload and payload["layout"] is not None:
        val = str(payload["layout"]).strip()
        if val in VALID_RACE_LAYOUTS:
            out["layout"] = val

    if "preset" in payload and payload["preset"] is not None:
        val = str(payload["preset"]).strip()
        if is_valid_preset_id(val):
            out["preset"] = val

    if "invert" in payload and payload["invert"] is not None:
        out["invert"] = bool(payload["invert"])

    if "custom_curve_enabled" in payload and payload["custom_curve_enabled"] is not None:
        out["custom_curve_enabled"] = bool(payload["custom_curve_enabled"])

    if "custom_curve" in payload and payload["custom_curve"] is not None:
        out["custom_curve"] = sanitize_custom_curve(payload["custom_curve"])

    return out


def default_custom_presets_path() -> Path:
    base = Path(os.environ.get("LOCALAPPDATA") or Path.home())
    return base / "VeloDeck" / "custom_presets.json"


def _sanitize_preset_record(payload: dict[str, Any]) -> dict[str, object]:
    raw_id = str(payload.get("id") or "").strip()
    preset_id = raw_id if CUSTOM_PRESET_ID_RE.match(raw_id) else f"user_{secrets.token_hex(4)}"
    raw_name = str(payload.get("name") or "").strip()
    name = raw_name[:28].strip() or "Custom Profile"

    fields = sanitize_race_profile_fields(payload)
    fields.pop("preset", None)
    return {
        "id": preset_id,
        "name": name,
        **fields,
    }


class CustomRacePresetStore:
    """Thread-safe JSON store for user-saved steering presets."""

    def __init__(self, path: Path | None = None) -> None:
        self._path = path or default_custom_presets_path()
        self._lock = threading.Lock()
        self._presets: list[dict[str, object]] = self._load()

    def _load(self) -> list[dict[str, object]]:
        if not self._path.is_file():
            return []
        try:
            raw = json.loads(self._path.read_text(encoding="utf-8"))
            if isinstance(raw, list):
                items: list[dict[str, object]] = []
                seen: set[str] = set()
                for entry in raw:
                    if not isinstance(entry, dict):
                        continue
                    rec = _sanitize_preset_record(entry)
                    pid = str(rec["id"])
                    if pid not in seen:
                        seen.add(pid)
                        items.append(rec)
                return items[:MAX_CUSTOM_PRESETS]
        except Exception:
            pass
        return []

    def _save_locked(self) -> None:
        self._path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self._path.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(self._presets, indent=2, ensure_ascii=False), encoding="utf-8")
        tmp.replace(self._path)

    @staticmethod
    def _copy_entry(entry: dict[str, object]) -> dict[str, object]:
        copied = dict(entry)
        curve = copied.get("custom_curve")
        if isinstance(curve, list):
            copied["custom_curve"] = list(curve)
        steps = copied.get("pedal_steps")
        if isinstance(steps, list):
            copied["pedal_steps"] = list(steps)
        return copied

    def list_presets(self) -> list[dict[str, object]]:
        with self._lock:
            return [self._copy_entry(item) for item in self._presets]

    def upsert_preset(self, payload: dict[str, Any]) -> dict[str, object]:
        rec = _sanitize_preset_record(payload)
        pid = str(rec["id"])
        with self._lock:
            for idx, existing in enumerate(self._presets):
                if existing.get("id") == pid:
                    self._presets[idx] = rec
                    self._save_locked()
                    return self._copy_entry(rec)
            self._presets.append(rec)
            if len(self._presets) > MAX_CUSTOM_PRESETS:
                self._presets = self._presets[-MAX_CUSTOM_PRESETS:]
            self._save_locked()
            return self._copy_entry(rec)

    def delete_preset(self, preset_id: str) -> bool:
        clean = str(preset_id).strip()
        with self._lock:
            before = len(self._presets)
            self._presets = [p for p in self._presets if p.get("id") != clean]
            changed = len(self._presets) != before
            if changed:
                self._save_locked()
            return changed

    def replace_all(self, presets_list: object) -> list[dict[str, object]]:
        if not isinstance(presets_list, list):
            return self.list_presets()
        cleaned: list[dict[str, object]] = []
        seen: set[str] = set()
        for entry in presets_list:
            if not isinstance(entry, dict):
                continue
            rec = _sanitize_preset_record(entry)
            pid = str(rec["id"])
            if pid not in seen:
                seen.add(pid)
                cleaned.append(rec)
        cleaned = cleaned[:MAX_CUSTOM_PRESETS]
        with self._lock:
            self._presets = cleaned
            self._save_locked()
            return [self._copy_entry(item) for item in self._presets]

    def merge_presets(self, presets_list: object) -> tuple[list[dict[str, object]], bool]:
        """Union incoming presets with local ones by ID without dropping local presets."""
        if not isinstance(presets_list, list):
            return self.list_presets(), False
        with self._lock:
            by_id: dict[str, dict[str, object]] = {str(p["id"]): p for p in self._presets}
            order = [str(p["id"]) for p in self._presets]
            changed = False
            for entry in presets_list:
                if not isinstance(entry, dict):
                    continue
                rec = _sanitize_preset_record(entry)
                pid = str(rec["id"])
                if pid not in by_id:
                    by_id[pid] = rec
                    order.append(pid)
                    changed = True
            if len(order) > MAX_CUSTOM_PRESETS:
                order = order[-MAX_CUSTOM_PRESETS:]
                changed = True
            if changed:
                self._presets = [by_id[pid] for pid in order]
                self._save_locked()
            merged = [self._copy_entry(p) for p in self._presets]
            incoming_ids = {
                str(e.get("id", "")).strip()
                for e in presets_list
                if isinstance(e, dict) and CUSTOM_PRESET_ID_RE.match(str(e.get("id", "")).strip())
            }
            differs_from_incoming = set(by_id.keys()) != incoming_ids
            return merged, (changed or differs_from_incoming)
