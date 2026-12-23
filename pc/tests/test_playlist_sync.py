"""Tests for YouTube playlist & single-track sync engine and REST endpoints."""

from __future__ import annotations

import sys
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

PC_DIR = Path(__file__).resolve().parents[1]
if str(PC_DIR) not in sys.path:
    sys.path.insert(0, str(PC_DIR))

from server.app import VeloDeckRuntime, create_app
from server.config import SessionState
from server.custom_presets import CustomRacePresetStore
from server.paired_devices import PairedDeviceStore
from server.playlist_sync import (
    PlaylistStore,
    PlaylistSyncManager,
    _cleanup_new_artifacts,
    _parse_progress_line,
    build_scan_report,
    compute_phone_sync_plan,
    extract_youtube_id,
    format_track_filename,
    normalize_phone_dir,
    normalize_title,
    parse_youtube_url,
    reorder_local_files,
    strip_index_prefix,
    validate_local_dir,
    write_m3u8_file,
)


def _write_fake_mp3(path: Path, video_id: str | None = None, tail: bool = False) -> Path:
    path.parent.mkdir(parents=True, exist_ok=True)
    marker = f"https://www.youtube.com/watch?v={video_id}".encode("ascii") if video_id else b"no-url-here"
    if tail and video_id:
        path.write_bytes(b"ID3" + (b"\x00" * 300_000) + marker)
    else:
        path.write_bytes(b"ID3\x03\x00" + marker + (b"\x00" * 64))
    return path


def _make_app(tmp_path: Path) -> TestClient:
    rt = VeloDeckRuntime(
        state=SessionState(udp_port=-1),
        paired_devices=PairedDeviceStore(tmp_path / "devices.json"),
        custom_presets=CustomRacePresetStore(tmp_path / "presets.json"),
    )
    rt.playlist = PlaylistSyncManager(store=PlaylistStore(tmp_path / "playlists.json"))
    app = create_app(rt)
    return TestClient(app)


def test_parse_youtube_url_variants() -> None:
    pl = parse_youtube_url(
        "https://www.youtube.com/watch?v=abcDEF12345&list=PLTestPlaylistId1234567890",
        mode="playlist",
    )
    assert pl == {
        "kind": "playlist",
        "id": "PLTestPlaylistId1234567890",
        "url": "https://www.youtube.com/playlist?list=PLTestPlaylistId1234567890",
    }

    tr = parse_youtube_url(
        "https://www.youtube.com/watch?v=abcDEF12345&list=PLTestPlaylistId1234567890",
        mode="track",
    )
    assert tr == {
        "kind": "track",
        "id": "abcDEF12345",
        "url": "https://www.youtube.com/watch?v=abcDEF12345",
    }

    short = parse_youtube_url("https://youtu.be/xyz98765432?si=abc", mode="auto")
    assert short["kind"] == "track"
    assert short["id"] == "xyz98765432"

    music = parse_youtube_url("https://music.youtube.com/playlist?list=OLAK5uy_abc1234567", mode="auto")
    assert music["kind"] == "playlist"

    with pytest.raises(ValueError):
        parse_youtube_url("https://evil.example/playlist?list=PLTestPlaylistId1234567890")
    with pytest.raises(ValueError):
        parse_youtube_url("--exec=calc.exe")
    with pytest.raises(ValueError):
        parse_youtube_url("https://www.youtube.com/watch?v=abcDEF12345", mode="playlist")
    with pytest.raises(ValueError):
        parse_youtube_url("https://www.youtube.com/playlist?list=PLTestPlaylistId1234567890", mode="track")


def test_normalize_phone_dir_and_local_dir(tmp_path: Path) -> None:
    assert normalize_phone_dir("Music/fav") == "/storage/emulated/0/Music/fav"
    assert normalize_phone_dir("/storage/emulated/0/Music/fav/") == "/storage/emulated/0/Music/fav"
    with pytest.raises(ValueError):
        normalize_phone_dir("/storage/emulated/0/../system")
    with pytest.raises(ValueError):
        normalize_phone_dir("/data/data/com.android")
    with pytest.raises(ValueError):
        validate_local_dir(r"\\server\share\music")
    assert validate_local_dir(str(tmp_path)) == tmp_path.resolve()


def test_extract_youtube_id_head_and_tail(tmp_path: Path) -> None:
    f_head = _write_fake_mp3(tmp_path / "01 - Song.mp3", "abcDEF12345")
    f_tail = _write_fake_mp3(tmp_path / "02 - Tail.m4a", "xyz98765432", tail=True)
    f_none = _write_fake_mp3(tmp_path / "03 - Plain.mp3", None)
    assert extract_youtube_id(f_head) == "abcDEF12345"
    assert extract_youtube_id(f_tail) == "xyz98765432"
    assert extract_youtube_id(f_none) is None


