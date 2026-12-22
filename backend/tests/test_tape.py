"""The tape decoder against the vectors the ring's C code is tested with (fw/test_tape_c.py). No compiler needed."""
import json
import struct
from binascii import crc_hqx
from pathlib import Path

import pytest

from app.tape import Damage, Record, crc8, date, decode

VECTORS = json.loads((Path(__file__).parents[2] / "fw/tape_vectors.json").read_text())
FRAMES = {v["name"]: v for v in VECTORS["frames"]}


def frame(kind: int, time: int, payload: bytes) -> bytes:
    b = struct.pack("<BBH", kind, len(payload), time) + payload
    return b + bytes([crc8(b)])


def sector(number: int, boot: int, uptime: int, *frames: bytes) -> bytes:
    h = struct.pack("<HBBIHI", 0x7AC1, 1, 0, number, boot, uptime)
    return (h + struct.pack("<H", crc_hqx(h, 0xFFFF)) + b"".join(frames)).ljust(4096, b"\xff")


def boot(number: int, time: int = 0, utc: int = 0) -> bytes:
    return frame(1, time, struct.pack("<BHHBIH", 0, 1, 4000, bool(utc), utc, number))


def clock(uptime: int, utc: int) -> bytes:
    return frame(2, uptime, struct.pack("<IHhIH", utc, 0, 0, uptime, 0))


STATUS = bytes(8)


@pytest.mark.parametrize("v", FRAMES.values(), ids=lambda v: v["name"])
def test_frame(v: dict) -> None:
    tape = decode(sector(0, 0, 0, bytes.fromhex(v["bytes"])))
    r, = tape.records
    fields = r.fields | ({"payload": r.fields["payload"].hex()} if r.type == "UNKNOWN" else {})
    assert (r.pos, r.type, r.time, fields, tape.damage) == (16, v["type"], v["time"], v["fields"], [])


@pytest.mark.parametrize("v", VECTORS["tapes"], ids=lambda v: v["name"])
def test_tape(v: dict) -> None:
    *full, head = [bytes.fromhex(s) for s in v["sectors"]]
    tape = decode(b"".join(s.ljust(4096, b"\xff") for s in full) + head)
    assert [[r.pos, r.type, r.boot, r.uptime, r.utc, r.approx] for r in date(tape.records)] == v["records"]
    assert tape.damage == [Damage(*d) for d in v["damage"]]


def test_sectors_in_any_order_twice_and_blank() -> None:
    a, b = sector(12, 5, 0, frame(3, 1, STATUS)), sector(13, 5, 100, frame(3, 2, STATUS))
    tape = decode(b + b"\xff" * 4096 + a + bytes(4096) + b)
    assert [(r.pos, r.uptime) for r in tape.records] == [(12 * 4096 + 16, 1), (13 * 4096 + 16, 102)]
    assert tape.damage == [Damage(None, 4096)]


def test_every_flipped_bit_costs_at_most_its_page() -> None:
    page = [frame(0x10, t, bytes(range(96))) for t in (1, 2)]
    good = sector(0, 5, 0, *page, b"\0", b"\xff" * 37, *page, b"\0", b"\xff" * 53, frame(3, 9, STATUS))
    whole = decode(good).records
    assert [r.time for r in whole] == [1, 2, 1, 2, 9]
    for bit in range(256 * 8, 512 * 8):
        data = bytearray(good)
        data[bit // 8] ^= 1 << bit % 8
        got = decode(bytes(data))
        kept = [(r.pos, r.fields) for r in got.records]
        assert all((r.pos, r.fields) in kept for r in whole if not 256 <= r.pos < 512)
        assert all(k in [(r.pos, r.fields) for r in whole] for k in kept)


def test_damage_that_may_hide_a_restart() -> None:
    torn = b"\xff\x08\x00".ljust(240, b"\xff")
    head = [frame(3, 1, STATUS), torn[:227], frame(3, 50, STATUS)]
    boots = lambda *more: [r.boot for r in decode(sector(0, 5, 0, *head) + b"".join(more)).records]
    assert boots() == [5, None]
    assert boots(sector(1, 5, 60, frame(3, 1, STATUS))) == [5, 5, 5]         # the next sector has the same boot: none was lost
    assert boots(sector(1, 6, 60, frame(3, 1, STATUS))) == [5, None, 6]
    assert boots(sector(1, 6, 0, boot(6))) == [5, 5, 6]
    assert boots(sector(1, 7, 0, boot(7))) == [5, None, 7]
    assert boots(sector(2, 5, 60, frame(3, 1, STATUS))) == [5, None, 5]      # a sector is missing in between


def utcs(*sectors: bytes) -> list[float | None]:
    return [r.utc for r in date(decode(b"".join(sectors)).records) if r.type == "STATUS"]


def test_date_interpolates_and_removes_drift() -> None:
    s = lambda t: frame(3, t, STATUS)
    assert utcs(sector(0, 5, 0, s(0), clock(100, 10_000), s(600), clock(1100, 11_100), s(1200))) == [9_900, 10_550, 11_200]


def test_date_follows_a_corrected_phone_clock() -> None:
    s = lambda t: frame(3, t, STATUS)
    assert utcs(sector(0, 5, 0, clock(100, 50_000), s(600), clock(1100, 11_000))) == [10_500]


def test_date_keeps_boots_apart() -> None:
    s = frame(3, 10, STATUS)
    tape = sector(0, 5, 0, s, boot(6), s, boot(7, 0, 9_000), s, boot(8, 0, 9_100), s, clock(20, 9_500))
    assert utcs(tape) == [None, None, 9_010, 9_490]
    assert [r.approx for r in date(decode(tape).records) if r.type == "STATUS"] == [False, False, True, False]


def test_beats_cut_inside_an_interval_are_not_guessed() -> None:
    r, = decode(sector(0, 5, 0, frame(0x20, 1, bytes([0, 1, 0, 1, 0, 0, 0x7F, 1])))).records
    assert isinstance(r, Record) and r.type == "UNKNOWN" and r.fields["type"] == 0x20
