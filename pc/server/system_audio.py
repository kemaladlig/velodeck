"""Windows WASAPI loopback system audio capture for Remote Desktop streaming.

Uses pure ctypes COM (zero extra dependencies) to capture the default render
endpoint's mix output and downmix/resample it to 16-bit mono PCM chunks
compatible with the existing `PA` binary packet format.
"""

from __future__ import annotations

import ctypes
import sys
import threading
import time
import uuid
from ctypes import wintypes
from typing import Any, Callable

from .pc_media_engine import compute_pcm16_rms

try:
    import numpy as np
except Exception:  # pragma: no cover
    np = None  # type: ignore[assignment]

IS_WINDOWS = sys.platform == "win32"


def convert_pcm_to_mono_i16(
    raw: bytes,
    src_rate: int,
    channels: int,
    bits_per_sample: int,
    is_float: bool,
    target_rate: int = 24000,
) -> bytes:
    """Convert interleaved float32/int16/int32 PCM bytes into mono int16 at target_rate."""
    if not raw or channels <= 0 or src_rate <= 0 or target_rate <= 0:
        return b""
    bytes_per_sample = max(1, bits_per_sample // 8)
    frame_bytes = bytes_per_sample * channels
    frame_count = len(raw) // frame_bytes
    if frame_count <= 0:
        return b""
    usable = raw[: frame_count * frame_bytes]

    if np is not None:
        if is_float and bits_per_sample == 32:
            arr = np.frombuffer(usable, dtype=np.float32).reshape(frame_count, channels)
            mono = arr.mean(axis=1)
        elif not is_float and bits_per_sample == 16:
            arr = np.frombuffer(usable, dtype=np.int16).reshape(frame_count, channels)
            mono = arr.astype(np.float32).mean(axis=1) / 32768.0
        elif not is_float and bits_per_sample == 32:
            arr = np.frombuffer(usable, dtype=np.int32).reshape(frame_count, channels)
            mono = arr.astype(np.float32).mean(axis=1) / 2147483648.0
        elif not is_float and bits_per_sample == 24:
            b = np.frombuffer(usable, dtype=np.uint8).reshape(frame_count, channels, 3)
            vals = (
                b[:, :, 0].astype(np.int32)
                | (b[:, :, 1].astype(np.int32) << 8)
                | (b[:, :, 2].astype(np.int32) << 16)
            )
            vals = np.where(vals & 0x800000, vals - 0x1000000, vals)
            mono = vals.astype(np.float32).mean(axis=1) / 8388608.0
        else:
            return b""

        if src_rate != target_rate and mono.size > 1:
            if src_rate == target_rate * 2 and mono.size >= 2:
                even_len = mono.size & ~1
                mono = mono[:even_len].reshape(-1, 2).mean(axis=1)
            else:
                out_len = max(1, int(round(mono.size * target_rate / src_rate)))
                xp = np.linspace(0.0, 1.0, mono.size, endpoint=False)
                x = np.linspace(0.0, 1.0, out_len, endpoint=False)
                mono = np.interp(x, xp, mono).astype(np.float32)

        clipped = np.clip(mono, -1.0, 1.0)
        return (clipped * 32767.0).astype(np.int16).tobytes()

    # Pure-Python fallback when numpy is unavailable
    import struct

    if is_float and bits_per_sample == 32:
        samples = struct.unpack(f"<{frame_count * channels}f", usable)
        scale = 1.0
    elif not is_float and bits_per_sample == 16:
        samples = struct.unpack(f"<{frame_count * channels}h", usable)
        scale = 1.0 / 32768.0
    else:
        return b""

    mono_list = [
        sum(samples[i * channels : (i + 1) * channels]) / channels * scale
        for i in range(frame_count)
    ]
    if src_rate != target_rate and len(mono_list) > 1:
        out_len = max(1, int(round(len(mono_list) * target_rate / src_rate)))
        resampled = []
        ratio = len(mono_list) / float(out_len)
        for j in range(out_len):
            idx = min(len(mono_list) - 1, int(j * ratio))
            resampled.append(mono_list[idx])
        mono_list = resampled
    i16 = [max(-32767, min(32767, int(round(s * 32767.0)))) for s in mono_list]
    return struct.pack(f"<{len(i16)}h", *i16)


if IS_WINDOWS:
    class _GUID(ctypes.Structure):
        _fields_ = [
            ("Data1", wintypes.DWORD),
            ("Data2", wintypes.WORD),
            ("Data3", wintypes.WORD),
            ("Data4", ctypes.c_ubyte * 8),
        ]

        @classmethod
        def from_str(cls, raw: str) -> _GUID:
            u = uuid.UUID(raw)
            d4 = (ctypes.c_ubyte * 8)(*u.bytes[8:])
            return cls(u.time_low, u.time_mid, u.time_hi_version, d4)

        def to_uuid_str(self) -> str:
            raw_bytes = (
                self.Data1.to_bytes(4, "big")
                + self.Data2.to_bytes(2, "big")
                + self.Data3.to_bytes(2, "big")
                + bytes(self.Data4)
            )
            return str(uuid.UUID(bytes=raw_bytes)).lower()

    class _WAVEFORMATEX(ctypes.Structure):
        _pack_ = 1
        _fields_ = [
            ("wFormatTag", wintypes.WORD),
            ("nChannels", wintypes.WORD),
            ("nSamplesPerSec", wintypes.DWORD),
            ("nAvgBytesPerSec", wintypes.DWORD),
            ("nBlockAlign", wintypes.WORD),
            ("wBitsPerSample", wintypes.WORD),
            ("cbSize", wintypes.WORD),
        ]

    class _WAVEFORMATEXTENSIBLE(ctypes.Structure):
        _pack_ = 1
        _fields_ = [
            ("Format", _WAVEFORMATEX),
            ("wValidBitsPerSample", wintypes.WORD),
            ("dwChannelMask", wintypes.DWORD),
            ("SubFormat", _GUID),
        ]

    _ole32 = ctypes.WinDLL("ole32")
    _ole32.CoInitializeEx.argtypes = (ctypes.c_void_p, wintypes.DWORD)
    _ole32.CoInitializeEx.restype = ctypes.c_long
    _ole32.CoUninitialize.argtypes = ()
    _ole32.CoUninitialize.restype = None
    _ole32.CoTaskMemFree.argtypes = (ctypes.c_void_p,)
    _ole32.CoTaskMemFree.restype = None
    _ole32.CoCreateInstance.argtypes = (
        ctypes.POINTER(_GUID),
        ctypes.c_void_p,
        wintypes.DWORD,
        ctypes.POINTER(_GUID),
        ctypes.POINTER(ctypes.c_void_p),
    )
    _ole32.CoCreateInstance.restype = ctypes.c_long

    _CLSCTX_ALL = 23
    _E_RENDER = 0
    _E_MULTIMEDIA = 1
    _RPC_E_CHANGED_MODE = -2147417850
    _AUDCLNT_SHAREMODE_SHARED = 0
    _AUDCLNT_STREAMFLAGS_LOOPBACK = 0x00020000
    _AUDCLNT_BUFFERFLAGS_SILENT = 0x00000002
    _AUDCLNT_E_DEVICE_INVALIDATED = -2004287484  # 0x88890004 signed
    _REFTIMES_PER_MS = 10_000

    _CLSID_MMDeviceEnumerator = _GUID.from_str("{BCDE0395-E52F-467C-8E3D-C4579291692E}")
    _IID_IMMDeviceEnumerator = _GUID.from_str("{A95664D2-9614-4F35-A746-DE8DB63617E6}")
    _IID_IAudioClient = _GUID.from_str("{1CB9AD4C-DBFA-4C32-B178-C2F568A703B2}")
    _IID_IAudioCaptureClient = _GUID.from_str("{C8ADBD64-E71E-48A0-A4DE-185C395CD317}")
    _SUBTYPE_IEEE_FLOAT = "00000003-0000-0010-8000-00aa00389b71"
    _SUBTYPE_PCM = "00000001-0000-0010-8000-00aa00389b71"

    def _vcall(ptr: ctypes.c_void_p, index: int, restype: Any, *argtypes: Any):
        vtbl = ctypes.cast(ptr, ctypes.POINTER(ctypes.POINTER(ctypes.c_void_p))).contents
        fn = ctypes.WINFUNCTYPE(restype, ctypes.c_void_p, *argtypes)(vtbl[index])
        return lambda *args: fn(ptr, *args)

    def _release(ptr: ctypes.c_void_p | None) -> None:
        if ptr and ptr.value:
            try:
                _vcall(ptr, 2, ctypes.c_ulong)()
            except Exception:
                pass


class SystemAudioLoopbackStream:
    """Captures PC playback audio via WASAPI loopback and emits 16-bit mono PCM chunks."""

    def __init__(
        self,
        target_rate: int = 24000,
        chunk_ms: int = 20,
        on_chunk: Callable[[bytes, float], None] | None = None,
    ) -> None:
        self.target_rate = max(8000, min(48000, int(target_rate)))
        self.chunk_bytes = int(self.target_rate * 2 * chunk_ms / 1000) & ~1
        self.on_chunk = on_chunk
        self._stop_event = threading.Event()
        self._thread: threading.Thread | None = None
        self._error = ""
        self._active = False

    @property
    def error(self) -> str:
        return self._error

    @property
    def active(self) -> bool:
        return self._active

    def start(self) -> None:
        if not IS_WINDOWS:
            self._error = "PC system audio capture is only supported on Windows."
            return
        self._stop_event.clear()
        self._thread = threading.Thread(target=self._run, name="VeloDeckSysAudio", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        if self._thread is not None and self._thread.is_alive():
            self._thread.join(timeout=1.5)
        self._thread = None
        self._active = False

    def _run(self) -> None:
        hr_init = _ole32.CoInitializeEx(None, 0)
        should_uninit = hr_init in (0, 1)
        if hr_init < 0 and hr_init != _RPC_E_CHANGED_MODE:
            self._error = f"COM init failed (HRESULT {hr_init:#010x})."
            return

        try:
            while not self._stop_event.is_set():
                reopen = self._capture_once()
                if not reopen or self._stop_event.is_set():
                    break
                time.sleep(0.3)
        finally:
            self._active = False
            if should_uninit:
                _ole32.CoUninitialize()

    def _capture_once(self) -> bool:
        """Run one loopback capture session; returns True if default output invalidated."""
        enum_ptr = ctypes.c_void_p()
        dev_ptr = ctypes.c_void_p()
        client_ptr = ctypes.c_void_p()
        cap_ptr = ctypes.c_void_p()
        pwfx = ctypes.c_void_p()
        started = False

        try:
            hr = _ole32.CoCreateInstance(
                ctypes.byref(_CLSID_MMDeviceEnumerator),
                None,
                _CLSCTX_ALL,
                ctypes.byref(_IID_IMMDeviceEnumerator),
                ctypes.byref(enum_ptr),
            )
            if hr < 0:
                self._error = f"MMDeviceEnumerator failed (HRESULT {hr:#010x})."
                return False

            hr = _vcall(
                enum_ptr, 4, ctypes.c_long, ctypes.c_int, ctypes.c_int, ctypes.POINTER(ctypes.c_void_p)
            )(_E_RENDER, _E_MULTIMEDIA, ctypes.byref(dev_ptr))
            if hr < 0:
                self._error = "No active Windows audio output device found."
                return False

            hr = _vcall(
                dev_ptr,
                3,
                ctypes.c_long,
                ctypes.POINTER(_GUID),
                wintypes.DWORD,
                ctypes.c_void_p,
                ctypes.POINTER(ctypes.c_void_p),
            )(ctypes.byref(_IID_IAudioClient), _CLSCTX_ALL, None, ctypes.byref(client_ptr))
            if hr < 0:
                self._error = f"IAudioClient activation failed (HRESULT {hr:#010x})."
                return False

            hr = _vcall(client_ptr, 8, ctypes.c_long, ctypes.POINTER(ctypes.c_void_p))(ctypes.byref(pwfx))
            if hr < 0 or not pwfx.value:
                self._error = f"GetMixFormat failed (HRESULT {hr:#010x})."
                return False

            wfx = ctypes.cast(pwfx, ctypes.POINTER(_WAVEFORMATEX)).contents
            channels = int(wfx.nChannels)
            src_rate = int(wfx.nSamplesPerSec)
            bits = int(wfx.wBitsPerSample)
            tag = int(wfx.wFormatTag)
            if tag == 0xFFFE:  # WAVE_FORMAT_EXTENSIBLE
                wfx_ext = ctypes.cast(pwfx, ctypes.POINTER(_WAVEFORMATEXTENSIBLE)).contents
                sub = wfx_ext.SubFormat.to_uuid_str()
                is_float = sub == _SUBTYPE_IEEE_FLOAT
                if not is_float and sub != _SUBTYPE_PCM:
                    self._error = "Unsupported Windows mix audio format."
                    return False
            elif tag == 3:  # WAVE_FORMAT_IEEE_FLOAT
                is_float = True
            elif tag == 1:  # WAVE_FORMAT_PCM
                is_float = False
            else:
                self._error = f"Unsupported audio format tag ({tag})."
                return False

            buf_duration = 100 * _REFTIMES_PER_MS
            hr = _vcall(
                client_ptr,
                3,
                ctypes.c_long,
                ctypes.c_int,
                wintypes.DWORD,
                ctypes.c_longlong,
                ctypes.c_longlong,
                ctypes.c_void_p,
                ctypes.c_void_p,
            )(
                _AUDCLNT_SHAREMODE_SHARED,
                _AUDCLNT_STREAMFLAGS_LOOPBACK,
                buf_duration,
                0,
                pwfx,
                None,
            )
            if hr < 0:
                self._error = f"WASAPI loopback Initialize failed (HRESULT {hr:#010x})."
                return False

            hr = _vcall(
                client_ptr,
                14,
                ctypes.c_long,
                ctypes.POINTER(_GUID),
                ctypes.POINTER(ctypes.c_void_p),
            )(ctypes.byref(_IID_IAudioCaptureClient), ctypes.byref(cap_ptr))
            if hr < 0:
                self._error = f"GetService(IAudioCaptureClient) failed (HRESULT {hr:#010x})."
                return False

            hr = _vcall(client_ptr, 10, ctypes.c_long)()
            if hr < 0:
                self._error = f"IAudioClient.Start failed (HRESULT {hr:#010x})."
                return False
            started = True
            self._error = ""
            self._active = True

            frame_bytes = max(1, (bits // 8) * channels)
            pending = bytearray()
            silent_tail_left = 0

            while not self._stop_event.is_set():
                pkt_frames = wintypes.UINT(0)
                hr = _vcall(cap_ptr, 5, ctypes.c_long, ctypes.POINTER(wintypes.UINT))(ctypes.byref(pkt_frames))
                if hr == _AUDCLNT_E_DEVICE_INVALIDATED:
                    return True
                if hr < 0:
                    self._error = f"Audio packet query failed (HRESULT {hr:#010x})."
                    return False

                if pkt_frames.value == 0:
                    time.sleep(0.008)
                    continue

                while pkt_frames.value > 0 and not self._stop_event.is_set():
                    data_ptr = ctypes.c_void_p()
                    frames_read = wintypes.UINT(0)
                    flags = wintypes.DWORD(0)
                    hr = _vcall(
                        cap_ptr,
                        3,
                        ctypes.c_long,
                        ctypes.POINTER(ctypes.c_void_p),
                        ctypes.POINTER(wintypes.UINT),
                        ctypes.POINTER(wintypes.DWORD),
                        ctypes.c_void_p,
                        ctypes.c_void_p,
                    )(ctypes.byref(data_ptr), ctypes.byref(frames_read), ctypes.byref(flags), None, None)
                    if hr == _AUDCLNT_E_DEVICE_INVALIDATED:
                        return True
                    if hr < 0:
                        self._error = f"Audio GetBuffer failed (HRESULT {hr:#010x})."
                        return False

                    count = int(frames_read.value)
                    is_silent = bool(flags.value & _AUDCLNT_BUFFERFLAGS_SILENT)
                    try:
                        if count > 0 and not is_silent and data_ptr.value:
                            raw = ctypes.string_at(data_ptr.value, count * frame_bytes)
                            pcm = convert_pcm_to_mono_i16(
                                raw,
                                src_rate=src_rate,
                                channels=channels,
                                bits_per_sample=bits,
                                is_float=is_float,
                                target_rate=self.target_rate,
                            )
                            if pcm:
                                pending.extend(pcm)
                                silent_tail_left = 3
                        elif is_silent and silent_tail_left > 0:
                            silent_tail_left -= 1
                            pending.extend(b"\x00" * self.chunk_bytes)
                    finally:
                        _vcall(cap_ptr, 4, ctypes.c_long, wintypes.UINT)(count)

                    while len(pending) >= self.chunk_bytes and self.on_chunk is not None:
                        chunk = bytes(pending[: self.chunk_bytes])
                        del pending[: self.chunk_bytes]
                        self.on_chunk(chunk, compute_pcm16_rms(chunk))

                    pkt_frames = wintypes.UINT(0)
                    hr = _vcall(cap_ptr, 5, ctypes.c_long, ctypes.POINTER(wintypes.UINT))(ctypes.byref(pkt_frames))
                    if hr == _AUDCLNT_E_DEVICE_INVALIDATED:
                        return True
                    if hr < 0:
                        return False

            return False
        except Exception as exc:
            self._error = f"System audio error: {exc}"
            return False
        finally:
            self._active = False
            if started and client_ptr.value:
                try:
                    _vcall(client_ptr, 11, ctypes.c_long)()
                except Exception:
                    pass
            if pwfx.value:
                try:
                    _ole32.CoTaskMemFree(pwfx)
                except Exception:
                    pass
            _release(cap_ptr)
            _release(client_ptr)
            _release(dev_ptr)
            _release(enum_ptr)
