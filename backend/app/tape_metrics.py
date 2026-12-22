"""Metrics from dated tape records (app/tape.py). Pure: records in, (metric, ts ms, value) rows out.

Every rule looks at most two days around the rows it makes, so rebuilding a few days gives the same rows as rebuilding all."""
import math
from datetime import date, datetime, tzinfo
from statistics import median
from typing import Any

from .tape import EPOCH_S, OK, Record

Row = tuple[str, int, float]
Span = tuple[float, float]

CHARGER, OFF, SLEEP, WORKOUT = 0, 1, 3, 4   # STATUS states; DAY is the ring's default and LOW is about the battery: neither says "worn"
EVENT_OFF, EVENT_ON = 4, 5
MIN_BEATS = 10           # clean intervals a pulse needs, about 10 s
MIN_PAIRS = 30           # neighbouring clean intervals an rMSSD needs
VALID_SHARE = 0.8        # clean share of the time (Liang 2024, NF4 2.3)
HRV_WINDOW_S = 300
# shortcut: fitted on one person's RY02 recordings (31 desk, 32 ride, 8 walk minutes), refit on R09 walks and rides
RHYTHM = 8               # of 15: a steady walk; also the ring's own "rhythm" limit (ALGO.md, gate)
WALK_JERK, WALK_STILL = 600, 0.25   # mg a sample, share of the epoch: a ride shakes harder, a desk hand rests more
TURN_DEG = 5             # van Hees 2015: no turn over 5 degrees for 5 minutes = asleep
BOUT_S = 300
BLOCK_S, BLOCK_GAP_S, PERIOD_GAP_S = 1800, 150, 3600   # van Hees 2018: blocks over 30 min, joined over gaps under 60 min
PERIOD_MIN_S = 3 * 3600  # our own: a shorter one is a quiet evening or a nap; naps are not in v1
WEAR_STALE_S = 6 * 3600


def unlog(code: int) -> float:
    """Back from TAPE.md's L(v)."""
    return 2 ** (code / 16) - 1


def celsius(ntc: int) -> float:
    """10 kOhm NTC, B 3380, R = 10 kOhm x ratio (emu/R09-optical.md 2, NF2 119). Nominal part values, no calibration per ring."""
    return 1 / (math.log(ntc / 16384) / 3380 + 1 / 298.15) - 273.15


def epochs(rs: list[Record]) -> list[tuple[float, float, dict[str, Any]]]:
    """(start, end, epoch) of every motion epoch: the frame's time is the end of its last one."""
    out = []
    for r in rs:
        if r.type == "MOTION":
            end = r.utc
            for e in reversed(r.fields["epochs"]):
                if e["len"] >= len(EPOCH_S):
                    break
                out.append((end - EPOCH_S[e["len"]], end, e))
                end -= EPOCH_S[e["len"]]
    return sorted(out, key=lambda x: x[0])


def pulse(rs: list[Record], eps: list[tuple[float, float, dict[str, Any]]]) -> list[tuple[float, float]]:
    """(time, bpm) of each BEATS frame (at most 60 s): the median clean interval, from MIN_BEATS on.

    A pulse equal to the step rate of a motion epoch at the same time is the hand, not the heart (ALGO.md, weak spots)."""
    out, i = [], 0
    for r in rs:
        if r.type != "BEATS":
            continue
        clean = [v for v, kind in r.fields["beats"] if kind == OK and v]
        if len(clean) < MIN_BEATS:
            continue
        beat, end = median(clean) / 256, r.utc + sum(v for v, _ in r.fields["beats"]) / 256
        while i < len(eps) and eps[i][1] <= r.utc:
            i += 1
        j, hand = i, False
        while j < len(eps) and eps[j][0] < end:
            e = eps[j][2]
            hand |= e["loose"] > 0 and abs(e["gap"] / 8 * 0.04 - beat) < 0.05 * beat
            j += 1
        if not hand:
            out.append((r.utc, round(60 / beat, 1)))
    return out


def rmssd(rs: list[Record]) -> list[tuple[float, float]]:
    """(start, ms) of each optical window, cut at 5 min: clean neighbours only, and only if 80 % of the time is clean.

    Frames of one window follow each other without a hole: the next one starts at the last beat of the one before."""
    windows: list[tuple[float, list[list[int]]]] = []
    boot, last = None, 0.0
    for r in rs:
        if r.type != "BEATS":
            continue
        at = r.uptime + r.fields["start"] / 256
        if not (windows and r.boot == boot and abs(at - last) < 0.02 and r.utc - windows[-1][0] < HRV_WINDOW_S):
            windows.append((r.utc, []))
        windows[-1][1].extend(r.fields["beats"])
        boot, last = r.boot, at + sum(v for v, _ in r.fields["beats"]) / 256
    out = []
    for start, beats in windows:
        pairs = [(b[0] - a[0]) ** 2 for a, b in zip(beats, beats[1:]) if a[1] == b[1] == OK]
        if len(pairs) >= MIN_PAIRS and sum(v for v, k in beats if k == OK) >= VALID_SHARE * sum(v for v, _ in beats):
            out.append((start, round(math.sqrt(sum(pairs) / len(pairs)) * 1000 / 256, 1)))
    return out


def wear(rs: list[Record], beats: list[tuple[float, float]]) -> list[tuple[float, bool]]:
    """What the tape says about wearing, in time order: on / off events, the states that need or exclude a finger, a found pulse.

    OPTIC's raw proximity is not used: its threshold is the ring's own calibration, which the tape does not carry."""
    out = [(t, True) for t, _ in beats]
    for r in rs:
        f = r.fields
        if r.type == "EVENT" and f["code"] in (EVENT_OFF, EVENT_ON):
            out.append((r.utc, f["code"] == EVENT_ON))
        elif r.type == "STATUS" and f["state"] in (CHARGER, OFF, SLEEP, WORKOUT):
            out.append((r.utc, f["state"] in (SLEEP, WORKOUT)))
    return sorted(out)