def test_title_normalization_and_prefix_stripping() -> None:
    assert strip_index_prefix("01 - Song Name.mp3") == "Song Name.mp3"
    assert strip_index_prefix("NA - Nebi Demir.mp3") == "Nebi Demir.mp3"
    assert normalize_title("01 - İmkansızım (Official Music Video).mp3", is_filename=True) == "imkansizim"
    assert normalize_title("Imkansizim [Lyrics]", is_filename=False) == "imkansizim"


def test_build_scan_report_and_padding(tmp_path: Path) -> None:
    _write_fake_mp3(tmp_path / "02 - Alpha.mp3", "aaaaaaaaaaa")
    _write_fake_mp3(tmp_path / "NA - Alpha.mp3", "aaaaaaaaaaa")
    _write_fake_mp3(tmp_path / "Beta (Official Video).mp3", None)
    _write_fake_mp3(tmp_path / "99 - Old Extra.mp3", "zzzzzzzzzzz")

    entries = [
        {"id": "aaaaaaaaaaa", "title": "Alpha", "url": "https://www.youtube.com/watch?v=aaaaaaaaaaa"},
        {"id": "bbbbbbbbbbb", "title": "Beta", "url": "https://www.youtube.com/watch?v=bbbbbbbbbbb"},
        {"id": "ccccccccccc", "title": "Gamma", "url": "https://www.youtube.com/watch?v=ccccccccccc"},
        {"id": "ddddddddddd", "title": "[Deleted video]", "url": ""},
    ]
    report = build_scan_report({"title": "fav", "id": "PL123", "entries": entries}, tmp_path, sync_order=True)
    assert report["matched_count"] == 2
    assert report["missing_count"] == 1
    assert report["unavailable_count"] == 1
    assert report["duplicate_count"] == 1
    assert report["extra_count"] == 1
    assert report["order_mismatch_count"] == 2
    assert report["items"][0]["matched_file"] == "02 - Alpha.mp3"
    assert report["items"][0]["target_name"] == "01 - Alpha.mp3"
    assert report["items"][1]["matched_by"] == "title"
    assert report["items"][2]["id"] == "ccccccccccc"
    assert report["items"][2]["status"] == "missing"

    assert format_track_filename(9, "Test", ".mp3", 3) == "009 - Test.mp3"
    assert format_track_filename(107, "001 - Test: Song?", ".mp3", 3) == "107 - Test_ Song_.mp3"
    assert (
        format_track_filename(2, "FIKI - OCHITE TI KAFYAVI / Фики - Очите ти кафяви", ".mp3", 3)
        == "002 - FIKI - OCHITE TI KAFYAVI _ Фики - Очите ти кафяви.mp3"
    )


def test_reorder_local_files_swaps_without_collision(tmp_path: Path) -> None:
    f1 = _write_fake_mp3(tmp_path / "01 - Alpha.mp3", "aaaaaaaaaaa")
    f2 = _write_fake_mp3(tmp_path / "02 - Beta.mp3", "bbbbbbbbbbb")
    f3 = _write_fake_mp3(tmp_path / "03 - Keep.mp3", "ccccccccccc")
    res = reorder_local_files(
        tmp_path,
        [
            (f1.name, "02 - Alpha.mp3"),
            (f2.name, "01 - Beta.mp3"),
        ],
    )
    assert res == {"ok": True, "renamed": 2, "error": ""}
    assert extract_youtube_id(tmp_path / "02 - Alpha.mp3") == "aaaaaaaaaaa"
    assert extract_youtube_id(tmp_path / "01 - Beta.mp3") == "bbbbbbbbbbb"
    assert f3.exists()


def test_write_m3u8_and_phone_sync_plan(tmp_path: Path) -> None:
    _write_fake_mp3(tmp_path / "001 - New Song.mp3", "11111111111")
    _write_fake_mp3(tmp_path / "002 - Exact Song.mp3", "22222222222")
    _write_fake_mp3(tmp_path / "003 - Moved Song.mp3", "33333333333")
    m3u = write_m3u8_file(tmp_path, "fav", ["001 - New Song.mp3", "002 - Exact Song.mp3", "003 - Moved Song.mp3"])
    assert m3u.read_text(encoding="utf-8").splitlines()[0] == "#EXTM3U"

    phone_entries = [
        {"name": "002 - Exact Song.mp3", "is_dir": False},
        {"name": "15 - Moved Song.mp3", "is_dir": False},
    ]
    plan_skip = compute_phone_sync_plan(tmp_path, phone_entries, skip_renamed_matches=True, m3u8_name=m3u.name)
    assert [x["name"] for x in plan_skip["to_push"]] == ["001 - New Song.mp3", "fav.m3u8"]
    assert plan_skip["already_exact_count"] == 1
    assert plan_skip["renamed_conflict_count"] == 1

    plan_include = compute_phone_sync_plan(tmp_path, phone_entries, skip_renamed_matches=False, m3u8_name=m3u.name)
    assert [x["name"] for x in plan_include["to_push"]] == [
        "001 - New Song.mp3",
        "003 - Moved Song.mp3",
        "fav.m3u8",
    ]

    # Duplicate YouTube ID on PC should never push both copies, and matching subfolder is flagged.
    _write_fake_mp3(tmp_path / "NA - New Song.mp3", "11111111111")
    plan_dedup = compute_phone_sync_plan(
        tmp_path,
        [{"name": tmp_path.name, "is_dir": True}],
        skip_renamed_matches=True,
    )
    assert plan_dedup["skipped_local_dupe_count"] == 1
    assert plan_dedup["matching_subfolder"] == tmp_path.name
    assert [x["name"] for x in plan_dedup["to_push"]] == [
        "001 - New Song.mp3",
        "002 - Exact Song.mp3",
        "003 - Moved Song.mp3",
    ]


