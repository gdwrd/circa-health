"""Pure scoring functions (no I/O). Scores are approximations against personal 14-day baselines."""
from statistics import mean, median, pstdev, quantiles

Contribs = dict[str, float | None]


def _lin(x: float, at0: float, at100: float) -> float:
    """Linear map: at0 -> 0, at100 -> 100, clamped (works in either direction)."""
    if at0 == at100:  # a step, not a division by zero (sleep need 240)
        return 100.0 if x >= at0 else 0.0
    return max(0.0, min(100.0, 100.0 * (x - at0) / (at100 - at0)))


def _result(c: Contribs) -> dict:
    vals = [v for v in c.values() if v is not None]
    return {"score": round(mean(vals)) if vals else None, "contributors": c}


def _band(ratio: float) -> float:
    """100 at 80-120 % of target, linear to 0 at 0 % and 200 %."""
    return _lin(ratio, 0.0, 0.8) if ratio < 0.8 else _lin(ratio, 2.0, 1.2)


def baseline(values_14d: list[float | None]) -> float | None:
    """Trailing 14-day mean; None until at least 5 values exist."""
    vals = [v for v in values_14d[-14:] if v is not None]
    return mean(vals) if len(vals) >= 5 else None


def confidence(coverage: float, present: int, total: int) -> str:
    """How much data backs a score: coverage = share of its hours with ring data, present/total = non-null contributors."""
    share = present / total if total else 0.0
    if coverage < 0.5 or share < 0.5:
        return "low"
    return "high" if coverage >= 0.8 and share >= 0.7 else "medium"


def sleep_score(session: dict, need_min: float) -> dict:
    """session: total_min (asleep), awake_min, rem_min, deep_min (None = not measured), midpoint_h (local hour 0-24),
    regularity_sd (minutes, from regularity(); None while learning)."""
    asleep, awake = session["total_min"], session["awake_min"]
    h, sd = session["midpoint_h"], session.get("regularity_sd")
    outside = 0.0 if h <= 3 else min(h - 3, 24 - h)  # hours outside 00:00-03:00, wrapping at midnight
    eff = asleep / (asleep + awake) if asleep + awake else 0.0
    return _result({
        "total": _lin(asleep, 240, need_min),
        "efficiency": _lin(eff, 0.75, 0.95),
        "restfulness": _lin(awake, 60, 10),
        "rem": None if session["rem_min"] is None else _lin(session["rem_min"], 0, 90),
        "deep": None if session["deep_min"] is None else _lin(session["deep_min"], 0, 90),
        "timing": max(0.0, 100 - 33 * outside),
        "regularity": None if sd is None else _lin(sd, 120, 30),
    })


def _on_min(intervals: list[tuple[float, float]], lo: float, hi: float) -> float:
    return sum(max(min(off, hi) - max(on, lo), 0.0) for on, off in intervals) / 60


def clip_night(start: float, end: float, awake_min: float, intervals: list[tuple[float, float]],
               ring_awake: list[tuple[float, float]]) -> tuple[float, float, float, float]:
    """Screen-on (on, off) epoch seconds -> (start, end, awake_min, phone_min) of a night.

    Awake is a union: screen-on minutes the ring already marked awake (ring_awake intervals) add nothing.

    shortcut: screen-on means someone used this phone, not necessarily the user; upgrade with an unlock/usage signal.
    """
    phone = _on_min(intervals, start - 3600, end)
    s = max((off for on, off in intervals if off - on >= 60 and on < start + 5400 and off > start), default=start)
    e = next((on for on, off in intervals if off - on >= 180 and end - 3600 <= on < end), end)
    if s >= e:
        return start, end, awake_min, phone
    extra = _on_min(intervals, s, e) - sum(_on_min([(max(on, rs), min(off, ro))], s, e)
                                           for on, off in intervals for rs, ro in ring_awake if min(off, ro) > max(on, rs))
    cut = _on_min(ring_awake, start, end) - _on_min(ring_awake, s, e)  # ring-awake minutes the clip removed from the span
    return s, e, min(max(awake_min - cut, 0.0) + extra, (e - s) / 60), phone


def regularity(midpoints_min: list[float]) -> float | None:
    """SD (minutes) of the last 7 nights' sleep midpoints; None under 4 nights."""
    m = midpoints_min[-7:]
    return pstdev(m) if len(m) >= 4 else None


