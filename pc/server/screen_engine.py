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

try:
    import numpy as np
except Exception:  # pragma: no cover
    np = None  # type: ignore[assignment]

try:
    import cv2
except Exception:  # pragma: no cover
    cv2 = None  # type: ignore[assignment]

try:
    import dxcam
except Exception:  # pragma: no cover
    dxcam = None  # type: ignore[assignment]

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
    encoder: str = "cv2" if cv2 is not None else "pillow"
    capture_backend: str = "mss"
    error: str = ""


def _encode_jpeg_frame(
    pixels,
    src_w: int,
    src_h: int,
    target_w: int,
    target_h: int,
    quality: int,
    is_bgr: bool = False,
) -> tuple[bytes, int, int]:
    """Encode a BGRA buffer or BGR ndarray to resized JPEG bytes using cv2 (turbo) or Pillow."""
    out_w, out_h = src_w, src_h
    if src_w > target_w or src_h > target_h:
        scale = min(target_w / src_w, target_h / src_h)
        out_w = max(1, int(round(src_w * scale)))
        out_h = max(1, int(round(src_h * scale)))

    if cv2 is not None and np is not None:
        if is_bgr:
            bgr = pixels
        else:
            arr = np.frombuffer(pixels, dtype=np.uint8).reshape((src_h, src_w, 4))
            bgr = arr[:, :, :3]
        if out_w != src_w or out_h != src_h:
            bgr = cv2.resize(bgr, (out_w, out_h), interpolation=cv2.INTER_AREA)
        ok, enc = cv2.imencode(".jpg", bgr, [int(cv2.IMWRITE_JPEG_QUALITY), int(quality)])
        if ok:
            return enc.tobytes(), out_w, out_h

    if is_bgr and np is not None:
        rgb = pixels[:, :, ::-1]
        img = Image.fromarray(rgb, mode="RGB")
    else:
        img = Image.frombytes("RGB", (src_w, src_h), bytes(pixels), "raw", "BGRX")
    if out_w != src_w or out_h != src_h:
        img = img.resize((out_w, out_h), Image.Resampling.BILINEAR, reducing_gap=2.0)
    buf = io.BytesIO()
    img.save(buf, format="JPEG", quality=int(quality), subsampling="4:2:0")
    return buf.getvalue(), img.width, img.height


def _frame_sample_signature(buf) -> bytes:
    """Fast sub-millisecond stride sample for dirty-frame detection."""
    mv = memoryview(buf)
    if mv.ndim > 1:
        mv = mv.cast("B")
    return bytes(mv[::2048])


