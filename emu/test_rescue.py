"""Selector, rescue and start log (fw/, docs/newfw/RESCUE.md): NF5 section 7's gates 1..12, through the fake phone.

Run: python -m pytest -q -p no:faulthandler emu/test_rescue.py.  Needs the ROM and ring dumps, the SDK and a GCC (test_fw.py).
"""
import hashlib, random, re, struct, subprocess, sys

import pytest

import ringemu, romboot
import rescue_emu
from rescue_emu import power_cuts

sys.path.insert(0, str(ringemu.HERE.parent / "fw"))
import build, get_sdk, mkimg
from mkimg import WRAP, HDR, STOCK

SLOT, MAIN, LOG, FTL, STAGE, HISTORY, END = 0x826000, 0x830000, 0x849000, 0x84A000, 0x84E000, 0x872000, 0x880000
RESCUE_NAME, MAIN_NAME = "Circa rescue", "fw-demo"
OK, BAD_ORDER, REFUSED, BAD_CRC, FLASH_FAILED, BAD_HASH = range(6)
FINE, TASK_FAULT, IRQ_FAULT, HANG, ASSERT, SILENT, NO_HEAP = range(7)      # main_stub's switch
HEALTHY, ASKED, SERVED = 0xFFFF0000, 0xFF00FF00, 0x00FFFFFF
STARTED, SILENT_END, CARRIED, FREE = 0xFFFFFF00, 0x0FFFFF00, 0x00FF0000, 0xFFFFFFFF

pytestmark = [pytest.mark.skipif(not (ringemu.ROM_FILE and ringemu.ROM_FILE.exists()), reason="needs the ROM dump"),
              pytest.mark.skipif(not ringemu.FLASH_R09.exists(), reason="needs the ring's flash dump"),
              pytest.mark.skipif(not ringemu.PATCH_RAM.exists(), reason="needs the ring's RAM dump (ROM patch)"),
              pytest.mark.skipif(not STOCK.exists(), reason="needs Colmi's update file")]


@pytest.fixture(scope="module")
def fw():
    if not get_sdk.SDK.exists(): pytest.skip("needs the SDK: python fw/get_sdk.py")
    if not build.compiler(): pytest.skip("needs arm-none-eabi-gcc (docs/newfw/NF1-toolchain.md section 5)")
    build.build()
    files = {n: (build.OUT / f"{n}.bin").read_bytes() for n in ("rescue", "main_stub", "hello")}
    return type("Files", (), files | {"first": (build.OUT / "first_stub.bin").read_bytes()})       # first.bin has the real main: test_main.py


def stub(fw, trouble=FINE, size=0, version=b"RT09_NF_stub_1", entry=None):
    """The test main with its switch set, padded to `size` bytes; entry: Thumb code run instead of its SystemInit."""
    raw = bytearray(romboot.body(fw.main_stub))
    struct.pack_into("<I", raw, 0x40, trouble)
    if entry:
        struct.pack_into("<I", raw, 8, MAIN + len(raw))
        raw += entry
    return mkimg.make_main(raw + random.Random(1).randbytes(max(0, size - len(raw))), version)


def ring(fw, main=None, log=(), base=None):
    """The ring's flash with the rescue in place, main or nothing, and these words in the start log."""
    flash = bytearray(romboot.place(base or ringemu.FLASH_R09.read_bytes(), app=romboot.ready(romboot.body(fw.rescue))))
    for a, data in ((MAIN, romboot.body(main or b"")), (LOG, struct.pack(f"<{len(log)}I", *log))): flash[a - 0x800000:a - 0x800000 + len(data)] = data
    return bytes(flash)


def start(fw, flash, ms=2000, warm=False):
    e = rescue_emu.Emu(flash, build.OUT / "rescue.bin")
    if warm: e.aon[0x1C4] = 1                   # the watchdog latched something since the last power loss
    return e.go(ms, boot=True)


def words(e): return [w for w in struct.unpack("<1024I", e.flash[LOG - 0x800000:][:0x1000]) if w != 0xFFFFFFFF]
def at(flash, a, n): return flash[a - 0x800000:a - 0x800000 + n]
def has(flash, a, image): return at(flash, a, len(romboot.body(image))) == romboot.body(image)


def ask(e, data, uuid="c0de0001", ms=1500):
    """One write of the phone's, and the first notification after it."""
    n = len(e.notified)
    e.ble_write(data, uuid)
    e.go(ms)
    return e.notified[n] if len(e.notified) > n else None


def v1(*b): return bytes(b).ljust(15, b"\0") + bytes([sum(b) & 0xFF])
def lives(e): return e.advertised == RESCUE_NAME and ask(e, v1(3), "6e40fff0")[0] == 3
def takes_an_update(fw, e):
    """The rescue is there, connects, and installs a main that then runs."""
    assert lives(e)
    assert e.update(stub(fw, version=b"RT09_NF_again")) is None
    e.go(1500)
    return e.advertised == MAIN_NAME and ask(e, b"\x01new") == b"\x01\x00\x01new" and words(e) == [0xFFFFFF00]


# ---- gates 1, 2: the files
def test_gate1_rescue_is_the_same_in_both_files(fw):
    a, b = romboot.body(fw.rescue), romboot.body(fw.first)
    header = lambda i: i[:8] + i[12:0x174] + i[0x194:mkimg.RESCUE]        # but length and hash, which cover main too
    assert len(a) == mkimg.RESCUE and header(a) == header(b) and b[mkimg.RESCUE:] == romboot.body(fw.main_stub)
    assert struct.unpack_from("<I", a, 0x1C)[0] == SLOT + HDR             # the ROM's entry is the selector


@pytest.mark.skip(reason="gate 1's fixed SHA-256 starts with the first release: no rescue is frozen yet (RESCUE.md)")
def test_gate1_rescue_equals_the_frozen_one(): pass


def test_gate2_main_is_linked_and_hashed_right_and_needs_nothing_of_the_rescue(fw):
    img = romboot.body(fw.main_stub)
    magic, length, entry, board, version, digest = struct.unpack_from("<IIII16s32s", img)
    symbols = {m[2]: int(m[1], 16) for m in re.finditer(r"^ +0x0*([0-9a-f]+) +(\w+)$", (build.OUT / "main_stub.map").read_text(), re.M)}
    assert (magic, length, board) == (0x00804D43, len(img), 0x39305452) and entry == symbols["SystemInit"] and length <= mkimg.MAIN_MAX
    assert digest == hashlib.sha256(img[:0x20] + img[0x40:]).digest()
    flash = [a for a in symbols.values() if 0x800000 <= a < 0x880000]
    assert min(flash) >= MAIN and max(flash) <= MAIN + length
    assert not [w for w in struct.unpack_from(f"<{length // 4}I", img) if SLOT <= w < MAIN]
    # Its only kick is start_feed's.  The calls by address, since the disassembler has no names for the ROM.
    asm = subprocess.run([build.compiler().replace("gcc", "objdump"), "-d", build.OUT / "main_stub.elf"], capture_output=True, text=True, check=True).stdout
    kicks = [int(a, 16) for a in re.findall(rf"^ +(\w+):.*\bbl\s+{symbols['WDG_Restart'] & ~1:x}\b", asm, re.M)] if "WDG_Restart" in symbols else \
            [int(a, 16) for a in re.findall(r"^ +(\w+):.*\bbl\s+129ee\b", asm, re.M)]
    assert len(kicks) == 1 and 0 < kicks[0] - symbols["start_feed"] < 0x80


