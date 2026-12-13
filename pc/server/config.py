"""Session configuration, LAN IP discovery, and runtime state."""

from __future__ import annotations

import ipaddress
import math
import secrets
import socket
import threading
import time
from dataclasses import dataclass, field

import psutil

from .custom_presets import (
    VALID_PEDAL_MODES,
    VALID_RACE_LAYOUTS,
    VALID_RACE_PRESETS,
    default_race_tuning_dict,
    sanitize_race_profile_fields,
)

DEFAULT_PORT = 8765


def default_race_settings() -> dict[str, object]:
    """Return default Forza-oriented steering, pedal, layout, and curve settings."""
    return default_race_tuning_dict()


def _clamp_finite(value: object, low: float, high: float, digits: int) -> float | None:
    if isinstance(value, bool):
        return None
    try:
        num = float(value)  # type: ignore[arg-type]
    except (TypeError, ValueError):
        return None
    if not math.isfinite(num):
        return None
    return round(max(low, min(high, num)), digits)


def generate_pin() -> str:
    """Return a 6-digit numeric pairing PIN using a CSPRNG."""
    return f"{secrets.randbelow(1_000_000):06d}"


def generate_token() -> str:
    """Return a URL-safe cryptographic session token."""
    return secrets.token_urlsafe(24)


def detect_lan_ip() -> str:
    """Prefer the active non-virtual IPv4 address (192.168.x / 10.x / 172.16-31.x)."""
    candidates: list[tuple[int, str]] = []
    try:
        stats = psutil.net_if_stats()
        addrs = psutil.net_if_addrs()
        for iface, iface_addrs in addrs.items():
            st = stats.get(iface)
            if not st or not st.isup:
                continue
            low_name = iface.lower()
            is_virtual = any(
                v in low_name
                for v in ("vethernet", "wsl", "docker", "vmware", "virtual", "loopback", "mumu", "hyper-v")
            )
            for addr in iface_addrs:
                if addr.family != socket.AF_INET:
                    continue
                ip_str = addr.address
                try:
                    ip_obj = ipaddress.ip_address(ip_str)
                except ValueError:
                    continue
                if ip_obj.is_loopback or ip_obj.is_link_local:
                    continue
                score = 0
                if not is_virtual:
                    score += 100
                if "wi-fi" in low_name or "wlan" in low_name or "ethernet" in low_name:
                    score += 30
                if ip_str.startswith("192.168."):
                    score += 20
                elif ip_str.startswith("10."):
                    score += 10
                candidates.append((score, ip_str))
    except Exception:
        pass

    if candidates:
        candidates.sort(key=lambda item: item[0], reverse=True)
        return candidates[0][1]

    # Fallback: UDP socket probe without sending any packet
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("192.168.1.1", 80))
            return s.getsockname()[0]
    except OSError:
        return "127.0.0.1"


