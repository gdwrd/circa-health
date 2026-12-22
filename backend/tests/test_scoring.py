import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.scoring import (FEELINGS, FLOORS, MOMENTS, activity_score, band, baseline, bedtime_window, confidence, derived, drive, guess_stats, low_index, motion_day, night_temp, skin_temp, motion_label, strain_alert, strain_night, temp_clean, temp_state, motion_rides, moves,
                         readiness_score, regularity, resilience, robust, sleep_debt, sleep_score, social_jetlag, still_hours, strain, stress_zones,
                         suggest, tonight, what_if, wind_down)

GOOD = {"total_min": 480, "awake_min": 8, "rem_min": 100, "deep_min": 100, "midpoint_h": 2.0, "regularity_sd": 20}
SHORT = {"total_min": 240, "awake_min": 20, "rem_min": 40, "deep_min": 30, "midpoint_h": 1.0}


def test_baseline_needs_five():
    assert baseline([1, 2, 3, 4]) is None
    assert baseline([1, None, 3, 4, 5, None]) is None
    assert baseline([1, 2, 3, 4, 5]) == 3


def test_sleep_good_night():
    r = sleep_score(GOOD, 450)
    assert r["score"] >= 95 and all(v == 100 for v in r["contributors"].values())


def test_sleep_short_night():
    r = sleep_score(SHORT, 450)
    assert r["contributors"]["total"] == 0 and r["score"] < 60 < sleep_score(GOOD, 450)["score"]


def test_sleep_timing_outside_window():
    assert sleep_score({**GOOD, "midpoint_h": 5.0}, 450)["contributors"]["timing"] == 100 - 66
    assert sleep_score({**GOOD, "midpoint_h": 23.0}, 450)["contributors"]["timing"] == 67


def test_sleep_without_rem_drops_only_that_contributor():
    night = {**SHORT, "regularity_sd": 20}
    a, b = sleep_score(night, 450), sleep_score({**night, "rem_min": None}, 450)
    assert a["score"] == 63 and round(a["contributors"]["rem"]) == 44  # a night with REM scores as before
    assert b["contributors"] == {**a["contributors"], "rem": None} and b["score"] == 67  # mean of 6, not 7
    assert sleep_score({**night, "rem_min": 0}, 450)["contributors"]["rem"] == 0  # measured, none found


NIGHT = {"hr_p10": 52, "hrv_mean": 60, "sleep_score": 95, "recovery_frac": 0.3}
BASE = {"rhr": 55, "hrv": 55, "sleep_min": 460, "steps": 8200}


def test_readiness_good():
    r = readiness_score(NIGHT, BASE, 8000, 8000)
    assert r["score"] >= 95 and None not in r["contributors"].values()


def test_readiness_no_baseline():
    r = readiness_score(NIGHT, {"rhr": None, "hrv": None, "sleep_min": None, "steps": None}, 8000, 8000)
    c = r["contributors"]
    assert c["resting_hr"] is None and c["hrv_balance"] is None
    assert c["sleep_balance"] is None and c["activity_balance"] is None
    assert r["score"] is not None  # sleep, previous-day activity, recovery still count


def test_readiness_hr_above_baseline():
    r = readiness_score({**NIGHT, "hr_p10": 60}, BASE, 8000, 8000)
    assert r["contributors"]["resting_hr"] == 50


def test_activity():
    day = {"steps": 9000, "calories": 2200, "awake_hourly_steps": [300] * 10 + [10] * 2}
    assert activity_score(day, 8000, 2000, 6)["score"] == 100
    low = activity_score({"steps": 2000, "calories": 800, "awake_hourly_steps": [0] * 14}, 8000, None, None)
    assert low["contributors"]["calories"] is None and low["contributors"]["inactive_hours"] == 0
    assert low["contributors"]["steps"] == 25


def test_stress_zones():
    z = stress_zones([10, 25, 26, 50, 51, 75, 76, 99])
    assert (z["restored"], z["relaxed"], z["engaged"], z["stressed"]) == (2, 2, 2, 2)
    assert z["stressed_hours"] == 1.0