def test_playlist_api_crud_and_guards(tmp_path: Path) -> None:
    music_dir = tmp_path / "Music" / "fav"
    music_dir.mkdir(parents=True)
    client = _make_app(tmp_path)

    resp = client.get("/api/playlist/status")
    assert resp.status_code == 200
    assert resp.json()["profiles"] == []

    bad = client.post(
        "/api/playlist/profiles",
        json={"name": "Bad", "url": "https://example.com/list", "local_dir": str(music_dir)},
    )
    assert bad.status_code == 400

    saved = client.post(
        "/api/playlist/profiles",
        json={
            "name": "fav",
            "url": "https://www.youtube.com/watch?v=abcDEF12345&list=PLTestPlaylistId1234567890",
            "local_dir": str(music_dir),
            "phone_dir": "Music/fav",
        },
    )
    assert saved.status_code == 200
    prof = saved.json()["profile"]
    assert prof["url"] == "https://www.youtube.com/playlist?list=PLTestPlaylistId1234567890"
    assert prof["phone_dir"] == "/storage/emulated/0/Music/fav"

    bad_track = client.post(
        "/api/playlist/add-track",
        json={"url": "https://www.youtube.com/playlist?list=PLTestPlaylistId1234567890", "local_dir": str(music_dir)},
    )
    assert bad_track.status_code == 400

    no_phone = client.post("/api/playlist/phone-preview", json={"id": prof["id"]})
    assert no_phone.status_code == 409

    forbid = client.get("/api/playlist/status", headers={"origin": "https://evil.example"})
    assert forbid.status_code == 403

    deleted = client.delete(f"/api/playlist/profiles/{prof['id']}")
    assert deleted.status_code == 200
    assert deleted.json()["status"]["profiles"] == []


def test_parse_progress_line_and_artifact_cleanup(tmp_path: Path) -> None:
    assert _parse_progress_line("VDPROG|500|1000|NA| 50.0%| 2.40MiB/s|00:05") == (50.0, "2.40MiB/s", "00:05")
    assert _parse_progress_line("VDPROG|250|NA|1000|NA|Unknown B/s|Unknown") == (25.0, "", "")
    assert _parse_progress_line("VDPROG|0|NA|NA|NA|NA|NA") == (None, "", "")
    assert _parse_progress_line("[download] 100%") is None

    keep_jpg = tmp_path / "existing.jpg"
    keep_mp3 = tmp_path / "song.mp3"
    keep_jpg.write_bytes(b"old")
    keep_mp3.write_bytes(b"audio")
    before = {p.name for p in tmp_path.iterdir()}

    orphan_jpg = tmp_path / "002 - Failed.jpg"
    orphan_part = tmp_path / "002 - Failed.webm.part"
    new_mp3 = tmp_path / "003 - Good.mp3"
    orphan_jpg.write_bytes(b"thumb")
    orphan_part.write_bytes(b"partial")
    new_mp3.write_bytes(b"ok")

    _cleanup_new_artifacts(tmp_path, before)
    assert keep_jpg.exists()
    assert keep_mp3.exists()
    assert new_mp3.exists()
    assert not orphan_jpg.exists()
    assert not orphan_part.exists()


def test_playlist_status_phone_push_live_progress(tmp_path: Path) -> None:
    rt = VeloDeckRuntime(
        state=SessionState(udp_port=-1),
        paired_devices=PairedDeviceStore(tmp_path / "devices.json"),
        custom_presets=CustomRacePresetStore(tmp_path / "presets.json"),
    )
    rt.playlist = PlaylistSyncManager(store=PlaylistStore(tmp_path / "playlists.json"))
    assert rt.playlist.begin_external_job("phone_push", "pl_1", 4, "Sending (2/4)...")
    rt.playlist.update_external_job(done_count=1, total_count=4)
    rt.phone_transfer_status = {
        "active": True,
        "direction": "push",
        "name": "track2.mp3",
        "bytes_done": 500,
        "total_bytes": 1000,
    }
    client = TestClient(create_app(rt))
    job = client.get("/api/playlist/status").json()["job"]
    assert job["track_percent"] == 50.0
    assert job["percent"] == 37.5
    assert job["stage"] == "Sending to phone..."
