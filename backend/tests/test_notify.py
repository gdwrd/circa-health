import re
from contextlib import closing
from datetime import date, datetime, timedelta

import pytest
from fastapi.testclient import TestClient

from app import db, notify, samples
from app.main import app
from conftest import load

H = {"Authorization": "Bearer secret"}
D = date(2026, 11, 9)
CHECKIN = notify._checkin


@pytest.fixture(autouse=True)
def env(monkeypatch) -> None:
    monkeypatch.delenv("TZ", raising=False)
    monkeypatch.setattr(notify, "_checkin", lambda now, dates: None)  # 08-11 rule; on only in its own tests


def walk() -> None:
    """Steps every hour around D, so the inactivity rule stays quiet."""
    m = samples.midnight(D - timedelta(1)).timestamp()
    load({"biometric_steps": {m + 3600 * h: 100.0 for h in range(96)}})


def at(mp: pytest.MonkeyPatch, h: int, m: int = 0, day: date = D) -> datetime:
    now = datetime(day.year, day.month, day.day, h, m)
    mp.setattr(notify, "_now", lambda: now)
    return now


def seed(d: date, ready: int | None = None, contrib: dict | None = None) -> None:
    """Night 23:00 (d-1) to 07:00 (d)."""
    s, e = samples.midnight(d - timedelta(1)) + timedelta(hours=23), samples.midnight(d) + timedelta(hours=7)
    db.save_day(d, (None, ready, None), {"readiness": contrib, "session": {"start": s.timestamp(), "end": e.timestamp()}}, {})


def ready(d: date = D) -> None:
    """_readiness stays as a function but no longer runs from evaluate."""
    notify._readiness(notify._now(), {d})


def kinds() -> list[str]:
    return [n["kind"] for n in notify.pending()]


def test_readiness_once(monkeypatch) -> None:
    seed(D, 82, {"resting_hr": 90.0, "hrv_balance": 40.0, "sleep": None})
    at(monkeypatch, 8)
    ready()
    ready()
    (n,) = notify.pending()
    assert n["title"] == "Readiness 82" and "heart rate variability" in n["body"] and "Oura" not in n["body"]
    at(monkeypatch, 8, day=D + timedelta(1))
    ready()  # no new night scored today
    assert kinds() == ["readiness"]


def test_readiness_appends_cardio_target(monkeypatch) -> None:
    seed(D, 70, {"resting_hr": 90.0})
    for i in range(1, 15):
        db.save_day(D - timedelta(i), (None, None, None), {"inputs": {"cardio_load": 10.0}}, {})
    db.set_settings({"birth_year": "1990"})
    at(monkeypatch, 8)
    ready()
    (n,) = notify.pending()
    assert n["body"] == "Lowest factor: resting heart rate (90). Cardio target 8–11."


def test_bedtime_window_and_dedup(monkeypatch) -> None:
    walk()
    for i in range(14):
        seed(D - timedelta(i))
    at(monkeypatch, 22, 20)
    notify.evaluate(set())
    assert kinds() == []  # before 22:30
    at(monkeypatch, 22, 40)
    notify.evaluate(set())
    notify.evaluate(set())
    assert kinds() == ["bedtime"] and "23:00" in notify.pending()[0]["body"]


def test_bedtime_needs_five_nights(monkeypatch) -> None:
    walk()
    for i in range(4):
        seed(D - timedelta(i))
    at(monkeypatch, 22, 40)
    notify.evaluate(set())
    assert kinds() == []


def test_inactivity(monkeypatch) -> None:
    seed(D)
    walk()
    at(monkeypatch, 12, 30)
    notify.evaluate(set())
    assert kinds() == []
    with closing(db.connect()) as con, con:
        con.execute("DELETE FROM samples")  # temp db
    still(60.0)
    notify.evaluate(set())
    notify.evaluate(set())
    assert kinds() == ["inactivity"]


def still(hr: float) -> None:
    """Zero steps every hour around D and one HR sample per hour (0 = ring off the finger)."""
    m = samples.midnight(D - timedelta(1)).timestamp()
    load({"biometric_steps": {m + 3600 * h: 0.0 for h in range(96)},
          "biometric_hr_bpm": {m + 3600 * h + 300: hr for h in range(96)}})


def test_inactivity_quiet_without_samples(monkeypatch) -> None:
    seed(D)
    at(monkeypatch, 12, 30)  # ring off or not synced: empty steps grid
    notify.evaluate(set())
    assert kinds() == []


def test_inactivity_quiet_when_unworn(monkeypatch) -> None:
    seed(D)
    still(0.0)
    at(monkeypatch, 12, 30)
    notify.evaluate(set())
    assert kinds() == []


def test_inactivity_fires_without_step_rows(monkeypatch) -> None:
    seed(D)
    m = samples.midnight(D).timestamp()  # the ring sends no steps row for an hour without steps
    load({"biometric_hr_bpm": {m + 3600 * h + 300: 0.0 for h in range(24)}})
    at(monkeypatch, 12, 30)
    notify.evaluate(set())
    assert kinds() == []  # not worn
    load({"biometric_hr_bpm": {m + 3600 * h + 300: 60.0 for h in range(24)}})
    notify.evaluate(set())
    assert kinds() == ["inactivity"]


def test_inactivity_skips_night_and_late_hours(monkeypatch) -> None:
    seed(D)
    at(monkeypatch, 8, 30)  # hours 06-08 sit inside the night session / before 08:00
    notify.evaluate(set())
    at(monkeypatch, 23, 30)  # hours 21-23 end after 22:00
    notify.evaluate(set())
    assert kinds() == []


def test_pending_and_ack_routes(monkeypatch) -> None:
    notify._add("checkin", "How was yesterday?", "Takes ten seconds.", at(monkeypatch, 12))
    with TestClient(app) as c:
        (n,) = c.get("/notifications/pending", headers=H).json()
        assert set(n) == {"id", "kind", "title", "body", "created_at", "extra"} and n["kind"] == "checkin"
        assert n["extra"] is None
        assert c.post(f"/notifications/{n['id']}/ack", headers=H).status_code == 200
        assert c.get("/notifications/pending", headers=H).json() == []