def test_resilience():
    assert resilience([1] * 4, [90] * 14) is None
    assert resilience([0.5] * 14, [92] * 14) == "exceptional"
    assert resilience([7] * 14, [50] * 14) == "limited"


def test_robust_needs_seven_and_floors():
    assert robust([50, 51, 52, 53, 54, 55]) is None
    assert robust([50, None, 51, 52, 53, 54, 55, None]) is None
    m, spread = robust([50, 52, 54, 56, 58, 60, 100])
    assert m == 56 and abs(spread - 1.4826 * 4) < 1e-9  # MAD ignores the outlier
    assert robust([55] * 7, 1.5) == (55, 1.5)


BASES = {"rhr": (55, 2.0), "hrv": (50, 10.0), "awake": (20, 10.0), "recovery": (0.3, 0.1)}


def test_strain_calm_night():
    r = strain({"rhr": 55, "hrv": 52, "awake": 18, "recovery": 0.3}, BASES)
    assert r["index"] < 25 and r["level"] == "calm" and r["flags"] == {} and r["available"] == 4


def test_strain_two_flags():
    r = strain({"rhr": 61, "hrv": 30, "awake": 20, "recovery": 0.3}, BASES)
    assert r["flags"] == {"rhr": 3.0, "hrv": 2.0} and r["deltas"] == {"rhr": 6, "hrv": -20}
    assert r["index"] == round(100 * (1 + 2 / 3) / 4) == 42 and r["level"] == "elevated"
    assert strain({"rhr": 70, "hrv": 10}, BASES)["level"] == "high"


def test_strain_missing_inputs():
    r = strain({"rhr": 61, "hrv": None, "spo2": None, "temp": None}, BASES)
    assert r["available"] == 1 and r["index"] is None and r["level"] is None
    assert strain({"rhr": 61, "hrv": 50}, {**BASES, "rhr": None})["index"] is None


def test_regularity_curve_and_learning():
    assert regularity([900, 900, 900]) is None  # under 4 nights
    assert regularity([999, 0, 0, 0, 0, 0, 0, 0]) == 0  # only the last 7 nights count
    assert regularity([840, 960, 840, 960]) == 60
    c = lambda sd: sleep_score({**GOOD, "regularity_sd": sd}, 450)["contributors"]["regularity"]
    assert c(30) == 100 and c(20) == 100 and c(120) == 0 and c(200) == 0 and c(75) == 50
    assert c(None) is None and sleep_score({**GOOD, "regularity_sd": None}, 450)["score"] >= 95


def test_low_index_first_near_minimum():
    assert low_index([60, 58, 52, 50, 51]) == 2  # 52 <= 50 x 1.05


def test_sleep_debt_offsets_learning_and_cap():
    assert sleep_debt([450, 450, None], 450) is None  # under 3 nights
    assert sleep_debt([400, 420, 500, None], 450) == {"debt_min": 30, "nights": 3, "suggest_min": 10}  # 50+30-50
    assert sleep_debt([500, 500, 500], 450) == {"debt_min": 0, "nights": 3, "suggest_min": 0}  # surplus is not credit
    assert sleep_debt([445, 445, 445], 450)["suggest_min"] == 0  # debt 15 < 30
    assert sleep_debt([300] * 7, 450) == {"debt_min": 1050, "nights": 7, "suggest_min": 60}


def test_bedtime_window_learning_flat_ok():
    assert bedtime_window([(600, 80)] * 13) == {"status": "learning", "nights": 13}
    assert bedtime_window([(600 + 10 * i, 80) for i in range(14)]) == {"status": "flat", "nights": 14}
    # 22:00 x6 q90, 23:00 x5 q70, 00:00 x5 q60, 01:20 x2 q100 (too few nights to be a window)
    n = [(600, 90)] * 6 + [(660, 70)] * 5 + [(720, 60)] * 5 + [(800, 100)] * 2
    assert bedtime_window(n) == {"status": "ok", "start_min": 600, "end_min": 660, "score_in": 90,
                                 "score_out": 71, "nights": 18, "nights_in": 6}  # (350+300+200)/12
    assert bedtime_window([(600, 81)] * 7 + [(700, 79)] * 7)["status"] == "flat"  # 2 apart < 3


