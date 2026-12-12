"""Fast PC screen capture engine using mss for Remote Desktop streaming."""

from __future__ import annotations

import io
import struct
import threading
import time
from dataclasses import dataclass
from typing import Callable

from PIL import Image

from .protocol import clamp_float

SCREEN_HEADER_STRUCT = struct.Struct("<2sHH")
CURSOR_PACKET_STRUCT = struct.Struct("<2sHHB")
CURSOR_FLAG_VISIBLE = 0x01


def pack_cursor_packet(cx: float, cy: float, visible: bool) -> bytes:
    """7-byte `VC` packet streamed between frames so the phone cursor is not tied to the video FPS."""
    ux = int(round(clamp_float(cx, 0.0, 1.0) * 65535.0))
    uy = int(round(clamp_float(cy, 0.0, 1.0) * 65535.0))
    return CURSOR_PACKET_STRUCT.pack(b"VC", ux, uy, CURSOR_FLAG_VISIBLE if visible else 0)


def pack_screen_frame(jpeg_bytes: bytes, cx: float, cy: float) -> bytes:
    """Prefix JPEG screen frame with 6-byte `VS` header carrying normalized cursor coordinates."""
    ux = int(round(clamp_float(cx, 0.0, 1.0) * 65535.0))
    uy = int(round(clamp_float(cy, 0.0, 1.0) * 65535.0))
    return SCREEN_HEADER_STRUCT.pack(b"VS", ux, uy) + jpeg_bytes

try:
    import mss
except Exception:  # pragma: no cover
    mss = None


def _open_mss():
    if mss is None:
        return None
    factory = getattr(mss, "MSS", None) or getattr(mss, "mss", None)
    return factory() if factory is not None else None


@dataclass
class ScreenStats:
    active: bool = False
    width: int = 1280
    height: int = 720
    fps: float = 0.0
    monitor: int = 1
    error: str = ""


class ScreenSession:
    """Thread-affine persistent mss session so GDI capture handles stay open across frames."""

    def __init__(self, engine: ScreenEngine) -> None:
        self._engine = engine
        self._sct = None
        self._monitors: list[dict[str, int]] = []
        self._monitors_refreshed_at: float = 0.0

    def __enter__(self) -> ScreenSession:
        self._sct = _open_mss()
        if self._sct is not None:
            self._monitors = self._engine._extract_monitors(self._sct)
            self._monitors_refreshed_at = time.monotonic()
        return self

    def __exit__(self, exc_type, exc, tb) -> None:
        if self._sct is not None:
            try:
                self._sct.close()
            except Exception:
                pass
            self._sct = None

    def capture_framed_jpeg(
        self,
        width: int = 1280,
        height: int = 720,
        quality: int = 72,
        monitor: int = 1,
        cursor_pos_fn: Callable[[tuple[int, int, int, int] | None], tuple[float, float]] | None = None,
    ) -> bytes | None:
        if self._sct is None:
            return self._engine.capture_framed_jpeg(width, height, quality, monitor, cursor_pos_fn)
        now = time.monotonic()
        if (
            not self._monitors
            or (now - self._monitors_refreshed_at) >= 5.0
            or monitor < 1
            or monitor > len(self._monitors)
        ):
            self._monitors = self._engine._extract_monitors(self._sct)
            self._monitors_refreshed_at = now
        return self._engine._capture_with_sct(
            self._sct,
            width,
            height,
            quality,
            monitor,
            cursor_pos_fn,
            refresh_monitors=False,
        )


