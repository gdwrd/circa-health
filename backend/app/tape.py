"""Decoder of the ring's tape: raw sectors -> typed records, dated by the TIME frames. Format: docs/newfw/TAPE.md."""
import struct
from binascii import crc_hqx
from bisect import bisect
from dataclasses import dataclass, field, replace
from typing import Any

SECTOR, PAGE = 4096, 256
HEADER = struct.Struct("<HBBIHIH")
MAGIC = 0x7AC1
EPOCH_S = (10, 30, 60, 300)   # a motion epoch's `len` code
OK, LOW, GAP = 0, 1, 2        # what a `beats` interval is

NAMES = {0x01: "BOOT", 0x02: "TIME", 0x03: "STATUS", 0x10: "MOTION", 0x11: "STILL", 0x12: "EVENT", 0x20: "BEATS", 0x21: "OPTIC"}
LAYOUT = {
    "BOOT": ("<BHHBIH", "cause build mv flags utc boot"),
    "TIME": ("<IHhIH", "utc utc_ms offset_min uptime uptime_ms"),
    "STATUS": ("<BBHBBBB", "state reason mv percent charger unsent_kb dropped"),
    "STILL": ("<Bbbb", "units x y z"),
    "OPTIC": ("<BBBHBBHBBHB", "bpm valid end level pulse led ntc proximity jerk rmssd reserved"),
}
EPOCH = "x y z spread jerk count still_s turn loose regular gap b11 energy b13 jump b15".split()


@dataclass
class Record:
    pos: int                    # absolute position of the frame
    time: int                   # the frame's own time field, s
    type: str                   # a value of NAMES, or UNKNOWN
    fields: dict[str, Any]
    boot: int | None = None     # None: damage before it may have hidden a restart
    uptime: int | None = None   # s since that boot
    utc: float | None = None    # filled in by date(); None: time unknown
    approx: bool = False        # utc comes from the clock the ring carried over a reset


@dataclass
class Damage:
    pos: int | None             # None: a sector without a valid header
    length: int


@dataclass
class Tape:
    records: list[Record] = field(default_factory=list)
    damage: list[Damage] = field(default_factory=list)


def crc8(data: bytes) -> int:
    crc = 0
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = (crc << 1 ^ 0x107) if crc & 0x80 else crc << 1
    return crc


def _beats(p: bytes) -> list[list[int]] | None:
    """[interval in 1/256 s, OK | LOW | GAP] each; None if the bytes end inside one."""
    prev = p[0] | (p[1] & 0x7F) << 8
    out, i = [[prev, p[1] >> 7]], 2
    while i < len(p):
        b = p[i]
        if b & 0x7F < 127:
            prev += (b & 0x7F) - 63
            out.append([prev, b >> 7])
            i += 1
            continue
        if i + 3 > len(p):
            return None
        v = p[i + 1] | p[i + 2] << 8
        if b == 0xFF:
            out.append([v, GAP])
        else:
            prev = v & 0x7FFF
            out.append([prev, v >> 15])
        i += 3
    return out


def _fields(name: str, p: bytes) -> dict[str, Any] | None:
    """The payload's fields as stored, or None if it does not fit the type's layout."""
    if name in LAYOUT:
        fmt, names = LAYOUT[name]
        return dict(zip(names.split(), struct.unpack(fmt, p))) if len(p) == struct.calcsize(fmt) else None
    if name == "EVENT" and len(p) in (2, 3, 5):
        return {"code": p[0], "value": int.from_bytes(p[1:], "little")}
    if name == "MOTION" and p and len(p) % 16 == 0 and len(p) <= 96:
        epochs = []
        for row in struct.iter_unpack("<3b13B", p):
            e = dict(zip(EPOCH, row))
            b11, b13, b15 = e.pop("b11"), e.pop("b13"), e.pop("b15")
            epochs.append(e | {"rhythm": b11 & 15, "missing": b11 >> 4, "share_x": b13 & 15, "share_y": b13 >> 4,
                               "taps": b15 & 3, "state": b15 >> 2 & 7, "len": b15 >> 5})
        return {"epochs": epochs}
    if name == "BEATS" and len(p) >= 6 and (beats := _beats(p[2:4] + p[6:])) is not None:
        return {"start": p[0], "detector": p[1], "pulse": p[4], "led": p[5], "beats": beats}
    return None