def test_tonight() -> None:
    assert tonight(1140, 450, 40) == {"asleep_by_min": 650, "in_bed_by_min": 635, "sleep_min": 490, "extra_min": 40}


def test_confidence_thresholds() -> None:
    assert confidence(0.8, 7, 10) == "high"  # both exactly at their floor
    assert confidence(0.79, 7, 7) == "medium" and confidence(1.0, 6, 10) == "medium"
    assert confidence(0.5, 2, 4) == "medium"  # 0.5 is not below 0.5
    assert confidence(0.49, 7, 7) == "low" and confidence(1.0, 3, 7) == "low"  # either one alone makes it low
    assert confidence(1.0, 5, 7) == "high" and confidence(1.0, 3, 4) == "high"
    assert confidence(1.0, 0, 0) == "low"  # no contributors at all


def test_social_jetlag_needs_four_weekday_and_two_weekend_nights() -> None:
    week, end = [(i, 900.0) for i in range(4)], [(5, 1000.0), (6, 1010.0)]  # (weekday, midpoint after noon)
    assert social_jetlag(week[:3] + end) is None and social_jetlag(week + end[:1]) is None
    assert social_jetlag(week + end) == {"delta_min": 105, "weekday_min": 900.0, "weekend_min": 1005.0,
                                         "weekdays": 4, "weekends": 2}
    assert social_jetlag([(0, 960.0)] * 4 + [(6, 900.0)] * 2)["delta_min"] == -60  # earlier weekends are negative


def test_wind_down_last_run_one_outlier_from_18() -> None:
    hr = [(300, 60), (420, 90), (480, 62), (495, 80), (510, 61), (525, 66)]  # rhr 55 -> settled at <= 66
    assert wind_down(hr, 55) == 480  # 495 is the one higher sample allowed; the second (420) ends the run
    assert wind_down(hr[:4], 55) == 480  # a higher last sample is that one outlier
    assert wind_down([(400, 60), (420, 90), (440, 90), (480, 60)], 55) == 480
    assert wind_down([(300, 60), (345, 60), (380, 60)], 55) == 380  # nothing before 18:00 (360) counts
    assert wind_down([], 55) is None and wind_down([(300, 60), (345, 60)], 55) is None
    assert wind_down([(400, 60), (480, 90), (500, 90)], 55) is None  # not settled before sleep


def test_suggest_needs_baseline_z_and_no_workout() -> None:
    base = robust([70.0] * 7, 3.0)  # (70, 3): the floor
    assert suggest(74.5, base, False) == {"kinds": ["alcohol", "late_meal"], "delta": 4}  # z = 1.5
    assert suggest(80.0, base, False)["delta"] == 10
    assert suggest(74.4, base, False) is None
    assert suggest(80.0, base, True) is None  # a workout explains it
    assert suggest(80.0, None, False) is None and suggest(None, base, False) is None


def test_what_if_buckets_quartiles_and_five_day_floor() -> None:
    """need 450 -> a full night is >= 420; a hard day is load >= 14."""
    rest_full = [(5.0, 420.0, r) for r in (70, 72, 74, 76, 78)]  # 420 = exactly need - 30: full
    train_short = [(14.0, 419.0, r) for r in (66, 50, 58, 62, 54)]  # 14 = exactly hard_from: train
    train_full = [(30.0, 480.0, 60)] * 4  # one day short of a bucket
    w = what_if(rest_full + train_short + train_full, 14, 450)
    assert w == {"rest": {"full": {"median": 74, "lo": 72, "hi": 76, "n": 5}, "short": None},
                 "train": {"full": None, "short": {"median": 58, "lo": 54, "hi": 62, "n": 5}}}
    assert what_if(train_full + [(30.0, 480.0, 90)], 14, 450)["train"]["full"] == {"median": 60, "lo": 60, "hi": 60, "n": 5}
    assert what_if([], 14, 450) == {"rest": {"full": None, "short": None}, "train": {"full": None, "short": None}}


