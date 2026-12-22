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

pytestmark = [pytest.mark.skipif(not (ringemu.ROM_FILE and ringemu.ROM_FILE.exists()), reason="needs the ROM dump"),
              pytest.mark.skipif(not ringemu.FLASH_R09.exists(), reason="needs the ring's flash dump"),
              pytest.mark.skipif(not ringemu.PATCH_RAM.exists(), reason="needs the ring's RAM dump (ROM patch)"),
              pytest.mark.skipif(not STOCK.exists(), reason="needs Colmi's update file")]


@pytest.fixture(scope="module")
def fw():
    if not get_sdk.SDK.exists(): pytest.skip("needs the SDK: python fw/get_sdk.py")
    if not build.compiler(): pytest.skip("needs arm-none-eabi-gcc (docs/newfw/NF1-toolchain.md section 5)")
    build.build()
    return type("Files", (), {n: (build.OUT / f"{n}.bin").read_bytes() for n in ("rescue", "main_stub", "first", "hello")})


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


def test_gate3_rescue_runs_an_hour_without_a_reset(fw):
    e = start(fw, ring(fw), warm=True).go(3_600_000)          # cold, it would restart once, after the window
    assert e.resets == 0 and lives(e) and not [t for t in e.trace if t["kind"] in ("fault", "heap")]


def test_rescue_sets_the_charger_up_first(fw):
    e = start(fw, ring(fw), 200)
    regs = e.bus["I2C0"]["devs"][7]
    assert {r: regs[r] for r in range(8)} == {0: 0x9F, 1: 0xA4, 2: 0x01, 3: 0x90, 4: 0xAE, 5: 0x1A, 6: 0x40, 7: 0xB6}
    assert next(t["t"] for t in e.trace if "I2C0 dev 0x07" in t["text"]) <= e.hci_sent[0][0]
    regs[1] = 0x0C                                                        # and again when something changed it
    e.go(12_000)
    assert regs[1] == 0xA4
    e.charging = True
    assert ask(e, v1(3), "6e40fff0") == v1(3, 41, 1)


def test_rescue_lives_with_a_dead_charger_bus(fw, monkeypatch):
    real = rescue_emu.Emu.i2c
    monkeypatch.setattr(rescue_emu.Emu, "i2c", lambda self, name, off, w, v: 0 if name == "I2C0" and not w else real(self, name, off, w, v))
    e = start(fw, ring(fw)).go(30_000)
    assert e.resets == 0 and takes_an_update(fw, e)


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
    """Marks torn in the middle, many ways: main or the rescue always comes up, and an update goes through."""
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
            assert e.advertised in (RESCUE_NAME, MAIN_NAME), f"{torn:#x}"
            if e.advertised == MAIN_NAME: ask(e, b"\x04")
            assert takes_an_update(fw, e), f"{torn:#x}"
    e = start(fw, ring(fw, main, [HEALTHY] * 1024), warm=True).go(62_000)        # emptying a full log
    for _, flash in power_cuts(ring(fw, main, [HEALTHY] * 1024), e.ops): assert takes_an_update(fw, start(fw, flash))


# ---- gate 8 (and 11): what is refused, and what is left after
def slot_image(fw, **fields):
    """The rescue's file with header fields changed and everything hashed again, as an attacker or a mistake would."""
    img = bytearray(romboot.body(fw.rescue))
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
    m, r = fw.main_stub, fw.rescue
    return {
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
        e.jump(3_000_000)
        assert lives(e), hour
        e.ble_disconnect()
        e.go(2000)
        seen.append(e.call(e.sym("os_mem_peek"), 0))
    assert e.resets == 0 and gap < 2500 and set(seen[1:]) == {seen[1]} and seen[1] >= heap - 512


@pytest.mark.skip(reason="gate 9 is about a real main worn for a day (NW13): there is none yet, and the sleep share needs NW11's power model")
def test_gate9_a_day_of_wear_with_main(): pass


# ---- gate 10: from the ROM's own boot code to main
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
