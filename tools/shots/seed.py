"""Builds a synthetic circa.db by living 41 invented days through the backend's own endpoints, then serves it.

    python tools/shots/seed.py --serve [--at 19:40]

Every number here is made up and comes from one seeded generator, so each run builds the same data. Requests are made
inside this process and the server listens on 127.0.0.1 only: there is no option for another address. The clock of the
process stands still at --at on Tuesday 22 December 2026. See README.md.
"""
import argparse
import datetime as dt
import math
import os
import shutil
import sqlite3
import sys
import time
from pathlib import Path
from random import Random
from types import SimpleNamespace
from zoneinfo import ZoneInfo

import uvicorn
from fastapi.testclient import TestClient

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "captures" / "shots-db"  # gitignored; rebuilt by every run
PORT, TOKEN = 8577, "shots"
TODAY = dt.date(2026, 12, 22)
TZ = ZoneInfo("Europe/London")
DAYS = 40
MISSING_NIGHT = -16  # older than the last 14 nights, so the baseline is full
ALCOHOL = (-5, -9, -14, -19, -26, -33)
NO_DOSE = (-17, -12, -6)
MED_START = -22
EXPERIMENT_START = -8

clock = [0.0]  # what time.time() and datetime.now() say in this process


class Clock(dt.datetime):
    @classmethod
    def now(cls, tz: dt.tzinfo | None = None) -> dt.datetime:
        return cls.fromtimestamp(clock[0], tz)


def ts(day: int, minute: float) -> int:
    """Unix seconds of a local minute of TODAY + day; a minute below 0 is the evening before."""
    return int(dt.datetime.combine(TODAY, dt.time(), TZ).timestamp()) + day * 86400 + round(minute * 60)