def test_lin_equal_bounds_is_a_step():
    from app.scoring import _lin
    assert _lin(240, 240, 240) == 100 and _lin(239, 240, 240) == 0
    assert readiness_score({**NIGHT, "total_min": 300}, BASE, 8000, 8000)["score"] is not None


def test_band_edges() -> None:
    assert [band(s) for s in (100, 85, 84.9, 84, 70, 69.9, 0)] == [2, 2, 1, 1, 1, 0, 0]


def test_guess_stats_learning_under_five() -> None:
    assert guess_stats([]) == {"status": "learning", "n": 0, "need": 5}
    assert guess_stats([(80, 70, 1)] * 4) == {"status": "learning", "n": 4, "need": 1}
    assert guess_stats([(80, 70, 1)] * 5)["status"] == "ok"


def test_guess_stats_off_bias_split_you_ring() -> None:
    s = guess_stats([(90, 80, 2),      # bands 2 / 1, the day felt like 2: you
                     (60, 75, 1),      # bands 0 / 1, felt like 1: ring
                     (90, 60, 1),      # bands 2 / 0, felt like 1: neither
                     (72, 90, None),   # bands differ, no verdict: not a split
                     (75, 80, 0),      # same band: a verdict there is not a split
                     (50, 60, None)])  # same band
    assert s == {"status": "ok", "n": 6, "off": 14.7, "bias": -1.3, "same": 2, "split": 3, "you": 1, "ring": 1}


NOW = 500 * 3600 + 600.0  # ten minutes into epoch hour 500


def test_derived_caffeine_and_meal_boundaries() -> None:
    assert derived([(839, "coffee"), (1259, "meal")]) == set()
    assert derived([(840, "coffee"), (1260, "meal")]) == {"caffeine_late", "late_meal"}  # 14:00 / 21:00
    assert derived([(10, "alcohol")]) == {"alcohol"}
    assert derived([(600, "coffee"), (1259, "meal"), (840, "wired"), (840, "good")]) == set()  # wired/good derive nothing
    assert derived([]) == set()
    assert derived([(839, "energy")]) == set() and derived([(840, "energy")]) == {"caffeine_late"}  # counts as coffee
    assert derived([(1400, k) for k in ("snack", "nicotine", "nap")]) == set()  # recorded and shown only
    from app.scoring import MOMENTS
    assert {"snack", "energy", "nicotine", "nap"} <= set(MOMENTS)
    assert FEELINGS == ("overstimulated", "numb", "anxious", "irritable", "focused", "foggy")
    assert MOMENTS[:10] == FEELINGS + ("tired", "flat", "wired", "good")  # the old four still read on earlier days


def test_moves_merge_and_minimums() -> None:
    assert moves([(0, 600, "ride"), (900, 1500, "ride")]) == [(0, 1500, "ride")]  # 5 min apart: one ride
    assert moves([(0, 600, "ride"), (901, 1500, "ride")]) == [(0, 600, "ride"), (901, 1500, "ride")]
    assert moves([(0, 600, "ride"), (700, 1300, "walk")]) == [(0, 600, "ride"), (700, 1300, "walk")]  # kinds never merge
    assert moves([(0, 299, "ride"), (1000, 1299, "run"), (2000, 2300, "run")]) == [(2000, 2300, "run")]
    assert moves([(0, 599, "walk"), (1000, 1600, "walk")]) == [(1000, 1600, "walk")]  # walk needs 10 min
    assert moves([(0, 400, "walk"), (500, 800, "walk")]) == [(0, 800, "walk")]  # short parts merge, then count
    assert moves([]) == []


def test_still_hours() -> None:
    steps = {8: 900.0, 9: 499.0, 10: 600.0}
    assert still_hours(steps, 10) == 0
    assert still_hours(steps, 13) == 3
    assert still_hours({8: 400.0, 9: 300.0}, 15) is None  # no hour of 500+
    assert still_hours({}, 9) is None


def test_drive_no_session_is_none() -> None:
    assert drive(NOW, [], {499}) is None


def test_drive_session_half_outside_the_window_counts_half() -> None:
    s = (NOW - 28 * 3600, NOW - 20 * 3600, 400.0)  # 8 h, the last 4 inside the 24 h
    assert drive(NOW, [s], set(range(480, 500)))["sleep_min"] == 200


