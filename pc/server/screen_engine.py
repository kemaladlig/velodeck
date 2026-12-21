"""Fast PC screen capture engine using mss for Remote Desktop streaming."""

from __future__ import annotations

import ctypes
import io
import struct
import sys
import threading
import time
from ctypes import wintypes
from dataclasses import dataclass
from typing import Callable

from PIL import Image, ImageDraw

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


IS_WINDOWS = sys.platform == "win32"

if IS_WINDOWS:
    _user32 = ctypes.WinDLL("user32", use_last_error=True)
    _gdi32 = ctypes.WinDLL("gdi32", use_last_error=True)

    class _CURSORINFO(ctypes.Structure):
        _fields_ = [
            ("cbSize", wintypes.DWORD),
            ("flags", wintypes.DWORD),
            ("hCursor", wintypes.HANDLE),
            ("ptScreenPos", wintypes.POINT),
        ]

    class _ICONINFO(ctypes.Structure):
        _fields_ = [
            ("fIcon", wintypes.BOOL),
            ("xHotspot", wintypes.DWORD),
            ("yHotspot", wintypes.DWORD),
            ("hbmMask", wintypes.HBITMAP),
            ("hbmColor", wintypes.HBITMAP),
        ]

    class _BITMAP(ctypes.Structure):
        _fields_ = [
            ("bmType", wintypes.LONG),
            ("bmWidth", wintypes.LONG),
            ("bmHeight", wintypes.LONG),
            ("bmWidthBytes", wintypes.LONG),
            ("bmPlanes", wintypes.WORD),
            ("bmBitsPixel", wintypes.WORD),
            ("bmBits", ctypes.c_void_p),
        ]

    class _BITMAPINFOHEADER(ctypes.Structure):
        _fields_ = [
            ("biSize", wintypes.DWORD),
            ("biWidth", wintypes.LONG),
            ("biHeight", wintypes.LONG),
            ("biPlanes", wintypes.WORD),
            ("biBitCount", wintypes.WORD),
            ("biCompression", wintypes.DWORD),
            ("biSizeImage", wintypes.DWORD),
            ("biXPelsPerMeter", wintypes.LONG),
            ("biYPelsPerMeter", wintypes.LONG),
            ("biClrUsed", wintypes.DWORD),
            ("biClrImportant", wintypes.DWORD),
        ]

    _OpenInputDesktop = _user32.OpenInputDesktop
    _OpenInputDesktop.argtypes = (wintypes.DWORD, wintypes.BOOL, wintypes.DWORD)
    _OpenInputDesktop.restype = wintypes.HANDLE
    _CloseDesktop = _user32.CloseDesktop
    _CloseDesktop.argtypes = (wintypes.HANDLE,)
    _CloseDesktop.restype = wintypes.BOOL
    _GetUserObjectInformationW = _user32.GetUserObjectInformationW
    _GetUserObjectInformationW.argtypes = (
        wintypes.HANDLE,
        ctypes.c_int,
        ctypes.c_void_p,
        wintypes.DWORD,
        ctypes.POINTER(wintypes.DWORD),
    )
    _GetUserObjectInformationW.restype = wintypes.BOOL
    _GetCursorInfo = _user32.GetCursorInfo
    _GetCursorInfo.argtypes = (ctypes.POINTER(_CURSORINFO),)
    _GetCursorInfo.restype = wintypes.BOOL
    _GetIconInfo = _user32.GetIconInfo
    _GetIconInfo.argtypes = (wintypes.HANDLE, ctypes.POINTER(_ICONINFO))
    _GetIconInfo.restype = wintypes.BOOL
    _DrawIconEx = _user32.DrawIconEx
    _DrawIconEx.argtypes = (
        wintypes.HDC,
        ctypes.c_int,
        ctypes.c_int,
        wintypes.HANDLE,
        ctypes.c_int,
        ctypes.c_int,
        wintypes.UINT,
        wintypes.HBRUSH,
        wintypes.UINT,
    )
    _DrawIconEx.restype = wintypes.BOOL

    _GetObjectW = _gdi32.GetObjectW
    _GetObjectW.argtypes = (wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p)
    _GetObjectW.restype = ctypes.c_int
    _CreateCompatibleDC = _gdi32.CreateCompatibleDC
    _CreateCompatibleDC.argtypes = (wintypes.HDC,)
    _CreateCompatibleDC.restype = wintypes.HDC
    _DeleteDC = _gdi32.DeleteDC
    _DeleteDC.argtypes = (wintypes.HDC,)
    _DeleteDC.restype = wintypes.BOOL
    _CreateDIBSection = _gdi32.CreateDIBSection
    _CreateDIBSection.argtypes = (
        wintypes.HDC,
        ctypes.c_void_p,
        wintypes.UINT,
        ctypes.POINTER(ctypes.c_void_p),
        wintypes.HANDLE,
        wintypes.DWORD,
    )
    _CreateDIBSection.restype = wintypes.HBITMAP
    _SelectObject = _gdi32.SelectObject
    _SelectObject.argtypes = (wintypes.HDC, wintypes.HANDLE)
    _SelectObject.restype = wintypes.HANDLE
    _DeleteObject = _gdi32.DeleteObject
    _DeleteObject.argtypes = (wintypes.HANDLE,)
    _DeleteObject.restype = wintypes.BOOL
    _GdiFlush = _gdi32.GdiFlush
    _GdiFlush.argtypes = ()
    _GdiFlush.restype = wintypes.BOOL


