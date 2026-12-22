"""Each metric from the tape against a value worked out by hand. No real tape exists yet: all records are made up."""
from datetime import timezone

import pytest

from app.tape import date, decode
from app.tape_metrics import celsius, metrics
from tape_writer import Tape

T0 = 1_800_014_400          # 2027-01-15 12:00 UTC, noon
CLEAN, LOW, GAP = 0, 1, 2


def rows(tape: Tape, name: str) -> dict[int, float]:
    """{seconds after T0: value} of one metric; every tape here has uptime 0 = T0."""
    out = metrics(date(decode(bytes(tape.data)).records), timezone.utc)
    assert len({r[:2] for r in out}) == len(out)
    return {(ts - T0 * 1000) / 1000: v for m, ts, v in out if m == name}


def tape() -> Tape:
    t = Tape()
    t.boot(1)
    t.time(0, T0)
    return t


def test_heart_rate_is_the_median_clean_interval() -> None:
    t = tape()
    t.beats(100, [(256, CLEAN)] * 7 + [(128, LOW)] * 20 + [(320, CLEAN)] * 6 + [(500, GAP)], sub=128)
    t.beats(200, [(256, CLEAN)] * 9 + [(256, LOW)] * 30)        # nine clean ones are not enough
    t.beats(300, [(320, CLEAN)] * 10)
    assert rows(t, "biometric_hr_bpm") == {100.5: 60.0, 300: 48.0}


def test_a_pulse_at_the_step_rate_is_the_hand() -> None:
    beats = [(145, CLEAN)] * 20                                 # 0.566 s; a gap of 14 samples is 0.56 s
    t = tape()
    t.motion(120, {"loose": 100, "regular": 90, "gap": 14 * 8, "rhythm": 12})
    t.beats(70, beats)
    t.beats(130, beats)                                         # after the epoch
    t.motion(260, {"loose": 100, "regular": 90, "gap": 12 * 8, "rhythm": 12})
    t.beats(220, beats)                                         # another rate
    assert list(rows(t, "biometric_hr_bpm")) == [130, 220]


def test_rmssd_uses_clean_neighbours_over_the_whole_window() -> None:
    t = tape()
    # 256 and 264 in turn: every difference is 8/256 s = 31.25 ms. The second frame goes on where the first one ended
    t.beats(100, [(256, CLEAN), (264, CLEAN)] * 10)             # 20 x 260 = 5200 = 20 s and 80/256
    t.beats(120, [(256, CLEAN), (264, CLEAN)] * 10 + [(400, LOW), (900, CLEAN)], sub=80)     # 900 has no clean neighbour
    assert rows(t, "biometric_hrv_rmssd") == {100: 31.2}


def test_rmssd_needs_80_percent_clean_and_30_pairs() -> None:
    t = tape()
    t.beats(100, [(256, CLEAN)] * 40 + [(256, LOW)] * 10)       # exactly 80 %
    t.beats(200, [(256, CLEAN)] * 40 + [(256, LOW)] * 11)
    t.beats(300, [(256, CLEAN)] * 40 + [(3000, GAP)])
    t.beats(400, [(256, CLEAN)] * 31)
    t.beats(500, [(256, CLEAN)] * 30)
    assert rows(t, "biometric_hrv_rmssd") == {100: 0.0, 400: 0.0}


def test_long_measurements_are_cut_at_five_minutes() -> None:
    t = tape()
    for i in range(7):
        t.beats(60 * i, [(256, CLEAN)] * 60)
    assert list(rows(t, "biometric_hrv_rmssd")) == [0, 300]
    assert list(rows(t, "biometric_hr_bpm")) == [60 * i for i in range(7)]


def test_temperature() -> None:
    assert celsius(16384) == pytest.approx(25)
    assert celsius(round(0x1D0C / 0x2710 * 16384)) == pytest.approx(33.0, abs=0.05)      # emu/R09-optical.md
    t = tape()
    t.optic(120, 16384)
    t.optic(420, 0)                                             # no reading
    assert rows(t, "biometric_skin_temp_raw_c") == {120: 25.0}