def seed_week(n: int, sleep: int = 80) -> None:
    for i in range(1, n + 1):  # D is a Monday; days D-1.. are the previous week
        db.save_day(D - timedelta(i), (sleep + i, 70, 60), {}, {})


def test_weekly_fires_monday_once(monkeypatch) -> None:
    walk()
    seed_week(7)
    at(monkeypatch, 9)
    notify.evaluate(set())
    notify.evaluate(set())
    (n,) = notify.pending()
    assert n["title"] == "Last week" and n["body"] == "Your report for 2 to 8 Nov is ready."  # no averages
    assert not re.search(r"\d+ avg|Sleep \d", n["body"]) and n["extra"] == {"open": "reports"}
    at(monkeypatch, 10, day=D + timedelta(1))  # Tuesday
    notify.evaluate(set())
    assert kinds() == ["weekly"]


def test_weekly_range_across_months_and_calm(monkeypatch) -> None:
    mon = date(2026, 12, 7)
    for i in range(1, 8):
        db.save_day(mon - timedelta(i), (80, 70, 60), {}, {})
    db.set_settings({"calm": "1"})
    at(monkeypatch, 9, day=mon)
    notify.evaluate(set())
    (n,) = notify.pending()
    assert n["title"] == "Last week" and n["body"] == "Your report for 30 Nov to 6 Dec is ready."


def test_weekly_not_tuesday_or_outside_window(monkeypatch) -> None:
    walk()
    seed_week(7)
    at(monkeypatch, 9, day=D + timedelta(1))
    notify.evaluate(set())
    at(monkeypatch, 13)
    notify.evaluate(set())
    assert kinds() == []


def test_weekly_needs_three_days(monkeypatch) -> None:
    walk()
    seed_week(2)
    at(monkeypatch, 9)
    notify.evaluate(set())
    assert kinds() == []


def seed_strain(d: date, streak: int, level: str = "elevated") -> None:
    sig = {"index": 40, "level": level, "flags": {"rhr": 3.0, "hrv": 2.0, "recovery": 2.5}, "streak": streak,
           "deltas": {"rhr": 6.2, "hrv": -10.0, "recovery": 0.3}, "usual": {"rhr": 55.0, "hrv": 50.0, "recovery": 0.3}}
    db.save_day(d, (None, None, None), {"signals": sig}, {})


ILLNESS = re.compile(r"(sick|ill|illness|infection|flu|covid)", re.I)


def test_strain_needs_streak_two_and_not_calm(monkeypatch) -> None:
    seed_strain(D, 1)
    at(monkeypatch, 9)
    notify.evaluate(set())
    seed_strain(D, 3, "calm")
    notify.evaluate(set())
    assert kinds() == []
    seed_strain(D, 2)
    notify.evaluate(set())
    (n,) = notify.pending()
    assert n["title"] == "Your body may be under strain"
    assert n["body"] == ("Resting HR +6 bpm, HRV −20 % and overnight recovery later vs your usual for 2 nights. "
                         "Rest and hydrate; see a doctor if you feel unwell.")


def test_strain_once_per_three_days_and_explain(monkeypatch) -> None:
    seed_strain(D, 2)
    db.add_journal((D - timedelta(1)).isoformat(), "sick", None, None, 1)
    db.add_journal((D - timedelta(1)).isoformat(), "alcohol", None, None, 2)
    at(monkeypatch, 9)
    notify.evaluate(set())
    for k in (1, 2):
        seed_strain(D + timedelta(k), 2 + k)
        at(monkeypatch, 9, day=D + timedelta(k))
        notify.evaluate(set())
    assert kinds() == ["strain"]
    body = notify.pending()[0]["body"]
    assert body.endswith(" You logged alcohol and feeling unwell yesterday, which can cause this.")
    assert not ILLNESS.search(body) and not ILLNESS.search(notify.pending()[0]["title"])
    seed_strain(D + timedelta(3), 5)
    at(monkeypatch, 9, day=D + timedelta(3))
    notify.evaluate(set())
    assert kinds() == ["strain", "strain"]


def test_checkin_window_once_and_extra(monkeypatch) -> None:
    monkeypatch.setattr(notify, "_checkin", CHECKIN)
    walk()
    for h in (7, 11):
        at(monkeypatch, h, 30 if h == 7 else 0)
        notify.evaluate(set())
    assert kinds() == []  # outside 08:00-11:00
    at(monkeypatch, 8)
    notify.evaluate(set())
    at(monkeypatch, 10, 59)
    notify.evaluate(set())
    assert kinds() == ["checkin"]
    with TestClient(app) as c:
        (n,) = c.get("/notifications/pending", headers=H).json()
    assert n["title"] == "How was yesterday?"
    assert n["body"] == "Takes ten seconds: alcohol, caffeine, workout, medication."
    assert n["extra"] == {"open": "journal", "date": "2026-11-08"}


def test_checkin_fires_with_only_auto_rows(monkeypatch) -> None:
    monkeypatch.setattr(notify, "_checkin", CHECKIN)
    y = (D - timedelta(1)).isoformat()
    db.add_journal(y, "phone_in_bed", "30", None, 1)  # both written by _score_day, not by the user
    db.add_journal(y, "workout", None, "auto", 2)
    at(monkeypatch, 9)
    notify.evaluate(set())
    assert kinds() == ["checkin"]


def test_checkin_skipped_when_yesterday_logged(monkeypatch) -> None:
    monkeypatch.setattr(notify, "_checkin", CHECKIN)
    walk()
    db.add_journal(D.isoformat(), "workout", None, None, 1)  # today's entry does not count
    db.add_journal((D - timedelta(1)).isoformat(), "phone_in_bed", "30", None, 3)
    db.add_journal((D - timedelta(1)).isoformat(), "note", None, "fine", 2)
    at(monkeypatch, 9)
    notify.evaluate(set())
    assert kinds() == []


def test_checkin_silent_when_yesterday_was_tapped(monkeypatch) -> None:
    monkeypatch.setattr(notify, "_checkin", CHECKIN)
    walk()
    y = D - timedelta(1)
    load({"moment_coffee": {(samples.midnight(y) + timedelta(hours=15)).timestamp(): 1.0}})  # the day was tapped in
    at(monkeypatch, 9)
    notify.evaluate(set())
    assert kinds() == []


