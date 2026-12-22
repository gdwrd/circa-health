"""The first patched R09 image (patch_r09.py, tag RT09_3.10.22_ca0001) in the emulator: stock behaviour kept, the two read
commands, the install through the stock update and the way back.  Nothing here touches a ring.

Run: python -m pytest -q -p no:faulthandler test_r09_patch.py
"""
import contextlib, hashlib, io, struct

import pytest
from unicorn import UC_HOOK_CODE

import patch_r09, ringemu, ringprobe
import test_ringemu as stock_tests

STOCK = stock_tests.R09
CA = ringemu.HERE / "firmware" / "RT09_3.10.22_ca0001.bin"
BASE, WRAP = 0x826000, 0x50
NEW = 0x84796C                              # the stock image's end: where the appended code starts
CHARGING = 0x209CDC                         # bit 0: what the a1 handler's charging test 0x828CEE reads
A1FF = ringprobe.pkt(bytes([0xA1, 0xFF]))
off = lambda addr: addr - BASE + WRAP


@pytest.fixture(scope="module")
def built():
    out = patch_r09.patch(STOCK.read_bytes())
    CA.write_bytes(out)
    return out


def run(image, cmds, ms, setup=lambda e: None):
    """cmds: (ms, bytes) Colmi commands.  The ring must neither reset nor crash."""
    e = ringemu.Emu(quiet_mem=True, trace=True, image=image, kernel="model")
    for t, c in cmds: e.command(t, c)
    setup(e)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(ms)
    assert e.resets == 0 and not any(ev["text"].startswith("CRASH") for ev in e.trace)
    assert all(sum(n[:15]) & 0xFF == n[15] for n in e.notified)
    return e


def peeks(asks, at=3000, gap=200):
    return [(at + gap * i, ringprobe.peek_request(a, n)[:15]) for i, (a, n) in enumerate(asks)]    # ringprobe's own request bytes


def a1(e, sub):
    return [n for n in e.notified if n[:2] == bytes([0xA1, sub])]


def test_build_changes_only_the_hook_the_tag_the_header_and_the_wrapper(built):
    stock = STOCK.read_bytes()
    assert patch_r09.patch(stock) == built
    tags = (0x1D, off(0x827EB8), off(0x82D6F4), off(0x82F0E8))
    assert all(stock[t:t + 6] == b"260420" and built[t:t + 6] == b"ca0001" for t in tags)
    allowed = {i for t in tags for i in range(t, t + 6)}
    allowed |= set(range(4, 0x10))                                  # wrapper: length twice, sum32
    allowed |= set(range(WRAP + 8, WRAP + 12))                      # header: payload length
    allowed |= set(range(WRAP + 0x174, WRAP + 0x194))               # header: SHA-256
    allowed |= set(range(off(0x8280A2), off(0x8280A2) + 4))         # the hook
    assert {i for i in range(len(stock)) if stock[i] != built[i]} <= allowed
    body = built[WRAP:]
    assert struct.unpack_from("<III", built, 4) == (len(body), len(body), sum(body) & 0xFFFFFFFF)
    assert struct.unpack_from("<HHHI", body, 2) == (0x0981, 0x2793, 0, len(body) - 0x400)     # ctrl_flag as stock, crc16 unused
    assert hashlib.sha256(body[0xC:0x174] + body[0x194:0x2F0] + body[0x3F0:]).digest() == body[0x174:0x194]
    assert built[off(0x8280A2):off(0x8280A2) + 4] == patch_r09.asm(f"bl 0x{NEW:x}", 0x8280A2)
    assert len(stock) == off(NEW) and 0 < len(built) - len(stock) <= 256 and len(built) <= 0x24050


@pytest.mark.parametrize("scenario", [
    stock_tests.test_r09_image_boots_to_idle, stock_tests.test_r09_answers_the_phone_as_the_real_ring_did,
    stock_tests.test_r09_real_time_heart_rate_tracks_fake_pulse,
    lambda: stock_tests.test_r09_temperature_adjustment(33.0, 0xA6)])     # the 13:30 half-hour slot is stored
