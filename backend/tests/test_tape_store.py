"""The tape in circa.db, its route, and the samples it makes. All tapes are made up: no real one exists yet."""
import os
import time

import pytest
from fastapi.testclient import TestClient

from app import db, main, samples, tape_metrics, tape_store
from app.main import app
from conftest import load
from tape_writer import SECTOR, Tape

T0 = 1_800_014_400          # 2027-01-15 12:00 UTC
H = {"Authorization": f"Bearer {os.environ['API_TOKEN']}"}
HOUR = 3600


@pytest.fixture(autouse=True)
def utc(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("TZ", "UTC")


def send(data: bytes, start: int = 0, ring: str = "r1") -> int:
    end = tape_store.upload(ring, start, bytes(data))
    tape_store.refresh(ring, start, start + len(data))
    return end


def shown(metric: str) -> dict[int, float]:
    return {r[0] // 1000 - T0: r[1] for r in db.query("SELECT ts, value FROM samples WHERE metric=? ORDER BY ts", (metric,))}


def everything() -> list[tuple]:
    return [tuple(r) for r in db.query("SELECT * FROM samples ORDER BY metric, ts")]


def held(ring: str = "r1") -> list[tuple[int, int, int]]:
    return [tuple(r) for r in db.query("SELECT tape, pos, length(data) FROM ring_log WHERE ring=? ORDER BY tape, pos", (ring,))]


def statuses(t: Tape, first: int, last: int, step: int = 900) -> None:
    for up in range(first, last, step):
        t.status(up, 2, 1 + up // 900 % 100)


def day_tape(hours: int = 48, boot: int = 1, utc: int = T0, mv: int = 4000) -> Tape:
    t = Tape(boot)
    t.boot(boot, mv=mv)
    t.time(5, utc + 5)
    for h in range(hours):
        for m in range(10):
            t.motion(h * HOUR + 360 * (m + 1), *[{"loose": 3, "regular": 3, "rhythm": 12, "turn": 9}] * 6)
        t.status(h * HOUR + 3600, 2, 90 - h % 60)
        t.time(h * HOUR + 3600, utc + h * HOUR + 3600)
    return t


def test_repeats_and_overlaps_change_nothing() -> None:
    t = day_tape(12)
    assert send(t.data) == t.end
    before, rows = everything(), held()
    assert shown("biometric_steps") == {h * HOUR: 180 for h in range(12)}
    assert send(t.data) == t.end and send(t.data[300:900], 300) == t.end
    assert everything() == before and held() == rows == [(1, 0, t.end)]
    more = day_tape(14)
    assert send(more.data[t.end - 500:], t.end - 500) == more.end    # half known, half new
    assert held() == [(1, 0, t.end), (1, t.end, more.end - t.end)]
    assert len(shown("biometric_steps")) == 14


def test_any_order_of_chunks_gives_the_same_samples() -> None:
    t = day_tape(40)
    assert 3 * SECTOR < t.end < 14 * SECTOR
    send(t.data, ring="whole")
    want = everything()
    with db.connect() as con:
        for table in ("samples", "tape_sample", "ring_log"):
            con.execute(f"DELETE FROM {table}")
    cut = [0, 700, 3000, 5000, SECTOR * 2 + 7, SECTOR * 3, t.end]
    chunks = list(zip(cut, cut[1:]))
    ends = [send(t.data[a:b], a) for a, b in (chunks[i] for i in (1, 4, 0, 5, 3, 2))]
    assert ends == [3000, 3000, 3000, 3000, 3000, t.end]
    assert everything() == want
    assert tape_store.rebuild("r1") == set() and everything() == want


def test_the_ring_overwrote_what_was_never_read() -> None:
    t = Tape(sector=0)
    t.boot(1)
    t.time(0, T0)
    send(t.data)
    late = Tape(1, sector=20)                       # 13 sectors on: positions 1 to 6 are gone for good
    late.next_sector(400_000)
    late.time(400_100, T0 + 400_100)
    late.status(400_200, 2, 55)
    assert send(late.data, late.first) == late.end
    assert shown("ring_battery_pct") == {400_200: 55}
    assert {r[0] for r in held()} == {1}
    near = Tape(1, sector=22)                       # sector 21 may still come
    near.next_sector(401_000)
    near.status(401_100, 2, 54)
    assert send(near.data, near.first) == late.end


def test_damage_in_the_middle_costs_its_page_only() -> None:
    t = day_tape(12)
    bad = bytearray(t.data)
    bad[256 * 5 + 20] ^= 0x55
    send(bad)
    got = shown("biometric_steps")
    assert 0 < sum(got.values()) < 12 * 180
    assert sum(got.values()) >= 12 * 180 - 3 * 36             # a page holds at most three frames of 36 steps and a bit


def test_a_restart_in_the_middle() -> None:
    t = Tape()
    t.boot(1)
    t.time(100, T0 + 100)
    t.status(900, 2, 60)
    t.boot(2)                                       # 1000 s after T0; its clock is set 500 s later
    t.status(200, 2, 59)
    t.time(500, T0 + 1500)
    t.status(800, 2, 58)
    assert send(t.data) == t.end
    assert shown("ring_battery_pct") == {900: 60, 1200: 59, 1800: 58}


def test_a_time_frame_dates_what_was_sent_before_it() -> None:
    t = Tape()
    t.boot(1)
    statuses(t, 900, 5 * 900)
    first = t.end
    assert send(t.data) == first and everything() == []
    t.time(5 * 900, T0 + 5 * 900)
    assert send(t.data[first:], first) == t.end
    assert shown("ring_battery_pct") == {900 * i: 1 + i for i in range(1, 5)}


def test_a_new_time_frame_moves_samples_instead_of_doubling_them() -> None:
    t = Tape()
    t.boot(1)
    t.time(0, T0)
    t.status(1000, 2, 70)
    first = t.end
    send(t.data)
    assert shown("ring_battery_pct") == {1000: 70}
    t.time(2000, T0 + 2020)                         # the ring's clock is 1 % slow
    send(t.data[first:], first)
    assert shown("ring_battery_pct") == {1010: 70}
    t = Tape(3)
    t.boot(3, utc=T0 - 40 * 86400)                  # a wrong clock carried over a reset
    t.status(100, 2, 33)
    first = t.end
    send(t.data, ring="r2")
    assert shown("ring_battery_pct") == {1010: 70, 100 - 40 * 86400: 33}
    t.time(200, T0 + 200)
    send(t.data[first:], first, "r2")
    assert shown("ring_battery_pct") == {1010: 70, 100: 33}


def test_a_clock_never_set_makes_no_samples_and_keeps_the_bytes() -> None:
    t = Tape()
    t.boot(1)
    statuses(t, 900, 9000)
    assert send(t.data) == t.end and everything() == [] and held() == [(1, 0, t.end)]


def test_a_wiped_tape_starts_a_new_one() -> None:
    old, new = day_tape(48), day_tape(6, utc=T0 + 30 * 86400, mv=3711)
    send(old.data)
    kept = everything()
    assert send(new.data) == new.end                # same positions, other bytes
    assert [r[0] for r in held()] == [1, 2]
    assert set(kept) < set(everything()) and len(shown("biometric_steps")) == 48 + 6
    assert send(old.data[:900]) == old.end and send(new.data) == new.end      # late repeats find their own tape
    assert len(held()) == 2


def test_a_wiped_tape_met_past_the_old_end_is_told_by_its_boot_number() -> None:
    old, new = Tape(9), day_tape(48, boot=2, utc=T0 + 30 * 86400)
    old.boot(9)
    old.time(0, T0)
    send(old.data)
    assert send(new.data[SECTOR:], SECTOR) == new.end
    assert [r[:2] for r in held()] == [(1, 0), (2, SECTOR)]


def test_a_frame_read_while_it_was_being_written() -> None:
    t = Tape()
    t.boot(1)
    t.time(0, T0)
    at = len(t.data)
    t.status(900, 2, 60)
    early = bytes(t.data[:at]) + b"\xff" + bytes(t.data[at + 1:])      # its first byte is written last
    send(early)
    assert everything() == []
    assert send(t.data) == t.end and shown("ring_battery_pct") == {900: 60}
    assert send(early) == t.end and shown("ring_battery_pct") == {900: 60} and {r[0] for r in held()} == {1}


def test_a_rebuild_that_lowers_or_drops_a_value_is_stored(monkeypatch: pytest.MonkeyPatch) -> None:
    t = day_tape(3)
    load({"biometric_steps": {T0 + HOUR: 40, T0 + 2 * HOUR: 500}, "biometric_hr_bpm": {T0 + 60: 61}})      # another, stock ring
    send(t.data)
    assert shown("biometric_steps") == {0: 180, HOUR: 180, 2 * HOUR: 500}
    monkeypatch.setattr(tape_metrics, "step_count", lambda e: 1)
    assert [d.isoformat() for d in tape_store.rebuild("r1", T0, T0 + 3 * HOUR)] == ["2027-01-15"]
    assert shown("biometric_steps") == {0: 60, HOUR: 60, 2 * HOUR: 500}
    monkeypatch.setattr(tape_metrics, "steps", lambda spans: {})
    tape_store.rebuild("r1")
    assert shown("biometric_steps") == {HOUR: 40, 2 * HOUR: 500}      # what the stock ring said is back, never deleted
    assert shown("biometric_hr_bpm") == {60: 61}


def test_a_stock_value_that_comes_later_is_kept_too(monkeypatch: pytest.MonkeyPatch) -> None:
    send(day_tape(1).data)
    load({"biometric_steps": {T0: 300}})
    monkeypatch.setattr(tape_metrics, "step_count", lambda e: 2)
    tape_store.rebuild("r1")
    assert shown("biometric_steps") == {0: 300}


def test_two_rings_of_our_own() -> None:
    a, b = day_tape(3), Tape(5)
    b.boot(5)
    b.time(0, T0 + 2 * HOUR)
    b.motion(60, {"loose": 200, "regular": 200, "rhythm": 12})
    b.motion(HOUR + 60, {"loose": 77, "regular": 77, "rhythm": 12})
    send(a.data, ring="a")
    send(b.data, ring="b")
    assert shown("biometric_steps") == {0: 180, HOUR: 180, 2 * HOUR: 200, 3 * HOUR: 77}      # a shared hour: the larger, not the sum


def night_tape() -> Tape:
    """Noon to 08:00, asleep 23:00 to 07:00 with one turn, 120 s of beats every 5 min of the night."""
    t = day_tape(11)
    for up in range(11 * HOUR, 19 * HOUR, 300):
        t.beats(up, [(256, 0), (264, 0)] * 25)
        t.optic(up + 120, 12000)
        if up == 14 * HOUR:
            t.motion(up + 60, {"turn": 50})
            t.still(up + 300, 8)
        else:
            t.still(up + 300, 10)
    for m in range(10):
        t.motion(19 * HOUR + 360 * (m + 1), *[{"loose": 90, "regular": 90, "rhythm": 12, "turn": 60}] * 6)
    t.status(20 * HOUR, 2, 50)
    t.time(20 * HOUR, T0 + 20 * HOUR)
    return t


def test_route_feeds_the_scoring(monkeypatch: pytest.MonkeyPatch) -> None:
    t = night_tape()
    with TestClient(app) as c:
        url, step = "/api/v1/import/ringlog", 1500
        for at in range(0, t.end, step):            # as it grows: the night is made again and again
            r = c.post(url, params={"ring": "r1", "start": at}, content=bytes(t.data[at:at + step]), headers=H)
            assert (r.status_code, r.json()) == (200, {"end": min(at + step, t.end)})
        assert shown("biometric_sleep_total_min") == {11 * HOUR: 480}
        assert shown("biometric_sleep_awake_min") == {11 * HOUR: 1}
        s = c.get("/sleep", params={"date": "2027-01-16"}, headers=H).json()
        assert (s["session"]["start"], s["session"]["end"]) == (T0 + 11 * HOUR, T0 + 19 * HOUR)
        assert (s["session"]["total_min"], s["session"]["deep_min"], s["session"]["rem_min"]) == (479, None, None)
        assert s["contributors"]["deep"] is None and s["contributors"]["total"] == 100 and s["score"] > 80 and s["off_gap"] is None
        i = c.get("/today", params={"date": "2027-01-16"}, headers=H).json()["inputs"]
        assert (i["rhr"], i["hrv"], i["temp"]) == (59.1, 31.2, round(tape_metrics.celsius(12000), 2))
        assert i["steps"] == 60 * 90
        before = everything()
        assert tape_store.rebuild("r1") == set() and everything() == before      # piece by piece = all at once


def test_route_refuses_bad_input() -> None:
    t, url = day_tape(12), "/api/v1/import/ringlog"
    with TestClient(app) as c:
        post = lambda body, headers=H, **q: c.post(url, params=q, content=body, headers=headers).status_code
        good = bytes(t.data[:300])
        assert post(good, {}, ring="r1", start=0) == 401
        for q in ({"start": 0}, {"ring": "r1"}, {"ring": "", "start": 0}, {"ring": "a b", "start": 0}, {"ring": "r1", "start": -1},
                  {"ring": "r1", "start": "x"}, {"ring": "r1", "start": 2 ** 32 - 10}, {"ring": "r1", "start": SECTOR}):
            assert post(good, **q) == 400, q
        assert post(b"", ring="r1", start=0) == 400 and post(bytes(14 * SECTOR + 1), ring="r1", start=0) == 400
        assert held() == []
        assert post(good, ring="r1", start=0) == 200


def test_bytes_are_kept_when_the_metrics_fail(monkeypatch: pytest.MonkeyPatch) -> None:
    t, url = day_tape(2), "/api/v1/import/ringlog"
    with TestClient(app) as c:
        with monkeypatch.context() as m:
            m.setattr(tape_metrics, "steps", lambda spans: 1 / 0)
            r = c.post(url, params={"ring": "r1", "start": 0}, content=bytes(t.data), headers=H)
            assert r.json() == {"end": t.end} and everything() == []
        c.post(url, params={"ring": "r1", "start": 0}, content=bytes(t.data), headers=H)      # any later upload makes them
        assert len(shown("biometric_steps")) == 2


def test_an_upload_on_a_long_tape_is_quick() -> None:
    t = day_tape(24 * 20)
    for at in range(0, t.end, 14 * SECTOR):
        tape_store.upload("r1", at, bytes(t.data[at:at + 14 * SECTOR]))
    tape_store.rebuild("r1")
    first = t.end
    t.status(480 * HOUR + 60)
    began = time.perf_counter()
    send(t.data[first:], first)
    print(f"{t.end} bytes held, {time.perf_counter() - began:.2f} s")
    assert time.perf_counter() - began < 5
