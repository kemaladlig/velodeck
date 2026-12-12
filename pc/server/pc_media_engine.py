"""PC webcam capture (DirectShow/OpenCV) and Windows winmm microphone/speaker streaming."""

from __future__ import annotations

import array
import ctypes
import json
import math
import os
import queue
import struct
import sys
import threading
import time
from ctypes import wintypes
from pathlib import Path
from typing import Any, Callable

from .protocol import clamp_float

try:
    import numpy as np
except Exception:  # pragma: no cover
    np = None  # type: ignore[assignment]

try:
    import cv2
except Exception:  # pragma: no cover
    cv2 = None  # type: ignore[assignment]

IS_WINDOWS = sys.platform == "win32"

PC_CAM_HEADER = struct.Struct("<2sBB")
PC_AUDIO_HEADER = struct.Struct("<2sHH")

_CAM_CACHE_TTL_S = 5.0
_cam_cache: list[dict[str, object]] = []
_cam_cache_ts: float = 0.0
_cam_cache_lock = threading.Lock()


def default_pc_media_settings_path() -> Path:
    base = Path(os.environ.get("LOCALAPPDATA") or Path.home())
    return base / "VeloDeck" / "pc_media_settings.json"


def pack_pc_camera_frame(jpeg_bytes: bytes, flags: int = 0) -> bytes:
    """Prefix JPEG webcam frame with 4-byte `PM` header."""
    return PC_CAM_HEADER.pack(b"PM", flags & 0xFF, 0) + jpeg_bytes


def pack_pc_audio_chunk(
    pcm16_bytes: bytes,
    sample_rate_hz: int = 24000,
    peak_0_1: float = 0.0,
) -> bytes:
    """Prefix 16-bit mono PCM bytes with 6-byte `PA` header (rate/100 + normalized peak)."""
    rate_scaled = max(80, min(960, int(round(sample_rate_hz / 100.0))))
    level_u16 = int(round(clamp_float(peak_0_1, 0.0, 1.0) * 65535.0))
    return PC_AUDIO_HEADER.pack(b"PA", rate_scaled, level_u16) + pcm16_bytes


def compute_pcm16_rms(pcm16_bytes: bytes) -> float:
    """Return normalized RMS amplitude in [0.0, 1.0] for little-endian signed 16-bit PCM."""
    usable = len(pcm16_bytes) & ~1
    if usable <= 0:
        return 0.0
    if np is not None:
        samples = np.frombuffer(pcm16_bytes[:usable], dtype=np.int16)
        if samples.size == 0:
            return 0.0
        rms = float(np.sqrt(np.mean(samples.astype(np.float32) ** 2))) / 32768.0
        return clamp_float(rms * 2.2, 0.0, 1.0)
    samples_arr = array.array("h")
    samples_arr.frombytes(pcm16_bytes[:usable])
    if sys.byteorder != "little":
        samples_arr.byteswap()
    if not samples_arr:
        return 0.0
    sq_sum = sum(s * s for s in samples_arr)
    rms = math.sqrt(sq_sum / len(samples_arr)) / 32768.0
    return clamp_float(rms * 2.2, 0.0, 1.0)


