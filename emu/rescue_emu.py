"""What the rescue's tests need from the emulator that ringemu.py does not have (yet): a whole flash as the start state, the
uncached window the selector reads flash through, every flash operation recorded (for power cuts and for "what was written"),
and a jump in time.  Used by test_rescue.py only."""
import contextlib, ctypes, io, re, struct

from unicorn import Uc, UC_ARCH_ARM, UC_MODE_THUMB, UC_HOOK_CODE, UC_PROT_ALL, UC_PROT_EXEC, UC_PROT_READ
from unicorn.arm_const import (UC_CPU_ARM_CORTEX_M0, UC_ARM_REG_LR, UC_ARM_REG_PC, UC_ARM_REG_R0, UC_ARM_REG_R1, UC_ARM_REG_SP)

import ringemu

FLASH, SIZE, ALIAS = 0x800000, 0x80000, 0x1000000
PRISTINE = ringemu.FLASH_R09                    # the ring's dump


class Emu(ringemu.Emu):
    def __init__(self, flash, image, **k):
        """flash: 512 KB to start from, app slot included.  image: any R09 update file; only its wrapper is looked at."""
        self.whole, self.ops, self.hci_sent = flash, [], []
        self.holder, self.scl, self.charger_writes = None, True, []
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
    rom_flash_auto_write = rom_flash_auto_write_locked      # the selector's, before the OS: recorded too

    def rom_flash_erase_locked(self):
        assert self.arg(0) == 2, "only sector erases"
        self.ops.append(("erase", self.arg(1) & ~ALIAS & ~0xFFF, 0x1000))
        return super().rom_flash_erase_locked()

    def rom_hci_if_write(self):
        p = bytes(self.uc.mem_read(self.arg(0), self.arg(1)))
        if p[0] == 1: self.hci_sent.append((self.now, struct.unpack_from("<H", p, 1)[0], p[4:]))
        return super().rom_hci_if_write()

    # ---- a charger that a reset cut off, clock by clock (ringemu's sda_low lets go after a number of pulses and stores nothing)
    def hold(self, chip):
        """chip: cut_write() or cut_read(), SDA low and SCL high now.  Each falling edge by hand asks it for SDA's next level; a start ends it."""
        self.holder, self.level = chip, next(chip)
        self.sda_low = int(not self.level)

    def cut_write(self, reg, stored_at=9):
        """In an acknowledge; the next byte goes to reg, stored at its acknowledge (clock 9) or its last bit (8), and the address counts up."""
        while True:
            for clock in range(10):
                if clock == stored_at: self.mp2662_write(self.i2c_regs(self.busstate("I2C0") | {"tar": ringemu.MP2662}), reg, 0xFF)
                if clock < 9: yield int(clock > 0)  # nobody drives SDA: FF
            reg += 1

    def cut_read(self, byte, bit):
        """At this bit of the byte (8: the acknowledge of the address before it).  Nobody acknowledges the byte: the chip is done."""
        for i in range(bit, -1, -1): yield byte >> i & 1
        while True: yield 1

    def aon_write(self, reg, v, mask=0xFFFF):
        super().aon_write(reg, v, mask)
        if reg != ringemu.PAD_REG[ringemu.I2C_PADS[0][0]]: return
        was, self.scl = self.scl, self.pad_high(self.aon[reg])
        if self.holder and was and not self.scl: self.level = next(self.holder)
        if self.holder: self.sda_low = int(not self.level)

    def i2c_ready(self, name, st):
        self.holder = None                          # a start condition: whatever the chip was in the middle of is over
        super().i2c_ready(name, st)

    def mp2662_write(self, regs, reg, b):
        self.charger_writes.append((reg, b))
        super().mp2662_write(regs, reg, b)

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


class Selector:
    """The compiled selector by itself, for thousands of start logs: one call is one reset, up to main's entry or the rescue's
    SystemInit.  Only the ROM's watchdog, AON and flash calls are stand-ins; the SHA-256 is the ROM's."""
    LOG = 0x849000

    def __init__(self, flash, symbols, main_entry):
        """flash: with rescue and main in place; symbols: of rescue.map."""
        self.uc = uc = Uc(UC_ARCH_ARM, UC_MODE_THUMB)
        uc.ctl_set_cpu_model(UC_CPU_ARM_CORTEX_M0)
        self.chip = (ctypes.c_ubyte * SIZE).from_buffer_copy(flash)
        for base, size in ((0, 0x100000), (0x200000, 0x40000), (0x40000000, 0x100000)): uc.mem_map(base, size)
        for base in (FLASH, FLASH + ALIAS): uc.mem_map_ptr(base, SIZE, UC_PROT_READ | UC_PROT_EXEC, ctypes.addressof(self.chip))
        uc.mem_write(0, ringemu.ROM_FILE.read_bytes())
        self.entry, self.why, self.cold, self.end = struct.unpack_from("<I", flash, 0x2601C)[0], symbols["rescue_why"], False, None
        rom = {n: int(a, 16) & ~1 for n, a in re.findall(r"(\w+)\s*=\s*(0x[0-9a-fA-F]+)", (ringemu.SDK / "rom_symbol_gcc.axf").read_text())}
        arg = lambda i: uc.reg_read((UC_ARM_REG_R0, UC_ARM_REG_R1)[i])
        def store():
            a = (arg(0) & ~ALIAS) - FLASH
            for i, b in enumerate(struct.pack("<I", arg(1))): self.chip[a + i] &= b
        def stop(why):
            self.end = why
            uc.emu_stop()
        calls = {**{rom[n]: lambda: None for n in ("WDG_ClockEnable", "WDG_Config", "WDG_Enable", "WDG_Restart")},
                 rom["btaon_fast_read_safe"]: lambda: 0 if self.cold else 1, rom["flash_auto_write"]: store,
                 symbols["SystemInit"] & ~1: lambda: None, main_entry & ~1: lambda: stop("main")}
        def standin(uc, _addr, _size, fn):
            uc.reg_write(UC_ARM_REG_R0, fn() or 0)
            if not self.end: uc.reg_write(UC_ARM_REG_PC, uc.reg_read(UC_ARM_REG_LR))
        for a, fn in calls.items(): uc.hook_add(UC_HOOK_CODE, standin, fn, begin=a, end=a)

    def __call__(self, log, cold):
        """log: bytes of the sector.  Returns "main", "stays" or "window"; the log afterwards is in self.log."""
        ctypes.memmove(ctypes.addressof(self.chip) + self.LOG - FLASH, log.ljust(0x1000, b"\xff"), 0x1000)
        self.cold, self.end, ret = cold, None, 0x23FFF0
        self.uc.mem_write(self.why, b"\0")
        self.uc.reg_write(UC_ARM_REG_SP, 0x23F000)
        self.uc.reg_write(UC_ARM_REG_LR, ret | 1)
        self.uc.emu_start(self.entry | 1, ret)
        self.log = bytes(self.chip[self.LOG - FLASH:self.LOG - FLASH + 0x1000])
        return self.end or {1: "stays", 2: "window"}[self.uc.mem_read(self.why, 1)[0]]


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