def is_secure_desktop_active() -> bool:
    """Return True when Windows has switched to Secure Desktop (UAC prompt / Lock screen)."""
    if not IS_WINDOWS:
        return False
    hdesk = _OpenInputDesktop(0, False, 0x0001)
    if not hdesk:
        return True
    try:
        buf = ctypes.create_unicode_buffer(128)
        needed = wintypes.DWORD()
        if not _GetUserObjectInformationW(hdesk, 2, buf, ctypes.sizeof(buf), ctypes.byref(needed)):
            return True
        return buf.value.strip().lower() != "default"
    finally:
        _CloseDesktop(hdesk)


class CursorRenderer:
    """Thread-affine Win32 cursor compositor using a single reusable 128x128 DIBSection."""

    _DIB_SIZE = 128

    def __init__(self) -> None:
        self._hdc = None
        self._hbmp = None
        self._old_bmp = None
        self._dib = None
        self._meta_cache: dict[int, tuple[int, int, int, int]] = {}
        if IS_WINDOWS and np is not None:
            try:
                hdc = _CreateCompatibleDC(None)
                if hdc:
                    bmi = _BITMAPINFOHEADER(
                        biSize=ctypes.sizeof(_BITMAPINFOHEADER),
                        biWidth=self._DIB_SIZE,
                        biHeight=-self._DIB_SIZE,
                        biPlanes=1,
                        biBitCount=32,
                        biCompression=0,
                    )
                    bits = ctypes.c_void_p()
                    hbmp = _CreateDIBSection(hdc, ctypes.byref(bmi), 0, ctypes.byref(bits), None, 0)
                    if hbmp and bits.value:
                        self._hdc = hdc
                        self._hbmp = hbmp
                        self._old_bmp = _SelectObject(hdc, hbmp)
                        arr_type = ctypes.c_uint8 * (self._DIB_SIZE * self._DIB_SIZE * 4)
                        self._dib = np.ctypeslib.as_array(arr_type.from_address(bits.value)).reshape(
                            (self._DIB_SIZE, self._DIB_SIZE, 4)
                        )
                    else:
                        if hbmp:
                            _DeleteObject(hbmp)
                        _DeleteDC(hdc)
            except Exception:
                self.close()

    def close(self) -> None:
        if not IS_WINDOWS:
            return
        if self._hdc and self._old_bmp:
            try:
                _SelectObject(self._hdc, self._old_bmp)
            except Exception:
                pass
            self._old_bmp = None
        if self._hbmp:
            try:
                _DeleteObject(self._hbmp)
            except Exception:
                pass
            self._hbmp = None
        if self._hdc:
            try:
                _DeleteDC(self._hdc)
            except Exception:
                pass
            self._hdc = None
        self._dib = None
        self._meta_cache.clear()

    def _get_cursor_meta(self, hcursor: int) -> tuple[int, int, int, int] | None:
        cached = self._meta_cache.get(hcursor)
        if cached is not None:
            return cached
        ii = _ICONINFO()
        if not _GetIconInfo(hcursor, ctypes.byref(ii)):
            return None
        try:
            bm = _BITMAP()
            src_bmp = ii.hbmColor or ii.hbmMask
            if not src_bmp or not _GetObjectW(src_bmp, ctypes.sizeof(_BITMAP), ctypes.byref(bm)):
                return None
            iw = max(16, min(self._DIB_SIZE, int(bm.bmWidth)))
            raw_h = int(bm.bmHeight) if ii.hbmColor else int(bm.bmHeight) // 2
            ih = max(16, min(self._DIB_SIZE, raw_h))
            meta = (int(ii.xHotspot), int(ii.yHotspot), iw, ih)
            if len(self._meta_cache) >= 64:
                self._meta_cache.clear()
            self._meta_cache[hcursor] = meta
            return meta
        finally:
            if ii.hbmColor:
                _DeleteObject(ii.hbmColor)
            if ii.hbmMask:
                _DeleteObject(ii.hbmMask)

    def get_cursor_state(
        self,
        monitor_rect: tuple[int, int, int, int],
    ) -> tuple[bool, int, int, int, float, float]:
        """Return (visible_on_monitor, px, py, hcursor, nx, ny)."""
        if not IS_WINDOWS:
            return False, 0, 0, 0, 0.5, 0.5
        ci = _CURSORINFO()
        ci.cbSize = ctypes.sizeof(_CURSORINFO)
        if not _GetCursorInfo(ctypes.byref(ci)):
            return False, 0, 0, 0, 0.5, 0.5
        px = int(ci.ptScreenPos.x)
        py = int(ci.ptScreenPos.y)
        mx, my, mw, mh = monitor_rect
        nx = clamp_float((px - mx) / max(1, mw - 1), 0.0, 1.0)
        ny = clamp_float((py - my) / max(1, mh - 1), 0.0, 1.0)
        showing = bool(ci.flags & 0x0001) and bool(ci.hCursor)
        inside = mx <= px < mx + mw and my <= py < my + mh
        return showing and inside, px, py, int(ci.hCursor or 0), nx, ny

    def draw_on_bgr(
        self,
        bgr,
        monitor_rect: tuple[int, int, int, int],
        cursor_state: tuple[bool, int, int, int, float, float] | None = None,
        scale_x: float = 1.0,
        scale_y: float = 1.0,
    ) -> None:
        if not IS_WINDOWS or self._hdc is None or self._dib is None or bgr is None:
            return
        state = cursor_state or self.get_cursor_state(monitor_rect)
        visible, px, py, hcursor, _, _ = state
        if not visible or not hcursor:
            return
        meta = self._get_cursor_meta(hcursor)
        if meta is None:
            return
        hx, hy, iw, ih = meta
        min_draw = min(iw, 18) if iw > 0 else 16
        min_draw_h = min(ih, 18) if ih > 0 else 16
        draw_w = max(min_draw, min(self._DIB_SIZE, int(round(iw * scale_x))))
        draw_h = max(min_draw_h, min(self._DIB_SIZE, int(round(ih * scale_y))))
        eff_sx = draw_w / max(1, iw)
        eff_sy = draw_h / max(1, ih)
        draw_hx = int(round(hx * eff_sx))
        draw_hy = int(round(hy * eff_sy))

        mx, my, _, _ = monitor_rect
        x0 = int(round((px - mx) * scale_x)) - draw_hx
        y0 = int(round((py - my) * scale_y)) - draw_hy
        frame_h, frame_w = bgr.shape[:2]
        dst_x0 = max(0, x0)
        dst_y0 = max(0, y0)
        dst_x1 = min(frame_w, x0 + draw_w)
        dst_y1 = min(frame_h, y0 + draw_h)
        pw = dst_x1 - dst_x0
        ph = dst_y1 - dst_y0
        if pw <= 0 or ph <= 0:
            return

        self._dib[:ph, :pw, :3] = bgr[dst_y0:dst_y1, dst_x0:dst_x1]
        self._dib[:ph, :pw, 3] = 255
        _DrawIconEx(self._hdc, x0 - dst_x0, y0 - dst_y0, hcursor, draw_w, draw_h, 0, None, 0x0003)
        _GdiFlush()
        bgr[dst_y0:dst_y1, dst_x0:dst_x1] = self._dib[:ph, :pw, :3]