def seed_morning(score: int | None = 78, ready: int | None = 71) -> None:
    """Night 23:00 (D-1) to 07:00 (D), 7 h 15 min asleep."""
    seed(D, ready)
    row = db.days(D, D)[0]
    db.save_day(D, (score, ready, None), row["c"] | {"inputs": {"sleep_min": 435}}, {})


def test_morning_fires_once_with_extra(monkeypatch) -> None:
    seed_morning()
    at(monkeypatch, 7, 29)
    notify.evaluate(set())
    assert kinds() == []  # before end + 30 min
    at(monkeypatch, 7, 30)
    notify.evaluate(set())
    notify.evaluate(set())
    (n,) = notify.pending()
    assert n["kind"] == "morning" and n["title"] == "Last night · Sleep 78"
    assert n["body"] == "7 h 15 min asleep · Readiness 71" and n["extra"] == {"open": "reports"}


def test_morning_not_after_two_pm(monkeypatch) -> None:
    seed_morning()
    at(monkeypatch, 14)
    notify.evaluate(set())
    assert "morning" not in kinds()


def test_morning_not_before_five(monkeypatch) -> None:
    """A stub the ring publishes mid-sleep (ended 01:47) must not pass as the night at 02:20."""
    seed_morning()
    row = db.days(D, D)[0]
    db.save_day(D, (50, 77, None), row["c"] | {"session": row["c"]["session"] | {"end": row["c"]["session"]["start"] + 3420}}, {})
    at(monkeypatch, 2, 20)
    notify.evaluate(set())
    assert "morning" not in kinds()


def test_morning_null_scores(monkeypatch) -> None:
    seed_morning(None, None)
    at(monkeypatch, 9)
    notify.evaluate(set())
    (n,) = notify.pending()
    assert (n["title"], n["body"]) == ("Last night", "7 h 15 min asleep")


def test_morning_needs_a_session(monkeypatch) -> None:
    db.save_day(D, (78, 71, None), {"inputs": {"sleep_min": 435}}, {})
    at(monkeypatch, 9)
    notify.evaluate(set())
    assert kinds() == []


def test_morning_waits_for_scored_night(monkeypatch) -> None:
    seed(D, 71)  # session but no inputs yet
    at(monkeypatch, 9)
    notify.evaluate(set())
    assert "morning" not in kinds()
    seed_morning()
    notify.evaluate(set())
    assert "morning" in kinds()


def seed_best_window() -> None:
    """14 scored nights: even days in bed 22:00 (quality 90), odd days 23:30 (60) → window 22:00-23:00."""
    for i in range(14):
        d, q = D - timedelta(i), 90.0 if i % 2 == 0 else 60.0
        s = samples.midnight(d - timedelta(1)) + timedelta(hours=22, minutes=0 if i % 2 == 0 else 30 * 3)
        c = {k: q for k in ("total", "efficiency", "restfulness", "rem", "deep")} | {"timing": 0.0, "regularity": 0.0}
        db.save_day(d, (None, None, None), {"sleep": c, "session": {"start": s.timestamp(), "end": s.timestamp() + 8 * 3600}}, {})


def test_bedtime_uses_best_window(monkeypatch) -> None:
    seed_best_window()
    assert notify.bedtime_window(D)["start_min"] == 600
    at(monkeypatch, 21, 20)
    notify.evaluate(set())
    assert kinds() == []  # before 21:30
    at(monkeypatch, 21, 40)
    notify.evaluate(set())
    notify.evaluate(set())
    (n,) = notify.pending()
    assert (n["title"], n["body"]) == ("Wind down", "Your best nights start around 22:00.")


def seed_month(n: int, workouts: int = 0) -> None:
    """n scored days in October 2026, the first carrying `workouts` workouts."""
    for i in range(n):
        ws = [{"minutes": 30, "load": 2.0, "kind": "walk"}] * (workouts if i == 0 else 0)
        db.save_day(date(2026, 10, 1 + i), (78, 74, 69), {"workouts": ws}, {})


def test_monthly_fires_on_the_first_once(monkeypatch) -> None:
    seed_month(12, workouts=12)
    first = date(2026, 11, 1)
    at(monkeypatch, 9, day=first)
    notify.evaluate(set())
    notify.evaluate(set())
    (n,) = [x for x in notify.pending() if x["kind"] == "monthly"]
    assert n["title"] == "Your October" and n["body"] == "Sleep 78 · Readiness 74 · Activity 69 avg. 12 workouts."
    assert n["extra"] == {"open": "month"}
    at(monkeypatch, 9, day=first + timedelta(1))
    notify.evaluate(set())
    assert [k for k in kinds() if k == "monthly"] == ["monthly"]


def test_monthly_not_on_the_second_or_under_ten_days(monkeypatch) -> None:
    seed_month(12)
    at(monkeypatch, 9, day=date(2026, 11, 2))
    notify.evaluate(set())
    at(monkeypatch, 13, day=date(2026, 11, 1))
    notify.evaluate(set())
    assert "monthly" not in kinds()


def test_monthly_needs_ten_days(monkeypatch) -> None:
    seed_month(9)
    at(monkeypatch, 9, day=date(2026, 11, 1))
    notify.evaluate(set())
    assert "monthly" not in kinds()


def test_muted_kind_skipped_other_still_fires(monkeypatch) -> None:
    seed_morning()
    db.set_settings({"muted": "morning,weekly"})
    at(monkeypatch, 9)
    notify.evaluate({D})
    assert "morning" not in kinds()
    db.set_settings({"muted": "bedtime"})
    notify.evaluate({D})
    assert "morning" in kinds()


def test_bad_muted_422() -> None:
    with TestClient(app) as c:
        for bad in ("nope", "readiness,nope", "readiness, bedtime", 1, None):
            assert c.patch("/settings", json={"muted": bad}, headers=H).status_code == 422, bad
        assert c.patch("/settings", json={"muted": "monthly,checkin"}, headers=H).json()["muted"] == "monthly,checkin"
        assert c.patch("/settings", json={"muted": ""}, headers=H).json()["muted"] == ""


def bed() -> list[tuple[str, str, str]]:
    return [(n["kind"], n["title"], n["body"]) for n in notify.pending() if n["kind"].startswith("bedtime")]