def off_spans(points: list[tuple[float, bool]]) -> list[Span]:
    return [(t, u) for (t, worn), (u, _) in zip(points, points[1:] + [(math.inf, True)]) if not worn]


def _worn(spans: list[tuple[float, float, Any]], off: list[Span]) -> list[tuple[float, float, Any]]:
    """The spans that do not begin while the ring is off; both lists ascending."""
    out, i = [], 0
    for s in spans:
        while i < len(off) and off[i][1] <= s[0]:
            i += 1
        if i == len(off) or s[0] < off[i][0]:
            out.append(s)
    return out


def step_count(e: dict[str, Any]) -> int:
    """Regular steps, or the loose ones where they are safe: a clear rhythm, or a hand neither shaken as on a bicycle nor resting."""
    safe = e["rhythm"] >= RHYTHM or unlog(e["jerk"]) < WALK_JERK and e["still_s"] <= WALK_STILL * EPOCH_S[e["len"]]
    return e["loose"] if safe else e["regular"]


def steps(spans: list[tuple[float, float, dict[str, Any] | None]]) -> dict[int, int]:
    """{hour start: steps} of the hours with motion data (None = a still run); an hour without any has no entry, not 0."""
    out: dict[int, int] = {}
    for a, b, e in spans:
        h = int((a + b) / 2 // 3600 * 3600)
        out[h] = out.get(h, 0) + (step_count(e) if e else 0)
    return out


def _join(spans: list[Span], gap: float) -> list[Span]:
    out: list[Span] = []
    for a, b in spans:
        if out and a - out[-1][1] <= gap:
            out[-1] = (out[-1][0], max(b, out[-1][1]))
        else:
            out.append((a, b))
    return out


def sleep(spans: list[tuple[float, float, dict[str, Any] | None]], beats: list[tuple[float, float]],
          tz: tzinfo | None) -> list[tuple[float, float, float]]:
    """(start, end, minutes awake) of at most one sleep period from noon to noon: the longest, as van Hees 2018.

    Still = no turn over 5 degrees in the epoch. Still blocks over 30 min (moves under 2.5 min do not end one), joined over gaps
    under 60 min, are the period; asleep in it = still for 5 min or more (van Hees 2015), the rest, lost data too, is awake.
    The pulse only proves the finger: half of the period's hours need one. A pulse level would need a personal fit, and would
    drop the nights with a raised pulse."""
    still = [(a, b) for a, b, e in spans if e is None or e["turn"] <= TURN_DEG]
    blocks = [(a, b) for a, b in _join(still, BLOCK_GAP_S) if b - a >= BLOCK_S]
    bouts = [(a, b) for a, b in _join(still, 5) if b - a >= BOUT_S]     # 5 s: frame times are whole seconds
    best: dict[date, Span] = {}
    for a, b in _join(blocks, PERIOD_GAP_S):
        hours = {int((t - a) // 3600) for t, _ in beats if a <= t < b}
        if b - a < PERIOD_MIN_S or 2 * len(hours) < math.ceil((b - a) / 3600):
            continue
        night = datetime.fromtimestamp((a + b) / 2 - 43200, tz).date()
        if night not in best or b - a > best[night][1] - best[night][0]:
            best[night] = (a, b)
    return [(a, b, (b - a - sum(max(min(b, y) - max(a, x), 0) for x, y in bouts)) / 60) for a, b in best.values()]


def metrics(records: list[Record], tz: tzinfo | None) -> list[Row]:
    """All rows of v1, under the names the stock rings use. Records without a date are left out."""
    rs = sorted((r for r in records if r.utc is not None), key=lambda r: r.utc)
    eps = epochs(rs)
    beats = pulse(rs, eps)
    points = wear(rs, beats)
    runs = [(r.utc - 30 * r.fields["units"], r.utc, None) for r in rs if r.type == "STILL"]
    spans = _worn(sorted(eps + runs, key=lambda s: s[0]), off_spans(points))
    out: dict[tuple[str, float], float] = {}
    out |= {("biometric_hr_bpm", t): v for t, v in beats}
    out |= {("biometric_hrv_rmssd", t): v for t, v in rmssd(rs)}
    out |= {("biometric_steps", t): v for t, v in steps(spans).items()}
    for r in rs:
        if r.type == "OPTIC" and r.fields["ntc"]:
            out["biometric_skin_temp_raw_c", r.utc] = round(celsius(r.fields["ntc"]), 2)
        elif r.type == "STATUS" and 0 < r.fields["percent"] <= 100:
            out["ring_battery_pct", r.utc] = r.fields["percent"]
    before: tuple[float, bool] | None = None
    for t, worn in points:      # a change, or the first word after a long silence
        if before is None or worn != before[1] or t - before[0] > WEAR_STALE_S:
            out["ring_worn", t] = worn
        before = (t, worn)
    for a, b, awake in sleep(spans, beats, tz):
        out["biometric_sleep_total_min", a] = round((b - a) / 60, 1)    # as on the wire of a stock ring: awake included
        out["biometric_sleep_awake_min", a] = round(awake, 1)
        out["biometric_sleep_end_ts", a] = round(b)
        out["biometric_sleep_unstaged", a] = 1      # no stages were measured: deep sleep is unknown, not 0
    return [(m, round(t * 1000), float(v)) for (m, t), v in out.items()]