def test_stock_r09_tests_pass_on_the_built_image(built, monkeypatch, scenario):
    used, emu = [], ringemu.Emu
    monkeypatch.setattr(stock_tests, "R09", CA)
    monkeypatch.setattr(ringemu, "Emu", lambda *a, **k: (used.append(k["image"]), emu(*a, **k))[1])
    scenario()
    assert used == [CA]


def test_version_texts_show_the_tag(built):
    # 93 = the version command.  0x82D546 joins "RT09_", "3.10.22_" and the tag for the image's own use (a callback, table
    # 0x844FC0); the emulator has no caller for it, so it is called here and its text read at 0x82D5AE.  The third
    # copy (0x82F0E8, a length-tagged list built at 0x82ECE8) is only checked as bytes, in the build test.
    texts = []
    def seen(uc, *_): texts.append(bytes(uc.mem_read(uc.reg_read(ringemu.UC_ARM_REG_SP) + 0x20, 20)))
    for image, tag in ((STOCK, b"260420"), (CA, b"ca0001")):
        e = run(image, [(3000, bytes([0x93]))], 4000)
        assert e.notified[-1][:15] == b"\x933.10.22_" + tag
        e.uc.hook_add(UC_HOOK_CODE, seen, begin=0x82D5AE, end=0x82D5AE)
        with contextlib.redirect_stdout(io.StringIO()):
            e.call(0x82D547, *range(0x23D000, 0x23D600, 0x100))      # spare emulator RAM for its six pointers
    assert texts == [b"RT09_3.10.22_260420\0", b"RT09_3.10.22_ca0001\0"]


READS = [(0x826400, 12), (0x8280A2, 4), (NEW, 12), (0x200040, 4), (0x20000C, 4), (0x0, 4), (0x43F40, 12)]
REFUSED = [(0x43F44, 9), (0x880000, 1), (0x215FFC, 8), (0x40000000, 4), (0xE000ED00, 4), (0xFFFFFFFC, 8), (0x826400, 0), (0x826400, 13)]


@pytest.fixture(scope="module")
def reads(built):
    e = run(CA, peeks(READS + REFUSED), 7000)
    got = a1(e, 0x10)
    assert len(got) == len(READS + REFUSED) and e.notified == got       # one answer each, nothing else sent
    return e, got


def test_memory_read_returns_flash_ram_and_rom_byte_for_byte(built, reads):
    e, got = reads
    for n, (addr, k) in zip(got, READS):
        assert n[2] == k and n[3:3 + k] == bytes(e.uc.mem_read(addr, k)) and not any(n[3 + k:15]), hex(addr)
    assert [n[3:3 + k] for n, (a, k) in zip(got[:3], READS)] == [built[off(a):off(a) + k] for a, k in READS[:3]]   # = the file
    assert got[3][3:7] != bytes(4)                                      # RAM: a vector the app installed


def test_memory_read_refuses_what_the_ry02_refuses(reads):
    # past the ROM's end, flash's end and RAM's end, peripherals, wrap-around, len 0 and 13
    assert all(n[2] == 0xFF and not any(n[3:15]) for n in reads[1][len(READS):])


@stock_tests.needs_rom
def test_memory_read_returns_the_rom_dump(reads):
    rom = ringemu.ROM_FILE.read_bytes()
    assert [n[3:3 + k] for n, (a, k) in zip(reads[1][5:], READS[5:])] == [rom[a:a + k] for a, k in READS[5:]]


def test_a_4_kb_dump_arrives_complete_and_in_order(built):
    # What ringprobe.py dump does: 12 bytes a request, one after the other.  Across the end of the image into blank flash.
    start, length = 0x847000, 0x1000
    asks = [(start + i, min(12, length - i)) for i in range(0, length, 12)]
    e = run(CA, peeks(asks, gap=30), 3000 + 30 * len(asks) + 1000, lambda e: setattr(e, "still", True))     # no a1 09 in between
    got = a1(e, 0x10)
    assert [n[2] for n in got] == [k for _, k in asks] and e.notified == got
    data = b"".join(n[3:3 + n[2]] for n in got)
    assert data == bytes(e.uc.mem_read(start, length))
    assert data == built[off(start):] + b"\xff" * (length - len(built[off(start):]))


