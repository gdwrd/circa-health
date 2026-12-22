"""The ring with the real main (fw/ring.c ...) in the emulator, and a phone that speaks PROTOCOL.md through proto.py.
Used by test_main.py.  Chips, pins and the link are ringemu.py's own models."""
import struct, sys

import proto, rescue_emu, ringemu, romboot

sys.path.insert(0, str(ringemu.HERE.parent / "fw"))
sys.path.insert(0, str(ringemu.HERE.parent / "backend"))
import build
from app import tape, tape_metrics

SERVICE = proto.SERVICE[:8]
MAIN, LOG, FTL, TAPE, TAPE_SIZE = 0x830000, 0x849000, 0x84A000, 0x872000, 14 * 4096
CHARGER, OFF, DAY, SLEEP, WORKOUT, LOW = range(6)
UTC0 = 1_800_000_000                            # the phone's clock at the ring's virtual 0
ASKED = {0x1C0: 0x12B08 >> 1, 0x1C2: 0, 0x1C4: 1}  # the watchdog latch after a reset the firmware asked for: no rescue window


def flash_with(rescue, main, log=(), tape_data=b""):
    """The dump with rescue, main, start log, and an empty tape (or this one)."""
    flash = bytearray(romboot.place(ringemu.FLASH_R09.read_bytes(), app=romboot.ready(romboot.body(rescue))))
    for a, data in ((MAIN, romboot.body(main)), (LOG, struct.pack(f"<{len(log)}I", *log)), (TAPE, tape_data.ljust(TAPE_SIZE, b"\xff"))):
        flash[a - 0x800000:a - 0x800000 + len(data)] = data
    return bytes(flash)


class Ring(rescue_emu.Emu):
    def __init__(self, flash):
        super().__init__(flash, build.OUT / "rescue.bin")
        self.aon.update(ASKED)
        self.att_errors, self.arrived, self.tag = [], [], 0     # arrived: (when, first byte) of each notification
        # Work-around for ringemu.py: its light rises at a beat.  Blood takes light away, and fw/beats.c counts on that (MAIN.md section 8).
        self.perfusion = -self.perfusion

    def phone_rx(self, acl):
        """Only listens: the emulator keeps neither the ATT errors nor when a notification came."""
        n = len(self.notified)
        super().phone_rx(acl)
        if len(self.notified) > n: self.arrived.append((self.now, self.notified[-1][0]))
        if acl[1] >> 4 & 3 != 1 and acl[6:9] == b"\x04\0\x01": self.att_errors.append(acl[12])

    def go(self, ms, boot=False):
        super().go(ms, boot)
        self.trace[:] = [t for t in self.trace if t["kind"] in ("reset", "fault", "heap", "ble_conn", "cut")]
        return self

    def until(self, what, ms=5000, step=20):
        end = self.now + ms
        while not what() and self.now < end: self.go(step)
        return what()

    # ---- the phone
    def ask(self, name, ms=3000, **fields):
        """One command -> its decoded reply, or None after 3 s."""
        self.tag = self.tag + 1 & 0xFF
        n, tag = len(self.notified), self.tag
        self.ble_write(proto.request(name, tag, **fields), SERVICE)
        found = lambda: next((m for m in map(proto.decode, self.notified[n:]) if m and m.get("reply") == name and m["tag"] == tag), None)
        return self.until(found, ms)

    def set_time(self, offset_min=120):
        utc = UTC0 * 1000 + self.now
        return self.ask("TIME_SET", utc=utc // 1000, utc_ms=utc % 1000, offset_min=offset_min)

    def read(self, position, length=proto.ALL, ms=60000):
        """One LOG_READ to its end or to the first loss."""
        self.tag = self.tag + 1 & 0xFF
        d, n = proto.Download(position, self.tag, length), len(self.notified)
        self.ble_write(d.request, SERVICE)
        end = self.now + ms
        while not d.over and self.now < end and self.connected:
            self.go(20)
            for raw in self.notified[n:]:
                n += 1
                if d.feed(raw): break
        return d

    def sync(self, position=0, ack=None):
        """PROTOCOL.md section 7, hourly.  -> (HELLO's reply, the download)."""
        h = self.ask("HELLO")
        self.set_time()
        if ack is not None: self.ask("LOG_ACK", position=ack)
        d = self.read(position)
        self.ask("STATUS")
        if h["bits"] & 1: self.ask("CONFIRM_HEALTHY")
        self.ble_disconnect()
        self.go(200)
        return h, d

    # ---- looking inside, for the tests only
    @property
    def tape_bytes(self): return self.flash[TAPE - 0x800000:][:TAPE_SIZE]
    @property
    def records(self): return tape.date(tape.decode(self.tape_bytes).records)
    def states(self): return [(r.uptime, r.fields["state"], r.fields["reason"]) for r in self.records if r.type == "STATUS"]


def metrics(records):
    from datetime import timezone
    out = {}
    for name, ts, v in tape_metrics.metrics(records, timezone.utc): out.setdefault(name, []).append((ts / 1000 - UTC0, v))
    return out