# ---- gate 3 (and 11): the rescue by itself
def scrambled(kind):
    """The dump with the parts that hold the wearer's data and saved settings blank or random."""
    flash, rnd = bytearray(ringemu.FLASH_R09.read_bytes()), random.Random(3)
    for a, b in ((LOG - 0x1000, LOG), (FTL, STAGE), (STAGE, HISTORY), (HISTORY, END)):
        flash[a - 0x800000:b - 0x800000] = b"\xff" * (b - a) if kind == "blank" else rnd.randbytes(b - a)
    return bytes(flash)


@pytest.mark.parametrize("kind", ["the dump", "blank", "random"])
def test_gate3_and_11_rescue_alone_boots_and_answers(fw, kind):
    base = None if kind == "the dump" else scrambled(kind)
    e = start(fw, ring(fw, base=base))
    assert e.advertised == RESCUE_NAME
    assert ask(e, v1(3), "6e40fff0") == v1(3, 41, 0)                      # the emulator's 3771 mV, no charger
    assert len(e.services) <= 7 and [s["uuid"][:8] for s in e.services] == ["1801", "1800", "6e40fff0", "de5bf728", "180a"]
    for u in (0x2A26, 0x2A27): e.att_req(struct.pack("<BHHH", 8, 1, 0xFFFF, u))
    e.go(500)
    assert e.att_read == [b"RT09_NF_rescue_1", b"RT09_V3.1"]
    e.ble_disconnect()
    assert lives(e.go(5000)) and e.resets == 0
    assert takes_an_update(fw, e)


def test_gate3_rescue_runs_an_hour_and_starts_over_when_nobody_wrote(fw):
    e = start(fw, ring(fw), warm=True).go(3_590_000)          # cold, it would restart once, after the window
    assert e.resets == 0 and e.advertised == RESCUE_NAME and not [t for t in e.trace if t["kind"] in ("fault", "heap")]
    e.go(15_000)
    assert e.resets == 1 and e.advertised == RESCUE_NAME and words(e) == []         # and is back, "stays" as before
    assert lives(e)
    e.jump(3_500_000)
    e.go(1000)
    assert e.resets == 1 and takes_an_update(fw, e)


def test_a_silent_stack_is_reset_after_an_hour_and_the_rescue_stays(fw):
    e = start(fw, ring(fw, stub(fw), [ASKED]), 0)
    answer, e.hci_command = e.hci_command, lambda op, p: None             # the controller never answers
    e.go(5000)
    assert e.advertised is None
    e.jump(3_590_000)
    e.go(1000)
    assert e.resets == 0
    e.hci_command = answer
    e.go(10_000)
    assert e.resets == 1 and words(e) == [ASKED] and takes_an_update(fw, e)


def test_advertising_that_does_not_start_is_tried_again(fw):
    """le_adv_start() says no (no memory, busy): no state changes, so no event of the stack's would bring the next try."""
    e, failed = rescue_emu.Emu(ring(fw), build.OUT / "rescue.bin"), []
    def refuse(uc, *_):
        if len(failed) < 5:
            failed.append(e.now)
            uc.reg_write(ringemu.UC_ARM_REG_R0, 8)                        # GAP_CAUSE_NO_RESOURCE
            uc.reg_write(ringemu.UC_ARM_REG_PC, uc.reg_read(ringemu.UC_ARM_REG_LR))
    at_start = rescue_symbols()["le_adv_start"] & ~1
    e.uc.hook_add(ringemu.UC_HOOK_CODE, refuse, begin=at_start, end=at_start)
    e.go(30_000, boot=True)
    assert len(failed) == 5 and e.resets == 0 and takes_an_update(fw, e)


def test_a_phone_that_writes_nothing_is_dropped(fw):
    e = start(fw, ring(fw), warm=True)
    e.link_up()
    e.go(170_000)
    assert e.hci["conn"]
    e.go(15_000)
    assert not e.hci["conn"] and e.resets == 0
    assert lives(e)                                                       # another one gets in
    for _ in range(3):                                                    # and one that writes now and then stays
        e.go(150_000)
        assert e.hci["conn"] and lives(e)
    e.go(185_000)
    assert not e.hci["conn"] and takes_an_update(fw, e)


def test_rescue_sets_the_charger_up_first(fw):
    e = start(fw, ring(fw), 200)
    regs = e.bus["I2C0"]["devs"][7]
    assert {r: regs[r] for r in range(8)} == {0: 0x9F, 1: 0xA4, 2: 0x01, 3: 0x90, 4: 0xAE, 5: 0x1A, 6: 0x40, 7: 0xB6}
    assert next(t["t"] for t in e.trace if "I2C0 dev 0x07" in t["text"]) <= e.hci_sent[0][0]
    regs[1] = 0x0C                                                        # and again when something changed it
    e.go(12_000)
    assert regs[1] == 0xA4
    e.charging = True
    e.go(10_000)                                                          # looked at every 10 s
    buses = lambda: sum(t["kind"] in ("bus", "adc") for t in e.trace)
    n = buses()
    assert ask(e, v1(3), "6e40fff0", ms=1000) == v1(3, 41, 1) and buses() == n      # the answer's own task leaves the bus alone


def test_rescue_frees_a_bus_that_a_reset_left_held(fw):
    """A reset in the middle of a read: the chip holds SDA until it is clocked on."""
    e = rescue_emu.Emu(ring(fw), build.OUT / "rescue.bin")
    e.sda_low = 9                                                         # seven clocks a try: free at the second, set up at the third
    e.go(13_000, boot=True)
    regs = e.bus["I2C0"]["devs"][7]
    assert not e.sda_low and (regs[1], regs[2]) == (0xA4, 1) and e.i2c_polls < 1000      # of charger.c's 5000
    e.sda_low = 9                                                         # and later: at the second look
    e.charging = True
    e.go(21_000)
    assert ask(e, v1(3), "6e40fff0", ms=1000) == v1(3, 41, 1)


CUT = {"write": lambda e: e.cut_write(6), "write, stored at the eighth bit": lambda e: e.cut_write(6, 8),
       "read, address": lambda e: e.cut_read(0, 8), "read, first bit": lambda e: e.cut_read(0, 7),
       "read, middle": lambda e: e.cut_read(0, 4), "read, last bit": lambda e: e.cut_read(0, 0), "read, ones": lambda e: e.cut_read(0b01000010, 5)}