def sleep_debt(asleep_7: list[float | None], need_min: float) -> dict | None:
    """asleep_7: sleep + naps per night (None = no night); surplus nights offset shortfalls. None under 3 nights."""
    v = [a for a in asleep_7 if a is not None]
    if len(v) < 3:
        return None
    debt = max(0.0, sum(need_min - a for a in v))
    return {"debt_min": round(debt), "nights": len(v),
            "suggest_min": 0 if debt < 30 else min(60, round(debt / 3 / 5) * 5)}


def tonight(wake_min: float, need_min: float, suggest_min: int) -> dict:
    """Tonight's plan, all minutes after noon (07:00 = 1140): asleep-by = wake - need - catch-up share."""
    asleep = wake_min - need_min - suggest_min
    # shortcut: fixed 15-min sleep-onset allowance (ring reports onset, not time in bed); use a measured median once a bed-time source exists
    return {"asleep_by_min": asleep, "in_bed_by_min": asleep - 15, "sleep_min": need_min + suggest_min, "extra_min": suggest_min}


def bedtime_window(nights: list[tuple[float, float]]) -> dict:
    """nights: (bed_start minutes after noon, quality). Best 60-min span (30-min grid, >= 5 nights) vs the rest."""
    if len(nights) < 14:
        return {"status": "learning", "nights": len(nights)}
    beds = [b for b, _ in nights]
    best = None
    for start in range(int(min(beds)) // 30 * 30, int(max(beds)) + 1, 30):
        q = [x for b, x in nights if start <= b < start + 60]
        if len(q) >= 5 and (best is None or mean(q) > best[1]):
            best = (start, mean(q), len(q))
    out = best and [x for b, x in nights if not best[0] <= b < best[0] + 60]
    if not out or best[1] - mean(out) < 3:  # no candidate with 5 nights counts as flat too
        return {"status": "flat", "nights": len(nights)}
    return {"status": "ok", "start_min": best[0], "end_min": best[0] + 60, "score_in": round(best[1]),
            "score_out": round(mean(out)), "nights": len(nights), "nights_in": best[2]}


def social_jetlag(nights: list[tuple[int, float]]) -> dict | None:
    """nights: (weekday of the wake date, sleep midpoint in minutes after noon), last 28 days.
    Median of Sat/Sun wake dates minus median of the rest; None under 4 weekday or 2 weekend nights."""
    week, end = [m for wd, m in nights if wd < 5], [m for wd, m in nights if wd >= 5]
    if len(week) < 4 or len(end) < 2:
        return None
    return {"delta_min": round(median(end) - median(week)), "weekday_min": median(week), "weekend_min": median(end),
            "weekdays": len(week), "weekends": len(end)}


def wind_down(hr: list[tuple[float, float]], rhr: float) -> float | None:
    """hr: (minutes after noon, bpm) up to sleep start, ascending. Start of the last run of samples <= 1.2 x rhr
    that reaches sleep start (one higher sample allowed), from 18:00 on; None when there is none.

    shortcut: HR is logged every 5-15 min, so this is accurate to about 15 min; upgrade if the ring logs HR more often.
    """
    start, high = None, 0
    for t, v in reversed(hr):
        if t < 360:  # 18:00
            break
        if v <= 1.2 * rhr:
            start = t
        elif (high := high + 1) > 1:
            break
    return start


def suggest(evening_hr: float | None, base: tuple[float, float] | None, workout: bool) -> dict | None:
    """Journal kinds to offer (never logged) when the evening HR is >= 1.5 robust SDs above its usual and no
    workout explains it. base: robust() of the prior evenings; delta in bpm."""
    if evening_hr is None or base is None or workout or (evening_hr - base[0]) / base[1] < 1.5:
        return None
    return {"kinds": ["alcohol", "late_meal"], "delta": round(evening_hr - base[0])}


def what_if(history: list[tuple[float, float, int]], hard_from: float, need_min: float) -> dict:
    """history: (cardio load, sleep minutes that night, next-day readiness) over 90 days. Days like this, no
    regression: rest/train (load >= hard_from) x full/short night (>= need - 30). Each bucket is the next-day
    readiness {median, lo, hi, n} (lo/hi = quartiles), or None under 5 days."""
    out: dict = {}
    for day, hard in (("rest", False), ("train", True)):
        out[day] = {}
        for night, full in (("full", True), ("short", False)):
            v = [r for load, sleep, r in history if (load >= hard_from) == hard and (sleep >= need_min - 30) == full]
            q = len(v) >= 5 and [round(x) for x in quantiles(v, n=4, method="inclusive")]
            out[day][night] = {"median": q[1], "lo": q[0], "hi": q[2], "n": len(v)} if q else None
    return out


def low_index(hr: list[float]) -> int:
    """Index of the first sample within 5 % of the minimum (night HR near its low)."""
    return next(i for i, v in enumerate(hr) if v <= min(hr) * 1.05)


def readiness_score(night: dict, baselines: dict, yesterday_steps: float | None, goal: float) -> dict:
    """night: hr_p10, hrv_mean, sleep_score, recovery_frac (0-1 of night until HR near its minimum),
    need_min (default 450). baselines: rhr, hrv, sleep_min, steps (14-day means, None while learning)."""
    def rel(key: str, bkey: str, fn) -> float | None:
        v, b = night.get(key), baselines.get(bkey)
        return None if v is None or not b else fn(v, b)

    need = night.get("need_min", 450)
    rec = night.get("recovery_frac")
    sleep_min, steps = baselines.get("sleep_min"), baselines.get("steps")
    return _result({
        "resting_hr": rel("hr_p10", "rhr", lambda v, b: max(0.0, 100 - 10 * max(0.0, v - b))),
        "hrv_balance": rel("hrv_mean", "hrv", lambda v, b: _lin(v / b, 0.6, 1.0)),
        "sleep": night.get("sleep_score"),
        # shortcut: sleep balance reuses the sleep-total curve (240 min -> 0, need -> 100); PLAN gives no curve
        "sleep_balance": None if sleep_min is None else _lin(sleep_min, 240, need),
        "previous_day_activity": None if yesterday_steps is None else _band(yesterday_steps / goal),
        "activity_balance": None if steps is None else _band(steps / goal),
        "recovery_index": None if rec is None else _lin(rec, 1.0, 0.5),
    })


def activity_score(day: dict, goal: float, cal_7d_mean: float | None, goal_days_7d: int | None) -> dict:
    """day: steps, calories, awake_hourly_steps (list of step counts per awake hour)."""
    hours = day.get("awake_hourly_steps")
    inactive = None if hours is None else sum(1 for s in hours if s < 50)
    cal = day.get("calories")
    return _result({
        "steps": _lin(day["steps"], 0, goal),
        "inactive_hours": None if inactive is None else _lin(inactive, 12, 5),
        # shortcut: calories curve (0 at 50 % of the 7-day mean) is my choice; PLAN only says "vs 7-day mean"
        "calories": None if cal is None or not cal_7d_mean else _lin(cal / cal_7d_mean, 0.5, 1.0),
        "goal_days": None if goal_days_7d is None else _lin(goal_days_7d, 0, 5),
    })


def stress_zones(samples: list[float]) -> dict:
    """samples: awake-hours ring stress values (0-100), 30 min apart. Returns zone counts and stressed hours."""
    zones = {"restored": 0, "relaxed": 0, "engaged": 0, "stressed": 0}
    for s in samples:
        zones["restored" if s <= 25 else "relaxed" if s <= 50 else "engaged" if s <= 75 else "stressed"] += 1
    return {**zones, "stressed_hours": zones["stressed"] * 0.5}


_LEVELS = ["limited", "adequate", "solid", "strong", "exceptional"]


def resilience(stress_loads_14d: list[float | None], readiness_14d: list[float | None]) -> str | None:
    """Level from mean daily stress load (h) vs mean readiness; None until 5 days of each."""
    load, ready = baseline(stress_loads_14d), baseline(readiness_14d)
    if load is None or ready is None:
        return None
    r = sum(ready >= t for t in (60, 70, 80, 88))  # 0-4, higher readiness is better
    s = sum(load <= t for t in (6, 4, 2, 1))       # 0-4, lower stress load is better
    return _LEVELS[(r + s) // 2]


def band(score: float) -> int:
    """Readiness band: 2 at 85 or more, 1 at 70 to 84, else 0."""
    return 2 if score >= 85 else 1 if score >= 70 else 0


def guess_stats(rows: list[tuple[int, int, int | None]]) -> dict:
    """rows: (guess, readiness, verdict) per morning with both numbers, last 30 days; verdict = the band the
    day turned out to be, None until answered. split = bands differ and a verdict exists; you / ring = the
    verdict matched the guess's / the score's band."""
    n = len(rows)
    if n < 5:  # shortcut: 5 mornings is a pick, not measured; revisit with real guesses
        return {"status": "learning", "n": n, "need": 5 - n}
    split = [(band(g), band(r), v) for g, r, v in rows if v is not None and band(g) != band(r)]
    return {"status": "ok", "n": n, "off": round(mean(abs(g - r) for g, r, _ in rows), 1),
            "bias": round(mean(g - r for g, r, _ in rows), 1), "same": sum(band(g) == band(r) for g, r, _ in rows),
            "split": len(split), "you": sum(v == g for g, _, v in split), "ring": sum(v == r for _, r, v in split)}


def drive(now: float, sessions: list[tuple[float, float, float]], worn: set[int]) -> dict | None:
    """Drive check facts. sessions: (start, end, minutes asleep) that ended at or before now; worn: epoch hours
    (ts // 3600) holding an HR sample above 0. None without a session: no data is not no sleep. sleep_min = each
    session's minutes times the share of it inside the last 24 h; worn = every full hour strictly between the
    wake hour and the current hour is in the set (a night without the ring looks like no sleep)."""
    if not sessions:
        return None
    wake = max(e for _, e, _ in sessions)
    return {"as_of": now, "wake": wake,
            "sleep_min": sum(m * max(e - max(s, now - 86400), 0.0) / (e - s) for s, e, m in sessions if e > s),
            "worn": all(h in worn for h in range(int(wake // 3600) + 1, int(now // 3600)))}


# Strain inputs: +1 = higher is worse, -1 = lower is worse. temp: R09 night skin temperature, null on an R02.
DIRS = {"rhr": 1, "hrv": -1, "awake": 1, "recovery": 1, "spo2": -1, "temp": 1}
# shortcut: temp 0.55 °C is a guess (a night whose samples all move one 0.8 °C bin, which a 0.1 °C real change
# can do, stays under the 1.5 flag), retune after 7 real nights
FLOORS = {"rhr": 1.5, "hrv": 5.0, "awake": 10.0, "recovery": 0.10, "spo2": 1.0, "temp": 0.55}
EXPLAIN = ("alcohol", "workout", "sick", "travel", "stress", "late_meal")

SCALES = ("mood_energy", "mood_valence", "rate_focus", "rate_appetite", "rate_crash")
FEELINGS = ("overstimulated", "numb", "anxious", "irritable", "focused", "foggy")
OLD_FEELINGS = ("tired", "flat", "wired", "good")  # no longer offered; still read for earlier days
MOMENTS = FEELINGS + OLD_FEELINGS + ("coffee", "alcohol", "meal", "snack", "energy", "nicotine", "nap")
CAFFEINE = ("coffee", "energy")  # an energy drink counts as coffee wherever coffee is advised on
NOW_NOTES = FEELINGS + ("tired", "wired", "low")  # tired / wired / low: the reply card for Energy 1-2 / 5, Mood 1-2


def scale(metric: str, vals: dict[float, float]) -> float | None:
    """A day's value of a scale from {ts: value}: the mean of its mood_ samples, values above 5 (a 9 cancels a tap
    at the same second) ignored; the latest of a rating, none when that latest is a 9 (the rating was cleared)."""
    v = [x for _, x in sorted(vals.items())]
    if not metric.startswith("mood_"):
        return v[-1] if v and v[-1] <= 5 else None
    v = [x for x in v if x <= 5]
    return round(mean(v), 2) if v else None


def derived(moments: list[tuple[int, str]]) -> set[str]:
    """moments: (minute of the local day, kind). caffeine_late = a coffee or energy drink at or after 14:00,
    alcohol = any alcohol, late_meal = a meal at or after 21:00."""
    out: set[str] = set()
    for m, k in moments:
        if k in CAFFEINE and m >= 840:
            out.add("caffeine_late")
        elif k == "alcohol":
            out.add("alcohol")
        elif k == "meal" and m >= 1260:
            out.add("late_meal")
    return out


def moves(segs: list[tuple[int, int, str]]) -> list[tuple[int, int, str]]:
    """segs: (start s, end s, kind). Same-kind segments at most 5 min apart become one (traffic lights); a ride or
    run under 5 min and a walk under 10 min are dropped. Ascending by start."""
    out: list[list] = []
    for s, e, k in sorted(segs, key=lambda x: (x[2], x[0])):
        if out and out[-1][2] == k and s - out[-1][1] <= 300:
            out[-1][1] = max(out[-1][1], e)
        else:
            out.append([s, e, k])
    return sorted((s, e, k) for s, e, k in out if e - s >= (600 if k == "walk" else 300))


def still_hours(steps_h: dict[int, float], hour: int) -> int | None:
    """Full hours since the last hour of today with 500 or more steps; None when today has none."""
    last = max((h for h, v in steps_h.items() if h <= hour and v >= 500), default=None)
    return hour - last if last is not None else None


def robust(values_14d: list[float | None], floor: float = 0.0) -> tuple[float, float] | None:
    """Trailing 14-day (median, max(1.4826 x MAD, floor)); None until at least 7 values exist."""
    vals = [v for v in values_14d[-14:] if v is not None]
    if len(vals) < 7:
        return None
    m = median(vals)
    return m, max(1.4826 * median(abs(v - m) for v in vals), floor)


# All on the measured skin scale (skin_temp), not the ring's stored one.
# shortcut: °C a worn finger reads at night is a guess; the floor also drops the firmware's made-up 36.0 / 36.1
# (28.0 / 29.15 measured) and with them fingers colder than 30.4 °C, retune after 7 real nights
TEMP_RANGE = (30.0, 42.0)
# shortcut: °C from the night's median that is not sleeping skin = 2 of the 0.8 °C bins either side (the first real
# night's sleep window spans 1 bin), retune with more nights
TEMP_JUMP = 2.0
TEMP_NIGHTS = 7  # robust()'s minimum: nights before the usual exists
TEMP_ALONE_Z = 2.0  # shortcut: temperature alone counts from 2 robust SDs (1.1 °C at the floor), a guess, retune after an illness is on record


def skin_temp(stored: float) -> float | None:
    """The measured skin temperature (°C) behind an R09 sample as the ring stored it. The firmware
    (emu/R09-optical.md) stores a measured v of 36.0 or more as v + 1.0, and a lower one as
    (v - 28.0) / 8 + 36.0 in tenths, truncated toward zero: 8 measured tenths share a stored value (15 at stored
    36.0). Below stored 37.0 this is the centre of that bin, so up to 0.35 °C off (0.7 at stored 36.0).
    None for 0 (no reading) and for the 34.5 floor (anything of 16.0 °C or colder)."""
    s = round(stored * 10)
    if s >= 370:
        return (s - 10) / 10
    if s <= 345:
        return None
    d = s - 360
    return (280 + 8 * d + 3.5 * ((d > 0) - (d < 0))) / 10


def temp_clean(pts: dict[float, float], measured: dict[float, float] | None = None) -> dict[float, float]:
    """A night's skin temperature samples {t: °C as stored} as measured values (skin_temp) without the implausible
    ones: outside TEMP_RANGE (no reading, room or charger temperature, the firmware's made-up value), then
    further than TEMP_JUMP from the median of what is left. measured: {t: °C} already on the measured scale (our
    R09 builds from ca0005 store what they measured); they skip skin_temp and win over a stored sample at the same t."""
    both = dict(sorted(({t: skin_temp(v) for t, v in pts.items()} | (measured or {})).items()))  # one time order for the chart
    ok = {t: c for t, c in both.items() if c is not None and TEMP_RANGE[0] <= c <= TEMP_RANGE[1]}
    m = median(ok.values()) if ok else 0.0
    return {t: v for t, v in ok.items() if abs(v - m) <= TEMP_JUMP}


def night_temp(vals: list[float]) -> float | None:
    """Mean of a night's cleaned half-hourly skin temperatures (°C); None under 4 samples. A mean because the
    values come in 0.8 °C steps: a median can only move by 0.4 or 0.8, the mean of n samples by 0.8 / n."""
    return round(mean(vals), 2) if len(vals) >= 4 else None


def temp_state(value: float | None, prior: list[float | None], base: tuple[float, float] | None) -> dict | None:
    """What the app shows for a night's temperature. prior: the 14 nights before; base: robust() of them.
    learning until TEMP_NIGHTS of them have a value (usual and delta None, nothing is flagged); None without a value."""
    if value is None:
        return None
    n = sum(v is not None for v in prior[-14:])
    # "median" is the key the released app reads; the value is night_temp's mean
    return {"median": value, "usual": base and base[0], "delta": base and round(value - base[0], 2),
            "status": "ok" if base else "learning", "nights": n, "need": TEMP_NIGHTS}


def strain(night: dict, base: dict) -> dict:
    """night: {input: value}; base: {input: robust() result}. Positive z = worse; index needs 2 inputs.
    temp_led: "combo" = temperature flagged together with resting HR or HRV, "alone" = temperature at
    TEMP_ALONE_Z or more with neither; either puts the index at 25 (elevated) or above. None otherwise."""
    zs, deltas, usual = {}, {}, {}
    for k, sign in DIRS.items():
        x, b = night.get(k), base.get(k)
        if x is None or b is None:
            continue
        zs[k] = sign * (x - b[0]) / b[1]
        deltas[k], usual[k] = x - b[0], b[0]
    flagged = [k for k, z in zs.items() if z >= 1.5]
    led = None if "temp" not in flagged else "combo" if {"rhr", "hrv"} & set(flagged) \
        else "alone" if zs["temp"] >= TEMP_ALONE_Z else None
    index = round(100 * mean(max(0.0, min(1.0, z / 3)) for z in zs.values())) if len(zs) >= 2 else None
    if led and index is not None:
        index = max(index, 25)
    level = None if index is None else "calm" if index < 25 else "elevated" if index <= 50 else "high"
    return {"index": index, "level": level, "flags": {k: round(zs[k], 2) for k in flagged},
            "deltas": {k: deltas[k] for k in flagged}, "usual": {k: usual[k] for k in flagged}, "available": len(zs),
            "temp_led": led}


def strain_night(sig: dict) -> bool:
    """A night that counts for the streak: 2 or more flagged inputs, or temperature leading."""
    return len(sig.get("flags") or {}) >= 2 or bool(sig.get("temp_led"))


def strain_alert(sig: dict) -> bool:
    """Worth telling the user: above calm for 2+ nights, or on the first night when temperature is up together
    with resting HR or HRV."""
    return sig.get("level") not in (None, "calm") and (sig.get("streak", 0) >= 2 or sig.get("temp_led") == "combo")


# Motion log minutes (FW8d, docs/MOTION.md). Thresholds fitted to one user and a handful of sessions, not validated.
DESK_STILL_S = 21  # still seconds of 60 (still share 0.35)
RIDE_RATIO = 2.1  # jerk / level: a walk reads 1.4..2.1, a bike 2.0..2.5; with the level floor, 11-17..19 come out empty
RIDE_LEVEL_MG = 300  # mg: a still hand reads 56..192 and chores 200..300 at a ratio over 2; the ride minutes read 312 and up (11-23)
RIDE_HOLE_MIN = 3  # a light or a downhill: ride minutes this far apart are one ride
RIDE_MIN = 5  # ride minutes a ride needs (a walk's stray high ratios come to 4)


def motion_label(still: float, jerk: float, level: float, sampled: float) -> str:
    """One motion-log minute: unsampled (ring in tap-wait, never desk), desk, ride, else active."""
    if sampled == 0:
        return "unsampled"
    if still >= DESK_STILL_S:
        return "desk"
    return "ride" if level >= RIDE_LEVEL_MG and jerk >= RIDE_RATIO * level else "active"


def motion_day(minutes: dict[float, tuple[float, float, float, float]], start: float, slots: int) -> dict:
    """Awake motion-log minutes {t: (still, jerk, level, sampled)} -> still/moving minutes and one char per 10-min slot from start:
    m (more moving than still, at least 3 moving), s (any still or moving), - (unsampled, asleep or missing). Ride counts as moving."""
    still, moving = [0] * slots, [0] * slots
    for t, (st, jerk, level, sampled) in minutes.items():
        i = int((t - start) // 600)
        if 0 <= i < slots and (lab := motion_label(st, jerk, level, sampled)) != "unsampled":
            (still if lab == "desk" else moving)[i] += 1
    strip = "".join("m" if m > s and m >= 3 else "s" if m + s else "-" for s, m in zip(still, moving))
    return {"still_min": sum(still), "moving_min": sum(moving), "strip": strip}


def motion_rides(minutes: dict[float, tuple[float, float, float, float]]) -> list[tuple[float, float]]:
    """Minutes {t: (still, jerk, level, sampled)} -> [(start, end)] of rides: ride minutes joined across holes, end = last ride minute + 60."""
    runs: list[list[float]] = []  # [first, last, ride minutes]
    for t in sorted(t for t, m in minutes.items() if motion_label(*m) == "ride"):
        if runs and t - runs[-1][1] <= (RIDE_HOLE_MIN + 1) * 60:
            runs[-1][1:] = [t, runs[-1][2] + 1]
        else:
            runs.append([t, t, 1])
    return [(a, b + 60) for a, b, n in runs if n >= RIDE_MIN]
