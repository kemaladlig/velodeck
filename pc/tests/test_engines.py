"""Unit and integration tests for steering curve, ADB parser, and FastAPI WebSockets."""

from __future__ import annotations

import math
import struct

import pytest
from fastapi import WebSocketDisconnect
from fastapi.testclient import TestClient

from server import adb_bridge, custom_presets, gamepad_engine, paired_devices
from server.app import VeloDeckRuntime, create_app
from server.config import SessionState
from server.gamepad_engine import GamepadEngine, apply_steering_curve
from server.input_engine import (
    InputEngine,
    MOUSEEVENTF_LEFTUP,
    MOUSEEVENTF_MIDDLEUP,
    MOUSEEVENTF_RIGHTUP,
)
from server.protocol import PKT_RACE


@pytest.fixture(autouse=True)
def _isolate_paired_devices_store(tmp_path, monkeypatch) -> None:
    monkeypatch.setattr(paired_devices, "default_paired_devices_path", lambda: tmp_path / "paired_devices.json")
    monkeypatch.setattr(gamepad_engine, "default_settings_path", lambda: tmp_path / "settings.json")
    monkeypatch.setattr(custom_presets, "default_custom_presets_path", lambda: tmp_path / "custom_presets.json")


def test_steering_curve_deadzone_linearity_invert() -> None:
    assert apply_steering_curve(0.04, deadzone=0.05) == 0.0
    assert apply_steering_curve(-0.05, deadzone=0.05) == 0.0
    assert apply_steering_curve(1.0, deadzone=0.05, linearity=1.5) == 1.0
    assert apply_steering_curve(1.0, deadzone=0.05, linearity=1.5, invert=True) == -1.0
    mid = apply_steering_curve(0.5, deadzone=0.0, linearity=2.0)
    assert math.isclose(mid, 0.25, rel_tol=1e-6)


def test_parse_adb_devices() -> None:
    sample = (
        "List of devices attached\n"
        "abcd1234\tdevice product:merlin model:Redmi_Note_9 device:merlin transport_id:1\n"
        "efgh5678\tunauthorized transport_id:2\n"
    )
    devs = adb_bridge.parse_adb_devices(sample)
    assert len(devs) == 2
    assert devs[0].serial == "abcd1234"
    assert devs[0].state == "device"
    assert devs[0].model == "Redmi Note 9"
    assert devs[1].state == "unauthorized"


