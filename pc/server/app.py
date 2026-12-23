"""FastAPI server coordinating control, camera streaming, ADB USB bridge, and PC UI."""

from __future__ import annotations

import asyncio
import ctypes
import io
import ipaddress
import json
import os
import secrets
import sys
import tempfile
import threading
import time
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any, Callable
from urllib.parse import urlparse

import qrcode
from fastapi import FastAPI, HTTPException, Query, Request, WebSocket, WebSocketDisconnect
from fastapi.responses import FileResponse, HTMLResponse, JSONResponse, Response
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from concurrent.futures import ThreadPoolExecutor

from . import adb_bridge, autostart, file_engine, uac_helper
from .audio_mixer import AudioMixer
from .camera_engine import CameraEngine
from .config import SessionState
from .custom_presets import CustomRacePresetStore
from .gamepad_engine import VALID_RACE_DRIVERS, GamepadEngine
from .input_engine import (
    InputEngine,
    get_clipboard_text,
    get_shutdown_timer_status,
    is_process_elevated,
    schedule_shutdown_timer,
    set_clipboard_text,
    trigger_system_action,
)
from .paired_devices import PairedDeviceStore
from .paths import bundled_ui_dir, install_dir, is_frozen
from .playlist_sync import (
    PlaylistSyncManager,
    compute_phone_sync_plan,
    normalize_phone_dir,
    parse_youtube_url,
    sanitize_playlist_m3u_name,
    validate_local_dir,
)
from .pc_media_engine import (
    PcMediaEngine,
    WinmmMicStream,
    WinmmSpeakerStream,
    compute_pcm16_rms,
    list_pc_cameras,
    list_pc_mics,
    list_pc_outputs,
    pack_pc_audio_chunk,
)
from .system_audio import SystemAudioLoopbackStream
from .protocol import (
    PKT_GAMEPAD,
    PKT_MOUSE_ABS,
    PKT_MOUSE_MOVE,
    PKT_MOUSE_STATE,
    PKT_RACE,
    PKT_UDP_PING,
    VALID_MODES,
    clamp_float,
    decode_gamepad_packet,
    decode_mouse_abs_packet,
    decode_mouse_move_packet,
    decode_mouse_state_packet,
    decode_race_packet,
    decode_udp_ping_packet,
    parse_gamepad_json,
    parse_race_json,
)
from .screen_engine import ScreenEngine, pack_cursor_packet

CURSOR_STREAM_INTERVAL_S = 1.0 / 120.0
from .system_monitor import get_system_snapshot
from .telemetry_engine import TelemetryEngine
from .updater import apply_pc_installer_update, apply_pc_update, check_latest_release
from .version import APP_VERSION, GITHUB_REPO

UI_DIR = bundled_ui_dir()


class AdbActionRequest(BaseModel):
    serial: str | None = None


class SensitivityRequest(BaseModel):
    mouse_sensitivity: float | None = None
    scroll_sensitivity: float | None = None


class RaceSettingsRequest(BaseModel):
    preset: str | None = None
    sensitivity: float | None = None
    max_angle: float | None = None
    deadzone: float | None = None
    linearity: float | None = None
    smoothing: float | None = None
    invert: bool | None = None
    pedal_mode: str | None = None
    pedal_steps: list[int] | None = None
    layout: str | None = None
    custom_curve_enabled: bool | None = None
    custom_curve: list[float] | None = None


class CustomPresetRequest(BaseModel):
    id: str | None = None
    name: str
    sensitivity: float | None = None
    max_angle: float | None = None
    deadzone: float | None = None
    linearity: float | None = None
    smoothing: float | None = None
    invert: bool | None = None
    pedal_mode: str | None = None
    pedal_steps: list[int] | None = None
    layout: str | None = None
    custom_curve_enabled: bool | None = None
    custom_curve: list[float] | None = None


class AudioMasterRequest(BaseModel):
    volume: float | None = None
    muted: bool | None = None


class AudioAppRequest(BaseModel):
    id: str
    volume: float | None = None
    muted: bool | None = None


class AutostartRequest(BaseModel):
    enabled: bool
    run_as_admin: bool | None = None


class FileOpenRequest(BaseModel):
    path: str


class PhonePullRequest(BaseModel):
    path: str


class LocalFileOpenRequest(BaseModel):
    path: str


class GamepadDriverRequest(BaseModel):
    driver: str


class AxisTestRequest(BaseModel):
    axis: str
    delay_sec: float = 3.0


class TelemetryConfigRequest(BaseModel):
    enabled: bool
    port: int = 5300


class ApplyUpdateRequest(BaseModel):
    download_url: str
    checksums_url: str = ""


class PcMediaPermissionRequest(BaseModel):
    allowed: bool


class PcMediaOutputRequest(BaseModel):
    index: int


class PlaylistProfileRequest(BaseModel):
    id: str | None = None
    name: str
    url: str
    local_dir: str
    phone_dir: str = "/storage/emulated/0/Music"
    audio_format: str = "mp3"
    sync_order: bool = True
    write_m3u8: bool = True


class PlaylistIdRequest(BaseModel):
    id: str


class PlaylistSyncRequest(BaseModel):
    id: str
    apply_order: bool | None = None


class PlaylistTrackRequest(BaseModel):
    url: str
    local_dir: str
    audio_format: str = "mp3"
    profile_id: str = ""


class PlaylistPhoneRequest(BaseModel):
    id: str
    skip_renamed_matches: bool = True


class PlaylistOpenDirRequest(BaseModel):
    path: str


class VeloDeckRuntime:
    """Container holding session state and hardware engines for clean lifecycle management."""

    def __init__(
        self,
        state: SessionState | None = None,
        paired_devices: PairedDeviceStore | None = None,
        custom_presets: CustomRacePresetStore | None = None,
    ) -> None:
        self.state = state or SessionState()
        self.paired_devices = paired_devices or PairedDeviceStore()
        self.custom_presets = custom_presets or CustomRacePresetStore()
        self.gamepad = GamepadEngine()
        self.input = InputEngine()
        self.camera = CameraEngine()
        self.pc_media = PcMediaEngine()
        self.screen = ScreenEngine()
        self.telemetry = TelemetryEngine()
        self.audio_mixer = AudioMixer()
        self.playlist = PlaylistSyncManager()
        self.playlist_phone_task: asyncio.Task[None] | None = None
        self.active_control_ws: WebSocket | None = None
        self.active_camera_ws: WebSocket | None = None
        self.active_screen_ws: WebSocket | None = None
        self.active_screen_audio_ws: WebSocket | None = None
        self.screen_audio_active: bool = False
        self.active_pc_cam_ws: WebSocket | None = None
        self.active_pc_audio_ws: WebSocket | None = None
        self.active_phone_mic_ws: WebSocket | None = None
        self.uac_client = uac_helper.UacHelperClient()
        self._uac_executor = ThreadPoolExecutor(max_workers=1, thread_name_prefix="VeloDeckUac")
        self.dashboard_clients: set[WebSocket] = set()
        self.on_show_window: Callable[[], None] | None = None
        self.on_request_exit: Callable[[], None] | None = None
        self.phone_fs_futures: dict[str, asyncio.Future[dict[str, Any]]] = {}
        self.phone_pull_transfers: dict[str, dict[str, Any]] = {}
        self.phone_push_transfers: dict[str, dict[str, Any]] = {}
        self.phone_transfer_status: dict[str, Any] = {
            "active": False,
            "direction": "",
            "name": "",
            "bytes_done": 0,
            "total_bytes": 0,
        }
        self.update_progress: dict[str, Any] = {
            "state": "idle",
            "percent": 0,
            "downloaded_bytes": 0,
            "total_bytes": 0,
            "message": "",
        }
        # build_status() runs at 20 Hz from the dashboard socket; don't stat the
        # APK path on every poll.
        self._apk_ready_cache: bool | None = None
        self._apk_ready_ts: float = 0.0
        self._udp_protocol: _UdpControlProtocol | None = None

    def set_udp_protocol(self, proto: _UdpControlProtocol | None) -> None:
        self._udp_protocol = proto

    def clear_udp_peer(self) -> None:
        if self._udp_protocol is not None:
            self._udp_protocol.client_addr = None

    def has_udp_peer(self) -> bool:
        return (
            self.state.connected
            and self.state.transport == "wifi"
            and self._udp_protocol is not None
            and self._udp_protocol.client_addr is not None
        )

    def send_udp_cursor(self, packet: bytes) -> bool:
        if not self.has_udp_peer() or self._udp_protocol is None:
            return False
        return self._udp_protocol.send_authenticated(packet)

    def cancel_phone_fs_pending(self, reason: str = "Phone connection lost.") -> None:
        err_payload = {"ok": False, "error": reason}
        for fut in list(self.phone_fs_futures.values()):
            if not fut.done():
                fut.set_result(err_payload)
        for entry in list(self.phone_pull_transfers.values()):
            fut = entry.get("future")
            if isinstance(fut, asyncio.Future) and not fut.done():
                fut.set_result(err_payload)
        for entry in list(self.phone_push_transfers.values()):
            fut = entry.get("future")
            if isinstance(fut, asyncio.Future) and not fut.done():
                fut.set_result(err_payload)

    def enqueue_uac_action(self, payload: dict[str, Any]) -> None:
        """Dispatch a Winlogon Secure Desktop action in FIFO order without blocking asyncio/UDP."""
        try:
            self._uac_executor.submit(self.uac_client.send_action, dict(payload))
        except RuntimeError:
            pass

    def build_status(self) -> dict[str, Any]:
        now = time.monotonic()
        if self._apk_ready_cache is None or (now - self._apk_ready_ts) > 5.0:
            self._apk_ready_cache = adb_bridge.default_apk_path().is_file()
            self._apk_ready_ts = now
        apk_exists = self._apk_ready_cache
        screen_stats = self.screen.get_stats()
        screen_stats["audio_active"] = self.screen_audio_active
        return {
            "version": APP_VERSION,
            "github_repo": GITHUB_REPO,
            "pc_name": self.state.pc_name,
            "lan_ip": self.state.lan_ip,
            "port": self.state.port,
            "pin": self.state.pin,
            "connected": self.state.connected,
            "device_name": self.state.device_name,
            "transport": self.state.transport,
            "active_mode": self.state.active_mode,
            "ping_ms": self.state.ping_ms,
            "mouse_sensitivity": self.state.mouse_sensitivity,
            "scroll_sensitivity": self.state.scroll_sensitivity,
            "mouse_acceleration": self.state.mouse_acceleration,
            "natural_scroll": self.state.natural_scroll,
            "race_settings": self.state.get_race_settings(),
            "custom_race_presets": self.custom_presets.list_presets(),
            "paired_devices": self.paired_devices.list_devices(),
            "phone_transfer": dict(self.phone_transfer_status),
            "security": {
                "dashboard_local_only": True,
                "pin_rate_limit": True,
            },
            "apk_ready": apk_exists,
            "gamepad": self.gamepad.get_live_state(),
            "input": self.input.get_stats(),
            "camera": self.camera.get_stats(),
            "pc_media": self.pc_media.get_stats(),
            "screen": screen_stats,
            "monitors": self.screen.get_monitors(),
            "telemetry": self.telemetry.get_status(),
            "autostart": autostart.get_autostart_status(),
            "uac_helper": uac_helper.get_uac_service_status(),
            "shutdown": get_shutdown_timer_status(),
            "update": dict(self.update_progress),
        }

    def shutdown(self) -> None:
        self.screen.set_active(False)
        self.screen_audio_active = False
        self.uac_client.close()
        self._uac_executor.shutdown(wait=False, cancel_futures=True)
        self.telemetry.close()
        self.camera.stop()
        self.pc_media.stop_all()
        self.playlist.close()
        self.gamepad.close()
        self.input.close()