def _build_secure_desktop_jpeg(width: int, height: int, quality: int) -> bytes:
    """Render an informative keepalive JPEG while Windows UAC / Secure Desktop blocks capture."""
    out_w = max(480, min(1920, int(width)))
    out_h = max(270, min(1080, int(height)))
    img = Image.new("RGB", (out_w, out_h), (11, 13, 18))
    draw = ImageDraw.Draw(img)
    cx, cy = out_w // 2, out_h // 2
    box_w = min(out_w - 48, 620)
    box_h = 150
    x0, y0 = cx - box_w // 2, cy - box_h // 2
    draw.rounded_rectangle(
        (x0, y0, x0 + box_w, y0 + box_h),
        radius=16,
        fill=(22, 27, 38),
        outline=(245, 158, 11),
        width=2,
    )
    draw.text((cx, cy - 26), "Windows Admin (UAC) Prompt Active", fill=(245, 158, 11), anchor="mm")
    draw.text(
        (cx, cy + 6),
        "Windows blocks remote capture on the Secure Desktop.",
        fill=(226, 232, 240),
        anchor="mm",
    )
    draw.text(
        (cx, cy + 34),
        "Enable the optional UAC Helper on PC (Run as Admin) to approve remotely.",
        fill=(148, 163, 184),
        anchor="mm",
    )
    buf = io.BytesIO()
    img.save(buf, format="JPEG", quality=max(40, min(90, int(quality))), subsampling="4:2:0")
    return buf.getvalue()


