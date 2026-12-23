"""A scripted day for the power meter (ringemu.Emu.power): the same 24 hours for stock and for our firmware.

python emu/day.py --image stock
python emu/day.py --image fw/build/first.bin [--hours 24] [--sync-min 60] [--variant workout]

--hours shortens every part of the day by the same factor, the syncs keep their distance.  Needs the ROM, flash and RAM dumps of README.md; our image
also needs rescue.bin next to it (fw/build.py makes both).  Nothing here talks to a ring.
"""
import argparse, collections, contextlib, io, math, random, struct, time
from pathlib import Path

import ringemu, romboot

STOCK = ringemu.HERE / "firmware" / "RT09_3.10.22_260420" / "RT09_3.10.22_260420.bin"
MINUTE, HOUR = 60_000, 3_600_000
HEALTHY = 0xFFFF0000                                    # a start log word: this build was confirmed by a phone


def desk():
    """An hour and a half at a desk, looping: 18 s of fidgeting in every 45, then a new posture (the day of test_main.py)."""
    r, rests = random.Random(1), [(0, 0, 1000), (400, 0, 917), (0, 500, 866), (-300, 300, 906)]
    return [tuple(int(v + (r.gauss(0, 70) if i % 1125 < 450 else 0)) for v in rests[i // 1125]) for i in range(4500)]


# What the ring sees in each part: Emu's inputs; bpm is ringemu.PULSE_BPM, turns: a sleeper's, one every 25 minutes.
REST = dict(recording=None, still=True, walk_hz=0, on_finger=True, charging=False, bpm=65, rmssd_ms=30, skin_c=33.0, turns=False)
PARTS = {"desk": dict(recording=desk(), bpm=75), "walk": dict(still=False, walk_hz=1.8, bpm=100, rmssd_ms=15), "off": dict(on_finger=False, skin_c=24.0),
         "sofa": {}, "sleep": dict(bpm=55, rmssd_ms=40, skin_c=35.0, turns=True), "run": dict(still=False, walk_hz=2.7, bpm=150, rmssd_ms=5),
         "drawer": dict(on_finger=False, skin_c=20.0), "charger": dict(on_finger=False, charging=True)}
# From 8:00.  7.5 h sleep, 13.5 h desk, two walks, 1 h off; what is left of the 24 h, 1.25 h, is spent sitting still.
DAY = (("desk", 4), ("walk", 0.5), ("desk", 4.5), ("off", 1), ("desk", 3), ("walk", 0.25), ("desk", 2), ("sofa", 1.25), ("sleep", 7.5))
VARIANTS = {"reference": dict(),
            "no phone": dict(sync_min=0),
            "workout": dict(day=(("desk", 3), ("run", 1), *DAY[1:])),
            "drawer": dict(day=(("drawer", 24),), sync_min=0),
            "rescue": dict(day=(("drawer", 24),), sync_min=0, rescue=True),
            "link held": dict(held=True),
            "charged at lunch": dict(day=(*DAY[:3], ("charger", 1), *DAY[4:]))}


class Stock(ringemu.Emu):
    """Stock on the ring's own Bluetooth stack and flash, with the app's settings, and the old app's sync."""
    def __init__(self, image):
        super().__init__(quiet_mem=True, image=image, kernel="real", stack="real")
        self.mtu = 247

    def go(self, ms, boot=False):
        with contextlib.redirect_stdout(io.StringIO()):
            if boot: self.boot()
            self.run(self.now + ms)

    def say(self, *commands):
        """One command after the other, each until the ring has said nothing for 300 ms; "v2:": to the second service."""
        for c in commands:
            n, quiet, end = -1, 0, self.now + 8000
            if c[:3] == "v2:": self.ble_write(bytes.fromhex(c[3:]), ringemu.OTA_UUID)
            else:
                p = bytes.fromhex(c).ljust(15, b"\0")
                self.ble_write(p + bytes([sum(p) & 0xFF]))
            while self.now < end and (quiet < 300 or not n):
                was, n = n, len(self.notified) + len(self.notified_v2)
                quiet = quiet + 50 if was == n else 0
                self.go(50)

    def clock(self):
        """The set-time command: 2026-12-19 and 8:00 at the emulator's start, in decimal digits read as hex."""
        s = 8 * 3600 + self.now // 1000
        return "01" + "%02d%02d%02d%02d%02d%02d" % (26, 12, 19 + s // 86400, s // 3600 % 24, s // 60 % 60, s % 60)

    def settle(self):                                   # heart rate every 5 minutes, SpO2, stress, HRV, temperature on
        self.say(self.clock(), "16020105", "2c02011e", "360201", "380201", "3a030201")
        self.ble_disconnect()

    def sync(self):
        """The histories the app reads (SyncWorker), as test_ringemu.r09_day asks for them."""
        day = struct.pack("<I", 1_797_638_400 + (8 * 3600 + self.now // 1000) // 86400 * 86400).hex()
        self.say(self.clock(), "03", "15" + day, "3900", "3700", "43000f005f01", "v2:bc2501003e8102", "v2:bc2a0100ff00ff", "v2:bc270100ff00ff")
        self.ble_disconnect()


def ours(image):
    """Our firmware after its install and a first confirmed start, with the phone of main_emu.py."""
    import main_emu
    flash = bytearray(romboot.place(ringemu.FLASH_R09.read_bytes(), app=romboot.ready(romboot.body(Path(image).read_bytes()))))
    struct.pack_into("<I", flash, main_emu.LOG - 0x800000, HEALTHY)
    at = main_emu.TAPE - 0x800000
    flash[at:at + main_emu.TAPE_SIZE] = b"\xff" * main_emu.TAPE_SIZE

    class Ours(main_emu.Ring):
        place, seen = 0, None

        def settle(self): self.sync()

        def sync(self):
            _, d = super().sync(self.place, self.place or None)
            assert d.complete, f"a sync broke off at {self.now} ms: {d.status}"
            self.place = d.end

        def workout(self, on):
            assert self.ask("WORKOUT", on=on, type=0)["status"] == "OK"
            self.ble_disconnect()

        def note(self):                                 # the state records so far; the tape holds about a day
            self.seen = (self.seen or {}) | {r.uptime: r.fields["state"] for r in self.records if r.type == "STATUS"}

    was, main_emu.build.OUT = main_emu.build.OUT, Path(image).resolve().parent       # where Ring looks for rescue.bin
    try: e = Ours(bytes(flash))
    finally: main_emu.build.OUT = was
    e.phone_link = (12, 0, 500)                         # 15 ms: the app asks for high priority (PROTOCOL.md 5)
    return e


def run(image="stock", hours=24, **how):
    """A day, or with `how` one of VARIANTS.  See run_day for what it returns."""
    was = ringemu.VC30_PROX, ringemu.PULSE_BPM
    try: return run_day(image, hours, **how)
    finally: ringemu.VC30_PROX, ringemu.PULSE_BPM = was


def run_day(image, hours, sync_min=60, day=DAY, held=False, rescue=False):
    """-> {"parts": [(name, counts)], "all": counts without the charger's parts, "states": ring state -> s, "awake": .., "syncs", "resets", "took"}."""
    ringemu.VC30_PROX = {True: 200 << 8, False: 90 << 8}        # the dump's factory record: 85 in the air, 254 on the finger
    took, scale = time.time(), hours / sum(h for _, h in day)
    e = Stock(STOCK) if str(image) == "stock" else ours(image)
    own = hasattr(e, "note")
    e.still = True
    e.go(5000, boot=True)
    e.settle()
    if rescue:
        import proto
        assert own and e.ask("GO_TO_RESCUE", guard=proto.RESCUE_GUARD)["status"] == "OK"
        e.go(5000)
        assert e.advertised == "Circa rescue"
    e.go(2 * MINUTE)                                    # past the minute of fast advertising after a start
    if held:                                            # a phone that connects again whenever the ring lets go
        e.hw["held"] = {"at": e.now + 1000, "interval": 1000, "keep": True, "fire": lambda: e.connected or e.phone_wait or e.link_up()}
    resets, start, parts, syncs = e.resets, e.now, [], 0
    due, at, counts = start + sync_min * MINUTE if sync_min else math.inf, float(start), e.power_counts()
    for name, h in day:
        how = {**REST, **PARTS[name]}
        ringemu.PULSE_BPM, turns, charging = how.pop("bpm"), how.pop("turns"), how.pop("charging")
        for k, v in how.items(): setattr(e, k, v)
        if charging != e.charging:
            e.charging = charging
            e.raise_pin(ringemu.CHARGER_PIN)
        at += h * scale * HOUR
        if own and name == "run": e.workout(1)
        turn, side = e.now + 25 * MINUTE if turns else math.inf, 0
        while e.now < round(at):
            e.go(min(round(at), due, turn) - e.now)
            if e.now >= turn:
                side += 1
                e.turn(70 * (side % 2), 5000)
                turn += 25 * MINUTE
            if e.now >= due:
                e.sync()
                syncs, due = syncs + 1, due + sync_min * MINUTE
                if own: e.note()
        if own and name == "run": e.workout(0)
        now = e.power_counts()
        parts.append((name, collections.Counter({k: v - counts[k] for k, v in now.items()})))
        counts = now
    out = {"parts": parts, "all": sum((n for name, n in parts if name != "charger"), collections.Counter()), "states": {}, "syncs": syncs,
           "resets": e.resets - resets, "took": time.time() - took, "emu": e}
    if own and not rescue:
        e.note()
        names, seen = ("CHARGER", "OFF", "DAY", "SLEEP", "WORKOUT", "LOW"), sorted(e.seen.items())
        states = collections.Counter()
        for (a, s), (b, _) in zip(seen, seen[1:] + [(e.now // 1000, 0)]): states[names[s]] += max(0, b - max(a, start // 1000))
        out["states"] = dict(states)
    return out


def swings(n):
    """[(coefficient, uA less at its low end, uA more at its high end)], the largest first: which figures the answer rests on."""
    c = {k: v[0] for k, v in ringemu.POWER.items()}
    ua = lambda **one: sum(ringemu.charge(n, {**c, **one}).values()) / n["us"] * 1e6
    base = ua()
    # one part's modes move together: they come from one table
    group = lambda k: "accel" if k.startswith("accel") else "charger" if k.startswith("charger") else k
    out = [(g, *(ua(**{k: v[i] for k, v in ringemu.POWER.items() if group(k) == g}) - base for i in (1, 2))) for g in dict.fromkeys(map(group, c))]
    return sorted(out, key=lambda x: x[1] - x[2])


def likely(n):
    """The average's range if the coefficients are off independently of each other: root of the sum of squares."""
    s, ua = swings(n), ringemu.power_of(n)["uA"][0]
    return ua - math.sqrt(sum(a * a for _, a, _ in s)), ua + math.sqrt(sum(b * b for *_, b in s))


def report(r):
    n = r["all"]
    p, (lo, hi) = ringemu.power_of(n), likely(n)
    days = lambda ua: ringemu.CELL_UAH / 24 / ua
    lines = [f"{p['hours']:.2f} h, {r['syncs']} syncs, {r['resets']} resets; ran {r['took']:.0f} s", "",
             f"{'part':<10}{'hours':>7}{'uA':>8}{'asleep %':>10}{'wake-ups/h':>12}{'light min':>11}"]
    for name, k in r["parts"]:
        q = ringemu.power_of(k)
        lines.append(f"{name:<10}{q['hours']:>7.2f}{q['uA'][0]:>8.1f}{100 * k['dlps'] / k['us']:>10.2f}{k['wakes'] / q['hours']:>12.0f}{k['optic on'] / 6e7:>11.1f}")
    if r["states"]: lines += ["", "ring states, h: " + ", ".join(f"{k} {v / 3600:.2f}" for k, v in r["states"].items())]
    lines += ["", f"{'consumer':<22}{'uAh':>9}{'low':>9}{'high':>9}{'uA':>8}{'%':>6}"]
    for k, (v, a, b) in sorted(p["uAh"].items(), key=lambda kv: -kv[1][0]):
        lines.append(f"{k:<22}{v:>9.1f}{a:>9.1f}{b:>9.1f}{v / p['hours']:>8.2f}{100 * v / p['hours'] / p['uA'][0]:>6.1f}")
    lines.append(f"  of CPU running, waiting for the I2C bus: {ringemu.POWER['cpu'][0] * n['bus'] / 3.6e6:.1f} uAh")
    lines += [f"{'total':<22}" + "".join(f"{x * p['hours']:>9.1f}" for x in p["uA"]) + f"{p['uA'][0]:>8.2f}", "",
              f"average {p['uA'][0]:.1f} uA = {p['days'][0]:.1f} days; coefficients off independently {lo:.0f}..{hi:.0f} uA = {days(hi):.1f}..{days(lo):.1f} days; "
              f"all at one end {p['uA'][1]:.0f}..{p['uA'][2]:.0f} uA", "what it rests on, uA: " + ", ".join(f"{k} {a:+.1f}/{b:+.1f}" for k, a, b in swings(n)[:8])]
    return "\n".join(lines)


if __name__ == "__main__":
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("--image", default="stock", help="stock, or our first.bin")
    a.add_argument("--hours", type=float, default=24)
    a.add_argument("--sync-min", type=int, default=60, help="minutes between syncs; 0: no phone")
    a.add_argument("--variant", choices=VARIANTS, default="reference")
    a = a.parse_args()
    with contextlib.redirect_stdout(io.StringIO()): r = run(a.image, a.hours, **{"sync_min": a.sync_min, **VARIANTS[a.variant]})
    print(f"{a.image}, {a.variant}\n" + report(r))
    print("wake-ups by cause:", dict(r["emu"].wakes))