def test_drive_nap_is_added_and_wake_is_the_latest_end() -> None:
    night, nap = (NOW - 12 * 3600, NOW - 5 * 3600, 400.0), (NOW - 3 * 3600, NOW - 2.5 * 3600, 30.0)
    assert drive(NOW, [nap, night], {498, 499}) == {"as_of": NOW, "wake": NOW - 2.5 * 3600, "sleep_min": 430, "worn": True}


def test_drive_one_missing_hour_is_not_worn() -> None:
    s = (NOW - 12 * 3600, NOW - 4 * 3600, 450.0)  # wake in hour 496: hours 497, 498 and 499 must be worn
    assert drive(NOW, [s], {497, 498, 499})["worn"] is True
    assert drive(NOW, [s], {496, 497, 499, 500})["worn"] is False
    assert drive(NOW, [(NOW - 8 * 3600, NOW - 600, 440.0)], set())["worn"] is True  # woke this hour: no full hour yet


def test_motion_label_boundaries() -> None:
    assert motion_label(60, 0, 0, 0) == "unsampled"  # tap-wait minute: still 60 but not desk
    assert motion_label(21, 2000, 400, 60) == "desk" and motion_label(20, 800, 400, 60) == "active"  # ratio 2.0
    assert motion_label(20, 840, 400, 60) == "ride" and motion_label(20, 840, 400, 1) == "ride"  # ratio 2.1
    assert motion_label(20, 700, 300, 60) == "ride" and motion_label(20, 700, 299, 60) == "active"  # the level floor
    assert motion_label(0, 400, 150, 60) == "active"  # a still hand's noise: ratio 2.7, level under the floor


def test_motion_day_slots() -> None:
    desk, act, ride, off = (30, 0, 0, 60), (0, 100, 100, 60), (0, 900, 400, 60), (60, 0, 0, 0)
    m = {0: act, 60: act, 120: ride, 180: desk,  # slot 0: 3 moving > 1 still -> m
         600: act, 660: desk, 720: desk,  # slot 1: 1 moving, 2 still -> s
         1200: off, 1260: off,  # slot 2: unsampled only -> -
         1800: act, 1860: act, 1920: act, 1980: act,  # slot 3: 4 moving, 0 still
         5000 * 60: act}  # past the last slot: ignored
    assert motion_day(m, 0, 5) == {"still_min": 3, "moving_min": 8, "strip": "ms-m-"}
    assert motion_day({0: act, 60: act}, 0, 1)["strip"] == "s"  # 2 moving is under the 3-minute floor
    assert motion_day({}, 0, 0) == {"still_min": 0, "moving_min": 0, "strip": ""}


def _day_1123() -> dict[float, tuple[float, float, float, float]]:
    raw = json.loads((Path(__file__).parent / "motion_20261123.json").read_text())
    return {float(t): (a, b, c, d) for t, (a, b, c, d) in raw.items()}


def test_motion_rides_day_1123() -> None:
    day0, m = 1795392000, _day_1123()  # 2026-11-23 GMT; the phone saw rides 09:36..09:51 and 17:14..17:29
    rides = motion_rides(m)
    assert len(rides) == 2
    for (a, b), (pa, pb) in zip(rides, [(9 * 60 + 36, 9 * 60 + 51), (17 * 60 + 14, 17 * 60 + 29)]):
        assert abs(a - day0 - pa * 60) <= 120 and abs(b - day0 - pb * 60) <= 120
    walk = {t: v for t, v in m.items() if t < day0 + (9 * 60 + 34) * 60}  # walk 09:01..09:33
    assert motion_rides(walk) == []
    still = {t: v for t, v in m.items() if day0 + (12 * 60 + 25) * 60 <= t <= day0 + (12 * 60 + 31) * 60}  # the phone's false ride at 12:28
    assert still and motion_rides(still) == []