@pytest.mark.parametrize("cut", CUT)
def test_rescue_frees_a_charger_that_was_cut_off_and_writes_nothing_by_accident(fw, cut):
    """Clock by clock, at the start and again at a later look.  Eight clocks a try would shift a whole FF into a cut-off write, nine acknowledge it."""
    want = {0: 0x9F, 1: 0xA4, 2: 0x01, 3: 0x90, 4: 0xAE, 5: 0x1A, 6: 0x40, 7: 0xB6}
    e = rescue_emu.Emu(ring(fw), build.OUT / "rescue.bin")
    e.hold(CUT[cut](e))
    e.go(13_000, boot=True)
    regs = e.bus["I2C0"]["devs"][7]
    assert not e.holder and not e.sda_low and {r: regs[r] for r in want} == want
    regs[1] = 0x0C
    e.hold(CUT[cut](e))
    e.go(31_000)
    assert not e.holder and not e.sda_low and {r: regs[r] for r in want} == want
    assert set(e.charger_writes) <= set(want.items()), e.charger_writes


def test_rescue_lives_with_a_dead_charger_bus(fw, monkeypatch):
    real = rescue_emu.Emu.i2c
    monkeypatch.setattr(rescue_emu.Emu, "i2c", lambda self, name, off, w, v: 0 if name == "I2C0" and not w else real(self, name, off, w, v))
    e = start(fw, ring(fw)).go(30_000)
    assert e.resets == 0 and takes_an_update(fw, e)


def test_rescue_lives_with_a_charger_bus_that_reads_all_ones(fw, monkeypatch):
    """The receive queue never looks empty: a loop without a limit would keep every start from advertising."""
    real = rescue_emu.Emu.i2c
    monkeypatch.setattr(rescue_emu.Emu, "i2c", lambda self, name, off, w, v: 0xFFFFFFFF if name == "I2C0" and not w else real(self, name, off, w, v))
    e = start(fw, ring(fw)).go(30_000)
    assert e.resets == 0 and takes_an_update(fw, e)


def test_charging_is_never_enabled_before_the_current_limit_is_there(fw, monkeypatch):
    real, bad = rescue_emu.Emu.mp2662_write, []
    def write(self, regs, reg, b):
        if reg != 2 or self.now > 15_000: real(self, regs, reg, b)        # the limit's write gets lost for 15 s
        if not regs[1] & 8 and regs[2] != 1: bad.append((self.now, reg))
    monkeypatch.setattr(rescue_emu.Emu, "mp2662_write", write)
    e = start(fw, ring(fw), 14_000)
    regs = e.bus["I2C0"]["devs"][7]
    assert regs[5] == 0x1A and regs[1] == ringemu.MP2662_REGS[1] and not bad
    e.go(16_000)
    assert (regs[1], regs[2]) == (0xA4, 1) and not bad


# ---- gates 4, 5: the ways in and out
def test_gate4_and_5_stock_to_ours_to_stock_and_back(fw):
    dump, stock = ringemu.FLASH_R09.read_bytes(), STOCK.read_bytes()
    e = rescue_emu.Emu(romboot.place(dump, app=romboot.ready(romboot.body(stock))), STOCK).go(3000, boot=True)
    calibration = ftl(e)
    assert e.update(fw.first) is None                                     # Colmi's own updater
    ours = len(e.ops)
    e.go(2000)
    assert e.advertised == RESCUE_NAME or e.advertised == MAIN_NAME
    if e.advertised == RESCUE_NAME: e.go(62_000)                          # a cold start: the window first
    assert e.advertised == MAIN_NAME and ask(e, b"\x01hi") == b"\x01\x00\x01hi" and ask(e, b"\x03") == b"\x03"
    ask(e, b"\x04")
    assert lives(e)
    assert e.update(fw.rescue) is None                                    # itself
    e.go(2000)
    assert e.advertised == MAIN_NAME                                      # the log was emptied, main was not touched
    ask(e, b"\x04")
    assert lives(e) and e.update(fw.main_stub) is None
    e.go(2000)
    assert e.advertised == MAIN_NAME
    ask(e, b"\x04")
    assert lives(e) and e.update(stock) is None                           # the way back
    mine = e.ops[ours:]
    e.go(3000)
    assert has(e.flash, SLOT, romboot.ready(romboot.body(stock))) and ask(e, v1(3), "6e40fff0")[0] == 3
    assert not (e.advertised or "").startswith("Circa")
    # gate 5: every flash operation from the first boot of ours to the reset into stock
    allowed = ((MAIN, MAIN + mkimg.MAIN_MAX), (LOG, LOG + 0x1000), (FTL, STAGE), (STAGE, STAGE + mkimg.SLOT))
    for kind, a, data in mine:
        n = data if kind == "erase" else len(data)
        assert any(lo <= a and a + n <= hi for lo, hi in allowed), f"{kind} {a:#x} {n:#x}"
    assert at(e.flash, 0x800000, 0x26000) == at(dump, 0x800000, 0x26000) and ftl(e) == calibration
    assert e.update(fw.first) is None                                     # and in again
    e.go(2000)
    assert e.advertised in (MAIN_NAME, RESCUE_NAME) and e.resets == 8


def ftl(e):
    """The factory calibration, FTL 0..0xE4, through the ROM's own ftl_load."""
    buf = e.alloc(0xE4)
    assert e.quiet_call(e.sym("ftl_load"), buf, 0, 0xE4) == 0
    return bytes(e.uc.mem_read(buf, 0xE4))


# ---- gate 6: a main that goes wrong
CPSID, SPIN, UDF, BX_LR = b"\x72\xb6", b"\xfe\xe7", b"\x00\xde", b"\x70\x47"
BAD_ENTRY = {"fault at entry": UDF + SPIN, "loop at entry, interrupts off": CPSID + b"\x00\xbf" * 400 + struct.pack("<H", 0xE000 | -402 & 0x7FF), "entry returns at once": BX_LR + SPIN}
BAD_LATER = {"fault in the task": TASK_FAULT, "fault in an interrupt": IRQ_FAULT, "loop, interrupts off": HANG, "assert": ASSERT}


@pytest.mark.parametrize("what", [*BAD_ENTRY, *BAD_LATER])
def test_gate6_three_unhealthy_starts_end_in_the_rescue(fw, what):
    main = stub(fw, entry=BAD_ENTRY[what]) if what in BAD_ENTRY else stub(fw, BAD_LATER[what])
    e = start(fw, ring(fw, main), warm=True).go(40_000)
    assert e.resets == 3 and words(e) == [0xFFFFFF00] * 3 and len([t for t in e.trace if "WATCHDOG" in t["text"]]) == 3
    assert takes_an_update(fw, e)


@pytest.mark.parametrize("trouble", [SILENT, NO_HEAP])
def test_gate6_a_main_no_phone_can_reach_ends_in_the_rescue(fw, trouble):
    e = start(fw, ring(fw, stub(fw, trouble)), warm=True).go(905_000)     # 15 min, run for real
    if trouble == SILENT: assert e.resets == 1 and words(e) == [0x0FFFFF00]
    assert takes_an_update(fw, e)


def test_healthy_starts_do_not_count(fw):
    log = [0xFFFFFF00, 0xFFFFFF00, HEALTHY, 0xFFFFFF00, 0xFFFFFF00]
    assert start(fw, ring(fw, stub(fw), log), warm=True).advertised == MAIN_NAME
    assert start(fw, ring(fw, stub(fw), log + [0xFFFFFF00]), warm=True).advertised == RESCUE_NAME