def _is_loopback_host(host: str) -> bool:
    clean = (host or "").strip().lower()
    if clean in ("127.0.0.1", "::1", "localhost", "testclient"):
        return True
    try:
        return ipaddress.ip_address(clean).is_loopback
    except ValueError:
        return False


def _is_allowed_origin(origin: str) -> bool:
    if not origin:
        return True
    try:
        parsed = urlparse(origin)
        return _is_loopback_host(parsed.hostname or "")
    except Exception:
        return False


def _require_local(request: Request) -> None:
    client_host = request.client.host if request.client else ""
    origin = request.headers.get("origin", "")
    if not _is_loopback_host(client_host) or not _is_allowed_origin(origin):
        raise HTTPException(status_code=403, detail="Local PC access only")


def _dispatch_binary_control(rt: VeloDeckRuntime, payload: bytes, allow_udp_ping: bool = False) -> bool:
    if not payload:
        return False
    tag = payload[0]
    if tag == PKT_RACE:
        rt.gamepad.update_race(decode_race_packet(payload))
    elif tag == PKT_GAMEPAD:
        rt.gamepad.update_gamepad(decode_gamepad_packet(payload))
    elif tag == PKT_MOUSE_MOVE:
        dx, dy = decode_mouse_move_packet(payload)
        if rt.screen.is_secure_desktop() and is_process_elevated():
            rt.enqueue_uac_action({"cmd": "mouse_move", "dx": dx * rt.state.mouse_sensitivity, "dy": dy * rt.state.mouse_sensitivity})
        else:
            rt.input.move_mouse(
                dx,
                dy,
                rt.state.mouse_sensitivity,
                rt.state.mouse_acceleration,
                rt.state.mouse_precision,
            )
    elif tag == PKT_MOUSE_STATE:
        pkt_ms = decode_mouse_state_packet(payload)
        if rt.screen.is_secure_desktop() and is_process_elevated():
            if pkt_ms.left_taps:
                rt.enqueue_uac_action({"cmd": "mouse_click", "button": "left", "action": "click"})
            if pkt_ms.right_taps:
                rt.enqueue_uac_action({"cmd": "mouse_click", "button": "right", "action": "click"})
            if pkt_ms.middle_taps:
                rt.enqueue_uac_action({"cmd": "mouse_click", "button": "middle", "action": "click"})
            # Keep normal engine baselines synced so exiting Secure Desktop never jumps the cursor.
            rt.input.apply_mouse_state(
                pkt_ms,
                rt.state.mouse_sensitivity,
                rt.state.scroll_sensitivity,
                rt.state.natural_scroll,
            )
        else:
            rt.input.apply_mouse_state(
                pkt_ms,
                rt.state.mouse_sensitivity,
                rt.state.scroll_sensitivity,
                rt.state.natural_scroll,
            )
    elif tag == PKT_MOUSE_ABS:
        pkt = decode_mouse_abs_packet(payload)
        if rt.screen.is_secure_desktop() and is_process_elevated():
            rt.enqueue_uac_action({
                "cmd": "mouse_abs",
                "nx": pkt.nx,
                "ny": pkt.ny,
                "action": pkt.action,
                "monitor": pkt.monitor,
            })
        else:
            mon_rect = rt.screen.get_monitor_rect(pkt.monitor)
            rt.input.apply_mouse_abs_packet(pkt, mon_rect)
    elif allow_udp_ping and tag == PKT_UDP_PING:
        decode_udp_ping_packet(payload)
    else:
        return False
    rt.state.last_packet_ts = time.monotonic()
    return True


def handle_udp_datagram(rt: VeloDeckRuntime, data: bytes, source_ip: str = "") -> bool:
    """Authenticate 4-byte session key + client IP and dispatch binary input packets."""
    if source_ip and rt.state.client_ip and source_ip != rt.state.client_ip:
        return False
    if len(data) <= 4 or not secrets.compare_digest(data[:4], rt.state.udp_key):
        return False
    try:
        return _dispatch_binary_control(rt, data[4:], allow_udp_ping=True)
    except ValueError:
        return False


class _UdpControlProtocol(asyncio.DatagramProtocol):
    def __init__(self, runtime: VeloDeckRuntime) -> None:
        self._rt = runtime
        self._transport: asyncio.DatagramTransport | None = None
        self.client_addr: tuple[str, int] | None = None

    def connection_made(self, transport: asyncio.BaseTransport) -> None:
        self._transport = transport  # type: ignore[assignment]

    def datagram_received(self, data: bytes, addr: tuple[str, int]) -> None:
        ok = handle_udp_datagram(self._rt, data, addr[0] if addr else "")
        if ok:
            self.client_addr = addr
            if len(data) == 9 and data[4] == PKT_UDP_PING and self._transport is not None:
                self._transport.sendto(data, addr)

    def send_authenticated(self, body: bytes) -> bool:
        if self._transport is None or self.client_addr is None:
            return False
        try:
            self._transport.sendto(self._rt.state.udp_key + body, self.client_addr)
            return True
        except Exception:
            return False