@dataclass
class SessionState:
    """Thread-safe shared session and telemetry state."""

    port: int = DEFAULT_PORT
    udp_port: int = DEFAULT_PORT + 1
    pc_name: str = field(default_factory=socket.gethostname)
    pin: str = field(default_factory=generate_pin)
    token: str = field(default_factory=generate_token)
    udp_key: bytes = field(default_factory=lambda: secrets.token_bytes(4))
    lan_ip: str = field(default_factory=detect_lan_ip)

    connected: bool = False
    device_name: str = ""
    transport: str = ""
    client_ip: str = ""
    active_device_id: str = ""
    active_mode: str = "home"
    ping_ms: int = 0
    last_packet_ts: float = 0.0
    mouse_sensitivity: float = 1.1
    scroll_sensitivity: float = 1.0
    mouse_acceleration: bool = True
    mouse_precision: bool = False
    natural_scroll: bool = False
    cursor_monitor: int = 1
    race_settings: dict[str, object] = field(default_factory=default_race_settings)

    _auth_failures: dict[str, list[float]] = field(default_factory=dict, repr=False)
    _lock: threading.Lock = field(default_factory=threading.Lock, repr=False)

    AUTH_WINDOW_SECONDS = 60.0
    AUTH_MAX_FAILURES = 5

    def regenerate_pin(self) -> tuple[str, str]:
        with self._lock:
            self.pin = generate_pin()
            self.token = generate_token()
            self.udp_key = secrets.token_bytes(4)
            return self.pin, self.token

    def verify_pin(self, pin: str) -> bool:
        candidate = str(pin).strip()
        if not candidate:
            return False
        with self._lock:
            return secrets.compare_digest(self.pin, candidate)

    def verify_token(self, token: str) -> bool:
        with self._lock:
            return bool(token) and secrets.compare_digest(self.token, str(token).strip())

    def refresh_lan_ip(self) -> str:
        ip = detect_lan_ip()
        with self._lock:
            self.lan_ip = ip
            return ip

    def set_connected(self, device: str, transport: str, client_ip: str = "", device_id: str = "") -> None:
        with self._lock:
            self.connected = True
            self.device_name = device or "Android"
            self.transport = transport or "wifi"
            self.client_ip = client_ip
            self.active_device_id = device_id
            self.active_mode = "home"
            self.ping_ms = 0
            self.mouse_precision = False
            self.cursor_monitor = 1
            self.last_packet_ts = time.monotonic()

    def set_disconnected(self) -> None:
        with self._lock:
            self.connected = False
            self.device_name = ""
            self.transport = ""
            self.client_ip = ""
            self.active_device_id = ""
            self.active_mode = "home"
            self.ping_ms = 0
            self.mouse_precision = False
            self.cursor_monitor = 1
            self.token = generate_token()
            self.udp_key = secrets.token_bytes(4)

    def _prune_failures_locked(self, ip: str, now: float) -> list[float]:
        cutoff = now - self.AUTH_WINDOW_SECONDS
        entries = [ts for ts in self._auth_failures.get(ip, []) if ts >= cutoff]
        if entries:
            self._auth_failures[ip] = entries
        else:
            self._auth_failures.pop(ip, None)
        return entries

    def is_auth_locked(self, client_ip: str) -> bool:
        key = client_ip or "unknown"
        now = time.monotonic()
        with self._lock:
            entries = self._prune_failures_locked(key, now)
            return len(entries) >= self.AUTH_MAX_FAILURES

    def record_auth_failure(self, client_ip: str) -> bool:
        key = client_ip or "unknown"
        now = time.monotonic()
        with self._lock:
            entries = self._prune_failures_locked(key, now)
            entries.append(now)
            self._auth_failures[key] = entries
            return len(entries) >= self.AUTH_MAX_FAILURES

    def clear_auth_failures(self, client_ip: str) -> None:
        key = client_ip or "unknown"
        with self._lock:
            self._auth_failures.pop(key, None)

    def qr_payload(self) -> dict[str, object]:
        with self._lock:
            return {
                "v": 1,
                "host": self.lan_ip,
                "port": self.port,
                "pin": self.pin,
                "name": self.pc_name,
            }

    def get_race_settings(self) -> dict[str, object]:
        with self._lock:
            out = dict(self.race_settings)
            curve = out.get("custom_curve")
            if isinstance(curve, list):
                out["custom_curve"] = list(curve)
            steps = out.get("pedal_steps")
            if isinstance(steps, list):
                out["pedal_steps"] = list(steps)
            return out

    def update_race_settings(self, payload: dict[str, object]) -> dict[str, object]:
        with self._lock:
            self.race_settings = sanitize_race_profile_fields(payload, self.race_settings)
            out = dict(self.race_settings)
            curve = out.get("custom_curve")
            if isinstance(curve, list):
                out["custom_curve"] = list(curve)
            steps = out.get("pedal_steps")
            if isinstance(steps, list):
                out["pedal_steps"] = list(steps)
            return out