def rescue_symbols(): return {m[2]: int(m[1], 16) for m in re.finditer(r"^ +0x0*([0-9a-f]+) +(\w+)$", (build.OUT / "rescue.map").read_text(), re.M)}


@pytest.fixture(scope="module")
def selector(fw):
    raw = struct.pack("<4I", 0x00804D43, 0, MAIN + 0x41, 0x39305452).ljust(0x40, b"\0") + BX_LR * 2         # the smallest main
    return rescue_emu.Selector(ring(fw, mkimg.make_main(raw, b"RT09_NF_small")), rescue_symbols(), MAIN + 0x41)


def decision(log, cold):
    """RESCUE.md section 3's table, written from the text and not from selector.c; main itself is whole."""
    log = list(log)
    while log and log[-1] == FREE: log.pop()
    byte = lambda w, i: w >> 8 * i & 0xFF
    if any(w == FREE or byte(w, 2) != 0xFF != byte(w, 3) for w in log): return "window"
    if log and byte(log[-1], 2) != 0xFF: return "stays"
    if len(log) == 1024: return "window"
    healthy = max((i for i, w in enumerate(log) if w & 0xFFFFFF == 0xFF0000), default=None)
    after = log[healthy + 1:] if healthy is not None else log
    bad = [i for i, w in enumerate(after) if byte(w, 0) != 0xFF == byte(w, 3)]
    if healthy is not None: bad = [i for i in bad if i + 1 == len(after) or byte(after[i + 1], 0) != 0xFF]
    if len(bad) >= 3: return "stays"
    if log and byte(log[-1], 3) != 0xFF: return "window" if byte(log[-1], 3) else "main"
    return "window" if cold else "main"


def sector(log): return struct.pack(f"<{len(log)}I", *log)


@pytest.mark.parametrize("log, warm, cold", [
    ([], "main", "window"), ([STARTED] * 2, "main", "window"), ([STARTED] * 3, "stays", "stays"),
    ([STARTED, SERVED] * 3, "stays", "stays"),                                            # not confirmed: a power loss counts as well
    ([HEALTHY] + [STARTED, SERVED] * 9 + [STARTED], "main", "window"),                      # confirmed: it does not
    ([HEALTHY] + [STARTED] * 3, "stays", "stays"), ([HEALTHY] + [STARTED, STARTED, STARTED, SERVED, STARTED], "stays", "stays"),    # crashes do
    ([CARRIED] + [STARTED, SERVED] * 9, "main", "main"), ([CARRIED] + [STARTED] * 3, "stays", "stays"),
    ([SILENT_END, SERVED] * 9, "main", "main"), ([HEALTHY] + [SILENT_END, SERVED] * 9 + [SILENT_END], "window", "window"),
    ([ASKED], "stays", "stays"), ([0xFF000000], "stays", "stays"), ([HEALTHY] * 1023 + [ASKED], "stays", "stays"),
    ([HEALTHY] * 1024, "window", "window"), ([0] * 1024, "window", "window"), ([0], "window", "window"), ([STARTED, FREE, STARTED], "window", "window")])
def test_the_selectors_table(selector, log, warm, cold):
    assert (selector(sector(log), False), selector(sector(log), True)) == (decision(log, False), decision(log, True)) == (warm, cold)


def test_the_selectors_decision_over_every_torn_mark(selector):
    """Every bit-subset of every mark as the last word, after 0..3 earlier starts of each kind, warm and cold; then full, zeroed,
    half-erased and random logs.  The compiled selector against the model, and what NF5 promises against the model."""
    low, seen = lambda n, base: [base & ~(0xFF << n) | b << n for b in range(256)], set()
    torn = {"start": low(0, STARTED), "healthy": low(8, HEALTHY), "ask": low(16, ASKED) + low(16, 0xFF000000), "served": low(24, SERVED),
            "silent": [w & 0x0FFFFFFF | b << 28 for w in (STARTED, HEALTHY) for b in range(16)]}
    before = [p + k * n for p in ([], [HEALTHY], [CARRIED]) for k in ([STARTED], [STARTED, SERVED], [SILENT_END, SERVED], [STARTED, 0x3FFFFFFF]) for n in range(4)]
    before = [list(b) for b in dict.fromkeys(map(tuple, before))]
    for b in before:
        for kind, last in torn.items():
            for w in last:
                for cold in (False, True):
                    want = decision(b + [w], cold)
                    assert selector(sector(b + [w]), cold) == want, (list(map(hex, b)), hex(w), cold)
                    seen.add((kind, want))
                    crashes = sum(x & 0xFF != 0xFF and y & 0xFF != 0xFF for x, y in zip(b, b[1:] + [w]) if x == STARTED)
                    if kind != "ask" and b[:1] in ([HEALTHY], [CARRIED]) and crashes < 2: assert want != "stays"     # nobody is locked out without crashes
                    if kind == "ask" and w >> 16 & 0xFF != 0xFF: assert want == "stays"
                    if len(b) >= 3 and b[-3:] == [STARTED] * 3 and kind == "start": assert want == "stays"
                    if cold and kind != "served": assert want != "main" or w == FREE and b[-1:] in ([SERVED], [CARRIED])
                    if want == "main": assert struct.unpack_from("<I", selector.log, 4 * len(b) + (4 if w != FREE else 0))[0] == STARTED
    assert {k for k, _ in seen} == set(torn) and {("start", "stays"), ("start", "main"), ("start", "window"), ("ask", "stays")} <= seen
    rnd = random.Random(11)
    for w in (CARRIED | rnd.getrandbits(24) & 0xFFFF | rnd.getrandbits(8) << 24 for _ in range(2000)):
        assert selector(sector([w]), False) == decision([w], False) != "stays", hex(w)
    for kind in range(4):
        for _ in range(200):
            full = [rnd.choice((HEALTHY, STARTED, SERVED, SILENT_END)) for _ in range(rnd.choice((1024, 1023, 700)))]
            raw = {0: sector(full), 1: bytes(0x1000), 2: rnd.randbytes(0x1000),
                   3: bytes(0xFF if rnd.random() < 0.5 else b for b in sector(full))}[kind]
            log, cold = struct.unpack(f"<{len(raw) // 4}I", raw), rnd.random() < 0.5
            assert selector(raw, cold) == decision(log, cold), (kind, len(full))
            if kind: assert decision(log, cold) == "window"               # a spoilt log is never the end


@pytest.mark.parametrize("confirmed", [False, True])
def test_a_silent_main_gets_its_window_every_time(fw, confirmed):
    """Also after the third time limit, which used to end in "stays"."""
    first, limit = [HEALTHY] * confirmed, 72 * 3_600_000 if confirmed else 900_000
    e = start(fw, ring(fw, stub(fw), first), warm=True)
    for n in range(1, 5):
        assert e.advertised == MAIN_NAME
        e.jump(limit - 10_000)
        e.go(20_000)
        assert e.advertised == RESCUE_NAME and words(e) == first + [SILENT_END, SERVED] * (n - 1) + [SILENT_END]
        e.go(62_000)
    assert e.advertised == MAIN_NAME


