"""Opt-in Forza UDP Data Out telemetry decoder and listener."""

from __future__ import annotations

import math
import socket
import struct
import threading
import time

from .protocol import clamp_float


def _finite(val: float, default: float = 0.0) -> float:
    return val if math.isfinite(val) else default


def decode_forza_packet(data: bytes) -> dict[str, object] | None:
    """Decode Forza Sled (>=232B) or Car Dash (311/323/324/331B) UDP telemetry."""
    n = len(data)
    if n < 232:
        return None

    try:
        is_race_on = struct.unpack_from("<i", data, 0)[0] != 0
        max_rpm = _finite(struct.unpack_from("<f", data, 8)[0], 0.0)
        idle_rpm = _finite(struct.unpack_from("<f", data, 12)[0], 0.0)
        rpm = _finite(struct.unpack_from("<f", data, 16)[0], 0.0)
        vx, vy, vz = struct.unpack_from("<3f", data, 32)
        slips = struct.unpack_from("<4f", data, 84)
    except struct.error:
        return None

    tire_slip = max(abs(_finite(s)) for s in slips)
    dash_off = 244 if n in (323, 324) else 232

    speed_mps = math.hypot(_finite(vx), _finite(vy), _finite(vz))
    gear_str = "N"

    if n >= dash_off + 16:
        dash_speed = _finite(struct.unpack_from("<f", data, dash_off + 12)[0], -1.0)
        if dash_speed >= 0.0:
            speed_mps = dash_speed

    if n >= dash_off + 76:
        gear_raw = struct.unpack_from("<B", data, dash_off + 75)[0]
        if gear_raw == 0:
            gear_str = "R"
        elif 1 <= gear_raw <= 10:
            gear_str = str(gear_raw)
        else:
            gear_str = "N"

    rpm_ratio = clamp_float(rpm / max_rpm, 0.0, 1.0) if max_rpm > 1.0 else 0.0
    speed_kmh = round(max(0.0, speed_mps * 3.6), 1)

    return {
        "is_race_on": is_race_on,
        "rpm": int(round(max(0.0, rpm))),
        "max_rpm": int(round(max(0.0, max_rpm))),
        "idle_rpm": int(round(max(0.0, idle_rpm))),
        "rpm_ratio": round(rpm_ratio, 4),
        "speed_kmh": speed_kmh,
        "gear": gear_str,
        "tire_slip": round(tire_slip, 3),
    }


class TelemetryEngine:
    """Thread-safe opt-in UDP listener for Forza Horizon / Motorsport Data Out."""

    STALE_SECONDS = 1.5

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._enabled = False
        self._port = 5300
        self._error = ""
        self._sock: socket.socket | None = None
        self._stop_event = threading.Event()
        self._thread: threading.Thread | None = None
        self._latest: dict[str, object] | None = None
        self._latest_ts = 0.0
        self._packets_rx = 0

    def set_config(self, enabled: bool, port: int = 5300) -> dict[str, object]:
        clean_port = max(1024, min(65535, int(port)))
        with self._lock:
            if not enabled:
                self._stop_locked()
                self._enabled = False
                self._port = clean_port
                self._error = ""
                return self._status_locked()

            if self._enabled and self._port == clean_port and self._sock is not None:
                return self._status_locked()

            self._stop_locked()
            self._port = clean_port
            try:
                sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                sock.bind(("0.0.0.0", clean_port))
                sock.settimeout(0.25)
            except OSError as exc:
                self._enabled = False
                self._error = f"Could not open UDP {clean_port}: {exc}"
                return self._status_locked()

            self._sock = sock
            self._enabled = True
            self._error = ""
            self._stop_event = threading.Event()
            t = threading.Thread(
                target=self._listen_loop,
                args=(sock, self._stop_event),
                name="VeloDeckTelemetry",
                daemon=True,
            )
            self._thread = t
            t.start()
            return self._status_locked()

    def _listen_loop(self, sock: socket.socket, stop_ev: threading.Event) -> None:
        while not stop_ev.is_set():
            try:
                data, _addr = sock.recvfrom(2048)
            except socket.timeout:
                continue
            except OSError:
                break
            decoded = decode_forza_packet(data)
            if decoded is not None:
                with self._lock:
                    self._latest = decoded
                    self._latest_ts = time.monotonic()
                    self._packets_rx += 1

    def _stop_locked(self) -> None:
        self._stop_event.set()
        sock = self._sock
        self._sock = None
        if sock is not None:
            try:
                sock.close()
            except OSError:
                pass
        t = self._thread
        self._thread = None
        self._latest = None
        self._latest_ts = 0.0
        if t is not None and t.is_alive() and t is not threading.current_thread():
            t.join(timeout=0.6)

    def get_latest(self) -> dict[str, object] | None:
        with self._lock:
            if not self._enabled or self._latest is None:
                return None
            if (time.monotonic() - self._latest_ts) > self.STALE_SECONDS:
                return None
            return dict(self._latest)

    def _status_locked(self) -> dict[str, object]:
        fresh = (
            self._enabled
            and self._latest is not None
            and (time.monotonic() - self._latest_ts) <= self.STALE_SECONDS
        )
        return {
            "enabled": self._enabled,
            "port": self._port,
            "active": fresh,
            "packets_rx": self._packets_rx,
            "error": self._error,
            "latest": dict(self._latest) if fresh and self._latest is not None else None,
        }

    def get_status(self) -> dict[str, object]:
        with self._lock:
            return self._status_locked()

    def close(self) -> None:
        with self._lock:
            self._stop_locked()
            self._enabled = False