def test_tonight_weekday_vs_weekend() -> None:
    db.set_settings({"wake_weekday": "06:00", "wake_weekend": "09:00"})
    fri, thu, sun = date(2026, 11, 13), date(2026, 11, 12), date(2026, 11, 15)
    assert notify.tonight(fri)["wake_min"] == 1260  # Friday evening → Saturday morning → weekend
    assert notify.tonight(thu)["wake_min"] == notify.tonight(sun)["wake_min"] == 1080
    p = notify.tonight(thu)
    assert (p["asleep_by_min"], p["in_bed_by_min"], p["extra_min"], p["window"]) == (630, 615, 0, None)  # no debt yet
    db.set_settings({"wake_weekday": ""})
    assert notify.tonight(thu) is None and notify.tonight(fri) is not None


def test_tonight_two_notifications_and_dedup(monkeypatch) -> None:
    """Wake 07:00, need 450, no debt: asleep-by 23:30, in bed 23:15 → wind down 22:15-22:45, bed 22:45-23:30."""
    db.set_settings({"wake_weekday": "07:00"})
    at(monkeypatch, 22, 10)
    notify.evaluate(set())
    assert bed() == []
    at(monkeypatch, 22, 20)
    notify.evaluate(set())
    at(monkeypatch, 22, 40)
    notify.evaluate(set())
    assert bed() == [("bedtime", "Wind down", "In bed by 23:15 to be rested for 07:00.")]
    at(monkeypatch, 22, 50)
    notify.evaluate(set())
    at(monkeypatch, 23, 25)
    notify.evaluate(set())
    assert bed()[1:] == [("bedtime_soon", "Time for bed", "Lights out by 23:30 — 7 h 30 min before your 07:00 alarm.")]
    at(monkeypatch, 23, 35)
    notify.evaluate(set())
    assert len(bed()) == 2


def test_tonight_catch_up_and_late_sync(monkeypatch) -> None:
    """3 nights of 410 min → debt 120, suggest 40: asleep-by 22:50, in bed 22:35."""
    for i in range(3):
        db.save_day(D - timedelta(i), (None, None, None), {"inputs": {"sleep_min": 410.0}}, {})
    db.set_settings({"wake_weekday": "07:00"})
    at(monkeypatch, 21, 40)
    notify.evaluate(set())
    assert bed() == [("bedtime", "Wind down", "In bed by 22:35 to be rested for 07:00. +40 min tonight to catch up.")]
    with closing(db.connect()) as con, con:
        con.execute("DELETE FROM notifications")
    at(monkeypatch, 22, 30)  # first sync of the evening lands inside the second window
    notify.evaluate(set())
    assert bed() == [("bedtime_soon", "Time for bed", "Lights out by 22:50 — 8 h 10 min before your 07:00 alarm.")]


def test_tonight_unset_keeps_old_rule(monkeypatch) -> None:
    walk()
    for i in range(14):
        seed(D - timedelta(i))
    db.set_settings({"wake_weekend": "07:00"})  # Monday evening uses the weekday time, which is unset
    at(monkeypatch, 22, 40)
    notify.evaluate(set())
    assert kinds() == ["bedtime"] and notify.pending()[0]["body"] == "Your usual bedtime is 23:00."


def alarm(h: int, m: int, sent_h: int = 21, day: date = D) -> None:
    """phone_next_alarm at h:m on the morning after D, sent (stamped) at sent_h:00 on D."""
    t = datetime(day.year, day.month, day.day, sent_h).timestamp()
    load({"phone_next_alarm": {t: datetime(2026, 11, 10, h, m).timestamp()}})


def test_tonight_takes_wake_from_the_phone_alarm(monkeypatch) -> None:
    at(monkeypatch, 22)
    alarm(6, 30)
    assert notify.tonight(D)["wake_min"] == 1110  # no wake time in Settings
    db.set_settings({"wake_weekday": "07:00"})
    assert notify.tonight(D)["wake_min"] == 1110  # the alarm beats the settings


def test_tonight_ignores_an_alarm_outside_03_to_14(monkeypatch) -> None:
    at(monkeypatch, 22)
    alarm(15, 0)  # an afternoon timer
    assert notify.tonight(D) is None
    db.set_settings({"wake_weekday": "07:00"})
    assert notify.tonight(D)["wake_min"] == 1140


def test_tonight_without_alarm_uses_settings(monkeypatch) -> None:
    at(monkeypatch, 22)
    db.set_settings({"wake_weekday": "07:00"})
    assert notify.tonight(D)["wake_min"] == 1140


def test_tonight_ignores_a_stale_alarm_sample(monkeypatch) -> None:
    at(monkeypatch, 22)
    alarm(6, 30, sent_h=9)  # 13 h old
    assert notify.tonight(D) is None
    db.set_settings({"wake_weekday": "07:00"})
    assert notify.tonight(D)["wake_min"] == 1140


def test_wake_settings_patch() -> None:
    with TestClient(app) as c:
        assert c.get("/settings", headers=H).json()["wake_weekday"] == ""
        for bad in ("7:00", "24:00", 700, None):
            assert c.patch("/settings", json={"wake_weekday": bad}, headers=H).status_code == 422, bad
        r = c.patch("/settings", json={"wake_weekday": "07:00", "wake_weekend": "09:30"}, headers=H).json()
        assert (r["wake_weekday"], r["wake_weekend"]) == ("07:00", "09:30")
        assert c.patch("/settings", json={"wake_weekend": ""}, headers=H).json()["wake_weekend"] == ""


def test_tonight_across_midnight_fires_once(monkeypatch) -> None:
    """Wake 08:00, need 455: asleep-by 00:25, in bed 00:10 → "Time for bed" window 23:40-00:25 spans midnight."""
    db.set_settings({"wake_weekday": "08:00", "sleep_need_min": "455"})
    at(monkeypatch, 23, 45)
    notify.evaluate(set())
    at(monkeypatch, 0, 5, day=D + timedelta(1))
    notify.evaluate(set())
    assert bed() == [("bedtime_soon", "Time for bed", "Lights out by 00:25 — 7 h 35 min before your 08:00 alarm.")]


def screen(h: int, m: int, v: float = 1.0, day: date = D) -> None:
    load({"biometric_screen_on": {datetime(day.year, day.month, day.day, h, m).timestamp(): v}})