def test_power_losses_before_a_phone_comes_do_not_lock_out_a_confirmed_main(fw):
    for log, name in (([HEALTHY], MAIN_NAME), ([], RESCUE_NAME)):
        flash = ring(fw, stub(fw), log)
        for _ in range(4):
            e = start(fw, flash)
            assert e.advertised == RESCUE_NAME
            flash = e.go(62_000).flash                                    # the window, main, and the power goes again
        assert e.advertised == name                                       # a new build that no phone has confirmed ends in the rescue


# ---- the ways into the rescue
def test_every_cold_start_opens_the_window_for_60_s(fw):
    e = start(fw, ring(fw, stub(fw), [HEALTHY]))
    assert lives(e.go(50_000))                                            # and a write keeps it open
    e.go(55_000)
    assert e.advertised == RESCUE_NAME and e.resets == 0
    e.go(8_000)
    assert e.advertised == MAIN_NAME and words(e) == [HEALTHY, SERVED, 0xFFFFFF00] and e.resets == 1
    e = start(fw, e.flash)                                                # power lost again
    assert lives(e) and takes_an_update(fw, e)                            # an update inside the window


def test_main_asks_for_the_rescue(fw):
    e = start(fw, ring(fw, stub(fw)), warm=True)
    assert ask(e, b"\x03") == b"\x03" and words(e) == [HEALTHY]
    ask(e, b"\x04")
    assert words(e) == [0xFF000000] and lives(e)
    e.go(300_000)
    assert e.advertised == RESCUE_NAME and lives(start(fw, e.flash)) and takes_an_update(fw, e)       # stays, also over a power loss


@pytest.mark.parametrize("log, hours", [([], 0.25), ([HEALTHY], 72)])
def test_no_phone_for_too_long_opens_the_window(fw, log, hours):
    ms = int(hours * 3_600_000)
    e = start(fw, ring(fw, stub(fw), log), warm=True)
    e.jump(ms - 60_000)
    assert ask(e, b"\x05") == b"\x05"                                     # "phone answered": the time starts over
    e.jump(ms - 60_000)
    e.go(30_000)
    assert e.advertised == MAIN_NAME and e.resets == 0
    e.go(35_000)
    assert e.advertised == RESCUE_NAME and words(e)[-1] == 0x0FFFFF00 and lives(e)
    e.go(62_000)
    assert e.advertised == MAIN_NAME and words(e)[-2:] == [SERVED, 0xFFFFFF00]


@pytest.mark.parametrize("what", ["missing", "bad hash", "torn header", "entry outside"])
def test_a_main_that_is_not_whole_is_never_started(fw, what):
    main = bytearray(stub(fw))
    if what == "bad hash": main[-1] ^= 1
    if what == "torn header": main[WRAP + 4:WRAP + 8] = b"\xff" * 4
    if what == "entry outside":
        struct.pack_into("<I", main, WRAP + 8, 0x826401)
        main[WRAP + 0x20:WRAP + 0x40] = hashlib.sha256(main[WRAP:WRAP + 0x20] + main[WRAP + 0x40:]).digest()
    e = start(fw, ring(fw, None if what == "missing" else bytes(main)), warm=True)
    assert words(e) == [] and lives(e.go(90_000)) and e.resets == 0 and takes_an_update(fw, e)


def test_a_full_log_is_emptied_and_the_build_stays_confirmed(fw):
    e = start(fw, ring(fw, stub(fw), [HEALTHY] * 1024), warm=True)
    assert e.advertised == RESCUE_NAME
    e.go(62_000)
    assert e.advertised == MAIN_NAME and words(e) == [0x00FF0000, 0xFFFFFF00]
    e.jump(20 * 60_000)                                                   # past the 15 min of an unconfirmed build
    e.go(5000)
    assert e.resets == 1


# ---- gate 7: power cuts
def test_gate7_power_cut_in_every_flash_write_of_a_main_update(fw):
    old, new = stub(fw), stub(fw, size=0x5000, version=b"RT09_NF_new")
    before = ring(fw, old, [HEALTHY])
    e = start(fw, before)
    skip = len(e.ops)
    assert not skip and e.update(new) is None
    seen = set()
    for i, ((kind, a), flash) in enumerate(power_cuts(before, e.ops)):
        seen.add((kind, a & ~0xFFF))
        r = start(fw, flash)
        assert lives(r), f"{kind} {a:#x}"
        if i % 4 == 0: assert takes_an_update(fw, r), f"{kind} {a:#x}"
        else:       # the window closes: the old main or the new one as a whole, or the rescue stays
            r.go(62_000)
            whole = has(flash, MAIN, old) or has(flash, MAIN, new)
            assert r.advertised == (MAIN_NAME if whole else RESCUE_NAME), f"{kind} {a:#x}"
            if STAGE <= a: assert has(r.flash, MAIN, old)                 # until the whole file is there and good, nothing changed
    assert {a for k, a in seen if k == "erase"} >= {LOG, *range(MAIN, MAIN + 0x5000, 0x1000), *range(STAGE, STAGE + 0x5000, 0x1000)}


def test_gate7_and_11_power_cut_in_every_flash_write_with_main_erased(fw):
    before = ring(fw)
    e = start(fw, before)
    assert e.update(fw.main_stub) is None
    for (kind, a), flash in power_cuts(before, e.ops, seed=1): assert takes_an_update(fw, start(fw, flash)), f"{kind} {a:#x}"