class ScreenEngine:
    """Captures selected monitor frames as resized JPEGs on demand."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._stats = ScreenStats()
        self._monitors_cache: list[dict[str, int]] = []
        self._monitors_cache_ts: float = 0.0

    def open_session(self) -> ScreenSession:
        return ScreenSession(self)

    def _extract_monitors(self, sct) -> list[dict[str, int]]:
        result: list[dict[str, int]] = []
        for idx, mon in enumerate(sct.monitors):
            if idx == 0:
                continue
            result.append(
                {
                    "index": idx,
                    "left": int(mon["left"]),
                    "top": int(mon["top"]),
                    "width": int(mon["width"]),
                    "height": int(mon["height"]),
                }
            )
        with self._lock:
            self._monitors_cache = result
            self._monitors_cache_ts = time.monotonic()
        return result

    def get_monitors(self) -> list[dict[str, int]]:
        if mss is None:
            return []
        # Opening an mss session is expensive (GDI handles); the dashboard polls
        # build_status() at 20 Hz on the asyncio loop, so reuse the cache for a
        # couple of seconds. Monitor hot-plug still shows up within that window.
        with self._lock:
            cached = list(self._monitors_cache)
            fresh = bool(cached) and (time.monotonic() - self._monitors_cache_ts) < 2.0
        if fresh:
            return cached
        try:
            with _open_mss() as sct:
                return self._extract_monitors(sct)
        except Exception:
            with self._lock:
                return list(self._monitors_cache)

    def get_monitor_rect(self, monitor: int = 1) -> tuple[int, int, int, int] | None:
        with self._lock:
            cached = list(self._monitors_cache)
            fresh = bool(cached) and (self._stats.active or (time.monotonic() - self._monitors_cache_ts) < 5.0)
        if fresh:
            idx = max(1, min(int(monitor), len(cached)))
            mon = cached[idx - 1]
            return mon["left"], mon["top"], mon["width"], mon["height"]

        if mss is None:
            return None
        try:
            with _open_mss() as sct:
                mons = self._extract_monitors(sct)
                if not mons:
                    return None
                idx = max(1, min(int(monitor), len(mons)))
                mon = mons[idx - 1]
                return mon["left"], mon["top"], mon["width"], mon["height"]
        except Exception:
            return None

    def set_active(self, active: bool) -> None:
        with self._lock:
            self._stats.active = active
            if not active:
                self._stats.fps = 0.0

    def _capture_with_sct(
        self,
        sct,
        width: int = 1280,
        height: int = 720,
        quality: int = 72,
        monitor: int = 1,
        cursor_pos_fn: Callable[[tuple[int, int, int, int] | None], tuple[float, float]] | None = None,
        refresh_monitors: bool = True,
    ) -> bytes | None:
        target_w = max(480, min(1920, int(width)))
        target_h = max(270, min(1080, int(height)))
        q = max(40, min(92, int(quality)))
        try:
            if refresh_monitors:
                self._extract_monitors(sct)
            monitors = sct.monitors
            idx = max(1, min(int(monitor), len(monitors) - 1))
            mon = monitors[idx]
            mon_rect = (int(mon["left"]), int(mon["top"]), int(mon["width"]), int(mon["height"]))
            raw = sct.grab(mon)
            # Sample right after the grab so the header matches the pixels, not the encode end.
            cx, cy = cursor_pos_fn(mon_rect) if cursor_pos_fn else (0.5, 0.5)
            img = Image.frombytes("RGB", raw.size, raw.bgra, "raw", "BGRX")
            if img.width > target_w or img.height > target_h:
                scale = min(target_w / img.width, target_h / img.height)
                new_w = max(1, int(round(img.width * scale)))
                new_h = max(1, int(round(img.height * scale)))
                img = img.resize((new_w, new_h), Image.Resampling.BILINEAR, reducing_gap=2.0)
            buf = io.BytesIO()
            img.save(buf, format="JPEG", quality=q, subsampling="4:2:0")
            with self._lock:
                self._stats.active = True
                self._stats.width = img.width
                self._stats.height = img.height
                self._stats.monitor = idx
                self._stats.error = ""
            return pack_screen_frame(buf.getvalue(), cx, cy)
        except Exception as exc:
            with self._lock:
                self._stats.error = f"Screen capture failed: {exc}"
            return None

    def capture_framed_jpeg(
        self,
        width: int = 1280,
        height: int = 720,
        quality: int = 72,
        monitor: int = 1,
        cursor_pos_fn: Callable[[tuple[int, int, int, int] | None], tuple[float, float]] | None = None,
    ) -> bytes | None:
        if mss is None:
            with self._lock:
                self._stats.error = "mss package is not installed."
            return None
        try:
            with _open_mss() as sct:
                return self._capture_with_sct(sct, width, height, quality, monitor, cursor_pos_fn)
        except Exception as exc:
            with self._lock:
                self._stats.error = f"Screen capture failed: {exc}"
            return None

    def record_fps(self, fps: float) -> None:
        with self._lock:
            self._stats.fps = round(fps, 1)

    def get_stats(self) -> dict[str, object]:
        with self._lock:
            return {
                "active": self._stats.active,
                "width": self._stats.width,
                "height": self._stats.height,
                "fps": self._stats.fps,
                "monitor": self._stats.monitor,
                "error": self._stats.error,
            }