def decode(data: bytes) -> Tape:
    """Whole sectors in any order; only the last one may be short (the head sector as far as it was downloaded).

    A sector given twice counts once, the last copy. After damage the boot of the records that follow is left open until the next
    BOOT frame or sector header shows that no restart was lost in it."""
    tape, sectors = Tape(), {}
    for at in range(0, len(data), SECTOR):
        block = data[at:at + SECTOR]
        if block.count(0xFF) == len(block):
            continue
        magic, version, region, number, *_, crc = HEADER.unpack(block[:16].ljust(16, b"\xff"))
        if (magic, version, region) != (MAGIC, 1, 0) or crc_hqx(block[:14], 0xFFFF) != crc:
            tape.damage.append(Damage(None, len(block)))
            continue
        sectors[number] = block

    open_: list[tuple[Record, int, int]] = []   # records after damage, with the boot and uptime they have if no restart was lost

    def settle(proven: bool) -> None:
        for r, b, up in open_:
            if proven:
                r.boot, r.uptime = b, up
        open_.clear()

    boot = last = -1
    for number in sorted(sectors):
        block = sectors[number]
        _, _, _, _, now, base, _ = HEADER.unpack(block[:16])
        restarted = block[16:17] == b"\x01"     # the sector was opened by a BOOT frame: its header has the new boot already
        settle(last == number - 1 and now == (boot + restarted) & 0xFFFF)
        boot, last, doubt = now, number, False
        for page in range(0, len(block), PAGE):
            p, end = max(page, 16), min(page + PAGE, len(block))
            while p < end and block[p] != 0:
                if block.count(0xFF, p, end) == end - p:
                    break
                stop = p + 5 + block[p + 1] if p + 5 <= end else end + 1
                if block[p] == 0xFF or stop > end or crc8(block[p:stop]):
                    tape.damage.append(Damage(number * SECTOR + p, end - p))
                    doubt = True
                    break
                payload, time = block[p + 4:stop - 1], block[p + 2] | block[p + 3] << 8
                name = NAMES.get(block[p], "UNKNOWN")
                fields = _fields(name, payload)
                if fields is None:
                    name, fields = "UNKNOWN", {"type": block[p], "payload": payload}
                r = Record(number * SECTOR + p, time, name, fields)
                if name == "BOOT":
                    settle(fields["boot"] == (boot + 1) & 0xFFFF)
                    boot, base, doubt = fields["boot"], 0, False
                if doubt:
                    open_.append((r, boot, base + time))
                else:
                    r.boot, r.uptime = boot, base + time
                tape.records.append(r)
                p = stop
    return tape


def date(records: list[Record]) -> list[Record]:
    """The records with `utc` filled in: straight lines between a boot's TIME frames, the nearest one alone outside them.

    A boot without a TIME frame uses the clock its BOOT frame carried over, marked `approx`; without that its time stays unknown."""
    known: dict[int, dict[float, float]] = {}
    carried: dict[int, dict[float, float]] = {}
    for r in records:
        f = r.fields
        if r.type == "TIME" and r.boot is not None:
            known.setdefault(r.boot, {})[f["uptime"] + f["uptime_ms"] / 1000] = f["utc"] + f["utc_ms"] / 1000
        elif r.type == "BOOT" and f["flags"] & 1 and f["utc"]:
            carried[r.boot] = {float(r.uptime): float(f["utc"])}
    clocks = {boot: sorted(points.items()) for boot, points in (carried | known).items()}
    out = []
    for r in records:
        if r.boot not in clocks:
            out.append(replace(r, utc=None, approx=False))
            continue
        clock, up = clocks[r.boot], r.uptime + (r.fields["start"] / 256 if r.type == "BEATS" else 0)
        i = bisect(clock, up, key=lambda c: c[0])
        up0, utc0 = clock[max(i - 1, 0)]
        rate = 1.0
        if 0 < i < len(clock):
            up1, utc1 = clock[i]
            if abs((utc1 - utc0) - (up1 - up0)) <= 2 + 0.1 * (up1 - up0):
                rate = (utc1 - utc0) / (up1 - up0)
            else:                                # the phone's clock was corrected in between: the later one is right
                up0, utc0 = up1, utc1
        out.append(replace(r, utc=utc0 + (up - up0) * rate, approx=r.boot not in known))
    return out
