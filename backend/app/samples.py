import math
import os
import re
import sqlite3
import time
from contextlib import closing
from datetime import date, datetime
from zoneinfo import ZoneInfo

from . import db

LINE = re.compile(r"([A-Za-z_:][\w:]*)(?:\{[^}]*\})?\s+(\S+)(?:\s+(\d+))?\s*")


def tz() -> ZoneInfo | None:
    return ZoneInfo(os.environ["TZ"]) if os.environ.get("TZ") else None  # unset: host local time


def midnight(d: date) -> datetime:
    return datetime(d.year, d.month, d.day, tzinfo=tz())


def dates_in_body(body: bytes) -> set[date]:
    tz_ = tz()
    out: set[date] = set()
    for line in body.decode(errors="replace").splitlines():
        f = line.split()
        if len(f) < 3:  # no timestamp field: "a 5" is not 1970
            continue
        try:
            out.add(datetime.fromtimestamp(int(f[-1]) / 1000, tz_).date())
        except (ValueError, IndexError, OverflowError, OSError):
            continue
    return out


def parse(body: bytes) -> list[tuple[str, int, float]]:
    """Prometheus text lines to (metric, ts_ms, value); labels dropped (one device), bad lines skipped."""
    out: list[tuple[str, int, float]] = []
    now = int(time.time() * 1000)
    for line in body.decode(errors="replace").splitlines():
        m = LINE.fullmatch(line.strip())
        if not m:
            continue
        try:
            v = float(m[2])
        except ValueError:
            continue
        if math.isfinite(v):
            out.append((m[1], int(m[3]) if m[3] else now, v))
    return out


def put(rows: list[tuple[str, int, float]]) -> None:
    """One transaction; a re-sent sample keeps the larger value."""
    with closing(db.connect()) as con, con:
        con.executemany("INSERT INTO samples VALUES(?,?,?) ON CONFLICT(metric, ts) DO UPDATE "
                        "SET value = excluded.value WHERE excluded.value > value", rows)


def replace(con: sqlite3.Connection, ring: str, rows: list[tuple[str, int, float]], lo: int, hi: int) -> set[date]:
    """The samples made from `ring`'s tape in [lo, hi) ms become exactly `rows`: a lower value counts, and one no longer made goes.
    Returns the local dates that changed.

    tape_sample remembers who said what at a key: each tape under its ring, any other source (put) under ''. `samples` shows the
    largest of them, as put does, so a value that came through put is never lowered or removed here."""
    old = {(m, t): v for m, t, v in con.execute("SELECT metric, ts, value FROM tape_sample WHERE ring=? AND ts>=? AND ts<?", (ring, lo, hi))}
    new = {(m, t): v for m, t, v in rows}
    times: set[float] = set()
    for key in old.keys() | new.keys():
        if old.get(key) == new.get(key):
            continue
        said = dict(con.execute("SELECT ring, value FROM tape_sample WHERE metric=? AND ts=?", key).fetchall())
        shown = con.execute("SELECT value FROM samples WHERE metric=? AND ts=?", key).fetchone()
        if shown and shown[0] > max(said.values(), default=-math.inf):   # put was here since
            said[""] = shown[0]
            con.execute("INSERT OR REPLACE INTO tape_sample VALUES(?,?,'',?)", (*key, shown[0]))
        said.pop(ring, None)
        if key in new:
            said[ring] = new[key]
            con.execute("INSERT OR REPLACE INTO tape_sample VALUES(?,?,?,?)", (*key, ring, new[key]))
        else:
            con.execute("DELETE FROM tape_sample WHERE metric=? AND ts=? AND ring=?", (*key, ring))
        if said:
            con.execute("INSERT OR REPLACE INTO samples VALUES(?,?,?)", (*key, max(said.values())))
        else:
            con.execute("DELETE FROM samples WHERE metric=? AND ts=?", key)
        times.add(key[1] / 1000)
        if key[0] == "biometric_sleep_end_ts":      # the night counts for the day it ends on
            times |= {v for v in (old.get(key), new.get(key)) if v is not None}
    return {datetime.fromtimestamp(t, tz()).date() for t in times}


def delete_phq(ts_ms: int) -> bool:
    """Removes the questionnaire result at ts_ms (the user's own entry; nothing else is ever deleted). False if none."""
    with closing(db.connect()) as con, con:
        if not con.execute("SELECT 1 FROM samples WHERE metric='phq9_total' AND ts=?", (ts_ms,)).fetchone():
            return False
        con.execute("DELETE FROM samples WHERE metric IN ('phq9_total', 'phq9_item9') AND ts=?", (ts_ms,))
    return True


def raw(metric: str, start: datetime, end: datetime) -> dict[float, float]:
    """Samples in [start, end] as {unix_s: value}, ascending."""
    with closing(db.connect()) as con:
        rows = con.execute("SELECT ts, value FROM samples WHERE metric=? AND ts BETWEEN ? AND ? ORDER BY ts",
                           (metric, round(start.timestamp() * 1000), round(end.timestamp() * 1000))).fetchall()
    return {ts / 1000: v for ts, v in rows}


def grid(metric: str, start: datetime, end: datetime, step_s: int, lookback_s: int) -> dict[float, float]:
    """Points on the epoch-aligned step grid in [start, end]; each is the last sample in (t - lookback, t], else absent."""
    t = math.ceil(start.timestamp() / step_s) * step_s
    e = end.timestamp()
    with closing(db.connect()) as con:
        rows = con.execute("SELECT ts, value FROM samples WHERE metric=? AND ts > ? AND ts <= ? ORDER BY ts",
                           (metric, round((t - lookback_s) * 1000), round(e * 1000))).fetchall()
    out: dict[float, float] = {}
    i, last = 0, None
    while t <= e:
        while i < len(rows) and rows[i][0] <= t * 1000:
            last = rows[i]
            i += 1
        if last and last[0] > (t - lookback_s) * 1000:
            out[float(t)] = last[1]
        t += step_s
    return out
