"""Wire protocol binary decoders and clamped input models."""

from __future__ import annotations

import struct
from dataclasses import dataclass

PKT_RACE = 0x01
PKT_GAMEPAD = 0x02
PKT_MOUSE_MOVE = 0x03
PKT_UDP_PING = 0x04
PKT_MOUSE_STATE = 0x05
PKT_MOUSE_ABS = 0x07

ABS_ACTION_MAP = ("move", "down", "up", "click", "right_click")

RACE_STRUCT = struct.Struct("<BhHHH")
GAMEPAD_STRUCT = struct.Struct("<BhhhhHHH")
MOUSE_MOVE_STRUCT = struct.Struct("<Bhh")
UDP_PING_STRUCT = struct.Struct("<BI")
MOUSE_STATE_STRUCT = struct.Struct("<BBHiihhBBBB")
MOUSE_ABS_STRUCT = struct.Struct("<BBHHHBB")

VALID_MODES = frozenset({"home", "race", "gamepad", "custom_pad", "touchpad", "camera", "pc_media", "screen", "files", "macros", "monitor", "mixer"})


def clamp_float(value: float, low: float, high: float) -> float:
    if value != value:  # NaN guard
        return 0.0
    return max(low, min(high, float(value)))


def clamp_int(value: int, low: int, high: int) -> int:
    return max(low, min(high, int(value)))


@dataclass(frozen=True)
class RaceInput:
    steer: float
    throttle: float
    brake: float
    buttons: int


@dataclass(frozen=True)
class GamepadInput:
    lx: float
    ly: float
    rx: float
    ry: float
    lt: float
    rt: float
    buttons: int


@dataclass(frozen=True)
class MouseStatePacket:
    epoch: int
    seq: int
    cum_dx10: int
    cum_dy10: int
    cum_sx10: int
    cum_sy10: int
    held_mask: int
    left_taps: int
    right_taps: int
    middle_taps: int


@dataclass(frozen=True)
class MouseAbsPacket:
    epoch: int
    seq: int
    nx: float
    ny: float
    monitor: int
    action: str


def decode_race_packet(data: bytes) -> RaceInput:
    """Decode a 9-byte binary race packet (<BhHHH)."""
    if len(data) != RACE_STRUCT.size:
        raise ValueError(f"Expected {RACE_STRUCT.size} bytes for race packet, got {len(data)}")
    pkt_type, steer_i16, throttle_u16, brake_u16, buttons = RACE_STRUCT.unpack(data)
    if pkt_type != PKT_RACE:
        raise ValueError(f"Invalid race packet tag: {pkt_type:#x}")
    return RaceInput(
        steer=clamp_float(steer_i16 / 32767.0, -1.0, 1.0),
        throttle=clamp_float(throttle_u16 / 65535.0, 0.0, 1.0),
        brake=clamp_float(brake_u16 / 65535.0, 0.0, 1.0),
        buttons=buttons & 0xFFFF,
    )


def decode_gamepad_packet(data: bytes) -> GamepadInput:
    """Decode a 15-byte binary gamepad packet (<BhhhhHHH)."""
    if len(data) != GAMEPAD_STRUCT.size:
        raise ValueError(f"Expected {GAMEPAD_STRUCT.size} bytes for gamepad packet, got {len(data)}")
    pkt_type, lx, ly, rx, ry, lt, rt, buttons = GAMEPAD_STRUCT.unpack(data)
    if pkt_type != PKT_GAMEPAD:
        raise ValueError(f"Invalid gamepad packet tag: {pkt_type:#x}")
    return GamepadInput(
        lx=clamp_float(lx / 32767.0, -1.0, 1.0),
        ly=clamp_float(ly / 32767.0, -1.0, 1.0),
        rx=clamp_float(rx / 32767.0, -1.0, 1.0),
        ry=clamp_float(ry / 32767.0, -1.0, 1.0),
        lt=clamp_float(lt / 65535.0, 0.0, 1.0),
        rt=clamp_float(rt / 65535.0, 0.0, 1.0),
        buttons=buttons & 0xFFFF,
    )


def decode_mouse_move_packet(data: bytes) -> tuple[float, float]:
    """Decode a 5-byte binary relative mouse move packet (<Bhh)."""
    if len(data) != MOUSE_MOVE_STRUCT.size:
        raise ValueError(f"Expected {MOUSE_MOVE_STRUCT.size} bytes for mouse packet, got {len(data)}")
    pkt_type, dx_x10, dy_x10 = MOUSE_MOVE_STRUCT.unpack(data)
    if pkt_type != PKT_MOUSE_MOVE:
        raise ValueError(f"Invalid mouse packet tag: {pkt_type:#x}")
    return clamp_float(dx_x10 / 10.0, -250.0, 250.0), clamp_float(dy_x10 / 10.0, -250.0, 250.0)