class ScreenSession:
    """Thread-affine persistent mss (+ optional DXGI dxcam) session for low-latency capture."""

    KEYFRAME_INTERVAL_S = 0.75

    def __init__(self, engine: ScreenEngine, use_dxcam: bool = False) -> None:
        self._engine = engine
        self._use_dxcam = use_dxcam and (dxcam is not None)
        self._sct = None
        self._dx_cam = None
        self._dx_monitor = -1
        self._dx_failed = False
        self._monitors: list[dict[str, int]] = []
        self._monitors_refreshed_at: float = 0.0
        self._last_sig: bytes | None = None
        self._last_sent_ts: float = 0.0
        self._last_cfg: tuple[int, int, int, int] | None = None

    def __enter__(self) -> ScreenSession:
        self._sct = _open_mss()
        if self._sct is not None:
            self._monitors = self._engine._extract_monitors(self._sct)
            self._monitors_refreshed_at = time.monotonic()
        return self

    def __exit__(self, exc_type, exc, tb) -> None:
        self._close_dxcam()
        if self._sct is not None:
            try:
                self._sct.close()
            except Exception:
                pass
            self._sct = None

    def _close_dxcam(self) -> None:
        if self._dx_cam is not None:
            try:
                self._dx_cam.release()
            except Exception:
                pass
            self._dx_cam = None
            self._dx_monitor = -1

    def force_keyframe(self) -> None:
        """Force the next capture call to emit a full JPEG regardless of dirty-frame check."""
        self._last_sig = None
        self._last_cfg = None

    def _grab_dxcam_bgr(self, monitor_idx: int):
        if not self._use_dxcam or self._dx_failed or dxcam is None:
            return None
        try:
            if self._dx_cam is None or self._dx_monitor != monitor_idx:
                self._close_dxcam()
                self._dx_cam = dxcam.create(
                    output_idx=max(0, monitor_idx - 1),
                    output_color="BGR",
                    backend="dxgi",
                    processor_backend="cv2",
                )
                self._dx_monitor = monitor_idx
            frame = self._dx_cam.grab(new_frame_only=False)
            if frame is None:
                self._dx_failed = True
                self._close_dxcam()
                return None
            return frame
        except Exception:
            self._dx_failed = True
            self._close_dxcam()
            return None

    def capture_framed_jpeg(
        self,
        width: int = 1280,
        height: int = 720,
        quality: int = 72,
        monitor: int = 1,
        cursor_pos_fn: Callable[[tuple[int, int, int, int] | None], tuple[float, float]] | None = None,
        skip_unchanged: bool = False,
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

        target_w = max(480, min(1920, int(width)))
        target_h = max(270, min(1080, int(height)))
        q = max(40, min(92, int(quality)))
        cfg_key = (target_w, target_h, q, int(monitor))

        monitors = self._sct.monitors
        if len(monitors) <= 1:
            return None
        idx = max(1, min(int(monitor), len(monitors) - 1))
        mon = monitors[idx]
        mon_rect = (int(mon["left"]), int(mon["top"]), int(mon["width"]), int(mon["height"]))

        bgr_frame = self._grab_dxcam_bgr(idx)
        if bgr_frame is not None:
            cx, cy = cursor_pos_fn(mon_rect) if cursor_pos_fn else (0.5, 0.5)
            sig = _frame_sample_signature(bgr_frame)
            if (
                skip_unchanged
                and self._last_sig == sig
                and self._last_cfg == cfg_key
                and (now - self._last_sent_ts) < self.KEYFRAME_INTERVAL_S
            ):
                return None
            src_h, src_w = bgr_frame.shape[:2]
            jpeg_bytes, out_w, out_h = _encode_jpeg_frame(
                bgr_frame, src_w, src_h, target_w, target_h, q, is_bgr=True
            )
            self._last_sig = sig
            self._last_sent_ts = now
            self._last_cfg = cfg_key
            self._engine._record_frame_meta(out_w, out_h, idx, backend="dxgi")
            return pack_screen_frame(jpeg_bytes, cx, cy)

        try:
            raw = self._sct.grab(mon)
            cx, cy = cursor_pos_fn(mon_rect) if cursor_pos_fn else (0.5, 0.5)
            sig = _frame_sample_signature(raw.bgra)
            if (
                skip_unchanged
                and self._last_sig == sig
                and self._last_cfg == cfg_key
                and (now - self._last_sent_ts) < self.KEYFRAME_INTERVAL_S
            ):
                return None
            jpeg_bytes, out_w, out_h = _encode_jpeg_frame(
                raw.bgra, raw.size[0], raw.size[1], target_w, target_h, q, is_bgr=False
            )
            self._last_sig = sig
            self._last_sent_ts = now
            self._last_cfg = cfg_key
            self._engine._record_frame_meta(out_w, out_h, idx, backend="mss")
            return pack_screen_frame(jpeg_bytes, cx, cy)
        except Exception as exc:
            self._engine._record_error(f"Screen capture failed: {exc}")
            return None


class ScreenEngine:
    """Captures selected monitor frames as resized JPEGs on demand."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._stats = ScreenStats()
        self._monitors_cache: list[dict[str, int]] = []
        self._monitors_cache_ts: float = 0.0

    def open_session(self, use_dxcam: bool = False) -> ScreenSession:
        return ScreenSession(self, use_dxcam=use_dxcam)

    def _record_frame_meta(self, width: int, height: int, monitor: int, backend: str = "mss") -> None:
        with self._lock:
            self._stats.active = True
            self._stats.width = width
            self._stats.height = height
            self._stats.monitor = monitor
            self._stats.capture_backend = backend
            self._stats.encoder = "cv2" if cv2 is not None else "pillow"
            self._stats.error = ""

    def _record_error(self, msg: str) -> None:
        with self._lock:
            self._stats.error = msg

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
            jpeg_bytes, out_w, out_h = _encode_jpeg_frame(
                raw.bgra, raw.size[0], raw.size[1], target_w, target_h, q, is_bgr=False
            )
            self._record_frame_meta(out_w, out_h, idx, backend="mss")
            return pack_screen_frame(jpeg_bytes, cx, cy)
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
                "encoder": self._stats.encoder,
                "capture_backend": self._stats.capture_backend,
                "error": self._stats.error,
            }