def up() -> list[tuple[str, str]]:
    return [(n["title"], n["body"]) for n in notify.pending() if n["kind"] == "stillup"]


def test_stillup_fires_once_fallback_body(monkeypatch) -> None:
    """Wake 07:00 → in bed by 23:15, window opens 23:35."""
    db.set_settings({"wake_weekday": "07:00"})
    screen(23, 25)
    at(monkeypatch, 23, 30)  # before in_bed_by + 20 min
    notify.evaluate(set())
    assert up() == []
    screen(23, 40)
    at(monkeypatch, 23, 45)
    notify.evaluate(set())
    at(monkeypatch, 23, 55)
    notify.evaluate(set())
    assert up() == [("Still up", "Put the phone down for a better night.")]


def test_stillup_window_ends_at_three(monkeypatch) -> None:
    db.set_settings({"wake_weekday": "07:00"})
    n = D + timedelta(1)
    screen(2, 50, day=n)
    at(monkeypatch, 3, 0, day=n)
    notify.evaluate(set())
    assert up() == []
    at(monkeypatch, 2, 55, day=n)
    notify.evaluate(set())
    assert len(up()) == 1


def test_stillup_needs_recent_screen_on(monkeypatch) -> None:
    db.set_settings({"wake_weekday": "07:00"})
    screen(23, 40, 0.0)
    at(monkeypatch, 23, 45)
    notify.evaluate(set())
    assert up() == []
    screen(23, 20, 1.0)  # older than 20 min at 23:45
    notify.evaluate(set())
    assert up() == []


def test_stillup_not_when_asleep(monkeypatch) -> None:
    db.set_settings({"wake_weekday": "07:00"})
    s = datetime(2026, 11, 9, 23, 30).timestamp()
    db.save_day(D + timedelta(1), (None, None, None), {"session": {"start": s, "end": s + 600}}, {})
    screen(23, 40)
    at(monkeypatch, 23, 45)
    notify.evaluate(set())
    assert up() == []


def test_stillup_insight_body_and_muted(monkeypatch) -> None:
    db.set_settings({"wake_weekday": "07:00"})
    for i in range(1, 8):  # evenings D-7..D-1; phone in bed on 3 of them → bed 00:30 vs 23:00
        e, w = D - timedelta(i), D - timedelta(i - 1)
        late = i <= 3
        if late:
            db.add_journal(e.isoformat(), "phone_in_bed", "30", None, 1)
        s = datetime(w.year, w.month, w.day, 0, 30) if late else datetime(e.year, e.month, e.day, 23, 0)
        db.save_day(w, (None, None, None), {"session": {"start": s.timestamp(), "end": s.timestamp() + 28800, "deep_min": 60,
                    "rem_min": 90, "total_min": 450, "awake_min": 20}}, {})
    screen(23, 40)
    at(monkeypatch, 23, 45)
    db.set_settings({"muted": "stillup"})
    notify.evaluate(set())
    assert up() == []
    db.set_settings({"muted": ""})
    notify.evaluate(set())
    assert up() == [("Still up", "Nights with 20+ min of phone in bed: asleep 90 min later.")]


def test_experiment_daily_line_done_and_muted(monkeypatch) -> None:
    walk()
    db.add_experiment("caffeine_late", "deep_min", (D - timedelta(4)).isoformat(), 10, "1010010110")
    for h, m in ((6, 59), (12, 0)):
        at(monkeypatch, h, m)
        notify.evaluate(set())
    db.set_settings({"muted": "experiment"})
    at(monkeypatch, 8)
    notify.evaluate(set())
    assert kinds() == []  # outside 07:00-12:00, then muted
    db.set_settings({"muted": ""})
    notify.evaluate(set())
    notify.evaluate(set())
    (n,) = notify.pending()
    assert (n["kind"], n["title"], n["body"], n["extra"]) == ("experiment", "Experiment day 5 of 10", "Today: no late coffee.", None)
    at(monkeypatch, 8, day=D + timedelta(1))
    notify.evaluate(set())
    assert notify.pending()[-1]["body"] == "Today: late coffee."
    at(monkeypatch, 8, day=D + timedelta(6))  # the day after the last night
    notify.evaluate(set())
    notify.evaluate(set())
    at(monkeypatch, 8, day=D + timedelta(7))
    notify.evaluate(set())
    assert kinds() == ["experiment"] * 3
    assert ({k: notify.pending()[-1][k] for k in ("title", "body", "extra")} == {"title": "Your experiment is done",
            "body": "Open Trends › Insights to see what it showed.", "extra": {"open": "insights"}})
    with TestClient(app) as c:
        assert c.patch("/settings", json={"muted": "experiment"}, headers=H).json()["muted"] == "experiment"


def test_experiment_ended_is_quiet(monkeypatch) -> None:
    db.add_experiment("workout", "hrv", D.isoformat(), 10, "1010101010")
    db.end_experiment(db.experiments()[0]["id"], D.isoformat())
    at(monkeypatch, 8)
    notify.evaluate(set())
    assert kinds() == []


def test_calm_readiness_band_word_no_number(monkeypatch) -> None:
    db.set_settings({"calm": "1", "birth_year": "1990"})
    for i in range(1, 15):  # a cardio baseline: outside calm mode the body would end with "Cardio target 8–11."
        db.save_day(D - timedelta(i), (None, None, None), {"inputs": {"cardio_load": 10.0}}, {})
    for i, (score, word) in enumerate(((85, "Ready"), (84, "Steady"), (70, "Steady"), (69, "Take it easy"))):
        d = D + timedelta(i)
        seed(d, score, {"resting_hr": 90.0, "hrv_balance": 40.0})
        at(monkeypatch, 8, day=d)
        ready(d)
        n = notify.pending()[-1]
        assert (n["kind"], n["title"], n["body"]) == ("readiness", word, "Lowest factor: heart rate variability.")
    seed(d + timedelta(1), 90)  # no contributors
    at(monkeypatch, 8, day=d + timedelta(1))
    ready(d + timedelta(1))
    assert (notify.pending()[-1]["title"], notify.pending()[-1]["body"]) == ("Ready", "Based on last night's sleep.")