@dataclass
class ScreenStats:
    active: bool = False
    width: int = 1280
    height: int = 720
    fps: float = 0.0
    monitor: int = 1
    encoder: str = "cv2" if cv2 is not None else "pillow"
    capture_backend: str = "mss"
    secure_desktop: bool = False
    error: str = ""


def _encode_jpeg_frame(
    pixels,
    src_w: int,
    src_h: int,
    target_w: int,
    target_h: int,
    quality: int,
    is_bgr: bool = False,
    cursor_renderer: CursorRenderer | None = None,
    mon_rect: tuple[int, int, int, int] | None = None,
    cursor_state: tuple[bool, int, int, int, float, float] | None = None,
) -> tuple[bytes, int, int]:
    """Encode a BGRA buffer or BGR ndarray to resized JPEG bytes using cv2 (turbo) or Pillow."""
    out_w, out_h = src_w, src_h
    if src_w > target_w or src_h > target_h:
        scale = min(target_w / src_w, target_h / src_h)
        out_w = max(1, int(round(src_w * scale)))
        out_h = max(1, int(round(src_h * scale)))

    if cv2 is not None and np is not None:
        if is_bgr:
            # Never mutate dxcam's reusable internal frame buffer in place (prevents ghost cursors
            # and keeps dirty-frame signatures clean); resize first so the drawn cursor stays crisp.
            if out_w != src_w or out_h != src_h:
                bgr = cv2.resize(pixels, (out_w, out_h), interpolation=cv2.INTER_LINEAR)
                if cursor_renderer is not None and mon_rect is not None:
                    cursor_renderer.draw_on_bgr(
                        bgr,
                        mon_rect,
                        cursor_state=cursor_state,
                        scale_x=out_w / max(1, src_w),
                        scale_y=out_h / max(1, src_h),
                    )
            else:
                bgr = pixels.copy()
                if cursor_renderer is not None and mon_rect is not None:
                    cursor_renderer.draw_on_bgr(bgr, mon_rect, cursor_state=cursor_state)
        else:
            arr = np.frombuffer(pixels, dtype=np.uint8).reshape((src_h, src_w, 4))
            if out_w != src_w or out_h != src_h:
                bgr = cv2.resize(arr[:, :, :3], (out_w, out_h), interpolation=cv2.INTER_LINEAR)
                if cursor_renderer is not None and mon_rect is not None:
                    cursor_renderer.draw_on_bgr(
                        bgr,
                        mon_rect,
                        cursor_state=cursor_state,
                        scale_x=out_w / max(1, src_w),
                        scale_y=out_h / max(1, src_h),
                    )
            else:
                bgr = arr[:, :, :3].copy()
                if cursor_renderer is not None and mon_rect is not None:
                    cursor_renderer.draw_on_bgr(bgr, mon_rect, cursor_state=cursor_state)
        ok, enc = cv2.imencode(".jpg", bgr, [int(cv2.IMWRITE_JPEG_QUALITY), int(quality)])
        if ok:
            return enc.tobytes(), out_w, out_h

    if np is not None:
        if is_bgr:
            bgr_copy = pixels.copy()
        else:
            bgr_copy = np.frombuffer(pixels, dtype=np.uint8).reshape((src_h, src_w, 4))[:, :, :3].copy()
        if cursor_renderer is not None and mon_rect is not None:
            cursor_renderer.draw_on_bgr(bgr_copy, mon_rect, cursor_state=cursor_state)
        img = Image.fromarray(bgr_copy[:, :, ::-1], mode="RGB")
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
    """Thread-affine persistent mss (+ optional non-blocking DXGI dxcam) session for low-latency capture."""

    KEYFRAME_INTERVAL_S = 0.75
    SECURE_HEARTBEAT_S = 0.45

    def __init__(
        self,
        engine: ScreenEngine,
        use_dxcam: bool = False,
        uac_capture_fn: Callable[[int, int, int, int], bytes | None] | None = None,
    ) -> None:
        self._engine = engine
        self._use_dxcam = use_dxcam and (dxcam is not None)
        self._uac_capture_fn = uac_capture_fn
        self._sct = None
        self._dx_cam = None
        self._dx_monitor = -1
        self._dx_retry_at: float = 0.0
        self._in_secure_desktop = False
        self._uac_cache: tuple[tuple[int, int, int], bytes] | None = None
        self._last_uac_sent_ts: float = 0.0
        self._cursor = CursorRenderer()
        self._monitors: list[dict[str, int]] = []
        self._monitors_refreshed_at: float = 0.0
        self._last_sig: tuple[bytes, tuple[bool, int, int, int] | None] | None = None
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
        self._cursor.close()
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

    def _reopen_mss(self) -> None:
        if self._sct is not None:
            try:
                self._sct.close()
            except Exception:
                pass
        self._sct = _open_mss()

    def force_keyframe(self) -> None:
        """Force the next capture call to emit a full JPEG regardless of dirty-frame check."""
        self._last_sig = None
        self._last_cfg = None

    def _grab_dxcam_bgr(self, monitor_idx: int, mon_rect: tuple[int, int, int, int]):
        if not self._use_dxcam or dxcam is None:
            return None
        now = time.monotonic()
        if now < self._dx_retry_at:
            return None
        try:
            if self._dx_cam is None or self._dx_monitor != monitor_idx:
                self._close_dxcam()
                cam = dxcam.create(
                    output_idx=max(0, monitor_idx - 1),
                    output_color="BGR",
                    backend="dxgi",
                    processor_backend="cv2",
                )
                # Disarm dxcam's blocking infinite recovery loop so UAC / mode switches never hang.
                def _abort_recover() -> None:
                    raise RuntimeError("DXGI output access lost")

                cam._recover_output = _abort_recover  # type: ignore[method-assign]
                self._dx_cam = cam
                self._dx_monitor = monitor_idx
            frame = self._dx_cam.grab(new_frame_only=False)
            if frame is None:
                return None
            sh, sw = frame.shape[:2]
            if sw != mon_rect[2] or sh != mon_rect[3]:
                self._close_dxcam()
                self._dx_retry_at = now + 5.0
                return None
            return frame
        except Exception:
            self._close_dxcam()
            self._dx_retry_at = now + 0.75
            return None

    def _emit_secure_desktop_frame(
        self,
        target_w: int,
        target_h: int,
        q: int,
        monitor_idx: int,
        skip_unchanged: bool,
        now: float,
    ) -> bytes | None:
        if self._uac_capture_fn is not None:
            try:
                live_uac = self._uac_capture_fn(target_w, target_h, q, monitor_idx)
            except Exception:
                live_uac = None
            if live_uac:
                self._last_uac_sent_ts = now
                self._engine._record_frame_meta(
                    target_w, target_h, monitor_idx, backend="uac_live", secure_desktop=True
                )
                return live_uac
        if skip_unchanged and (now - self._last_uac_sent_ts) < self.SECURE_HEARTBEAT_S:
            return None
        key = (target_w, target_h, q)
        if self._uac_cache is None or self._uac_cache[0] != key:
            self._uac_cache = (key, _build_secure_desktop_jpeg(target_w, target_h, q))
        self._last_uac_sent_ts = now
        self._engine._record_frame_meta(target_w, target_h, monitor_idx, backend="uac", secure_desktop=True)
        return pack_screen_frame(self._uac_cache[1], 0.5, 0.5)

    def capture_framed_jpeg(
        self,
        width: int = 1280,
        height: int = 720,
        quality: int = 72,
        monitor: int = 1,
        cursor_pos_fn: Callable[[tuple[int, int, int, int] | None], tuple[float, float]] | None = None,
        skip_unchanged: bool = False,
        draw_cursor: bool = False,
    ) -> bytes | None:
        if self._sct is None:
            return self._engine.capture_framed_jpeg(width, height, quality, monitor, cursor_pos_fn)
        now = time.monotonic()
        target_w = max(480, min(1920, int(width)))
        target_h = max(270, min(1080, int(height)))
        q = max(40, min(92, int(quality)))
        cfg_key = (target_w, target_h, q, int(monitor))

        if self._in_secure_desktop:
            if is_secure_desktop_active():
                return self._emit_secure_desktop_frame(target_w, target_h, q, monitor, skip_unchanged, now)
            self._in_secure_desktop = False
            self._dx_retry_at = 0.0
            self._reopen_mss()
            self.force_keyframe()
            self._engine._record_secure_desktop(False)

        if (
            not self._monitors
            or (now - self._monitors_refreshed_at) >= 5.0
            or monitor < 1
            or monitor > len(self._monitors)
        ):
            self._monitors = self._engine._extract_monitors(self._sct)
            self._monitors_refreshed_at = now

        monitors = self._sct.monitors
        if len(monitors) <= 1:
            return None
        idx = max(1, min(int(monitor), len(monitors) - 1))
        mon = monitors[idx]
        mon_rect = (int(mon["left"]), int(mon["top"]), int(mon["width"]), int(mon["height"]))

        cursor_state = self._cursor.get_cursor_state(mon_rect) if draw_cursor else None
        cursor_sig = (cursor_state[0], cursor_state[1], cursor_state[2], cursor_state[3]) if cursor_state else None

        bgr_frame = self._grab_dxcam_bgr(idx, mon_rect)
        if bgr_frame is None and self._use_dxcam and now >= self._dx_retry_at and is_secure_desktop_active():
            self._close_dxcam()
            self._in_secure_desktop = True
            return self._emit_secure_desktop_frame(target_w, target_h, q, idx, False, now)

        if bgr_frame is not None:
            if cursor_state is not None:
                cx, cy = cursor_state[4], cursor_state[5]
            else:
                cx, cy = cursor_pos_fn(mon_rect) if cursor_pos_fn else (0.5, 0.5)
            sig = (_frame_sample_signature(bgr_frame), cursor_sig)
            if (
                skip_unchanged
                and self._last_sig == sig
                and self._last_cfg == cfg_key
                and (now - self._last_sent_ts) < self.KEYFRAME_INTERVAL_S
            ):
                return None
            src_h, src_w = bgr_frame.shape[:2]
            jpeg_bytes, out_w, out_h = _encode_jpeg_frame(
                bgr_frame,
                src_w,
                src_h,
                target_w,
                target_h,
                q,
                is_bgr=True,
                cursor_renderer=self._cursor if draw_cursor else None,
                mon_rect=mon_rect,
                cursor_state=cursor_state,
            )
            self._last_sig = sig
            self._last_sent_ts = now
            self._last_cfg = cfg_key
            self._engine._record_frame_meta(out_w, out_h, idx, backend="dxgi", secure_desktop=False)
            return pack_screen_frame(jpeg_bytes, cx, cy)

        try:
            raw = self._sct.grab(mon)
            if cursor_state is not None:
                cx, cy = cursor_state[4], cursor_state[5]
            else:
                cx, cy = cursor_pos_fn(mon_rect) if cursor_pos_fn else (0.5, 0.5)
            sig = (_frame_sample_signature(raw.bgra), cursor_sig)
            if (
                skip_unchanged
                and self._last_sig == sig
                and self._last_cfg == cfg_key
                and (now - self._last_sent_ts) < self.KEYFRAME_INTERVAL_S
            ):
                return None
            jpeg_bytes, out_w, out_h = _encode_jpeg_frame(
                raw.bgra,
                raw.size[0],
                raw.size[1],
                target_w,
                target_h,
                q,
                is_bgr=False,
                cursor_renderer=self._cursor if draw_cursor else None,
                mon_rect=mon_rect,
                cursor_state=cursor_state,
            )
            self._last_sig = sig
            self._last_sent_ts = now
            self._last_cfg = cfg_key
            self._engine._record_frame_meta(out_w, out_h, idx, backend="mss", secure_desktop=False)
            return pack_screen_frame(jpeg_bytes, cx, cy)
        except Exception as exc:
            if is_secure_desktop_active():
                self._close_dxcam()
                self._in_secure_desktop = True
                return self._emit_secure_desktop_frame(target_w, target_h, q, idx, False, now)
            self._reopen_mss()
            self._engine._record_error(f"Screen capture failed: {exc}")
            return None


