"""Windows Core Audio per-application volume mixer using pure ctypes COM + psutil."""

from __future__ import annotations

import ctypes
import sys
import uuid
from ctypes import wintypes
from typing import Any

import psutil

IS_WINDOWS = sys.platform == "win32"

_FRIENDLY_APP_NAMES: dict[str, str] = {
    "chrome.exe": "Chrome",
    "msedge.exe": "Edge",
    "firefox.exe": "Firefox",
    "brave.exe": "Brave",
    "opera.exe": "Opera",
    "discord.exe": "Discord",
    "discordptb.exe": "Discord PTB",
    "spotify.exe": "Spotify",
    "obs64.exe": "OBS Studio",
    "obs32.exe": "OBS Studio",
    "vlc.exe": "VLC",
    "steam.exe": "Steam",
    "steamwebhelper.exe": "Steam",
    "teams.exe": "Teams",
    "ms-teams.exe": "Teams",
    "zoom.exe": "Zoom",
    "code.exe": "VS Code",
    "forzahorizon5.exe": "Forza Horizon 5",
    "forzahorizon4.exe": "Forza Horizon 4",
    "forza_gaming.desktop.x64_release_final.exe": "Forza Motorsport",
    "eurotrucks2.exe": "Euro Truck Simulator 2",
    "amtrucks.exe": "American Truck Simulator",
    "assettocorsa.exe": "Assetto Corsa",
    "acs.exe": "Assetto Corsa",
    "acc.exe": "Assetto Corsa Competizione",
}


def friendly_app_name(exe_name: str, is_system: bool = False) -> str:
    """Convert an executable filename into a clean display name."""
    if is_system or not exe_name:
        return "System Sounds"
    clean = exe_name.strip()
    low = clean.lower()
    if low in _FRIENDLY_APP_NAMES:
        return _FRIENDLY_APP_NAMES[low]
    stem = clean[:-4] if low.endswith(".exe") else clean
    stem = stem.replace("_", " ").replace("-", " ").strip()
    if not stem:
        return "Application"
    return stem[:1].upper() + stem[1:]