def test_steps_take_the_loose_count_only_where_it_is_safe() -> None:
    walk, shaken = 16 * 8, 16 * 10                              # L: 255 and 1023 mg
    t = tape()
    t.motion(360, {"loose": 100, "regular": 7, "jerk": walk},                       # still-handed walk: loose
             {"loose": 80, "regular": 6, "jerk": shaken, "rhythm": 1},              # bicycle: regular
             {"loose": 110, "regular": 90, "jerk": shaken, "rhythm": 12},           # brisk walk: loose
             {"loose": 20, "regular": 0, "jerk": walk, "still_s": 30},              # desk: regular
             {"loose": 0, "regular": 0}, {"loose": 0, "regular": 0})
    t.motion(3620, {"loose": 50, "regular": 50, "rhythm": 12})  # ends in the next hour, but its middle is still at 12:59
    t.motion(3690, {"loose": 60, "regular": 60, "rhythm": 12})
    t.still(3 * 3600, 10)                                       # 14:55 to 15:00: a known 0; 15:00 has no data and no row
    assert rows(t, "biometric_steps") == {0: 100 + 6 + 110 + 50, 3600: 60, 7200: 0}


def test_steps_not_counted_while_the_ring_is_off() -> None:
    t = tape()
    t.event(100, 4)
    t.motion(200, {"loose": 90, "regular": 90, "rhythm": 12})
    t.event(3700, 5)
    t.motion(3800, {"loose": 90, "regular": 90, "rhythm": 12})
    assert rows(t, "biometric_steps") == {3600: 90}


def test_wear_and_battery() -> None:
    t = tape()
    t.status(10, 2, 81)                                         # DAY is the ring's default: says nothing about a finger
    t.beats(20, [(256, CLEAN)] * 10)
    t.status(900, 3, 80)
    t.event(1000, 4)
    t.status(1000, 1, 80)
    t.status(1900, 0, 0)                                        # charger; 0 % is no reading
    t.event(3000, 5)
    t.status(3000 + 7 * 3600, 3, 70)                            # the same, but after a long silence
    assert rows(t, "ring_worn") == {20: 1, 1000: 0, 3000: 1, 3000 + 7 * 3600: 1}
    assert rows(t, "ring_battery_pct") == {10: 81, 900: 80, 1000: 80, 3000 + 7 * 3600: 70}


def night(t: Tape, start: int, end: int, turns: tuple[int, ...] = (), pulse: bool = True) -> None:
    """Still from start to end but for a 60 s epoch with a turn at each of `turns`; a pulse every 30 min."""
    at, beat = start, start + 60
    for stop in (*turns, end):
        while at < stop:
            n = min(stop - at, 1800)
            at += n
            while pulse and beat < at:
                t.beats(beat, [(256, CLEAN)] * 20)
                beat += 1800
            t.still(at, n // 30)
        if at < end:
            at += 60
            t.motion(at, {"turn": 40, "still_s": 40})


def sleeps(t: Tape) -> dict[int, tuple[float, float, float]]:
    total, awake, end = (rows(t, f"biometric_sleep_{k}") for k in ("total_min", "awake_min", "end_ts"))
    assert total.keys() == awake.keys() == end.keys() == rows(t, "biometric_sleep_unstaged").keys()
    return {a: (total[a], awake[a], end[a] - T0) for a in total}


H = 3600


def test_sleep_period_and_minutes_awake() -> None:
    t = tape()
    # 23:00 to 07:00. Turns at 01:00 and 01:03: the 2 minutes between them are under 5 and count as awake too
    night(t, 11 * H, 19 * H, (13 * H, 13 * H + 180))
    assert sleeps(t) == {11 * H: (480, 1 + 2 + 1, 19 * H)}


def test_sleep_goes_on_after_less_than_an_hour_up() -> None:
    t = tape()
    night(t, 11 * H, 14 * H)
    for m in range(1, 41):
        t.motion(14 * H + 60 * m, {"turn": 60})
    night(t, 14 * H + 2400, 18 * H)
    assert sleeps(t) == {11 * H: (420, 40, 18 * H)}
    t = tape()
    night(t, 11 * H, 14 * H)
    night(t, 15 * H + 60, 20 * H)                               # over an hour apart: the longer one only
    assert sleeps(t) == {15 * H + 60: (299, 0, 20 * H)}


def test_no_sleep_without_a_pulse_or_under_three_hours_or_off_the_finger() -> None:
    t = tape()
    night(t, 11 * H, 19 * H, pulse=False)
    assert sleeps(t) == {}
    t = tape()
    night(t, 11 * H, 14 * H - 60)
    assert sleeps(t) == {}
    t = tape()
    t.event(10 * H, 4)
    night(t, 11 * H, 19 * H, pulse=False)
    assert sleeps(t) == {} and rows(t, "biometric_steps") == {}


def test_undated_records_make_nothing() -> None:
    t = Tape()
    t.boot(1)
    t.optic(120, 16384)
    t.status(130)
    assert metrics(date(decode(bytes(t.data)).records), timezone.utc) == []