if IS_WINDOWS:
    ULONG_PTR = ctypes.c_uint64 if ctypes.sizeof(ctypes.c_void_p) == 8 else ctypes.c_uint32
    _winmm = ctypes.WinDLL("winmm", use_last_error=True)
    _kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)

    _WAVE_FORMAT_PCM = 1
    _WAVE_MAPPER = 0xFFFFFFFF
    _CALLBACK_EVENT = 0x00050000
    _WHDR_DONE = 0x00000001
    _WAIT_OBJECT_0 = 0x00000000
    _INFINITE = 0xFFFFFFFF

    class WAVEFORMATEX(ctypes.Structure):
        _fields_ = [
            ("wFormatTag", wintypes.WORD),
            ("nChannels", wintypes.WORD),
            ("nSamplesPerSec", wintypes.DWORD),
            ("nAvgBytesPerSec", wintypes.DWORD),
            ("nBlockAlign", wintypes.WORD),
            ("wBitsPerSample", wintypes.WORD),
            ("cbSize", wintypes.WORD),
        ]

    class WAVEHDR(ctypes.Structure):
        _fields_ = [
            ("lpData", ctypes.c_void_p),
            ("dwBufferLength", wintypes.DWORD),
            ("dwBytesRecorded", wintypes.DWORD),
            ("dwUser", ULONG_PTR),
            ("dwFlags", wintypes.DWORD),
            ("dwLoops", wintypes.DWORD),
            ("lpNext", ctypes.c_void_p),
            ("reserved", ULONG_PTR),
        ]

    class WAVEINCAPSW(ctypes.Structure):
        _fields_ = [
            ("wMid", wintypes.WORD),
            ("wPid", wintypes.WORD),
            ("vDriverVersion", wintypes.UINT),
            ("szPname", ctypes.c_wchar * 32),
            ("dwFormats", wintypes.DWORD),
            ("wChannels", wintypes.WORD),
            ("wReserved1", wintypes.WORD),
        ]

    class WAVEOUTCAPSW(ctypes.Structure):
        _fields_ = [
            ("wMid", wintypes.WORD),
            ("wPid", wintypes.WORD),
            ("vDriverVersion", wintypes.UINT),
            ("szPname", ctypes.c_wchar * 32),
            ("dwFormats", wintypes.DWORD),
            ("wChannels", wintypes.WORD),
            ("wReserved1", wintypes.WORD),
            ("dwSupport", wintypes.DWORD),
        ]

    _winmm.waveInGetNumDevs.restype = wintypes.UINT
    _winmm.waveInGetDevCapsW.argtypes = (wintypes.UINT, ctypes.POINTER(WAVEINCAPSW), wintypes.UINT)
    _winmm.waveInGetDevCapsW.restype = wintypes.UINT
    _winmm.waveInOpen.argtypes = (
        ctypes.POINTER(wintypes.HANDLE),
        wintypes.UINT,
        ctypes.POINTER(WAVEFORMATEX),
        ULONG_PTR,
        ULONG_PTR,
        wintypes.DWORD,
    )
    _winmm.waveInOpen.restype = wintypes.UINT
    _winmm.waveInPrepareHeader.argtypes = (wintypes.HANDLE, ctypes.POINTER(WAVEHDR), wintypes.UINT)
    _winmm.waveInUnprepareHeader.argtypes = (wintypes.HANDLE, ctypes.POINTER(WAVEHDR), wintypes.UINT)
    _winmm.waveInAddBuffer.argtypes = (wintypes.HANDLE, ctypes.POINTER(WAVEHDR), wintypes.UINT)
    _winmm.waveInStart.argtypes = (wintypes.HANDLE,)
    _winmm.waveInStop.argtypes = (wintypes.HANDLE,)
    _winmm.waveInReset.argtypes = (wintypes.HANDLE,)
    _winmm.waveInClose.argtypes = (wintypes.HANDLE,)

    _winmm.waveOutGetNumDevs.restype = wintypes.UINT
    _winmm.waveOutGetDevCapsW.argtypes = (wintypes.UINT, ctypes.POINTER(WAVEOUTCAPSW), wintypes.UINT)
    _winmm.waveOutGetDevCapsW.restype = wintypes.UINT
    _winmm.waveOutOpen.argtypes = (
        ctypes.POINTER(wintypes.HANDLE),
        wintypes.UINT,
        ctypes.POINTER(WAVEFORMATEX),
        ULONG_PTR,
        ULONG_PTR,
        wintypes.DWORD,
    )
    _winmm.waveOutOpen.restype = wintypes.UINT
    _winmm.waveOutPrepareHeader.argtypes = (wintypes.HANDLE, ctypes.POINTER(WAVEHDR), wintypes.UINT)
    _winmm.waveOutUnprepareHeader.argtypes = (wintypes.HANDLE, ctypes.POINTER(WAVEHDR), wintypes.UINT)
    _winmm.waveOutWrite.argtypes = (wintypes.HANDLE, ctypes.POINTER(WAVEHDR), wintypes.UINT)
    _winmm.waveOutReset.argtypes = (wintypes.HANDLE,)
    _winmm.waveOutClose.argtypes = (wintypes.HANDLE,)

    _kernel32.CreateEventW.argtypes = (ctypes.c_void_p, wintypes.BOOL, wintypes.BOOL, wintypes.LPCWSTR)
    _kernel32.CreateEventW.restype = wintypes.HANDLE
    _kernel32.SetEvent.argtypes = (wintypes.HANDLE,)
    _kernel32.WaitForSingleObject.argtypes = (wintypes.HANDLE, wintypes.DWORD)
    _kernel32.WaitForSingleObject.restype = wintypes.DWORD
    _kernel32.CloseHandle.argtypes = (wintypes.HANDLE,)


