import csv
import io
import json
import logging
import os
import random
import re
import secrets
import threading
import time
from contextlib import asynccontextmanager
from datetime import date, datetime, timedelta
from math import ceil, isfinite
from statistics import mean, median

from fastapi import APIRouter, BackgroundTasks, Body, Depends, FastAPI, HTTPException, Query, Request, Response
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from . import cardio, db, insights, notify, report, samples, scoring, tape_store
from .notify import debt

log = logging.getLogger("ring")

bearer = HTTPBearer(auto_error=False)


def auth(cred: HTTPAuthorizationCredentials | None = Depends(bearer)) -> None:
    token = os.environ.get("API_TOKEN", "")
    if not token or cred is None or not secrets.compare_digest(cred.credentials.encode(), token.encode()):
        raise HTTPException(401, "unauthorized")


def _hourly(metric: str, d: date) -> dict[int, float]:
    end = samples.midnight(d + timedelta(1)) - timedelta(seconds=1)  # exclude next midnight's lookback
    # 59m lookback: an hour with no sample stays empty instead of repeating the previous hour's value.
    out: dict[int, float] = {}
    for t, v in samples.grid(metric, samples.midnight(d), end, 3600, 3540).items():
        h = datetime.fromtimestamp(t, samples.tz()).hour
        out[h] = out.get(h, 0.0) + v  # DST fall-back: two hours share a local hour
    return out


def _after_noon(ts: float) -> int:
    """Local minutes after noon (as notify._bedtime): no wrap at midnight."""
    t = datetime.fromtimestamp(ts, samples.tz())
    return (t.hour * 60 + t.minute - 720) % 1440


def _stage_segs(start: float, end: float) -> list[tuple[float, float, int]]:
    """Ring stages as (from, to, stage) clipped to [start, end), minute-exact.

    A stage ends at the next stage point or at the end of its own ring session, so nothing carries into the day.
    Points with value 0 (end markers of app versions up to 4.2.4) are ignored: a mid-night sync left them inside the night.
    """
    lo, hi = (datetime.fromtimestamp(x, samples.tz()) for x in (start - 86400, end))
    ends = samples.raw("biometric_sleep_end_ts", lo, hi)
    for t, total in samples.raw("biometric_sleep_total_min", lo, hi).items():  # as _sessions: no end_ts before app v1.1
        ends.setdefault(t, t + total * 60)
    pts = [(t, int(v)) for t, v in samples.raw("biometric_sleep_stage", lo, hi).items() if v > 0]
    out = []
    for (t, st), nxt in zip(pts, [p[0] for p in pts[1:]] + [end]):
        a, b = max(t, start), min(nxt, end, max((e for s, e in ends.items() if s <= t < e), default=t))
        if b > a:
            out.append((a, b, st))
    return out


def _sessions(d: date) -> list[dict]:
    """Sessions ending on d, longest (main) first."""
    lo, hi = samples.midnight(d) - timedelta(hours=12), samples.midnight(d + timedelta(1))
    ends = samples.raw("biometric_sleep_end_ts", lo, hi)
    parts = {k: samples.raw(f"biometric_sleep_{k}_min", lo, hi) for k in ("total", "awake", "rem", "deep")}
    unstaged = samples.raw("biometric_sleep_unstaged", lo, hi)  # nights from the tape: no stages measured, deep None like REM
    for t, total in parts["total"].items():  # sessions pushed before app v1.1 have no end_ts
        ends.setdefault(t, t + total * 60)
    out = []
    for end in set(ends.values()):
        if datetime.fromtimestamp(end, samples.tz()).date() != d:
            continue
        start = min(t for t, v in ends.items() if v == end)
        out.append({"start": start, "end": end, **{f"{k}_min": parts[k].get(start, 0.0) for k in parts},
                    "rem_min": parts["rem"].get(start),
                    **({"deep_min": None} if start in unstaged else {})})  # no REM sample = not measured: None, not 0
    kept: list[dict] = []
    for s in sorted(out, key=lambda s: -s["total_min"]):
        if all(s["end"] <= k["start"] or s["start"] >= k["end"] for k in kept):  # overlap = re-sent copy, not a nap
            kept.append(s | {"total_min": max(s["total_min"] - s["awake_min"], 0.0)})  # wire total is end - start, awake included
    if kept:  # screen-on time inside the night is awake; sleep starts when the phone is put down
        m = kept[0]
        ring_awake = [(a, b) for a, b, st in _stage_segs(m["start"], m["end"]) if st == 4]  # wire stage 4 = awake (5 is the raw ring byte, never on the wire)
        s, e, a, m["phone_min"] = scoring.clip_night(m["start"], m["end"], m["awake_min"], _screen_on(lo, hi), ring_awake)
        if (s, e, a) != (m["start"], m["end"], m["awake_min"]):
            total = max((e - s) / 60 - a, 0.0)
            m |= {"start": s, "end": e, "awake_min": a, "total_min": total,
                  "rem_min": m["rem_min"] and min(m["rem_min"], total), "deep_min": m["deep_min"] and min(m["deep_min"], total)}
    if o := db.sleep_override(d):  # the user's bed/wake times replace the main session and any session inside their span
        span = (o[1] - o[0]) / 60
        n = kept[0] if kept else {"awake_min": 0.0, "rem_min": 0.0, "deep_min": 0.0}
        cap = {k: n[k] and min(n[k], span) for k in ("awake_min", "rem_min", "deep_min")}
        kept = [{"start": o[0], "end": o[1], "total_min": max(span - cap["awake_min"], 0.0), **cap,
                 "phone_min": n.get("phone_min", 0.0)}] + [s for s in kept[1:] if s["end"] <= o[0] or s["start"] >= o[1]]
    return kept


def _screen_on(lo: datetime, hi: datetime) -> list[tuple[float, float]]:
    """biometric_screen_on (1 on, 0 off) -> (on, off) intervals; an ON without an OFF (phone shut down)
    ends at the next screen event or hi, at most 30 min later."""
    out: list[tuple[float, float]] = []
    on: float | None = None
    for t, v in sorted(samples.raw("biometric_screen_on", lo, hi).items()):
        if v >= 0.5:
            if on is not None:
                out.append((on, min(t, on + 1800)))
            on = t
        elif on is not None:
            out.append((on, t))
            on = None
    if on is not None:
        out.append((on, min(on + 1800, hi.timestamp())))
    return out


def _dt(ts: float) -> datetime:
    return datetime.fromtimestamp(ts, samples.tz())


def _moments(d: date) -> list[dict]:
    """Made, not cancelled moments of d, ascending; a moment is moment_<kind> = 1, a 2 at the same second
    cancels it (as marks)."""
    out = [{"ts": t, "kind": k} for k in scoring.MOMENTS
           for t, v in samples.raw(f"moment_{k}", samples.midnight(d), samples.midnight(d + timedelta(1))).items() if v == 1]
    return sorted(out, key=lambda x: x["ts"])


def _because(d: date) -> list[dict]:
    return notify.because(d, _today())


def _now(d: date) -> dict:
    """The reply card: today's latest dose and window, still hours, and the feeling notes."""
    meds = [e["value"] for e in db.journal(d.isoformat()) if e["kind"] == "medication" and e["date"] == d.isoformat() and e["value"]]
    dose, dose_end = max(meds, default=None), None  # HH:MM sorts as text: latest dose by clock time
    if dose:
        h, m = (int(x) for x in dose.split(":"))
        total = (h * 60 + m + int(float(db.setting("medication_window_h")) * 60)) % 1440
        dose_end = f"{total // 60:02d}:{total % 60:02d}"
    return {"dose": dose, "dose_end": dose_end,
            "still_h": scoring.still_hours(_hourly("biometric_steps", d), datetime.now(samples.tz()).hour),
            "notes": {f: n for f in scoring.NOW_NOTES if (n := db.note(f"now_{f}"))},
            "mood": {m[5:]: next((v for v in reversed(samples.raw(m, samples.midnight(d), samples.midnight(d + timedelta(1)))
                                                       .values()) if v <= 5), None)
                     for m in ("mood_energy", "mood_valence")}}