def group_audio_sessions(raw_sessions: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Filter expired sessions, merge multi-process apps (browsers/Discord), and sort cleanly."""
    grouped: dict[str, dict[str, Any]] = {}
    for item in raw_sessions:
        state = int(item.get("state", 0))
        if state == 2:  # AudioSessionStateExpired
            continue
        pid = int(item.get("pid", 0))
        is_system = bool(item.get("is_system", False)) or pid == 0
        exe = str(item.get("exe", "") or "").strip()
        if not is_system and not exe:
            exe = f"pid_{pid}"

        sid = "system" if is_system else f"app:{exe.lower()}"
        vol = round(max(0.0, min(1.0, float(item.get("volume", 1.0)))), 3)
        muted = bool(item.get("muted", False))
        active = state == 1

        existing = grouped.get(sid)
        if existing is None:
            grouped[sid] = {
                "id": sid,
                "name": friendly_app_name(exe, is_system=is_system),
                "exe": "System" if is_system else exe,
                "volume": vol,
                "muted": muted,
                "active": active,
                "is_system": is_system,
                "pids": [pid] if pid > 0 else [],
                "_active_vol": vol if active else None,
            }
        else:
            if pid > 0 and pid not in existing["pids"]:
                existing["pids"].append(pid)
            if active:
                if existing["_active_vol"] is None:
                    existing["_active_vol"] = vol
                    existing["volume"] = vol
                existing["active"] = True
            existing["muted"] = bool(existing["muted"]) and muted

    results: list[dict[str, Any]] = []
    for entry in grouped.values():
        entry.pop("_active_vol", None)
        results.append(entry)

    results.sort(key=lambda s: (not s["active"], s["is_system"], str(s["name"]).lower()))
    return results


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

    _ole32 = ctypes.WinDLL("ole32")
    _ole32.CoInitializeEx.argtypes = (ctypes.c_void_p, wintypes.DWORD)
    _ole32.CoInitializeEx.restype = ctypes.c_long
    _ole32.CoUninitialize.argtypes = ()
    _ole32.CoUninitialize.restype = None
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
    _RPC_E_CHANGED_MODE = -2147417850  # 0x80010106 signed

    _CLSID_MMDeviceEnumerator = _GUID.from_str("{BCDE0395-E52F-467C-8E3D-C4579291692E}")
    _IID_IMMDeviceEnumerator = _GUID.from_str("{A95664D2-9614-4F35-A746-DE8DB63617E6}")
    _IID_IAudioEndpointVolume = _GUID.from_str("{5CDF2C82-841E-4546-9722-0CF74078229A}")
    _IID_IAudioSessionManager2 = _GUID.from_str("{77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F}")
    _IID_IAudioSessionControl2 = _GUID.from_str("{BFB7FF88-7239-4FC9-8FA2-07C950BE9C6D}")
    _IID_ISimpleAudioVolume = _GUID.from_str("{87CE5498-68D6-44E5-9215-6DA47EF883D8}")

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

    def _check_hr(hr: int, label: str) -> None:
        if hr < 0:
            raise OSError(f"{label} failed with HRESULT {hr:#010x}")


def _resolve_pid_exe(pid: int) -> str:
    if pid <= 0:
        return ""
    try:
        return psutil.Process(pid).name() or ""
    except (psutil.NoSuchProcess, psutil.AccessDenied, psutil.ZombieProcess, ValueError):
        return ""


class AudioMixer:
    """On-demand Windows Core Audio controller for Master and per-app audio sessions."""

    def _with_audio_context(self, fn):
        if not IS_WINDOWS:
            return {
                "available": False,
                "master": {"volume": 1.0, "muted": False},
                "sessions": [],
            }
        hr_init = _ole32.CoInitializeEx(None, 0)
        should_uninit = hr_init in (0, 1)
        if hr_init < 0 and hr_init != _RPC_E_CHANGED_MODE:
            return {
                "available": False,
                "master": {"volume": 1.0, "muted": False},
                "sessions": [],
            }

        enum_ptr = ctypes.c_void_p()
        dev_ptr = ctypes.c_void_p()
        ep_ptr = ctypes.c_void_p()
        mgr_ptr = ctypes.c_void_p()
        try:
            hr = _ole32.CoCreateInstance(
                ctypes.byref(_CLSID_MMDeviceEnumerator),
                None,
                _CLSCTX_ALL,
                ctypes.byref(_IID_IMMDeviceEnumerator),
                ctypes.byref(enum_ptr),
            )
            _check_hr(hr, "CoCreateInstance(MMDeviceEnumerator)")

            hr = _vcall(
                enum_ptr, 4, ctypes.c_long, ctypes.c_int, ctypes.c_int, ctypes.POINTER(ctypes.c_void_p)
            )(_E_RENDER, _E_MULTIMEDIA, ctypes.byref(dev_ptr))
            _check_hr(hr, "GetDefaultAudioEndpoint")

            hr = _vcall(
                dev_ptr, 3, ctypes.c_long, ctypes.POINTER(_GUID), wintypes.DWORD, ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p)
            )(ctypes.byref(_IID_IAudioEndpointVolume), _CLSCTX_ALL, None, ctypes.byref(ep_ptr))
            _check_hr(hr, "Activate(IAudioEndpointVolume)")

            hr = _vcall(
                dev_ptr, 3, ctypes.c_long, ctypes.POINTER(_GUID), wintypes.DWORD, ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p)
            )(ctypes.byref(_IID_IAudioSessionManager2), _CLSCTX_ALL, None, ctypes.byref(mgr_ptr))
            _check_hr(hr, "Activate(IAudioSessionManager2)")

            return fn(ep_ptr, mgr_ptr)
        except Exception:
            return {
                "available": False,
                "master": {"volume": 1.0, "muted": False},
                "sessions": [],
            }
        finally:
            _release(mgr_ptr)
            _release(ep_ptr)
            _release(dev_ptr)
            _release(enum_ptr)
            if should_uninit:
                _ole32.CoUninitialize()

    @staticmethod
    def _read_state_in_ctx(ep_ptr: ctypes.c_void_p, mgr_ptr: ctypes.c_void_p) -> dict[str, Any]:
        mvol = ctypes.c_float(1.0)
        mmute = ctypes.c_int(0)
        _check_hr(_vcall(ep_ptr, 9, ctypes.c_long, ctypes.POINTER(ctypes.c_float))(ctypes.byref(mvol)), "GetMasterVolumeLevelScalar")
        _check_hr(_vcall(ep_ptr, 15, ctypes.c_long, ctypes.POINTER(ctypes.c_int))(ctypes.byref(mmute)), "GetMute")

        se_ptr = ctypes.c_void_p()
        raw_sessions: list[dict[str, Any]] = []
        try:
            hr = _vcall(mgr_ptr, 5, ctypes.c_long, ctypes.POINTER(ctypes.c_void_p))(ctypes.byref(se_ptr))
            _check_hr(hr, "GetSessionEnumerator")
            cnt = ctypes.c_int(0)
            _check_hr(_vcall(se_ptr, 3, ctypes.c_long, ctypes.POINTER(ctypes.c_int))(ctypes.byref(cnt)), "GetCount")
            for idx in range(max(0, cnt.value)):
                ctl = ctypes.c_void_p()
                ctl2 = ctypes.c_void_p()
                sav = ctypes.c_void_p()
                try:
                    hr = _vcall(se_ptr, 4, ctypes.c_long, ctypes.c_int, ctypes.POINTER(ctypes.c_void_p))(idx, ctypes.byref(ctl))
                    if hr < 0 or not ctl.value:
                        continue
                    state = ctypes.c_int(0)
                    _vcall(ctl, 3, ctypes.c_long, ctypes.POINTER(ctypes.c_int))(ctypes.byref(state))
                    if state.value == 2:
                        continue

                    hr_q2 = _vcall(ctl, 0, ctypes.c_long, ctypes.POINTER(_GUID), ctypes.POINTER(ctypes.c_void_p))(
                        ctypes.byref(_IID_IAudioSessionControl2), ctypes.byref(ctl2)
                    )
                    if hr_q2 < 0 or not ctl2.value:
                        continue
                    pid = ctypes.c_uint(0)
                    _vcall(ctl2, 14, ctypes.c_long, ctypes.POINTER(ctypes.c_uint))(ctypes.byref(pid))
                    hr_sys = _vcall(ctl2, 15, ctypes.c_long)()
                    is_system = (hr_sys == 0) or (pid.value == 0)

                    hr_sav = _vcall(ctl, 0, ctypes.c_long, ctypes.POINTER(_GUID), ctypes.POINTER(ctypes.c_void_p))(
                        ctypes.byref(_IID_ISimpleAudioVolume), ctypes.byref(sav)
                    )
                    if hr_sav < 0 or not sav.value:
                        continue
                    svol = ctypes.c_float(1.0)
                    smute = ctypes.c_int(0)
                    _vcall(sav, 4, ctypes.c_long, ctypes.POINTER(ctypes.c_float))(ctypes.byref(svol))
                    _vcall(sav, 6, ctypes.c_long, ctypes.POINTER(ctypes.c_int))(ctypes.byref(smute))

                    exe = _resolve_pid_exe(int(pid.value)) if not is_system else ""
                    if not is_system and not exe:
                        continue
                    raw_sessions.append({
                        "pid": int(pid.value),
                        "state": int(state.value),
                        "is_system": is_system,
                        "exe": exe,
                        "volume": float(svol.value),
                        "muted": bool(smute.value),
                    })
                finally:
                    _release(sav)
                    _release(ctl2)
                    _release(ctl)
        finally:
            _release(se_ptr)

        return {
            "available": True,
            "master": {
                "volume": round(max(0.0, min(1.0, float(mvol.value))), 3),
                "muted": bool(mmute.value),
            },
            "sessions": group_audio_sessions(raw_sessions),
        }

    def get_state(self) -> dict[str, Any]:
        return self._with_audio_context(self._read_state_in_ctx)

    def set_master(self, volume: float | None = None, muted: bool | None = None) -> dict[str, Any]:
        def _apply(ep_ptr: ctypes.c_void_p, mgr_ptr: ctypes.c_void_p) -> dict[str, Any]:
            if volume is not None:
                val = max(0.0, min(1.0, float(volume)))
                _vcall(ep_ptr, 7, ctypes.c_long, ctypes.c_float, ctypes.c_void_p)(val, None)
            if muted is not None:
                _vcall(ep_ptr, 14, ctypes.c_long, ctypes.c_int, ctypes.c_void_p)(1 if muted else 0, None)
            return self._read_state_in_ctx(ep_ptr, mgr_ptr)

        return self._with_audio_context(_apply)

    def set_app(self, session_id: str, volume: float | None = None, muted: bool | None = None) -> dict[str, Any]:
        target_id = str(session_id or "").strip().lower()
        if not target_id:
            return self.get_state()

        def _apply(ep_ptr: ctypes.c_void_p, mgr_ptr: ctypes.c_void_p) -> dict[str, Any]:
            se_ptr = ctypes.c_void_p()
            try:
                hr = _vcall(mgr_ptr, 5, ctypes.c_long, ctypes.POINTER(ctypes.c_void_p))(ctypes.byref(se_ptr))
                _check_hr(hr, "GetSessionEnumerator")
                cnt = ctypes.c_int(0)
                _check_hr(_vcall(se_ptr, 3, ctypes.c_long, ctypes.POINTER(ctypes.c_int))(ctypes.byref(cnt)), "GetCount")
                for idx in range(max(0, cnt.value)):
                    ctl = ctypes.c_void_p()
                    ctl2 = ctypes.c_void_p()
                    sav = ctypes.c_void_p()
                    try:
                        hr = _vcall(se_ptr, 4, ctypes.c_long, ctypes.c_int, ctypes.POINTER(ctypes.c_void_p))(idx, ctypes.byref(ctl))
                        if hr < 0 or not ctl.value:
                            continue
                        state = ctypes.c_int(0)
                        _vcall(ctl, 3, ctypes.c_long, ctypes.POINTER(ctypes.c_int))(ctypes.byref(state))
                        if state.value == 2:
                            continue

                        hr_q2 = _vcall(ctl, 0, ctypes.c_long, ctypes.POINTER(_GUID), ctypes.POINTER(ctypes.c_void_p))(
                            ctypes.byref(_IID_IAudioSessionControl2), ctypes.byref(ctl2)
                        )
                        if hr_q2 < 0 or not ctl2.value:
                            continue
                        pid = ctypes.c_uint(0)
                        _vcall(ctl2, 14, ctypes.c_long, ctypes.POINTER(ctypes.c_uint))(ctypes.byref(pid))
                        hr_sys = _vcall(ctl2, 15, ctypes.c_long)()
                        is_system = (hr_sys == 0) or (pid.value == 0)
                        exe = _resolve_pid_exe(int(pid.value)) if not is_system else ""
                        sid = "system" if is_system else f"app:{exe.lower()}"
                        if sid != target_id:
                            continue

                        hr_sav = _vcall(ctl, 0, ctypes.c_long, ctypes.POINTER(_GUID), ctypes.POINTER(ctypes.c_void_p))(
                            ctypes.byref(_IID_ISimpleAudioVolume), ctypes.byref(sav)
                        )
                        if hr_sav < 0 or not sav.value:
                            continue
                        if volume is not None:
                            val = max(0.0, min(1.0, float(volume)))
                            _vcall(sav, 3, ctypes.c_long, ctypes.c_float, ctypes.c_void_p)(val, None)
                        if muted is not None:
                            _vcall(sav, 5, ctypes.c_long, ctypes.c_int, ctypes.c_void_p)(1 if muted else 0, None)
                    finally:
                        _release(sav)
                        _release(ctl2)
                        _release(ctl)
            finally:
                _release(se_ptr)
            return self._read_state_in_ctx(ep_ptr, mgr_ptr)

        return self._with_audio_context(_apply)