def list_pc_cameras(max_probe: int = 4, force_refresh: bool = False) -> list[dict[str, object]]:
    """Enumerate usable PC webcams with short caching so repeated status calls avoid LED flicker."""
    global _cam_cache, _cam_cache_ts
    now = time.monotonic()
    with _cam_cache_lock:
        if not force_refresh and _cam_cache_ts > 0.0 and (now - _cam_cache_ts) < _CAM_CACHE_TTL_S:
            return list(_cam_cache)

    if cv2 is None:
        return []

    found: list[dict[str, object]] = []
    backend = getattr(cv2, "CAP_DSHOW", 0) if IS_WINDOWS else 0
    for idx in range(max(1, min(8, int(max_probe)))):
        cap = None
        try:
            cap = cv2.VideoCapture(idx, backend) if backend else cv2.VideoCapture(idx)
            if cap is not None and cap.isOpened():
                found.append({"index": idx, "name": f"PC Camera {idx + 1}"})
        except Exception:
            pass
        finally:
            if cap is not None:
                try:
                    cap.release()
                except Exception:
                    pass

    with _cam_cache_lock:
        _cam_cache = list(found)
        _cam_cache_ts = time.monotonic()
    return found


def list_pc_mics() -> list[dict[str, object]]:
    """List Windows waveIn microphone capture devices."""
    if not IS_WINDOWS:
        return []
    count = int(_winmm.waveInGetNumDevs())
    devices: list[dict[str, object]] = []
    for i in range(count):
        caps = WAVEINCAPSW()
        if _winmm.waveInGetDevCapsW(i, ctypes.byref(caps), ctypes.sizeof(caps)) == 0:
            name = caps.szPname.strip() or f"Microphone {i + 1}"
            devices.append({"index": i, "name": name})
    return devices


def list_pc_outputs() -> list[dict[str, object]]:
    """List Windows waveOut playback devices (marking VB-Audio Virtual Cable if installed)."""
    if not IS_WINDOWS:
        return []
    count = int(_winmm.waveOutGetNumDevs())
    devices: list[dict[str, object]] = []
    for i in range(count):
        caps = WAVEOUTCAPSW()
        if _winmm.waveOutGetDevCapsW(i, ctypes.byref(caps), ctypes.sizeof(caps)) == 0:
            name = caps.szPname.strip() or f"Output {i + 1}"
            low = name.lower()
            is_cable = ("cable" in low) or ("vb-audio" in low)
            devices.append({"index": i, "name": name, "is_virtual_cable": is_cable})
    return devices


def _resolve_output_device_id(preferred_index: int) -> tuple[int, str]:
    outs = list_pc_outputs()
    if preferred_index >= 0:
        for dev in outs:
            if int(dev["index"]) == preferred_index:
                return preferred_index, str(dev["name"])
    for dev in outs:
        if dev.get("is_virtual_cable"):
            return int(dev["index"]), str(dev["name"])
    if outs:
        return int(outs[0]["index"]), str(outs[0]["name"])
    return _WAVE_MAPPER if IS_WINDOWS else 0, "Default Output"