def _score_day(d: date) -> None:
    goal, need = db.setting("step_goal"), db.setting("sleep_need_min")
    prior = db.days(d - timedelta(14), d - timedelta(1))

    def val(i: dict, k: str) -> float | None:  # sleep balance counts naps
        return i["sleep_min"] + (i.get("nap_min") or 0) if k == "sleep_min" and i.get(k) is not None else i.get(k)

    base = {k: scoring.baseline([val(p["inputs"], k) for p in prior])
            for k in ("rhr", "hrv", "sleep_min", "steps", "cardio_load", "temp")}
    week = [p["inputs"] for p in prior if p["date"] >= d - timedelta(7)]
    now = datetime.now(samples.tz())
    ss = _sessions(d)
    n = ss[0] if ss else None
    naps = [{k: x[k] for k in ("start", "end", "total_min")} for x in ss[1:] if x["total_min"] >= 20]

    asleep = ss + _sessions(d + timedelta(1))  # tonight's sleep starts on d but ends on d + 1

    def awake(ts: float) -> bool:
        return ts <= now.timestamp() and not any(x["start"] <= ts < x["end"] for x in asleep)

    pm = round(n["phone_min"]) if n else 0
    ev = (d - timedelta(1)).isoformat()  # auto journal row on the evening date, so insights pair it with this night
    if pm < 1:
        db.delete_phone_in_bed(ev)
    elif not db.query("SELECT 1 FROM journal WHERE date=? AND kind='phone_in_bed' AND value=?", (ev, str(pm))):
        db.add_journal(ev, "phone_in_bed", str(pm), None, int(time.time()))  # unchanged minutes keep their row id

    inputs: dict = {"sleep_min": n and n["total_min"], "nap_min": sum(x["total_min"] for x in naps)}
    extra: dict = {"naps": naps, "regularity": None, "spo2": None, "hr_low_t": None, "temp": None}
    sleep = ready = None
    cover = 0.0
    if n:
        s, e = datetime.fromtimestamp(n["start"], samples.tz()), datetime.fromtimestamp(n["end"], samples.tz())
        mid = datetime.fromtimestamp((n["start"] + n["end"]) / 2, samples.tz())
        week_n = [p["c"]["session"] for p in prior if p["date"] >= d - timedelta(6) and p["c"].get("session")] + [n]
        sd = scoring.regularity([_after_noon((x["start"] + x["end"]) / 2) for x in week_n])
        extra["regularity"] = {"sd_min": sd, "nights": len(week_n),
                               "bed_start_median": median(_after_noon(x["start"]) for x in week_n),
                               "bed_end_median": median(_after_noon(x["end"]) for x in week_n)}
        sleep = scoring.sleep_score({**n, "midpoint_h": mid.hour + mid.minute / 60, "regularity_sd": sd}, need)
        hrs = {t: v for t, v in samples.raw("biometric_hr_bpm", s, e).items() if v > 0}
        hr = list(hrs.values())
        # share of the night's hours (counted from its start) with a worn HR sample
        cover = len({int((t - n["start"]) // 3600) for t in hrs if t < n["end"]}) / max(ceil((n["end"] - n["start"]) / 3600), 1)
        low = scoring.low_index(hr) if hr else None
        hrv = [v for v in samples.raw("biometric_hrv_rmssd", s, e).values() if v > 0]
        sp = [v for v in samples.raw("biometric_spo2_pct", s, e).values() if v > 0]
        lo = [v for v in samples.raw("biometric_spo2_min_pct", s, e).values() if v > 0] or sp  # hourly minimums when the app sends them
        extra["spo2"] = {"mean": mean(sp), "min": min(lo), "low_count": sum(v < 90 for v in lo), "n": len(sp)} if sp else None
        extra["hr_low_t"] = list(hrs)[low] if hr else None
        night = {"sleep_score": sleep["score"], "need_min": need,
                 "hr_p10": sorted(hr)[int(0.1 * (len(hr) - 1))] if hr else None,
                 "hrv_mean": mean(hrv) if hrv else None,
                 "recovery_frac": low / len(hr) if hr else None}
        inputs |= {"rhr": night["hr_p10"], "hrv": night["hrv_mean"], "awake": n["awake_min"],
                   "recovery": night["recovery_frac"], "spo2": min(sp) if sp else None,
                   "bed_start": _after_noon(n["start"]), "bed_end": _after_noon(n["end"]),
                   "temp": scoring.night_temp(list(scoring.temp_clean(samples.raw("biometric_skin_temp_c", s, e), samples.raw("biometric_skin_temp_raw_c", s, e)).values()))}
        # evening HR from the noon before sleep start (after-noon minutes stay ascending); evidence only, never scored
        eve = samples.raw("biometric_hr_bpm", s - timedelta(minutes=inputs["bed_start"]), s)
        rhr = inputs["rhr"] or base["rhr"]
        inputs["wind_down"] = rhr and scoring.wind_down(
            [(_after_noon(t), v) for t, v in eve.items() if v > 0 and t < n["start"]], rhr)
        ev = [v for t, v in samples.raw("biometric_hr_bpm", s - timedelta(hours=3), s).items() if v > 0 and awake(t)]
        inputs["evening_hr"] = mean(ev) if ev else None  # awake() drops the sample at sleep start
        y = _hourly("biometric_steps", d - timedelta(1))
        ready = scoring.readiness_score(night, base, sum(y.values()) if y else None, goal)

    end = samples.midnight(d + timedelta(1)) - timedelta(seconds=1)
    raw = samples.raw("biometric_hr_bpm", samples.midnight(d), end)
    worn = {datetime.fromtimestamp(t, samples.tz()).hour for t, v in raw.items() if v > 0 and t <= now.timestamp()}
    day_hr = {t: v for t, v in raw.items() if v > 0 and awake(t)}
    awake_h = [h for h in range(24) if awake((samples.midnight(d) + timedelta(hours=h)).timestamp())]
    inputs["worn_hours"] = len(worn)
    wear = {"worn_hours": sum(h in worn for h in awake_h), "awake_hours": len(awake_h)}  # both over awake hours

    steps, cal = _hourly("biometric_steps", d), _hourly("biometric_calories", d)
    activity = None
    if steps:
        inputs |= {"steps": sum(steps.values()), "calories": sum(cal.values()) if cal else None}
        hours = [steps.get(h, 0.0) for h in awake_h if h in worn]  # ring off is not inactive
        goal_days = None
        if scoring.baseline([w.get("steps") for w in week]) is not None:
            goal_days = sum(1 for w in week if (w.get("steps") or 0) >= goal)
        activity = scoring.activity_score({"steps": inputs["steps"], "calories": inputs["calories"],
                                           "awake_hourly_steps": hours}, goal,
                                          scoring.baseline([w.get("calories") for w in week]), goal_days)
    st = [v for t, v in samples.raw("biometric_stress", samples.midnight(d), end).items() if v > 0 and awake(t)]
    zones = scoring.stress_zones(st) if st else None
    inputs["stress_load"] = zones and zones["stressed_hours"]
    br = db.breaths(d, d)
    for b in br:  # 1m step + 1m lookback = each raw stress sample once; "after" fills in on a later sync
        sw = samples.raw("biometric_stress", _dt(b["start"] - 3600), _dt(b["end"] + 3600))
        sides = [[v for t, v in sw.items() if v > 0 and ok(t)] for ok in
                 (lambda t: t < b["start"], lambda t: b["end"] < t <= b["end"] + 3600)]
        db.set_breath_stress(b["start"], *(mean(x) if x else None for x in sides))
    inputs["breath_min"] = sum(((b["end"] - b["start"]) / 60 for b in br), 0.0)

    cfg = db.settings()
    mh = cardio.max_hr(int(cfg["birth_year"]), d) if cfg["birth_year"] else None
    bounds = cardio.zones(mh, base["rhr"]) if mh and base["rhr"] else None
    steps_h = {int(samples.midnight(d).timestamp()) + 3600 * h: v for h, v in steps.items()}  # cardio keys by hour start
    load = cardio.load(day_hr, bounds) | {"bounds": bounds} if bounds else None
    workouts = cardio.workouts(day_hr, steps_h, bounds, awake, cfg["low_step_kind"]) if bounds else []
    for start, kind in db.workout_kinds(d).items():  # the user's label beats the guess, across rescores
        for w in workouts:
            if w["start"] - 600 <= start <= w["end"]:
                w["kind"], w["confirmed"] = kind, True
                break
    workouts = [w for w in workouts if w["kind"] != "none"]  # "not a workout": the user dismissed it
    for m in db.manual_workouts(d):  # entered by hand: replaces a detected session it overlaps; bpm / load only as measured
        seg = {t: v for t, v in day_hr.items() if m["start"] <= t < m["end"]}
        workouts = [w for w in workouts if w["end"] <= m["start"] or w["start"] >= m["end"]] + [{
            "start": m["start"], "end": m["end"], "minutes": (m["end"] - m["start"]) // 60,
            "avg_bpm": round(mean(seg.values())) if seg else None, "max_bpm": max(seg.values(), default=None),
            "load": cardio.load(seg, bounds)["load"] if bounds else None, "kind": m["kind"], "confirmed": True,
            "manual": True}]
    mo = {k: samples.raw(f"motion_{k}", samples.midnight(d), end) for k in ("still", "jerk", "level", "sampled")}
    mins = {t: (v, mo["jerk"].get(t, 0.0), mo["level"].get(t, 0.0), mo["sampled"].get(t, 0.0)) for t, v in mo["still"].items()}
    segs = [(int(t), int(t) + round(v * 60), k) for k in ("walk", "ride", "run")
            for t, v in samples.raw(f"phone_{k}", samples.midnight(d), end).items()]
    kinds = db.workout_kinds(d)

    def add(s: int, e: int, k: str, confirmed: bool, tag: str) -> None:  # replaces the detected sessions it overlaps
        nonlocal workouts
        seg = {t: v for t, v in day_hr.items() if s <= t < e}
        ok = bounds and seg and mean(seg.values()) >= 2 * bounds[0] - bounds[1]  # the cardio.workouts floor
        workouts = [w for w in workouts if w["end"] <= s or w["start"] >= e] + [{
            "start": s, "end": e, "minutes": (e - s) // 60,
            "avg_bpm": round(mean(seg.values())) if ok else None, "max_bpm": max(seg.values()) if ok else None,
            "load": cardio.load(seg, bounds)["load"] if ok else 0, "kind": k, "confirmed": confirmed, tag: True}]

    for s, e, k in scoring.moves(segs):  # noticed by the phone: replaces a detected session, yields to a manual one
        lab = next((v for st, v in kinds.items() if s - 600 <= st <= e), None)
        k = lab or ("workout" if k == "run" else k)
        if k == "none" or any(w.get("manual") and w["start"] < e and s < w["end"] for w in workouts):
            continue
        span = [m for t, m in mins.items() if s <= t < e]  # the ring sampled it and saw no ride minute: not confirmed
        unseen = k == "ride" and not lab and any(m[3] > 0 for m in span) and all(scoring.motion_label(*m) != "ride" for m in span)
        add(s, e, k, not unseen, "phone")
    for s, e in ((int(a), int(b)) for a, b in scoring.motion_rides(mins)):  # seen by the ring: yields to a manual or phone one
        lab = next((v for st, v in kinds.items() if s - 600 <= st <= e), None)
        if lab == "none" or any((w.get("manual") or w.get("phone")) and w["start"] < e and s < w["end"] for w in workouts):
            continue
        add(s, e, lab or "ride", bool(lab), "ring")
    workouts.sort(key=lambda w: w["start"])
    if any(w["minutes"] >= 20 or w["confirmed"] for w in workouts):  # auto journal row; a manual entry is never touched
        db.add_auto(d.isoformat(), "workout")
    else:
        db.delete_auto(d.isoformat(), "workout")
    dv = scoring.derived([(_dt(x["ts"]).hour * 60 + _dt(x["ts"]).minute, x["kind"]) for x in _moments(d)])
    for k in ("caffeine_late", "alcohol", "late_meal"):  # auto journal rows from moments; a manual entry is never touched
        if k in dv:
            db.add_auto(d.isoformat(), k)
        else:
            db.delete_auto(d.isoformat(), k)
    inputs |= {"cardio_load": load and load["load"], "fitness": cardio.fitness(mh, base["rhr"]),
               "restorative_min": cardio.restorative(day_hr, inputs.get("rhr") or base["rhr"], steps_h, awake)}
    day0 = samples.midnight(d).timestamp()
    motion = scoring.motion_day({t: m for t, m in mins.items() if awake(t)},
                                day0, max(0, ceil((min(end.timestamp() + 1, now.timestamp()) - day0) / 600))) if any(mo.values()) else None  # ring motion log (FW8d): kept out of inputs; None before the firmware logged it

    med = cfg["medication_started"]  # rhr/hrv baselines use only days on medication (new normal)
    window = {k: [p["inputs"].get(k) for p in prior if not med or k not in ("rhr", "hrv") or p["date"].isoformat() >= med]
              for k in scoring.DIRS}
    rb = {k: scoring.robust(v, scoring.FLOORS.get(k, 0.0)) for k, v in window.items()}
    sig = scoring.strain(inputs, rb)
    extra["temp"] = scoring.temp_state(inputs.get("temp"), window["temp"], rb["temp"])  # value, usual, learning state
    prev = next((p for p in prior if p["date"] == d - timedelta(1)), None)
    sig["streak"] = (((prev and prev["c"].get("signals")) or {}).get("streak", 0) + 1) if scoring.strain_night(sig) else 0
    sig["nights"] = sum(1 for v in window["rhr"] if v is not None)
    med_short = bool(med) and med > (d - timedelta(14)).isoformat() and rb["rhr"] is None
    sig["reason"] = "medication" if med_short else "baseline" if sig["index"] is None else None
    # evidence only, never logged: a workout (the evening's or today's) that reaches into the 3 h before sleep explains the HR
    late = bool(n) and any(w["end"] > n["start"] - 10800 and w["start"] < n["start"]
                           for w in ((prev and prev["c"].get("workouts")) or []) + workouts)
    suggest = scoring.suggest(inputs.get("evening_hr"),
                              scoring.robust([p["inputs"].get("evening_hr") for p in prior], 3.0), late)

    def conf(r: dict | None, coverage: float) -> str | None:  # evidence only: never changes a score
        c = r and r["contributors"]
        return c and scoring.confidence(coverage, sum(v is not None for v in c.values()), len(c))

    scores = tuple(r and r["score"] for r in (sleep, ready, activity))
    worn_share = wear["worn_hours"] / wear["awake_hours"] if wear["awake_hours"] else 0.0
    contributors = {"sleep": sleep and sleep["contributors"], "readiness": ready and ready["contributors"],
                    "activity": activity and activity["contributors"], "inputs": inputs, "stress": zones, "session": n,
                    "signals": sig, "sleep_extra": extra, "wear": wear, "cardio": load, "workouts": workouts,
                    "suggest": suggest, "motion": motion,
                    "confidence": {"sleep": conf(sleep, cover), "readiness": conf(ready, cover),
                                   "activity": conf(activity, worn_share)}}
    kept = {k: v for k, v in base.items() if v is not None}
    db.save_day(d, scores, contributors, kept)


RESCORE_LOCK = threading.Lock()  # startup backfill, PATCH /settings and ingest overlap; rescore never calls itself


def rescore(dates: set[date]) -> None:
    with RESCORE_LOCK:
        try:
            db.backup()  # a failed backup never blocks scoring
        except Exception:
            log.exception("backup failed")
        for d in sorted(dates):
            try:
                _score_day(d)
            except Exception:
                log.exception("rescore %s failed", d)
        try:
            notify.evaluate(dates)
        except Exception:
            log.exception("notify failed")


@asynccontextmanager
async def lifespan(_: FastAPI):
    db.init()
    # Score history pushed before the backend existed (or before a rule change); ingest only rescores pushed dates.
    days = int(os.environ.get("BACKFILL_DAYS", "14"))
    today = datetime.now(samples.tz()).date()
    if days > 0:
        threading.Thread(target=rescore, args=({today - timedelta(i) for i in range(days)},), daemon=True).start()
    yield


app = FastAPI(lifespan=lifespan)
api = APIRouter(dependencies=[Depends(auth)])


@app.get("/health")
def health() -> dict:
    return {"status": "ok"}


async def _raw_body(request: Request) -> bytes:
    return await request.body()


@api.post("/api/v1/import/prometheus")
def ingest(body: bytes = Depends(_raw_body)) -> Response:
    rows = samples.parse(body)
    if not rows:
        raise HTTPException(400, "no samples")
    samples.put(rows)
    rescore(samples.dates_in_body(body))  # scored before the 204: the app reads /today and reminders right after
    return Response(status_code=204)


@api.post("/api/v1/import/ringlog")
def ingest_tape(ring: str = "", start: str = "", body: bytes = Depends(_raw_body)) -> dict:
    """Raw bytes of a ring's tape (docs/newfw/TAPE.md) from position `start`; ring = the phone's own id for it.
    `end`: held without a gap up to here, so the phone may acknowledge the ring up to min(end, what it has read)."""
    if not re.fullmatch(r"[A-Za-z0-9_-]{1,64}", ring) or not re.fullmatch(r"[0-9]{1,10}", start) \
            or not 0 < len(body) <= tape_store.SECTORS * tape_store.SECTOR or int(start) + len(body) > 2 ** 32:
        raise HTTPException(400, "bad ring, start or body")
    at = int(start)
    try:
        end = tape_store.upload(ring, at, body)
    except ValueError as e:
        raise HTTPException(400, str(e))
    try:
        dates = tape_store.refresh(ring, at, at + len(body))
    except Exception:  # the bytes are safe: the phone may go on, the next upload tries again
        log.exception("tape metrics failed")
        dates = set()
    if dates:
        rescore(dates)
    return {"end": end}


def _today() -> date:
    return datetime.now(samples.tz()).date()


def _vitals() -> dict:
    now, out = datetime.now(samples.tz()), {}
    for k, expr in (("hr", "biometric_hr_bpm"), ("hrv", "biometric_hrv_rmssd"),
                    ("spo2", "biometric_spo2_pct"), ("battery", "ring_battery_pct")):
        try:
            s = [v for v in samples.raw(expr, now - timedelta(hours=24), now).values() if v > 0]  # as /hr
        except Exception:
            log.exception("vitals %s failed", k)
            s = []
        out[k] = s[-1] if s else None
    return out


def _off_gap(s: datetime, e: datetime) -> dict | None:
    """Longest ring-off stretch inside a night: ring_worn rows when present, else a run of >= 2 HR 0 readings
    bounded by the HR > 0 readings around it (or the night's edges)."""
    rw = samples.raw("ring_worn", s, e)
    best, a, k, on = None, None, 0, s.timestamp()
    for t, v in [*(rw or samples.raw("biometric_hr_bpm", s, e)).items(), (e.timestamp(), 1.0)]:
        if v > 0:
            if a is not None and (rw or k >= 2) and (best is None or t - a > best["end"] - best["start"]):
                best = {"start": a, "end": t}
            a, k, on = None, 0, t
        else:
            a, k = (t if rw else on) if a is None else a, k + 1
    return best


def _day(day: str | None) -> date:
    try:
        d = date.fromisoformat(day) if day else _today()
    except ValueError:
        raise HTTPException(422, "bad date")
    if not 1970 <= d.year <= 2100:  # year 1 / 9999 overflow date math
        raise HTTPException(422, "bad date")
    return d


def _what_if() -> dict | None:
    """Days like today from the user's last 90: evidence only, never changes a score. None while cardio is learning."""
    t = _today()
    m = notify.cardio_base(t)[0]
    if m is None:
        return None
    by = {r["date"]: r for r in db.days(t - timedelta(90), t)}
    hist = [(load, n["inputs"]["sleep_min"], n["readiness_score"]) for d, r in by.items()
            if (load := r["inputs"].get("cardio_load")) is not None and (n := by.get(d + timedelta(1)))
            and n["inputs"].get("sleep_min") is not None and n["readiness_score"] is not None]
    # 100 = any readiness in the "recovered" band; its low edge is where a hard day starts
    return scoring.what_if(hist, cardio.target(100, m)["lo"], db.setting("sleep_need_min"))


def _guess(d: date, on: bool, ready: int | None) -> dict:
    """Guess first: d's own row, plus stats and pairs over the 30 days ending at d (mornings with both numbers)."""
    g = db.guesses(d - timedelta(29), d)
    rows = [(r["felt"], r["readiness_score"], g[r["date"].isoformat()]["verdict"])
            for r in db.days(d - timedelta(29), d) if r["felt"] is not None and r["readiness_score"] is not None]
    mine = g.get(d.isoformat())
    return {"on": on, "pending": on and d == _today() and ready is not None and mine is None,
            "value": mine and mine["value"], "verdict": mine and mine["verdict"],
            "stats": scoring.guess_stats(rows), "days": [[a, b] for a, b, _ in rows[-14:]]}


def _drive() -> dict | None:
    """Drive check facts as of now, from the stored sessions and naps of yesterday and today (what the app shows)."""
    now = time.time()
    ss = [(x["start"], x["end"], x["total_min"]) for r in db.days(_today() - timedelta(1), _today())
          for x in [r["c"].get("session"), *(r["c"].get("sleep_extra") or {}).get("naps", [])]
          if x and "total_min" in x and x["end"] <= now]  # a row without minutes (test fixtures) is no session
    if not ss:
        return None
    hr = samples.raw("biometric_hr_bpm", _dt(max(e for _, e, _ in ss)), _dt(now))
    return scoring.drive(now, ss, {int(t // 3600) for t, v in hr.items() if v > 0})


def _last_time() -> dict | None:
    """Last time, as of today: insights.last_time plus the user's note for its key."""
    lt = insights.last_time(*notify.episodes(_today()), _today())
    if lt:
        lt["note"] = db.note(lt["key"])
        if lt["why"] == "signals" and not lt["before"] and not lt["note"]:  # nothing to look back at
            return None
    return lt


@api.put("/notes/{key}")
def put_note(key: str, body: dict = Body(...)) -> dict:
    """A note to yourself for the next time `key` happens; empty text removes it. Returns /today."""
    text, kinds = body.get("text"), key.split("+")
    if not (key == "signals" or kinds == sorted(set(kinds)) and all(k in scoring.EXPLAIN for k in kinds)
            or key.startswith("now_") and key[4:] in scoring.NOW_NOTES) \
            or not isinstance(text, str) or len(text) > 280:
        raise HTTPException(422, "bad key or text")
    db.set_note(key, text.strip(), int(time.time()))
    return today(_today().isoformat())


@api.get("/today")
def today(day: str | None = Query(None, alias="date")) -> dict:
    d = _day(day)
    rows = db.days(d - timedelta(13), d)
    n = sum(1 for r in rows if r["inputs"].get("sleep_min") is not None)
    row = next((r for r in rows if r["date"] == d), None) or {"c": {}, "inputs": {}}
    sig = row["c"].get("signals") or {"index": None, "level": None, "flags": {}, "streak": 0, "reason": "baseline"}
    m, days = notify.cardio_base(d)
    wk = db.breaths(d - timedelta(6), d)
    mins = lambda xs: round(sum((b["end"] - b["start"]) / 60 for b in xs), 1)
    cfg = db.settings()
    status = "needs_age" if not cfg["birth_year"] else "learning" if m is None else "ok"
    wd = [v for r in db.days(_today() - timedelta(13), _today()) if (v := r["inputs"].get("wind_down")) is not None]
    return {
        "status": "ok" if n >= 5 else "learning", "date": d.isoformat(), "baseline_days": f"{n}/14",
        "calm": cfg["calm"] == "1", "guess": _guess(d, cfg["guess"] == "1", row.get("readiness_score")),
        "drive": _drive() if d == _today() else None, "last_time": _last_time() if d == _today() else None,
        "confidence": row["c"].get("confidence"), "suggest": row["c"].get("suggest"),
        **{k: {"score": row.get(f"{k}_score"), "contributors": row["c"].get(k)} for k in ("sleep", "readiness", "activity")},
        "stress": row["c"].get("stress"),
        "resilience": scoring.resilience([r["inputs"].get("stress_load") for r in rows],
                                         [r["readiness_score"] for r in rows]),
        "vitals": _vitals(),
        "wear": {**(row["c"].get("wear") or {}), "off_since": notify.off_since(datetime.now(samples.tz())) if d == _today() else None},
        "moments": _moments(d), "now": _now(d) if d == _today() else None,
        "because": {"today": _because(d), "yesterday": _because(d - timedelta(1))} if d == _today() else None,
        "signals": {**sig, "status": "learning" if sig["reason"] else "ok", "explain": notify.explain(_today())},
        "inputs": row["inputs"], "temp": (row["c"].get("sleep_extra") or {}).get("temp"),
        "cardio": {"status": status, "load": row["inputs"].get("cardio_load"),
                   "minutes": (row["c"].get("cardio") or {}).get("minutes"), "days": days,
                   "target": cardio.target(row.get("readiness_score"), m) if status == "ok" else None},
        "workouts": row["c"].get("workouts", []),
        "motion": row["c"].get("motion"),
        **({"breathe": {"today_min": mins([b for b in wk if _dt(b["start"]).date() == d]), "week_min": mins(wk),
                        "sessions": len(wk)}} if wk or db.query("SELECT 1 FROM breath_session LIMIT 1") else {}),
        "tonight": {"bedtime": notify.bedtime_window(_today()), "debt": debt(_today()), "plan": notify.tonight(_today()),
                    "wind_down_usual": median(wd) if len(wd) >= 5 else None,  # minutes after noon, 14 nights
                    "what_if": _what_if()},
    }


@api.post("/guess")
def post_guess(body: dict = Body(...)) -> dict:
    """This morning's readiness guess, or value null for "Just show me"; the first answer of the day stands."""
    value = body.get("value")
    if body.get("date") != _today().isoformat() or not (value is None or _int(value, 0, 100)):
        raise HTTPException(422, "bad date or value")
    db.add_guess(_today(), value, int(time.time()))
    return today(body["date"])


@api.post("/guess/verdict")
def post_verdict(body: dict = Body(...)) -> dict:
    """The evening answer: which band the day turned out to be."""
    if body.get("date") != _today().isoformat() or not _int(body.get("verdict"), 0, 2) \
            or not db.set_verdict(_today(), body["verdict"]):
        raise HTTPException(422, "bad date or verdict, or no guess today")
    return today(body["date"])


@api.get("/sleep")
def sleep(day: str | None = Query(None, alias="date")) -> dict:
    d = _day(day)
    row = next(iter(db.days(d, d)), {"c": {}})
    n = row["c"].get("session")
    stages: list[dict] = []
    hr: list[dict] = []
    temp: list[dict] = []
    if n:
        s, e = (datetime.fromtimestamp(n[k], samples.tz()) for k in ("start", "end"))
        segs = _stage_segs(n["start"], n["end"])
        for i, (a, b, st) in enumerate(segs):
            stages.append({"t": a, "stage": st})
            if b < n["end"] and (i + 1 == len(segs) or segs[i + 1][0] > b):  # the ring session ended here: the chart stops
                stages.append({"t": b, "stage": 0})
        hr = [{"t": t, "bpm": v} for t, v in samples.raw("biometric_hr_bpm", s, e).items() if v > 0]  # as _score_day
        # only the sleep window: awake, an R09 off the finger still logs (room or charger temperature)
        temp = [{"t": t, "c": v} for t, v in scoring.temp_clean(samples.raw("biometric_skin_temp_c", s, e), samples.raw("biometric_skin_temp_raw_c", s, e)).items()]
    mids = [(r["date"].weekday(), (i["bed_start"] + i["bed_end"]) / 2) for r in db.days(d - timedelta(27), d)
            if (i := r["inputs"]).get("bed_start") is not None]
    return {"date": d.isoformat(), "status": "ok" if n else "learning", "score": row.get("sleep_score"),
            "contributors": row["c"].get("sleep"), "session": n, "stages": stages,
            "naps": (row["c"].get("sleep_extra") or {}).get("naps", []), "hr": hr, "temp": temp, "sleep_extra": row["c"].get("sleep_extra"),
            "hr_low": hr[scoring.low_index([p["bpm"] for p in hr])] if hr else None,
            "debt": debt(d), "bedtime": notify.bedtime_window(_today()), "plan": notify.tonight(_today()),
            "jetlag": scoring.social_jetlag(mids),
            "edited": db.sleep_override(d) is not None, "phone_min": round(n.get("phone_min", 0)) if n else 0,
            "off_gap": _off_gap(s, e) if n else None}


@api.patch("/sleep")
def patch_sleep(body: dict = Body(...)) -> dict:
    d, start, end = _day(str(body.get("date"))), body.get("start"), body.get("end")
    if not all(_int(v, 0, 2**32) for v in (start, end)) or not 0 < end - start <= 16 * 3600:
        raise HTTPException(422, "bad start or end")
    if datetime.fromtimestamp(end, samples.tz()).date() != d:  # the night belongs to the day it ends on, as _sessions
        raise HTTPException(422, "end not on date")
    db.set_sleep_override(d, start, end)
    _score_day(d)
    return sleep(d.isoformat())


@api.delete("/sleep")
def delete_sleep(day: str = Query(..., alias="date")) -> dict:
    d = _day(day)
    db.delete_sleep_override(d)
    _score_day(d)
    return sleep(d.isoformat())


SCORES = {"sleep": "sleep_score", "readiness": "readiness_score", "activity": "activity_score"}
INPUTS = ("rhr", "hrv", "steps", "sleep_min", "stress_load", "bed_start", "cardio_load", "restorative_min", "fitness",
          "breath_min", "temp")


@api.get("/trends")
def trends(metric: str, days: int = 30) -> dict:
    if metric not in SCORES and metric not in INPUTS and metric != "strain":
        raise HTTPException(422, "unknown metric")
    end = _today()
    start = end - timedelta(min(max(days, 1), 365) - 1)
    base = db.baselines(metric, start, end) if metric in INPUTS else {}
    pts = [{"date": r["date"].isoformat(),
            "value": r[SCORES[metric]] if metric in SCORES else
            (r["c"].get("signals") or {}).get("index") if metric == "strain" else r["inputs"].get(metric),
            "baseline": base.get(r["date"].isoformat())} for r in db.days(start, end)]
    return {"metric": metric, "days": days, "points": pts}


def _week(end: date) -> dict:
    """7 days ending at end: per-day values, means over days that have them, best/worst night by sleep score."""
    rows = {r["date"]: r for r in db.days(end - timedelta(6), end)}
    days = []
    for i in range(7):
        d = end - timedelta(6 - i)
        r = rows.get(d) or {"c": {}, "inputs": {}}
        days.append({"date": d.isoformat(), **{k: r.get(v) for k, v in SCORES.items()},
                     "steps": r["inputs"].get("steps"), "sleep_min": r["inputs"].get("sleep_min"),
                     "strain": (r["c"].get("signals") or {}).get("index")})

    def avg(k: str) -> float | None:
        v = [x[k] for x in days if x[k] is not None]
        return round(mean(v), 1) if v else None

    nights = [{"date": x["date"], "score": x["sleep"]} for x in days if x["sleep"] is not None]
    steps = [x["steps"] for x in days if x["steps"] is not None]
    return {"start": days[0]["date"], "end": end.isoformat(), "days": days, "means": {k: avg(k) for k in SCORES},
            "scored_days": sum(any(x[k] is not None for k in SCORES) for x in days),
            "best_night": max(nights, key=lambda x: x["score"], default=None),
            "worst_night": min(nights, key=lambda x: x["score"], default=None),
            "steps_total": sum(steps) if steps else None, "sleep_avg_min": avg("sleep_min")}


@api.get("/week")
def week(end: str | None = None) -> dict:
    e = _day(end)
    return {**_week(e), "previous": _week(e - timedelta(7))}


@api.get("/report")
def get_report(day: str | None = Query(None, alias="date"), given: list[str] = Query([])) -> dict:
    """Report cards for the on-phone writer: report.py decides, this only gathers what /today and /week already use.
    given = the advice lines the phone showed the day before, as this backend sent them (followed up today)."""
    if len(given) > 50 or any(len(g) > 300 for g in given):
        raise HTTPException(422, "bad given")
    d, cfg = _day(day), db.settings()
    rows = db.days(d - timedelta(13), d)
    ready = next((r["readiness_score"] for r in rows if r["date"] == d), None)
    m, eps = notify.cardio_base(d)[0], notify.episodes(d)[0]
    ctx = {"calm": cfg["calm"] == "1", "guess_pending": cfg["guess"] == "1" and d.isoformat() not in db.guesses(d, d),
           "plan": notify.tonight(d), "window": notify.bedtime_window(d),
           "debt": debt(d), "target": cardio.target(ready, m) if cfg["birth_year"] else None,
           "moments": _moments(d - timedelta(1)), "because": notify.because(d - timedelta(1), d),
           "explain": notify.explain(d), "tz": samples.tz(), "given": given,
           "closed": next((e for i in range(3) if (e := insights.closed_today(eps, d - timedelta(i)))), None)}
    return {"date": d.isoformat(), "cards": report.cards(d, rows, ctx)}


@api.get("/report/week")
def get_report_week(start: str | None = None) -> dict:
    """The Last week report's data: a finished Mon to Sun week (default the last one), per-day values and cards."""
    t = _today()
    s = _day(start) if start else t - timedelta(t.weekday() + 7)
    if s.weekday() != 0 or s + timedelta(6) >= t:
        raise HTTPException(422, "start must be the Monday of a finished week")
    by = _by_day(MIND, s - timedelta(7), s + timedelta(6))
    on: dict[str, set[str]] = {}  # kind -> the week's evenings that had it (auto rows too)
    for e in db.journal(s.isoformat()):
        if e["kind"] in report.WEEK_EFFECTS and e["date"] <= (s + timedelta(6)).isoformat():
            on.setdefault(e["kind"], set()).add(e["date"])
    # the effect as known after the week's last night; notify.because lists every night kind of the day it is given
    effects = [{**b, "nights": len(ds)} for k, ds in on.items() if len(ds) >= 2
               for b in notify.because(date.fromisoformat(min(ds)), s + timedelta(7)) if b["kind"] == k]
    return report.week_cards(s, db.days(s - timedelta(14), s + timedelta(6)),
                             {"calm": db.settings()["calm"] == "1", "need_min": db.setting("sleep_need_min"),
                              "mind": {s + timedelta(i): _mind_day(by, s + timedelta(i)) for i in range(-7, 7)},
                              "effects": effects})


@api.get("/timeline")
def get_timeline(day: str | None = Query(None, alias="date")) -> dict:
    """The day's recorded events for the Reports page's timeline (report.timeline decides the shape)."""
    d = _day(day)
    row = next(iter(db.days(d, d)), {"c": {}})
    doses = [samples.midnight(d).replace(hour=int(e["value"][:2]), minute=int(e["value"][3:])).timestamp()
             for e in db.journal(d.isoformat()) if e["kind"] == "medication" and e["date"] == d.isoformat() and e["value"]]
    mid = samples.midnight(d)
    steps = {(mid + timedelta(hours=h)).timestamp(): v for h, v in _hourly("biometric_steps", d).items()}
    return {"date": d.isoformat(),
            "events": report.timeline(row["c"].get("session"), row["c"].get("workouts") or [], _moments(d), doses,
                                      steps, db.settings()["calm"] == "1")}


def _move_ok(m: object) -> bool:
    return isinstance(m, dict) and m.get("kind") in ("walk", "ride", "run") and _int(m.get("start"), 0, 2**40) \
        and _int(m.get("end"), m["start"] + 1, m["start"] + 12 * 3600)


@api.post("/report/update")
def report_update(body: dict = Body(...)) -> dict:
    """'Update me': what changed since the last note (since, epoch s) and the advice that fits now; given = advice lines
    already given today, moves = the phone's walks and rides ({start, end, kind}) not yet synced."""
    now = time.time()
    since, given, moves = body.get("since"), body.get("given", []), body.get("moves", [])
    if not _int(since, 0, int(now)) or not isinstance(given, list) or len(given) > 50 \
            or not all(isinstance(g, str) and len(g) <= 300 for g in given) \
            or not isinstance(moves, list) or len(moves) > 50 or not all(_move_ok(m) for m in moves):
        raise HTTPException(422, "bad since, given or moves")
    d, cfg = _today(), db.settings()
    row = next(iter(db.days(d, d)), {"c": {}})
    ws = row["c"].get("workouts") or []
    ws = sorted(ws + [{"start": m["start"], "end": m["end"], "minutes": (m["end"] - m["start"]) // 60,
                       "kind": "workout" if m["kind"] == "run" else m["kind"]}
                      for m in moves if not any(w["start"] < m["end"] and m["start"] < w["end"] for w in ws)],
                key=lambda w: w["start"])
    steps, mid = _hourly("biometric_steps", d), samples.midnight(d)
    hr = [v for v in samples.raw("biometric_hr_bpm", _dt(since), _dt(now)).values() if v > 0]
    usual = list(_day_hr(db.days(d - timedelta(14), d - timedelta(1)), d - timedelta(14), d - timedelta(1)).values())
    p = notify.tonight(d)
    # shortcut: steps are hourly, so only hours starting after the note count; the note's own hour is left out
    day_ = {"moments": _moments(d), "workouts": ws, "steps_today": sum(steps.values()),
            "steps_since": sum(v for h, v in steps.items() if (mid + timedelta(hours=h)).timestamp() >= since),
            "stressed_min": 30 * sum(v > 75 for v in samples.raw("biometric_stress", _dt(since), _dt(now)).values()),
            "hr_since": mean(hr) if hr else None, "hr_usual": mean(usual) if usual else None}
    ctx = {"calm": cfg["calm"] == "1", "tz": samples.tz(), "step_goal": float(cfg["step_goal"]),
           "bed": p and (mid + timedelta(hours=12, minutes=p["in_bed_by_min"])).timestamp()}
    return report.update(now, since, day_, given, ctx)


EXPORT = ("sleep_min", "nap_min", "rhr", "hrv", "spo2_min", "steps", "cardio_load", "stress_load", "temp")


@api.get("/export.csv")
def export_csv(days: int = Query(90, ge=1, le=365)) -> Response:
    """One row per day, oldest first; a day without data keeps its row with empty cells."""
    start = _today() - timedelta(days - 1)
    rows = {r["date"]: r for r in db.days(start, _today())}
    entries = db.journal(start.isoformat())
    bp = {p["date"]: p for p in insights.bp(entries)}  # ascending: the day's last reading wins
    kinds: dict[str, set[str]] = {}
    for e in entries:
        kinds.setdefault(e["date"], set()).add(e["kind"])
    buf = io.StringIO()
    w = csv.writer(buf)
    w.writerow(["date", *SCORES.values(), *EXPORT, "bp_sys", "bp_dia", "journal"])
    for n in range(days):
        d = (start + timedelta(n)).isoformat()
        r = rows.get(start + timedelta(n)) or {"c": {}, "inputs": {}}
        spo2 = (r["c"].get("sleep_extra") or {}).get("spo2") or {}  # the night's true minimum; older days: lowest hourly mean
        v = {**r["inputs"], "spo2_min": spo2.get("min", r["inputs"].get("spo2"))}
        cells = [*(r.get(k) for k in SCORES.values()), *(v.get(k) for k in EXPORT),
                 bp.get(d, {}).get("sys"), bp.get(d, {}).get("dia")]
        w.writerow([d, *(round(x, 1) if isinstance(x, float) else x for x in cells), ";".join(sorted(kinds.get(d, ())))])
    return Response(buf.getvalue(), media_type="text/csv")


EFFECT_METRICS = ("sleep_score", "readiness_score", "hrv", "rhr", "temp", "bed_start")


def _month(first: date) -> dict:
    """One calendar month (future days left out), shaped like _week; effects split nights as insights.kinds does."""
    last = (first.replace(day=28) + timedelta(4)).replace(day=1) - timedelta(1)
    rows = db.days(first, last + timedelta(1))  # + the night after the last day, for effects
    by = {r["date"]: r for r in rows}
    days, rest, wk = [], [], {"count": 0, "minutes": 0, "load": 0.0, "by_kind": {"walk": 0, "ride": 0, "workout": 0}}
    for i in range((min(last, _today()) - first).days + 1):
        d = first + timedelta(i)
        r = by.get(d) or {"c": {}, "inputs": {}}
        ws = r["c"].get("workouts") or []
        rest.append(r["inputs"].get("restorative_min"))
        for w in ws:
            wk["count"] += 1
            wk["minutes"] += w["minutes"]
            wk["load"] += w["load"] or 0
            wk["by_kind"][w["kind"]] = wk["by_kind"].get(w["kind"], 0) + 1
        days.append({"date": d.isoformat(), **{k: r.get(v) for k, v in SCORES.items()},
                     "steps": r["inputs"].get("steps"), "sleep_min": r["inputs"].get("sleep_min"),
                     "cardio_load": r["inputs"].get("cardio_load"), "workouts": len(ws)})
    wk["load"] = round(wk["load"], 1)

    def avg(k: str, xs: list[dict] = days) -> float | None:
        v = [x[k] for x in xs if x[k] is not None]
        return round(mean(v), 1) if v else None

    scored = [any(x[k] is not None for k in SCORES) for x in days]
    weeks = [{"start": days[i]["date"], "end": days[i + 6]["date"], "readiness": avg("readiness", days[i:i + 7])}
             for i in range(len(days) - 6) if sum(scored[i:i + 7]) >= 4]
    steps = [x["steps"] for x in days if x["steps"] is not None]

    nt, logged = insights.nights(rows), {}
    for e in db.journal(first.isoformat()):
        if e["date"] <= last.isoformat() and e["kind"] not in ("medication", "bp", "note"):
            logged.setdefault(e["kind"], set()).add(e["date"])
    effects = []
    for kind, on in logged.items():
        if len(on) < 3:
            continue
        nxt = [(x["date"] in on, nt[d]) for x in days if (d := date.fromisoformat(x["date"]) + timedelta(1)) in nt]
        res = insights.compare([o for w, o in nxt if w], [o for w, o in nxt if not w], EFFECT_METRICS)
        top = max((e for e in res.get("all", []) if e["strong"]), key=lambda e: abs(e["z"]), default=None)
        if top:
            effects.append({"kind": kind, "metric": top["metric"], "delta": top["delta"], "n_with": top["n_with"],
                            "n_without": top["n_without"], "z": top["z"]})
    effects = [{k: v for k, v in e.items() if k != "z"} for e in sorted(effects, key=lambda e: -abs(e["z"]))[:3]]

    return {"month": first.strftime("%Y-%m"), "start": first.isoformat(), "end": last.isoformat(), "days": days,
            "means": {k: avg(k) for k in SCORES}, "scored_days": sum(scored),
            "best_week": max((w for w in weeks if w["readiness"] is not None), key=lambda w: w["readiness"], default=None),
            "steps_total": sum(steps) if steps else None, "sleep_avg_min": avg("sleep_min"),
            "restorative_avg_min": avg("r", [{"r": v} for v in rest]),
            "workouts": wk, "effects": effects}


@api.get("/month")
def month(m: str | None = Query(None, alias="month")) -> dict:
    try:
        first = date.fromisoformat(f"{m}-01") if m else _today().replace(day=1)
    except ValueError:
        raise HTTPException(422, "bad month")
    if m and not (re.fullmatch(r"\d{4}-\d{2}", m) and 1970 <= first.year <= 2100):  # year 1 / 9999 overflow date math
        raise HTTPException(422, "bad month")
    prev = _month((first - timedelta(1)).replace(day=1))
    return {**_month(first), "previous": {"means": prev["means"], "scored_days": prev["scored_days"]}}


@api.get("/hr")
def hr(hours: int = 24, day: str | None = Query(None, alias="date")) -> dict:
    now = datetime.now(samples.tz())
    if day:
        d = _day(day)
        s = samples.raw("biometric_hr_bpm", samples.midnight(d), min(samples.midnight(d + timedelta(1)), now))
    else:
        s = samples.raw("biometric_hr_bpm", now - timedelta(hours=min(max(hours, 1), 48)), now)
    return {"points": [{"t": t, "bpm": v} for t, v in s.items() if v > 0], **({"breaths": _breaths(d)} if day else {})}


def _breaths(d: date) -> list[dict]:
    return [{**b, "points": [{"t": t, "bpm": v} for t, v in
                             samples.raw("biometric_breath_hr_bpm", _dt(b["start"]), _dt(b["end"])).items()]}
            for b in db.breaths(d, d)]


def _int(v: object, lo: int, hi: int) -> bool:
    return isinstance(v, int) and not isinstance(v, bool) and lo <= v <= hi


@api.post("/breathe")
def breathe(body: dict = Body(...)) -> dict:
    start, end, rounds, pts = body.get("start"), body.get("end"), body.get("rounds"), body.get("samples", [])
    feel = body.get("feel_before"), body.get("feel_after")
    if (not _int(start, 0, 2**40) or not _int(end, start + 1, start + 3600) or not _int(rounds, 1, 30)
            or not all(f is None or _int(f, 1, 5) for f in feel)):
        raise HTTPException(422, "bad session")
    if not isinstance(pts, list) or len(pts) > 1200 or not all(
            isinstance(p, list) and len(p) == 2 and _num(p[0], start, end) and _num(p[1], 30, 220) for p in pts):
        raise HTTPException(422, "bad samples")
    bpm = [p[1] for p in sorted(pts)]
    db.add_breath({"start": start, "end": end, "rounds": rounds, "hr_start": bpm[0] if bpm else None,
                   "hr_end": bpm[-1] if bpm else None, "hr_min": min(bpm, default=None), "feel_before": feel[0],
                   "feel_after": feel[1], "stress_before": None, "stress_after": None})
    if pts:
        samples.put([("biometric_breath_hr_bpm", int(t * 1000), b) for t, b in pts])
    d = _dt(start).date()
    rescore({d})
    return next(b for b in _breaths(d) if b["start"] == start)


@api.get("/activity")
def activity(day: str | None = Query(None, alias="date")) -> dict:
    d, now = _day(day), datetime.now(samples.tz())
    n = 24 if d < now.date() else now.hour + 1 if d == now.date() else 0
    m = {k: _hourly(f"biometric_{k}", d) for k in ("steps", "calories", "distance_meters")}
    raw = samples.raw("biometric_hr_bpm", samples.midnight(d), samples.midnight(d + timedelta(1)) - timedelta(seconds=1))
    worn = {datetime.fromtimestamp(t, samples.tz()).hour for t, v in raw.items() if v > 0}
    # biometric_calories is raw ring units (tens of small calories on current firmware): / 100 = kcal.
    # shortcut: old firmware (no new-calorie flag in the 0xf0 header) sends small calories, / 1000; read the flag if that ring shows up.
    return {"date": d.isoformat(), "hours": [{"h": h, "steps": m["steps"].get(h, 0.0), "calories": m["calories"].get(h, 0.0) / 100,
                                              "distance_m": m["distance_meters"].get(h, 0.0), "worn": h in worn}
                                             for h in range(n)]}


@api.get("/stress")
def stress(day: str | None = Query(None, alias="date")) -> dict:
    d = _day(day)
    s = samples.raw("biometric_stress", samples.midnight(d), min(samples.midnight(d + timedelta(1)), datetime.now(samples.tz())))
    return {"date": d.isoformat(), "points": [{"t": t, "v": v} for t, v in s.items() if v > 0]}


HHMM = re.compile(r"([01]\d|2[0-3]):[0-5]\d")


def _num(v: object, lo: float, hi: float) -> bool:
    return isinstance(v, (int, float)) and not isinstance(v, bool) and lo <= v <= hi


def _bp_ok(v: object) -> bool:
    m = re.fullmatch(r"(\d{2,3})/(\d{2,3})", v) if isinstance(v, str) else None
    return bool(m) and 70 <= int(m[1]) <= 250 and 40 <= int(m[2]) <= 150


@api.get("/journal")
def list_journal(days: int = 30) -> dict:
    since = _today() - timedelta(min(max(days, 1), 365) - 1)
    return {"entries": db.journal(since.isoformat()), "kinds": list(db.KINDS)}


def _by_day(metrics: tuple[str, ...], start: date, end: date) -> dict[str, dict[date, dict[float, float]]]:
    """{metric: {local date: {ts: value}}} for start..end."""
    lo, hi = samples.midnight(start), samples.midnight(end + timedelta(1))
    by: dict[str, dict[date, dict[float, float]]] = {}
    for m in metrics:
        for t, v in samples.raw(m, lo, hi).items():
            by.setdefault(m, {}).setdefault(_dt(t).date(), {})[t] = v
    return by


MIND = scoring.SCALES + tuple(f"moment_{k}" for k in scoring.FEELINGS + scoring.OLD_FEELINGS)


def _mind_day(by: dict[str, dict[date, dict[float, float]]], d: date) -> dict:
    """A day's scales (see scoring.scale) and feeling taps by kind, from _by_day(MIND, ...)."""
    return {m.split("_")[1]: scoring.scale(m, by.get(m, {}).get(d, {})) for m in scoring.SCALES} \
        | {"feelings": {k[7:]: n for k, s in by.items() if k.startswith("moment_")
                        and (n := sum(v == 1 for v in s.get(d, {}).values()))}}


@api.get("/mind")
def mind(days: int = 90) -> dict:
    """Per day, oldest first: the scales (see scoring.scale), feeling taps by kind, load tags, the dose in mg
    (the dose step's, null before the first); plus every questionnaire total in the range."""
    end = _today()
    start = end - timedelta(min(max(days, 1), 365) - 1)
    lo, hi = samples.midnight(start), samples.midnight(end + timedelta(1))
    by = _by_day(MIND, start, end)
    steps = json.loads(db.settings()["medication_doses"])
    load: dict[str, list[str]] = {}
    for e in db.journal(start.isoformat()):
        if e["kind"].startswith("load_"):
            load.setdefault(e["date"], []).append(e["kind"])
    out = []
    for i in range((end - start).days + 1):
        d = start + timedelta(i)
        out.append({"date": d.isoformat()} | _mind_day(by, d)
                   | {"load": sorted(load.get(d.isoformat(), [])), "mg": insights.mg(steps, d.isoformat())})
    return {"days": out, "phq": _phq(lo, hi)}


def _phq(lo: datetime, hi: datetime) -> list[dict]:
    return [{"ts": t, "total": v} for t, v in samples.raw("phq9_total", lo, hi).items()]


@api.delete("/mind/phq")
def delete_phq(ts: float) -> dict:
    """Removes one questionnaire result (ts as /mind gives it); replies with the results /mind lists by default."""
    if not isfinite(ts) or ts <= 0:
        raise HTTPException(422, "bad ts")
    if not samples.delete_phq(round(ts * 1000)):
        raise HTTPException(404, "no result there")
    end = _today()
    return {"phq": _phq(samples.midnight(end - timedelta(89)), samples.midnight(end + timedelta(1)))}


@api.post("/journal")
def add_journal(body: dict = Body(...)) -> dict:
    kind, value, note = body.get("kind"), body.get("value"), body.get("note")
    try:
        d = date.fromisoformat(body.get("date"))
    except (TypeError, ValueError):
        raise HTTPException(422, "bad date")
    if d > _today() or kind not in db.KINDS or kind in ("breathe", "phone_in_bed"):  # breathe: POST /breathe only; phone_in_bed: auto
        raise HTTPException(422, "bad date or kind")
    if note is not None and (not isinstance(note, str) or len(note) > 200):
        raise HTTPException(422, "bad note")
    note = note.strip() or None if note else None
    ok = {"medication": isinstance(value, str) and HHMM.fullmatch(value), "bp": _bp_ok(value),
          "note": value is None and note}.get(kind, value is None)
    if not ok:
        raise HTTPException(422, "bad value")
    return {"status": "ok", "id": db.add_journal(d.isoformat(), kind, value, note, int(time.time()))}


def _day_hr(rows: list[dict], start: date, end: date) -> dict[date, float]:
    """Mean awake HR per day; one range query."""
    sess = [(r["c"]["session"]["start"], r["c"]["session"]["end"]) for r in rows if r["c"].get("session")]
    try:
        s = samples.raw("biometric_hr_bpm", samples.midnight(start), samples.midnight(end + timedelta(1)))
    except Exception:
        log.exception("day_hr failed")
        return {}
    by: dict[date, list[float]] = {}
    for t, v in s.items():
        if v > 0 and not any(a <= t < b for a, b in sess):
            by.setdefault(datetime.fromtimestamp(t, samples.tz()).date(), []).append(v)
    return {d: mean(v) for d, v in by.items()}


@api.get("/journal/insights")
def journal_insights() -> dict:
    d = _today()
    start = d - timedelta(insights.DAYS)
    rows, entries = db.days(start, d), db.journal(start.isoformat())
    hr = _day_hr(rows, start, d) if any(e["kind"] == "medication" for e in entries) else {}
    cfg = db.settings()
    kinds = insights.kinds(rows, entries, d, hr, cfg["medication_started"], db.breaths(start, d))
    # per dose day before today (as kinds): that day's HR and scales, that night, that day's BP
    nt, sc = insights.nights(rows), _by_day(scoring.SCALES, start, d)
    bp = {p["date"]: p for p in insights.bp(entries)}
    per_day = {x: {**nt.get(x + timedelta(1), {}), "day_hr": hr.get(x),
                   **{m.split("_")[1]: scoring.scale(m, sc.get(m, {}).get(x, {})) for m in scoring.SCALES},
                   "sys": bp.get(x.isoformat(), {}).get("sys"), "dia": bp.get(x.isoformat(), {}).get("dia")}
               for x in {date.fromisoformat(e["date"]) for e in entries if e["kind"] == "medication" and e["value"]} if x < d}
    kinds["medication"]["levels"] = insights.levels(json.loads(cfg["medication_doses"]), per_day)
    for k, cost in insights.prices(notify.episodes(d)[0]).items():  # only kinds with a finished episode of their own
        kinds[k]["cost"] = cost
    return {"kinds": kinds}


@api.get("/marks")
def marks() -> dict:
    """The named things (settings mark_N) with their marks of the last 90 days and what came before them.
    A mark is a sample mark_N = 1; a 2 at the same timestamp cancelled it; marks before mark_N_since belong to
    whatever the slot was called before."""
    d, cfg = _today(), db.settings()
    start = d - timedelta(insights.DAYS)
    rows = db.days(start, d)
    nt, day = insights.nights(rows), {r["date"]: r["inputs"] for r in rows}
    things = []
    for i in (1, 2, 3):
        name, since = cfg[f"mark_{i}"], cfg[f"mark_{i}_since"]
        if not name:
            continue
        raw = samples.raw(f"mark_{i}", samples.midnight(start), samples.midnight(d + timedelta(1)))
        ts = sorted(t for t, v in raw.items() if v == 1 and _dt(t).date().isoformat() >= since)
        things.append({"slot": i, "name": name, "since": since, "n": len(ts), "marks": ts[-20:],
                       **insights.before({_dt(t).date() for t in ts}, nt, day)})
    return {"things": things}


@api.get("/journal/bp")
def journal_bp(days: int = 30) -> dict:
    since = _today() - timedelta(min(max(days, 1), 365) - 1)
    return {"points": insights.bp(db.journal(since.isoformat()))}


@api.delete("/journal/{id}")
def delete_journal(id: int) -> dict:
    db.delete_journal(id)
    return {"status": "ok"}


def _experiments() -> dict:
    out = []
    for r in db.experiments():
        start = date.fromisoformat(r["start"])
        logged = {date.fromisoformat(e["date"]) for e in db.journal(r["start"]) if e["kind"] == r["kind"]
                  and (e["kind"] != "phone_in_bed" or int(e["value"] or 0) >= 20)}  # as insights.kinds
        nt = insights.nights(db.days(start, start + timedelta(r["days"])))
        asof = date.fromisoformat(r["ended"]) if r["ended"] else _today()  # an ended one is judged as of its end
        out.append({**r, **insights.experiment(r["plan"], start, nt, logged, asof, r["metric"])})
    return {"active": next((e for e in out if e["ended"] is None), None), "past": [e for e in out if e["ended"]]}


@api.get("/experiments")
def list_experiments() -> dict:
    return _experiments()


@api.post("/experiments")
def add_experiment(body: dict = Body(...)) -> dict:
    kind, metric, days = body.get("kind"), body.get("metric"), body.get("days", 14)
    if kind not in insights.EXPERIMENT_KINDS or metric not in insights.NIGHT or not _int(days, 10, 28) or days % 2:
        raise HTTPException(422, "bad kind, metric or days")
    a = _experiments()["active"]
    if a and a["status"] == "running":
        raise HTTPException(409, "an experiment is already running")
    db.add_experiment(kind, metric, _today().isoformat(), days, insights.plan(days, random.Random()))
    return _experiments()


@api.delete("/experiments/{id}")
def end_experiment(id: int) -> dict:
    db.end_experiment(id, _today().isoformat())
    return _experiments()


def _settings_out() -> dict:
    s = db.settings()
    return {"step_goal": float(s["step_goal"]), "sleep_need_min": float(s["sleep_need_min"]),
            "medication_started": s["medication_started"], "medication_time": s["medication_time"],
            "medication_window_h": float(s["medication_window_h"]), "birth_year": s["birth_year"],
            "medication_doses": json.loads(s["medication_doses"]), "medication_name": s["medication_name"],
            "low_step_kind": s["low_step_kind"], "muted": s["muted"],
            "wake_weekday": s["wake_weekday"], "wake_weekend": s["wake_weekend"], "calm": s["calm"], "guess": s["guess"],
            "phq": s["phq"],
            **{k: s[k] for i in (1, 2, 3) for k in (f"mark_{i}", f"mark_{i}_since")}}


def _year_ok(v: object) -> bool:
    if v == "":
        return True
    if isinstance(v, str) and re.fullmatch(r"\d{4}", v):
        v = int(v)
    return isinstance(v, int) and not isinstance(v, bool) and 1900 <= v <= _today().year


def _started_ok(v: object) -> bool:
    if v == "":
        return True
    if not isinstance(v, str) or not re.fullmatch(r"\d{4}-\d{2}-\d{2}", v):  # fromisoformat also takes 20261101
        return False
    try:
        return date.fromisoformat(v) <= _today()
    except ValueError:
        return False


def _doses_ok(v: object) -> bool:
    """medication_doses: [{"from": ISO date, "mg": 1..500}, ...], strictly ascending by date; [] clears it."""
    def iso(x: object) -> bool:
        try:
            return isinstance(x, str) and bool(re.fullmatch(r"\d{4}-\d{2}-\d{2}", x)) and bool(date.fromisoformat(x))
        except ValueError:
            return False
    return (isinstance(v, list) and all(isinstance(s, dict) and set(s) == {"from", "mg"} and iso(s["from"])
                                        and _num(s["mg"], 1, 500) for s in v)
            and all(a["from"] < b["from"] for a, b in zip(v, v[1:])))


SETTINGS = {"step_goal": lambda v: _num(v, 1000, 100000), "sleep_need_min": lambda v: _num(v, 240, 720),
            "medication_started": _started_ok, "medication_time": lambda v: isinstance(v, str) and HHMM.fullmatch(v),
            "medication_window_h": lambda v: _num(v, 1, 24), "birth_year": _year_ok, "medication_doses": _doses_ok,
            "medication_name": lambda v: isinstance(v, str) and len(v) <= 40 and v == v.strip(),
            "low_step_kind": lambda v: v in ("ride", "workout"), "calm": lambda v: v in ("", "1"), "guess": lambda v: v in ("", "1"),
            "phq": lambda v: v in ("", "1"),
            "wake_weekday": lambda v: v == "" or isinstance(v, str) and HHMM.fullmatch(v),
            "wake_weekend": lambda v: v == "" or isinstance(v, str) and HHMM.fullmatch(v),
            "muted": lambda v: isinstance(v, str) and (v == "" or all(k in notify.KINDS for k in v.split(","))),
            # a thing to mark: its name, '' = unused; mark_N_since is set here, never by the client
            **{f"mark_{i}": lambda v: isinstance(v, str) and len(v) <= 24 and v == v.strip() for i in (1, 2, 3)}}


@api.get("/settings")
def get_settings() -> dict:
    return _settings_out()


@api.patch("/settings")
def patch_settings(tasks: BackgroundTasks, body: dict = Body(...)) -> dict:
    if not body or any(k not in SETTINGS or not SETTINGS[k](v) for k, v in body.items()):
        raise HTTPException(422, "bad settings")
    old = _settings_out()
    # a slot named from empty starts clean (a rename keeps its since); its older samples stay and stop counting
    since = {f"{k}_since": _today().isoformat() for k, v in body.items() if k.startswith("mark_") and v and not old[k]}
    db.set_settings({k: json.dumps(v) if k == "medication_doses" else str(v) for k, v in body.items()} | since)
    new = _settings_out()
    if any(old[k] != new[k] for k in ("step_goal", "sleep_need_min", "birth_year", "low_step_kind")):
        tasks.add_task(rescore, {_today() - timedelta(i) for i in range(14)})  # the startup backfill's window
    return new


@api.patch("/workouts")
def patch_workouts(body: dict = Body(...)) -> dict:
    d, start, kind = _day(str(body.get("date"))), body.get("start"), body.get("kind")
    if not isinstance(start, int) or isinstance(start, bool) or kind not in ("walk", "ride", "workout", "none"):
        raise HTTPException(422, "bad start or kind")
    if not db.set_manual_workout_kind(d, start, kind):  # a manual one is relabelled or (kind "none") removed
        db.set_workout_kind(d, start, kind)
    _score_day(d)
    return {"workouts": db.days(d, d)[0]["c"]["workouts"]}


def _manual_body(body: dict) -> tuple[date, int, int, str]:
    """A workout entered by hand: 5 min to 12 h, starting on `date`, ended by now (5 min for clock drift)."""
    d, start, end, kind = _day(str(body.get("date"))), body.get("start"), body.get("end"), body.get("kind")
    if not all(_int(v, 0, 2**32) for v in (start, end)) or not 300 <= end - start <= 12 * 3600 \
            or kind not in ("walk", "ride", "workout") or _dt(start).date() != d:
        raise HTTPException(422, "bad start, end or kind")
    if end > time.time() + 300:
        raise HTTPException(422, "end is in the future")
    return d, start, end, kind


@api.post("/workouts")
def post_workouts(body: dict = Body(...)) -> dict:
    """A workout entered by hand: the ring does not see every session."""
    d, start, end, kind = _manual_body(body)
    db.add_manual_workout(d, start, end, kind)
    _score_day(d)
    return {"workouts": db.days(d, d)[0]["c"]["workouts"]}


@api.put("/workouts")
def put_workouts(body: dict = Body(...)) -> dict:
    """Moves the manual workout at (date, start) to `new` (checked as POST checks it); detected ones cannot move."""
    old, start = _day(str(body.get("date"))), body.get("start")
    if not _int(start, 0, 2**32) or not isinstance(body.get("new"), dict):
        raise HTTPException(422, "bad start or new")
    d, s, e, kind = _manual_body(body["new"])
    if not db.move_manual_workout(old, start, d, s, e, kind):
        raise HTTPException(404, "no manual workout there")
    for x in {old, d}:
        _score_day(x)
    return {"workouts": db.days(d, d)[0]["c"]["workouts"]}


@api.get("/notifications/pending")
def pending() -> list[dict]:
    return notify.pending()


@api.post("/notifications/{id}/ack")
def ack(id: int) -> dict:
    notify.ack(id)
    return {"status": "ok"}


app.include_router(api)