def test_calm_morning_band_word_no_score(monkeypatch) -> None:
    db.set_settings({"calm": "1"})
    for ready, title in ((85, "Ready"), (84, "Steady"), (70, "Steady"), (69, "Take it easy"), (None, "Last night")):
        seed_morning(78, ready)
        at(monkeypatch, 9)
        notify.evaluate(set())
        (n,) = notify.pending()
        assert (n["kind"], n["title"], n["body"]) == ("morning", title, "7 h 15 min asleep")
        assert n["extra"] == {"open": "reports"}
        with closing(db.connect()) as con, con:
            con.execute("DELETE FROM notifications")  # test db: lets the once-a-day rule fire for the next score


def test_workout_asks_once_per_unlabelled_session(monkeypatch) -> None:
    now = at(monkeypatch, 12)
    t = now.timestamp()
    w = {"start": int(t) - 3600, "end": int(t) - 2400, "minutes": 20, "kind": "ride", "confirmed": False}
    running = w | {"start": int(t) - 900, "end": int(t) - 300}  # ended 5 min ago: may still grow
    labelled = w | {"start": int(t) - 9000, "end": int(t) - 7800, "confirmed": True}
    db.save_day(D, (None, None, None), {"workouts": [labelled, w, running]}, {})
    notify.evaluate(set())
    notify.evaluate(set())
    (n,) = notify.pending()
    assert n["kind"] == "workout" and n["title"] == "Was this a workout?"
    assert n["body"] == "11:00–11:20, 20 min. Looks like a ride. Tap to change it."
    assert n["extra"] == {"open": "workout", "date": D.isoformat(), "start": str(w["start"]), "kind": "ride"}
    # a later sync moves the start by one sample: still the same session, no second question
    db.save_day(D, (None, None, None), {"workouts": [w | {"start": w["start"] + 300}]}, {})
    notify.evaluate(set())
    assert kinds() == ["workout"]


def test_guess_readiness_and_morning_carry_no_score_or_band_word(monkeypatch) -> None:
    db.set_settings({"guess": "1", "calm": "1", "birth_year": "1990"})  # guess wins over calm
    seed_morning(86, 93)
    at(monkeypatch, 9)
    notify.evaluate({D})
    (m,) = notify.pending()  # one morning notification: no readiness one
    ready()
    r = notify.pending()[-1]
    assert (r["kind"], r["title"], r["body"], r["extra"]) == (
        "readiness", "Your scores are in", "Guess first, then see them.", {"open": "today"})
    assert (m["kind"], m["title"], m["body"], m["extra"]) == ("morning", "Last night", "7 h 15 min asleep", {"open": "today"})
    for n in (r, m):
        text = n["title"] + n["body"]
        assert not set("8693") & set(text) and not any(w in text for w in ("Ready", "Steady", "Take it easy"))


def seed_receipt(kind: str = "alcohol", days: tuple[int, ...] = (3,), index: tuple[int, ...] = (40, 40, 10)) -> None:
    """`kind` logged `days` days before D; `index` = the strain index of the nights ending at D."""
    for i in days:
        db.add_journal((D - timedelta(i)).isoformat(), kind, None, None, 1)
    for i, v in enumerate(reversed(index)):
        db.save_day(D - timedelta(i), (None, None, None),
                    {"signals": {"index": v, "level": "calm" if v < 25 else "elevated", "streak": 0, "flags": {}}}, {})


def test_receipt_fires_once_on_the_first_calm_morning(monkeypatch) -> None:
    seed_receipt()
    at(monkeypatch, 13, day=D - timedelta(1))
    notify.evaluate(set())
    assert kinds() == []  # still elevated yesterday
    at(monkeypatch, 13)
    notify.evaluate(set())
    notify.evaluate(set())
    (n,) = notify.pending()
    assert (n["kind"], n["title"], n["body"], n["extra"]) == (
        "receipt", "Back in your usual range", "After alcohol on Friday: 2 nights.", {"open": "today"})


def test_receipt_run_of_days_and_your_usual(monkeypatch) -> None:
    for i in (30, 25, 20):  # three earlier sick days, one night each
        db.add_journal((D - timedelta(i)).isoformat(), "sick", None, None, 1)
        for k, v in ((1, 40), (2, 10)):
            db.save_day(D - timedelta(i - k), (None, None, None), {"signals": {"index": v}}, {})
    seed_receipt("sick", (5, 4, 3))
    at(monkeypatch, 13)
    notify.evaluate(set())
    assert [n["body"] for n in notify.pending()] == ["After feeling unwell, 4 to 6 Nov: 2 nights. Your usual: 1 night."]


def test_receipt_not_for_zero_nights(monkeypatch) -> None:
    seed_receipt(days=(1,), index=(40, 10))  # the high night came before the drink; the night after it is calm
    at(monkeypatch, 13)
    notify.evaluate(set())
    assert kinds() == []


def test_receipt_respects_mute(monkeypatch) -> None:
    seed_receipt()
    db.set_settings({"muted": "receipt"})
    at(monkeypatch, 13)
    notify.evaluate(set())
    assert kinds() == []
    with TestClient(app) as c:
        assert c.patch("/settings", json={"muted": "receipt"}, headers=H).status_code == 200


def test_receipt_waits_for_the_guess(monkeypatch) -> None:
    seed_receipt()
    db.set_settings({"guess": "1"})
    at(monkeypatch, 13)
    notify.evaluate(set())
    assert kinds() == []
    db.add_guess(D, None, 1)  # "Just show me" is an answer too
    notify.evaluate(set())
    assert kinds() == ["receipt"]


COFFEE = [{"kind": "caffeine_late", "status": "ok", "need": None, "n_with": 4, "effect": {"metric": "bed_start", "delta": 25.4}}]


def because_is(mp: pytest.MonkeyPatch, rows: list[dict]) -> list[tuple[date, date]]:
    calls: list[tuple[date, date]] = []
    mp.setattr(notify, "because", lambda day, today: calls.append((day, today)) or rows)
    return calls