@pytest.mark.parametrize("which", ["rescue", "stock"])
def test_gate7_and_10_power_cuts_while_the_rom_installs_a_slot_image(fw, which):
    """The ROM's own code copies the image the rescue left ready, and the power fails again and again on the way."""
    image, before = {"rescue": fw.rescue, "stock": STOCK.read_bytes()}[which], ring(fw, stub(fw), [HEALTHY])
    e = start(fw, before)
    staged = {}
    e.rom_boot_copy = lambda: staged.setdefault("flash", e.flash) and None     # stop short of the emulator's own copy
    assert e.update(image) is None
    flash, want = staged["flash"], romboot.ready(romboot.body(image))
    assert has(flash, STAGE, want)                                        # ready, and otherwise what the phone sent
    whole = romboot.boot(flash)
    assert whole.copied == [romboot.APP_ID] and has(whole.flash, SLOT, want)
    steps = whole.steps
    for cuts in [(n,) for n in range(1, steps, max(1, steps // 25))] + [(5, 9, steps // 2, steps - 1)]:
        b = romboot.boot(flash, cuts)
        assert b.cuts == len(cuts) and b.entry and has(b.flash, SLOT, want), cuts
    # one single store marks the image ready: cut before or in it, the old one is still there
    kind, a, data = next(o for o in reversed(e.ops) if o[1] == STAGE)
    assert kind == "write" and data == struct.pack("<I", struct.unpack("<I", want[:4])[0])


def test_gate7_power_cut_in_every_start_log_write(fw):
    """Marks torn in the middle, many ways: the rescue stays if the request was begun, otherwise main runs after the window; an
    update goes through."""
    main, rnd = stub(fw), random.Random(7)
    for before, mark in (([HEALTHY], 0xFFFFFF00), ([0xFFFFFF00], HEALTHY), ([HEALTHY], ASKED), ([HEALTHY], SERVED), ([HEALTHY], 0x0FFFFFFF),
                         ([HEALTHY] * 5, 0xFFFFFF00)):
        new = mark in (0xFFFFFF00, SERVED)
        old = 0xFFFFFFFF if new else before[-1]
        for _ in range(4):
            torn = old & (mark | rnd.randrange(1 << 32))
            log = before + [torn] if new else before[:-1] + [torn]
            e = start(fw, ring(fw, main, log))
            if e.advertised == RESCUE_NAME: assert lives(e)
            e.go(62_000)
            assert e.advertised == (RESCUE_NAME if mark == ASKED and torn >> 16 & 0xFF != 0xFF else MAIN_NAME), f"{torn:#x}"
            if e.advertised == MAIN_NAME: ask(e, b"\x04")
            assert takes_an_update(fw, e), f"{torn:#x}"
    e = start(fw, ring(fw, main, [HEALTHY] * 1024), warm=True).go(62_000)        # emptying a full log
    spoilt = [flash for _, flash in power_cuts(ring(fw, main, [HEALTHY] * 1024), e.ops)] + [ring(fw, main, [0] * 1024)]
    for flash in spoilt:                                                  # a main that is good is not lost: the window, then main
        e = start(fw, flash)
        assert lives(e)
        e.go(62_000)
        assert e.advertised == MAIN_NAME and words(e)[-1] == STARTED and len(words(e)) <= 4
        assert takes_an_update(fw, start(fw, flash))


def rom_verdicts(monkeypatch):
    """Where the ROM (0x4C8C) stores the codes for images it refuses, from now on."""
    seen, real = [], romboot.Uc
    def uc(*a):
        u = real(*a)
        set_model = u.ctl_set_cpu_model                 # no hook may come before it
        def then_hook(model):
            set_model(model)
            u.hook_add(romboot.UC_HOOK_CODE, lambda u, *_: seen.append(u.reg_read(romboot.UC_ARM_REG_R0) + 0x10), begin=0x4C8C, end=0x4C8C)
        u.ctl_set_cpu_model = then_hook
        return u
    monkeypatch.setattr(romboot, "Uc", uc)
    return seen


@pytest.mark.parametrize("second", ["main", "rescue"])
def test_power_cuts_in_a_second_update_over_an_installed_one(fw, second, monkeypatch):
    """The staging area still holds the image the ROM installed before, whole but for "obsolete": a cut in its erase that gives
    the flag back must not make the ROM copy the rest over the rescue."""
    whole = romboot.boot(romboot.place(ring(fw, stub(fw), [HEALTHY]), staged=romboot.ready(romboot.body(fw.rescue)))).flash
    head, body = STAGE - 0x800000, STAGE - 0x800000 + 0x900
    assert at(whole, STAGE, 6) == b"\x0c\x00\x01\x08\x93\x27"             # ready, obsolete, 0x2793
    def flag_back(flash):                                                 # the reviewer's cut: bit 8 erased, code damaged, the rest as it was
        flash = bytearray(flash)
        flash[head + 3] |= 1
        flash[body:body + 64] = b"\xff" * 64
        return bytes(flash)
    assert romboot.boot(flag_back(whole)).copied == [romboot.APP_ID]      # what the zeros prevent
    e = start(fw, whole)
    image, staged = {"main": stub(fw, version=b"RT09_NF_new"), "rescue": fw.rescue}[second], {}
    e.rom_boot_copy = lambda: staged.setdefault("ops", list(e.ops)) and None
    assert e.update(image) is None
    ops, seen = staged["ops"], rom_verdicts(monkeypatch)
    first = ops.index(("erase", STAGE, 0x1000))
    assert [(k, a - STAGE, d) for k, a, d in ops[:first]] == [("write", a, bytes(4)) for a in (0x0C, 0x10, 0x14, 0x18, 4)]
    romboot.boot(whole)
    usual = seen.copy()                                                   # for the empty places of the image table, at every start
    void = bytearray(whole)
    for _, a, d in ops[:first]: void[a - 0x800000:a - 0x800000 + 4] = d
    for flash, why in ((bytes(void), "obsolete"), (flag_back(void), "chip UUID")):
        seen.clear()
        b = romboot.boot(flash)
        assert (b.copied, b.staged, b.entry) == ([], why, SLOT + HDR) and b.ops == [] and seen == usual      # id 0: no code is stored either
    for seed in range(4 if second == "main" else 1):
        for i, ((kind, a), flash) in enumerate(power_cuts(whole, ops, seed)):
            for f in (flash, flag_back(flash)) if i <= first else (flash,):
                b = romboot.boot(f)
                assert b.entry == SLOT + HDR and has(b.flash, SLOT, romboot.ready(romboot.body(fw.rescue))), f"{kind} {a:#x}"
                assert b.copied == [] or has(f, STAGE, romboot.ready(romboot.body(fw.rescue))) and i > first, f"{kind} {a:#x}"
    for i, ((kind, a), flash) in enumerate(power_cuts(whole, ops, 9)):
        if i <= first + 1: assert takes_an_update(fw, start(fw, flash))


# ---- gate 8 (and 11): what is refused, and what is left after
def slot_image(fw, more=0, **fields):
    """The rescue's file with header fields changed (and `more` bytes added) and everything hashed again, as an attacker or a mistake would."""
    img = bytearray(romboot.body(fw.rescue)) + bytes(more)
    struct.pack_into("<I", img, 8, len(img) - HDR)
    for (off, fmt), v in {FIELDS[k]: v for k, v in fields.items()}.items(): struct.pack_into(fmt, img, off, v)
    img[0x174:0x194] = hashlib.sha256(img[0xC:0x174] + img[0x194:0x2F0] + img[0x3F0:]).digest()
    return mkimg.wrap(img, b"RT09_NF_x")


FIELDS = {"ic": (0, "<B"), "flags": (2, "<H"), "id": (4, "<H"), "crc": (6, "<H"), "length": (8, "<I"), "uuid": (12, "<I"),
          "entry": (0x1C, "<I"), "base": (0x28, "<I")}


def bad_files(fw):
    def main(off, fmt, v):
        img = bytearray(romboot.body(fw.main_stub))
        struct.pack_into(fmt, img, off, v)
        img[0x20:0x40] = hashlib.sha256(img[:0x20] + img[0x40:]).digest()
        return mkimg.wrap(img, b"RT09_NF_x")
    def poke(image, off, new): return image[:off] + new + image[off + len(new):]
    def longer(n):
        img = bytearray(romboot.body(fw.main_stub)) + bytes(n)
        struct.pack_into("<I", img, 4, len(img))
        img[0x20:0x40] = hashlib.sha256(img[:0x20] + img[0x40:]).digest()
        return mkimg.wrap(img, b"RT09_NF_x")
    m, r = fw.main_stub, fw.rescue
    return {
        **{f"slot image, length + {n}": (slot_image(fw, more=n), REFUSED) for n in (1, 2, 3)}, **{f"main, length + {n}": (longer(n), REFUSED) for n in (1, 2, 3)},
        "main, one bit wrong": (poke(m, 0x900, bytes([m[0x900] ^ 1])), BAD_HASH), "slot image, one bit wrong": (poke(r, 0x900, bytes([r[0x900] ^ 1])), BAD_HASH),
        "main, cut short": (m[:-100], REFUSED), "slot image, cut short": (r[:-100], REFUSED), "main, bytes added": (m + bytes(100), REFUSED),
        "main over 100 KB": (mkimg.wrap(struct.pack("<4I", 0x00804D43, 0x19004, MAIN + 0x41, 0x39305452) + bytes(0x19004 - 16), b"RT09_NF_x"), REFUSED),
        "file over the staging area": (r + bytes(mkimg.SLOT), REFUSED), "empty": (m[:WRAP], REFUSED),
        "wrapper of another board": (poke(m, 0x30, b"RY02_V3.0"), REFUSED), "slot image for another board": (poke(r, 0x30, b"RT08_V3.1"), REFUSED),
        "main of another board": (main(12, "<I", 0x32305952), REFUSED), "main, entry in the rescue": (main(8, "<I", 0x826400), BAD_HASH),
        **{f"image id {i:#x}": (slot_image(fw, id=i), REFUSED) for i in (0x2790, 0x2791, 0x2792, 0x2794, 0x279A, 0xFFFF)},
        "another chip": (slot_image(fw, ic=0x0B), REFUSED), "another UUID": (slot_image(fw, uuid=0), REFUSED), "CRC instead of hash": (slot_image(fw, crc=1), REFUSED),
        "other flags": (slot_image(fw, flags=0x0B81), REFUSED), "linked elsewhere": (slot_image(fw, base=0x80E000), REFUSED),
        "entry elsewhere": (slot_image(fw, entry=0x80E400), REFUSED), "header length wrong": (slot_image(fw, length=0x9000), REFUSED),
        "hello, which has no updater": (fw.hello, REFUSED), "not a firmware": (random.Random(2).randbytes(5000), REFUSED)}


@pytest.mark.parametrize("with_main", [True, False])
def test_gate8_and_11_bad_files_are_refused_and_nothing_changes(fw, with_main):
    main = stub(fw) if with_main else None
    before = ring(fw, main, [HEALTHY])
    e = start(fw, before)
    vectors = bytes(e.uc.mem_read(0x200000, 0xE8))
    for name, (image, code) in bad_files(fw).items():
        assert e.update(image) == code, name
        flash = e.flash
        assert at(flash, 0x800000, FTL - 0x800000) == at(before, 0x800000, FTL - 0x800000), name        # rescue, main, log: as they were
        assert bytes(e.uc.mem_read(0x200000, 0xE8)) == vectors, name      # the ROM's check would leave a code in Timer 4/5's vector
        assert romboot.boot(flash).copied == [], name                     # power off now: the ROM installs nothing
    assert e.resets == 0
    if with_main:
        e.go(62_000)
        assert e.advertised == MAIN_NAME
        ask(e, b"\x04")
    assert takes_an_update(fw, e)


@pytest.mark.parametrize("more", [1, 3])
def test_DANGER_the_rom_never_starts_again_with_a_staged_image_of_odd_length(fw, more):
    """Why such a file is refused: the next header is read unaligned, before the copy and before any watchdog.  With + 2 it installs."""
    staged = lambda n: romboot.boot(romboot.place(ring(fw), staged=romboot.ready(romboot.body(slot_image(fw, more=n)))))
    with pytest.raises(ringemu.UcError): staged(more)
    assert staged(2).copied == staged(4).copied == [romboot.APP_ID]


def test_a_file_that_says_it_is_ready_is_not_until_it_was_checked(fw):
    image = bytearray(slot_image(fw, flags=0x0901))
    image[0x900] ^= 1
    e = start(fw, ring(fw))
    assert e.update(bytes(image)) == BAD_HASH
    assert at(e.flash, STAGE + 2, 1)[0] & 0x80 and romboot.boot(e.flash).copied == []


def test_packets_out_of_order_or_damaged_are_refused(fw):
    e = start(fw, ring(fw))
    def send(kind, payload=b"", crc=None):
        n = len(e.notified_v2)
        pkt = struct.pack("<BBHH", 0xBC, kind, len(payload), ringemu.crc16(payload) if crc is None else crc) + payload
        for i in range(0, len(pkt), 200): e.ble_write(pkt[i:i + 200], "de5bf728")
        e.go(1500)
        answers = e.notified_v2[n:]
        if not answers: return None
        a, = answers
        assert a[:4] == bytes([0xBC, kind, 1, 0]) and struct.unpack_from("<H", a, 4)[0] == ringemu.crc16(a[6:])
        return a[6]
    f = fw.main_stub
    announce = b"\x01" + struct.pack("<IHH", len(f), ringemu.crc16(f), sum(f) & 0xFFFF)
    part = lambda n: struct.pack("<H", n) + f[(n - 1) * 1024:n * 1024]
    assert send(5) == BAD_ORDER and send(4) == BAD_ORDER and send(3, part(1)) == BAD_ORDER and send(2, announce) == BAD_ORDER
    assert send(1) == OK and send(2, announce) == OK and send(3, part(2)) == BAD_ORDER and send(3, part(1)) == BAD_ORDER       # starts over
    assert send(1) == OK and send(2, announce) == OK and send(3, part(1), crc=0) == BAD_CRC and send(9) == BAD_ORDER
    assert send(1) == OK and send(2, announce) == OK and send(3, part(1)) == OK and send(4) == BAD_ORDER and send(5) == BAD_ORDER
    assert send(1) == OK and send(2, announce[:5] + b"\0\0" + announce[7:]) == OK
    assert [send(3, part(n)) for n in range(1, len(f) // 1024 + 2)] == [OK] * (len(f) // 1024 + 1) and send(4) == BAD_CRC and send(5) == BAD_ORDER
    e.ble_write(b"\xbc\x01", "de5bf728")                                  # half a packet, then the phone is gone
    e.go(500)
    e.ble_disconnect()
    assert e.resets == 0 and takes_an_update(fw, e.go(2000))


def test_flash_that_does_not_take_a_write_stops_the_update(fw, monkeypatch):
    before = ring(fw, stub(fw), [HEALTHY])
    e = start(fw, before)
    monkeypatch.setattr(e, "rom_flash_write_locked", lambda: 1, raising=False)
    assert e.update(fw.main_stub) == FLASH_FAILED and at(e.flash, MAIN, 0x1A000) == at(before, MAIN, 0x1A000)


def test_an_erase_of_the_log_that_fails_stops_the_install(fw, monkeypatch):
    """The mark "stay in the rescue" would still be there: the new main would never start."""
    before = ring(fw, stub(fw), [HEALTHY, ASKED])
    e = start(fw, before)
    real = rescue_emu.Emu.rom_flash_erase_locked
    monkeypatch.setattr(rescue_emu.Emu, "rom_flash_erase_locked", lambda self: 0 if self.arg(1) & 0xFFFFF000 == LOG else real(self))
    assert e.update(stub(fw, version=b"RT09_NF_again")) == FLASH_FAILED
    assert at(e.flash, MAIN, FTL - MAIN) == at(before, MAIN, FTL - MAIN) and e.resets == 0
    monkeypatch.undo()
    assert takes_an_update(fw, e)


@pytest.mark.parametrize("confirmed", [False, True])
@pytest.mark.parametrize("word, bit", [(0, 0), (0, 17), (0, 30), (5, 3), (5, 12), (5, 17), (5, 30), (900, 20)])
def test_a_bit_of_the_log_that_stays_0_does_not_keep_main_from_running(fw, monkeypatch, word, bit, confirmed):
    real, erased = rescue_emu.Emu.rom_flash_erase_locked, []
    def erase(self):
        if self.arg(1) & 0xFFFFF000 != LOG: return real(self)
        r, a = real(self), LOG + 4 * word
        self.w32(a, 0xFFFFFFFF & ~(1 << bit))
        erased.append(self.now)
        return r
    monkeypatch.setattr(rescue_emu.Emu, "rom_flash_erase_locked", erase)
    log = [HEALTHY] * confirmed + [STARTED]
    log += [FREE] * (word + 1 - len(log))
    log[word] &= ~(1 << bit)
    e = start(fw, ring(fw, stub(fw), log)).go(130_000)                     # the window, at most once more
    if (word, bit) != (0, 17): assert e.advertised == MAIN_NAME and len(erased) <= 1
    if e.advertised == MAIN_NAME: ask(e, b"\x04")
    assert lives(e) and e.update(stub(fw, version=b"RT09_NF_again")) is None        # an install erases it as well
    n = len(erased)
    e.go(130_000)
    assert e.advertised == MAIN_NAME and len(erased) - n <= 1
    e.go(200_000)
    assert e.advertised == MAIN_NAME and len(erased) - n <= 1


def test_a_log_that_cannot_be_used_leaves_the_rescue_open_without_an_erase_a_minute(fw, monkeypatch):
    """A bit that stays 0 in the last word: "full" for ever."""
    real, erased = rescue_emu.Emu.rom_flash_erase_locked, []
    def erase(self):
        r = real(self)
        if self.arg(1) & 0xFFFFF000 == LOG: self.w32(LOG + 4092, 0xFFFFFFFE); erased.append(self.now)
        return r
    monkeypatch.setattr(rescue_emu.Emu, "rom_flash_erase_locked", erase)
    e = start(fw, ring(fw, stub(fw), [FREE] * 1023 + [0xFFFFFFFE])).go(600_000)
    assert lives(e) and len(erased) == 1 and e.resets == 0
    assert e.update(fw.rescue) is None and lives(e.go(3000))               # and still takes files


# ---- gate 9
def test_gate9_a_day_in_the_rescue(fw):
    """Part of gate 9: the rescue on for 24 h (4 h run, the rest skipped over), charger on and off; watchdog fed, heap stable."""
    e = start(fw, ring(fw), warm=True)
    gap, seen, kick = 0, [], e.wdg_write
    def write(v):
        nonlocal gap
        if e.now - e.wdg_kick < 100_000: gap = max(gap, e.now - e.wdg_kick)
        return kick(v)
    e.wdg_write = write
    heap = e.call(e.sym("os_mem_peek"), 0)
    for hour in range(24):
        e.charging = hour % 6 == 0
        e.go(600_000)
        e.jump(2_900_000)                                                 # a write within the hour: without one it starts over
        assert lives(e), hour
        e.ble_disconnect()
        e.go(2000)
        seen.append(e.call(e.sym("os_mem_peek"), 0))
    assert e.resets == 0 and gap < 2500 and set(seen[1:]) == {seen[1]} and seen[1] >= heap - 512


@pytest.mark.skip(reason="gate 9 is about a real main worn for a day (NW13): there is none yet, and the sleep share needs NW11's power model")
def test_gate9_a_day_of_wear_with_main(): pass


# ---- gate 10: from the ROM's own boot code to main
def test_first_install_over_a_start_log_sector_that_is_not_blank(fw):
    """The file is shorter than the slot, so whatever stood in the log's sector stays there: the window, the rescue empties it, main."""
    for left in (random.Random(4).randbytes(0x1000), bytes(0x1000), random.Random(5).randbytes(0x300)):
        before = bytearray(romboot.place(ringemu.FLASH_R09.read_bytes(), app=romboot.ready(romboot.body(STOCK.read_bytes())), staged=romboot.ready(romboot.body(fw.first))))
        before[LOG - 0x800000:LOG - 0x800000 + len(left)] = left
        flash = romboot.boot(bytes(before)).flash
        assert at(flash, LOG, len(left)) == left
        for warm in (True, False):
            e = start(fw, flash, warm=warm)
            assert lives(e)
            assert takes_an_update(fw, start(fw, flash, warm=warm))
            e.go(62_000)
            assert e.advertised == MAIN_NAME and words(e) == [SERVED, STARTED]


def test_gate10_the_rom_installs_the_first_file_and_the_selector_starts_its_main(fw):
    b = romboot.boot(romboot.place(ringemu.FLASH_R09.read_bytes(), app=romboot.ready(romboot.body(STOCK.read_bytes())), staged=romboot.ready(romboot.body(fw.first))))
    assert (b.copied, b.entry, b.resets) == ([romboot.APP_ID], SLOT + HDR, 1)
    assert start(fw, b.flash, warm=True).advertised == MAIN_NAME
    assert start(fw, b.flash).advertised == RESCUE_NAME                   # after a power loss
    gone = bytearray(b.flash)
    gone[MAIN - 0x800000:LOG - 0x800000] = b"\xff" * (LOG - MAIN)
    assert romboot.boot(bytes(gone)).entry == SLOT + HDR and lives(start(fw, bytes(gone), warm=True))
    hung = ring(fw, stub(fw, HANG))
    assert romboot.boot(hung).entry == SLOT + HDR and lives(start(fw, hung, warm=True).go(30_000))


def test_gate10_the_rom_leaves_a_staged_main_alone(fw):
    """Also half erased or half written: any header there with other flags would make the ROM store a code at an address made
    from its "id" bytes."""
    img = romboot.body(fw.main_stub)
    b = romboot.boot(romboot.place(ring(fw), staged=img))
    assert (b.copied, b.staged, b.entry) == ([], "obsolete", SLOT + HDR)
    for keep in (2, 3, 0x20):
        assert romboot.boot(romboot.place(ring(fw), staged=img[:keep])).staged in ("obsolete", "not ready"), keep


@pytest.mark.skip(reason="gate 12 is a second person's or agent's reading of the selector's disassembly, not a test")
def test_gate12_the_selector_was_read_by_someone_else(): pass