def night(day: int, late_coffee: bool, rnd: Random) -> tuple[int, list[tuple[int, int]]]:
    """(start minute, [(stage, minutes)]) of the night ending on `day`; wire stages 1 light, 2 deep, 3 REM, 4 awake."""
    drunk = day - 1 in ALCOHOL
    weekend = (TODAY + dt.timedelta(day)).weekday() >= 5
    short = rnd.randint(0, 14)  # minutes each cycle loses
    start = -45 + rnd.randint(-40, 40) + 40 * weekend + 25 * drunk + 20 * late_coffee
    stages = []
    for cycle in range(5):
        stages += [(1, rnd.randint(24, 44) - short), (2, max(4, 32 - 7 * cycle - short // 2 - 10 * drunk - 6 * late_coffee + rnd.randint(-3, 3))),
                   (1, rnd.randint(14, 26)), (3, max(5, 9 + 6 * cycle - 5 * drunk + rnd.randint(-2, 3)))]
        if cycle == 2 or drunk:
            stages.append((4, 7 if day == 0 else rnd.randint(3, 12 if drunk else 24)))
    return start, stages


def body(day: int, bed: tuple[int, list[tuple[int, int]]] | None, rnd: Random) -> dict[str, dict[int, float]]:
    """The ring's samples of one local day (and of the night that ended on it) as {metric: {unix s: value}}."""
    out: dict[str, dict[int, float]] = {}

    def put(metric: str, t: int, v: float) -> None:
        out.setdefault(metric, {})[t] = v

    drunk = day - 1 in ALCOHOL
    start, stages = bed or (0, [])
    wake = start + sum(m for _, m in stages) if bed else 435
    workout = day % 3 == 0
    tired = 0.85 if day == 0 else rnd.random()  # how much worse than its best this night is
    if bed:
        t0 = ts(day, start)
        put("biometric_sleep_total_min", t0, wake - start)
        put("biometric_sleep_end_ts", t0, ts(day, wake))
        for stage, name in ((1, "light"), (2, "deep"), (3, "rem"), (4, "awake")):
            put(f"biometric_sleep_{name}_min", t0, sum(m for s, m in stages if s == stage))
        at = start
        for stage, minutes in stages:
            put("biometric_sleep_stage", ts(day, at), stage)
            at += minutes
    for m in range(math.ceil(start / 5) * 5, 1440, 5):
        off = day == 0 and 800 <= m < 835  # today the ring lies on the table for half an hour
        asleep = bool(bed) and start <= m < wake
        if off or not bed and m < wake:  # the missing night: the ring was not worn
            continue
        walk, train = 910 <= m < 950, workout and 1065 <= m < 1105
        if asleep:
            bpm = 53 + 9 * math.exp(-(m - start) / 80) + 5 * drunk + 5 * tired + rnd.uniform(-1.5, 1.5)
        elif m > 1290:
            bpm = 64 + rnd.uniform(-3, 3)
        else:
            bpm = 71 + 5 * math.sin(m / 95) + rnd.uniform(-5, 5)
        put("biometric_hr_bpm", ts(day, m), round(136 + rnd.uniform(-9, 12) if train else 113 + rnd.uniform(-4, 6) if walk else bpm))
        if m % 30 == 0:
            put("biometric_hrv_rmssd", ts(day, m), round(51 - 10 * drunk - 11 * tired + rnd.uniform(-5, 5) if asleep else 38 + rnd.uniform(-6, 6)))
            tense = 38 if m in (660, 690, 870) and day % 2 == 0 else 0
            put("biometric_stress", ts(day, m), round(18 + rnd.uniform(-6, 6) if asleep else 42 + 9 * math.sin(m / 140) + tense + rnd.uniform(-7, 7)))
            if asleep:
                put("biometric_skin_temp_raw_c", ts(day, m), round(34.6 + 0.3 * drunk + rnd.uniform(-0.25, 0.25), 1))
        if m % 60 == 0 and ts(day, m + 60) <= clock[0]:  # finished hours only, as the app sends them
            pct = rnd.choice((96, 97, 97, 98))
            put("biometric_spo2_pct", ts(day, m), pct)
            put("biometric_spo2_min_pct", ts(day, m), pct - rnd.choice((1, 2, 2, 3)))
    for h in range(24):
        steps = 0 if h * 60 < wake else 2800 if h == 15 else rnd.randint(30, 640) if h < 22 else rnd.randint(0, 60)
        if h in (15, 16) and day % 5 == 2:
            steps //= 3
        put("biometric_steps", ts(day, h * 60), steps)
        put("biometric_calories", ts(day, h * 60), steps * 4 + (18000 if workout and h == 17 else 0))
        put("biometric_distance_meters", ts(day, h * 60), round(steps * 0.74))
    if day >= -2:  # the ring's motion log: one record a minute
        for m in range(max(wake, 0), 1440):
            moving = 910 <= m < 950 or workout and 1065 <= m < 1105 or rnd.random() < 0.25
            if day == 0 and 800 <= m < 835:
                continue
            for k, v in (("still", rnd.randint(2, 15) if moving else rnd.randint(30, 58)), ("level", 180 if moving else 40),
                         ("jerk", 300 if moving else 70), ("sampled", 60)):
                put(f"motion_{k}", ts(day, m), v)
    if day == 0:
        put("ring_worn", ts(day, 800), 0)
        put("ring_worn", ts(day, 835), 1)
        put("phone_next_alarm", ts(day, 540), ts(1, 420))
    put("ring_battery_pct", ts(day, 540), 100 - 11 * (day % 8))
    return out


def build(at: str) -> None:
    """Fills OUT/circa.db (the backend's) and OUT/phone.db (what the app itself keeps of the user's taps)."""
    shutil.rmtree(OUT, ignore_errors=True)
    OUT.mkdir(parents=True)  # fails when a server still holds the old files
    os.environ |= {"DB_PATH": str(OUT / "circa.db"), "API_TOKEN": TOKEN, "BACKFILL_DAYS": "0", "TZ": TZ.key}
    dt.datetime = Clock  # before the backend's modules import it
    time.time = lambda: clock[0]
    sys.path.insert(0, str(ROOT / "backend"))
    from app import main

    main.random = SimpleNamespace(Random=lambda: Random(5))  # the experiment's plan
    rnd = Random(18)
    end = ts(0, int(at[:2]) * 60 + int(at[3:]))
    plan = ""
    late_before = False
    with TestClient(main.app, headers={"Authorization": f"Bearer {TOKEN}"}) as api:

        def call(method: str, path: str, **body: object) -> dict:
            r = api.request(method, path, json=body)
            if r.status_code >= 300:
                raise SystemExit(f"{method} {path} {body}: {r.status_code} {r.text}")
            return r.json()

        def push(samples: dict[str, dict[int, float]]) -> None:
            lines = [f"{m} {v} {t * 1000}" for m, s in samples.items() for t, v in s.items() if t <= clock[0]]
            if lines and (r := api.post("/api/v1/import/prometheus", content="\n".join(lines))).status_code != 204:
                raise SystemExit(f"import: {r.status_code} {r.text}")

        for day in range(-DAYS, 1):
            date = (TODAY + dt.timedelta(day)).isoformat()
            clock[0] = float(min(ts(day, 1439), end))

            def past(minute: int) -> bool:
                return ts(day, minute) <= clock[0]

            if day == -DAYS:
                call("PATCH", "/settings", birth_year="1990", step_goal=8000, sleep_need_min=450, wake_weekday="07:00", wake_weekend="08:00",
                     guess="1", phq="1", mark_1="Headache", mark_2="Racing heart")
            if day == MED_START:
                call("PATCH", "/settings", medication_started=date, medication_time="08:00", medication_window_h=8, medication_name="Demo medicine",
                     medication_doses=[{"from": date, "mg": 10}, {"from": (TODAY + dt.timedelta(-8)).isoformat(), "mg": 20}])
            if day == EXPERIMENT_START:
                plan = call("POST", "/experiments", kind="caffeine_late", metric="sleep_score", days=14)["active"]["plan"]
            late = plan[day - EXPERIMENT_START] == "1" if plan else rnd.random() < 0.3
            push(body(day, None if day == MISSING_NIGHT else night(day, late_before, rnd), rnd))

            taps: list[tuple[str, int, float]] = [("moment_coffee", 520, 1), ("moment_meal", 775, 1), ("moment_meal", 1150, 1)]
            if late:
                taps.append(("moment_coffee", 955, 1))
            if day in ALCOHOL:
                taps.append(("moment_alcohol", 1235, 1))
            low = late_before or day - 1 in ALCOHOL
            if day % 6 != 1:  # energy and mood on most days
                taps += [("mood_energy", 570, 2 if low else 4), ("mood_valence", 571, 3), ("mood_energy", 1080, rnd.randint(2, 4)),
                         ("mood_valence", 1081, rnd.randint(3, 5))]
            if day % 4 == 0:
                taps.append(("moment_focused", 640, 1))
            if day % 5 == 0:
                taps.append(("moment_overstimulated", 985, 1))
            if day in (-25, -18, -13, -8, -4):
                taps.append(("mark_1", 1000, 1))
            if day >= MED_START and day not in NO_DOSE:
                taps += [("rate_focus", 1140, rnd.randint(3, 5)), ("rate_appetite", 1141, rnd.randint(2, 4)), ("rate_crash", 1142, rnd.randint(1, 3))]
                if past(485):
                    call("POST", "/journal", date=date, kind="medication", value="08:05")
            if day == -6:
                taps += [("phq9_total", 1200, 7), ("phq9_item9", 1200, 0)]
            samples: dict[str, dict[int, float]] = {}
            for metric, minute, v in taps:
                samples.setdefault(metric, {})[ts(day, minute)] = v
            push(samples)

            for d, reading in ((-7, "128/82"), (0, "122/78")):
                if day == d and past(545):
                    call("POST", "/journal", date=date, kind="bp", value=reading)
            if day % 9 == 0 and past(700):
                call("POST", "/journal", date=date, kind="load_social")
            if day in (0, -3, -9, -15) and past(1052):
                start = ts(day, 1050)
                call("POST", "/breathe", start=start, end=start + 95, rounds=5, feel_before=2, feel_after=4,
                     samples=[[start + i * 5, 76 - i // 2 + rnd.randint(0, 2)] for i in range(19)])
            if day == 0 and past(1105):
                call("POST", "/workouts", date=date, start=ts(0, 1065), end=ts(0, 1105), kind="workout")
            if day >= -12 and (score := call("GET", f"/today?date={date}")["readiness"]["score"]) is not None:
                call("POST", "/guess", date=date, value=max(0, min(100, score + rnd.randint(-12, 8))))
                if past(1170):
                    call("POST", "/guess/verdict", date=date, verdict=2 if score >= 85 else 1 if score >= 70 else 0)
            late_before = late

    with sqlite3.connect(OUT / "circa.db") as src, sqlite3.connect(OUT / "phone.db") as dst:
        # the table as SampleStore.kt creates it; its screens read scale taps and marks from here, not from the backend
        dst.execute("CREATE TABLE samples(name TEXT NOT NULL, ts INTEGER NOT NULL, value REAL NOT NULL, sent INTEGER NOT NULL, "
                    "PRIMARY KEY(name, ts)) WITHOUT ROWID")
        dst.execute("PRAGMA user_version = 1")
        dst.executemany("INSERT INTO samples VALUES(?, ?, ?, 1)", src.execute("SELECT metric, ts, value FROM samples"))
    dst.close()
    src.close()


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--serve", action="store_true", help=f"then serve it on 127.0.0.1:{PORT}")
    p.add_argument("--at", default="19:40", metavar="HH:MM", help="the hour of 22 December 2026 at which the clock stands")
    a = p.parse_args()
    dt.time.fromisoformat(a.at)
    build(a.at)
    if a.serve:
        uvicorn.run(sys.modules["app.main"].app, host="127.0.0.1", port=PORT, log_level="warning")
