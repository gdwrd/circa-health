"""The ring's raw tape in circa.db, and the samples made from it. Raw bytes are never deleted: rebuild() can run again on all of them."""
import sqlite3
import threading
from binascii import crc_hqx
from contextlib import closing
from datetime import date

from . import db, samples, tape_metrics
from .tape import HEADER, MAGIC, SECTOR, Record, decode
from .tape import date as dated

SECTORS = 14            # what the ring holds
DAY = 86400
LOCK = threading.Lock()  # uploads come from FastAPI's thread pool; one process, as main.RESCORE_LOCK
FOREVER = 2 ** 40


def _chunks(con: sqlite3.Connection, ring: str, tape: int, lo: int, hi: int) -> list[tuple[int, bytes]]:
    """Stored (position, bytes) that touch [lo, hi), ascending; stored chunks never overlap."""
    return [tuple(r) for r in con.execute(
        "SELECT pos, data FROM ring_log WHERE ring=? AND tape=? AND pos>? AND pos<? AND pos+length(data)>? ORDER BY pos",
        (ring, tape, lo - SECTORS * SECTOR, hi, lo))]


def _records(chunks: list[tuple[int, bytes]]) -> list[Record]:
    """Decoded and dated. Bytes not held become FE: never a frame, so the decoder treats a gap as damage that may hide a restart."""
    sectors: dict[int, bytearray] = {}
    for pos, data in chunks:
        at = 0
        while at < len(data):
            n, offset = divmod(pos + at, SECTOR)
            part = data[at:at + SECTOR - offset]
            s = sectors.setdefault(n, bytearray())
            s.extend(b"\xfe" * (offset - len(s)))
            s[offset:offset + len(part)] = part
            at += len(part)
    numbers = sorted(sectors)
    return dated(decode(b"".join(bytes(sectors[n]) if n == numbers[-1] else bytes(sectors[n]).ljust(SECTOR, b"\xfe")
                                 for n in numbers)).records)


def _merge(old: bytes, new: bytes) -> bytes | None:
    """Two reads of the same flash. Between erases bits only go from 1 to 0, so one of them must hold every 0 of the other;
    if not, the bytes come from two tapes: None."""
    if old == new:
        return old
    both = bytes(a & b for a, b in zip(old, new))
    return both if both in (old, new) else None


def _pieces(con: sqlite3.Connection, ring: str, tape: int, start: int, data: bytes) -> list[tuple[int, bytes, bool]] | None:
    """What storing `data` would write: (position, bytes, is a new row). None: this is another tape."""
    end, at, out = start + len(data), start, []
    for pos, old in _chunks(con, ring, tape, start, end):
        a, b = max(pos, start), min(pos + len(old), end)
        both = _merge(old[a - pos:b - pos], data[a - start:b - start])
        if both is None:
            return None
        if a > at:
            out.append((at, data[at - start:a - start], True))
        if both != old[a - pos:b - pos]:
            out.append((pos, old[:a - pos] + both + old[b - pos:], False))
        at = b
    if at < end:
        out.append((at, data[at - start:], True))
    return out