def test_motion_rides_holes_and_floor() -> None:
    ride, desk, noise = (0, 900, 400, 60), (40, 0, 0, 60), (0, 400, 150, 60)
    one = lambda start, kinds: {start + 60 * i: k for i, k in enumerate(kinds)}  # noqa: E731
    assert motion_rides(one(0, [ride] * 2 + [desk] * 3 + [ride] * 3)) == [(0, 480)]  # a light of 3 minutes joins
    assert motion_rides(one(0, [ride] * 2 + [desk] * 4 + [ride] * 3)) == []  # 4 minutes apart: two runs of 2 and 3
    assert motion_rides(one(0, [ride] * 5)) == [(0, 300)] and motion_rides(one(0, [ride] * 4)) == []
    assert motion_rides(one(0, [noise] * 20)) == []


def test_strain_temp_floor():
    base = {"rhr": (55, 2.0), "temp": robust([36.0] * 7, FLOORS["temp"])}
    up = strain({"rhr": 55, "temp": 37.1}, base)
    assert up["flags"] == {"temp": 2.0} and up["usual"] == {"temp": 36.0}  # 1.1 °C over the 0.55 floor
    assert strain({"rhr": 55, "temp": 36.8}, base)["flags"] == {}  # one 0.8 °C bin: z = 1.45, under 1.5


def test_night_temp_needs_four():
    assert night_temp([36.1, 36.2, 36.4]) is None and night_temp([]) is None
    assert night_temp([36.1, 36.2, 36.4, 36.9]) == 36.4  # the mean, not the median (36.3)


def _stored(v: int) -> int | None:
    """The firmware's adjustment (emu/R09-optical.md): measured tenths of °C -> stored tenths, None = not stored."""
    if v <= 100:
        return None
    v = int((v - 280) / 8) + 360 if v < 360 else v + 10  # int(): toward zero, as the firmware divides
    return max(v, 345)


def test_skin_temp_inverts_the_firmware_adjustment():
    bins: dict[int, list[int]] = {}
    for v in range(101, 411):
        bins.setdefault(_stored(v), []).append(v)
    for s in range(346, 421):  # every stored value above the floor up to 42.0: the centre of what maps to it
        assert skin_temp(s / 10) == (min(bins[s]) + max(bins[s])) / 20, s
        assert _stored(round(skin_temp(s / 10) * 10 + 0.1)) == s  # and back (+0.1: the centre lies between two tenths)
    assert _stored(330) == 366 and skin_temp(36.6) == 33.15  # the emulator's point: 33.0 measured is in 32.8..33.5
    assert skin_temp(36.6000001) == 33.15 and skin_temp(37.0) == 36.0 and skin_temp(36.9) == 35.55
    assert skin_temp(34.5) is None and skin_temp(0.0) is None  # the floor, no reading


# the first real night: stored bytes of the half-hour slots 00:00..12:30 of 2026-12-20, asleep about 03:22-08:50
TEMP_NIGHT = [int(b, 16) / 10 + 20 for b in "a6 a8 a7 a2 a7 a6 a7 a8 a8 a9 a9 a8 a9 a9 a9 a9 a9 a9 a7 a0 9b a7 a5 a2 9f a6".split()]


def test_temp_clean_on_the_real_night():
    asleep = temp_clean({i: TEMP_NIGHT[i] for i in range(7, 18)})  # 03:30..08:30
    assert list(asleep.values()) == [34.75, 34.75, 35.55, 35.55, 34.75] + [35.55] * 6  # all kept
    assert night_temp(list(asleep.values())) == 35.33
    kept = temp_clean(dict(enumerate(TEMP_NIGHT)))  # the whole morning: the median is 34.75
    assert set(range(26)) - set(kept) == {3, 19, 20, 22, 23, 24}  # 29.95, 28.0, 23.65, 32.35, 29.95, 26.85
    assert set(range(7, 18)) <= set(kept)


def test_temp_clean_drops_implausible_samples():
    night = {0: 36.6, 1: 36.9, 2: 36.7, 3: 36.8, 4: 37.2}  # stored
    # no reading, the floor, the made-up 36.0 and 36.1, absurd, off the finger
    out = temp_clean(night | {5: 0.0, 6: 34.5, 7: 36.0, 8: 36.1, 9: 44.0, 10: 39.6})
    assert out == {0: 33.15, 1: 35.55, 2: 33.95, 3: 34.75, 4: 36.2}
    assert temp_clean({}) == {} and temp_clean({0: 0.0}) == {}