def test_because_line_wording_and_first_with_effect(monkeypatch) -> None:
    eff = lambda kind, metric, delta: {"kind": kind, "status": "ok", "need": None, "n_with": 4,
                                       "effect": {"metric": metric, "delta": delta}}
    learning = {"kind": "alcohol", "status": "learning", "need": 2, "n_with": 1, "effect": None}
    for row, line in ((eff("caffeine_late", "bed_start", 25.4), " After late coffee you fall asleep about 25 min later."),
                      (eff("alcohol", "bed_start", -14.6), " After alcohol you fall asleep about 15 min earlier."),
                      (eff("late_meal", "sleep_score", -6.2), " After a late meal your sleep score is about 6 points lower."),
                      (eff("stress", "sleep_score", 4.0), " After stress your sleep score is about 4 points higher.")):
        because_is(monkeypatch, [learning, row])  # a kind without an effect is skipped
        assert notify._because_line(D, D) == line
    because_is(monkeypatch, [eff("phone_in_bed", "bed_start", 30.0), eff("alcohol", "bed_start", 20.0)])
    assert notify._because_line(D, D) == " After alcohol you fall asleep about 20 min later."  # no wording for the kind: skipped
    because_is(monkeypatch, [learning])
    assert notify._because_line(D, D) == ""
    because_is(monkeypatch, [])
    assert notify._because_line(D, D) == ""


def test_bedtime_body_gets_the_because_sentence(monkeypatch) -> None:
    db.set_settings({"wake_weekday": "07:00"})
    calls = because_is(monkeypatch, COFFEE)
    at(monkeypatch, 22, 40)
    notify.evaluate(set())
    assert bed() == [("bedtime", "Wind down", "In bed by 23:15 to be rested for 07:00. After late coffee you fall asleep about 25 min later.")]
    assert calls == [(D, D)]  # this evening's journal
    at(monkeypatch, 23, 25)  # the lights-out one stays as it was
    notify.evaluate(set())
    assert bed()[1:] == [("bedtime_soon", "Time for bed", "Lights out by 23:30 — 7 h 30 min before your 07:00 alarm.")]


def test_bedtime_fallback_body_gets_the_because_sentence(monkeypatch) -> None:
    seed_best_window()
    because_is(monkeypatch, COFFEE)
    at(monkeypatch, 21, 40)
    notify.evaluate(set())
    (n,) = notify.pending()
    assert n["body"] == "Your best nights start around 22:00. After late coffee you fall asleep about 25 min later."


def test_morning_because_only_when_sleep_score_under_70(monkeypatch) -> None:
    calls = because_is(monkeypatch, COFFEE)
    for score, want in ((60, "7 h 15 min asleep · Readiness 71 After late coffee you fall asleep about 25 min later."),
                        (70, "7 h 15 min asleep · Readiness 71"), (None, "7 h 15 min asleep · Readiness 71")):
        seed_morning(score, 71)
        at(monkeypatch, 9)
        notify.evaluate(set())
        assert notify.pending()[-1]["body"] == want
        with closing(db.connect()) as con, con:
            con.execute("DELETE FROM notifications")
    assert calls == [(D - timedelta(1), D)]  # yesterday's evening, asked only for the 60
    for s in ({"calm": "1"}, {"guess": "1"}):  # calm and guess-first bodies would give the night away
        db.set_settings({"calm": "0", "guess": "0"} | s)
        seed_morning(60, 71)
        notify.evaluate(set())
        assert notify.pending()[-1]["body"] == "7 h 15 min asleep"
        with closing(db.connect()) as con, con:
            con.execute("DELETE FROM notifications")
    assert len(calls) == 1


def test_one_morning_notification(monkeypatch) -> None:
    seed_morning(78, 82)
    at(monkeypatch, 8)
    notify.evaluate({D})
    notify.evaluate({D})
    assert kinds() == ["morning"]


def eve() -> list[dict]:
    return [n for n in notify.pending() if n["kind"] == "evening"]


def test_evening_two_hours_before_bed_once(monkeypatch) -> None:
    """Wake 07:00, need 450, no debt: in bed 23:15 → evening window 21:15-23:15, once per evening."""
    db.set_settings({"wake_weekday": "07:00"})
    at(monkeypatch, 21, 10)
    notify.evaluate(set())
    assert eve() == []
    at(monkeypatch, 21, 20)
    notify.evaluate(set())
    at(monkeypatch, 22, 50)
    notify.evaluate(set())
    assert [(n["title"], n["body"], n["extra"]) for n in eve()] == \
        [("This evening", "In bed by 23:15. Time to wind down.", {"open": "reports"})]
    at(monkeypatch, 21, 30, day=D + timedelta(1))
    notify.evaluate(set())
    assert len(eve()) == 2


def test_evening_not_after_bedtime_or_without_plan(monkeypatch) -> None:
    at(monkeypatch, 22)
    notify.evaluate(set())
    assert eve() == []  # no wake time, no planned bedtime
    db.set_settings({"wake_weekday": "07:00", "calm": "1"})
    at(monkeypatch, 23, 20)
    notify.evaluate(set())
    assert eve() == []
    at(monkeypatch, 22)
    notify.evaluate(set())
    assert eve()[0]["body"] == "Bedtime is close. Time to wind down."


def off() -> list[tuple[str, str]]:
    return [(n["title"], n["body"]) for n in notify.pending() if n["kind"] == "ringoff"]


def worn(h: int, m: int, v: float) -> None:
    load({"ring_worn": {datetime(D.year, D.month, D.day, h, m).timestamp(): v}})


def test_ringoff_once_in_window_after_20_min(monkeypatch) -> None:
    """Wake 07:00: in bed by 23:15 → window 22:15-23:45."""
    db.set_settings({"wake_weekday": "07:00"})
    worn(21, 0, 1.0)
    worn(21, 30, 0.0)
    at(monkeypatch, 22, 10)  # off 40 min, before the window
    notify.evaluate(set())
    assert off() == []
    at(monkeypatch, 22, 20)
    notify.evaluate(set())
    at(monkeypatch, 22, 40)
    notify.evaluate(set())
    assert off() == [("Ring is off", "Off since 21:30. Put it on before bed to track tonight.")]


def test_ringoff_quiet_when_worn_short_off_late_or_muted(monkeypatch) -> None:
    db.set_settings({"wake_weekday": "07:00"})
    worn(22, 0, 1.0)
    at(monkeypatch, 22, 30)
    notify.evaluate(set())  # worn
    worn(22, 20, 0.0)
    notify.evaluate(set())  # off 10 min
    at(monkeypatch, 23, 50)
    notify.evaluate(set())  # off 90 min, after the window
    at(monkeypatch, 23, 0)
    db.set_settings({"muted": "ringoff"})
    notify.evaluate(set())
    assert off() == []
    db.set_settings({"muted": ""})
    notify.evaluate(set())
    assert off() == [("Ring is off", "Off since 22:20. Put it on before bed to track tonight.")]


