"""What the rescue's tests need from the emulator that ringemu.py does not have (yet): a whole flash as the start state, the
uncached window the selector reads flash through, every flash operation recorded (for power cuts and for "what was written"),
and a jump in time.  Used by test_rescue.py only."""
import contextlib, ctypes, io, struct

from unicorn import UC_PROT_ALL, UC_PROT_READ

import ringemu

FLASH, SIZE, ALIAS = 0x800000, 0x80000, 0x1000000
PRISTINE = ringemu.FLASH_R09                    # the ring's dump


class Emu(ringemu.Emu):
    def __init__(self, flash, image, **k):
        """flash: 512 KB to start from, app slot included.  image: any R09 update file; only its wrapper is looked at."""
        self.whole, self.ops, self.hci_sent = flash, [], []
        super().__init__(quiet_mem=True, trace=True, image=image, kernel="real", stack="real", flash=PRISTINE, **k)
        self.mtu = 247

    def flash_load(self, app):
        super().flash_load(app)
        self.chip = (ctypes.c_ubyte * SIZE).from_buffer_copy(self.whole)      # one memory behind both windows, as in romboot.py
        self.uc.mem_unmap(FLASH, SIZE)
        self.uc.mem_map_ptr(FLASH, SIZE, UC_PROT_ALL, ctypes.addressof(self.chip))
        self.uc.mem_map_ptr(FLASH + ALIAS, SIZE, UC_PROT_READ, ctypes.addressof(self.chip))

    @property
    def flash(self): return bytes(self.uc.mem_read(FLASH, SIZE))

    # ---- every flash operation: ("erase", address, 0x1000) or ("write", address, data)
    def rom_flash_write_locked(self):
        self.ops.append(("write", self.arg(0) & ~ALIAS, bytes(self.uc.mem_read(self.arg(2), self.arg(1)))))
        return super().rom_flash_write_locked()

    def rom_flash_auto_write_locked(self):
        self.ops.append(("write", self.arg(0) & ~ALIAS, struct.pack("<I", self.arg(1))))
        return super().rom_flash_auto_write_locked()
    rom_flash_auto_write = rom_flash_auto_write_locked      # the selector's, before the OS

    def rom_flash_erase_locked(self):
        assert self.arg(0) == 2, "only sector erases"
        self.ops.append(("erase", self.arg(1) & ~ALIAS & ~0xFFF, 0x1000))
        return super().rom_flash_erase_locked()

    def rom_hci_if_write(self):
        p = bytes(self.uc.mem_read(self.arg(0), self.arg(1)))
        if p[0] == 1: self.hci_sent.append((self.now, struct.unpack_from("<H", p, 1)[0], p[4:]))
        return super().rom_hci_if_write()

    # ---- running
    def go(self, ms, boot=False):
        """Runs `ms` further (from the power-on with boot=True)."""
        with contextlib.redirect_stdout(io.StringIO()):
            if boot: self.boot()
            self.run(self.now + ms)
        return self

    def jump(self, ms):
        """`ms` pass at once: the kernel's ticks, the watchdogs and outside events move on; no task runs in between."""
        cyc = ms * (ringemu.CPU_HZ // 1000)
        self.cyc += cyc
        if self.st_next is not None: self.st_next += cyc
        self.w32(ringemu.TICK_COUNT, self.r32(ringemu.TICK_COUNT) + cyc // self.st_period())
        self.wdg_kick += ms
        self.now += ms
        for h in self.hw.values(): h["at"] += ms

    @property
    def advertised(self):
        """Name in the last advertising data the stack gave the controller, if advertising was switched on after the last reset."""
        since = max((e["t"] for e in self.trace if e["text"].startswith("CHIP RESET")), default=-1)
        sent = [(op, p) for t, op, p in self.hci_sent if t >= since]
        if (0x200A, b"\x01") not in sent: return None
        data = next(p for op, p in reversed(sent) if op == 0x2008)[1:]
        while data and data[0]:                     # length, type, value
            if data[1] == 9: return data[2:1 + data[0]].decode()
            data = data[1 + data[0]:]

    def update(self, image, ms=60_000):
        """The phone sends an update file; runs until the ring restarted with it or refused.  Returns the refusal's code, or None."""
        n, resets = len(self.notified_v2), self.resets
        self.ota_start(self.now + 100, image)
        end = self.now + ms
        while self.now < end and self.resets == resets:
            self.go(200)
            bad = [m[6] for m in self.notified_v2[n:] if m[6]]
            if bad: return bad[0]
        assert self.resets > resets, f"the update got stuck in state {self.ota}"


def power_cuts(flash, ops, seed=0):
    """The flash after a power cut in each operation: an erase with a random half of the bytes erased, a write that stopped
    in the middle, its last byte half programmed."""
    import random
    flash, rnd = bytearray(flash), random.Random(seed)
    for kind, addr, data in ops:
        a, torn = addr - FLASH, bytearray(flash)
        if kind == "erase":
            for i in rnd.sample(range(0x1000), 0x800): torn[a + i] = 0xFF
            flash[a:a + 0x1000] = b"\xff" * 0x1000
        else:
            n = rnd.randrange(len(data))
            for i in range(n): torn[a + i] &= data[i]
            torn[a + n] &= data[n] | rnd.randrange(256)
            for i, b in enumerate(data): flash[a + i] &= b
        yield (kind, addr), bytes(torn)