def test_aon_read_answers_the_registers_and_refuses_the_rest(built):
    asks = [(0x1C0, 6), (0x1CC, 6), (0x14, 1), (0x100, 1), (0x1DE, 1),
            (0x1E0, 1), (0x1DA, 4), (0x15, 1), (0x14, 0), (0x14, 7), (0xFFFE, 1)]    # past 0x1DE, odd, count 0 and 7, wrap
    e = run(CA, [(3000 + 200 * i, bytes([0xA1, 0x12]) + struct.pack("<HB", r, k)) for i, (r, k) in enumerate(asks)], 6000,
            lambda e: e.hw.update(set={"at": 2900, "interval": None, "fire": lambda: e.aon.update({0x100: 0xBEEF, 0x1DE: 0x1234})}))
    got = a1(e, 0x12)
    assert len(got) == len(asks) and e.notified == got
    for n, (reg, k) in zip(got[:5], asks):
        assert n[2] == k and list(struct.unpack_from(f"<{k}H", n, 3)) == [e.aon.get(r, 0) for r in range(reg, reg + 2 * k, 2)]
    assert got[3][3:5] == bytes.fromhex("efbe") and got[4][3:5] == bytes.fromhex("3412")
    assert all(n[2] == 0xFF and not any(n[3:15]) for n in got[5:])


def test_every_other_sub_type_answers_as_stock(built):
    # Not a1 01 / a1 06: on the R09 they zero the factory calibration.
    subs = (0x00, 0x09, 0x0F, 0x11, 0x13, 0x14, 0xFE)
    cmds = [(3000 + 200 * i, bytes([0xA1, s])) for i, s in enumerate(subs)] + [(4600, bytes([0xA1, 4])), (7100, bytes([0xA1, 5]))]
    stock, ours = (run(image, cmds, 9000) for image in (STOCK, CA))
    assert ours.notified == stock.notified and stock.notified[:len(subs)] == [A1FF] * len(subs)
    assert len(a1(stock, 1)) >= 2 and len(stock.notified) > len(subs) + 6       # a1 04 streamed, a1 05 ended it
    assert ours.uc.mem_read(0x209CA4, 4) == stock.uc.mem_read(0x209CA4, 4) == bytes(4)


def test_reads_work_on_the_charger(built):
    # The first dump is taken on the charger.  Stock answers a1 ff to every a1 command there; ours too, but for the reads.
    cmds = [(3000, bytes([0xA1, 3]))] + peeks([(0x826400, 12)], 3200) + [(3400, bytes.fromhex("a112c00102")), (3600, bytes([0xA1, 9]))]
    def charging(e):
        assert e.r32(0x828D30) + 8 == CHARGING
        e.hw["charger"] = {"at": 2990, "interval": None, "fire": lambda: e.uc.mem_write(CHARGING, bytes([e.uc.mem_read(CHARGING, 1)[0] | 1]))}
    stock, ours = (run(image, cmds, 5000, charging) for image in (STOCK, CA))
    assert stock.uc.mem_read(CHARGING, 1)[0] & 1 and ours.uc.mem_read(CHARGING, 1)[0] & 1     # still charging at the end
    assert stock.notified == [A1FF] * 4
    assert ours.notified[0] == ours.notified[3] == A1FF
    assert ours.notified[1][2:15] == bytes([12]) + built[off(0x826400):off(0x826400) + 12]
    assert ours.notified[2][2] == 2 and list(struct.unpack_from("<2H", ours.notified[2], 3)) == [ours.aon.get(0x1C0, 0), ours.aon.get(0x1C2, 0)]


def flip(built):
    """The built image with one bit of its payload changed, as a damaged transfer would leave it."""
    bad = bytearray(built)
    bad[off(NEW) + 5] ^= 1
    return bytes(bad)


