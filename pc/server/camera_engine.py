"""Virtual camera receiver pushing JPEG frames into OBS Virtual Camera."""

from __future__ import annotations

import io
import threading
import time
from dataclasses import dataclass

import numpy as np
from PIL import Image

try:
    import pyvirtualcam
except Exception:  # pragma: no cover
    pyvirtualcam = None


def unpack_camera_frame(payload: bytes) -> tuple[int, bool, bool, bytes]:
    """Parse optional 4-byte `VD` + rot_quarters + flags header; fallback for plain JPEG."""
    if len(payload) > 4 and payload[:2] == b"VD":
        rot_quarters = payload[2] & 0x03
        flags = payload[3]
        mirror = bool(flags & 0x01)
        crop_16_9 = bool(flags & 0x02)
        return rot_quarters, mirror, crop_16_9, payload[4:]
    return 0, False, False, payload


def crop_to_16_9(frame: np.ndarray) -> np.ndarray:
    """Center-crop any portrait/4:3 frame into even-dimensioned 16:9 landscape output."""
    h, w = frame.shape[:2]
    if w <= 1 or h <= 1:
        return frame
    target_ratio = 16.0 / 9.0
    cur_ratio = w / h
    if abs(cur_ratio - target_ratio) < 0.02 and (w % 2 == 0) and (h % 2 == 0):
        return frame

    if cur_ratio < target_ratio:
        # Taller than 16:9 (e.g. portrait): keep width, center-crop height
        new_h = max(2, int(round(w / target_ratio)) & ~1)
        new_w = w & ~1
        y0 = max(0, (h - new_h) // 2)
        x0 = max(0, (w - new_w) // 2)
        out = frame[y0 : y0 + new_h, x0 : x0 + new_w]
    else:
        # Wider than 16:9: keep height, center-crop width
        new_w = max(2, int(round(h * target_ratio)) & ~1)
        new_h = h & ~1
        x0 = max(0, (w - new_w) // 2)
        y0 = max(0, (h - new_h) // 2)
        out = frame[y0 : y0 + new_h, x0 : x0 + new_w]
    return np.ascontiguousarray(out)


def transform_camera_frame(
    frame: np.ndarray,
    rot_quarters: int,
    mirror: bool,
    crop_16_9: bool = False,
) -> np.ndarray:
    """Rotate clockwise in 90-degree increments, optionally mirror, and optionally crop 16:9."""
    out = frame
    q = rot_quarters & 0x03
    if q:
        out = np.rot90(out, k=-q)
    if mirror:
        out = np.fliplr(out)
    if crop_16_9:
        out = crop_to_16_9(out)
    if not out.flags["C_CONTIGUOUS"]:
        out = np.ascontiguousarray(out)
    return out


@dataclass
class CameraStats:
    active: bool = False
    width: int = 1280
    height: int = 720
    fps: float = 0.0
    target_fps: int = 30
    frames_pushed: int = 0
    dropped_frames: int = 0
    kbps: float = 0.0
    backend_available: bool = pyvirtualcam is not None
    error: str = ""


class CameraEngine:
    """Latest-frame-wins virtual camera pipeline targeting OBS Virtual Camera."""

    def __init__(self) -> None:
        self._lock = threading.RLock()
        self._cond = threading.Condition(self._lock)
        self._latest_jpeg: bytes | None = None
        self._latest_rgb: np.ndarray | None = None
        self._latest_preview_jpeg: bytes | None = None
        self._last_preview_ts: float = 0.0
        self._running = False
        self._worker: threading.Thread | None = None
        self._cam = None
        self._cam_size: tuple[int, int] = (0, 0)
        self._cam_fps: int = 30

        self._stats = CameraStats()
        self._fps_window_start = time.monotonic()
        self._fps_window_frames = 0
        self._fps_window_bytes = 0
        self._stats.dropped_frames = 0
        self._last_preview_ts = 0.0

    def _start_locked(self, width: int = 1280, height: int = 720, fps: int = 30) -> None:
        self._stats.target_fps = max(15, min(60, int(fps)))
        self._stats.width = max(320, min(1920, int(width)))
        self._stats.height = max(240, min(1080, int(height)))
        self._stats.error = ""
        if self._running:
            return
        self._running = True
        self._stats.active = True
        self._fps_window_start = time.monotonic()
        self._fps_window_frames = 0
        self._fps_window_bytes = 0
        self._stats.dropped_frames = 0
        self._last_preview_ts = 0.0
        self._worker = threading.Thread(target=self._run_loop, name="VeloDeckCam", daemon=True)
        self._worker.start()

    def start(self, width: int = 1280, height: int = 720, fps: int = 30) -> None:
        with self._lock:
            self._start_locked(width=width, height=height, fps=fps)

    def stop(self) -> None:
        with self._lock:
            self._running = False
            self._latest_jpeg = None
            self._latest_rgb = None
            self._latest_preview_jpeg = None
            self._last_preview_ts = 0.0
            self._stats.active = False
            self._stats.fps = 0.0
            self._stats.kbps = 0.0
            self._cond.notify_all()
            worker = self._worker
            self._worker = None
        if worker and worker.is_alive() and worker is not threading.current_thread():
            worker.join(timeout=2.0)
        with self._lock:
            self._close_cam()

    def push_jpeg(self, jpeg_bytes: bytes) -> None:
        if not jpeg_bytes:
            return
        with self._lock:
            if not self._running:
                self._start_locked()
            if self._latest_jpeg is not None:
                self._stats.dropped_frames += 1
            self._latest_jpeg = jpeg_bytes
            self._fps_window_bytes += len(jpeg_bytes)
            self._cond.notify()

    def _close_cam(self) -> None:
        if self._cam is not None:
            try:
                self._cam.close()
            except Exception:
                pass
            self._cam = None
            self._cam_size = (0, 0)

    def _ensure_cam(self, width: int, height: int, target_fps: int) -> bool:
        if pyvirtualcam is None:
            with self._lock:
                self._stats.backend_available = False
                self._stats.error = "pyvirtualcam package is not installed."
            return False

        if self._cam is not None and self._cam_size == (width, height):
            return True

        self._close_cam()
        try:
            self._cam = pyvirtualcam.Camera(
                width=width,
                height=height,
                fps=target_fps,
                fmt=pyvirtualcam.PixelFormat.RGB,
                backend="obs",
            )
            self._cam_size = (width, height)
            with self._lock:
                self._stats.backend_available = True
                self._stats.error = ""
            return True
        except Exception as exc:
            with self._lock:
                self._stats.error = (
                    f"Could not open OBS Virtual Camera (another app may be using it): {exc}"
                )
            return False

    def _run_loop(self) -> None:
        try:
            while True:
                with self._lock:
                    while self._running and self._latest_jpeg is None:
                        self._cond.wait(timeout=0.5)
                    if not self._running:
                        break
                    jpeg = self._latest_jpeg
                    self._latest_jpeg = None
                    target_fps = self._stats.target_fps

                if jpeg is None:
                    continue

                try:
                    rot_q, mirror, crop169, jpeg_body = unpack_camera_frame(jpeg)
                    img = Image.open(io.BytesIO(jpeg_body))
                    if img.mode != "RGB":
                        img = img.convert("RGB")
                    frame = transform_camera_frame(
                        np.asarray(img, dtype=np.uint8),
                        rot_q,
                        mirror,
                        crop_16_9=crop169,
                    )
                    height, width = frame.shape[:2]
                    with self._lock:
                        self._latest_rgb = frame
                        if not (rot_q or mirror or crop169):
                            self._latest_preview_jpeg = jpeg_body
                except Exception:
                    continue

                if not self._ensure_cam(width, height, target_fps):
                    time.sleep(0.5)
                    continue

                try:
                    self._cam.send(frame)
                except Exception as exc:
                    with self._lock:
                        self._stats.error = f"Could not send frame: {exc}"
                    self._close_cam()
                    continue

                now = time.monotonic()
                with self._lock:
                    self._stats.width = width
                    self._stats.height = height
                    self._stats.frames_pushed += 1
                    self._fps_window_frames += 1
                    elapsed = now - self._fps_window_start
                    if elapsed >= 1.0:
                        self._stats.fps = round(self._fps_window_frames / elapsed, 1)
                        self._stats.kbps = round((self._fps_window_bytes * 8.0) / (elapsed * 1000.0), 1)
                        self._fps_window_start = now
                        self._fps_window_frames = 0
                        self._fps_window_bytes = 0
        finally:
            with self._lock:
                self._close_cam()

    def get_preview_jpeg(self) -> bytes | None:
        now = time.monotonic()
        with self._lock:
            rgb = self._latest_rgb
            cached = self._latest_preview_jpeg
            if rgb is None:
                return cached
            if cached is not None and (now - self._last_preview_ts) < 0.18:
                return cached

        # Encode downscaled preview lazily outside lock only when PC UI requests it
        try:
            img = Image.fromarray(rgb)
            if img.width > 480:
                img.thumbnail((480, 270), Image.Resampling.BILINEAR)
            pbuf = io.BytesIO()
            img.save(pbuf, format="JPEG", quality=70)
            preview_bytes = pbuf.getvalue()
        except Exception:
            return cached

        with self._lock:
            self._latest_preview_jpeg = preview_bytes
            self._last_preview_ts = now
            return preview_bytes

    def get_stats(self) -> dict[str, object]:
        with self._lock:
            return {
                "active": self._stats.active,
                "width": self._stats.width,
                "height": self._stats.height,
                "fps": self._stats.fps,
                "target_fps": self._stats.target_fps,
                "frames_pushed": self._stats.frames_pushed,
                "dropped_frames": self._stats.dropped_frames,
                "kbps": self._stats.kbps,
                "backend_available": self._stats.backend_available,
                "error": self._stats.error,
            }