class WinmmMicStream:
    """Low-latency Windows waveIn 16-bit mono PCM capture stream using CALLBACK_EVENT."""

    def __init__(
        self,
        device_index: int = 0,
        sample_rate: int = 24000,
        chunk_ms: int = 20,
        on_chunk: Callable[[bytes, float], None] | None = None,
    ) -> None:
        self.device_index = max(0, int(device_index))
        self.sample_rate = max(8000, min(48000, int(sample_rate)))
        self.chunk_bytes = int(self.sample_rate * 2 * chunk_ms / 1000) & ~1
        self.on_chunk = on_chunk
        self._stop_event = threading.Event()
        self._thread: threading.Thread | None = None
        self._error = ""

    @property
    def error(self) -> str:
        return self._error

    def start(self) -> None:
        if not IS_WINDOWS:
            self._error = "PC microphone capture is only supported on Windows."
            return
        self._stop_event.clear()
        self._thread = threading.Thread(target=self._run, name="VeloDeckPcMic", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        if self._thread is not None and self._thread.is_alive():
            self._thread.join(timeout=1.5)
        self._thread = None

    def _run(self) -> None:
        h_wave = wintypes.HANDLE()
        h_event = _kernel32.CreateEventW(None, False, False, None)
        if not h_event:
            self._error = "Failed to create audio capture event."
            return
        wfx = WAVEFORMATEX(
            wFormatTag=_WAVE_FORMAT_PCM,
            nChannels=1,
            nSamplesPerSec=self.sample_rate,
            nAvgBytesPerSec=self.sample_rate * 2,
            nBlockAlign=2,
            wBitsPerSample=16,
            cbSize=0,
        )
        num_bufs = 6
        raw_bufs = [ctypes.create_string_buffer(self.chunk_bytes) for _ in range(num_bufs)]
        hdrs = [WAVEHDR() for _ in range(num_bufs)]
        prepared: list[WAVEHDR] = []
        try:
            res = _winmm.waveInOpen(
                ctypes.byref(h_wave),
                self.device_index,
                ctypes.byref(wfx),
                ULONG_PTR(h_event),
                0,
                _CALLBACK_EVENT,
            )
            if res != 0:
                self._error = f"Could not open PC microphone (waveIn error {res})."
                return
            for i in range(num_bufs):
                hdr = hdrs[i]
                hdr.lpData = ctypes.addressof(raw_bufs[i])
                hdr.dwBufferLength = self.chunk_bytes
                hdr.dwFlags = 0
                if _winmm.waveInPrepareHeader(h_wave, ctypes.byref(hdr), ctypes.sizeof(WAVEHDR)) == 0:
                    prepared.append(hdr)
                    _winmm.waveInAddBuffer(h_wave, ctypes.byref(hdr), ctypes.sizeof(WAVEHDR))
            _winmm.waveInStart(h_wave)
            while not self._stop_event.is_set():
                _kernel32.WaitForSingleObject(h_event, 100)
                if self._stop_event.is_set():
                    break
                for hdr in prepared:
                    if hdr.dwFlags & _WHDR_DONE:
                        recorded = int(hdr.dwBytesRecorded)
                        if recorded > 0 and self.on_chunk is not None:
                            pcm = ctypes.string_at(hdr.lpData, recorded)
                            self.on_chunk(pcm, compute_pcm16_rms(pcm))
                        hdr.dwBytesRecorded = 0
                        hdr.dwFlags &= ~_WHDR_DONE
                        if not self._stop_event.is_set():
                            _winmm.waveInAddBuffer(h_wave, ctypes.byref(hdr), ctypes.sizeof(WAVEHDR))
        except Exception as exc:
            self._error = f"Microphone capture error: {exc}"
        finally:
            if h_wave:
                try:
                    _winmm.waveInStop(h_wave)
                    _winmm.waveInReset(h_wave)
                except Exception:
                    pass
                for hdr in prepared:
                    try:
                        _winmm.waveInUnprepareHeader(h_wave, ctypes.byref(hdr), ctypes.sizeof(WAVEHDR))
                    except Exception:
                        pass
                try:
                    _winmm.waveInClose(h_wave)
                except Exception:
                    pass
            _kernel32.CloseHandle(h_event)


class WinmmSpeakerStream:
    """Low-latency Windows waveOut playback stream for Phone Mic -> PC audio."""

    def __init__(self, device_index: int = -1, sample_rate: int = 24000) -> None:
        self.device_id, self.device_name = _resolve_output_device_id(device_index)
        self.sample_rate = max(8000, min(48000, int(sample_rate)))
        self._queue: queue.Queue[bytes] = queue.Queue(maxsize=8)
        self._stop_event = threading.Event()
        self._thread: threading.Thread | None = None
        self._error = ""

    @property
    def error(self) -> str:
        return self._error

    def start(self) -> None:
        if not IS_WINDOWS:
            self._error = "Audio playback is only supported on Windows."
            return
        self._stop_event.clear()
        self._thread = threading.Thread(target=self._run, name="VeloDeckPhoneMicOut", daemon=True)
        self._thread.start()

    def write(self, pcm16_bytes: bytes) -> None:
        if not pcm16_bytes or self._stop_event.is_set():
            return
        if self._queue.full():
            try:
                self._queue.get_nowait()
            except queue.Empty:
                pass
        try:
            self._queue.put_nowait(pcm16_bytes)
        except queue.Full:
            pass

    def stop(self) -> None:
        self._stop_event.set()
        if self._thread is not None and self._thread.is_alive():
            self._thread.join(timeout=1.5)
        self._thread = None

    def _run(self) -> None:
        h_wave = wintypes.HANDLE()
        h_event = _kernel32.CreateEventW(None, False, False, None)
        if not h_event:
            self._error = "Failed to create audio playback event."
            return
        wfx = WAVEFORMATEX(
            wFormatTag=_WAVE_FORMAT_PCM,
            nChannels=1,
            nSamplesPerSec=self.sample_rate,
            nAvgBytesPerSec=self.sample_rate * 2,
            nBlockAlign=2,
            wBitsPerSample=16,
            cbSize=0,
        )
        pending_hdrs: list[tuple[WAVEHDR, ctypes.Array[ctypes.c_char]]] = []
        try:
            res = _winmm.waveOutOpen(
                ctypes.byref(h_wave),
                self.device_id,
                ctypes.byref(wfx),
                ULONG_PTR(h_event),
                0,
                _CALLBACK_EVENT,
            )
            if res != 0:
                self._error = f"Could not open output device (waveOut error {res})."
                return
            while not self._stop_event.is_set():
                # Reclaim finished buffers
                still_pending: list[tuple[WAVEHDR, ctypes.Array[ctypes.c_char]]] = []
                for hdr, buf in pending_hdrs:
                    if hdr.dwFlags & _WHDR_DONE:
                        _winmm.waveOutUnprepareHeader(h_wave, ctypes.byref(hdr), ctypes.sizeof(WAVEHDR))
                    else:
                        still_pending.append((hdr, buf))
                pending_hdrs = still_pending

                try:
                    chunk = self._queue.get(timeout=0.05)
                except queue.Empty:
                    continue

                if len(pending_hdrs) >= 8:
                    _kernel32.WaitForSingleObject(h_event, 40)
                    continue

                buf = ctypes.create_string_buffer(chunk, len(chunk))
                hdr = WAVEHDR()
                hdr.lpData = ctypes.addressof(buf)
                hdr.dwBufferLength = len(chunk)
                if _winmm.waveOutPrepareHeader(h_wave, ctypes.byref(hdr), ctypes.sizeof(WAVEHDR)) == 0:
                    if _winmm.waveOutWrite(h_wave, ctypes.byref(hdr), ctypes.sizeof(WAVEHDR)) == 0:
                        pending_hdrs.append((hdr, buf))
                    else:
                        _winmm.waveOutUnprepareHeader(h_wave, ctypes.byref(hdr), ctypes.sizeof(WAVEHDR))
        except Exception as exc:
            self._error = f"Output playback error: {exc}"
        finally:
            if h_wave:
                try:
                    _winmm.waveOutReset(h_wave)
                except Exception:
                    pass
                for hdr, _buf in pending_hdrs:
                    try:
                        _winmm.waveOutUnprepareHeader(h_wave, ctypes.byref(hdr), ctypes.sizeof(WAVEHDR))
                    except Exception:
                        pass
                try:
                    _winmm.waveOutClose(h_wave)
                except Exception:
                    pass
            _kernel32.CloseHandle(h_event)


class PcMediaEngine:
    """Coordinates privacy opt-in, PC webcam streaming, PC mic streaming, and Phone Mic playback."""

    def __init__(self, settings_path: Path | None = None) -> None:
        self._lock = threading.Lock()
        self._settings_path = settings_path or default_pc_media_settings_path()
        self._allow_remote_media = False
        self._phone_mic_output_index = -1
        self._load_settings()

        self._camera_active = False
        self._camera_index = 0
        self._camera_fps = 0.0
        self._camera_error = ""

        self._mic_active = False
        self._mic_index = 0
        self._mic_level = 0.0
        self._mic_error = ""

        self._phone_mic_active = False
        self._phone_mic_output_name = ""
        self._phone_mic_level = 0.0
        self._phone_mic_error = ""

    def _load_settings(self) -> None:
        try:
            if self._settings_path.is_file():
                data = json.loads(self._settings_path.read_text(encoding="utf-8"))
                if isinstance(data, dict):
                    self._allow_remote_media = bool(data.get("allow_remote_media", False))
                    self._phone_mic_output_index = int(data.get("phone_mic_output_index", -1))
        except Exception:
            pass

    def _save_settings(self) -> None:
        try:
            self._settings_path.parent.mkdir(parents=True, exist_ok=True)
            tmp = self._settings_path.with_suffix(".tmp")
            payload = {
                "allow_remote_media": self._allow_remote_media,
                "phone_mic_output_index": self._phone_mic_output_index,
            }
            tmp.write_text(json.dumps(payload, indent=2), encoding="utf-8")
            tmp.replace(self._settings_path)
        except Exception:
            pass

    def is_allowed(self) -> bool:
        with self._lock:
            return self._allow_remote_media

    def set_allowed(self, allowed: bool) -> bool:
        with self._lock:
            self._allow_remote_media = bool(allowed)
            self._save_settings()
            return self._allow_remote_media

    def set_phone_mic_output(self, index: int) -> int:
        with self._lock:
            self._phone_mic_output_index = int(index)
            self._save_settings()
            return self._phone_mic_output_index

    def get_phone_mic_output(self) -> int:
        with self._lock:
            return self._phone_mic_output_index

    def set_camera_state(self, active: bool, index: int = 0, fps: float = 0.0, error: str = "") -> None:
        with self._lock:
            self._camera_active = active
            self._camera_index = index
            self._camera_fps = round(fps, 1)
            self._camera_error = error

    def set_mic_state(self, active: bool, index: int = 0, level: float = 0.0, error: str = "") -> None:
        with self._lock:
            self._mic_active = active
            self._mic_index = index
            self._mic_level = round(clamp_float(level, 0.0, 1.0), 3)
            self._mic_error = error

    def set_phone_mic_state(self, active: bool, output_name: str = "", level: float = 0.0, error: str = "") -> None:
        with self._lock:
            self._phone_mic_active = active
            self._phone_mic_output_name = output_name
            self._phone_mic_level = round(clamp_float(level, 0.0, 1.0), 3)
            self._phone_mic_error = error

    def stop_all(self) -> None:
        with self._lock:
            self._camera_active = False
            self._camera_fps = 0.0
            self._mic_active = False
            self._mic_level = 0.0
            self._phone_mic_active = False
            self._phone_mic_level = 0.0

    def capture_camera_loop(
        self,
        stop_event: threading.Event,
        cfg: dict[str, int],
        on_frame: Callable[[bytes], None],
    ) -> None:
        """Capture frames from selected PC webcam until stop_event is set."""
        if cv2 is None:
            self.set_camera_state(False, error="opencv-python-headless is not installed.")
            return

        cam_idx = max(0, int(cfg.get("camera_index", 0)))
        req_w = max(320, min(1920, int(cfg.get("width", 640))))
        req_h = max(240, min(1080, int(cfg.get("height", 480))))
        req_fps = max(10, min(30, int(cfg.get("fps", 24))))
        quality = max(40, min(92, int(cfg.get("quality", 72))))

        backend = getattr(cv2, "CAP_DSHOW", 0) if IS_WINDOWS else 0
        cap = cv2.VideoCapture(cam_idx, backend) if backend else cv2.VideoCapture(cam_idx)
        if not cap or not cap.isOpened():
            if cap:
                cap.release()
            self.set_camera_state(False, index=cam_idx, error=f"Could not open PC camera #{cam_idx + 1}.")
            return

        try:
            cap.set(cv2.CAP_PROP_FRAME_WIDTH, req_w)
            cap.set(cv2.CAP_PROP_FRAME_HEIGHT, req_h)
            cap.set(cv2.CAP_PROP_FPS, req_fps)
            self.set_camera_state(True, index=cam_idx, fps=0.0, error="")

            win_start = time.monotonic()
            win_frames = 0
            cur_fps = 0.0
            active_cfg = (cam_idx, req_w, req_h)

            while not stop_event.is_set():
                desired = (
                    max(0, int(cfg.get("camera_index", 0))),
                    max(320, min(1920, int(cfg.get("width", 640)))),
                    max(240, min(1080, int(cfg.get("height", 480)))),
                )
                req_fps = max(10, min(30, int(cfg.get("fps", 24))))
                quality = max(40, min(92, int(cfg.get("quality", 72))))
                if desired != active_cfg:
                    if desired[0] != active_cfg[0]:
                        cap.release()
                        cap = cv2.VideoCapture(desired[0], backend) if backend else cv2.VideoCapture(desired[0])
                        if not cap or not cap.isOpened():
                            self.set_camera_state(False, index=desired[0], error=f"Could not switch to camera #{desired[0] + 1}.")
                            return
                    cap.set(cv2.CAP_PROP_FRAME_WIDTH, desired[1])
                    cap.set(cv2.CAP_PROP_FRAME_HEIGHT, desired[2])
                    active_cfg = desired

                t0 = time.monotonic()
                ok, frame = cap.read()
                if not ok or frame is None:
                    time.sleep(0.03)
                    continue

                h, w = frame.shape[:2]
                if w > desired[1] or h > desired[2]:
                    scale = min(desired[1] / w, desired[2] / h)
                    nw = max(1, int(round(w * scale)))
                    nh = max(1, int(round(h * scale)))
                    frame = cv2.resize(frame, (nw, nh), interpolation=cv2.INTER_AREA)

                ok_enc, enc = cv2.imencode(".jpg", frame, [int(cv2.IMWRITE_JPEG_QUALITY), quality])
                if ok_enc:
                    on_frame(pack_pc_camera_frame(enc.tobytes()))
                    win_frames += 1

                now = time.monotonic()
                if now - win_start >= 1.0:
                    cur_fps = win_frames / (now - win_start)
                    win_frames = 0
                    win_start = now
                self.set_camera_state(True, index=active_cfg[0], fps=cur_fps, error="")

                interval = 1.0 / req_fps
                sleep_for = max(0.005, interval - (time.monotonic() - t0))
                time.sleep(sleep_for)
        except Exception as exc:
            self.set_camera_state(False, index=cam_idx, error=f"PC camera error: {exc}")
        finally:
            try:
                cap.release()
            except Exception:
                pass
            self.set_camera_state(False, index=cam_idx, fps=0.0, error="")

    def get_stats(self) -> dict[str, object]:
        with self._lock:
            return {
                "allow_remote_media": self._allow_remote_media,
                "phone_mic_output_index": self._phone_mic_output_index,
                "camera_active": self._camera_active,
                "camera_index": self._camera_index,
                "camera_fps": self._camera_fps,
                "camera_error": self._camera_error,
                "mic_active": self._mic_active,
                "mic_index": self._mic_index,
                "mic_level": self._mic_level,
                "mic_error": self._mic_error,
                "phone_mic_active": self._phone_mic_active,
                "phone_mic_output_name": self._phone_mic_output_name,
                "phone_mic_level": self._phone_mic_level,
                "phone_mic_error": self._phone_mic_error,
                "cv2_available": cv2 is not None,
            }