def test_temp_clean_takes_measured_samples_as_they_are():
    # ca0005 on: stored on the measured scale already, so no skin_temp; one night of both kinds lands on one scale
    out = temp_clean({0: 36.6, 1: 36.9, 2: 36.7}, {3: 32.8, 4: 33.4, 1: 34.0, 5: 29.0, 6: 43.0})
    assert out == {0: 33.15, 1: 34.0, 2: 33.95, 3: 32.8, 4: 33.4}  # raw wins at 1; 29.0 and 43.0 outside TEMP_RANGE
    assert list(out) == sorted(out)
    assert temp_clean({}, {0: 33.0, 1: 33.2, 2: 37.0}) == {0: 33.0, 1: 33.2}  # 37.0 is 3.8 from the median: the jump filter too
    assert temp_clean({0: 36.6}, {}) == temp_clean({0: 36.6}) == {0: 33.15}


TEMP_BASE = {"rhr": (55, 2.0), "hrv": (50, 5.0), "awake": (20, 10.0), "recovery": (0.3, 0.1), "spo2": (95, 1.0),
             "temp": (36.0, 0.3)}
USUAL = {"rhr": 55, "hrv": 50, "awake": 20, "recovery": 0.3, "spo2": 95}


def test_strain_temp_alone_needs_two_sds():
    r = strain(USUAL | {"temp": 36.6}, TEMP_BASE)  # z = 2: elevated at once, the night counts
    assert (r["temp_led"], r["index"], r["level"]) == ("alone", 25, "elevated") and strain_night(r)
    r = strain(USUAL | {"temp": 36.5}, TEMP_BASE)  # z = 1.67: flagged like any single input, nothing more
    assert r["flags"] == {"temp": 1.67} and (r["temp_led"], r["level"]) == (None, "calm") and not strain_night(r)
    r = strain(USUAL | {"temp": 35.0}, TEMP_BASE)  # colder than usual is never a signal
    assert r["flags"] == {} and r["temp_led"] is None


def test_strain_temp_with_heart_is_elevated_from_the_first_night():
    r = strain(USUAL | {"temp": 36.5, "rhr": 58}, TEMP_BASE)  # both at 1.5+: 18 without the rule
    assert (r["temp_led"], r["index"], r["level"]) == ("combo", 25, "elevated")
    assert strain(USUAL | {"temp": 36.5, "hrv": 42}, TEMP_BASE)["temp_led"] == "combo"
    r = strain(USUAL | {"temp": 36.5, "awake": 40}, TEMP_BASE)  # two flags, but not the heart: as any two
    assert (r["temp_led"], r["level"]) == (None, "calm") and strain_night(r)
    r = strain(USUAL | {"rhr": 58, "hrv": 42}, TEMP_BASE | {"temp": None})  # an R02 night: no key changes the result
    assert (r["temp_led"], r["index"], r["level"]) == (None, 21, "calm")


def test_strain_alert_first_night_only_for_the_combination():
    sig = {"level": "elevated", "streak": 1, "temp_led": "combo"}
    assert strain_alert(sig) and not strain_alert(sig | {"temp_led": "alone"})
    assert strain_alert(sig | {"temp_led": "alone", "streak": 2}) and strain_alert({"level": "high", "streak": 2})
    assert not strain_alert({"level": "elevated", "streak": 1}) and not strain_alert(sig | {"level": "calm"})


def test_temp_state_learning_until_seven_nights():
    assert temp_state(None, [36.0] * 7, (36.0, 0.3)) is None  # an R02 night
    assert temp_state(36.7, [], None) == {"median": 36.7, "usual": None, "delta": None, "status": "learning",
                                          "nights": 0, "need": 7}
    assert temp_state(36.7, [None, 36.0, 36.2], None)["nights"] == 2
    assert temp_state(36.7, [36.0] * 7, (36.0, 0.3)) == {"median": 36.7, "usual": 36.0, "delta": 0.7, "status": "ok",
                                                          "nights": 7, "need": 7}