def phq() -> list[dict]:
    return [{k: n[k] for k in ("title", "body", "extra")} for n in notify.pending() if n["kind"] == "phq"]


PHQ = {"title": "Two-minute check", "body": "The depression questionnaire, every two weeks.", "extra": {"open": "phq"}}


def test_phq_fires_when_on_without_sample_and_not_when_off(monkeypatch) -> None:
    at(monkeypatch, 12)
    notify.evaluate(set())
    assert phq() == []  # default off
    db.set_settings({"phq": "1"})
    notify.evaluate(set())
    notify.evaluate(set())
    assert phq() == [PHQ]


def test_phq_only_10_to_20_and_14_days_after_sample(monkeypatch) -> None:
    db.set_settings({"phq": "1"})
    for h in (9, 20):
        at(monkeypatch, h)
        notify.evaluate(set())
    assert phq() == []
    load({"phq9_total": {datetime(D.year, D.month, D.day, 8).timestamp(): 7.0}})
    at(monkeypatch, 11, day=D + timedelta(13))
    notify.evaluate(set())
    assert phq() == []
    at(monkeypatch, 11, day=D + timedelta(14))
    notify.evaluate(set())
    assert phq() == [PHQ]


def test_phq_not_twice_inside_14_days_unanswered(monkeypatch) -> None:
    db.set_settings({"phq": "1"})
    at(monkeypatch, 12)
    notify.evaluate(set())
    notify.ack(notify.pending()[0]["id"])
    at(monkeypatch, 12, day=D + timedelta(13))
    notify.evaluate(set())
    assert phq() == []
    at(monkeypatch, 13, day=D + timedelta(14))  # 14 days after it fired at 12:00
    notify.evaluate(set())
    assert phq() == [PHQ]


def nudge(kind: str) -> list[tuple[str, str]]:
    return [(n["title"], n["body"]) for n in notify.pending() if n["kind"] == kind]


DOSE = [("Dose logged?", "Nothing logged today. Usual time 08:00.")]


def test_dose_fires_once_60_min_after_usual_time(monkeypatch) -> None:
    walk()
    db.set_settings({"medication_started": "2026-10-01"})
    at(monkeypatch, 8, 59)
    notify.evaluate(set())
    assert nudge("dose") == []
    at(monkeypatch, 9)
    notify.evaluate(set())
    assert nudge("dose") == DOSE
    notify.ack(notify.pending()[0]["id"])
    at(monkeypatch, 11)
    notify.evaluate(set())
    assert nudge("dose") == []  # once a day, even after it was shown


def test_dose_quiet_off_medication_logged_after_14_or_muted(monkeypatch) -> None:
    walk()
    at(monkeypatch, 10)
    notify.evaluate(set())  # medication_started not set
    db.set_settings({"medication_started": "2026-10-01"})
    at(monkeypatch, 14)
    notify.evaluate(set())  # 14:00 and later
    at(monkeypatch, 10)
    db.set_settings({"muted": "dose"})
    notify.evaluate(set())
    assert nudge("dose") == []
    db.set_settings({"muted": ""})
    db.add_journal(D.isoformat(), "medication", "07:30", None, 0)
    notify.evaluate(set())
    assert nudge("dose") == []
    with closing(db.connect()) as con, con:
        con.execute("DELETE FROM journal")
    notify.evaluate(set())
    assert nudge("dose") == DOSE


MEAL = [("Nothing eaten since your dose?", "No meal logged since 08:05.")]


def meal(h: int, m: int, v: float = 1.0) -> None:
    load({"moment_meal": {datetime(D.year, D.month, D.day, h, m).timestamp(): v}})


def test_meal_fires_once_4_h_after_dose_inside_window(monkeypatch) -> None:
    walk()
    db.add_journal(D.isoformat(), "medication", "08:05", None, 0)
    meal(7, 30)  # before the dose: does not count
    at(monkeypatch, 12, 4)
    notify.evaluate(set())
    assert nudge("meal") == []
    at(monkeypatch, 12, 5)
    notify.evaluate(set())
    notify.evaluate(set())
    assert nudge("meal") == MEAL


def test_meal_quiet_without_dose_after_meal_past_window_or_muted(monkeypatch) -> None:
    walk()
    at(monkeypatch, 13)
    notify.evaluate(set())  # no dose today
    db.add_journal((D - timedelta(1)).isoformat(), "medication", "08:05", None, 0)
    notify.evaluate(set())  # yesterday's dose
    db.add_journal(D.isoformat(), "medication", "08:05", None, 0)
    at(monkeypatch, 16, 5)
    notify.evaluate(set())  # window 8 h ends 16:05
    at(monkeypatch, 13)
    db.set_settings({"muted": "meal"})
    notify.evaluate(set())
    db.set_settings({"muted": ""})
    meal(10, 0)
    notify.evaluate(set())
    assert nudge("meal") == []
    meal(10, 0, 2.0)  # cancelled
    notify.evaluate(set())
    assert nudge("meal") == MEAL


def test_strain_temperature_with_heart_fires_on_the_first_night(monkeypatch) -> None:
    sig = {"index": 25, "level": "elevated", "flags": {"rhr": 2.0, "temp": 2.0}, "deltas": {"rhr": 4.2, "temp": 0.62},
           "usual": {"rhr": 55.0, "temp": 36.0}, "streak": 1, "temp_led": "alone"}
    db.save_day(D, (None, None, None), {"signals": sig}, {})
    at(monkeypatch, 9)
    notify.evaluate(set())
    assert kinds() == []  # temperature on its own waits for a second night
    db.save_day(D, (None, None, None), {"signals": sig | {"temp_led": "combo"}}, {})
    notify.evaluate(set())
    (n,) = notify.pending()
    assert n["body"] == ("Resting HR +4 bpm and skin temperature +0.6 °C vs your usual last night. "
                         "Rest and hydrate; see a doctor if you feel unwell.")
    assert not ILLNESS.search(n["body"]) and "fever" not in n["body"].lower()