def test_ws_auth_rejects_bad_pin() -> None:
    rt = VeloDeckRuntime(SessionState(pin="123456", token="tok-abc"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    client = TestClient(app)

    with pytest.raises(Exception):
        with client.websocket_connect("/ws/control") as ws:
            ws.send_json({"type": "auth", "pin": "000000", "device": "Test"})
            ws.receive_json()


def test_ws_auth_ping_race_and_disconnect_resets(monkeypatch) -> None:
    stub = _StubGamepadEngine()
    rt = VeloDeckRuntime(SessionState(pin="654321", token="tok-xyz"))
    rt.gamepad = stub
    released_mouse: list[bool] = []
    monkeypatch.setattr(rt.input, "release_held_mouse_buttons", lambda: released_mouse.append(True))
    app = create_app(rt)
    client = TestClient(app)

    with client.websocket_connect("/ws/control") as ws:
        ws.send_json({"type": "auth", "pin": "654321", "device": "Redmi Note 9", "transport": "usb"})
        reply = ws.receive_json()
        assert reply["type"] == "auth_ok"
        assert reply["token"] == "tok-xyz"
        assert rt.state.connected is True
        assert rt.state.device_name == "Redmi Note 9"

        ws.send_json({"type": "ping", "ts": 12345, "rtt_ms": 4})
        pong = ws.receive_json()
        assert pong == {"type": "pong", "ts": 12345}
        assert rt.state.ping_ms == 4

        ws.send_json({"type": "mode", "mode": "race"})
        pkt = struct.pack("<BhHHH", PKT_RACE, 16384, 65535, 0, 0x1000)
        ws.send_bytes(pkt)

        ws.send_json({"type": "ping", "ts": 999})
        ws.receive_json()
        assert stub.last_race is not None
        assert stub.last_race.throttle == 1.0
        assert stub.last_race.buttons == 0x1000

    assert rt.state.connected is False
    assert stub.reset_count >= 1
    assert released_mouse == [True]


def test_release_held_mouse_buttons_releases_only_buttons_still_down(monkeypatch) -> None:
    import threading

    engine = InputEngine.__new__(InputEngine)
    engine._lock = threading.Lock()
    engine._held_mouse_buttons = set()
    sent: list[tuple[list, str]] = []
    monkeypatch.setattr(engine, "_send", lambda items, label="": sent.append((items, label)))

    engine.mouse_click("right", "down")
    engine.mouse_click("middle", "down")
    engine.mouse_click("middle", "up")
    engine.move_mouse_abs(0.5, 0.5, action="down")
    engine.release_held_mouse_buttons()

    assert engine._held_mouse_buttons == set()
    assert sent[-1][1] == "mouse:release_all"
    assert {item.mi.dwFlags for item in sent[-1][0]} == {MOUSEEVENTF_LEFTUP, MOUSEEVENTF_RIGHTUP}
    engine.release_held_mouse_buttons()
    assert sent[-1][0] == []


def test_rest_status_and_qr() -> None:
    rt = VeloDeckRuntime(SessionState(pin="112233", token="tok-1"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    client = TestClient(app)

    status = client.get("/api/status").json()
    assert status["pin"] == "112233"
    assert status["connected"] is False

    qr_res = client.get("/api/qr.png")
    assert qr_res.status_code == 200
    assert qr_res.headers["content-type"] == "image/png"
    assert qr_res.content[:4] == b"\x89PNG"


def test_uvicorn_config_under_pythonw_none_stdio(monkeypatch) -> None:
    import sys
    import uvicorn

    monkeypatch.setattr(sys, "stdout", None)
    monkeypatch.setattr(sys, "stderr", None)
    app = create_app(VeloDeckRuntime(SessionState(pin="112233", token="tok-1")))
    cfg = uvicorn.Config(app, host="127.0.0.1", port=18767, log_level="warning", log_config=None)
    assert cfg.log_config is None


def test_camera_push_jpeg_before_start_does_not_deadlock(monkeypatch) -> None:
    import io
    import time
    from PIL import Image
    from server.camera_engine import CameraEngine

    sent_frames: list[tuple[int, int]] = []

    class _FakeCam:
        def __init__(self, width, height, fps, fmt=None, backend=None):
            self.width = width
            self.height = height

        def send(self, frame):
            sent_frames.append((self.width, self.height))

        def close(self):
            pass

    monkeypatch.setattr("server.camera_engine.pyvirtualcam", type("M", (), {
        "Camera": _FakeCam,
        "PixelFormat": type("F", (), {"RGB": "RGB"}),
    }))

    buf = io.BytesIO()
    Image.new("RGB", (64, 48), (10, 20, 30)).save(buf, format="JPEG")
    jpeg = buf.getvalue()

    eng = CameraEngine()
    eng.push_jpeg(b"VD\x01\x01" + jpeg)  # Must not deadlock or leak VD header in preview
    deadline = time.monotonic() + 2.0
    while not sent_frames and time.monotonic() < deadline:
        time.sleep(0.02)
    preview = eng.get_preview_jpeg()
    eng.stop()
    assert sent_frames == [(48, 64)]
    assert preview is not None and preview[:2] == b"\xff\xd8"
    assert eng.get_stats()["frames_pushed"] >= 1


def test_ws_touchpad_and_camera_end_to_end(monkeypatch) -> None:
    import io
    import time
    from PIL import Image
    from server.camera_engine import CameraEngine

    class _FakeCam:
        def __init__(self, width, height, fps, fmt=None, backend=None):
            pass

        def send(self, frame):
            pass

        def close(self):
            pass

    monkeypatch.setattr("server.camera_engine.pyvirtualcam", type("M", (), {
        "Camera": _FakeCam,
        "PixelFormat": type("F", (), {"RGB": "RGB"}),
    }))

    rt = VeloDeckRuntime(SessionState(pin="778899", token="cam-tok"))
    rt.gamepad = _StubGamepadEngine()
    rt.camera = CameraEngine()
    monkeypatch.setattr(rt.input, "move_mouse", lambda dx, dy, *_args: setattr(rt.input, "_events_sent", rt.input._events_sent + 1))
    monkeypatch.setattr(rt.input, "mouse_click", lambda btn, act: setattr(rt.input, "_events_sent", rt.input._events_sent + 1))

    app = create_app(rt)
    client = TestClient(app)

    buf = io.BytesIO()
    Image.new("RGB", (80, 60), (50, 120, 200)).save(buf, format="JPEG")
    jpeg = buf.getvalue()

    with client.websocket_connect("/ws/control") as ctrl:
        ctrl.send_json({"type": "auth", "pin": "778899", "device": "Redmi Note 9", "transport": "wifi"})
        auth_ok = ctrl.receive_json()
        assert auth_ok["token"] == "cam-tok"

        ctrl.send_json({"type": "mode", "mode": "touchpad"})
        ctrl.send_json({"type": "mouse_move", "dx": 5.0, "dy": -3.0})
        ctrl.send_json({"type": "mouse_click", "button": "left", "action": "click"})
        ctrl.send_json({"type": "ping", "ts": 100})
        assert ctrl.receive_json()["type"] == "pong"

        with client.websocket_connect("/ws/camera?token=cam-tok") as cam_ws:
            cam_ws.send_bytes(jpeg)
            deadline = time.monotonic() + 2.0
            while rt.camera.get_stats()["frames_pushed"] == 0 and time.monotonic() < deadline:
                time.sleep(0.02)

        status = client.get("/api/status").json()
        assert status["input"]["events_sent"] >= 2
        assert status["camera"]["frames_pushed"] >= 1
    rt.shutdown()


def test_camera_header_rotation_and_mirror() -> None:
    import numpy as np
    from server.camera_engine import transform_camera_frame, unpack_camera_frame

    plain = b"\xff\xd8\xff\xe0"
    assert unpack_camera_frame(plain) == (0, False, False, plain)

    framed = b"VD\x01\x03" + plain
    assert unpack_camera_frame(framed) == (1, True, True, plain)

    # Portrait 1080x1920 -> cropped to exact 16:9 landscape (1080x608, even dims)
    portrait = np.zeros((1920, 1080, 3), dtype=np.uint8)
    cropped = transform_camera_frame(portrait, rot_quarters=0, mirror=False, crop_16_9=True)
    assert cropped.shape == (608, 1080, 3)
    assert cropped.flags["C_CONTIGUOUS"]

    # 2x3 image: top-left=(1,0,0), top-right=(0,2,0), bottom-left=(0,0,3)
    src = np.array(
        [
            [[1, 0, 0], [0, 0, 0], [0, 2, 0]],
            [[0, 0, 3], [0, 0, 0], [0, 0, 0]],
        ],
        dtype=np.uint8,
    )
    # 90 deg clockwise -> shape (3, 2, 3), old bottom-left moves to new top-left
    rot = transform_camera_frame(src, rot_quarters=1, mirror=False)
    assert rot.shape == (3, 2, 3)
    assert rot[0, 0].tolist() == [0, 0, 3]
    assert rot[0, 1].tolist() == [1, 0, 0]

    # Mirror flips columns horizontally
    mir = transform_camera_frame(src, rot_quarters=0, mirror=True)
    assert mir[0, 0].tolist() == [0, 2, 0]
    assert mir[0, 2].tolist() == [1, 0, 0]
    assert mir.flags["C_CONTIGUOUS"]


def test_input_engine_smooth_move_and_abs_clamping(monkeypatch) -> None:
    import time
    from server import input_engine as input_engine_module
    from server.input_engine import InputEngine

    # Virtual-desktop metrics are machine dependent; pin the engine to the
    # non-Windows fallback (1920x1080) so clamping math stays deterministic.
    monkeypatch.setattr(input_engine_module, "IS_WINDOWS", False)
    captured: list[tuple[int, int, int]] = []
    eng = InputEngine()

    def _fake_send(items, action_label=""):
        for item in items:
            captured.append((int(item.mi.dx), int(item.mi.dy), int(item.mi.dwFlags)))
        eng._events_sent += len(items)
        eng._last_action = action_label

    monkeypatch.setattr(eng, "_send", _fake_send)
    try:
        eng.move_mouse(20.0, 0.0, sensitivity=1.0)
        deadline = time.monotonic() + 1.0
        while eng.get_stats()["events_sent"] == 0 and time.monotonic() < deadline:
            time.sleep(0.01)
        assert eng.get_stats()["events_sent"] >= 1
        assert sum(c[0] for c in captured) > 0

        captured.clear()
        eng.move_mouse_abs(1.5, -0.5, action="click", monitor_rect=(0, 0, 1920, 1080))
        # move + leftdown + leftup = 3 events, clamped to (65535, 0)
        assert len(captured) == 3
        assert captured[0][0] == 65535
        assert captured[0][1] == 0

        captured.clear()
        eng.move_mouse_abs(0.25, 0.75, action="right_click", monitor_rect=(0, 0, 1920, 1080))
        assert len(captured) == 3
        eng.mouse_click("left", "click")
        assert len(captured) == 5
    finally:
        eng.close()


def test_screen_engine_monitor_rect_cache(monkeypatch) -> None:
    from server import screen_engine
    from server.screen_engine import ScreenEngine

    calls = 0

    class _FakeSct:
        monitors = [
            {"left": 0, "top": 0, "width": 3840, "height": 1080},
            {"left": 0, "top": 0, "width": 1920, "height": 1080},
            {"left": 1920, "top": 0, "width": 1920, "height": 1080},
        ]

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return None

    def _fake_open():
        nonlocal calls
        calls += 1
        return _FakeSct()

    monkeypatch.setattr(screen_engine, "_open_mss", _fake_open)
    eng = ScreenEngine()
    assert eng.get_monitor_rect(2) == (1920, 0, 1920, 1080)
    assert calls == 1
    # Cached hit must not spawn another mss session
    assert eng.get_monitor_rect(1) == (0, 0, 1920, 1080)
    assert calls == 1
    # get_monitors() reuses the fresh cache too (dashboard polls it at 20 Hz).
    assert [m["index"] for m in eng.get_monitors()] == [1, 2]
    assert calls == 1


def test_ws_binary_mouse_move() -> None:
    from server.protocol import PKT_MOUSE_MOVE

    rt = VeloDeckRuntime(SessionState(pin="556677", token="tok-m"))
    rt.gamepad = _StubGamepadEngine()
    recorded: list[tuple[float, float]] = []
    rt.input.move_mouse = lambda dx, dy, *_args: recorded.append((dx, dy))  # type: ignore[method-assign]
    app = create_app(rt)
    client = TestClient(app)

    try:
        with client.websocket_connect("/ws/control") as ctrl:
            ctrl.send_json({"type": "auth", "pin": "556677", "device": "Redmi Note 9", "transport": "wifi"})
            auth_ok = ctrl.receive_json()
            assert isinstance(auth_ok["udp_port"], int)
            assert len(auth_ok["udp_key"]) == 8
            ctrl.send_bytes(struct.pack("<Bhh", PKT_MOUSE_MOVE, 65, -30))
            ctrl.send_json({"type": "ping", "ts": 1})
            ctrl.receive_json()
        assert len(recorded) == 1
        assert math.isclose(recorded[0][0], 6.5, rel_tol=1e-4)
        assert math.isclose(recorded[0][1], -3.0, rel_tol=1e-4)
    finally:
        rt.shutdown()


def test_ws_cursor_and_virtual_pad_link() -> None:
    rt = VeloDeckRuntime(SessionState(pin="445566", token="tok-cur"))
    rt.gamepad = _StubGamepadEngine()
    rt.input.get_cursor_normalized = lambda _rect: (0.25, 0.75)  # type: ignore[method-assign]
    rt.screen.get_monitor_rect = lambda _idx: (0, 0, 1920, 1080)  # type: ignore[method-assign]
    app = create_app(rt)
    client = TestClient(app)

    try:
        with client.websocket_connect("/ws/control") as ws:
            ws.send_json({"type": "auth", "pin": "445566", "device": "Test", "transport": "wifi"})
            auth_ok = ws.receive_json()
            assert auth_ok["virtual_pad_suspended"] is False

            ws.send_json({"type": "cursor_req", "monitor": 1})
            pos = ws.receive_json()
            assert pos["type"] == "cursor_pos"
            assert pos["nx"] == 0.25
            assert pos["ny"] == 0.75
            assert pos["monitor"] == 1

            ws.send_json({"type": "virtual_disconnect"})
            st = ws.receive_json()
            assert st["type"] == "virtual_state"
            assert st["gamepad"]["suspended"] is True

            ws.send_json({"type": "virtual_connect"})
            st = ws.receive_json()
            assert st["type"] == "virtual_state"
            assert st["gamepad"]["suspended"] is False
    finally:
        rt.shutdown()


def test_udp_datagram_auth_and_mouse_dispatch() -> None:
    from server.app import handle_udp_datagram
    from server.protocol import PKT_MOUSE_MOVE

    rt = VeloDeckRuntime(SessionState(pin="111111", token="tok-u", udp_key=b"\xaa\xbb\xcc\xdd"))
    rt.gamepad = _StubGamepadEngine()
    recorded: list[tuple[float, float]] = []
    rt.input.move_mouse = lambda dx, dy, *_args: recorded.append((dx, dy))  # type: ignore[method-assign]
    try:
        bad = b"\x00\x00\x00\x00" + struct.pack("<Bhh", PKT_MOUSE_MOVE, 10, 20)
        assert handle_udp_datagram(rt, bad) is False
        assert recorded == []

        good = b"\xaa\xbb\xcc\xdd" + struct.pack("<Bhh", PKT_MOUSE_MOVE, 55, -25)
        assert handle_udp_datagram(rt, good) is True
        assert len(recorded) == 1
        assert math.isclose(recorded[0][0], 5.5, rel_tol=1e-4)
        assert math.isclose(recorded[0][1], -2.5, rel_tol=1e-4)
    finally:
        rt.shutdown()


def test_pointer_curve_precision_and_boost() -> None:
    from server.input_engine import apply_pointer_curve

    # Slow speed scales below 1x for pinpoint accuracy
    sx, sy = apply_pointer_curve(1.0, 0.0, sensitivity=1.0, acceleration=True)
    assert 0.5 < sx < 0.9
    assert sy == 0.0

    # Fast flick boosts above 1x
    fx, _ = apply_pointer_curve(25.0, 0.0, sensitivity=1.0, acceleration=True)
    assert fx > 25.0 * 1.5

    # Linear mode ignores acceleration
    lx, _ = apply_pointer_curve(1.0, 0.0, sensitivity=1.5, acceleration=False)
    assert math.isclose(lx, 1.5, rel_tol=1e-6)


def test_key_action_modifiers_and_release_cleanup(monkeypatch) -> None:
    from server.input_engine import InputEngine, KEYEVENTF_KEYUP, VK_CONTROL

    sent_events: list[tuple[int, int]] = []
    eng = InputEngine()

    def _fake_send(items, action_label=""):
        for item in items:
            sent_events.append((int(item.ki.wVk), int(item.ki.dwFlags)))
        eng._events_sent += len(items)

    monkeypatch.setattr(eng, "_send", _fake_send)
    try:
        assert eng.key_action("ctrl", "down") is True
        assert VK_CONTROL in eng._held_modifiers
        eng.release_all_modifiers()
        assert len(eng._held_modifiers) == 0
        assert sent_events[-1] == (VK_CONTROL, KEYEVENTF_KEYUP)
        assert eng.key_action("unknown_key", "tap") is False
    finally:
        eng.close()


def test_key_hold_combo_down_up_and_release_cleanup(monkeypatch) -> None:
    from server.input_engine import InputEngine, KEYEVENTF_KEYUP, VK_CONTROL, VK_SHIFT

    sent_events: list[tuple[int, int]] = []
    eng = InputEngine()

    def _fake_send(items, action_label=""):
        for item in items:
            sent_events.append((int(item.ki.wVk), int(item.ki.dwFlags)))
        eng._events_sent += len(items)

    monkeypatch.setattr(eng, "_send", _fake_send)
    vk_w = 0x57
    try:
        # Expanded catalog: letters / digits / F-keys / numpad / punctuation.
        from server.input_engine import SAFE_KEYS

        assert SAFE_KEYS["w"] == vk_w
        assert SAFE_KEYS["5"] == 0x35
        assert SAFE_KEYS["f5"] == 0x74
        assert SAFE_KEYS["f12"] == 0x7B
        assert SAFE_KEYS["numpad3"] == 0x63
        assert SAFE_KEYS["space"] == 0x20
        assert SAFE_KEYS["period"] == 0xBE

        assert eng.key_combo_action("shift+w", "down") is True
        assert sent_events == [(VK_SHIFT, 0), (vk_w, 0)]
        assert VK_SHIFT in eng._held_modifiers

        # Duplicate down is a no-op (touch repeat must not stack key-downs).
        assert eng.key_combo_action("shift+w", "down") is True
        assert len(sent_events) == 2

        assert eng.key_combo_action("shift+w", "up") is True
        assert sent_events[-2:] == [(vk_w, KEYEVENTF_KEYUP), (VK_SHIFT, KEYEVENTF_KEYUP)]
        assert VK_SHIFT not in eng._held_modifiers

        # Stray up for a spec that is not held sends nothing.
        sent_before = len(sent_events)
        assert eng.key_combo_action("shift+w", "up") is True
        assert len(sent_events) == sent_before

        # Validation: unknown token / too many keys / bad action rejected.
        assert eng.key_combo_action("shift+no_such_key", "down") is False
        assert eng.key_combo_action("ctrl+shift+alt+win+f5", "down") is False
        assert eng.key_combo_action("w", "explode") is False

        # Tap sends down+up pair without holding.
        assert eng.key_combo_action("ctrl+f5", "tap") is True
        assert sent_events[-4:] == [
            (VK_CONTROL, 0),
            (0x74, 0),
            (0x74, KEYEVENTF_KEYUP),
            (VK_CONTROL, KEYEVENTF_KEYUP),
        ]

        # release_held_keys clears everything still held (disconnect safety).
        assert eng.key_combo_action("w", "down") is True
        assert eng.key_combo_action("space", "down") is True
        eng.release_held_keys()
        assert eng._held_combos == {}
        assert sent_events[-2:] == [(0x20, KEYEVENTF_KEYUP), (vk_w, KEYEVENTF_KEYUP)]
    finally:
        eng.close()


def test_pack_screen_frame_header() -> None:
    from server.screen_engine import SCREEN_HEADER_STRUCT, pack_screen_frame

    framed = pack_screen_frame(b"\xff\xd8\xff", 0.5, 1.25)
    magic, cx_u16, cy_u16 = SCREEN_HEADER_STRUCT.unpack(framed[:6])
    assert magic == b"VS"
    assert abs(cx_u16 / 65535.0 - 0.5) < 1e-4
    assert cy_u16 == 65535
    assert framed[6:] == b"\xff\xd8\xff"


def test_pack_cursor_packet_layout() -> None:
    from server.screen_engine import CURSOR_PACKET_STRUCT, pack_cursor_packet

    pkt = pack_cursor_packet(0.25, -1.0, True)
    assert len(pkt) == 7
    magic, ux, uy, flags = CURSOR_PACKET_STRUCT.unpack(pkt)
    assert magic == b"VC"
    assert abs(ux / 65535.0 - 0.25) < 1e-4
    assert uy == 0
    assert flags == 1
    assert CURSOR_PACKET_STRUCT.unpack(pack_cursor_packet(0.5, 0.5, False))[3] == 0


def test_ws_screen_streams_cursor_packets(monkeypatch) -> None:
    rt = VeloDeckRuntime(SessionState(pin="223344", token="tok-cur"))
    rt.input.get_cursor_state = lambda _rect: (0.25, 0.75, True)  # type: ignore[method-assign]
    monkeypatch.setattr(rt.screen, "get_monitor_rect", lambda _m=1: (0, 0, 1920, 1080))
    client = TestClient(create_app(rt))
    with client.websocket_connect("/ws/screen?token=tok-cur") as ws:
        for _ in range(20):
            data = ws.receive_bytes()
            if data[:2] == b"VC":
                _, ux, uy, flags = struct.unpack("<2sHHB", data)
                assert abs(ux / 65535.0 - 0.25) < 1e-3
                assert abs(uy / 65535.0 - 0.75) < 1e-3
                assert flags == 1
                break
        else:
            raise AssertionError("no VC cursor packet received")


def test_extract_platform_tools_only_takes_platform_tools(tmp_path) -> None:
    import io
    import zipfile

    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("platform-tools/adb.exe", "MZ")
        zf.writestr("platform-tools/AdbWinApi.dll", "MZ")
        zf.writestr("other/readme.txt", "x")
    ok, _ = adb_bridge.extract_platform_tools(buf.getvalue(), tmp_path)
    assert ok
    assert (tmp_path / "platform-tools" / "adb.exe").is_file()
    assert not (tmp_path / "other").exists()

    evil = io.BytesIO()
    with zipfile.ZipFile(evil, "w") as zf:
        zf.writestr("platform-tools/../../evil.exe", "MZ")
    ok, msg = adb_bridge.extract_platform_tools(evil.getvalue(), tmp_path / "e")
    assert not ok and "Unsafe" in msg

    no_adb = io.BytesIO()
    with zipfile.ZipFile(no_adb, "w") as zf:
        zf.writestr("platform-tools/fastboot.exe", "MZ")
    ok, _ = adb_bridge.extract_platform_tools(no_adb.getvalue(), tmp_path / "n")
    assert not ok


def test_find_adb_prefers_bundled_tools(monkeypatch, tmp_path) -> None:
    adb = tmp_path / "platform-tools" / "adb.exe"
    adb.parent.mkdir(parents=True)
    adb.write_bytes(b"MZ")
    monkeypatch.setattr(adb_bridge.shutil, "which", lambda _n: None)
    monkeypatch.setattr(adb_bridge, "bundled_tools_dir", lambda: tmp_path)
    assert adb_bridge.find_adb_executable() == str(adb)


def test_ws_input_settings_and_key_action(monkeypatch) -> None:
    rt = VeloDeckRuntime(SessionState(pin="223344", token="tok-k"))
    rt.gamepad = _StubGamepadEngine()
    calls: list[tuple[str, str]] = []
    hold_calls: list[tuple[str, str]] = []
    monkeypatch.setattr(rt.input, "key_action", lambda k, a: calls.append((k, a)) or True)
    monkeypatch.setattr(rt.input, "key_combo_action", lambda keys, a: hold_calls.append((keys, a)) or True)
    app = create_app(rt)
    client = TestClient(app)

    try:
        with client.websocket_connect("/ws/control") as ctrl:
            ctrl.send_json({"type": "auth", "pin": "223344", "device": "Redmi Note 9", "transport": "wifi"})
            ctrl.receive_json()
            ctrl.send_json({
                "type": "input_settings",
                "mouse_sensitivity": 0.85,
                "scroll_sensitivity": 1.4,
                "acceleration": False,
                "natural_scroll": True,
            })
            ctrl.send_json({"type": "key_action", "key": "up", "action": "tap"})
            ctrl.send_json({"type": "key_hold", "keys": "shift+w", "action": "down"})
            ctrl.send_json({"type": "key_hold", "keys": "shift+w", "action": "up"})
            ctrl.send_json({"type": "ping", "ts": 1})
            ctrl.receive_json()

        assert math.isclose(rt.state.mouse_sensitivity, 0.85, rel_tol=1e-4)
        assert math.isclose(rt.state.scroll_sensitivity, 1.4, rel_tol=1e-4)
        assert rt.state.mouse_acceleration is False
        assert rt.state.natural_scroll is True
        assert calls == [("up", "tap")]
        assert hold_calls == [("shift+w", "down"), ("shift+w", "up")]
    finally:
        rt.shutdown()


def test_file_engine_and_endpoints(tmp_path) -> None:
    from server import file_engine

    assert file_engine.sanitize_filename("../../evil/secret?.txt") == "secret_.txt"
    assert file_engine.sanitize_filename("..") == "dosya.bin"

    rt = VeloDeckRuntime(SessionState(pin="998877", token="file-tok"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    client = TestClient(app)

    try:
        # Reject unauthenticated requests
        assert client.get("/api/files/roots").status_code == 401
        assert client.get(f"/api/files/list?path={tmp_path}").status_code == 401

        hdr = {"x-velodeck-token": "file-tok"}
        roots = client.get("/api/files/roots", headers=hdr)
        assert roots.status_code == 200
        assert len(roots.json()["roots"]) >= 1

        payload = b"hello-velodeck-" * 2048
        up = client.post(
            f"/api/files/upload?name=test.bin&dir={tmp_path}",
            content=payload,
            headers=hdr,
        )
        assert up.status_code == 200
        up_json = up.json()
        assert up_json["ok"] is True
        assert up_json["size"] == len(payload)

        listing = client.get(f"/api/files/list?path={tmp_path}", headers=hdr).json()
        assert any(e["name"] == "test.bin" and e["size"] == len(payload) for e in listing["entries"])

        dl = client.get(f"/api/files/download?path={up_json['path']}", headers=hdr)
        assert dl.status_code == 200
        assert dl.content == payload
    finally:
        rt.shutdown()


def test_system_action_allowlist() -> None:
    from server.input_engine import trigger_system_action

    assert trigger_system_action("rm -rf /") is False
    assert trigger_system_action("arbitrary_cmd") is False


def test_race_settings_rest_and_ws_bidirectional_sync() -> None:
    rt = VeloDeckRuntime(SessionState(pin="445566", token="tok-race"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    client = TestClient(app)

    try:
        with client.websocket_connect("/ws/control") as ctrl:
            ctrl.send_json({"type": "auth", "pin": "445566", "device": "Redmi Note 9", "transport": "wifi"})
            ctrl.receive_json()

            # Client -> Server sync with out-of-range values gets clamped cleanly
            ctrl.send_json({
                "type": "race_settings",
                "preset": "forza_drift",
                "sensitivity": 9.9,
                "max_angle": 45,
                "deadzone": -0.5,
                "linearity": 1.05,
                "smoothing": 0.14,
                "invert": True,
                "pedal_mode": "analog_up",
                "layout": "forza",
            })
            ctrl.send_json({"type": "ping", "ts": 42})
            ctrl.receive_json()

            rs = client.get("/api/status").json()["race_settings"]
            assert rs["preset"] == "forza_drift"
            assert rs["sensitivity"] == 2.0
            assert rs["max_angle"] == 45.0
            assert rs["deadzone"] == 0.0
            assert rs["invert"] is True
            assert rs["pedal_mode"] == "analog_up"
            assert rs["layout"] == "forza"

            # Server REST -> Client WS push
            resp = client.post(
                "/api/race-settings",
                json={"preset": "forza_highway", "sensitivity": 0.85, "max_angle": 65, "pedal_mode": "digital"},
            )
            assert resp.status_code == 200
            pushed = ctrl.receive_json()
            assert pushed["type"] == "race_settings"
            assert pushed["preset"] == "forza_highway"
            assert pushed["sensitivity"] == 0.85
            assert pushed["max_angle"] == 65.0
            assert pushed["pedal_mode"] == "digital"
    finally:
        rt.shutdown()


def test_local_admin_endpoints_reject_lan_and_bad_origin() -> None:
    rt = VeloDeckRuntime(SessionState(pin="112233", token="tok-sec"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)

    try:
        # Localhost succeeds
        local_client = TestClient(app)
        assert local_client.get("/api/status").status_code == 200
        assert local_client.get("/api/qr.png").status_code == 200
        assert local_client.get("/api/devices").status_code == 200

        # Non-loopback LAN IP is blocked from dashboard, QR, PIN, and settings endpoints
        lan_client = TestClient(app, client=("192.168.1.99", 54321))
        assert lan_client.get("/").status_code == 403
        assert lan_client.get("/api/status").status_code == 403
        assert lan_client.get("/api/qr.png").status_code == 403
        assert lan_client.post("/api/pin/regenerate").status_code == 403
        assert lan_client.post("/api/race-settings", json={"sensitivity": 1.2}).status_code == 403
        assert lan_client.get("/static/app.js").status_code == 403

        # Malicious external browser Origin is blocked even from localhost
        bad_origin = {"origin": "https://evil.example"}
        assert local_client.get("/api/status", headers=bad_origin).status_code == 403
        assert local_client.post("/api/pin/regenerate", headers=bad_origin).status_code == 403
    finally:
        rt.shutdown()


def test_pin_brute_force_rate_limit_and_lockout() -> None:
    from starlette.websockets import WebSocketDisconnect

    rt = VeloDeckRuntime(SessionState(pin="887766", token="tok-rate"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    client = TestClient(app, client=("192.168.1.50", 40000))

    try:
        for attempt in range(5):
            with pytest.raises(WebSocketDisconnect) as exc_info:
                with client.websocket_connect("/ws/control") as ws:
                    ws.send_json({"type": "auth", "pin": "000000", "device": "Attacker"})
                    ws.receive_json()
            expected_code = 4429 if attempt == 4 else 4401
            assert exc_info.value.code == expected_code

        # Even the right PIN is rejected while locked out
        with pytest.raises(WebSocketDisconnect) as locked_exc:
            with client.websocket_connect("/ws/control") as ws:
                ws.send_json({"type": "auth", "pin": "887766", "device": "Attacker"})
                ws.receive_json()
        assert locked_exc.value.code == 4429
    finally:
        rt.shutdown()


def test_paired_device_reconnects_after_pin_rotation_and_revoke() -> None:
    from starlette.websockets import WebSocketDisconnect

    rt = VeloDeckRuntime(SessionState(pin="334455", token="tok-pair"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    client = TestClient(app)

    try:
        with client.websocket_connect("/ws/control") as ws:
            ws.send_json({"type": "auth", "pin": "334455", "device": "My Phone", "transport": "wifi", "remember": True})
            auth_ok = ws.receive_json()
            device_key = auth_ok["device_key"]
            device_id = auth_ok["device_id"]
            assert device_key
            assert device_id.startswith("dev_")

        # Ephemeral session token rotated on disconnect
        assert rt.state.token != "tok-pair"

        # Regenerate PIN; paired phone can still reconnect with device_key alone
        new_pin, _ = rt.state.regenerate_pin()
        assert new_pin != "334455"

        with client.websocket_connect("/ws/control") as ws2:
            ws2.send_json({"type": "auth", "pin": "", "device_key": device_key, "device": "My Phone", "transport": "wifi"})
            auth_ok2 = ws2.receive_json()
            assert auth_ok2["type"] == "auth_ok"
            assert auth_ok2["device_id"] == device_id

        # Revoke device; device_key is rejected immediately
        rev = client.post(f"/api/devices/{device_id}/revoke")
        assert rev.status_code == 200
        assert rev.json()["ok"] is True
        assert rev.json()["devices"] == []

        with pytest.raises(WebSocketDisconnect) as exc_info:
            with client.websocket_connect("/ws/control") as ws3:
                ws3.send_json({"type": "auth", "pin": "", "device_key": device_key, "device": "My Phone"})
                ws3.receive_json()
        assert exc_info.value.code == 4401
    finally:
        rt.shutdown()


def test_udp_source_ip_binding() -> None:
    from server.app import handle_udp_datagram
    from server.protocol import PKT_MOUSE_MOVE

    state = SessionState(pin="111111", token="tok-ip", udp_key=b"\x11\x22\x33\x44")
    state.set_connected("Phone", "wifi", client_ip="192.168.1.40")
    rt = VeloDeckRuntime(state)
    rt.gamepad = _StubGamepadEngine()
    recorded: list[tuple[float, float]] = []
    rt.input.move_mouse = lambda dx, dy, *_args: recorded.append((dx, dy))  # type: ignore[method-assign]
    try:
        pkt = b"\x11\x22\x33\x44" + struct.pack("<Bhh", PKT_MOUSE_MOVE, 30, 20)
        assert handle_udp_datagram(rt, pkt, source_ip="192.168.1.99") is False
        assert recorded == []
        assert handle_udp_datagram(rt, pkt, source_ip="192.168.1.40") is True
        assert len(recorded) == 1
    finally:
        rt.shutdown()


def test_phone_files_list_pull_push_and_lan_block(tmp_path, monkeypatch) -> None:
    import json
    import socket
    import threading
    import time
    import httpx
    import uvicorn
    from websockets.sync.client import connect as ws_connect
    from server import file_engine

    dl_dir = tmp_path / "dl"
    dl_dir.mkdir()
    monkeypatch.setattr(file_engine, "default_upload_dir", lambda: dl_dir)

    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        port = s.getsockname()[1]

    rt = VeloDeckRuntime(SessionState(pin="554433", token="tok-phonefs", port=port, udp_port=-1))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)

    # LAN clients cannot access phone-file dashboard endpoints
    lan_client = TestClient(app, client=("192.168.1.77", 50000))
    assert lan_client.get("/api/phone-files/list").status_code == 403
    assert lan_client.post("/api/phone-files/pull", json={"path": "/sdcard/a.txt"}).status_code == 403
    assert lan_client.post("/api/phone-files/push?name=a.txt", content=b"123").status_code == 403

    server = uvicorn.Server(uvicorn.Config(app, host="127.0.0.1", port=port, log_level="error", log_config=None))
    srv_thread = threading.Thread(target=server.run, daemon=True)
    srv_thread.start()

    deadline = time.monotonic() + 5.0
    while not server.started and time.monotonic() < deadline:
        time.sleep(0.02)

    try:
        base_http = f"http://127.0.0.1:{port}"
        with httpx.Client(base_url=base_http, timeout=10.0) as http, ws_connect(f"ws://127.0.0.1:{port}/ws/control") as ws:
            ws.send(json.dumps({"type": "auth", "pin": "554433", "device": "Phone", "transport": "wifi"}))
            auth_ok = json.loads(ws.recv())
            token = auth_ok["token"]

            # 1) List RPC
            list_out: dict[str, object] = {}

            def _call_list() -> None:
                with httpx.Client(base_url=base_http, timeout=10.0) as c:
                    list_out["resp"] = c.get("/api/phone-files/list?path=/sdcard/Download").json()

            t1 = threading.Thread(target=_call_list)
            t1.start()
            rpc_list = json.loads(ws.recv())
            assert rpc_list["type"] == "phone_fs_list"
            assert rpc_list["path"] == "/sdcard/Download"
            ws.send(json.dumps({
                "type": "phone_fs_res",
                "req_id": rpc_list["req_id"],
                "ok": True,
                "path": "/sdcard/Download",
                "parent": "/sdcard",
                "roots": [{"label": "Dahili Depolama", "path": "/sdcard"}],
                "entries": [{"name": "photo.jpg", "path": "/sdcard/Download/photo.jpg", "is_dir": False, "size": 5, "mtime": 1}],
            }))
            t1.join(timeout=5.0)
            assert list_out["resp"]["ok"] is True
            assert list_out["resp"]["entries"][0]["name"] == "photo.jpg"

            # 2) Pull RPC -> phone uploads file to relay-upload -> saved in dl_dir
            pull_out: dict[str, object] = {}

            def _call_pull() -> None:
                with httpx.Client(base_url=base_http, timeout=10.0) as c:
                    pull_out["resp"] = c.post(
                        "/api/phone-files/pull",
                        json={"path": "/sdcard/Download/photo.jpg"},
                    ).json()

            t2 = threading.Thread(target=_call_pull)
            t2.start()
            rpc_pull = json.loads(ws.recv())
            assert rpc_pull["type"] == "phone_fs_pull"
            tid_pull = rpc_pull["transfer_id"]
            relay_up = http.post(
                f"/api/phone-files/relay-upload?transfer_id={tid_pull}&name=photo.jpg",
                content=b"hello-phone-bytes",
                headers={"x-velodeck-token": token},
            )
            assert relay_up.status_code == 200
            t2.join(timeout=5.0)
            assert pull_out["resp"]["ok"] is True
            assert (dl_dir / "photo.jpg").read_bytes() == b"hello-phone-bytes"

            # 3) Push RPC -> PC stages bytes -> phone fetches via relay-download -> sends phone_fs_res
            push_out: dict[str, object] = {}

            def _call_push() -> None:
                with httpx.Client(base_url=base_http, timeout=10.0) as c:
                    push_out["resp"] = c.post(
                        "/api/phone-files/push?dir=/sdcard/Download&name=from_pc.txt",
                        content=b"from-pc-payload",
                    ).json()

            t3 = threading.Thread(target=_call_push)
            t3.start()
            rpc_push = json.loads(ws.recv())
            assert rpc_push["type"] == "phone_fs_push"
            tid_push = rpc_push["transfer_id"]
            relay_dl = http.get(
                f"/api/phone-files/relay-download?transfer_id={tid_push}",
                headers={"x-velodeck-token": token},
            )
            assert relay_dl.status_code == 200
            assert relay_dl.content == b"from-pc-payload"
            ws.send(json.dumps({
                "type": "phone_fs_res",
                "req_id": tid_push,
                "ok": True,
                "name": "from_pc.txt",
                "size": 15,
            }))
            t3.join(timeout=5.0)
            assert push_out["resp"]["ok"] is True
    finally:
        server.should_exit = True
        srv_thread.join(timeout=3.0)
        rt.shutdown()


def test_default_apk_path_prefers_bundled_apk_when_build_missing(tmp_path, monkeypatch) -> None:
    pc_dir = tmp_path / "pc"
    server_dir = pc_dir / "server"
    server_dir.mkdir(parents=True)
    fake_file = server_dir / "adb_bridge.py"
    fake_file.write_text("", encoding="utf-8")
    bundled_apk = tmp_path / "VeloDeck.apk"
    bundled_apk.write_bytes(b"apk")

    monkeypatch.setattr(adb_bridge, "__file__", str(fake_file))
    assert adb_bridge.default_apk_path() == bundled_apk


class _StubGamepadEngine(GamepadEngine):
    def __init__(self) -> None:
        super().__init__()
        self.last_race = None
        self.reset_count = 0

    def update_race(self, data) -> None:
        self.last_race = data
        self._state.steer = data.steer
        self._state.throttle = data.throttle
        self._state.brake = data.brake
        self._state.buttons = data.buttons

    def reset_neutral(self) -> None:
        self.reset_count += 1
        self._state.steer = 0.0
        self._state.throttle = 0.0
        self._state.brake = 0.0
        self._state.buttons = 0


class _FakeVJoyDll:
    def __init__(
        self,
        *,
        enabled: bool = True,
        status: int = 1,
        axes: set[int] | None = None,
        btn_count: int = 16,
        cont_pov: int = 1,
        disc_pov: int = 0,
    ) -> None:
        self.enabled = enabled
        self.status = status
        self.axes = axes if axes is not None else {0x30, 0x31, 0x32, 0x35}
        self.btn_count = btn_count
        self.cont_pov = cont_pov
        self.disc_pov = disc_pov
        self.acquired = False
        self.relinquish_calls = 0
        self.updates: list[dict[str, int]] = []

    def vJoyEnabled(self) -> bool:
        return self.enabled

    def GetvJoyVersion(self) -> int:
        return 0x0219

    def GetVJDStatus(self, dev_id: int) -> int:
        if self.acquired and self.status == 1:
            return 0
        return self.status

    def AcquireVJD(self, dev_id: int) -> bool:
        if not self.enabled or self.status not in (0, 1):
            return False
        self.acquired = True
        return True

    def RelinquishVJD(self, dev_id: int) -> None:
        self.acquired = False
        self.relinquish_calls += 1

    def ResetVJD(self, dev_id: int) -> bool:
        return True

    def GetVJDAxisExist(self, dev_id: int, usage: int) -> bool:
        return usage in self.axes

    def GetVJDAxisMin(self, dev_id: int, usage: int, out_ptr) -> bool:
        out_ptr._obj.value = 1
        return True

    def GetVJDAxisMax(self, dev_id: int, usage: int, out_ptr) -> bool:
        out_ptr._obj.value = 32768
        return True

    def GetVJDButtonNumber(self, dev_id: int) -> int:
        return self.btn_count

    def GetVJDContPovNumber(self, dev_id: int) -> int:
        return self.cont_pov

    def GetVJDDiscPovNumber(self, dev_id: int) -> int:
        return self.disc_pov

    def UpdateVJD(self, dev_id: int, pos_ptr) -> bool:
        pos = pos_ptr._obj
        self.updates.append({
            "bDevice": int(pos.bDevice),
            "wAxisX": int(pos.wAxisX),
            "wAxisY": int(pos.wAxisY),
            "wAxisZ": int(pos.wAxisZ),
            "wAxisZRot": int(pos.wAxisZRot),
            "wSlider": int(pos.wSlider),
            "lButtons": int(pos.lButtons),
            "bHats": int(pos.bHats),
            "bHatsEx1": int(pos.bHatsEx1),
        })
        return True


def test_vjoy_struct_size_and_axis_button_pov_mapping() -> None:
    import ctypes
    from server.vjoy_wheel import (
        JOYSTICK_POSITION_V2,
        POV_NEUTRAL,
        map_dpad_to_cont_pov,
        map_dpad_to_disc_pov,
        map_signed_axis,
        map_unsigned_axis,
        map_xinput_buttons_to_vjoy,
    )

    assert ctypes.sizeof(JOYSTICK_POSITION_V2) == 108
    assert POV_NEUTRAL == 0xFFFFFFFF

    assert map_signed_axis(-1.0, 1, 32768) == 1
    assert map_signed_axis(1.0, 1, 32768) == 32768
    assert map_signed_axis(0.0, 1, 32768) == 16384

    assert map_unsigned_axis(0.0, 1, 32768) == 1
    assert map_unsigned_axis(1.0, 1, 32768) == 32768
    assert map_unsigned_axis(0.5, 1, 32768) == 16384

    assert map_xinput_buttons_to_vjoy(0x1000 | 0x2000 | 0x0200, 16) == ((1 << 0) | (1 << 1) | (1 << 5))
    assert map_xinput_buttons_to_vjoy(0x0008, 10) == 0  # button 14 exceeds limit=10

    assert map_dpad_to_cont_pov(0) == POV_NEUTRAL
    assert map_dpad_to_cont_pov(0x0001) == 0
    assert map_dpad_to_cont_pov(0x0001 | 0x0008) == 4500
    assert map_dpad_to_cont_pov(0x0002) == 18000
    assert map_dpad_to_disc_pov(0) == POV_NEUTRAL
    assert map_dpad_to_disc_pov(0x0004) == 3


def test_vjoy_wheel_update_and_brake_fallback(tmp_path, monkeypatch) -> None:
    from server import vjoy_wheel
    from server.vjoy_wheel import HID_USAGE_RZ, HID_USAGE_X, HID_USAGE_Y, POV_NEUTRAL, VJoyWheel

    # 1) X+Y+Z+RZ configured -> brake picks Z only, never double-drives RZ
    fake_xyz = _FakeVJoyDll()
    wheel = VJoyWheel(device_id=1, dll=fake_xyz)
    assert wheel.update(-0.5, 0.8, 0.4, 0x1000 | 0x0008) is True
    last = fake_xyz.updates[-1]
    assert last["bDevice"] == 1
    assert last["wAxisX"] < 16384
    assert last["wAxisY"] > 20000
    assert last["wAxisZ"] > 10000
    assert last["wAxisZRot"] == 0
    assert last["lButtons"] == ((1 << 0) | (1 << 13))
    assert last["bHats"] == 9000
    assert last["bHatsEx1"] == POV_NEUTRAL

    wheel.reset_neutral()
    neutral = fake_xyz.updates[-1]
    assert neutral["wAxisX"] == 16384
    assert neutral["wAxisY"] == 1
    assert neutral["wAxisZ"] == 1
    assert neutral["lButtons"] == 0
    assert neutral["bHats"] == POV_NEUTRAL

    wheel.close()
    assert fake_xyz.relinquish_calls == 1

    # 2) Fallback brake axis RZ when Z is absent
    fake_rz = _FakeVJoyDll(axes={HID_USAGE_X, HID_USAGE_Y, HID_USAGE_RZ})
    wheel_rz = VJoyWheel(device_id=1, dll=fake_rz)
    assert wheel_rz.probe()["brake_axis"] == "RZ"
    assert wheel_rz.update(0.0, 0.5, 0.75, 0) is True
    assert fake_rz.updates[-1]["wAxisZ"] == 0
    assert fake_rz.updates[-1]["wAxisZRot"] > 20000
    wheel_rz.close()

    # 3) Disabled driver & missing DLL
    fake_off = _FakeVJoyDll(enabled=False)
    wheel_off = VJoyWheel(device_id=1, dll=fake_off)
    assert wheel_off.probe()["driver_enabled"] is False
    assert wheel_off.update(0.2, 0.3, 0.0, 0) is False
    assert wheel_off.last_error

    monkeypatch.setattr(vjoy_wheel, "find_vjoy_dll", lambda: None)
    wheel_missing = VJoyWheel(device_id=1, dll_path=tmp_path / "missing.dll")
    assert wheel_missing.probe()["dll_found"] is False
    assert wheel_missing.update(0.2, 0.3, 0.0, 0) is False


def test_vjoy_update_fast_path_skips_reinspection_after_acquire() -> None:
    """60 Hz packets must not re-run the full device inspection once acquired.

    Regression test: _ensure_acquired_locked() used to inspect (~20 native
    calls) on every packet before checking the acquired flag, which caused
    periodic lag spikes on the asyncio loop during vJoy play.
    """
    from server.vjoy_wheel import VJoyWheel

    fake = _FakeVJoyDll()
    axis_exist_calls: list[int] = []
    orig_exist = fake.GetVJDAxisExist

    def counting_exist(dev_id: int, usage: int) -> bool:
        axis_exist_calls.append(usage)
        return orig_exist(dev_id, usage)

    fake.GetVJDAxisExist = counting_exist  # type: ignore[method-assign]
    wheel = VJoyWheel(device_id=1, dll=fake)

    assert wheel.update(0.1, 0.2, 0.0, 0) is True
    calls_after_first = len(axis_exist_calls)
    assert calls_after_first > 0  # first packet acquires + inspects

    assert wheel.update(0.2, 0.3, 0.0, 0) is True
    assert wheel.update(0.3, 0.4, 0.0, 0) is True
    assert len(axis_exist_calls) == calls_after_first  # fast path: no re-inspection

    # probe(max_age_s=...) reuses the cache; a fresh probe re-inspects.
    wheel.probe()  # populate the probe cache
    calls_after_probe = len(axis_exist_calls)
    wheel.probe(max_age_s=60.0)
    assert len(axis_exist_calls) == calls_after_probe
    wheel.probe()
    assert len(axis_exist_calls) > calls_after_probe

    wheel.close()


def test_gamepad_engine_vjoy_xinput_mutual_exclusion_and_persistence(tmp_path, monkeypatch) -> None:
    from server import gamepad_engine
    from server.protocol import GamepadInput, RaceInput
    from server.vjoy_wheel import VJoyWheel

    created_pads: list[object] = []

    class _FakeX360Pad:
        def __init__(self) -> None:
            self.reset_calls = 0
            self.updates = 0
            created_pads.append(self)

        def press_button(self, bit: int) -> None:
            pass

        def release_button(self, bit: int) -> None:
            pass

        def left_joystick_float(self, x_value_float: float, y_value_float: float) -> None:
            pass

        def right_joystick_float(self, x_value_float: float, y_value_float: float) -> None:
            pass

        def left_trigger_float(self, value_float: float) -> None:
            pass

        def right_trigger_float(self, value_float: float) -> None:
            pass

        def reset(self) -> None:
            self.reset_calls += 1

        def update(self) -> None:
            self.updates += 1

    monkeypatch.setattr(gamepad_engine, "vg", type("FakeVG", (), {"VX360Gamepad": _FakeX360Pad}))

    settings_file = tmp_path / "settings.json"
    fake_dll = _FakeVJoyDll()
    wheel = VJoyWheel(device_id=1, dll=fake_dll)
    eng = GamepadEngine(vjoy_wheel=wheel, settings_path=settings_file, default_driver="xinput")

    # Start in Xbox 360 mode
    eng.update_gamepad(GamepadInput(0.5, 0.0, 0.0, 0.0, 0.0, 1.0, 0))
    assert len(created_pads) == 1
    assert eng._pad is not None

    # Switch to vJoy: ViGEm must be unplugged immediately, vJoy acquired, persisted
    st = eng.set_race_driver("vjoy")
    assert st["race_driver"] == "vjoy"
    assert st["active_backend"] == "vjoy"
    assert eng._pad is None
    assert created_pads[0].reset_calls >= 1

    # Race updates drive vJoy only
    before_updates = len(fake_dll.updates)
    eng.update_race(RaceInput(0.25, 0.9, 0.0, 0x1000))
    assert len(fake_dll.updates) > before_updates
    assert len(created_pads) == 1  # No ViGEm respawn

    # If vJoy fails, NEVER silently fall back to plugging in ViGEm
    fake_dll.enabled = False
    fake_dll.acquired = False
    eng.update_race(RaceInput(0.1, 0.5, 0.0, 0))
    assert eng._pad is None
    assert eng.get_live_state()["error"]

    # Gamepad mode relinquishes vJoy and uses ViGEm
    fake_dll.enabled = True
    eng.update_gamepad(GamepadInput(-0.2, 0.0, 0.0, 0.0, 0.5, 0.0, 0))
    assert len(created_pads) == 2
    assert eng.get_live_state()["active_backend"] == "xinput"

    # Persistence: new instance loads "vjoy" from settings.json
    eng2 = GamepadEngine(vjoy_wheel=VJoyWheel(device_id=1, dll=_FakeVJoyDll()), settings_path=settings_file)
    assert eng2.get_live_state()["race_driver"] == "vjoy"
    eng.close()
    eng2.close()


def test_gamepad_engine_virtual_disconnect_suspends_input(tmp_path, monkeypatch) -> None:
    from server import gamepad_engine
    from server.protocol import GamepadInput
    from server.vjoy_wheel import VJoyWheel

    created_pads: list[object] = []

    class _FakeX360Pad:
        def __init__(self) -> None:
            self.updates = 0
            created_pads.append(self)

        def press_button(self, bit: int) -> None:
            pass

        def release_button(self, bit: int) -> None:
            pass

        def left_joystick_float(self, x_value_float: float, y_value_float: float) -> None:
            pass

        def right_joystick_float(self, x_value_float: float, y_value_float: float) -> None:
            pass

        def left_trigger_float(self, value_float: float) -> None:
            pass

        def right_trigger_float(self, value_float: float) -> None:
            pass

        def reset(self) -> None:
            pass

        def update(self) -> None:
            self.updates += 1

    monkeypatch.setattr(gamepad_engine, "vg", type("FakeVG", (), {"VX360Gamepad": _FakeX360Pad}))

    eng = GamepadEngine(
        vjoy_wheel=VJoyWheel(device_id=1, dll=_FakeVJoyDll()),
        settings_path=tmp_path / "settings.json",
        default_driver="xinput",
    )
    try:
        eng.update_gamepad(GamepadInput(0.5, 0.0, 0.0, 0.0, 0.0, 1.0, 0))
        assert len(created_pads) == 1
        assert created_pads[0].updates >= 1

        st = eng.disconnect_virtual()
        assert st["suspended"] is True
        assert eng._pad is None

        # Packets while disconnected must not resurrect the virtual pad.
        eng.update_gamepad(GamepadInput(-0.5, 0.0, 0.0, 0.0, 0.0, 0.0, 0))
        assert eng._pad is None
        assert len(created_pads) == 1

        st = eng.connect_virtual()
        assert st["suspended"] is False
        assert eng._pad is not None
        assert len(created_pads) == 2

        # Switching drivers is an explicit re-link intent.
        eng.disconnect_virtual()
        assert eng.get_live_state()["suspended"] is True
        st = eng.set_race_driver("xinput")
        assert st["suspended"] is False
    finally:
        eng.close()


def test_gamepad_driver_and_axis_test_endpoints(tmp_path, monkeypatch) -> None:
    import time
    from server.vjoy_wheel import VJoyWheel

    fake_dll = _FakeVJoyDll()
    wheel = VJoyWheel(device_id=1, dll=fake_dll)
    rt = VeloDeckRuntime(SessionState(pin="314159", token="tok-vjoy"))
    rt.gamepad.close()
    rt.gamepad = GamepadEngine(vjoy_wheel=wheel, settings_path=tmp_path / "settings.json", default_driver="vjoy")
    monkeypatch.setattr(wheel, "configure_elevated", lambda: (True, "vJoy yapilandirildi"))

    app = create_app(rt)
    local_client = TestClient(app)
    lan_client = TestClient(app, client=("192.168.1.99", 54321))

    try:
        status = local_client.get("/api/status").json()
        gp = status["gamepad"]
        assert gp["race_driver"] == "vjoy"
        assert gp["vjoy"]["dll_found"] is True
        assert gp["vjoy"]["driver_enabled"] is True
        assert gp["bind_helper"]["phase"] == "idle"

        # Invalid driver rejected
        assert local_client.post("/api/gamepad/driver", json={"driver": "invalid"}).status_code == 400

        # Valid driver toggle
        r_x = local_client.post("/api/gamepad/driver", json={"driver": "xinput"})
        assert r_x.status_code == 200
        assert r_x.json()["gamepad"]["race_driver"] == "xinput"

        r_v = local_client.post("/api/gamepad/driver", json={"driver": "vjoy"})
        assert r_v.status_code == 200
        assert r_v.json()["gamepad"]["race_driver"] == "vjoy"

        # vJoy configure endpoint
        r_cfg = local_client.post("/api/gamepad/vjoy/configure")
        assert r_cfg.status_code == 200
        assert r_cfg.json()["ok"] is True

        # Axis test endpoint
        assert local_client.post("/api/gamepad/test-axis", json={"axis": "clutch"}).status_code == 400
        r_test = local_client.post("/api/gamepad/test-axis", json={"axis": "throttle", "delay_sec": 0.05})
        assert r_test.status_code == 200
        assert r_test.json()["ok"] is True

        # Wait briefly for sweep to drive throttle then return to idle
        deadline = time.monotonic() + 3.0
        saw_throttle = False
        while time.monotonic() < deadline:
            if any(u["wAxisY"] > 20000 for u in fake_dll.updates):
                saw_throttle = True
            cur = local_client.get("/api/status").json()["gamepad"]
            if saw_throttle and cur["bind_helper"]["phase"] == "idle":
                break
            time.sleep(0.04)
        assert saw_throttle is True

        # Non-loopback LAN clients blocked
        assert lan_client.post("/api/gamepad/driver", json={"driver": "xinput"}).status_code == 403
        assert lan_client.post("/api/gamepad/vjoy/configure").status_code == 403
        assert lan_client.post("/api/gamepad/test-axis", json={"axis": "steer"}).status_code == 403
    finally:
        rt.shutdown()


def test_custom_curve_pchip_monotonic_and_clamping() -> None:
    from server.custom_presets import DEFAULT_CUSTOM_CURVE, evaluate_custom_curve, sanitize_custom_curve

    # Invalid input falls back to default
    assert sanitize_custom_curve([0.1, 0.2]) == DEFAULT_CUSTOM_CURVE
    assert sanitize_custom_curve([0.1, float("nan"), 0.5, 1.0]) == DEFAULT_CUSTOM_CURVE

    # Non-monotonic input is clamped left-to-right and y4 >= 0.35
    sanitized = sanitize_custom_curve([0.40, 0.20, 0.25, 0.10])
    assert sanitized == [0.4, 0.4, 0.4, 0.4]

    curve = [0.12, 0.34, 0.68, 0.92]
    assert evaluate_custom_curve(0.0, curve) == 0.0
    assert math.isclose(evaluate_custom_curve(0.25, curve), 0.12, abs_tol=1e-4)
    assert math.isclose(evaluate_custom_curve(0.50, curve), 0.34, abs_tol=1e-4)
    assert math.isclose(evaluate_custom_curve(0.75, curve), 0.68, abs_tol=1e-4)
    assert math.isclose(evaluate_custom_curve(1.00, curve), 0.92, abs_tol=1e-4)

    # Monotonic across fine steps
    samples = [evaluate_custom_curve(i / 40.0, curve) for i in range(41)]
    assert all(samples[i] <= samples[i + 1] + 1e-9 for i in range(len(samples) - 1))


def test_custom_race_presets_store_rest_and_ws_sync(tmp_path) -> None:
    from server.custom_presets import CustomRacePresetStore

    store_path = tmp_path / "presets.json"
    rt = VeloDeckRuntime(
        SessionState(pin="776655", token="tok-cp"),
        custom_presets=CustomRacePresetStore(store_path),
    )
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    local_client = TestClient(app)
    lan_client = TestClient(app, client=("192.168.1.99", 54321))

    try:
        # LAN client rejected on new endpoints
        assert lan_client.post("/api/race-presets", json={"name": "Hack"}).status_code == 403
        assert lan_client.delete("/api/race-presets/user_abc").status_code == 403

        with local_client.websocket_connect("/ws/control") as ctrl:
            ctrl.send_json({"type": "auth", "pin": "776655", "device": "Phone", "transport": "wifi"})
            auth_ok = ctrl.receive_json()
            assert auth_ok["custom_race_presets"] == []

            # Save custom preset via REST -> pushed over WS to Android
            res = local_client.post(
                "/api/race-presets",
                json={
                    "name": "Forza GT3",
                    "sensitivity": 1.15,
                    "max_angle": 60,
                    "deadzone": 0.02,
                    "linearity": 1.4,
                    "smoothing": 0.2,
                    "invert": False,
                    "pedal_mode": "analog_up",
                    "layout": "forza",
                    "custom_curve_enabled": True,
                    "custom_curve": [0.12, 0.34, 0.68, 1.0],
                },
            )
            assert res.status_code == 200
            saved = res.json()["preset"]
            pid = saved["id"]
            assert pid.startswith("user_")
            assert saved["custom_curve_enabled"] is True
            assert saved["custom_curve"] == [0.12, 0.34, 0.68, 1.0]

            pushed = ctrl.receive_json()
            assert pushed["type"] == "custom_race_presets"
            assert len(pushed["presets"]) == 1
            assert pushed["presets"][0]["id"] == pid

            # Activate custom preset + curve via race_settings
            rs_resp = local_client.post(
                "/api/race-settings",
                json={"preset": pid, "custom_curve_enabled": True, "custom_curve": [0.15, 0.40, 0.72, 1.0]},
            )
            assert rs_resp.status_code == 200
            assert rs_resp.json()["preset"] == pid
            assert rs_resp.json()["custom_curve"] == [0.15, 0.4, 0.72, 1.0]
            ws_rs = ctrl.receive_json()
            assert ws_rs["preset"] == pid
            assert ws_rs["custom_curve_enabled"] is True

            # Phone sends merge with an offline phone preset -> merged and pushed back
            ctrl.send_json({
                "type": "custom_race_presets",
                "mode": "merge",
                "presets": [
                    {
                        "id": "user_phone01",
                        "name": "Telefon Drift",
                        "sensitivity": 1.3,
                        "custom_curve_enabled": True,
                        "custom_curve": [0.35, 0.65, 0.88, 1.0],
                    }
                ],
            })
            merged_msg = ctrl.receive_json()
            assert merged_msg["type"] == "custom_race_presets"
            assert {p["id"] for p in merged_msg["presets"]} == {pid, "user_phone01"}

            # Delete preset via REST -> synced over WS
            del_resp = local_client.delete(f"/api/race-presets/{pid}")
            assert del_resp.status_code == 200
            assert del_resp.json()["ok"] is True
            del_push = ctrl.receive_json()
            assert [p["id"] for p in del_push["presets"]] == ["user_phone01"]

        # Reload store from disk -> persisted cleanly
        reloaded = CustomRacePresetStore(store_path)
        assert [p["id"] for p in reloaded.list_presets()] == ["user_phone01"]
    finally:
        rt.shutdown()


def test_forza_telemetry_decoder_sled_and_fh5_dash() -> None:
    from server.telemetry_engine import decode_forza_packet

    assert decode_forza_packet(b"\x00" * 100) is None

    # Sled-only packet (232 bytes): vx=20 m/s -> 72.0 km/h
    sled = bytearray(232)
    struct.pack_into("<i", sled, 0, 1)
    struct.pack_into("<3f", sled, 8, 8000.0, 900.0, 6000.0)
    struct.pack_into("<3f", sled, 32, 20.0, 0.0, 0.0)
    struct.pack_into("<4f", sled, 84, 0.1, -1.4, 0.3, 0.2)
    res_sled = decode_forza_packet(bytes(sled))
    assert res_sled is not None
    assert res_sled["is_race_on"] is True
    assert res_sled["rpm"] == 6000
    assert math.isclose(res_sled["rpm_ratio"], 0.75, rel_tol=1e-4)
    assert math.isclose(res_sled["speed_kmh"], 72.0, rel_tol=1e-3)
    assert math.isclose(res_sled["tire_slip"], 1.4, rel_tol=1e-3)

    # FH5 Car Dash packet (324 bytes): dash_off = 244, speed at +12, gear at +75
    fh5 = bytearray(324)
    struct.pack_into("<i", fh5, 0, 1)
    struct.pack_into("<3f", fh5, 8, 9000.0, 1000.0, 4500.0)
    struct.pack_into("<f", fh5, 244 + 12, 50.0)  # 180.0 km/h
    struct.pack_into("<B", fh5, 244 + 75, 4)     # 4th gear
    res_fh5 = decode_forza_packet(bytes(fh5))
    assert res_fh5 is not None
    assert res_fh5["gear"] == "4"
    assert math.isclose(res_fh5["speed_kmh"], 180.0, rel_tol=1e-3)


def test_system_monitor_snapshot() -> None:
    from server.system_monitor import get_system_snapshot

    snap = get_system_snapshot()
    assert 0.0 <= float(snap["cpu_pct"]) <= 100.0
    assert float(snap["ram_total_gb"]) > 0.0
    assert isinstance(snap["top_processes"], list)


def test_updater_semver_and_zip_traversal_guard(tmp_path) -> None:
    import io
    import zipfile
    from server.updater import apply_pc_update, apply_pc_update_archive, is_newer_version, parse_semver

    assert parse_semver("v1.2.10") == (1, 2, 10)
    assert is_newer_version("1.3.0", "1.2.0") is True
    assert is_newer_version("1.2.0", "1.2.0") is False

    # Reject non-GitHub URLs
    ok_url, _ = apply_pc_update("https://evil.example/update.zip", tmp_path)
    assert ok_url is False

    # Reject path traversal in ZIP
    evil_buf = io.BytesIO()
    with zipfile.ZipFile(evil_buf, "w") as zf:
        zf.writestr("../../evil.txt", "boom")
    ok_zip, _ = apply_pc_update_archive(evil_buf.getvalue(), tmp_path)
    assert ok_zip is False

    # Reject touching .venv
    venv_buf = io.BytesIO()
    with zipfile.ZipFile(venv_buf, "w") as zf:
        zf.writestr(".venv/hack.py", "boom")
    ok_venv, _ = apply_pc_update_archive(venv_buf.getvalue(), tmp_path)
    assert ok_venv is False

    # Valid delta update extracts cleanly into server/ and ui/
    good_buf = io.BytesIO()
    with zipfile.ZipFile(good_buf, "w") as zf:
        zf.writestr("server/version.py", 'APP_VERSION = "1.2.1"\n')
        zf.writestr("ui/index.html", "<html></html>")
    ok_good, _ = apply_pc_update_archive(good_buf.getvalue(), tmp_path)
    assert ok_good is True
    assert (tmp_path / "server" / "version.py").read_text(encoding="utf-8").startswith("APP_VERSION")
    assert (tmp_path / "ui" / "index.html").read_text(encoding="utf-8") == "<html></html>"

    # Full Paket.zip extracts pc/* while skipping root APK/launcher files and rejecting evil paths
    paket_dir = tmp_path / "paket_target"
    paket_buf = io.BytesIO()
    with zipfile.ZipFile(paket_buf, "w") as zf:
        zf.writestr("VeloDeck.apk", "APK-BINARY")
        zf.writestr("VeloDeck_Kur.bat", "@echo off")
        zf.writestr("VeloDeck_Baslat.bat", "@echo off")
        zf.writestr("OKU_BENI.txt", "readme")
        zf.writestr("pc/server/version.py", 'APP_VERSION = "1.3.0"\n')
        zf.writestr("pc/ui/app.js", "console.log('ok');")
        zf.writestr("pc/start_velodeck.bat", "@echo off")
    ok_paket, _ = apply_pc_update_archive(paket_buf.getvalue(), paket_dir)
    assert ok_paket is True
    assert (paket_dir / "server" / "version.py").read_text(encoding="utf-8") == 'APP_VERSION = "1.3.0"\n'
    assert (paket_dir / "ui" / "app.js").read_text(encoding="utf-8") == "console.log('ok');"
    assert not (paket_dir / "VeloDeck.apk").exists()

    # Unknown nested executable inside pc/ is still rejected
    bad_nested_buf = io.BytesIO()
    with zipfile.ZipFile(bad_nested_buf, "w") as zf:
        zf.writestr("pc/evil.exe", "MZ")
    ok_bad_nested, _ = apply_pc_update_archive(bad_nested_buf.getvalue(), paket_dir)
    assert ok_bad_nested is False


def test_camera_engine_lazy_preview_and_dropped_frame_counter(monkeypatch) -> None:
    import io
    import threading
    import time
    import types
    from PIL import Image
    from server import camera_engine as cam_mod

    sent_shapes: list[tuple[int, int]] = []
    block_send = threading.Event()
    in_send = threading.Event()

    class _FakeCam:
        def __init__(self, width, height, fps, fmt=None, backend=None):
            self.width = width
            self.height = height

        def send(self, frame):
            sent_shapes.append(frame.shape[:2])
            if not in_send.is_set():
                in_send.set()
                block_send.wait(timeout=1.5)

        def close(self):
            pass

    monkeypatch.setattr(
        cam_mod,
        "pyvirtualcam",
        types.SimpleNamespace(Camera=_FakeCam, PixelFormat=types.SimpleNamespace(RGB="RGB")),
    )
    buf = io.BytesIO()
    Image.new("RGB", (960, 540), color=(40, 120, 200)).save(buf, format="JPEG", quality=85)
    raw_jpg = buf.getvalue()

    eng = cam_mod.CameraEngine()
    try:
        eng.push_jpeg(raw_jpg)
        assert in_send.wait(timeout=1.5)
        # While worker is blocked inside send(), pushing twice overwrites _latest_jpeg once
        eng.push_jpeg(raw_jpg)
        eng.push_jpeg(raw_jpg)
        assert eng.get_stats()["dropped_frames"] >= 1
        block_send.set()
        assert sent_shapes
        preview = eng.get_preview_jpeg()
        assert preview is not None
        preview_img = Image.open(io.BytesIO(preview))
        assert preview_img.width <= 480
    finally:
        block_send.set()
        eng.stop()


def test_stepped_3_pedal_mode_and_custom_pad_mode() -> None:
    from server.custom_presets import VALID_PEDAL_MODES, sanitize_race_profile_fields
    from server.protocol import VALID_MODES

    assert "stepped_3" in VALID_PEDAL_MODES
    assert "custom_pad" in VALID_MODES
    prof = sanitize_race_profile_fields({"pedal_mode": "stepped_3", "sensitivity": 1.1})
    assert prof["pedal_mode"] == "stepped_3"

    rt = VeloDeckRuntime(SessionState(pin="556677", token="tok-cp"))
    stub = _StubGamepadEngine()
    rt.gamepad = stub
    app = create_app(rt)
    client = TestClient(app)
    try:
        with client.websocket_connect("/ws/control") as ctrl:
            ctrl.send_json({"type": "auth", "pin": "556677", "device": "Phone", "transport": "wifi"})
            ctrl.receive_json()
            ctrl.send_json({"type": "mode", "mode": "custom_pad"})
            ctrl.send_json({"type": "ping", "ts": 10})
            ctrl.receive_json()
            assert rt.state.active_mode == "custom_pad"
            resets_before = stub.reset_count
            ctrl.send_json({"type": "mode", "mode": "home"})
            ctrl.send_json({"type": "ping", "ts": 11})
            ctrl.receive_json()
            assert rt.state.active_mode == "home"
            assert stub.reset_count > resets_before
    finally:
        rt.shutdown()


def test_shutdown_timer_allowlist_and_telemetry_endpoint(monkeypatch) -> None:
    from server import input_engine as ie_mod
    from server.input_engine import get_shutdown_timer_status, schedule_shutdown_timer

    monkeypatch.setattr(ie_mod, "IS_WINDOWS", False)
    ok_neg, _ = schedule_shutdown_timer(-1)
    assert ok_neg is False
    ok_big, _ = schedule_shutdown_timer(10081)
    assert ok_big is False

    ok_custom, msg_custom = schedule_shutdown_timer(99)
    assert ok_custom is True
    assert "99" in msg_custom or "1h 39m" in msg_custom
    st = get_shutdown_timer_status()
    assert st["active"] is True
    assert 5900 <= st["remaining_seconds"] <= 5945

    ok_cancel, _ = schedule_shutdown_timer(0)
    assert ok_cancel is True
    assert get_shutdown_timer_status()["active"] is False

    rt = VeloDeckRuntime(SessionState(pin="123456", token="tok-tel"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    client = TestClient(app)
    lan_client = TestClient(app, client=("192.168.1.99", 54321))
    try:
        res = client.post("/api/telemetry/config", json={"enabled": True, "port": 5999})
        assert res.status_code == 200
        assert res.json()["enabled"] is True
        assert res.json()["port"] == 5999

        off = client.post("/api/telemetry/config", json={"enabled": False, "port": 5999})
        assert off.status_code == 200
        assert off.json()["enabled"] is False

        with client.websocket_connect("/ws/control") as ws:
            ws.send_json({"type": "auth", "pin": "123456", "device": "Phone", "transport": "wifi"})
            auth = ws.receive_json()
            assert auth["type"] == "auth_ok"
            assert "shutdown" in auth
            assert "uac_helper_ready" in auth
            ws.send_json({"type": "shutdown_timer", "minutes": 75})
            seen_status = None
            for _ in range(4):
                pkt = ws.receive_json()
                if pkt.get("type") == "shutdown_status":
                    seen_status = pkt
                    break
            assert seen_status is not None
            assert seen_status["active"] is True
            assert seen_status["remaining_seconds"] > 4400
            ws.send_json({"type": "shutdown_status_req"})
            req_reply = None
            for _ in range(4):
                pkt = ws.receive_json()
                if pkt.get("type") == "shutdown_status":
                    req_reply = pkt
                    break
            assert req_reply is not None
            assert req_reply["active"] is True
            ws.send_json({"type": "shutdown_timer", "minutes": 0})
            for _ in range(4):
                pkt = ws.receive_json()
                if pkt.get("type") == "shutdown_status":
                    assert pkt["active"] is False
                    break

        assert lan_client.post("/api/telemetry/config", json={"enabled": True}).status_code == 403
        assert lan_client.get("/api/update/check").status_code == 403
    finally:
        schedule_shutdown_timer(0)
        rt.shutdown()


def test_audio_mixer_grouping_friendly_names_and_endpoints() -> None:
    from server.audio_mixer import friendly_app_name, group_audio_sessions

    assert friendly_app_name("chrome.exe") == "Chrome"
    assert friendly_app_name("discord.exe") == "Discord"
    assert friendly_app_name("", is_system=True) == "System Sounds"

    grouped = group_audio_sessions([
        {"pid": 0, "state": 0, "is_system": True, "exe": "", "volume": 0.9, "muted": False},
        {"pid": 100, "state": 2, "is_system": False, "exe": "old.exe", "volume": 0.5, "muted": False},
        {"pid": 101, "state": 0, "is_system": False, "exe": "chrome.exe", "volume": 0.3, "muted": True},
        {"pid": 102, "state": 1, "is_system": False, "exe": "chrome.exe", "volume": 0.75, "muted": False},
        {"pid": 200, "state": 1, "is_system": False, "exe": "Discord.exe", "volume": 0.8, "muted": False},
    ])
    ids = [s["id"] for s in grouped]
    assert "app:old.exe" not in ids
    assert ids == ["app:chrome.exe", "app:discord.exe", "system"]
    chrome = grouped[0]
    assert chrome["active"] is True
    assert chrome["volume"] == 0.75
    assert chrome["muted"] is False
    assert chrome["pids"] == [101, 102]

    class _StubMixer:
        def __init__(self) -> None:
            self.master_vol = 0.8
            self.master_muted = False
            self.app_vol = 0.6
            self.app_muted = False

        def get_state(self):
            return {
                "available": True,
                "master": {"volume": self.master_vol, "muted": self.master_muted},
                "sessions": [
                    {
                        "id": "app:discord.exe",
                        "name": "Discord",
                        "exe": "Discord.exe",
                        "volume": self.app_vol,
                        "muted": self.app_muted,
                        "active": True,
                        "is_system": False,
                    }
                ],
            }

        def set_master(self, volume=None, muted=None):
            if volume is not None:
                self.master_vol = float(volume)
            if muted is not None:
                self.master_muted = bool(muted)
            return self.get_state()

        def set_app(self, session_id, volume=None, muted=None):
            if session_id == "app:discord.exe":
                if volume is not None:
                    self.app_vol = float(volume)
                if muted is not None:
                    self.app_muted = bool(muted)
            return self.get_state()

    rt = VeloDeckRuntime(SessionState(pin="223344", token="tok-mix"))
    rt.gamepad = _StubGamepadEngine()
    rt.audio_mixer = _StubMixer()
    app = create_app(rt)
    client = TestClient(app)
    lan_client = TestClient(app, client=("192.168.1.99", 54321))
    try:
        assert lan_client.get("/api/audio/sessions").status_code == 403
        res = client.get("/api/audio/sessions")
        assert res.status_code == 200
        assert res.json()["master"]["volume"] == 0.8

        m_res = client.post("/api/audio/master", json={"volume": 0.45, "muted": True})
        assert m_res.status_code == 200
        assert m_res.json()["master"] == {"volume": 0.45, "muted": True}

        with client.websocket_connect("/ws/control") as ctrl:
            ctrl.send_json({"type": "auth", "pin": "223344", "device": "Phone", "transport": "wifi"})
            ctrl.receive_json()
            ctrl.send_json({"type": "audio_set_app", "id": "app:discord.exe", "volume": 0.25, "muted": True})
            msg = ctrl.receive_json()
            assert msg["type"] == "audio_mixer"
            assert msg["data"]["sessions"][0]["volume"] == 0.25
            assert msg["data"]["sessions"][0]["muted"] is True
    finally:
        rt.shutdown()


def test_pedal_steps_sanitization_and_race_settings_sync() -> None:
    from server.custom_presets import DEFAULT_PEDAL_STEPS, sanitize_pedal_steps, sanitize_race_profile_fields

    assert sanitize_pedal_steps([120, 80, 3, 20, 80, 40]) == [20, 40, 80]
    assert sanitize_pedal_steps([50]) == DEFAULT_PEDAL_STEPS
    prof = sanitize_race_profile_fields({"pedal_mode": "stepped_3", "pedal_steps": [10, 35, 70, 100]})
    assert prof["pedal_steps"] == [10, 35, 70, 100]

    rt = VeloDeckRuntime(SessionState(pin="445566", token="tok-ps"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    client = TestClient(app)
    try:
        res = client.post("/api/race-settings", json={"pedal_mode": "stepped_3", "pedal_steps": [15, 45, 75, 100]})
        assert res.status_code == 200
        assert res.json()["pedal_steps"] == [15, 45, 75, 100]
    finally:
        rt.shutdown()


def test_screen_engine_caches_monitors_in_session(monkeypatch) -> None:
    from PIL import Image
    from server import screen_engine as se_mod

    class _FakeGrab:
        def __init__(self, w: int, h: int) -> None:
            self.size = (w, h)
            self.bgra = bytes(w * h * 4)

    class _FakeSct:
        def __init__(self) -> None:
            self.monitor_reads = 0

        @property
        def monitors(self):
            self.monitor_reads += 1
            return [
                {"left": 0, "top": 0, "width": 1920, "height": 1080},
                {"left": 0, "top": 0, "width": 1920, "height": 1080},
            ]

        def grab(self, mon):
            return _FakeGrab(mon["width"], mon["height"])

        def close(self) -> None:
            pass

    fake_sct = _FakeSct()
    monkeypatch.setattr(se_mod, "_open_mss", lambda: fake_sct)
    eng = se_mod.ScreenEngine()
    with eng.open_session() as sess:
        initial_reads = fake_sct.monitor_reads
        for _ in range(5):
            frame = sess.capture_framed_jpeg(1280, 720, 70, 1)
            assert frame is not None and frame[:2] == b"VS"
        # Each frame grabs sct.monitors[idx] once, without re-running _extract_monitors 5 extra times
        assert fake_sct.monitor_reads == initial_reads + 5


def test_autostart_command_registry_and_endpoints(tmp_path, monkeypatch) -> None:
    from server import autostart as auto_mod

    scripts_dir = tmp_path / ".venv" / "Scripts"
    scripts_dir.mkdir(parents=True)
    pyw = scripts_dir / "pythonw.exe"
    pyw.write_bytes(b"")
    cmd = auto_mod.build_autostart_command(minimized=True, pc_dir=tmp_path)
    assert cmd == f'"{pyw.resolve()}" "{(tmp_path / "velodeck.py").resolve()}" --minimized'

    fake_store: dict[str, str] = {}

    class _FakeKey:
        def __init__(self, path: str) -> None:
            self.path = path

        def __enter__(self):
            return self

        def __exit__(self, exc_type, exc, tb) -> None:
            return None

    class _FakeWinreg:
        HKEY_CURRENT_USER = 1
        KEY_READ = 1
        KEY_SET_VALUE = 2
        REG_SZ = 1

        @staticmethod
        def OpenKey(root, path, reserved, access):
            if not fake_store and access == 1:
                raise FileNotFoundError(path)
            return _FakeKey(path)

        @staticmethod
        def CreateKeyEx(root, path, reserved, access):
            return _FakeKey(path)

        @staticmethod
        def QueryValueEx(key, name):
            if name not in fake_store:
                raise FileNotFoundError(name)
            return fake_store[name], 1

        @staticmethod
        def SetValueEx(key, name, reserved, typ, val):
            fake_store[name] = val

        @staticmethod
        def DeleteValue(key, name):
            if name not in fake_store:
                raise FileNotFoundError(name)
            del fake_store[name]

    fake_task = {"exists": False, "highest": False, "command": ""}
    fake_compat = {"flag": False}

    def _fake_query_task():
        return bool(fake_task["exists"]), bool(fake_task["highest"]), str(fake_task["command"])

    def _fake_install_task(minimized: bool = True, pc_dir=None):
        fake_task["exists"] = True
        fake_task["highest"] = True
        fake_task["command"] = f'"{pyw.resolve()}" "{(tmp_path / "velodeck.py").resolve()}" --minimized'
        return True, str(fake_task["command"]), "Scheduled task installed."

    def _fake_remove_task():
        fake_task["exists"] = False
        fake_task["highest"] = False
        fake_task["command"] = ""
        return True, ""

    monkeypatch.setattr(auto_mod, "winreg", _FakeWinreg)
    monkeypatch.setattr(auto_mod, "IS_WINDOWS", True)
    monkeypatch.setattr(auto_mod, "_status_cache", None)
    monkeypatch.setattr(auto_mod, "_status_cache_ts", 0.0)
    monkeypatch.setattr(auto_mod, "_query_scheduled_task", _fake_query_task)
    monkeypatch.setattr(auto_mod, "_install_scheduled_task", _fake_install_task)
    monkeypatch.setattr(auto_mod, "_remove_scheduled_task", _fake_remove_task)
    monkeypatch.setattr(auto_mod, "is_runasadmin_compat_set", lambda target_exe=None: fake_compat["flag"])

    status0 = auto_mod.get_autostart_status()
    assert status0["supported"] is True
    assert status0["enabled"] is False
    assert status0["method"] == "none"
    assert status0["run_as_admin"] is False
    assert status0["runas_compat"] is False
    assert status0["command"] == ""

    xml = auto_mod.build_task_xml(str(pyw.resolve()), "--minimized", str(tmp_path), run_elevated=True)
    assert "HighestAvailable" in xml
    assert "<DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>" in xml
    assert "<StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>" in xml
    assert "<ExecutionTimeLimit>PT0S</ExecutionTimeLimit>" in xml

    rt = VeloDeckRuntime(SessionState(pin="778899", token="tok-auto"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    client = TestClient(app)
    lan_client = TestClient(app, client=("192.168.1.99", 54321))
    try:
        assert lan_client.get("/api/autostart").status_code == 403
        assert lan_client.post("/api/autostart", json={"enabled": True}).status_code == 403

        on_res = client.post("/api/autostart", json={"enabled": True})
        assert on_res.status_code == 200
        assert on_res.json()["ok"] is True
        assert on_res.json()["enabled"] is True
        assert on_res.json()["method"] == "registry"
        assert "--minimized" in on_res.json()["command"]
        assert auto_mod.get_autostart_status()["enabled"] is True

        # Enabling run_as_admin switches to Task Scheduler and clears HKCU\...\Run
        admin_res = client.post("/api/autostart", json={"enabled": True, "run_as_admin": True})
        assert admin_res.status_code == 200
        assert admin_res.json()["ok"] is True
        assert admin_res.json()["method"] == "task"
        assert admin_res.json()["run_as_admin"] is True
        assert fake_task["exists"] is True and fake_task["highest"] is True
        assert auto_mod.VALUE_NAME not in fake_store

        status_res = client.get("/api/status")
        assert status_res.status_code == 200
        assert status_res.json()["autostart"]["enabled"] is True
        assert status_res.json()["autostart"]["method"] == "task"

        off_res = client.post("/api/autostart", json={"enabled": False})
        assert off_res.status_code == 200
        assert off_res.json()["enabled"] is False
        assert off_res.json()["method"] == "none"
        assert auto_mod.get_autostart_status()["enabled"] is False
        assert fake_task["exists"] is False
    finally:
        monkeypatch.setattr(auto_mod, "_status_cache", None)
        monkeypatch.setattr(auto_mod, "_status_cache_ts", 0.0)
        rt.shutdown()


def test_pointer_curve_precision_bypasses_attenuation() -> None:
    from server.input_engine import apply_pointer_curve

    # Normal acceleration attenuates slow 0.5px input below 1x
    nx, _ = apply_pointer_curve(0.5, 0.0, sensitivity=1.0, acceleration=True, precision=False)
    assert nx < 0.45

    # Precision mode keeps 1:1 linear scaling without slow-speed attenuation
    px, py = apply_pointer_curve(0.5, -0.25, sensitivity=1.0, acceleration=True, precision=True)
    assert math.isclose(px, 0.5, rel_tol=1e-5)
    assert math.isclose(py, -0.25, rel_tol=1e-5)


def test_udp_ping_echo_and_ip_binding() -> None:
    from server.app import _UdpControlProtocol
    from server.protocol import PKT_UDP_PING

    state = SessionState(pin="111111", token="tok-ping", udp_key=b"\xaa\xbb\xcc\xdd")
    state.set_connected("Phone", "wifi", client_ip="192.168.1.50")
    rt = VeloDeckRuntime(state)
    rt.gamepad = _StubGamepadEngine()
    sent: list[tuple[bytes, tuple[str, int]]] = []

    class _FakeTransport:
        def sendto(self, data: bytes, addr: tuple[str, int]) -> None:
            sent.append((data, addr))

    proto = _UdpControlProtocol(rt)
    proto.connection_made(_FakeTransport())  # type: ignore[arg-type]
    try:
        ping_pkt = b"\xaa\xbb\xcc\xdd" + struct.pack("<BI", PKT_UDP_PING, 424242)
        proto.datagram_received(ping_pkt, ("192.168.1.99", 50000))
        assert sent == []
        proto.datagram_received(ping_pkt, ("192.168.1.50", 50000))
        assert sent == [(ping_pkt, ("192.168.1.50", 50000))]
    finally:
        rt.shutdown()


def test_screen_session_dirty_frame_skip_and_keyframe(monkeypatch) -> None:
    from server import screen_engine as se_mod

    class _FakeGrab:
        def __init__(self, w: int, h: int, fill: int) -> None:
            self.size = (w, h)
            self.bgra = bytes([fill]) * (w * h * 4)

    class _FakeSct:
        def __init__(self) -> None:
            self.fill = 0

        @property
        def monitors(self):
            return [
                {"left": 0, "top": 0, "width": 640, "height": 360},
                {"left": 0, "top": 0, "width": 640, "height": 360},
            ]

        def grab(self, mon):
            return _FakeGrab(mon["width"], mon["height"], self.fill)

        def close(self) -> None:
            pass

    fake_sct = _FakeSct()
    monkeypatch.setattr(se_mod, "_open_mss", lambda: fake_sct)
    eng = se_mod.ScreenEngine()
    with eng.open_session() as sess:
        first = sess.capture_framed_jpeg(640, 360, 70, 1, skip_unchanged=True)
        assert first is not None and first[:2] == b"VS"
        # Identical frame within keyframe window is skipped
        skipped = sess.capture_framed_jpeg(640, 360, 70, 1, skip_unchanged=True)
        assert skipped is None
        # Pixel change emits immediately
        fake_sct.fill = 120
        changed = sess.capture_framed_jpeg(640, 360, 70, 1, skip_unchanged=True)
        assert changed is not None
        # Force keyframe emits even when pixels are identical
        sess.force_keyframe()
        forced = sess.capture_framed_jpeg(640, 360, 70, 1, skip_unchanged=True)
        assert forced is not None


def test_ws_input_settings_precision_and_screen_ack(monkeypatch) -> None:
    from server import screen_engine as se_mod

    class _FakeGrab:
        def __init__(self, w: int, h: int) -> None:
            self.size = (w, h)
            self.bgra = bytes(w * h * 4)

    class _FakeSct:
        @property
        def monitors(self):
            return [
                {"left": 0, "top": 0, "width": 640, "height": 360},
                {"left": 0, "top": 0, "width": 640, "height": 360},
            ]

        def grab(self, mon):
            return _FakeGrab(mon["width"], mon["height"])

        def close(self) -> None:
            pass

    monkeypatch.setattr(se_mod, "_open_mss", lambda: _FakeSct())
    rt = VeloDeckRuntime(SessionState(pin="556677", token="tok-ack"))
    rt.gamepad = _StubGamepadEngine()
    rt.input.get_cursor_state = lambda _rect: (0.5, 0.5, True)  # type: ignore[method-assign]
    app = create_app(rt)
    client = TestClient(app)
    try:
        with client.websocket_connect("/ws/control") as ws:
            ws.send_json({"type": "auth", "pin": "556677", "device": "Phone"})
            assert ws.receive_json()["type"] == "auth_ok"
            ws.send_json({"type": "input_settings", "precision": True})
            ws.send_json({"type": "ping", "ts": 1})
            assert ws.receive_json()["type"] == "pong"
            assert rt.state.mouse_precision is True

            with client.websocket_connect("/ws/screen?token=tok-ack") as sws:
                sws.send_bytes(b"\x06")
                got_frame = False
                for _ in range(20):
                    pkt = sws.receive_bytes()
                    if pkt[:2] == b"VS":
                        got_frame = True
                        sws.send_bytes(b"\x06")
                        break
                assert got_frame
    finally:
        rt.shutdown()


def test_pc_media_binary_packers_and_rms() -> None:
    from server.pc_media_engine import (
        compute_pcm16_rms,
        pack_pc_audio_chunk,
        pack_pc_camera_frame,
    )

    cam_pkt = pack_pc_camera_frame(b"\xff\xd8\xff", flags=2)
    assert cam_pkt == b"PM\x02\x00\xff\xd8\xff"

    aud_pkt = pack_pc_audio_chunk(b"\x00\x01\x02\x03", sample_rate_hz=24000, peak_0_1=0.5)
    magic, rate_div_100, level_u16 = struct.unpack("<2sHH", aud_pkt[:6])
    assert magic == b"PA"
    assert rate_div_100 == 240
    assert level_u16 == 32768
    assert aud_pkt[6:] == b"\x00\x01\x02\x03"

    assert compute_pcm16_rms(b"\x00\x00" * 16) == 0.0
    loud = struct.pack("<8h", *([16384] * 8))
    rms = compute_pcm16_rms(loud)
    assert 0.9 <= rms <= 1.0


def test_pc_media_permissions_and_ws_guards(tmp_path) -> None:
    import pytest as _pytest
    from starlette.websockets import WebSocketDisconnect
    from server.pc_media_engine import PcMediaEngine

    rt = VeloDeckRuntime(SessionState(pin="123456", token="tok-media"))
    rt.gamepad = _StubGamepadEngine()
    rt.pc_media = PcMediaEngine(settings_path=tmp_path / "pc_media_settings.json")
    app = create_app(rt)
    local_client = TestClient(app)
    lan_client = TestClient(app, client=("192.168.1.99", 54321))
    try:
        assert rt.pc_media.is_allowed() is False
        # Localhost-only guards on control APIs
        assert lan_client.post("/api/pc-media/permission", json={"allowed": True}).status_code == 403
        assert lan_client.post("/api/pc-media/stop", json={}).status_code == 403
        assert lan_client.get("/api/pc-media/outputs").status_code == 403
        assert lan_client.post("/api/pc-media/output", json={"index": -1}).status_code == 403

        # Phone inventory endpoint requires valid token
        assert lan_client.get("/api/pc-media/devices").status_code == 401
        inv_disabled = lan_client.get("/api/pc-media/devices", headers={"x-velodeck-token": "tok-media"})
        assert inv_disabled.status_code == 200
        assert inv_disabled.json()["allowed"] is False
        assert inv_disabled.json()["cameras"] == []

        # Disabled state rejects PC camera & mic WebSockets with 4403
        for ws_path in ("/ws/pc-camera?token=tok-media", "/ws/pc-audio?token=tok-media"):
            with _pytest.raises(WebSocketDisconnect) as exc_info:
                with local_client.websocket_connect(ws_path) as ws:
                    ws.receive_bytes()
            assert exc_info.value.code == 4403

        # Bad token rejects with 4401
        for ws_path in ("/ws/pc-camera?token=wrong", "/ws/phone-mic?token=wrong"):
            with _pytest.raises(WebSocketDisconnect) as exc_info:
                with local_client.websocket_connect(ws_path) as ws:
                    ws.receive_bytes()
            assert exc_info.value.code == 4401

        # Opt-in toggle persists and updates status
        res = local_client.post("/api/pc-media/permission", json={"allowed": True})
        assert res.status_code == 200
        assert res.json()["pc_media"]["allow_remote_media"] is True
        status = local_client.get("/api/status").json()
        assert status["pc_media"]["allow_remote_media"] is True

        # Localhost can toggle back off cleanly
        res_off = local_client.post("/api/pc-media/permission", json={"allowed": False})
        assert res_off.status_code == 200
        assert res_off.json()["pc_media"]["allow_remote_media"] is False
    finally:
        rt.shutdown()


def test_paths_dev_vs_frozen_and_autostart(tmp_path, monkeypatch) -> None:
    import sys as _sys
    from pathlib import Path
    from server import autostart as auto_mod
    from server import paths as paths_mod

    assert paths_mod.is_frozen() is False
    assert paths_mod.install_dir() == Path(__file__).resolve().parents[1]
    assert paths_mod.bundled_ui_dir().is_dir()

    monkeypatch.setenv("LOCALAPPDATA", str(tmp_path / "LocalAppData"))
    assert paths_mod.user_data_dir() == tmp_path / "LocalAppData" / "VeloDeck"

    fake_install = tmp_path / "Prog" / "VeloDeck"
    fake_meipass = fake_install / "_internal"
    (fake_meipass / "ui").mkdir(parents=True)
    monkeypatch.setattr(_sys, "frozen", True, raising=False)
    monkeypatch.setattr(_sys, "_MEIPASS", str(fake_meipass), raising=False)
    monkeypatch.setattr(_sys, "executable", str(fake_install / "VeloDeck.exe"))

    assert paths_mod.is_frozen() is True
    assert paths_mod.install_dir() == fake_install
    assert paths_mod.resource_dir() == fake_meipass
    assert paths_mod.bundled_ui_dir() == fake_meipass / "ui"
    assert auto_mod.build_autostart_command(minimized=True) == f'"{fake_install / "VeloDeck.exe"}" --minimized'


def test_updater_sha256_and_frozen_installer_update(tmp_path, monkeypatch) -> None:
    import hashlib
    import threading
    from server import updater as upd_mod

    payload = b"MZ-fake-velodeck-setup-binary"
    digest = hashlib.sha256(payload).hexdigest()
    sums_text = (
        f"{digest}  VeloDeck-Setup-v2.0.0.exe\n"
        f"{'0' * 64}  VeloDeck.apk\n"
    )
    assert upd_mod.parse_sha256sums(sums_text, "VeloDeck-Setup-v2.0.0.exe") == digest
    assert upd_mod.parse_sha256sums(sums_text, "missing.exe") is None

    sample = tmp_path / "installer.exe"
    sample.write_bytes(payload)
    assert upd_mod.verify_sha256(sample, digest) is True
    assert upd_mod.verify_sha256(sample, "f" * 64) is False

    # Reject non-GitHub or non-.exe URLs
    ok_bad, _ = upd_mod.apply_pc_installer_update("https://evil.example.com/VeloDeck-Setup.exe")
    assert ok_bad is False
    ok_zip, _ = upd_mod.apply_pc_installer_update("https://github.com/kemaladlig/velodeck/releases/download/v2.0.0/VeloDeck.zip")
    assert ok_zip is False

    monkeypatch.setenv("LOCALAPPDATA", str(tmp_path / "LocalAppData"))
    monkeypatch.setattr(upd_mod, "is_frozen", lambda: True)

    release_json = {
        "tag_name": "v2.0.0",
        "html_url": "https://github.com/kemaladlig/velodeck/releases/tag/v2.0.0",
        "body": "Installer release",
        "assets": [
            {
                "name": "VeloDeck-Setup-v2.0.0.exe",
                "browser_download_url": "https://github.com/kemaladlig/velodeck/releases/download/v2.0.0/VeloDeck-Setup-v2.0.0.exe",
            },
            {
                "name": "SHA256SUMS.txt",
                "browser_download_url": "https://github.com/kemaladlig/velodeck/releases/download/v2.0.0/SHA256SUMS.txt",
            },
            {
                "name": "velodeck-2.0.0-paket.zip",
                "browser_download_url": "https://github.com/kemaladlig/velodeck/releases/download/v2.0.0/velodeck-2.0.0-paket.zip",
            },
        ],
    }

    class _FakeResp:
        def __init__(self, url: str, json_data=None, content: bytes = b"", status_code: int = 200) -> None:
            self.url = url
            self._json = json_data
            self.content = content
            self.text = content.decode("utf-8", errors="ignore")
            self.status_code = status_code
            self.headers = {"content-length": str(len(content))}

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def raise_for_status(self) -> None:
            if self.status_code >= 400:
                raise RuntimeError(f"HTTP {self.status_code}")

        def json(self):
            return self._json

        def iter_bytes(self, chunk_size: int = 1024):
            yield self.content

    class _FakeHttpxClient:
        def __init__(self, *args, **kwargs) -> None:
            pass

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def get(self, url: str, headers=None):
            if "api.github.com" in url:
                return _FakeResp(url, json_data=release_json)
            if "SHA256SUMS.txt" in url:
                return _FakeResp(url, content=sums_text.encode("utf-8"))
            raise AssertionError(f"Unexpected GET: {url}")

        def stream(self, method: str, url: str, headers=None):
            return _FakeResp(url, content=payload)

    monkeypatch.setattr(upd_mod.httpx, "Client", _FakeHttpxClient)

    checked = upd_mod.check_latest_release(current_version="1.5.5")
    assert checked["ok"] is True
    assert checked["update_available"] is True
    assert checked["install_mode"] == "exe"
    assert str(checked["pc_update_url"]).endswith("VeloDeck-Setup-v2.0.0.exe")
    assert str(checked["checksums_url"]).endswith("SHA256SUMS.txt")

    launched_cmds: list[list[str]] = []
    monkeypatch.setattr(upd_mod.subprocess, "Popen", lambda cmd, **kwargs: launched_cmds.append(list(cmd)))

    exit_called = threading.Event()
    progress_events: list[dict[str, object]] = []
    target_install = tmp_path / "InstalledApp"
    target_install.mkdir()
    ok, _msg = upd_mod.apply_pc_installer_update(
        str(checked["pc_update_url"]),
        checksums_url=str(checked["checksums_url"]),
        target_dir=target_install,
        on_progress=lambda p: progress_events.append(p),
        on_ready_to_exit=exit_called.set,
    )
    assert ok is True
    assert launched_cmds
    cmd = launched_cmds[0]
    assert "/SILENT" in cmd
    assert "/CLOSEAPPLICATIONS" in cmd
    assert "/RESTARTAPPLICATIONS" in cmd
    assert f"/DIR={target_install.resolve()}" in cmd
    assert any(p.get("state") == "launching" for p in progress_events)
    assert exit_called.wait(timeout=2.0) is True


def test_input_engine_mouse_state_cumulative_drop_recovery_and_buttons(monkeypatch) -> None:
    from server import input_engine as ie_mod
    from server.input_engine import (
        InputEngine,
        MOUSEEVENTF_LEFTDOWN,
        MOUSEEVENTF_LEFTUP,
        MOUSEEVENTF_MOVE,
        MOUSEEVENTF_RIGHTDOWN,
        MOUSEEVENTF_RIGHTUP,
        MOUSEEVENTF_WHEEL,
    )
    from server.protocol import MouseStatePacket

    monkeypatch.setattr(ie_mod, "IS_WINDOWS", False)
    batches: list[list[tuple[int, int, int, int]]] = []
    eng = InputEngine()

    def _fake_send(items, action_label=""):
        batches.append(
            [(int(i.mi.dx), int(i.mi.dy), int(i.mi.mouseData), int(i.mi.dwFlags)) for i in items]
        )
        eng._events_sent += len(items)
        eng._last_action = action_label

    monkeypatch.setattr(eng, "_send", _fake_send)
    try:
        # Packet seq=1 dropped; seq=2 arrives directly -> recovers full cumulative motion + hold + tap + scroll.
        p2 = MouseStatePacket(
            epoch=1,
            seq=2,
            cum_dx10=120,
            cum_dy10=-50,
            cum_sx10=0,
            cum_sy10=10,
            held_mask=0x01,
            left_taps=0,
            right_taps=1,
            middle_taps=0,
        )
        assert eng.apply_mouse_state(p2, sensitivity=1.0, scroll_sensitivity=1.0, natural_scroll=False) is True
        assert len(batches) == 1
        flags = [ev[3] for ev in batches[0]]
        assert flags == [
            MOUSEEVENTF_MOVE,
            MOUSEEVENTF_LEFTDOWN,
            MOUSEEVENTF_RIGHTDOWN,
            MOUSEEVENTF_RIGHTUP,
            MOUSEEVENTF_WHEEL,
        ]
        assert batches[0][0][:2] == (12, -5)
        assert batches[0][4][2] == 120
        assert "left" in eng._held_mouse_buttons

        # Out-of-order / duplicate seq=1 and seq=2 are ignored without double-clicking.
        assert eng.apply_mouse_state(MouseStatePacket(1, 1, 50, 0, 0, 0, 0, 0, 0, 0), sensitivity=1.0) is False
        assert eng.apply_mouse_state(p2, sensitivity=1.0) is False
        assert len(batches) == 1

        # Seq wrap-around (advance through upper half -> 65535 -> 1) + releasing held left button.
        assert eng.apply_mouse_state(MouseStatePacket(1, 30000, 130, -50, 0, 10, 0x01, 0, 1, 0), sensitivity=1.0) is True
        assert eng.apply_mouse_state(MouseStatePacket(1, 60000, 135, -50, 0, 10, 0x01, 0, 1, 0), sensitivity=1.0) is True
        p_wrap1 = MouseStatePacket(1, 65535, 140, -50, 0, 10, 0x01, 0, 1, 0)
        p_wrap2 = MouseStatePacket(1, 1, 160, -50, 0, 10, 0x00, 0, 1, 0)
        assert eng.apply_mouse_state(p_wrap1, sensitivity=1.0) is True
        assert eng.apply_mouse_state(p_wrap2, sensitivity=1.0) is True
        assert batches[-1][0][:2] == (2, 0)
        assert batches[-1][1][3] == MOUSEEVENTF_LEFTUP
        assert "left" not in eng._held_mouse_buttons

        # New epoch resets baseline cleanly without subtracting prior epoch's cumulative counter.
        p_epoch2 = MouseStatePacket(2, 1, 30, 40, 0, 0, 0x00, 1, 0, 0)
        assert eng.apply_mouse_state(p_epoch2, sensitivity=1.0) is True
        assert batches[-1][0][:2] == (3, 4)
        assert [ev[3] for ev in batches[-1][1:]] == [MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP]
    finally:
        eng.close()


def test_udp_mouse_state_and_cursor_push() -> None:
    from server.app import _UdpControlProtocol
    from server.protocol import PKT_MOUSE_STATE, PKT_UDP_PING
    from server.screen_engine import pack_cursor_packet

    state = SessionState(pin="111111", token="tok-u2", udp_key=b"\x11\x22\x33\x44")
    state.set_connected("Phone", "wifi", client_ip="192.168.1.40")
    rt = VeloDeckRuntime(state)
    rt.gamepad = _StubGamepadEngine()
    recorded: list[object] = []
    rt.input.apply_mouse_state = lambda pkt, *_args: recorded.append(pkt) or True  # type: ignore[method-assign]

    sent: list[tuple[bytes, tuple[str, int]]] = []

    class _FakeTransport:
        def sendto(self, data: bytes, addr: tuple[str, int]) -> None:
            sent.append((data, addr))

    proto = _UdpControlProtocol(rt)
    proto.connection_made(_FakeTransport())  # type: ignore[arg-type]
    rt.set_udp_protocol(proto)
    try:
        ping = b"\x11\x22\x33\x44" + struct.pack("<BI", PKT_UDP_PING, 99)
        proto.datagram_received(ping, ("192.168.1.40", 51234))
        assert rt.has_udp_peer() is True

        vc = pack_cursor_packet(0.4, 0.6, True)
        assert rt.send_udp_cursor(vc) is True
        assert sent[-1] == (b"\x11\x22\x33\x44" + vc, ("192.168.1.40", 51234))

        mouse_pkt = b"\x11\x22\x33\x44" + struct.pack("<BBHiihhBBBB", PKT_MOUSE_STATE, 1, 5, 80, -30, 0, 0, 0, 1, 0, 0)
        proto.datagram_received(mouse_pkt, ("192.168.1.40", 51234))
        assert len(recorded) == 1
        assert recorded[0].cum_dx10 == 80  # type: ignore[attr-defined]
        assert recorded[0].left_taps == 1  # type: ignore[attr-defined]
    finally:
        rt.shutdown()


def test_input_engine_mouse_abs_packet_ordering_and_actions(monkeypatch) -> None:
    from server import input_engine as ie_mod
    from server.input_engine import (
        MOUSEEVENTF_ABSOLUTE,
        MOUSEEVENTF_LEFTDOWN,
        MOUSEEVENTF_LEFTUP,
        MOUSEEVENTF_MOVE,
        MOUSEEVENTF_RIGHTDOWN,
        MOUSEEVENTF_RIGHTUP,
        MOUSEEVENTF_VIRTUALDESK,
    )
    from server.protocol import MouseAbsPacket

    monkeypatch.setattr(ie_mod, "IS_WINDOWS", False)
    batches: list[list[tuple[int, int, int]]] = []
    eng = InputEngine()

    def _fake_send(items, action_label=""):
        batches.append([(int(i.mi.dx), int(i.mi.dy), int(i.mi.dwFlags)) for i in items])
        eng._events_sent += len(items)
        eng._last_action = action_label

    monkeypatch.setattr(eng, "_send", _fake_send)
    try:
        move_flag = MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK
        assert eng.apply_mouse_abs_packet(MouseAbsPacket(1, 2, 0.25, 0.5, 1, "down")) is True
        assert [ev[2] for b in batches for ev in b] == [move_flag, MOUSEEVENTF_LEFTDOWN]
        assert "left" in eng._held_mouse_buttons

        # Duplicate / older sequence in same epoch must be dropped.
        assert eng.apply_mouse_abs_packet(MouseAbsPacket(1, 2, 0.1, 0.1, 1, "click")) is False
        assert eng.apply_mouse_abs_packet(MouseAbsPacket(1, 1, 0.1, 0.1, 1, "click")) is False

        batches.clear()
        assert eng.apply_mouse_abs_packet(MouseAbsPacket(1, 3, 0.5, 0.5, 1, "move")) is True
        assert [ev[2] for b in batches for ev in b] == [move_flag]

        batches.clear()
        assert eng.apply_mouse_abs_packet(MouseAbsPacket(1, 4, 0.75, 0.25, 1, "up")) is True
        assert [ev[2] for b in batches for ev in b] == [move_flag, MOUSEEVENTF_LEFTUP]
        assert "left" not in eng._held_mouse_buttons

        # Sequence wrap-around and right_click / new epoch.
        assert eng.apply_mouse_abs_packet(MouseAbsPacket(1, 30000, 0.5, 0.5, 1, "move")) is True
        assert eng.apply_mouse_abs_packet(MouseAbsPacket(1, 60000, 0.5, 0.5, 1, "move")) is True
        assert eng.apply_mouse_abs_packet(MouseAbsPacket(1, 65535, 0.5, 0.5, 1, "move")) is True
        batches.clear()
        assert eng.apply_mouse_abs_packet(MouseAbsPacket(1, 1, 0.6, 0.4, 1, "right_click")) is True
        assert [ev[2] for b in batches for ev in b] == [move_flag, MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP]

        batches.clear()
        assert eng.apply_mouse_abs_packet(MouseAbsPacket(2, 1, 0.5, 0.5, 1, "click")) is True
        assert [ev[2] for b in batches for ev in b] == [move_flag, MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP]
    finally:
        eng.close()


def test_udp_mouse_abs_packet_dispatch() -> None:
    from server.app import _UdpControlProtocol
    from server.protocol import PKT_MOUSE_ABS, PKT_UDP_PING

    state = SessionState(pin="111111", token="tok-u3", udp_key=b"\xAA\xBB\xCC\xDD")
    state.set_connected("Phone", "wifi", client_ip="192.168.1.41")
    rt = VeloDeckRuntime(state)
    rt.gamepad = _StubGamepadEngine()
    recorded: list[object] = []
    rt.input.apply_mouse_abs_packet = lambda pkt, *_args: recorded.append(pkt) or True  # type: ignore[method-assign]

    class _FakeTransport:
        def sendto(self, data: bytes, addr: tuple[str, int]) -> None:
            pass

    proto = _UdpControlProtocol(rt)
    proto.connection_made(_FakeTransport())  # type: ignore[arg-type]
    try:
        proto.datagram_received(b"\xAA\xBB\xCC\xDD" + struct.pack("<BI", PKT_UDP_PING, 7), ("192.168.1.41", 51235))
        abs_pkt = b"\xAA\xBB\xCC\xDD" + struct.pack("<BBHHHBB", PKT_MOUSE_ABS, 2, 11, 32768, 16384, 1, 1)
        proto.datagram_received(abs_pkt, ("192.168.1.41", 51235))
        assert len(recorded) == 1
        assert recorded[0].epoch == 2  # type: ignore[attr-defined]
        assert recorded[0].seq == 11  # type: ignore[attr-defined]
        assert recorded[0].action == "down"  # type: ignore[attr-defined]
    finally:
        rt.shutdown()


def test_screen_session_secure_desktop_recovery(monkeypatch) -> None:
    from server import screen_engine as se_mod

    secure_active = {"value": False}
    grab_fail = {"value": False}
    reopen_count = {"count": 0}

    class _FakeGrab:
        def __init__(self, w: int, h: int, fill: int) -> None:
            self.size = (w, h)
            self.bgra = bytes([fill]) * (w * h * 4)

    class _FakeSct:
        def __init__(self) -> None:
            self.fill = 40

        @property
        def monitors(self):
            return [
                {"left": 0, "top": 0, "width": 640, "height": 360},
                {"left": 0, "top": 0, "width": 640, "height": 360},
            ]

        def grab(self, mon):
            if grab_fail["value"]:
                raise RuntimeError("GDI grab blocked on Winlogon desktop")
            return _FakeGrab(mon["width"], mon["height"], self.fill)

        def close(self) -> None:
            pass

    def _open_fake():
        reopen_count["count"] += 1
        return _FakeSct()

    monkeypatch.setattr(se_mod, "_open_mss", _open_fake)
    monkeypatch.setattr(se_mod, "is_secure_desktop_active", lambda: secure_active["value"])

    eng = se_mod.ScreenEngine()
    with eng.open_session(use_dxcam=False) as sess:
        f1 = sess.capture_framed_jpeg(640, 360, 70, 1, skip_unchanged=True)
        assert f1 is not None and f1[:2] == b"VS"
        assert eng.is_secure_desktop() is False

        # Simulate Windows switching to UAC Secure Desktop.
        secure_active["value"] = True
        grab_fail["value"] = True
        uac_frame = sess.capture_framed_jpeg(640, 360, 70, 1, skip_unchanged=True)
        assert uac_frame is not None and uac_frame[:2] == b"VS"
        assert eng.is_secure_desktop() is True
        assert eng.get_stats()["capture_backend"] == "uac"

        # Immediate next poll under SECURE_HEARTBEAT_S skips duplicate placeholder.
        assert sess.capture_framed_jpeg(640, 360, 70, 1, skip_unchanged=True) is None

        # Simulate user confirming/canceling UAC back to Default desktop.
        reopens_before = reopen_count["count"]
        secure_active["value"] = False
        grab_fail["value"] = False
        resumed = sess.capture_framed_jpeg(640, 360, 70, 1, skip_unchanged=True)
        assert resumed is not None and resumed[:2] == b"VS"
        assert eng.is_secure_desktop() is False
        assert eng.get_stats()["capture_backend"] == "mss"
        assert reopen_count["count"] == reopens_before + 1


def test_input_engine_uipi_clears_on_foreground_change(monkeypatch) -> None:
    from server import input_engine as ie_mod

    state = {"hwnd": 1001, "fg_elevated": False}
    monkeypatch.setattr(ie_mod, "IS_WINDOWS", True)
    monkeypatch.setattr(ie_mod, "is_process_elevated", lambda: False)
    monkeypatch.setattr(ie_mod, "is_foreground_elevated", lambda: state["fg_elevated"])
    monkeypatch.setattr(ie_mod, "_GetForegroundWindow", lambda: state["hwnd"])

    eng = InputEngine.__new__(InputEngine)
    eng._uipi_blocked = True
    eng._uipi_blocked_hwnd = 1001
    eng._last_error = 5

    # Still on the blocked window: remains True even before next SendInput.
    assert eng.check_uipi_blocked() is True

    # User switches to a normal non-elevated window on PC without sending phone input.
    state["hwnd"] = 2002
    assert eng.check_uipi_blocked() is False
    assert eng._uipi_blocked is False
    assert eng._uipi_blocked_hwnd == 0
    assert eng._last_error == 0

    # Focusing another elevated window reports True immediately.
    state["fg_elevated"] = True
    assert eng.check_uipi_blocked() is True


def test_system_audio_pcm_conversion() -> None:
    import struct
    from server.system_audio import convert_pcm_to_mono_i16

    assert convert_pcm_to_mono_i16(b"", 48000, 2, 32, True) == b""
    # 48 kHz stereo float32 (480 frames -> 10 ms) downmixed & downsampled to 24 kHz mono i16 (240 frames)
    samples = []
    for _ in range(480):
        samples.extend([0.5, -0.5])  # cancels to 0.0 mono
    raw_zero = struct.pack(f"<{len(samples)}f", *samples)
    out_zero = convert_pcm_to_mono_i16(raw_zero, 48000, 2, 32, True, target_rate=24000)
    assert len(out_zero) == 240 * 2
    assert all(s == 0 for s in struct.unpack("<240h", out_zero))

    raw_loud = struct.pack("<2f", 0.5, 0.5) * 480
    out_loud = convert_pcm_to_mono_i16(raw_loud, 48000, 2, 32, True, target_rate=24000)
    vals = struct.unpack("<240h", out_loud)
    assert all(16000 <= v <= 16500 for v in vals)

    # 24 kHz mono int16 passthrough
    raw_i16 = struct.pack("<4h", -1234, 0, 1234, 30000)
    out_i16 = convert_pcm_to_mono_i16(raw_i16, 24000, 1, 16, False, target_rate=24000)
    assert len(out_i16) == 8
    out_vals = struct.unpack("<4h", out_i16)
    assert abs(out_vals[0] - (-1234)) <= 1
    assert abs(out_vals[3] - 30000) <= 1


def test_uac_helper_ipc_allowlist_and_endpoints(monkeypatch) -> None:
    import io
    import sys
    from server import uac_helper as uh_mod

    buf = io.BytesIO()
    buf.write(uh_mod.encode_ipc_json({"cmd": "ping", "ok": True}))
    buf.write(uh_mod.encode_ipc_frame(uh_mod.TAG_FRAME, b"VS1234"))
    buf.seek(0)
    tag1, p1 = uh_mod.read_ipc_frame(buf)
    assert tag1 == uh_mod.TAG_JSON and b"ping" in p1
    tag2, p2 = uh_mod.read_ipc_frame(buf)
    assert tag2 == uh_mod.TAG_FRAME and p2 == b"VS1234"
    assert uh_mod.read_ipc_frame(buf) is None

    try:
        uh_mod.encode_ipc_frame(uh_mod.TAG_FRAME, b"x" * (uh_mod.MAX_FRAME_BYTES + 1))
        raise AssertionError("Oversized IPC frame must raise ValueError")
    except ValueError:
        pass

    assert uh_mod.is_client_image_allowed(sys.executable) is True
    assert uh_mod.is_client_image_allowed(r"C:\Windows\Temp\evil.exe") is False

    uh_mod.invalidate_uac_status_cache()
    monkeypatch.setattr(uh_mod, "IS_WINDOWS", True)
    monkeypatch.setattr(uh_mod, "is_process_elevated", lambda: False)
    monkeypatch.setattr(
        uh_mod.autostart,
        "_run_hidden",
        lambda args, timeout=4.0: type("P", (), {"returncode": 1060, "stdout": "FAILED 1060", "stderr": ""})(),
    )
    st = uh_mod.get_uac_service_status()
    assert st["supported"] is True
    assert st["installed"] is False
    assert st["ready"] is False

    rt = VeloDeckRuntime(SessionState(pin="556677", token="tok-uac"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    client = TestClient(app)
    lan_client = TestClient(app, client=("192.168.1.99", 54321))
    try:
        assert lan_client.get("/api/uac-helper").status_code == 403
        assert lan_client.post("/api/uac-helper/install").status_code == 403
        local = client.get("/api/uac-helper")
        assert local.status_code == 200
        assert local.json()["state"] == "not_installed"
    finally:
        uh_mod.invalidate_uac_status_cache()
        rt.shutdown()


def test_screen_audio_ws_requires_valid_token() -> None:
    rt = VeloDeckRuntime(SessionState(pin="112233", token="valid-audio-tok"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    client = TestClient(app)
    try:
        try:
            with client.websocket_connect("/ws/screen-audio?token=wrong-tok"):
                raise AssertionError("Invalid token should close WebSocket with 4401")
        except WebSocketDisconnect as exc:
            assert exc.code == 4401
    finally:
        rt.shutdown()


def test_encode_jpeg_frame_does_not_mutate_dxgi_buffer() -> None:
    import numpy as np
    from server import screen_engine as se_mod

    src = np.full((360, 640, 3), 120, dtype=np.uint8)
    snap = src.copy()

    class _PaintCursor:
        def draw_on_bgr(self, bgr, mon_rect, cursor_state=None, scale_x=1.0, scale_y=1.0) -> None:
            bgr[10:20, 10:20] = (0, 0, 255)

    # Native size (no resize) must copy before drawing
    se_mod._encode_jpeg_frame(
        src, 640, 360, 640, 360, 72, is_bgr=True,
        cursor_renderer=_PaintCursor(), mon_rect=(0, 0, 640, 360),
    )
    assert np.array_equal(src, snap)

    # Downscaled path must resize before drawing (source stays untouched)
    se_mod._encode_jpeg_frame(
        src, 640, 360, 480, 270, 72, is_bgr=True,
        cursor_renderer=_PaintCursor(), mon_rect=(0, 0, 640, 360),
    )
    assert np.array_equal(src, snap)


def test_version_single_source_of_truth() -> None:
    from server.version import APP_VERSION

    rt = VeloDeckRuntime(SessionState(pin="123456", token="tok-ver"))
    rt.gamepad = _StubGamepadEngine()
    app = create_app(rt)
    client = TestClient(app)
    try:
        assert app.version == APP_VERSION
        status = client.get("/api/status")
        assert status.status_code == 200
        assert status.json()["version"] == APP_VERSION
        page = client.get("/")
        assert page.status_code == 200
        assert f'id="app-version-pill">v{APP_VERSION}</span>' in page.text
        assert "v1.5.5" not in page.text
        assert "v—</span>" not in page.text
    finally:
        rt.shutdown()