def create_app(runtime: VeloDeckRuntime | None = None) -> FastAPI:
    rt = runtime or VeloDeckRuntime()

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        transport = None
        if rt.state.udp_port >= 0:
            loop = asyncio.get_running_loop()
            try:
                transport, proto = await loop.create_datagram_endpoint(
                    lambda: _UdpControlProtocol(rt),
                    local_addr=("0.0.0.0", rt.state.udp_port),
                )
                rt.set_udp_protocol(proto)  # type: ignore[arg-type]
            except OSError:
                transport = None
        try:
            yield
        finally:
            rt.set_udp_protocol(None)
            if transport is not None:
                transport.close()

    app = FastAPI(title="VeloDeck", version=APP_VERSION, lifespan=lifespan)
    app.state.runtime = rt

    @app.middleware("http")
    async def _guard_static_local(request: Request, call_next):
        if request.url.path.startswith("/static/"):
            try:
                _require_local(request)
            except HTTPException as exc:
                return JSONResponse({"detail": exc.detail}, status_code=exc.status_code)
        return await call_next(request)

    if UI_DIR.is_dir():
        app.mount("/static", StaticFiles(directory=str(UI_DIR)), name="static")

    @app.get("/")
    async def index(request: Request) -> HTMLResponse:
        _require_local(request)
        html = (UI_DIR / "index.html").read_text(encoding="utf-8")
        html = html.replace('id="app-version-pill">v—</span>', f'id="app-version-pill">v{APP_VERSION}</span>', 1)
        return HTMLResponse(html)

    @app.get("/api/status")
    async def api_status(request: Request) -> JSONResponse:
        _require_local(request)
        return JSONResponse(rt.build_status())

    @app.post("/api/window/show")
    async def api_window_show(request: Request) -> JSONResponse:
        _require_local(request)
        if rt.on_show_window is not None:
            rt.on_show_window()
        return JSONResponse({"ok": True})

    @app.post("/api/admin/relaunch-elevated")
    async def api_relaunch_elevated(request: Request) -> JSONResponse:
        _require_local(request)
        if sys.platform != "win32":
            return JSONResponse({"ok": False, "message": "Only supported on Windows."}, status_code=400)
        if is_process_elevated():
            return JSONResponse({"ok": True, "already_elevated": True, "message": "Already running as Administrator."})
        if getattr(sys, "frozen", False):
            exe = sys.executable
            params = f"--port {rt.state.port} --wait-port"
            work_dir = str(install_dir())
        else:
            pc_dir = install_dir()
            pyw = pc_dir / ".venv" / "Scripts" / "pythonw.exe"
            exe = str(pyw if pyw.is_file() else sys.executable)
            script = pc_dir / "velodeck.py"
            params = f'"{script}" --port {rt.state.port} --wait-port'
            work_dir = str(pc_dir)
        res = ctypes.windll.shell32.ShellExecuteW(None, "runas", exe, params, work_dir, 1)
        if int(res) <= 32:
            return JSONResponse({"ok": False, "message": "Administrator prompt was cancelled or denied."}, status_code=400)
        if rt.on_request_exit is not None:
            threading.Timer(0.25, rt.on_request_exit).start()
        return JSONResponse({"ok": True, "message": "Relaunching VeloDeck as Administrator..."})

    @app.get("/api/qr.png")
    async def api_qr(request: Request) -> Response:
        _require_local(request)
        rt.state.refresh_lan_ip()
        payload = json.dumps(rt.state.qr_payload(), separators=(",", ":"))
        qr = qrcode.QRCode(
            version=None,
            error_correction=qrcode.constants.ERROR_CORRECT_M,
            box_size=8,
            border=2,
        )
        qr.add_data(payload)
        qr.make(fit=True)
        img = qr.make_image(fill_color="#0B0D12", back_color="#F1F5F9")
        buf = io.BytesIO()
        img.save(buf, format="PNG")
        return Response(content=buf.getvalue(), media_type="image/png")

    @app.post("/api/pin/regenerate")
    async def api_regenerate_pin(request: Request) -> JSONResponse:
        _require_local(request)
        pin, _ = rt.state.regenerate_pin()
        ws = rt.active_control_ws
        if ws is not None:
            try:
                await ws.close(code=4401, reason="PIN regenerated")
            except Exception:
                pass
        return JSONResponse({"pin": pin})

    @app.get("/api/devices")
    async def api_devices_list(request: Request) -> JSONResponse:
        _require_local(request)
        return JSONResponse({"devices": rt.paired_devices.list_devices()})

    @app.post("/api/devices/revoke-all")
    async def api_devices_revoke_all(request: Request) -> JSONResponse:
        _require_local(request)
        removed = rt.paired_devices.revoke_all()
        ws = rt.active_control_ws
        if ws is not None:
            try:
                await ws.close(code=4401, reason="All devices revoked")
            except Exception:
                pass
        return JSONResponse({"ok": True, "removed": removed, "devices": []})

    @app.post("/api/devices/{device_id}/revoke")
    async def api_device_revoke(request: Request, device_id: str) -> JSONResponse:
        _require_local(request)
        ok = rt.paired_devices.revoke_device(device_id)
        if rt.state.active_device_id == device_id and rt.active_control_ws is not None:
            try:
                await rt.active_control_ws.close(code=4401, reason="Device revoked")
            except Exception:
                pass
        return JSONResponse({"ok": ok, "devices": rt.paired_devices.list_devices()})

    @app.post("/api/gamepad/reset")
    async def api_gamepad_reset(request: Request) -> JSONResponse:
        _require_local(request)
        rt.gamepad.reset_neutral()
        return JSONResponse({"ok": True})

    @app.post("/api/gamepad/disconnect")
    async def api_gamepad_disconnect(request: Request) -> JSONResponse:
        _require_local(request)
        state = await asyncio.to_thread(rt.gamepad.disconnect_virtual)
        return JSONResponse({"ok": True, "gamepad": state})

    @app.post("/api/gamepad/connect")
    async def api_gamepad_connect(request: Request) -> JSONResponse:
        _require_local(request)
        state = await asyncio.to_thread(rt.gamepad.connect_virtual)
        return JSONResponse({"ok": True, "gamepad": state})

    @app.post("/api/gamepad/driver")
    async def api_gamepad_driver(request: Request, body: GamepadDriverRequest) -> JSONResponse:
        _require_local(request)
        driver = body.driver.strip().lower()
        if driver not in VALID_RACE_DRIVERS:
            return JSONResponse(
                {"ok": False, "error": f"Invalid driver: {body.driver}"},
                status_code=400,
            )
        state = rt.gamepad.set_race_driver(driver)
        return JSONResponse({"ok": True, "gamepad": state})

    @app.post("/api/gamepad/vjoy/configure")
    async def api_gamepad_vjoy_configure(request: Request) -> JSONResponse:
        _require_local(request)
        ok, msg = await asyncio.to_thread(rt.gamepad.configure_vjoy)
        return JSONResponse(
            {"ok": ok, "message": msg, "gamepad": rt.gamepad.get_live_state()},
            status_code=200 if ok else 400,
        )

    @app.post("/api/gamepad/test-axis")
    async def api_gamepad_test_axis(request: Request, body: AxisTestRequest) -> JSONResponse:
        _require_local(request)
        ok, msg = rt.gamepad.trigger_axis_test(body.axis, body.delay_sec)
        return JSONResponse({"ok": ok, "message": msg}, status_code=200 if ok else 400)

    @app.post("/api/telemetry/config")
    async def api_telemetry_config(request: Request, body: TelemetryConfigRequest) -> JSONResponse:
        _require_local(request)
        status = rt.telemetry.set_config(body.enabled, body.port)
        return JSONResponse(status, status_code=400 if status.get("error") else 200)

    @app.get("/api/audio/sessions")
    async def api_audio_sessions(request: Request) -> JSONResponse:
        _require_local(request)
        state = await asyncio.to_thread(rt.audio_mixer.get_state)
        return JSONResponse(state)

    @app.post("/api/audio/master")
    async def api_audio_master(request: Request, body: AudioMasterRequest) -> JSONResponse:
        _require_local(request)
        state = await asyncio.to_thread(rt.audio_mixer.set_master, body.volume, body.muted)
        return JSONResponse(state)

    @app.post("/api/audio/app")
    async def api_audio_app(request: Request, body: AudioAppRequest) -> JSONResponse:
        _require_local(request)
        state = await asyncio.to_thread(rt.audio_mixer.set_app, body.id, body.volume, body.muted)
        return JSONResponse(state)

    @app.get("/api/autostart")
    async def api_autostart_get(request: Request) -> JSONResponse:
        _require_local(request)
        return JSONResponse(autostart.get_autostart_status())

    @app.post("/api/autostart")
    async def api_autostart_set(request: Request, body: AutostartRequest) -> JSONResponse:
        _require_local(request)
        res = await asyncio.to_thread(
            autostart.set_autostart,
            body.enabled,
            True,
            None,
            body.run_as_admin,
        )
        return JSONResponse(res, status_code=200 if res.get("ok") or not res.get("supported") else 500)

    @app.get("/api/uac-helper")
    async def api_uac_helper_get(request: Request) -> JSONResponse:
        _require_local(request)
        return JSONResponse(uac_helper.get_uac_service_status())

    @app.post("/api/uac-helper/install")
    async def api_uac_helper_install(request: Request) -> JSONResponse:
        _require_local(request)
        res = await asyncio.to_thread(uac_helper.install_uac_service)
        return JSONResponse(res, status_code=200 if res.get("ok") else 400)

    @app.post("/api/uac-helper/uninstall")
    async def api_uac_helper_uninstall(request: Request) -> JSONResponse:
        _require_local(request)
        res = await asyncio.to_thread(uac_helper.uninstall_uac_service)
        return JSONResponse(res, status_code=200 if res.get("ok") else 400)

    @app.get("/api/update/check")
    async def api_update_check(request: Request) -> JSONResponse:
        _require_local(request)
        res = await asyncio.to_thread(check_latest_release)
        return JSONResponse(res)

    @app.get("/api/update/progress")
    async def api_update_progress(request: Request) -> JSONResponse:
        _require_local(request)
        return JSONResponse(dict(rt.update_progress))

    @app.post("/api/update/apply-pc")
    async def api_update_apply_pc(request: Request, body: ApplyUpdateRequest) -> JSONResponse:
        _require_local(request)
        if is_frozen() or body.download_url.strip().lower().endswith(".exe"):
            def _on_progress(progress: dict[str, Any]) -> None:
                rt.update_progress = dict(progress)

            ok, msg = await asyncio.to_thread(
                apply_pc_installer_update,
                body.download_url,
                body.checksums_url,
                None,
                _on_progress,
                rt.on_request_exit,
            )
            return JSONResponse(
                {"ok": ok, "message": msg, "update": dict(rt.update_progress)},
                status_code=200 if ok else 400,
            )
        ok, msg = await asyncio.to_thread(apply_pc_update, body.download_url)
        return JSONResponse({"ok": ok, "message": msg}, status_code=200 if ok else 400)

    @app.post("/api/settings")
    async def api_settings(request: Request, body: SensitivityRequest) -> JSONResponse:
        _require_local(request)
        if body.mouse_sensitivity is not None:
            rt.state.mouse_sensitivity = clamp_float(body.mouse_sensitivity, 0.2, 5.0)
        if body.scroll_sensitivity is not None:
            rt.state.scroll_sensitivity = clamp_float(body.scroll_sensitivity, 0.2, 4.0)
        return JSONResponse(
            {
                "mouse_sensitivity": rt.state.mouse_sensitivity,
                "scroll_sensitivity": rt.state.scroll_sensitivity,
            }
        )

    @app.post("/api/race-settings")
    async def api_race_settings(request: Request, body: RaceSettingsRequest) -> JSONResponse:
        _require_local(request)
        patch = body.model_dump(exclude_none=True)
        updated = rt.state.update_race_settings(patch)
        ws = rt.active_control_ws
        if ws is not None:
            try:
                await ws.send_text(json.dumps({"type": "race_settings", **updated}))
            except Exception:
                pass
        return JSONResponse(updated)

    @app.post("/api/race-presets")
    async def api_race_presets_upsert(request: Request, body: CustomPresetRequest) -> JSONResponse:
        _require_local(request)
        saved = rt.custom_presets.upsert_preset(body.model_dump(exclude_none=True))
        all_presets = rt.custom_presets.list_presets()
        ws = rt.active_control_ws
        if ws is not None:
            try:
                await ws.send_text(json.dumps({"type": "custom_race_presets", "presets": all_presets}))
            except Exception:
                pass
        return JSONResponse({"ok": True, "preset": saved, "presets": all_presets})

    @app.delete("/api/race-presets/{preset_id}")
    async def api_race_presets_delete(request: Request, preset_id: str) -> JSONResponse:
        _require_local(request)
        deleted = rt.custom_presets.delete_preset(preset_id)
        all_presets = rt.custom_presets.list_presets()
        ws = rt.active_control_ws
        if ws is not None:
            try:
                await ws.send_text(json.dumps({"type": "custom_race_presets", "presets": all_presets}))
            except Exception:
                pass
        return JSONResponse({"ok": deleted, "presets": all_presets})

    @app.get("/api/adb/devices")
    async def api_adb_devices(request: Request) -> JSONResponse:
        _require_local(request)
        available, devices, err = await asyncio.to_thread(adb_bridge.list_devices)
        return JSONResponse(
            {
                "adb_available": available,
                "devices": [
                    {"serial": d.serial, "state": d.state, "model": d.model}
                    for d in devices
                ],
                "error": err,
                "apk_ready": adb_bridge.default_apk_path().is_file(),
            }
        )

    @app.post("/api/adb/connect")
    async def api_adb_connect(request: Request, body: AdbActionRequest | None = None) -> JSONResponse:
        _require_local(request)
        serial = body.serial if body else None
        ok, msg = await asyncio.to_thread(adb_bridge.connect_usb_reverse, rt.state.port, serial)
        return JSONResponse({"ok": ok, "message": msg}, status_code=200 if ok else 400)

    @app.post("/api/adb/install-tools")
    async def api_adb_install_tools(request: Request) -> JSONResponse:
        _require_local(request)
        ok, msg = await asyncio.to_thread(adb_bridge.install_platform_tools)
        return JSONResponse({"ok": ok, "message": msg}, status_code=200 if ok else 400)

    @app.post("/api/adb/install-apk")
    async def api_adb_install(request: Request, body: AdbActionRequest | None = None) -> JSONResponse:
        _require_local(request)
        serial = body.serial if body else None
        ok, msg = await asyncio.to_thread(adb_bridge.install_apk, None, serial)
        return JSONResponse({"ok": ok, "message": msg}, status_code=200 if ok else 400)

    @app.get("/api/camera/preview.jpg")
    async def api_camera_preview(request: Request) -> Response:
        _require_local(request)
        frame = rt.camera.get_preview_jpeg()
        if not frame:
            return Response(status_code=204)
        return Response(content=frame, media_type="image/jpeg")

    def _require_token(request: Request, token: str = "") -> None:
        hdr = request.headers.get("x-velodeck-token", "")
        if not rt.state.verify_token(hdr or token):
            raise HTTPException(status_code=401, detail="Unauthorized request")

    async def _close_ws_safe(ws: WebSocket | None, code: int = 1000, reason: str = "") -> None:
        if ws is None:
            return
        try:
            await ws.close(code=code, reason=reason)
        except Exception:
            pass

    @app.post("/api/pc-media/permission")
    async def api_pc_media_permission(request: Request, body: PcMediaPermissionRequest) -> JSONResponse:
        _require_local(request)
        allowed = rt.pc_media.set_allowed(body.allowed)
        if not allowed:
            await _close_ws_safe(rt.active_pc_cam_ws, code=4403, reason="Access revoked on PC")
            await _close_ws_safe(rt.active_pc_audio_ws, code=4403, reason="Access revoked on PC")
        return JSONResponse({"ok": True, "pc_media": rt.pc_media.get_stats()})

    @app.post("/api/pc-media/stop")
    async def api_pc_media_stop(request: Request) -> JSONResponse:
        _require_local(request)
        await _close_ws_safe(rt.active_pc_cam_ws, code=1000, reason="Stopped from PC")
        await _close_ws_safe(rt.active_pc_audio_ws, code=1000, reason="Stopped from PC")
        await _close_ws_safe(rt.active_phone_mic_ws, code=1000, reason="Stopped from PC")
        rt.pc_media.stop_all()
        return JSONResponse({"ok": True, "pc_media": rt.pc_media.get_stats()})

    @app.get("/api/pc-media/outputs")
    async def api_pc_media_outputs(request: Request) -> JSONResponse:
        _require_local(request)
        outputs = await asyncio.to_thread(list_pc_outputs)
        return JSONResponse({
            "outputs": outputs,
            "selected_index": rt.pc_media.get_phone_mic_output(),
        })

    @app.post("/api/pc-media/output")
    async def api_pc_media_output_set(request: Request, body: PcMediaOutputRequest) -> JSONResponse:
        _require_local(request)
        idx = rt.pc_media.set_phone_mic_output(body.index)
        return JSONResponse({"ok": True, "selected_index": idx, "pc_media": rt.pc_media.get_stats()})

    @app.get("/api/pc-media/devices")
    async def api_pc_media_devices(request: Request, token: str = Query(default="")) -> JSONResponse:
        _require_token(request, token)
        if not rt.pc_media.is_allowed():
            return JSONResponse({"allowed": False, "cameras": [], "mics": [], "outputs": []})
        cams = await asyncio.to_thread(list_pc_cameras)
        mics = await asyncio.to_thread(list_pc_mics)
        outs = await asyncio.to_thread(list_pc_outputs)
        return JSONResponse({
            "allowed": True,
            "cameras": cams,
            "mics": mics,
            "outputs": outs,
        })

    @app.get("/api/files/roots")
    async def api_files_roots(request: Request, token: str = Query(default="")) -> JSONResponse:
        _require_token(request, token)
        roots = await asyncio.to_thread(file_engine.get_roots)
        return JSONResponse({"roots": roots})

    @app.get("/api/files/list")
    async def api_files_list(
        request: Request,
        path: str = Query(default=""),
        token: str = Query(default=""),
    ) -> JSONResponse:
        _require_token(request, token)
        try:
            listing = await asyncio.to_thread(file_engine.list_directory, path or None)
            return JSONResponse(listing)
        except (FileNotFoundError, PermissionError) as exc:
            raise HTTPException(status_code=404, detail=str(exc))

    @app.get("/api/files/download")
    async def api_files_download(
        request: Request,
        path: str = Query(...),
        token: str = Query(default=""),
    ) -> FileResponse:
        _require_token(request, token)
        try:
            target = await asyncio.to_thread(file_engine.resolve_safe_file, path)
        except FileNotFoundError as exc:
            raise HTTPException(status_code=404, detail=str(exc))
        return FileResponse(str(target), filename=target.name)

    @app.post("/api/files/upload")
    async def api_files_upload(
        request: Request,
        name: str = Query(default="file.bin"),
        dir: str = Query(default=""),
        token: str = Query(default=""),
    ) -> JSONResponse:
        _require_token(request, token)
        dest = await asyncio.to_thread(file_engine.resolve_upload_dest, dir or None, name)
        tmp = dest.with_suffix(dest.suffix + ".part")
        written = 0
        try:
            with open(tmp, "wb") as fp:
                async for chunk in request.stream():
                    if chunk:
                        fp.write(chunk)
                        written += len(chunk)
            tmp.replace(dest)
        except Exception as exc:
            tmp.unlink(missing_ok=True)
            raise HTTPException(status_code=500, detail=str(exc))
        return JSONResponse({"ok": True, "path": str(dest), "name": dest.name, "size": written})

    @app.post("/api/files/open")
    async def api_files_open(
        request: Request,
        body: FileOpenRequest,
        token: str = Query(default=""),
    ) -> JSONResponse:
        _require_token(request, token)
        try:
            target = await asyncio.to_thread(file_engine.resolve_safe_file, body.path)
            if os.name == "nt":
                os.startfile(str(target))
            return JSONResponse({"ok": True})
        except Exception as exc:
            raise HTTPException(status_code=400, detail=str(exc))

    def _reset_phone_transfer_status() -> None:
        rt.phone_transfer_status = {
            "active": False,
            "direction": "",
            "name": "",
            "bytes_done": 0,
            "total_bytes": 0,
        }

    async def _request_phone_fs_list(path: str = "") -> tuple[int, dict[str, Any]]:
        ws = rt.active_control_ws
        if ws is None:
            return 409, {"ok": False, "error": "Phone is not connected."}
        req_id = secrets.token_hex(8)
        loop = asyncio.get_running_loop()
        fut: asyncio.Future[dict[str, Any]] = loop.create_future()
        rt.phone_fs_futures[req_id] = fut
        try:
            await ws.send_text(json.dumps({"type": "phone_fs_list", "req_id": req_id, "path": path}))
            res = await asyncio.wait_for(fut, timeout=10.0)
            return 200, res
        except asyncio.TimeoutError:
            return 504, {"ok": False, "error": "Phone did not respond."}
        except Exception as exc:
            return 500, {"ok": False, "error": str(exc)}
        finally:
            rt.phone_fs_futures.pop(req_id, None)

    async def _relay_push_path(
        file_path: Path,
        phone_dir: str,
        clean_name: str,
        size: int,
        delete_after: bool,
    ) -> tuple[int, dict[str, Any]]:
        ws = rt.active_control_ws
        if ws is None:
            if delete_after:
                file_path.unlink(missing_ok=True)
            return 409, {"ok": False, "error": "Phone is not connected."}
        transfer_id = secrets.token_hex(8)
        loop = asyncio.get_running_loop()
        fut: asyncio.Future[dict[str, Any]] = loop.create_future()
        rt.phone_push_transfers[transfer_id] = {
            "future": fut,
            "temp_path": file_path,
            "name": clean_name,
            "size": size,
        }
        rt.phone_transfer_status = {
            "active": True,
            "direction": "push",
            "name": clean_name,
            "bytes_done": 0,
            "total_bytes": size,
        }
        try:
            await ws.send_text(
                json.dumps(
                    {
                        "type": "phone_fs_push",
                        "transfer_id": transfer_id,
                        "dir": phone_dir,
                        "name": clean_name,
                        "size": size,
                    }
                )
            )
            res = await asyncio.wait_for(fut, timeout=300.0)
            return 200, res
        except asyncio.TimeoutError:
            return 504, {"ok": False, "error": "Sending to phone timed out."}
        except Exception as exc:
            return 500, {"ok": False, "error": str(exc)}
        finally:
            rt.phone_push_transfers.pop(transfer_id, None)
            if delete_after:
                file_path.unlink(missing_ok=True)
            _reset_phone_transfer_status()

    @app.get("/api/phone-files/list")
    async def api_phone_files_list(request: Request, path: str = Query(default="")) -> JSONResponse:
        _require_local(request)
        status_code, payload = await _request_phone_fs_list(path)
        return JSONResponse(payload, status_code=status_code)

    @app.post("/api/phone-files/pull")
    async def api_phone_files_pull(request: Request, body: PhonePullRequest) -> JSONResponse:
        _require_local(request)
        ws = rt.active_control_ws
        if ws is None:
            return JSONResponse({"ok": False, "error": "Phone is not connected."}, status_code=409)

        transfer_id = secrets.token_hex(8)
        loop = asyncio.get_running_loop()
        fut: asyncio.Future[dict[str, Any]] = loop.create_future()
        rt.phone_pull_transfers[transfer_id] = {"future": fut, "path": body.path}
        try:
            await ws.send_text(
                json.dumps({"type": "phone_fs_pull", "transfer_id": transfer_id, "path": body.path})
            )
            res = await asyncio.wait_for(fut, timeout=300.0)
            return JSONResponse(res)
        except asyncio.TimeoutError:
            return JSONResponse({"ok": False, "error": "File transfer timed out."}, status_code=504)
        except Exception as exc:
            return JSONResponse({"ok": False, "error": str(exc)}, status_code=500)
        finally:
            rt.phone_pull_transfers.pop(transfer_id, None)
            _reset_phone_transfer_status()

    @app.post("/api/phone-files/push")
    async def api_phone_files_push(
        request: Request,
        dir: str = Query(default=""),
        name: str = Query(default="file.bin"),
    ) -> JSONResponse:
        _require_local(request)
        if rt.active_control_ws is None:
            return JSONResponse({"ok": False, "error": "Phone is not connected."}, status_code=409)

        clean_name = file_engine.sanitize_filename(name)
        transfer_id = secrets.token_hex(8)
        tmp_path = Path(tempfile.gettempdir()) / f"velodeck_push_{transfer_id}.tmp"
        written = 0
        try:
            total_hdr = int(request.headers.get("content-length") or 0)
        except ValueError:
            total_hdr = 0

        try:
            rt.phone_transfer_status = {
                "active": True,
                "direction": "push",
                "name": clean_name,
                "bytes_done": 0,
                "total_bytes": total_hdr,
            }
            with open(tmp_path, "wb") as fp:
                async for chunk in request.stream():
                    if chunk:
                        fp.write(chunk)
                        written += len(chunk)
                        rt.phone_transfer_status["bytes_done"] = written
        except Exception as exc:
            tmp_path.unlink(missing_ok=True)
            _reset_phone_transfer_status()
            return JSONResponse({"ok": False, "error": str(exc)}, status_code=500)

        status_code, payload = await _relay_push_path(tmp_path, dir, clean_name, written, delete_after=True)
        return JSONResponse(payload, status_code=status_code)

    @app.get("/api/playlist/status")
    async def api_playlist_status(request: Request) -> JSONResponse:
        _require_local(request)
        status = rt.playlist.get_status()
        job = status.get("job")
        if isinstance(job, dict) and job.get("busy") and job.get("action") == "phone_push":
            pt = rt.phone_transfer_status
            total_b = int(pt.get("total_bytes") or 0)
            done_b = int(pt.get("bytes_done") or 0)
            if pt.get("active") and total_b > 0:
                file_pct = min(100.0, (done_b / total_b) * 100.0)
                done_c = int(job.get("done_count") or 0)
                total_c = max(1, int(job.get("total_count") or 1))
                job["track_percent"] = round(file_pct, 1)
                job["percent"] = round(min(100.0, ((done_c + file_pct / 100.0) / total_c) * 100.0), 1)
                job["stage"] = "Sending to phone..."
        return JSONResponse(status)

    @app.post("/api/playlist/profiles")
    async def api_playlist_save_profile(request: Request, body: PlaylistProfileRequest) -> JSONResponse:
        _require_local(request)
        try:
            profile = rt.playlist.store.upsert(body.model_dump())
            return JSONResponse({"ok": True, "profile": profile, "status": rt.playlist.get_status()})
        except ValueError as exc:
            return JSONResponse({"ok": False, "error": str(exc)}, status_code=400)

    @app.post("/api/playlist/select")
    async def api_playlist_select(request: Request, body: PlaylistIdRequest) -> JSONResponse:
        _require_local(request)
        if not rt.playlist.store.set_active(body.id):
            return JSONResponse({"ok": False, "error": "Playlist not found."}, status_code=404)
        return JSONResponse({"ok": True, "status": rt.playlist.get_status()})

    @app.delete("/api/playlist/profiles/{profile_id}")
    async def api_playlist_delete_profile(request: Request, profile_id: str) -> JSONResponse:
        _require_local(request)
        if not rt.playlist.store.delete(profile_id):
            return JSONResponse({"ok": False, "error": "Playlist not found."}, status_code=404)
        return JSONResponse({"ok": True, "status": rt.playlist.get_status()})

    @app.post("/api/playlist/scan")
    async def api_playlist_scan(request: Request, body: PlaylistIdRequest) -> JSONResponse:
        _require_local(request)
        ok, msg = rt.playlist.start_scan(body.id)
        return JSONResponse({"ok": ok, "message": msg}, status_code=200 if ok else 409)

    @app.post("/api/playlist/sync")
    async def api_playlist_sync(request: Request, body: PlaylistSyncRequest) -> JSONResponse:
        _require_local(request)
        ok, msg = rt.playlist.start_sync(body.id, apply_order=body.apply_order)
        return JSONResponse({"ok": ok, "message": msg}, status_code=200 if ok else 409)

    @app.post("/api/playlist/reorder")
    async def api_playlist_reorder(request: Request, body: PlaylistIdRequest) -> JSONResponse:
        _require_local(request)
        ok, msg = rt.playlist.start_reorder(body.id)
        return JSONResponse({"ok": ok, "message": msg}, status_code=200 if ok else 409)

    @app.post("/api/playlist/add-track")
    async def api_playlist_add_track(request: Request, body: PlaylistTrackRequest) -> JSONResponse:
        _require_local(request)
        try:
            ok, msg = rt.playlist.start_add_track(
                url=body.url,
                local_dir_str=body.local_dir,
                audio_format=body.audio_format,
                profile_id=body.profile_id,
            )
            return JSONResponse({"ok": ok, "message": msg}, status_code=200 if ok else 409)
        except ValueError as exc:
            return JSONResponse({"ok": False, "error": str(exc)}, status_code=400)

    @app.post("/api/playlist/cancel")
    async def api_playlist_cancel(request: Request) -> JSONResponse:
        _require_local(request)
        return JSONResponse(rt.playlist.cancel())

    @app.post("/api/playlist/open-dir")
    async def api_playlist_open_dir(request: Request, body: PlaylistOpenDirRequest) -> JSONResponse:
        _require_local(request)
        try:
            target = validate_local_dir(body.path)
            target.mkdir(parents=True, exist_ok=True)
            if os.name == "nt":
                os.startfile(str(target))
            return JSONResponse({"ok": True, "path": str(target)})
        except Exception as exc:
            return JSONResponse({"ok": False, "error": str(exc)}, status_code=400)

    @app.post("/api/playlist/phone-preview")
    async def api_playlist_phone_preview(request: Request, body: PlaylistPhoneRequest) -> JSONResponse:
        _require_local(request)
        profile = rt.playlist.store.get(body.id)
        if not profile:
            return JSONResponse({"ok": False, "error": "Playlist not found."}, status_code=404)
        try:
            local_dir = validate_local_dir(profile["local_dir"])
            phone_dir = normalize_phone_dir(profile["phone_dir"])
        except ValueError as exc:
            return JSONResponse({"ok": False, "error": str(exc)}, status_code=400)
        status_code, res = await _request_phone_fs_list(phone_dir)
        if status_code != 200 or not res.get("ok"):
            err_msg = str(res.get("error") or "Could not list phone folder.")
            if "not found" in err_msg.lower():
                err_msg = f"Phone folder does not exist yet: {phone_dir}. Create it on the phone (or pick an existing folder like /storage/emulated/0/Music)."
            return JSONResponse(
                {
                    "ok": False,
                    "needs_permission": bool(res.get("needs_permission")),
                    "error": err_msg,
                },
                status_code=status_code if status_code != 200 else 400,
            )
        m3u_name = ""
        if profile.get("write_m3u8"):
            summary = profile.get("last_summary") or {}
            title = str(summary.get("title") or profile.get("name") or "playlist")
            m3u_name = sanitize_playlist_m3u_name(title)
        plan = await asyncio.to_thread(
            compute_phone_sync_plan,
            local_dir,
            res.get("entries") or [],
            body.skip_renamed_matches,
            m3u_name,
        )
        plan["phone_dir"] = phone_dir
        plan["profile_id"] = body.id
        match_sub = str(plan.get("matching_subfolder") or "")
        if match_sub:
            sub_path = f"{phone_dir.rstrip('/')}/{match_sub}"
            sub_code, sub_res = await _request_phone_fs_list(sub_path)
            if sub_code == 200 and sub_res.get("ok"):
                sub_count = sum(1 for e in (sub_res.get("entries") or []) if isinstance(e, dict) and not e.get("is_dir"))
                if sub_count > 0:
                    plan["subfolder_hint"] = f"{sub_path} ({sub_count} files)"
        rt.playlist.set_last_phone_plan(plan)
        return JSONResponse({"ok": True, "plan": plan})

    @app.post("/api/playlist/phone-push")
    async def api_playlist_phone_push(request: Request, body: PlaylistPhoneRequest) -> JSONResponse:
        _require_local(request)
        if rt.active_control_ws is None:
            return JSONResponse({"ok": False, "error": "Phone is not connected."}, status_code=409)
        profile = rt.playlist.store.get(body.id)
        if not profile:
            return JSONResponse({"ok": False, "error": "Playlist not found."}, status_code=404)
        try:
            local_dir = validate_local_dir(profile["local_dir"])
            phone_dir = normalize_phone_dir(profile["phone_dir"])
        except ValueError as exc:
            return JSONResponse({"ok": False, "error": str(exc)}, status_code=400)

        status_code, res = await _request_phone_fs_list(phone_dir)
        if status_code != 200 or not res.get("ok"):
            err_msg = str(res.get("error") or "Could not list phone folder.")
            if "not found" in err_msg.lower():
                err_msg = f"Phone folder does not exist yet: {phone_dir}. Create it on the phone first."
            return JSONResponse(
                {
                    "ok": False,
                    "needs_permission": bool(res.get("needs_permission")),
                    "error": err_msg,
                },
                status_code=status_code if status_code != 200 else 400,
            )

        m3u_name = ""
        if profile.get("write_m3u8"):
            summary = profile.get("last_summary") or {}
            title = str(summary.get("title") or profile.get("name") or "playlist")
            m3u_name = sanitize_playlist_m3u_name(title)
        plan = await asyncio.to_thread(
            compute_phone_sync_plan,
            local_dir,
            res.get("entries") or [],
            body.skip_renamed_matches,
            m3u_name,
        )
        plan["phone_dir"] = phone_dir
        plan["profile_id"] = body.id
        match_sub = str(plan.get("matching_subfolder") or "")
        if match_sub:
            sub_path = f"{phone_dir.rstrip('/')}/{match_sub}"
            sub_code, sub_res = await _request_phone_fs_list(sub_path)
            if sub_code == 200 and sub_res.get("ok"):
                sub_count = sum(1 for e in (sub_res.get("entries") or []) if isinstance(e, dict) and not e.get("is_dir"))
                if sub_count > 0:
                    plan["subfolder_hint"] = f"{sub_path} ({sub_count} files)"
                    rt.playlist.set_last_phone_plan(plan)
                    return JSONResponse(
                        {
                            "ok": False,
                            "error": f"Stopped to prevent duplicates: found {sub_count} files inside {sub_path}. Change Phone Folder to {sub_path} in Settings.",
                            "plan": plan,
                        },
                        status_code=409,
                    )
        rt.playlist.set_last_phone_plan(plan)

        queue_items: list[dict[str, Any]] = list(plan["to_push"])
        if not queue_items:
            return JSONResponse({"ok": True, "started": False, "message": "Phone folder is already up to date.", "plan": plan})

        if not rt.playlist.begin_external_job("phone_push", body.id, len(queue_items), f"Pushing {len(queue_items)} files to phone..."):
            return JSONResponse({"ok": False, "error": "Another music sync task is already running."}, status_code=409)

        async def _push_worker() -> None:
            sent_ok = 0
            try:
                rt.playlist.log_external(f"Pushing {len(queue_items)} file(s) to {phone_dir}")
                for idx, item in enumerate(queue_items, start=1):
                    if rt.playlist.cancel_requested():
                        rt.playlist.update_external_job(state="cancelled", current_item="", message="Phone transfer cancelled.")
                        return
                    fpath = Path(str(item["path"]))
                    fname = str(item["name"])
                    fsize = int(item["size"])
                    rt.playlist.update_external_job(
                        current_item=fname,
                        done_count=idx - 1,
                        percent=((idx - 1) / len(queue_items)) * 100.0,
                        message=f"Sending ({idx}/{len(queue_items)}): {fname}",
                    )
                    if not fpath.is_file():
                        rt.playlist.add_external_error(f"Missing local file: {fname}")
                        continue
                    code, push_res = await _relay_push_path(fpath, phone_dir, fname, fsize, delete_after=False)
                    if code == 200 and push_res.get("ok"):
                        sent_ok += 1
                    else:
                        err = str(push_res.get("error") or f"HTTP {code}")
                        rt.playlist.add_external_error(f"{fname}: {err}")
                        if push_res.get("needs_permission") or code == 409:
                            rt.playlist.update_external_job(state="error", current_item="", message=err)
                            return
                    rt.playlist.update_external_job(
                        done_count=idx,
                        percent=(idx / len(queue_items)) * 100.0,
                    )
                msg = f"Phone sync complete: sent {sent_ok}/{len(queue_items)} file(s) to {phone_dir}."
                rt.playlist.log_external(msg)
                rt.playlist.update_external_job(state="done", percent=100.0, current_item="", message=msg)
            except Exception as exc:
                rt.playlist.add_external_error(str(exc))
                rt.playlist.update_external_job(state="error", current_item="", message=f"Phone sync failed: {exc}")

        rt.playlist_phone_task = asyncio.create_task(_push_worker())
        return JSONResponse({"ok": True, "started": True, "message": f"Sending {len(queue_items)} file(s) to phone.", "plan": plan})

    @app.post("/api/phone-files/open-downloads")
    async def api_phone_files_open_downloads(request: Request) -> JSONResponse:
        _require_local(request)
        dl_dir = await asyncio.to_thread(file_engine.default_upload_dir)
        if os.name == "nt":
            os.startfile(str(dl_dir))
        return JSONResponse({"ok": True, "path": str(dl_dir)})

    @app.post("/api/phone-files/open-local")
    async def api_phone_files_open_local(request: Request, body: LocalFileOpenRequest) -> JSONResponse:
        _require_local(request)
        try:
            target = await asyncio.to_thread(file_engine.resolve_safe_file, body.path)
            allowed_root = file_engine.default_upload_dir().resolve()
            if not target.is_relative_to(allowed_root):
                raise HTTPException(status_code=403, detail="Only VeloDeck downloads can be opened")
            if os.name == "nt":
                os.startfile(str(target))
            return JSONResponse({"ok": True})
        except HTTPException:
            raise
        except Exception as exc:
            raise HTTPException(status_code=400, detail=str(exc))

    @app.post("/api/phone-files/relay-upload")
    async def api_phone_files_relay_upload(
        request: Request,
        transfer_id: str = Query(...),
        name: str = Query(default="file.bin"),
        token: str = Query(default=""),
    ) -> JSONResponse:
        _require_token(request, token)
        entry = rt.phone_pull_transfers.get(transfer_id)
        if entry is None:
            raise HTTPException(status_code=404, detail="Invalid transfer_id")

        dest = await asyncio.to_thread(file_engine.resolve_upload_dest, None, name)
        tmp = dest.with_suffix(dest.suffix + ".part")
        written = 0
        try:
            total_hdr = int(request.headers.get("content-length") or 0)
        except ValueError:
            total_hdr = 0
        rt.phone_transfer_status = {
            "active": True,
            "direction": "pull",
            "name": dest.name,
            "bytes_done": 0,
            "total_bytes": total_hdr,
        }
        try:
            with open(tmp, "wb") as fp:
                async for chunk in request.stream():
                    if chunk:
                        fp.write(chunk)
                        written += len(chunk)
                        rt.phone_transfer_status["bytes_done"] = written
            tmp.replace(dest)
            result = {"ok": True, "path": str(dest), "name": dest.name, "size": written}
            fut = entry.get("future")
            if isinstance(fut, asyncio.Future) and not fut.done():
                fut.set_result(result)
            return JSONResponse(result)
        except Exception as exc:
            tmp.unlink(missing_ok=True)
            fut = entry.get("future")
            if isinstance(fut, asyncio.Future) and not fut.done():
                fut.set_result({"ok": False, "error": str(exc)})
            raise HTTPException(status_code=500, detail=str(exc))
        finally:
            _reset_phone_transfer_status()

    @app.get("/api/phone-files/relay-download")
    async def api_phone_files_relay_download(
        request: Request,
        transfer_id: str = Query(...),
        token: str = Query(default=""),
    ) -> FileResponse:
        _require_token(request, token)
        entry = rt.phone_push_transfers.get(transfer_id)
        if entry is None:
            raise HTTPException(status_code=404, detail="Invalid transfer_id")
        temp_path = Path(entry["temp_path"])
        if not temp_path.is_file():
            raise HTTPException(status_code=404, detail="File not found")
        return FileResponse(str(temp_path), filename=str(entry["name"]))

    @app.websocket("/ws/control")
    async def ws_control(websocket: WebSocket) -> None:
        await websocket.accept()
        origin = websocket.headers.get("origin", "")
        if origin and not _is_allowed_origin(origin):
            await websocket.close(code=4403, reason="Forbidden origin")
            return
        client_ip = websocket.client.host if websocket.client else ""
        if rt.state.is_auth_locked(client_ip):
            await websocket.close(code=4429, reason="Too many failed PIN attempts")
            return

        authenticated = False
        telemetry_task: asyncio.Task[None] | None = None
        touchpad_cursor_task: asyncio.Task[None] | None = None
        try:
            raw_auth = await asyncio.wait_for(websocket.receive_text(), timeout=5.0)
            auth_msg = json.loads(raw_auth)
            if not isinstance(auth_msg, dict) or auth_msg.get("type") != "auth":
                await websocket.close(code=4401, reason="Invalid auth frame")
                return

            device = str(auth_msg.get("device", "Android"))[:48]
            transport = str(auth_msg.get("transport", "wifi"))[:16]
            raw_device_key = str(auth_msg.get("device_key", "")).strip()
            raw_pin = str(auth_msg.get("pin", "")).strip()

            paired_info = rt.paired_devices.verify_device(raw_device_key, device) if raw_device_key else None
            pin_ok = rt.state.verify_pin(raw_pin) if paired_info is None else False

            if paired_info is None and not pin_ok:
                locked = rt.state.record_auth_failure(client_ip)
                await websocket.close(
                    code=4429 if locked else 4401,
                    reason="Too many failed PIN attempts" if locked else "Invalid PIN",
                )
                return

            rt.state.clear_auth_failures(client_ip)
            paired_id = str(paired_info["id"]) if paired_info else ""
            issued_device_key = ""
            if paired_info is None and bool(auth_msg.get("remember", True)):
                paired_id, issued_device_key = rt.paired_devices.issue_device(device)

            prev = rt.active_control_ws
            if prev is not None and prev is not websocket:
                try:
                    await prev.close(code=4409, reason="Replaced by new connection")
                except Exception:
                    pass

            rt.active_control_ws = websocket
            authenticated = True
            rt.clear_udp_peer()
            rt.input.reset_stream_state()
            rt.state.set_connected(device, transport, client_ip=client_ip, device_id=paired_id)
            auth_ok_payload: dict[str, Any] = {
                "type": "auth_ok",
                "token": rt.state.token,
                "pc_name": rt.state.pc_name,
                "udp_port": rt.state.udp_port,
                "udp_key": rt.state.udp_key.hex(),
                "mouse_state": True,
                "monitors": rt.screen.get_monitors(),
                "custom_race_presets": rt.custom_presets.list_presets(),
                "virtual_pad_suspended": rt.gamepad.is_suspended(),
                "shutdown": get_shutdown_timer_status(),
                "uac_helper_ready": bool(uac_helper.get_uac_service_status().get("ready")),
            }
            if issued_device_key:
                auth_ok_payload["device_key"] = issued_device_key
                auth_ok_payload["device_id"] = paired_id
            elif paired_id:
                auth_ok_payload["device_id"] = paired_id
            await websocket.send_text(json.dumps(auth_ok_payload))

            async def _telemetry_forwarder() -> None:
                last_uipi: bool | None = None
                last_secure_sig: tuple[bool, bool] | None = None
                last_uipi_check = 0.0
                while rt.active_control_ws is websocket:
                    mode = rt.state.active_mode
                    if mode in ("screen", "touchpad"):
                        now = time.monotonic()
                        scr_stats = rt.screen.get_stats()
                        sec = bool(scr_stats.get("secure_desktop"))
                        uac_live = bool(sec and scr_stats.get("capture_backend") == "uac_live")
                        sec_sig = (sec, uac_live)
                        if sec_sig != last_secure_sig:
                            last_secure_sig = sec_sig
                            await websocket.send_text(
                                json.dumps(
                                    {
                                        "type": "input_notice",
                                        "code": "secure_desktop",
                                        "active": sec,
                                        "uac_live": uac_live,
                                    }
                                )
                            )
                        if now - last_uipi_check >= 0.45:
                            last_uipi_check = now
                            blocked = await asyncio.to_thread(rt.input.check_uipi_blocked)
                            if blocked != last_uipi:
                                last_uipi = blocked
                                await websocket.send_text(
                                    json.dumps(
                                        {
                                            "type": "input_notice",
                                            "code": "uipi_blocked",
                                            "blocked": blocked,
                                        }
                                    )
                                )
                    else:
                        if last_uipi:
                            last_uipi = False
                            await websocket.send_text(
                                json.dumps({"type": "input_notice", "code": "uipi_blocked", "blocked": False})
                            )
                        if last_secure_sig and last_secure_sig[0]:
                            last_secure_sig = (False, False)
                            await websocket.send_text(
                                json.dumps({"type": "input_notice", "code": "secure_desktop", "active": False, "uac_live": False})
                            )

                    if mode in ("race", "custom_pad"):
                        latest = rt.telemetry.get_latest()
                        if latest is not None and latest.get("is_race_on"):
                            await websocket.send_text(json.dumps({"type": "telemetry", **latest}))
                            await asyncio.sleep(0.05)
                            continue
                    await asyncio.sleep(0.25)

            async def _touchpad_cursor_forwarder() -> None:
                last_packet = b""
                settled_sent = True
                rect: tuple[int, int, int, int] | None = None
                rect_monitor = -1
                rect_at = 0.0
                while rt.active_control_ws is websocket:
                    if rt.state.active_mode == "touchpad" and rt.has_udp_peer():
                        now = time.monotonic()
                        mon = rt.state.cursor_monitor
                        if rect is None or rect_monitor != mon or now - rect_at >= 1.0:
                            rect_monitor = mon
                            rect = await asyncio.to_thread(rt.screen.get_monitor_rect, mon)
                            rect_at = now
                        nx, ny, visible = rt.input.get_cursor_state(rect)
                        packet = pack_cursor_packet(nx, ny, visible)
                        if packet != last_packet:
                            if rt.send_udp_cursor(packet):
                                last_packet = packet
                                settled_sent = False
                        elif not settled_sent and last_packet:
                            rt.send_udp_cursor(last_packet)
                            settled_sent = True
                        await asyncio.sleep(0.016)
                    else:
                        last_packet = b""
                        settled_sent = True
                        await asyncio.sleep(0.15)

            telemetry_task = asyncio.create_task(_telemetry_forwarder())
            touchpad_cursor_task = asyncio.create_task(_touchpad_cursor_forwarder())

            while True:
                msg = await websocket.receive()
                if msg.get("type") == "websocket.disconnect":
                    break

                raw_bytes = msg.get("bytes")
                if raw_bytes is not None:
                    try:
                        _dispatch_binary_control(rt, raw_bytes, allow_udp_ping=False)
                    except ValueError:
                        pass
                    continue

                raw_text = msg.get("text")
                if raw_text is None:
                    continue
                data = json.loads(raw_text)
                if not isinstance(data, dict):
                    continue
                mtype = data.get("type")
                rt.state.last_packet_ts = time.monotonic()

                if mtype == "ping":
                    client_ping = data.get("rtt_ms")
                    if isinstance(client_ping, (int, float)) and 0 <= client_ping <= 9999:
                        rt.state.ping_ms = int(client_ping)
                    await websocket.send_text(
                        json.dumps({"type": "pong", "ts": data.get("ts", 0)})
                    )
                elif mtype == "mode":
                    mode = str(data.get("mode", "home"))
                    if mode in VALID_MODES:
                        if mode not in ("race", "gamepad", "custom_pad"):
                            rt.gamepad.reset_neutral()
                        elif mode == "custom_pad":
                            rt.gamepad.reset_neutral()
                        elif mode == "race":
                            rt.gamepad.reset_neutral()
                            rt.gamepad.prepare_race_mode()
                        if mode not in ("touchpad", "screen"):
                            rt.input.release_all_modifiers()
                            rt.input.release_held_keys()
                        if mode != "camera" and rt.camera.get_stats()["active"]:
                            await asyncio.to_thread(rt.camera.stop)
                        if mode != "screen":
                            await _close_ws_safe(rt.active_screen_audio_ws, code=1000, reason="Mode changed")
                        if mode != "pc_media":
                            await _close_ws_safe(rt.active_pc_cam_ws, code=1000, reason="Mode changed")
                            await _close_ws_safe(rt.active_pc_audio_ws, code=1000, reason="Mode changed")
                            await _close_ws_safe(rt.active_phone_mic_ws, code=1000, reason="Mode changed")
                        rt.state.active_mode = mode
                elif mtype == "race":
                    rt.gamepad.update_race(parse_race_json(data))
                elif mtype == "gamepad":
                    rt.gamepad.update_gamepad(parse_gamepad_json(data))
                elif mtype == "mouse_move":
                    dx_m = float(data.get("dx", 0.0))
                    dy_m = float(data.get("dy", 0.0))
                    if rt.screen.is_secure_desktop() and is_process_elevated():
                        rt.enqueue_uac_action({"cmd": "mouse_move", "dx": dx_m * rt.state.mouse_sensitivity, "dy": dy_m * rt.state.mouse_sensitivity})
                    else:
                        rt.input.move_mouse(
                            dx_m,
                            dy_m,
                            rt.state.mouse_sensitivity,
                            rt.state.mouse_acceleration,
                            rt.state.mouse_precision,
                        )
                elif mtype == "mouse_abs":
                    mon_idx = int(data.get("monitor", 1))
                    action = str(data.get("action", "move"))
                    nx_m = float(data.get("nx", 0.5))
                    ny_m = float(data.get("ny", 0.5))
                    if rt.screen.is_secure_desktop() and is_process_elevated():
                        rt.enqueue_uac_action({"cmd": "mouse_abs", "nx": nx_m, "ny": ny_m, "action": action, "monitor": mon_idx})
                    else:
                        mon_rect = rt.screen.get_monitor_rect(mon_idx)
                        if action in ("click", "right_click"):
                            await asyncio.to_thread(
                                rt.input.move_mouse_abs,
                                nx_m,
                                ny_m,
                                action,
                                mon_rect,
                            )
                        else:
                            rt.input.move_mouse_abs(
                                nx_m,
                                ny_m,
                                action,
                                mon_rect,
                            )
                elif mtype == "mouse_click":
                    btn = str(data.get("button", "left"))
                    action = str(data.get("action", "click"))
                    if rt.screen.is_secure_desktop() and is_process_elevated():
                        rt.enqueue_uac_action({"cmd": "mouse_click", "button": btn, "action": action})
                    elif action == "click":
                        await asyncio.to_thread(rt.input.mouse_click, btn, action)
                    else:
                        rt.input.mouse_click(btn, action)
                elif mtype == "mouse_scroll":
                    rt.input.scroll_mouse(
                        float(data.get("dx", 0.0)),
                        float(data.get("dy", 0.0)),
                        rt.state.scroll_sensitivity,
                        rt.state.natural_scroll,
                    )
                elif mtype == "input_settings":
                    if "mouse_sensitivity" in data:
                        rt.state.mouse_sensitivity = clamp_float(float(data["mouse_sensitivity"]), 0.2, 5.0)
                    if "scroll_sensitivity" in data:
                        rt.state.scroll_sensitivity = clamp_float(float(data["scroll_sensitivity"]), 0.2, 4.0)
                    if "acceleration" in data:
                        rt.state.mouse_acceleration = bool(data["acceleration"])
                    if "natural_scroll" in data:
                        rt.state.natural_scroll = bool(data["natural_scroll"])
                    if "precision" in data:
                        rt.state.mouse_precision = bool(data["precision"])
                    if "cursor_monitor" in data:
                        rt.state.cursor_monitor = max(1, int(data["cursor_monitor"]))
                elif mtype == "race_settings":
                    rt.state.update_race_settings(data)
                elif mtype == "custom_race_presets":
                    if data.get("mode") == "merge":
                        merged, differs = rt.custom_presets.merge_presets(data.get("presets"))
                        if differs:
                            await websocket.send_text(
                                json.dumps({"type": "custom_race_presets", "presets": merged})
                            )
                    else:
                        rt.custom_presets.replace_all(data.get("presets"))
                elif mtype == "key_text":
                    txt = str(data.get("text", ""))
                    if rt.screen.is_secure_desktop() and is_process_elevated():
                        rt.enqueue_uac_action({"cmd": "key_text", "text": txt[:128]})
                    else:
                        rt.input.type_text(txt)
                elif mtype == "key_action":
                    k_name = str(data.get("key", ""))
                    k_act = str(data.get("action", "tap"))
                    if rt.screen.is_secure_desktop() and is_process_elevated():
                        rt.enqueue_uac_action({"cmd": "key_action", "key": k_name, "action": k_act})
                    else:
                        rt.input.key_action(k_name, k_act)
                elif mtype == "key_combo":
                    rt.input.trigger_combo(str(data.get("combo", "")))
                elif mtype == "key_hold":
                    rt.input.key_combo_action(str(data.get("keys", "")), str(data.get("action", "tap")))
                elif mtype == "system_action":
                    await asyncio.to_thread(trigger_system_action, str(data.get("action", "")))
                elif mtype == "telemetry_config":
                    rt.telemetry.set_config(bool(data.get("enabled", False)), int(data.get("port", 5300)))
                elif mtype == "clipboard_set":
                    ok = await asyncio.to_thread(set_clipboard_text, str(data.get("text", "")))
                    await websocket.send_text(
                        json.dumps({
                            "type": "action_feedback",
                            "ok": ok,
                            "message": "Clipboard sent to PC" if ok else "Could not write to PC clipboard",
                        })
                    )
                elif mtype == "clipboard_get":
                    clip_text = await asyncio.to_thread(get_clipboard_text)
                    await websocket.send_text(json.dumps({"type": "clipboard_text", "text": clip_text}))
                elif mtype == "cursor_req":
                    monitor_idx = int(data.get("monitor", 1))
                    mon_rect = await asyncio.to_thread(rt.screen.get_monitor_rect, monitor_idx)
                    nx, ny = await asyncio.to_thread(rt.input.get_cursor_normalized, mon_rect)
                    await websocket.send_text(
                        json.dumps(
                            {
                                "type": "cursor_pos",
                                "nx": round(float(nx), 5),
                                "ny": round(float(ny), 5),
                                "monitor": monitor_idx,
                            }
                        )
                    )
                elif mtype == "virtual_disconnect":
                    state = await asyncio.to_thread(rt.gamepad.disconnect_virtual)
                    await websocket.send_text(
                        json.dumps(
                            {
                                "type": "virtual_state",
                                "gamepad": state,
                                "message": "Virtual controller disconnected",
                            }
                        )
                    )
                elif mtype == "virtual_connect":
                    state = await asyncio.to_thread(rt.gamepad.connect_virtual)
                    await websocket.send_text(
                        json.dumps(
                            {
                                "type": "virtual_state",
                                "gamepad": state,
                                "message": "Virtual controller connected",
                            }
                        )
                    )
                elif mtype == "sys_stats_req":
                    snap = await asyncio.to_thread(get_system_snapshot)
                    await websocket.send_text(json.dumps({"type": "sys_stats", "data": snap}))
                elif mtype == "audio_mixer_req":
                    audio_state = await asyncio.to_thread(rt.audio_mixer.get_state)
                    await websocket.send_text(json.dumps({"type": "audio_mixer", "data": audio_state}))
                elif mtype == "audio_set_master":
                    vol_raw = data.get("volume")
                    mute_raw = data.get("muted")
                    audio_state = await asyncio.to_thread(
                        rt.audio_mixer.set_master,
                        float(vol_raw) if vol_raw is not None else None,
                        bool(mute_raw) if mute_raw is not None else None,
                    )
                    await websocket.send_text(json.dumps({"type": "audio_mixer", "data": audio_state}))
                elif mtype == "audio_set_app":
                    vol_raw = data.get("volume")
                    mute_raw = data.get("muted")
                    audio_state = await asyncio.to_thread(
                        rt.audio_mixer.set_app,
                        str(data.get("id", "")),
                        float(vol_raw) if vol_raw is not None else None,
                        bool(mute_raw) if mute_raw is not None else None,
                    )
                    await websocket.send_text(json.dumps({"type": "audio_mixer", "data": audio_state}))
                elif mtype == "shutdown_timer":
                    ok, msg = await asyncio.to_thread(schedule_shutdown_timer, int(data.get("minutes", 0)))
                    await websocket.send_text(json.dumps({"type": "shutdown_status", **get_shutdown_timer_status()}))
                    await websocket.send_text(json.dumps({"type": "action_feedback", "ok": ok, "message": msg}))
                elif mtype == "shutdown_status_req":
                    await websocket.send_text(json.dumps({"type": "shutdown_status", **get_shutdown_timer_status()}))
                elif mtype == "camera_config":
                    active = bool(data.get("active", False))
                    if active:
                        rt.camera.start(
                            width=int(data.get("width", 1280)),
                            height=int(data.get("height", 720)),
                            fps=int(data.get("fps", 30)),
                        )
                    else:
                        await asyncio.to_thread(rt.camera.stop)
                elif mtype == "phone_fs_res":
                    req_id = str(data.get("req_id", ""))
                    fut = rt.phone_fs_futures.get(req_id)
                    if fut is None and req_id in rt.phone_pull_transfers:
                        cand = rt.phone_pull_transfers[req_id].get("future")
                        if isinstance(cand, asyncio.Future):
                            fut = cand
                    if fut is None and req_id in rt.phone_push_transfers:
                        cand = rt.phone_push_transfers[req_id].get("future")
                        if isinstance(cand, asyncio.Future):
                            fut = cand
                    if fut is not None and not fut.done():
                        fut.set_result(data)
        except (asyncio.TimeoutError, json.JSONDecodeError, ValueError):
            try:
                await websocket.close(code=4401)
            except Exception:
                pass
        except WebSocketDisconnect:
            pass
        finally:
            if telemetry_task is not None:
                telemetry_task.cancel()
            if touchpad_cursor_task is not None:
                touchpad_cursor_task.cancel()
            if authenticated and rt.active_control_ws is websocket:
                rt.active_control_ws = None
                rt.clear_udp_peer()
                rt.input.reset_stream_state()
                rt.cancel_phone_fs_pending("Phone connection lost.")
                rt.gamepad.reset_neutral()
                rt.input.release_held_mouse_buttons()
                rt.input.release_all_modifiers()
                rt.input.release_held_keys()
                await asyncio.to_thread(rt.camera.stop)
                await _close_ws_safe(rt.active_screen_audio_ws, code=1000, reason="Control disconnected")
                await _close_ws_safe(rt.active_pc_cam_ws, code=1000, reason="Control disconnected")
                await _close_ws_safe(rt.active_pc_audio_ws, code=1000, reason="Control disconnected")
                await _close_ws_safe(rt.active_phone_mic_ws, code=1000, reason="Control disconnected")
                rt.pc_media.stop_all()
                rt.state.set_disconnected()

    @app.websocket("/ws/camera")
    async def ws_camera(websocket: WebSocket, token: str = Query(default="")) -> None:
        if not rt.state.verify_token(token):
            await websocket.close(code=4401, reason="Invalid session token")
            return
        await websocket.accept()
        prev_cam = rt.active_camera_ws
        rt.active_camera_ws = websocket
        if prev_cam is not None and prev_cam is not websocket:
            try:
                await prev_cam.close(code=4409, reason="Replaced by new camera stream")
            except Exception:
                pass
        try:
            while True:
                msg = await websocket.receive()
                if msg.get("type") == "websocket.disconnect":
                    break
                frame_bytes = msg.get("bytes")
                if frame_bytes:
                    rt.camera.push_jpeg(frame_bytes)
        except WebSocketDisconnect:
            pass
        finally:
            if rt.active_camera_ws is websocket:
                rt.active_camera_ws = None
                await asyncio.to_thread(rt.camera.stop)

    @app.websocket("/ws/pc-camera")
    async def ws_pc_camera(websocket: WebSocket, token: str = Query(default="")) -> None:
        if not rt.state.verify_token(token):
            await websocket.close(code=4401, reason="Invalid session token")
            return
        if not rt.pc_media.is_allowed():
            await websocket.close(code=4403, reason="PC camera/mic access is disabled on PC")
            return
        await websocket.accept()
        prev = rt.active_pc_cam_ws
        rt.active_pc_cam_ws = websocket
        if prev is not None and prev is not websocket:
            await _close_ws_safe(prev, code=4409, reason="Replaced by new PC camera stream")

        cfg = {"camera_index": 0, "width": 640, "height": 480, "fps": 24, "quality": 72}
        stop_event = asyncio.Event()
        thread_stop = threading.Event()
        loop = asyncio.get_running_loop()
        frame_queue: asyncio.Queue[bytes] = asyncio.Queue(maxsize=1)

        def _offer(frame: bytes) -> None:
            if frame_queue.full():
                try:
                    frame_queue.get_nowait()
                except asyncio.QueueEmpty:
                    pass
            try:
                frame_queue.put_nowait(frame)
            except asyncio.QueueFull:
                pass

        async def _recv_cfg() -> None:
            try:
                while not stop_event.is_set():
                    raw = await websocket.receive_text()
                    data = json.loads(raw)
                    if isinstance(data, dict):
                        for k in ("camera_index", "width", "height", "fps", "quality"):
                            if k in data:
                                cfg[k] = int(data[k])
            except Exception:
                stop_event.set()
                thread_stop.set()

        recv_task = asyncio.create_task(_recv_cfg())
        cap_thread = threading.Thread(
            target=rt.pc_media.capture_camera_loop,
            args=(thread_stop, cfg, lambda b: loop.call_soon_threadsafe(_offer, b)),
            name="VeloDeckPcCam",
            daemon=True,
        )
        cap_thread.start()
        try:
            while not stop_event.is_set():
                if not rt.pc_media.is_allowed():
                    await websocket.close(code=4403, reason="Access revoked on PC")
                    break
                try:
                    pkt = await asyncio.wait_for(frame_queue.get(), timeout=0.4)
                except asyncio.TimeoutError:
                    if not cap_thread.is_alive():
                        break
                    continue
                await asyncio.wait_for(websocket.send_bytes(pkt), timeout=2.0)
        except (WebSocketDisconnect, Exception):
            pass
        finally:
            stop_event.set()
            thread_stop.set()
            recv_task.cancel()
            cap_thread.join(timeout=1.5)
            if rt.active_pc_cam_ws is websocket:
                rt.active_pc_cam_ws = None
                rt.pc_media.set_camera_state(False)

    @app.websocket("/ws/pc-audio")
    async def ws_pc_audio(websocket: WebSocket, token: str = Query(default="")) -> None:
        if not rt.state.verify_token(token):
            await websocket.close(code=4401, reason="Invalid session token")
            return
        if not rt.pc_media.is_allowed():
            await websocket.close(code=4403, reason="PC camera/mic access is disabled on PC")
            return
        await websocket.accept()
        prev = rt.active_pc_audio_ws
        rt.active_pc_audio_ws = websocket
        if prev is not None and prev is not websocket:
            await _close_ws_safe(prev, code=4409, reason="Replaced by new PC audio stream")

        loop = asyncio.get_running_loop()
        stop_event = asyncio.Event()
        audio_queue: asyncio.Queue[bytes] = asyncio.Queue(maxsize=12)
        mic_stream: WinmmMicStream | None = None
        sample_rate = 24000
        mic_index = 0

        def _enqueue_audio(pcm: bytes, level: float) -> None:
            rt.pc_media.set_mic_state(True, index=mic_index, level=level)
            pkt = pack_pc_audio_chunk(pcm, sample_rate_hz=sample_rate, peak_0_1=level)
            if audio_queue.full():
                try:
                    audio_queue.get_nowait()
                except asyncio.QueueEmpty:
                    pass
            try:
                audio_queue.put_nowait(pkt)
            except asyncio.QueueFull:
                pass

        def _start_mic(idx: int, rate: int) -> None:
            nonlocal mic_stream, mic_index, sample_rate
            if mic_stream is not None:
                mic_stream.stop()
            mic_index = idx
            sample_rate = rate
            mic_stream = WinmmMicStream(device_index=idx, sample_rate=rate, chunk_ms=20, on_chunk=lambda p, lvl: loop.call_soon_threadsafe(_enqueue_audio, p, lvl))
            mic_stream.start()
            rt.pc_media.set_mic_state(True, index=idx, level=0.0, error=mic_stream.error)

        async def _recv_cfg() -> None:
            try:
                while not stop_event.is_set():
                    raw = await websocket.receive_text()
                    data = json.loads(raw)
                    if isinstance(data, dict):
                        idx = max(0, int(data.get("mic_index", mic_index)))
                        rate = max(8000, min(48000, int(data.get("sample_rate", sample_rate))))
                        _start_mic(idx, rate)
            except Exception:
                stop_event.set()

        _start_mic(0, 24000)
        recv_task = asyncio.create_task(_recv_cfg())
        try:
            while not stop_event.is_set():
                if not rt.pc_media.is_allowed():
                    await websocket.close(code=4403, reason="Access revoked on PC")
                    break
                try:
                    pkt = await asyncio.wait_for(audio_queue.get(), timeout=0.4)
                except asyncio.TimeoutError:
                    if mic_stream and mic_stream.error:
                        rt.pc_media.set_mic_state(False, index=mic_index, error=mic_stream.error)
                        break
                    continue
                await asyncio.wait_for(websocket.send_bytes(pkt), timeout=2.0)
        except (WebSocketDisconnect, Exception):
            pass
        finally:
            stop_event.set()
            recv_task.cancel()
            if mic_stream is not None:
                await asyncio.to_thread(mic_stream.stop)
            if rt.active_pc_audio_ws is websocket:
                rt.active_pc_audio_ws = None
                rt.pc_media.set_mic_state(False, index=mic_index, level=0.0)

    @app.websocket("/ws/phone-mic")
    async def ws_phone_mic(websocket: WebSocket, token: str = Query(default="")) -> None:
        if not rt.state.verify_token(token):
            await websocket.close(code=4401, reason="Invalid session token")
            return
        await websocket.accept()
        prev = rt.active_phone_mic_ws
        rt.active_phone_mic_ws = websocket
        if prev is not None and prev is not websocket:
            await _close_ws_safe(prev, code=4409, reason="Replaced by new phone mic stream")

        speaker = WinmmSpeakerStream(device_index=rt.pc_media.get_phone_mic_output(), sample_rate=24000)
        speaker.start()
        rt.pc_media.set_phone_mic_state(True, output_name=speaker.device_name, level=0.0, error=speaker.error)
        try:
            while True:
                msg = await websocket.receive()
                if msg.get("type") == "websocket.disconnect":
                    break
                pcm = msg.get("bytes")
                if pcm:
                    speaker.write(pcm)
                    rt.pc_media.set_phone_mic_state(
                        True,
                        output_name=speaker.device_name,
                        level=compute_pcm16_rms(pcm),
                        error=speaker.error,
                    )
        except (WebSocketDisconnect, Exception):
            pass
        finally:
            await asyncio.to_thread(speaker.stop)
            if rt.active_phone_mic_ws is websocket:
                rt.active_phone_mic_ws = None
                rt.pc_media.set_phone_mic_state(False, output_name="", level=0.0)

    @app.websocket("/ws/screen")
    async def ws_screen(websocket: WebSocket, token: str = Query(default="")) -> None:
        if not rt.state.verify_token(token):
            await websocket.close(code=4401, reason="Invalid session token")
            return
        await websocket.accept()
        prev_scr = rt.active_screen_ws
        rt.active_screen_ws = websocket
        if prev_scr is not None and prev_scr is not websocket:
            try:
                await prev_scr.close(code=4409, reason="Replaced by new screen stream")
            except Exception:
                pass

        cfg: dict[str, int | bool] = {
            "width": 1280,
            "height": 720,
            "quality": 72,
            "fps": 30,
            "monitor": 1,
            "draw_cursor": True,
        }
        stop_event = asyncio.Event()
        force_keyframe_event = threading.Event()
        client_supports_ack = False
        ack_credits = 2
        credits_event = asyncio.Event()
        credits_event.set()

        async def _recv_config() -> None:
            nonlocal client_supports_ack, ack_credits
            try:
                while not stop_event.is_set():
                    msg = await websocket.receive()
                    if msg.get("type") == "websocket.disconnect":
                        stop_event.set()
                        break
                    raw_bytes = msg.get("bytes")
                    if raw_bytes is not None:
                        if raw_bytes == b"\x06":
                            client_supports_ack = True
                            ack_credits = min(2, ack_credits + 1)
                            credits_event.set()
                        continue
                    raw_text = msg.get("text")
                    if raw_text is None:
                        continue
                    data = json.loads(raw_text)
                    if isinstance(data, dict):
                        if data.get("type") == "ack" or "ack" in data:
                            client_supports_ack = True
                            ack_credits = min(2, ack_credits + 1)
                            credits_event.set()
                            continue
                        changed = False
                        for k in ("width", "height", "quality", "fps", "monitor"):
                            if k in data:
                                cfg[k] = int(data[k])
                                changed = True
                        if "draw_cursor" in data:
                            cfg["draw_cursor"] = bool(data["draw_cursor"])
                            changed = True
                        if changed:
                            force_keyframe_event.set()
                            ack_credits = 2
                            credits_event.set()
            except Exception:
                stop_event.set()
                credits_event.set()

        recv_task = asyncio.create_task(_recv_config())
        loop = asyncio.get_running_loop()
        frame_queue: asyncio.Queue[bytes] = asyncio.Queue(maxsize=1)

        def _offer_frame(frame: bytes) -> None:
            if frame_queue.full():
                try:
                    frame_queue.get_nowait()
                except asyncio.QueueEmpty:
                    pass
            try:
                frame_queue.put_nowait(frame)
            except asyncio.QueueFull:
                pass

        def _capture_worker() -> None:
            win_start = time.monotonic()
            win_frames = 0
            try:
                rt.screen.set_active(True)
                uac_cb = rt.uac_client.capture_secure_frame if is_process_elevated() else None
                with rt.screen.open_session(use_dxcam=True, uac_capture_fn=uac_cb) as sess:
                    while not stop_event.is_set():
                        t0 = time.monotonic()
                        if force_keyframe_event.is_set():
                            force_keyframe_event.clear()
                            sess.force_keyframe()
                        jpeg = sess.capture_framed_jpeg(
                            int(cfg["width"]),
                            int(cfg["height"]),
                            int(cfg["quality"]),
                            int(cfg["monitor"]),
                            rt.input.get_cursor_normalized,
                            skip_unchanged=True,
                            draw_cursor=bool(cfg["draw_cursor"]),
                        )
                        if jpeg:
                            loop.call_soon_threadsafe(_offer_frame, jpeg)
                            win_frames += 1
                        now = time.monotonic()
                        if now - win_start >= 1.0:
                            rt.screen.record_fps(win_frames / (now - win_start))
                            win_frames = 0
                            win_start = now
                        interval = 1.0 / max(5, min(60, int(cfg["fps"])))
                        sleep_for = max(0.004, interval - (time.monotonic() - t0))
                        time.sleep(sleep_for)
            except Exception:
                pass

        send_lock = asyncio.Lock()

        async def _cursor_stream() -> None:
            # The cursor is streamed on its own ~120 Hz cadence, decoupled from JPEG FPS and
            # encode latency, and routed over UDP when available so JPEG frames never block it.
            last_packet = b""
            settled_sent = True
            rect: tuple[int, int, int, int] | None = None
            rect_monitor = -1
            rect_at = 0.0
            try:
                while not stop_event.is_set():
                    now = time.monotonic()
                    if rect is None or rect_monitor != cfg["monitor"] or now - rect_at >= 1.0:
                        rect_monitor = cfg["monitor"]
                        rect = await asyncio.to_thread(rt.screen.get_monitor_rect, rect_monitor)
                        rect_at = now
                    nx, ny, visible = rt.input.get_cursor_state(rect)
                    packet = pack_cursor_packet(nx, ny, visible)
                    if packet != last_packet:
                        if rt.send_udp_cursor(packet):
                            last_packet = packet
                            settled_sent = False
                        elif not send_lock.locked():
                            async with send_lock:
                                await asyncio.wait_for(websocket.send_bytes(packet), timeout=1.0)
                            last_packet = packet
                            settled_sent = True
                    elif not settled_sent and last_packet:
                        rt.send_udp_cursor(last_packet)
                        settled_sent = True
                    await asyncio.sleep(CURSOR_STREAM_INTERVAL_S)
            except Exception:
                stop_event.set()

        cap_thread = threading.Thread(target=_capture_worker, name="VeloDeckScreen", daemon=True)
        cap_thread.start()
        cursor_task = asyncio.create_task(_cursor_stream())
        try:
            while not stop_event.is_set():
                try:
                    jpeg = await asyncio.wait_for(frame_queue.get(), timeout=0.5)
                except asyncio.TimeoutError:
                    continue
                if client_supports_ack and ack_credits <= 0:
                    try:
                        await asyncio.wait_for(credits_event.wait(), timeout=0.35)
                    except asyncio.TimeoutError:
                        ack_credits = 1
                        credits_event.set()
                async with send_lock:
                    await asyncio.wait_for(websocket.send_bytes(jpeg), timeout=2.0)
                if client_supports_ack:
                    ack_credits = max(0, ack_credits - 1)
                    if ack_credits <= 0:
                        credits_event.clear()
        except (WebSocketDisconnect, Exception):
            pass
        finally:
            stop_event.set()
            recv_task.cancel()
            cursor_task.cancel()
            cap_thread.join(timeout=1.5)
            if rt.active_screen_ws is websocket:
                rt.active_screen_ws = None
                rt.screen.set_active(False)

    @app.websocket("/ws/screen-audio")
    async def ws_screen_audio(websocket: WebSocket, token: str = Query(default="")) -> None:
        if not rt.state.verify_token(token):
            await websocket.close(code=4401, reason="Invalid session token")
            return
        await websocket.accept()
        prev = rt.active_screen_audio_ws
        rt.active_screen_audio_ws = websocket
        if prev is not None and prev is not websocket:
            await _close_ws_safe(prev, code=4409, reason="Replaced by new screen audio stream")

        loop = asyncio.get_running_loop()
        stop_event = asyncio.Event()
        audio_queue: asyncio.Queue[bytes] = asyncio.Queue(maxsize=16)
        sample_rate = 24000

        def _enqueue_chunk(pcm: bytes, level: float) -> None:
            pkt = pack_pc_audio_chunk(pcm, sample_rate_hz=sample_rate, peak_0_1=level)
            if audio_queue.full():
                try:
                    audio_queue.get_nowait()
                except asyncio.QueueEmpty:
                    pass
            try:
                audio_queue.put_nowait(pkt)
            except asyncio.QueueFull:
                pass

        stream = SystemAudioLoopbackStream(
            target_rate=sample_rate,
            chunk_ms=20,
            on_chunk=lambda p, lvl: loop.call_soon_threadsafe(_enqueue_chunk, p, lvl),
        )
        stream.start()
        rt.screen_audio_active = True

        async def _recv_until_close() -> None:
            try:
                while not stop_event.is_set():
                    msg = await websocket.receive()
                    if msg.get("type") == "websocket.disconnect":
                        break
            except Exception:
                pass
            finally:
                stop_event.set()

        recv_task = asyncio.create_task(_recv_until_close())
        try:
            while not stop_event.is_set():
                try:
                    pkt = await asyncio.wait_for(audio_queue.get(), timeout=0.4)
                except asyncio.TimeoutError:
                    if stream.error and not stream.active:
                        break
                    continue
                await asyncio.wait_for(websocket.send_bytes(pkt), timeout=2.0)
        except (WebSocketDisconnect, Exception):
            pass
        finally:
            stop_event.set()
            recv_task.cancel()
            await asyncio.to_thread(stream.stop)
            if rt.active_screen_audio_ws is websocket:
                rt.active_screen_audio_ws = None
                rt.screen_audio_active = False

    @app.websocket("/ws/dashboard")
    async def ws_dashboard(websocket: WebSocket) -> None:
        ws_host = websocket.client.host if websocket.client else ""
        origin = websocket.headers.get("origin", "")
        if not _is_loopback_host(ws_host) or not _is_allowed_origin(origin):
            await websocket.close(code=4403, reason="Local access only")
            return
        await websocket.accept()
        rt.dashboard_clients.add(websocket)
        try:
            while True:
                await websocket.send_text(json.dumps(rt.build_status()))
                await asyncio.sleep(0.05)  # 20 Hz crisp UI telemetry
        except (WebSocketDisconnect, Exception):
            pass
        finally:
            rt.dashboard_clients.discard(websocket)

    return app