def decode_udp_ping_packet(data: bytes) -> int:
    """Decode a 5-byte binary UDP ping probe (<BI) returning its uint32 nonce."""
    if len(data) != UDP_PING_STRUCT.size:
        raise ValueError(f"Expected {UDP_PING_STRUCT.size} bytes for udp ping packet, got {len(data)}")
    pkt_type, nonce = UDP_PING_STRUCT.unpack(data)
    if pkt_type != PKT_UDP_PING:
        raise ValueError(f"Invalid udp ping packet tag: {pkt_type:#x}")
    return int(nonce)


def decode_mouse_state_packet(data: bytes) -> MouseStatePacket:
    """Decode a 20-byte ordered cumulative mouse packet (<BBHiihhBBBB)."""
    if len(data) != MOUSE_STATE_STRUCT.size:
        raise ValueError(f"Expected {MOUSE_STATE_STRUCT.size} bytes for mouse state packet, got {len(data)}")
    (
        pkt_type,
        epoch,
        seq,
        cum_dx10,
        cum_dy10,
        cum_sx10,
        cum_sy10,
        held_mask,
        left_taps,
        right_taps,
        middle_taps,
    ) = MOUSE_STATE_STRUCT.unpack(data)
    if pkt_type != PKT_MOUSE_STATE:
        raise ValueError(f"Invalid mouse state packet tag: {pkt_type:#x}")
    return MouseStatePacket(
        epoch=epoch,
        seq=seq,
        cum_dx10=cum_dx10,
        cum_dy10=cum_dy10,
        cum_sx10=cum_sx10,
        cum_sy10=cum_sy10,
        held_mask=held_mask & 0x07,
        left_taps=left_taps,
        right_taps=right_taps,
        middle_taps=middle_taps,
    )


def decode_mouse_abs_packet(data: bytes) -> MouseAbsPacket:
    """Decode a 10-byte ordered absolute mouse packet (<BBHHHBB)."""
    if len(data) != MOUSE_ABS_STRUCT.size:
        raise ValueError(f"Expected {MOUSE_ABS_STRUCT.size} bytes for mouse abs packet, got {len(data)}")
    pkt_type, epoch, seq, nx_u16, ny_u16, monitor, action_id = MOUSE_ABS_STRUCT.unpack(data)
    if pkt_type != PKT_MOUSE_ABS:
        raise ValueError(f"Invalid mouse abs packet tag: {pkt_type:#x}")
    if action_id >= len(ABS_ACTION_MAP):
        raise ValueError(f"Invalid mouse abs action id: {action_id}")
    return MouseAbsPacket(
        epoch=epoch,
        seq=seq,
        nx=clamp_float(nx_u16 / 65535.0, 0.0, 1.0),
        ny=clamp_float(ny_u16 / 65535.0, 0.0, 1.0),
        monitor=max(1, int(monitor)),
        action=ABS_ACTION_MAP[action_id],
    )


def wrap_diff_u16(new_val: int, old_val: int) -> int:
    """Return unsigned modular difference mod 65536."""
    return (new_val - old_val) & 0xFFFF


def wrap_diff_i16(new_val: int, old_val: int) -> int:
    """Return signed modular difference for wrapping 16-bit counters."""
    diff = (new_val - old_val) & 0xFFFF
    return diff - 65536 if diff >= 32768 else diff


def wrap_diff_i32(new_val: int, old_val: int) -> int:
    """Return signed modular difference for wrapping 32-bit counters."""
    diff = (new_val - old_val) & 0xFFFFFFFF
    return diff - 0x100000000 if diff >= 0x80000000 else diff


def wrap_diff_u8(new_val: int, old_val: int) -> int:
    """Return unsigned modular difference mod 256."""
    return (new_val - old_val) & 0xFF


def parse_race_json(msg: dict[str, object]) -> RaceInput:
    return RaceInput(
        steer=clamp_float(float(msg.get("steer", 0.0)), -1.0, 1.0),
        throttle=clamp_float(float(msg.get("throttle", 0.0)), 0.0, 1.0),
        brake=clamp_float(float(msg.get("brake", 0.0)), 0.0, 1.0),
        buttons=clamp_int(int(msg.get("buttons", 0)), 0, 0xFFFF),
    )


def parse_gamepad_json(msg: dict[str, object]) -> GamepadInput:
    return GamepadInput(
        lx=clamp_float(float(msg.get("lx", 0.0)), -1.0, 1.0),
        ly=clamp_float(float(msg.get("ly", 0.0)), -1.0, 1.0),
        rx=clamp_float(float(msg.get("rx", 0.0)), -1.0, 1.0),
        ry=clamp_float(float(msg.get("ry", 0.0)), -1.0, 1.0),
        lt=clamp_float(float(msg.get("lt", 0.0)), 0.0, 1.0),
        rt=clamp_float(float(msg.get("rt", 0.0)), 0.0, 1.0),
        buttons=clamp_int(int(msg.get("buttons", 0)), 0, 0xFFFF),
    )