class ScreenEngine:
    """Captures selected monitor frames as resized JPEGs on demand."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._stats = ScreenStats()
        self._monitors_cache: list[dict[str, int]] = []
        self._monitors_cache_ts: float = 0.0

    def open_session(
        self,
        use_dxcam: bool = False,
        uac_capture_fn: Callable[[int, int, int, int], bytes | None] | None = None,
    ) -> ScreenSession:
        return ScreenSession(self, use_dxcam=use_dxcam, uac_capture_fn=uac_capture_fn)

    def _record_frame_meta(
        self,
        width: int,
        height: int,
        monitor: int,
        backend: str = "mss",
        secure_desktop: bool = False,
    ) -> None:
        with self._lock:
            self._stats.active = True
            self._stats.width = width
            self._stats.height = height
            self._stats.monitor = monitor
            self._stats.capture_backend = backend
            self._stats.encoder = "cv2" if cv2 is not None else "pillow"
            self._stats.secure_desktop = secure_desktop
            self._stats.error = ""

    def _record_secure_desktop(self, active: bool) -> None:
        with self._lock:
            self._stats.secure_desktop = active

    def is_secure_desktop(self) -> bool:
        with self._lock:
            return bool(self._stats.secure_desktop)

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
                self._stats.secure_desktop = False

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
                "secure_desktop": self._stats.secure_desktop,
                "error": self._stats.error,
            }