def _boots_grow(con: sqlite3.Connection, ring: str, tape: int, start: int, data: bytes) -> bool:
    """Boot numbers only grow along one tape; checked against the neighbours in position, however far they are."""
    end = start + len(data)
    before = con.execute("SELECT MAX(pos+length(data)) FROM ring_log WHERE ring=? AND tape=? AND pos<?", (ring, tape, start)).fetchone()[0]
    after = con.execute("SELECT MIN(pos) FROM ring_log WHERE ring=? AND tape=? AND pos>=?", (ring, tape, end)).fetchone()[0]
    lo = ((min(before, start) if before else start) - 1) // SECTOR * SECTOR
    hi = (max(after or 0, end) // SECTOR + 1) * SECTOR
    near = [(pos, bytes(old)) for pos, old in _chunks(con, ring, tape, lo, hi)]
    new = [p[:2] for p in _pieces(con, ring, tape, start, data) or [] if p[2]]
    boots = [r.boot for r in _records(sorted(near + new)) if r.boot is not None]
    return boots == sorted(boots)


def _store(con: sqlite3.Connection, ring: str, start: int, data: bytes) -> int:
    """Writes the bytes not held yet and returns the number of the tape they belong to.

    A tape is told from the one before it by its content: other bytes at a position already held, or a boot number that falls."""
    tapes = [r[0] for r in con.execute("SELECT DISTINCT tape FROM ring_log WHERE ring=? ORDER BY tape DESC", (ring,))]
    for t in tapes:
        if _pieces(con, ring, t, start, data) == []:
            return t                                    # a repeat, of an older tape too
    tape = tapes[0] if tapes else 1
    pieces = _pieces(con, ring, tape, start, data)
    if pieces is None or not _boots_grow(con, ring, tape, start, data):
        tape += 1
        pieces = [(start, data, True)]
    for pos, part, new in pieces:
        if new:
            con.execute("INSERT INTO ring_log(ring, tape, pos, data) VALUES(?,?,?,?)", (ring, tape, pos, part))
        else:
            con.execute("UPDATE ring_log SET data=?, t0=NULL, t1=NULL WHERE ring=? AND tape=? AND pos=?", (part, ring, tape, pos))
    return tape


def _end(con: sqlite3.Connection, ring: str, tape: int) -> int:
    """Held without a gap up to here, over what the ring can still have: an older gap can never be filled and must not hold it back."""
    runs = con.execute("SELECT pos, pos+length(data) FROM ring_log WHERE ring=? AND tape=? ORDER BY pos", (ring, tape)).fetchall()
    oldest = ((runs[-1][1] - 1) // SECTOR - SECTORS + 1) * SECTOR
    runs = [r for r in runs if r[1] > oldest]
    end = runs[0][0]
    for a, b in runs:
        if a > end:
            break
        end = b
    return end


def upload(ring: str, start: int, data: bytes) -> int:
    """Stores a stretch of raw tape; returns the position up to which it is held. ValueError: the bytes do not belong at `start`."""
    for at in range(-start % SECTOR, len(data) - HEADER.size + 1, SECTOR):
        magic, _, _, number, *_, crc = HEADER.unpack_from(data, at)
        if magic == MAGIC and crc_hqx(data[at:at + 14], 0xFFFF) == crc and number * SECTOR != start + at:
            raise ValueError("sector header does not match its position")
    with LOCK, closing(db.connect()) as con, con:
        return _end(con, ring, _store(con, ring, start, data))


def refresh(ring: str, start: int, end: int) -> set[date]:
    """After an upload of [start, end): dates it and rebuilds the samples of the time it touches. Returns the local dates that changed.

    A new TIME frame also dates, or shifts, what came before it, so the chunks around are dated again and compared.
    shortcut: that looks 14 sectors back, all the ring can hold; a tape sent for longer without a TIME frame needs rebuild(ring)"""
    changed: set[date] = set()
    with LOCK, closing(db.connect()) as con, con:
        for (tape,) in con.execute("SELECT DISTINCT tape FROM ring_log WHERE ring=? AND pos<? AND pos+length(data)>?",
                                   (ring, end, start)).fetchall():
            first, last = start // SECTOR - SECTORS, (end - 1) // SECTOR + SECTORS + 1
            days = _redate(con, ring, tape, first * SECTOR, last * SECTOR)
            for lo in sorted(d for d in days if d - 1 not in days):
                hi = next(d for d in range(lo, lo + len(days)) if d + 1 not in days)
                changed |= _rebuild(con, ring, (lo - 1) * DAY, (hi + 2) * DAY)     # a day around: a night that starts or ends there
    return changed


def _redate(con: sqlite3.Connection, ring: str, tape: int, lo: int, hi: int) -> set[int]:
    """Refreshes t0, t1 (first and last time in a chunk) of the chunks inside [lo, hi); the UTC days of all that changed, before and after."""
    margin = SECTORS * SECTOR       # so that the TIME frames around [lo, hi) are there too
    records = _records(_chunks(con, ring, tape, lo - margin, hi + margin))
    days: set[int] = set()
    i = 0
    for pos, end, *old in con.execute("SELECT pos, pos+length(data), t0, t1 FROM ring_log WHERE ring=? AND tape=? AND pos>=? "
                                      "AND pos+length(data)<=? ORDER BY pos", (ring, tape, lo, hi)).fetchall():
        while i < len(records) and records[i].pos < pos:
            i += 1
        times = []
        while i < len(records) and records[i].pos < end:
            if records[i].utc is not None:
                times.append(records[i].utc)
            i += 1
        new = [min(times), max(times)] if times else [None, None]
        if new != old:
            con.execute("UPDATE ring_log SET t0=?, t1=? WHERE ring=? AND tape=? AND pos=?", (*new, ring, tape, pos))
            for t0, t1 in (old, new):
                if t0 is not None:
                    days |= set(range(int(t0 // DAY), int(t1 // DAY) + 1))
    return days


def _rebuild(con: sqlite3.Connection, ring: str, lo: int, hi: int) -> set[date]:
    records: list[Record] = []
    margin = SECTORS * SECTOR
    for tape, a, b in con.execute("SELECT tape, MIN(pos), MAX(pos+length(data)) FROM ring_log WHERE ring=? AND t1>=? AND t0<=? "
                                  "GROUP BY tape", (ring, lo - 2 * DAY, hi + 2 * DAY)).fetchall():
        records += _records(_chunks(con, ring, tape, a // SECTOR * SECTOR - margin, b + margin))
    rows = [r for r in tape_metrics.metrics(records, samples.tz()) if lo * 1000 <= r[1] < hi * 1000]
    return samples.replace(con, ring, rows, lo * 1000, hi * 1000)


def rebuild(ring: str, lo: int = 0, hi: int = FOREVER) -> set[date]:
    """Makes the samples of [lo, hi) (epoch s; default: all) again from the stored tape. Returns the local dates that changed."""
    with LOCK, closing(db.connect()) as con, con:
        if (lo, hi) == (0, FOREVER):
            for tape, a, b in con.execute("SELECT tape, MIN(pos), MAX(pos+length(data)) FROM ring_log WHERE ring=? GROUP BY tape",
                                          (ring,)).fetchall():
                _redate(con, ring, tape, a // SECTOR * SECTOR, b)
        return _rebuild(con, ring, lo, hi)
