"""The ring with the real main (fw/ring.c ...) in the emulator, and a phone that speaks PROTOCOL.md through proto.py.
Used by test_main.py.  What ringemu.py does not have yet, and should: marked "for ringemu.py"."""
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
    dead = ()                                   # I2C addresses that do not answer            (for ringemu.py)
    nack = None                                 # (address, register): the next transfer to it is refused, once        (for ringemu.py)
    drop = 0                                    # notifications the phone loses from now on   (for ringemu.py)

    def __init__(self, flash):
        super().__init__(flash, build.OUT / "rescue.bin")
        self.aon.update(ASKED)
        self.cut = []                           # transfers the firmware cut off by turning the controller off too early
        self.lost, self.att_errors, self.arrived, self.link_wishes, self.tag = [], [], [], [], 0      # arrived: (when, first byte)

    def i2c(self, name, off, w, value):
        """Beside chips that do not answer: the last byte of a transfer and its stop condition stay on the wire for three looks at the
        status after the queue is empty, and a controller turned off meanwhile drops them (for ringemu.py)."""
        st = self.busstate(name)
        def sent():
            held, st["wire"], st["held"] = st.get("held"), 0, None
            if held is not None: super(Ring, self).i2c(name, 0x10, True, held)
        if w and off == 0x6C and not value & 1 and st.get("wire"):
            self.cut.append((self.now, st["tar"], bytes(st["tx"]).hex()))
            st["wire"], st["held"] = 0, None
            self.flush()
        if self.nack and w and off == 0x10 and not st["tx"] and not st["got"] and (st["tar"], value & 0xFF) == self.nack: st["refused"], self.nack = True, None
        if (st["tar"] in self.dead or st.get("refused")) and not (w and off == 0x04):          # nothing acknowledges: as ringemu's unknown address
            if w and off == 0x10: st["abort"] = 1; return 0
            if off == 0x80: return st.get("abort", 0)
            if off == 0x54: st["abort"], st["refused"] = 0, False; return 0
            if off == 0x78: return 0
        if w and off == 0x10:
            if st.get("wire"): sent()
            if value & 0x200:
                st["wire"] = 3
                if not value & 0x100: st["held"] = value; return 0
        v = super().i2c(name, off, w, value)
        if w and off == 0x10 and value & 0x100 and st["tar"] == 0x07 and st["ptr"] == 9 and st["devs"][0x07][1] & 8:
            st["rx"][-1] &= ~0x18               # MP2662's status with charging disabled: power there, not charging
        if not w and off == 0x70 and st.get("wire"):
            v |= 1
            st["wire"] -= 1
            if not st["wire"]: sent()
        return v

    def gpio(self, name, off, w, value):
        """The charger's line at rest is high in the level register too; ringemu shows it low for ever (for ringemu.py)."""
        v = super().gpio(name, off, w, value)
        return v if w or off != 0x50 else (self.r32(0x40001050) if v is None else v) | 1 << ringemu.CHARGER_PIN

    def phone_rx(self, acl):
        """The base class expects whole packets; at MTU 247 the stack may cut one in pieces (for ringemu.py)."""
        flags, n = struct.unpack_from("<HH", acl)
        if flags >> 12 & 3 == 1: self.part += acl[4:]
        else: self.part, self.part_head = acl[4:], acl[:2]
        if len(self.part) < 4 + struct.unpack_from("<H", self.part)[0]: return
        whole = self.part_head + struct.pack("<H", len(self.part)) + self.part
        if whole[6] == 5: self.link_wishes.append(struct.unpack_from("<4H", whole, 12)); return      # L2CAP: interval min and max, latency, timeout
        if whole[8] == 0x01: self.att_errors.append(whole[12])
        if self.drop and whole[8] == 0x1B:
            self.drop -= 1
            self.lost.append(whole[11:])
            return
        if whole[8] == 0x1B: self.arrived.append((self.now, whole[11]))
        super().phone_rx(whole)

    def go(self, ms, boot=False):
        super().go(ms, boot)
        self.trace[:] = [t for t in self.trace if t["kind"] in ("reset", "fault", "heap", "ble_conn")]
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
