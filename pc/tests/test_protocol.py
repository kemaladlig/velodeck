"""Unit tests for VeloDeck binary and JSON wire protocol."""

from __future__ import annotations

import math
import struct

import pytest

from server.protocol import (
    PKT_GAMEPAD,
    PKT_MOUSE_MOVE,
    PKT_RACE,
    PKT_UDP_PING,
    decode_gamepad_packet,
    decode_mouse_move_packet,
    decode_race_packet,
    decode_udp_ping_packet,
    parse_gamepad_json,
    parse_race_json,
)


def test_decode_race_packet_roundtrip() -> None:
    raw = struct.pack("<BhHHH", PKT_RACE, 16384, 65535, 32768, 0x1100)
    pkt = decode_race_packet(raw)
    assert math.isclose(pkt.steer, 16384 / 32767.0, rel_tol=1e-4)
    assert math.isclose(pkt.throttle, 1.0, rel_tol=1e-4)
    assert math.isclose(pkt.brake, 32768 / 65535.0, rel_tol=1e-4)
    assert pkt.buttons == 0x1100


def test_decode_race_packet_negative_clamped() -> None:
    raw = struct.pack("<BhHHH", PKT_RACE, -32768, 0, 0, 0)
    pkt = decode_race_packet(raw)
    assert pkt.steer == -1.0
    assert pkt.throttle == 0.0
    assert pkt.brake == 0.0


def test_decode_race_packet_invalid_length_and_tag() -> None:
    with pytest.raises(ValueError):
        decode_race_packet(b"\x01\x00")
    bad_tag = struct.pack("<BhHHH", 0x7F, 0, 0, 0, 0)
    with pytest.raises(ValueError):
        decode_race_packet(bad_tag)


def test_decode_gamepad_packet_roundtrip() -> None:
    raw = struct.pack("<BhhhhHHH", PKT_GAMEPAD, -32767, 32767, 0, -16384, 65535, 0, 0x9010)
    pkt = decode_gamepad_packet(raw)
    assert pkt.lx == -1.0
    assert pkt.ly == 1.0
    assert pkt.rx == 0.0
    assert math.isclose(pkt.ry, -16384 / 32767.0, rel_tol=1e-4)
    assert pkt.lt == 1.0
    assert pkt.rt == 0.0
    assert pkt.buttons == 0x9010


def test_parse_json_clamps_extremes_and_nan() -> None:
    r = parse_race_json({"steer": float("nan"), "throttle": 5.0, "brake": -2.0, "buttons": 999999})
    assert r.steer == 0.0
    assert r.throttle == 1.0
    assert r.brake == 0.0
    assert r.buttons == 0xFFFF

    g = parse_gamepad_json({"lx": -9.0, "ly": 9.0, "lt": 2.0, "rt": -1.0, "buttons": -5})
    assert g.lx == -1.0
    assert g.ly == 1.0
    assert g.lt == 1.0
    assert g.rt == 0.0
    assert g.buttons == 0


def test_decode_mouse_move_packet() -> None:
    raw = struct.pack("<Bhh", PKT_MOUSE_MOVE, 125, -45)
    dx, dy = decode_mouse_move_packet(raw)
    assert math.isclose(dx, 12.5, rel_tol=1e-4)
    assert math.isclose(dy, -4.5, rel_tol=1e-4)

    with pytest.raises(ValueError):
        decode_mouse_move_packet(b"\x03\x00")


def test_decode_udp_ping_packet() -> None:
    raw = struct.pack("<BI", PKT_UDP_PING, 0x1234ABCD)
    assert decode_udp_ping_packet(raw) == 0x1234ABCD
    with pytest.raises(ValueError):
        decode_udp_ping_packet(b"\x04\x00")
    with pytest.raises(ValueError):
        decode_udp_ping_packet(struct.pack("<BI", 0x99, 1))