def python_check(image):
    e = ringemu.Emu(quiet_mem=True, image=image, kernel="model")
    e.uc.reg_write(ringemu.UC_ARM_REG_R0, BASE)
    with contextlib.redirect_stdout(io.StringIO()):
        return e, e.rom_check_image_chksum()


def test_integrity_check_passes_on_the_built_image_only(built, tmp_path):
    (tmp_path / "bad.bin").write_bytes(flip(built))
    assert python_check(CA)[1] == 1 and python_check(tmp_path / "bad.bin")[1] == 0


@stock_tests.needs_rom
def test_the_roms_own_integrity_check_passes_on_the_built_image_only(built, tmp_path):
    (tmp_path / "bad.bin").write_bytes(flip(built))
    for image, ok in ((CA, 1), (tmp_path / "bad.bin", 0)):
        e = python_check(image)[0]
        with contextlib.redirect_stdout(io.StringIO()):
            assert e.call(e.sym("check_image_chksum"), BASE) == ok


def update(steps, ms):
    """A ring on the stock R09 firmware; steps: (ms, image) updates and (ms, bytes) commands.  Returns the emulator and
    every value the staged image's ctrl_flag took (read every 50 ms)."""
    e = ringemu.Emu(quiet_mem=True, trace=True, image=STOCK, kernel="model")
    flags = []
    def probe():
        v = struct.unpack("<H", e.uc.mem_read(ringemu.OTA_TMP_RT09 + 2, 2))[0]
        if flags[-1:] != [v]: flags.append(v)
    e.hw["probe"] = {"at": 2900, "interval": 50, "fire": probe, "keep": True}
    for i, (t, x) in enumerate(steps):
        if len(x) < 100: e.command(t, x)
        elif i == 0: e.ota_start(t, x)
        else: e.hw["again"] = {"at": t - 500, "interval": None, "fire": lambda t=t, x=x: e.ota_start(t, x)}
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(ms)
    assert not any(ev["text"].startswith("CRASH") for ev in e.trace)
    return e, flags


VERSION, PEEK = bytes([0x93]), ringprobe.peek_request(NEW, 12)[:15]


def test_update_installs_the_built_image_the_vendors_way_and_stock_again(built):
    # Each update: staged "not ready" (0x0981), the ROM's check passes, the running firmware marks it ready (0x0901),
    # the reset copies it (0x0801: used).  The copy is the emulator's model of the ROM's boot step (Emu.rom_boot_copy).
    stock = STOCK.read_bytes()
    e, flags = update([(3000, built), (14000, VERSION), (14200, PEEK), (17000, stock), (28000, VERSION), (28200, PEEK)], 30000)
    assert e.resets == 2 and e.ota["state"] == 5
    assert flags == [0xFFFF, 0x0981, 0x0901, 0x0801, 0x0981, 0x0901, 0x0801]
    v1, peek1, v2, peek2 = [n for n in e.notified if any(n[1:15])]      # 93 also sends an empty packet first, as stock
    assert v1[:15] == b"\x933.10.22_ca0001" and peek1[2:15] == bytes([12]) + built[off(NEW):off(NEW) + 12]
    assert v2[:15] == b"\x933.10.22_260420" and peek2 == A1FF           # the way back: stock again
    app = bytes(e.uc.mem_read(BASE, len(stock) - WRAP))
    assert app[2:4] == b"\x01\x09" and app[:2] + app[4:] == stock[WRAP:WRAP + 2] + stock[WRAP + 4:]


def test_damaged_image_is_not_installed(built):
    # The safety net: one changed bit, the check fails, nothing marks the image ready, the reset leaves stock in place.
    e, flags = update([(3000, flip(built)), (14000, VERSION), (14200, PEEK)], 16000)
    assert e.resets == 1 and e.ota["state"] == 5 and flags == [0xFFFF, 0x0981]
    assert [n[:15] for n in e.notified if any(n[1:15])] == [b"\x933.10.22_260420", A1FF[:15]]
    assert bytes(e.uc.mem_read(BASE + 0x400, 0x1000)) == STOCK.read_bytes()[WRAP + 0x400:WRAP + 0x1400]
