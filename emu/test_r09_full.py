"""The patched R09 images of patch_r09_full.py (tags RT09_3.10.22_ca0002 .. _ca0005) in the emulator.  Every
test that takes `built` runs on each: stock behaviour kept, what ca0001 does, the RY02 tests of FW1, FW12, FW4 (auto-off),
FW6 and FW16, the install through the stock update and the ways back.  The tests that take `ca3` are the motion log's
(ca0003 only): the RY02 tests of FW8, what the log does to the rest of the flash, what it does with a log area that is
not blank, and the log across restarts and updates.  The tests that take `ca4` are the optical patches' (ca0004 only):
light copy, wear state, and a measurement stop at every point of a sample batch.  The tests that take `ca5` are the
honest values' (ca0005 only), each on stock too.  Nothing here touches a ring.

Run: python -m pytest -q -p no:faulthandler test_r09_full.py
"""
import contextlib, csv, hashlib, inspect, io, math, random, struct

import pytest
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB, CS_MODE_MCLASS

import cmdmap, patch_fw, patch_r09_full as full, ringemu, ringprobe
import test_r09_patch as ca1            # the ca0001 tests: their helpers, and the tests themselves run on this image
import test_ringemu as stock_tests

STOCK = stock_tests.R09
OLDER = ringemu.HERE / "firmware" / "RT09_3.10.21_251107" / "RT09_3.10.21_251107.bin"   # the build with a real-world rollback record
IMAGE = {v: ringemu.HERE / "firmware" / ("RT09_3.10.22_ca%04d.bin" % v) for v in full.VERSIONS}
V, CA, TAG = 2, IMAGE[2], b"ca0002"         # the image under test: set by `built`
CA2_SHA256 = "b96499c81480361e4a8144dff2be07bd3d02614fb23174ae8fdc85eec418923b"    # as committed before ca0003 existed
NEW, off, run, a1 = ca1.NEW, ca1.off, ca1.run, ca1.a1
TAPS = bytes([0xA1, 9])
SAMPLES, ON, OFF = bytes([0xA1, 0x14]), bytes([0xA1, 0x15]), bytes([0xA1, 0x16])
ACTIVE, READ_TIMER = 0x20BDBD, "os_timer_stop(0x20bd9c"     # sampling-active flag; the g-sensor read timer: stopped = tap-wait
OVERLAY = (0x20E71C, 0x20E7E4)              # the RAM-code overlay, copied in after the .bss fill
SITES = {0x83244E: "73b0f0bd", 0x8280A2: "7e70be70", 0x832E76: "00f0c4fa", 0x8269B8: "ecf703dc",    # four calls,
         0x8267C0: "07658200", 0x826730: "905d0000"}                                                # two literals
LOG_SITE = {0x82731A: "fff74aff"}           # ca0003: qc_app's call of the clock step
OPT_SITES = {0x8378AA: "fdf7e4f9", 0x836CC6: "01f0f2fa", 0x8366D0: "fff7befc"}    # ca0004: queue read, chip stop, wear detector
HONEST_CALL = {0x835398: "fff7cbfb"}        # ca0005: the adjusted temperature's store
HONEST = {0x82A076: "2838b528", 0x82A17E: "962807d2", 0x82A1A4: "fcf712fb", 0x8341F0: "2839b429",       # ca0005: edits in
          0x83426E: "283db52d", 0x8342E4: "282c06da", 0x834B96: "f1f719fe"}                             # place, no call
VERSION = bytes([0x93])
low6 = lambda b: bytes(v & 0xC0 if i % 2 == 0 else v for i, v in enumerate(b))     # FW12 counter bits out
seq_of = lambda n: (n[3] & 63) | (n[5] & 63) << 6 | (n[7] & 63) << 12
at = lambda ms, fire: {"at": ms, "interval": None, "fire": fire}


@pytest.fixture(scope="module", params=full.VERSIONS)
def built(request):
    global V, CA, TAG
    V, CA, TAG = request.param, IMAGE[request.param], b"ca%04d" % request.param
    out = full.patch(STOCK.read_bytes(), V)
    CA.write_bytes(out)
    return out


def test_build_changes_only_the_hooks_the_tag_the_header_and_the_wrapper(built):
    stock = STOCK.read_bytes()
    assert full.patch(stock, V) == built and (V != 2 or hashlib.sha256(built).hexdigest() == CA2_SHA256)
    sites = SITES | (LOG_SITE if V >= 3 else {}) | (OPT_SITES if V >= 4 else {}) | (HONEST_CALL | HONEST if V >= 5 else {})
    tags = (0x1D, off(0x827EB8), off(0x82D6F4), off(0x82F0E8))
    assert all(stock[t:t + 6] == b"260420" and built[t:t + 6] == TAG for t in tags)
    assert all(stock[off(s):off(s) + 4].hex() == code for s, code in sites.items())
    allowed = {i for t in tags for i in range(t, t + 6)} | {i for s in sites for i in range(off(s), off(s) + 4)}
    allowed |= set(range(4, 0x10))                                  # wrapper: length twice, sum32
    allowed |= set(range(ca1.WRAP + 8, ca1.WRAP + 12))              # header: payload length
    allowed |= set(range(ca1.WRAP + 0x174, ca1.WRAP + 0x194))       # header: SHA-256
    assert {i for i in range(len(stock)) if stock[i] != built[i]} <= allowed
    body = built[ca1.WRAP:]
    assert struct.unpack_from("<III", built, 4) == (len(body), len(body), sum(body) & 0xFFFFFFFF)
    assert struct.unpack_from("<HHHI", body, 2) == (0x0981, 0x2793, 0, len(body) - 0x400)     # ctrl_flag as stock, crc16 unused
    assert hashlib.sha256(body[0xC:0x174] + body[0x194:0x2F0] + body[0x3F0:]).digest() == body[0x174:0x194]
    end = ca1.BASE + len(body)
    md = Cs(CS_ARCH_ARM, CS_MODE_THUMB | CS_MODE_MCLASS)
    for site in sites.keys() - {0x8267C0, 0x826730} - HONEST.keys():               # each call goes into the appended code
        ins = next(md.disasm(built[off(site):off(site) + 4], site))
        assert ins.mnemonic == "bl" and NEW <= int(ins.op_str[1:], 16) < end, hex(site)
    cb, bss = (struct.unpack_from("<I", built, off(s))[0] for s in (0x8267C0, 0x826730))
    assert cb & 1 and NEW <= cb < end and 0x20898C + bss == full.CRASH == 0x20E7FC            # zero-fill ends where CRASH starts
    assert full.LOG + 88 == 0x20E8A0 <= 0x20EC00
    assert built[off(full.FAULT_SPIN):off(full.FAULT_SPIN) + 4] == b"\xfe\xe7" * 2 and full.FAULT_SPIN == ringprobe.R09_FAULT_SPIN
    if V >= 3:                                                      # the code up to the end of the fault hook: ca0002's
        two = IMAGE[2].read_bytes()                                 # but two call targets and one compare
        assert sum(built[i] != two[i] for i in range(off(NEW), off(full.FAULT_SPIN) + 4)) <= 9
    assert len(stock) == off(NEW) and 0 < len(built) - len(stock) <= 9876 and len(built) <= 0x24050


@pytest.mark.parametrize("scenario", [
    stock_tests.test_r09_image_boots_to_idle, stock_tests.test_r09_answers_the_phone_as_the_real_ring_did,
    stock_tests.test_r09_real_time_heart_rate_tracks_fake_pulse,
    lambda: stock_tests.test_r09_temperature_adjustment(33.0, 0x82 if V >= 5 else 0xA6)])     # the 13:30 half-hour slot is stored
def test_stock_r09_tests_pass_on_the_built_image(built, monkeypatch, scenario):
    used, emu = [], ringemu.Emu
    monkeypatch.setattr(stock_tests, "R09", CA)
    monkeypatch.setattr(ringemu, "Emu", lambda *a, **k: (used.append(k["image"]), emu(*a, **k))[1])
    scenario()
    assert used == [CA]


@pytest.fixture(scope="module")
def reads(built):
    e = run(CA, ca1.peeks(ca1.READS + ca1.REFUSED), 7000)
    got = a1(e, 0x10)
    assert len(got) == len(ca1.READS + ca1.REFUSED) and e.notified == got
    return e, got


@pytest.mark.parametrize("check", [
    ca1.test_memory_read_returns_flash_ram_and_rom_byte_for_byte, ca1.test_memory_read_refuses_what_the_ry02_refuses,
    pytest.param(ca1.test_memory_read_returns_the_rom_dump, marks=stock_tests.needs_rom),
    ca1.test_a_4_kb_dump_arrives_complete_and_in_order, ca1.test_aon_read_answers_the_registers_and_refuses_the_rest,
    ca1.test_reads_work_on_the_charger, ca1.test_integrity_check_passes_on_the_built_image_only,
    pytest.param(ca1.test_the_roms_own_integrity_check_passes_on_the_built_image_only, marks=stock_tests.needs_rom)])
def test_ca0001_checks_hold_on_the_built_image(built, reads, tmp_path, monkeypatch, check):
    monkeypatch.setattr(ca1, "CA", CA)
    # the dump test reads 0x847000..0x848000 and takes the image to end inside it: ca0003 ends at 0x8483A0
    dump = check is ca1.test_a_4_kb_dump_arrives_complete_and_in_order
    assert len(built) <= off(0x848000) or V >= 3
    have = {"built": built[:off(0x848000)] if dump else built, "reads": reads, "tmp_path": tmp_path}
    check(*(have[p] for p in inspect.signature(check).parameters))


def test_version_command_shows_the_tag(built):
    assert run(CA, [(3000, VERSION)], 4000).notified[-1][:15] == b"\x933.10.22_" + TAG


def test_startup_zeroes_the_patch_ram_and_still_loads_the_overlay(built):
    # Dirty RAM before the boot: the raised .bss length clears TAP_STATE..WEAR, the overlay is copied in afterwards as
    # on stock, and a CRASH block without its magic starts at boot 1 with no record.
    dirty = lambda e: e.uc.mem_write(OVERLAY[0], b"\xee" * (full.LOG + 88 - OVERLAY[0]))
    stock, ours = (run(image, [], 2000, dirty) for image in (STOCK, CA))
    code = bytes(stock.uc.mem_read(OVERLAY[0], OVERLAY[1] - OVERLAY[0]))
    assert bytes(ours.uc.mem_read(OVERLAY[0], len(code))) == code and code.count(0xEE) < len(code) // 4
    assert bytes(stock.uc.mem_read(full.TAP_STATE, 24)) == b"\xee" * 24                # stock never touches it
    assert not any(ours.uc.mem_read(full.SEQ, full.CRASH - full.SEQ))                  # (TAP_STATE holds the last sample)
    assert struct.unpack("<4I", ours.uc.mem_read(full.CRASH, 16))[:2] == (patch_fw.BOOT_MAGIC, 1)
    assert not any(ours.uc.mem_read(full.REC, 60))
    log = bytes(ours.uc.mem_read(full.LOG, 88))                                        # ca0002: not touched; ca0003: zeroed
    assert log == b"\xee" * 88 if V == 2 else not any(log[16:])                        # at the boot ([0:16]: the last sample's)


def test_every_other_sub_type_answers_as_stock(built):
    # Not a1 01 / a1 06: on the R09 they zero the factory calibration.  07 / 08 are the stock R09's own commands, a1 05
    # its own packet (in every raw mode); 0d / 0e are ca0003's, 0a / 0b / 0f ca0004's.  While 07 runs (mode byte 0) we send nothing.
    ours = {2: (), 3: (0x0D, 0x0E), 4: (0x0A, 0x0B, 0x0D, 0x0E, 0x0F)}[min(V, 4)]
    subs = [s for s in (0x00, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x14, 0x17, 0xFE) if s not in ours]
    cmds = [(3000 + 100 * i, bytes([0xA1, s])) for i, s in enumerate(subs)]
    cmds += [(4500, bytes([0xA1, 3])), (5000, bytes.fromhex("a1073412")), (8200, bytes([0xA1, 8])),
             (9000, bytes([0xA1, 4])), (12200, bytes([0xA1, 5])), (13000, bytes([0xA1, 2]))]
    # a1 09: the first batch after a wake-up starts with samples stock left in the queue at +-2 g, a jump to the tap scan
    stock, ours = (run(image, cmds, 15000) for image in (STOCK, CA))
    assert [n for n in ours.notified if n[:2] not in (SAMPLES, TAPS)] == stock.notified and stock.notified[:len(subs)] == [ca1.A1FF] * len(subs)
    assert len(a1(stock, 5)) >= 7 and len(a1(stock, 8)) == 1 and len(a1(stock, 1)) >= 7
    times = [ev["t"] for ev in ours.trace if ev["kind"] == "ble_tx" and ev["data"][:4] == "a114"]
    assert times and 9000 <= times[0] and times[-1] <= 12200                           # only while a1 04 ran
    assert ours.uc.mem_read(0x209CA4, 4) == stock.uc.mem_read(0x209CA4, 4) and stock.uc.mem_read(0x209CA4, 3) == bytes(3)
    assert ours.uc.mem_read(0x208A0E, 4) == stock.uc.mem_read(0x208A0E, 4)             # the two words a1 07 / 08 swap


def chip(setup, steps):
    """The accelerometer model alone (no firmware runs): setup = (register, byte) writes at 0 ms, GPIO 22 set to interrupt on
    rising edges; steps: {ms: fn(emu, read)} in time order.  Returns the emulator and the times of the pin's interrupts."""
    e = ringemu.Emu(quiet_mem=True, trace=True, image=STOCK, kernel="model")
    e.still = True
    for off in (0x30, 0x38, 0x3C): e.w32(0x40001000 + off, 1 << 22)
    def write(reg, b): e.lis.select(reg); e.lis.write(b)
    def read(reg, n=1): e.lis.select(reg); return bytes(e.lis.read() for _ in range(n))
    for reg, b in setup: write(reg, b)
    for ms, fn in steps.items(): e.hw[f"step{ms}"] = at(ms, lambda fn=fn: fn(e, read))
    with contextlib.redirect_stdout(io.StringIO()): e.run(max(steps) + 1)
    return e, [ev["t"] for ev in e.trace if ev["kind"] == "irq"]


def test_accelerometer_fifo_fills_at_25_hz_and_raises_its_threshold():
    # DS11811 8.18, 8.19: a sample every 40 ms, the threshold (20) at 800 ms and on the pin, 32 deep, then the oldest goes.
    seen = {}
    def count(e, read): seen[e.now] = (read(0x2F)[0], e.gpio("GPIO", 0x50, False, 0) >> 22 & 1)
    def drain(e, read): count(e, read); seen["drained"] = [read(0x28, 6) for _ in range(20)]; count(e, read)
    e, edges = chip([(0x25, 0x10), (0x23, 0x02), (0x2E, 0xC0 | 20), (0x20, 0x34)],
                    {39: count, 41: count, 799: count, 801: drain, 1599: count, 1601: count, 2081: count, 2121: count})
    assert edges == [800, 1600]
    assert [seen[t] for t in (39, 41, 799, 1599, 1601, 2081, 2121)] == [(0, 0), (1, 0), (19, 0), (19, 0), (0x80 | 20, 1), (0x80 | 32, 1), (0xC0 | 32, 1)]
    assert seen[801] == (0, 0) and seen["drained"] == [bytes(5) + b"\x20"] * 20


@pytest.mark.parametrize("ctrl1, ctrl6, z", [(0x34, 0x10, 2048 << 2), (0x32, 0x10, 2048 << 2), (0x34, 0x00, 4096 << 2),
                                             (0x34, 0x30, 512 << 2), (0x30, 0x10, 512 << 4)])
def test_accelerometer_scale(ctrl1, ctrl6, z):
    # 1 g at rest.  DS11811 table 3: 0.488 mg a step at +-4 g in 14 bits (0.244 at 2 g, 1.952 at 16 g), 1.952 in 12 bits
    # (low-power mode 1); left-justified in 16.
    got = []
    chip([(0x25, ctrl6), (0x20, ctrl1)], {500: lambda e, read: got.append(struct.unpack("<3h", read(0x28, 6)))})
    assert got == [(0, 0, z)]
    step = 0.488 * (2000 << (ctrl6 >> 4)) / 4000 * (1 if ctrl1 & 3 or ctrl1 & 4 else 4)
    assert abs((z >> (2 if ctrl1 & 3 or ctrl1 & 4 else 4)) * step - 1000) < 1


def test_accelerometer_wakes_on_motion_and_not_when_still():
    # Stock's wake-up setting (0x832944): 200 Hz, 31 mg, sleep on, latched on INT1.  Still: 16 samples and it sleeps, no
    # interrupt in a minute.  A turn: within two 12.5 Hz samples and WAKE_DUR = 2; the latch holds the pin until 38 is read.
    seen = {}
    def look(e, read): seen[e.now] = read(0x27)[0], e.lis.int1
    def ack(e, read): seen["src"], seen["pin"] = read(0x38)[0], e.lis.int1
    def turn(e, read): e.turn(40, ms=1000)
    e, edges = chip([(0x25, 0x00), (0x20, 0x62), (0x22, 0x00), (0x3F, 0x00), (0x35, 0x40), (0x34, 0x41), (0x23, 0x20), (0x3F, 0x20), (0x22, 0x10)],
                    {74: look, 81: look, 60000: turn, 62000: look, 62100: ack, 120000: look})
    assert seen[74] == (0x01, False) and seen[81] == (0x21, False) and len(edges) == 1 and 60000 < edges[0] <= 60180
    assert seen[62000] == (0x61, True) and seen["src"] & 8 and seen["src"] & 7 and seen["pin"] is False
    assert seen[120000] == (0x21, False)


@pytest.mark.parametrize("reg, b", [(0x32, 0xE0), (0x23, 0x40), (0x23, 0x80), (0x36, 0x01), (0x30, 0x80), (0x3F, 0x02), (0x25, 0x08),
                                    (0x22, 0x40), (0x20, 0x38), (0x2E, 0x60), (0x21, 0x80), (0x10, 0x00)])
def test_accelerometer_refuses_what_it_does_not_model(reg, b):
    with pytest.raises(ringemu.NotModelled, match=f"LIS2DW12: {b:#04x} to register {reg:#04x}"): chip([(reg, b)], {1: lambda *a: None})


def test_stock_wakes_by_its_accelerometer_and_not_when_still():
    # The image's LIS2DW12 driver: its wake-up setting, the chip's own interrupt, its stream setting.  No pin raised by hand.
    for still in (False, True):
        e = run(STOCK, [], 6000, lambda e: setattr(e, "still", still))
        tx = [ev["tx"] for ev in e.trace if ev["kind"] == "bus" and ev["dev"] == ringemu.ACCEL]
        edges = [ev["t"] for ev in e.trace if ev["kind"] == "irq" and ev.get("pin") == 22]
        assert e.uc.mem_read(0x20BD8C, 1)[0] == 0x44 and "2062" in tx
        assert not edges if still else edges and "2032" in tx[tx.index("2062"):] and tx.count("28") > 60


def test_raw_stream_sends_every_accelerometer_sample_numbered(built):
    # FW1 + FW12, the RY02 test: every sample the chip gave after a1 04, in order, numbered from 1 without a gap.
    stock, e = (run(image, [(3000, bytes([0xA1, 4]))], 7000) for image in (STOCK, CA))
    got = a1(e, 0x14)
    sent = b"".join(n[3:3 + n[2]] for n in got)
    fed = b"".join(bytes.fromhex(ev["rx"]) for ev in e.trace if ev["kind"] == "bus" and ev["dev"] == ringemu.ACCEL and ev["tx"] == "28" and ev["t"] >= 3000)
    assert len(sent) >= 6 * 25 * 3 and low6(sent) == low6(fed)
    assert all(n[2] in (6, 12) and not any(n[3 + n[2]:15]) for n in got)
    total = 0
    for n in got:
        total += n[2] // 6
        assert seq_of(n) == total
    assert [n for n in e.notified if n[:2] not in (SAMPLES, TAPS)] == stock.notified and len(a1(stock, 5)) >= 3   # stock's packets, its a1 05 too


def test_motion_only_stream_has_no_gaps_while_still(built):
    # FW4 + FW12, the RY02 test: a still ring, no motion interrupt, a1 15 for 60 s across the counter's wrap.
    start = patch_fw.SEQ_MAX - 1000
    e = run(CA, [(4000, ON), (64000, OFF)], 72000, lambda e: (setattr(e, "still", True), e.hw.update(
        seq=at(3500, lambda: e.uc.mem_write(full.SEQ, start.to_bytes(4, "little"))))))
    tx = [(ev["t"], bytes.fromhex(ev["data"])) for ev in e.trace if ev["kind"] == "ble_tx" and ev["data"][:2] == "a1"]
    prev, wraps = start, 0
    for t, n in tx:
        if n[:2] != SAMPLES: continue
        want = prev + n[2] // 6
        wraps += want > patch_fw.SEQ_MAX
        assert seq_of(n) == (want - patch_fw.SEQ_MAX if want > patch_fw.SEQ_MAX else want), (t, prev)
        prev = seq_of(n)
    assert wraps == 1
    assert [n for t, n in tx if n[:2] != SAMPLES] == [ringprobe.pkt(ON), ringprobe.pkt(OFF)]    # echoes; no stock raw packet, no a1 ff
    times = [t for t, n in tx if n[:2] == SAMPLES]
    samples = sum(n[2] // 6 for t, n in tx if n[:2] == SAMPLES)
    assert times[0] < 5500 and times[-1] < 64500 and 60 * 24 <= samples <= 61 * 26, (times[:3], times[-3:], samples)
    assert max(b - a for a, b in zip(times, times[1:])) <= 1000                # no gap while still
    assert not any(ev["kind"] == "bus" and ev["dev"] == ringemu.VC30 and ev["t"] >= 4000 for ev in e.trace)    # no optical request
    stops = [ev["t"] for ev in e.trace if ev["text"].startswith(READ_TIMER)]
    assert stops and 64000 < stops[-1] < 72000                                 # back to tap-wait after a1 16
    assert e.uc.mem_read(full.RAW_MODE - 1, 4) == bytes(4) and e.uc.mem_read(ACTIVE, 1)[0] == 0


def test_without_the_veto_a_still_ring_stops_sampling(built):
    # What the veto is for: a still ring in the stock raw mode (a1 04, not vetoed) goes back to tap-wait and the samples stop.
    e = run(CA, [(4000, bytes([0xA1, 4]))], 40000, lambda e: setattr(e, "still", True))
    times = [ev["t"] for ev in e.trace if ev["kind"] == "ble_tx" and ev["data"][:4] == "a114"]
    assert e.uc.mem_read(full.RAW_MODE, 1)[0] == 4 and (not times or times[-1] < 30000)


def dropped_link(cmd):
    """A still ring, the command at 4 s after a motion interrupt, the phone leaves at 8 s -> (emu, read-timer stops)."""
    e = run(CA, [(4000, cmd)], 20000, lambda e: (setattr(e, "still", True), e.hw.update(
        motion=at(3500, lambda: e.raise_pin(22)), leave=at(8000, e.ble_disconnect))))
    assert any(ev["kind"] == "ble_tx" and ev["data"][:4] == "a114" and ev["t"] < 8000 for ev in e.trace)
    return e, [ev["t"] for ev in e.trace if ev["text"].startswith(READ_TIMER)]


def test_motion_only_stream_ends_when_the_phone_leaves(built):
    e, stops = dropped_link(ON)                         # FW11
    assert e.uc.mem_read(full.RAW_MODE, 1)[0] == 0 and e.uc.mem_read(ACTIVE, 1)[0] == 0    # mode cleared, tap-wait
    assert stops and 8000 < stops[-1] < 18000, stops


def test_raw_stream_mode_survives_the_phone_leaving(built):
    assert dropped_link(bytes([0xA1, 4]))[0].uc.mem_read(full.RAW_MODE, 1)[0] == 4


def test_double_taps_in_a_real_recording(built):
    # FW6, the RY02 test and its recording (testdata/taps.csv, made on the RY02 ring: the thresholds are the RY02's).
    rows = [r for r in csv.reader((ringemu.HERE / "testdata" / "taps.csv").open()) if r and r[0].isdigit()]
    def setup(e):
        e.recording = [(0, 0, 1000)]
        def start(): e.recording = [tuple(int(v) for v in r[2:5]) for r in rows]
        e.hw["rec"] = at(4000, start)
    e = run(CA, [(3000, bytes([0xA1, 9])), (4000, ON)], 4000 + len(rows) * 40, setup)     # a1 09 only goes ring -> phone
    assert e.notified[0] == ca1.A1FF and len(a1(e, 0xFF)) == 1
    # Sample numbers count from the first one that is the recording's: the chip samples on in time, read or not.
    y = [v for n in a1(e, 0x14) for v in struct.unpack_from("<%dh" % (n[2] // 2), n, 3)[1::3]]
    sent, taps = -next(i for i, v in enumerate(y) if v >> 6 != 0), []       # first sample of the batch each a1 09 was found in
    for n in e.notified:
        if n[:2] == SAMPLES: sent += n[2] // 6
        if n[:2] == bytes([0xA1, 9]): taps.append((sent, n[2]))
    assert [c for _, c in taps] == list(range(1, len(taps) + 1))
    where = [i for i, _ in taps]
    early = [i for i in where if i <= 440]
    assert len(early) == 8 and all(i <= t < i + 32 for i, t in zip(early, (122, 242, 278, 308, 329, 366, 397, 435))), where     # 329: where the scan's rule has it (the RY02 test's 319 is the tap before)
    assert not [i for i in where if 540 <= i <= 720] and len(where) <= 22, where


def crash_task(e, pc=0x10000000, sp=0x215F00, lr=0, regs=(0x11, 0x22, 0x33, 0x44), more=()):
    """A task jumps to where nothing is (or loads from there), its stack in the chip's RAM: a HardFault from thread mode."""
    e.uc.mem_write(patch_fw.CURRENT_TCB, struct.pack("<I", 0x20F000))
    e.spawn("crash", pc, regs)
    e.tasks[-1].ctx.update({ringemu.UC_ARM_REG_SP: sp, ringemu.UC_ARM_REG_LR: lr, **dict(more)})


def records(e):
    got = a1(e, 0x11)
    assert [n[2] for n in got] == list(range(6)) * (len(got) // 6)
    data = [b"".join(n[3:15] for n in got[i:i + 6]) for i in range(0, len(got), 6)]
    return data, [struct.unpack("<18I", d) for d in data]


def crashing(cmds, ms, setup):
    """As ca1.run, for runs where the ring is meant to fault and restart."""
    e = ringemu.Emu(quiet_mem=True, trace=True, image=CA, kernel="model")
    for t, c in cmds: e.command(t, c)
    setup(e)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(ms)
    assert all(sum(n[:15]) & 0xFF == n[15] for n in e.notified)
    return e


@stock_tests.model_kernel
def test_crash_record_is_written_and_lost_with_the_restart(built):
    # FW16, the RY02 test: boot count, a fault's record, a1 11 01 wipes it, a WDG_SystemReset's record (08: stock restart).
    # RAM is lost with every reset: a1 11 then always reports boot 1 and no record.
    A11, kept = bytes([0xA1, 0x11]), []
    e = crashing([(3000, A11), (11000, A11), (12000, A11 + b"\x01"), (13000, bytes([8])), (21000, A11), (21500, VERSION)], 23000,
                 lambda e: (e.hw.update(crash=at(4000, lambda: crash_task(e))), kept.append(stock_tests.before_resets(e, full.REC, 60))))
    assert e.resets == 2                                # the fault (its spin ended by the watchdog), 08
    data, (first, fault, cleared, reset) = records(e)
    assert first[:2] == fault[:2] == cleared[:2] == reset[:2] == (1, e.hardfault_vec)      # the stock handler kept
    assert not any(first[3:] + fault[3:] + cleared[3:] + reset[3:]) and "no record" in ringprobe.decode(data[1])
    if e.rom: assert [first[2], fault[2], reset[2]] == [stock_reason(), 1, 0xD3]         # reset_reason_get(): the watchdog, then 08
    fault, reset = (struct.unpack("<15I", r) for r in kept[0])
    hang = next(ev["t"] for ev in e.trace if ev["text"].startswith("HANG (HardFault: b ."))
    assert 4000 <= hang < next(ev["t"] for ev in e.trace if ev["text"].startswith("CHIP RESET #1")) <= hang + ringemu.WDG_TIMEOUT_MS
    assert fault[:4] == (patch_fw.REC_MAGIC, 1, 1, 0x20F000)                              # a HardFault in boot 1
    assert fault[4:8] == (0x11, 0x22, 0x33, 0x44) and fault[10:12] == (0x10000000, 1 << 24) and fault[12:14] == (0x215F00 - 32, 0xFFFFFFFD)
    wdg = next(ev["text"] for ev in e.trace if ev["text"].startswith("WDG_SystemReset(") and ev["t"] >= 13000)
    assert reset[:3] == (patch_fw.REC_MAGIC, 2, 1)                                        # a reset the image asked for
    assert [reset[4], reset[5]] == [int(x, 16) for x in wdg[16:-1].split(", ")[:2]]
    assert e.notified[-1][:15] == b"\x933.10.22_" + TAG


def stock_reason():
    """reset_reason_get() on a ring that has not restarted, as the emulator's ROM RAM starts."""
    e = run(CA, [], 1000)
    with contextlib.redirect_stdout(io.StringIO()):
        return e.call(patch_fw.RESET_REASON_GET | 1)


CODE, LOAD, FRAME_MSP = stock_tests.CODE, stock_tests.LOAD, stock_tests.FRAME_MSP
WORDS = {"pc": 0x10001234, "lr": 0x0826ABCD, "sp": 0x215F00 - 32, "exc": 0xFFFFFFFD, "tcb": 0x20F000, "r4": 0x44444444,
         "r11": 0xBBBBBBBB, "xpsr": 1 << 24, "dead": patch_fw.UNREADABLE | 0x1234, "ldr": LOAD | 0xBF00 << 16,
         "before": 0xBF00BF00, "bad": patch_fw.BAD_FRAME, "zero": 0}


@stock_tests.model_kernel
@pytest.mark.parametrize("sel, name", [(0, "pc"), (1, "lr"), (8, "sp"), (9, "exc"), (10, "tcb"), (13, "r4"), (20, "r11"),
                                       (7, "xpsr"), (12, "dead"), (12, "ldr"), (11, "before"), (99, "pc"), (0, "bad"),
                                       (8, 0x23F000 - 32), (0, "msp"), (8, "msp"), (15, "zero")])
def test_fault_hook_leaves_the_selected_word_in_the_latch(built, sel, name):
    # FW16g, the RY02 test: a1 13 picks the word; a fault (thread mode on PSP, or the handler entered on MSP with a
    # hand-made frame); the hook records and spins, the watchdog resets the chip, a1 12 after the boot reads pc = the
    # spin, lr = the word; the selector is 0 again.  The hook never faults itself.
    spin = full.FAULT_SPIN
    msp = name == "msp"
    expect = (0x08266789 if sel == 0 else FRAME_MSP) if msp else WORDS.get(name, name)
    sp = 0x23F000 if name in ("bad", 0x23F000 - 32) else 0x215F00       # emulator RAM, past the chip's 88 KB
    def crash(e):
        e.uc.mem_write(CODE - 4, struct.pack("<4H", 0xBF00, 0xBF00, LOAD, 0xBF00))        # nop, nop, ldr, nop
        if not msp:
            return crash_task(e, CODE if name in ("ldr", "before") else WORDS["pc"], sp, WORDS["lr"], (0x11, 0x30000000, 0x33, 0x44),
                              {ringemu.UC_ARM_REG_R4: 0x44444444, ringemu.UC_ARM_REG_R11: 0xBBBBBBBB}.items())
        e.uc.mem_write(patch_fw.CURRENT_TCB, struct.pack("<I", 0x20F000))
        e.uc.mem_write(FRAME_MSP, struct.pack("<8I", 1, 2, 3, 4, 12, 0x0826ABCD, 0x08266789, 1 << 24))
        e.spawn("HardFault", e.r32(0x20000C))           # entry as for a fault in handler mode: frame on MSP, lr = 0xFFFFFFF1
        e.tasks[-1].ctx.update({ringemu.UC_ARM_REG_SP: FRAME_MSP, ringemu.UC_ARM_REG_LR: 0xFFFFFFF1})
    A13 = bytes([0xA1, 0x13])
    cmds = [(3000, A13 + bytes([sel])), (3200, A13 + b"\xff"), (9000, A13 + b"\xff")]
    cmds += [(9200 + 200 * i, bytes([0xA1, 0x12]) + struct.pack("<HB", r, k)) for i, (r, k) in enumerate(((0x1C0, 6), (0x1CC, 6), (0x14, 1)))]
    kept = []
    e = crashing(cmds, 10500, lambda e: (e.hw.update(crash=at(4000, lambda: crash(e))), kept.append(stock_tests.before_resets(e, full.REC, 60))))
    hang = next(ev["t"] for ev in e.trace if ev["text"].startswith("HANG (HardFault: b ."))
    assert e.resets == 1 and hang < next(ev["t"] for ev in e.trace if ev["text"].startswith("CHIP RESET #1")) <= hang + ringemu.WDG_TIMEOUT_MS
    assert sum(ev["text"].startswith("CRASH") for ev in e.trace) == (0 if msp else 1)       # no second fault
    assert [n[2] for n in a1(e, 0x13)] == [sel, sel, 0]
    assert stock_tests.latch(e) == ((spin + 2, 0xFFFFFFFD) if expect == 0 else (spin, expect)), [hex(v) for v in stock_tests.latch(e)]
    rec = struct.unpack("<15I", kept[0][0])
    assert rec[:2] == (patch_fw.REC_MAGIC, 1) and rec[13] == (0xFFFFFFF1 if msp else 0xFFFFFFFD)
    v = {}
    for n, reg in zip(a1(e, 0x12), (0x1C0, 0x1CC, 0x14)): v.update(zip(range(reg, reg + 2 * n[2], 2), struct.unpack_from(f"<{n[2]}H", n, 3)))
    assert f"HardFault, word <selector name unknown after reset> = {expect:#010x}" in ringprobe.decode_aon(v)
    assert not any(ev["text"].startswith("WDG_Config(0x1, 0x0, 0x0") and ev["t"] > hang for ev in e.trace)   # no self-test


def test_patched_normal_run_kicks_as_stock(built):
    # The RY02 test: 60 s with two live measurements: no restart, no fault, the watchdog kicked as on stock, the same
    # packets; a1 11 answers 6 packets with no record; the selector reads 0.
    ringemu.PULSE_BPM = 60
    cmds = [(3000, bytes([0x69, 1])), (40000, bytes([0x69, 1]))]
    rest = lambda e: setattr(e, "still", True)          # motion is mixed into the pulse
    stock = run(STOCK, cmds, 61000, rest)
    e = run(CA, cmds + [(60000, bytes([0xA1, 0x11])), (60200, bytes([0xA1, 0x13, 0xFF]))], 61000, rest)
    readings = [n[3] for n in e.notified if n[:2] == b"\x69\x01" and n[3]]
    assert readings and all(abs(r - 60) <= 2 for r in readings), readings
    assert not any(ev["text"].startswith(("HANG", "FAULT")) for ev in e.trace)
    assert [n for n in e.notified if n[0] != 0xA1] == stock.notified and len(e.notified) == len(stock.notified) + 7
    assert stock.stats["WDG_Restart"] >= 28 and e.stats["WDG_Restart"] == stock.stats["WDG_Restart"]
    assert records(e)[1][0][0] == 1 and not any(records(e)[1][0][3:]) and [n[2] for n in a1(e, 0x13)] == [0]


def update(start, steps, ms, setup=lambda e: None, faults=0):
    """A ring on the image `start`; steps: (ms, image) updates and (ms, bytes) commands (as ca1.update, which starts on
    stock only and allows no fault).  Returns the emulator and every value the staged image's ctrl_flag took."""
    e = ringemu.Emu(quiet_mem=True, trace=True, image=start, kernel="model")
    flags = []
    def probe():
        v = struct.unpack("<H", e.uc.mem_read(ringemu.OTA_TMP_RT09 + 2, 2))[0]
        if flags[-1:] != [v]: flags.append(v)
    e.hw["probe"] = {"at": 2900, "interval": 50, "fire": probe, "keep": True}
    for t, x in steps:
        if len(x) < 100: e.command(t, x)
        else: e.hw[f"update{t}"] = at(t - 500, lambda t=t, x=x: e.ota_start(t, x))
    setup(e)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(ms)
    assert sum(ev["text"].startswith("CRASH") for ev in e.trace) == faults
    return e, flags


INSTALLED = [0x0981, 0x0901, 0x0801]        # staged "not ready", the ROM's check passed and the firmware marked it, the reset used it
words = lambda e: [n for n in e.notified if any(n[1:15])]       # 93 also sends an empty packet first, as stock


def test_update_installs_the_built_image_the_vendors_way_and_stock_again(built):
    stock = STOCK.read_bytes()
    e, flags = update(STOCK, [(3000, built), (14000, VERSION), (14200, ON), (15200, OFF), (17000, stock), (28000, VERSION), (28200, ON)],
                      30000, lambda e: setattr(e, "still", True))
    assert e.resets == 2 and e.ota["state"] == 5 and flags == [0xFFFF] + INSTALLED * 2
    got = words(e)
    assert got[0][:15] == b"\x933.10.22_" + TAG and got[1] == ringprobe.pkt(ON) and got[-3] == ringprobe.pkt(OFF)
    assert all(n[:2] == SAMPLES for n in got[2:-3]) and len(got) > 10                   # the patch ran
    assert got[-2][:15] == b"\x933.10.22_260420" and got[-1] == ca1.A1FF                # the way back: stock again
    app = bytes(e.uc.mem_read(ca1.BASE, len(stock) - ca1.WRAP))
    assert app[2:4] == b"\x01\x09" and app[:2] + app[4:] == stock[ca1.WRAP:ca1.WRAP + 2] + stock[ca1.WRAP + 4:]


def test_update_installs_the_built_image_over_ca0001(built):
    e, flags = update(ca1.CA, [(2500, VERSION), (3000, built), (14000, VERSION), (14200, bytes([0xA1, 0x11]))], 16000)
    assert e.resets == 1 and e.ota["state"] == 5 and flags == [0xFFFF] + INSTALLED
    got = words(e)
    assert got[0][:15] == b"\x933.10.22_ca0001" and got[1][:15] == b"\x933.10.22_" + TAG and [n[2] for n in a1(e, 0x11)] == list(range(6))
    assert bytes(e.uc.mem_read(ca1.BASE + 4, len(built) - ca1.WRAP - 4)) == built[ca1.WRAP + 4:]


def test_damaged_image_is_not_installed(built):
    for start, name in ((STOCK, b"260420"), (ca1.CA, b"ca0001")):
        e, flags = update(start, [(3000, ca1.flip(built)), (14000, VERSION)], 16000)
        assert e.resets == 1 and e.ota["state"] == 5 and flags == [0xFFFF, 0x0981]
        assert words(e)[0][:15] == b"\x933.10.22_" + name


def test_the_built_image_takes_the_older_stock_build(built):
    # The way back that has a real-world record: 3.10.21 sent to a ring running ca0002.  The patched image stages it,
    # the ROM's check passes, the image marks it ready, the reset installs it.  What 3.10.21 does afterwards is the
    # emulator running an image nobody mapped: it boots and answers the version command here, no more is claimed.
    older = OLDER.read_bytes()
    e, flags = update(CA, [(3000, older), (14000, VERSION)], 16000)
    assert e.resets == 1 and e.ota["state"] == 5 and flags == [0xFFFF] + INSTALLED
    app = bytes(e.uc.mem_read(ca1.BASE, len(older) - ca1.WRAP))
    assert app[2:4] == b"\x01\x09" and app[:2] + app[4:] == older[ca1.WRAP:ca1.WRAP + 2] + older[ca1.WRAP + 4:]
    assert words(e)[0][:15] == b"\x933.10.21_251107"


@stock_tests.model_kernel
def test_after_a_fault_the_ring_restarts_answers_and_takes_an_update(built):
    # The first pass condition: whatever happened, the ring comes back, the phone connects, commands are answered and
    # the next update installs.  The fault is the fault hook's own path (a task faults, the hook spins, the watchdog).
    # a1 15 comes 3 s after the restart: in the first 1.7 s after any boot the firmware's own first read tick ends the
    # sampling it started (not the "still" decision, so not vetoed) and a stream asked for by then never starts.
    stock = STOCK.read_bytes()
    e, flags = update(CA, [(9000, VERSION), (9200, bytes([0xA1, 0x11])), (11000, ON), (12000, OFF), (13000, stock), (24000, VERSION)],
                      26000, lambda e: e.hw.update(crash=at(4000, lambda: crash_task(e))), faults=1)
    assert e.resets == 2 and e.ota["state"] == 5 and flags == [0xFFFF] + INSTALLED
    assert any(ev["text"].startswith("HANG (HardFault: b .") for ev in e.trace)
    got = words(e)
    assert got[0][:15] == b"\x933.10.22_" + TAG and got[-1][:15] == b"\x933.10.22_260420"
    rec = records(e)[1][0]
    assert rec[0] == 1 and not any(rec[3:])                 # the record went with the RAM; the latch has the pc (test above)
    assert ringprobe.pkt(ON) in got and ringprobe.pkt(OFF) in got and len(a1(e, 0x14)) > 10     # and it streams


# ---- ca0003: the motion log (FW8).  The RY02's tests (test_ringemu.py) with the R09's area, 32 pages, and the image's own
# minute tick: the clock is set to 06:00:00 at 2 s, so the ticks come at 62 s and every 60 s after.
CA3 = IMAGE[3]
AREA, AREA_END, SIX = full.AREA, 0x880000, 790668000       # SIX: cmdmap.SET_TIME
LOG0D, LOG0E = bytes([0xA1, 0x0D]), bytes([0xA1, 0x0E])
WIPE = LOG0E + b"WIPE"
STILL_MINUTE, log_page, fetch = stock_tests.STILL_MINUTE, stock_tests.log_page, stock_tests.fetch
in_area = lambda op: AREA <= op[2] < AREA_END
count = lambda page: next((i for i in range(62) if page[8 + 4 * i:12 + 4 * i] == b"\xff" * 4), 62)
status = lambda n: struct.unpack("<IIB", n[2:11])           # a1 0e: oldest seq, next seq, state


@pytest.fixture(scope="module")
def ca3():
    out = full.patch(STOCK.read_bytes(), 3)
    CA3.write_bytes(out)
    return out


def watch_flash(e):
    """e.ops: every write and erase the image asks the ROM's flash functions for, as (ms, kind, address, length)."""
    e.ops = []
    for name, op in (("rom_flash_write_locked", lambda: ("write", e.arg(0), e.arg(1))),
                     ("rom_flash_auto_write_locked", lambda: ("write", e.arg(0), 4)),
                     ("rom_flash_erase_locked", lambda: ("erase", e.arg(1) & ~0xFFF, 0x1000))):
        setattr(e, name, lambda op=op, f=getattr(e, name): (e.ops.append((e.now, *op())), f())[1])


def log_ring(cmds=(), pages=None, image=CA3):
    """A still ring (tap-wait all along: no samples, the closer alone runs), the clock set at 2 s, pages preloaded into
    the log area -> emu, not booted."""
    e = ringemu.Emu(quiet_mem=True, trace=True, image=image, kernel="model")
    e.still = True
    for p, page in (pages or {}).items(): e.uc.mem_write(AREA + 256 * p, page)
    e.command(2000, cmdmap.SET_TIME)
    for t, c in cmds: e.command(t, c)
    watch_flash(e)
    return e


def go(e, ms, resets=0):
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(ms)
    assert e.resets == resets and not e.hung and not any(ev["text"].startswith(("CRASH", "HANG")) for ev in e.trace)
    assert all(sum(n[:15]) & 0xFF == n[15] for n in e.notified)
    return e


@stock_tests.model_kernel
def test_motion_log_builds_a_record_every_minute(ca3):
    # FW8b, the RY02 test: an hour of scripted motion, a1 15 / 16 for a stretch of tap-wait; each minute's record read
    # back with a1 10 and compared with MotionLog fed the exact batches and closes the firmware ran.
    e = ringemu.Emu(quiet_mem=True, trace=True, image=CA3, kernel="model")
    flat, side = [(0, 0, 1000)], [(-1000, 0, 0)]
    down, ahead = [(0, -1000, 0), (0, -200, 0)], [(1000, 0, 0), (200, 0, 0)]      # |a| 125 / 25 steps: never still
    plan = {0: flat, 10: down, 20: None, 25: flat, 30: flat, 40: side, 50: ahead}  # from minute: pattern (None: the fake spin)
    for r in range(25, 30): plan[r], plan[r + 0.5] = flat, down                     # mixed: half flat, half down
    for m, rec in plan.items(): e.hw[f"rec{m}"] = at(int(m * 60000) + 2001, lambda rec=rec: setattr(e, "recording", rec))
    e.command(2000, cmdmap.SET_TIME)
    e.command(12000, ON)
    e.command(30 * 60000 + 20000, OFF)                                              # minutes 32..40: tap-wait
    e.command(40 * 60000 + 3000, ON)
    for r in range(1, 61): e.command(r * 60000 + 2500, bytes([0xA1, 0x10]) + struct.pack("<IB", full.LOG + 0x50, 8))
    events = []
    def batch(uc, a, size, _):
        sp, n = e.r(ringemu.UC_ARM_REG_SP), e.r(ringemu.UC_ARM_REG_R4)
        raw = struct.unpack(f"<{n // 2}h", e.uc.mem_read(sp + 0x11, n))
        events.append(("batch", [tuple(c >> 6 for c in raw[i:i + 3]) for i in range(0, len(raw), 3)]))
    e.uc.hook_add(ringemu.UC_HOOK_CODE, batch, begin=full.HOOK, end=full.HOOK)
    after_close = full.CLOCK_CALL + 4
    e.uc.hook_add(ringemu.UC_HOOK_CODE, lambda uc, a, size, _: events.append(("close", e.r32(full.CLOCK))), begin=after_close, end=after_close)
    go(e, 60 * 60000 + 3000)
    ref, want = stock_tests.MotionLog(), []
    for kind, arg in events:
        if kind == "batch": ref.batch(arg)
        elif (rec := ref.close(arg)): want.append(rec)
    assert [t for t, _ in want] == [SIX + 60 * i for i in range(60)]
    got = [struct.unpack("<II", n[3:11])[::-1] for n in e.notified if n[:3] == bytes([0xA1, 0x10, 8])]
    assert got == want                                                              # 60 records, each read after its close
    rec = {i + 1: r for i, (_, r) in enumerate(want)}
    field = lambda r, lo, bits: rec[r] >> lo & (1 << bits) - 1
    # Record r is minute r - 1 of the plan (the tick comes 1 ms before the plan's change).  Not as on the RY02: this
    # image's batches give 59 or 60 full seconds of samples a minute, so "sampled" is 59 or 60 and a moving minute's
    # "still" 1 or 0.
    still, sampled, rest = (lambda r: field(r, 0, 6)), (lambda r: field(r, 6, 6)), (lambda r: rec[r] >> 12)
    assert all(sampled(r) in (59, 60) for r in (*range(2, 31), *range(41, 61)))
    for r in range(2, 11): assert (still(r), rest(r)) == (60, 4)                  # flat: still, +z, no jerk, no level
    for r in range(42, 51): assert (still(r), rest(r)) == (60, 1)                 # on its side: -x
    for r in range(32, 41): assert rec[r] == STILL_MINUTE                         # tap-wait: no samples
    # 1000 and 200 mg in turn, in 7.8 mg steps (14 bits, 0.488 mg a step, cut to 10): -128 / -26 along -y, 128 / 25 along x.
    # Jerk 1500 pairs x 102 (103) x 348 >> 20 = 50 (51); the level comes out the same.
    # From the second minute of each: the first batch of the first one still holds samples taken before the change.
    for r, axis, v in [*((r, 3, 50) for r in range(12, 21)), *((r, 0, 51) for r in range(52, 61))]:
        assert (still(r), rest(r)) == (60 - sampled(r), axis | v << 4 | v << 12), (r, hex(rec[r]))
    assert all(20 <= still(r) <= 40 for r in range(26, 31))                       # half still
    assert 40 <= sampled(1) < 60 and 15 <= sampled(31) < 40                       # partly sampled: a1 15 at 12 s, a1 16 at 30:20
    stored = bytes(e.uc.mem_read(AREA, 256))                                        # and the same 60 in flash, one page
    assert stored == log_page(0, SIX, [r for _, r in want]) + b"\xff" * 8


def test_motion_log_survives_a_reset_and_a_gap_starts_a_page(ca3):
    # FW8c, the RY02 test: 20 records, a chip reset (08: the boot starts a new page; the clock is kept through it), the
    # clock set to 06:30, then to 08:00: four pages, seqs running on; a1 0e right after the reset sees the 20 in flash.
    e = log_ring(cmds=[(1230000, bytes([0x08])), (1245000, LOG0E), (1300000, stock_tests.set_time(6, 30)),
                       (2450000, stock_tests.set_time(8, 0))])
    got, heads = fetch(e, 51 * 60000)
    go(e, 53 * 60000, resets=1)
    assert not [op for op in e.ops if op[1] == "erase" and in_area(op)]
    assert status(a1(e, 0x0E)[0]) == (0, 20, 0)                                 # oldest 0, next 20, logging
    pages = [bytes(e.uc.mem_read(AREA + 256 * p, 256)) for p in range(full.PAGES)]
    kept = [(int.from_bytes(pg[1:4], "little"), struct.unpack_from("<I", pg, 4)[0], count(pg)) for pg in pages[:4]]
    assert kept == [(0, SIX, 20), (20, SIX + 1200, 2), (22, SIX + 1800, 20), (42, SIX + 7200, 12)]
    assert all(pg[0] == 0x4D and pg[8 + 4 * n:] == b"\xff" * (248 - 4 * n) for pg, (_, _, n) in zip(pages, kept))
    assert all(pg == b"\xff" * 256 for pg in pages[4:])
    want = [(s0 + i, t0 + 60 * i, STILL_MINUTE) for s0, t0, n in kept for i in range(n)]
    assert len(got) >= 50 and got == want[:len(got)]                            # fetched from 51 min: page 3 still growing
    assert [h[:2] for h in heads] == [(0, 0), (20, 20), (22, 22), (42, 42), (len(got), len(got))]   # a page per request
    assert heads[-1][2:] == (0, 0)                                              # from = next: n = 0


def quiet_hours(image, cmds=(), pages=None, ms=80 * 60000):
    e = log_ring(cmds, pages, image)
    return e, go(e, ms)


def test_motion_log_wraps_keeping_the_newest_and_leaves_the_stock_flash_alone(ca3):
    # FW8c, the RY02 test on 32 pages: pages 0..30 preloaded full (seq 0..1921, as 31 x 62 minutes before 06:00); the
    # firmware fills page 31, then page 0 erases sector 0 once.  The phone fetches everything from 0: the oldest 16 pages
    # are gone, the rest comes back in one seq run.  Flash safety: every write and erase outside the log area is the stock
    # run's, and the settings and history area 0x872000..0x87E000 ends byte-identical to it.
    base = SIX - 60 * 31 * 62
    rec = lambda s: s * 2654435761 & 0x7FFF7FFF                                 # any record but blank; bit 15 is never set
    pages = {p: log_page(62 * p, base + 60 * 62 * p, [rec(62 * p + i) for i in range(62)]) for p in range(31)}
    e = log_ring([(30 * 60000, LOG0E), (75 * 60000, LOG0E), (75 * 60000 + 500, LOG0D + struct.pack("<I", 1000)),
                  (75 * 60000 + 1000, LOG0D + struct.pack("<I", 99999))], pages)
    got, heads = fetch(e, 76 * 60000)
    go(e, 80 * 60000)
    stock = go(log_ring(image=STOCK), 80 * 60000)
    ours = [op for op in e.ops if in_area(op)]
    assert [op[1:] for op in e.ops if not in_area(op)] == [op[1:] for op in stock.ops] and stock.ops
    assert [op[2:] for op in ours if op[1] == "erase"] == [(AREA, 0x1000)]      # sector 0, once
    assert all(op[3] in (4, 12) and op[2] + op[3] <= AREA_END for op in ours if op[1] == "write") and len(ours) >= 77
    history = lambda emu: bytes(emu.uc.mem_read(0x872000, AREA - 0x872000))
    assert history(e) == history(stock) and history(e) != b"\xff" * (AREA - 0x872000)
    assert bytes(stock.uc.mem_read(AREA, 0x2000)) == b"\xff" * 0x2000           # stock leaves the log area blank
    assert status(a1(e, 0x0E)[0]) == (0, 31 * 62 + 29, 0)                       # before the wrap: 29 records in page 31
    oldest, nxt, state = status(a1(e, 0x0E)[1])                                 # after: the oldest seq jumped by 16 pages
    assert oldest == 16 * 62 and state == 0 and 31 * 62 + 62 < nxt < 31 * 62 + 62 + 16
    tx = a1(e, 0x0D)
    assert tx[0][2:12] == bytes([0x80]) + struct.pack("<IIB", 1000, base + 60 * 1000, 62 - 8)  # from inside page 16
    assert [n[2] for n in tx[1:19]] == [3] * 18 and tx[1][3:7] == struct.pack("<I", rec(1000))
    assert tx[19][2:12] == bytes([0x80]) + struct.pack("<IIB", 99999, 0, 0)     # from >= next: n = 0
    assert [s for s, t, r in got] == list(range(oldest, len(got) + oldest)) and got[-1][0] >= nxt - 1
    assert heads[0][:2] == (0, oldest)                                          # from older than kept: the oldest record
    assert got[:15 * 62] == [(s, base + 60 * s, rec(s)) for s in range(oldest, 31 * 62)]
    new = got[15 * 62:]
    assert all(r == STILL_MINUTE for s, t, r in new) and [t for s, t, r in new] == [SIX + 60 * i for i in range(len(new))]
    assert len(got) >= 992                                                      # 16 pages: what the area always holds
    assert bytes(e.uc.mem_read(AREA, 4)) == bytes([0x4D]) + (31 * 62 + 62).to_bytes(3, "little")
    assert bytes(e.uc.mem_read(AREA + 256, 0xF00)) == b"\xff" * 0xF00           # rest of sector 0 erased


def test_motion_log_answers_busy_while_the_send_ring_is_full(ca3):
    # FW8c, the RY02 test: one full page; the link takes no notification from 10 s to 13 s.  The first a1 0d queues its
    # 22 packets, the second finds them waiting and answers busy; both go out in order once the link takes them again.
    t0 = SIX - 3720
    e = log_ring([(10000, LOG0D + bytes(4)), (11000, LOG0D + bytes(4))], {0: log_page(0, t0, list(range(1, 63)))})
    stock_call = e.rom_SystemCall_Stack
    def blocked():
        if e.arg(0) == 0x3108 and 9500 < e.now < 13000:
            e.uc.mem_write(e.arg(7), bytes(1))
            return 0
        return stock_call()
    e.rom_SystemCall_Stack = blocked
    # the stack's "send data complete": 0x82DB7E, the RY02's 0x82A5CE (the routine before QUEUE_PACKET), sends on
    e.hw["credits"] = {"at": 13000, "interval": 500, "fire": lambda: e.spawn("ble:done", 0x82DB7E | 1), "keep": True}
    go(e, 16000)
    tx = a1(e, 0x0D)
    assert [n[2] for n in tx] == [0x80] + [3] * 20 + [2, 0xFE]
    assert tx[0][3:12] == struct.pack("<IIB", 0, t0, 62)
    assert b"".join(n[3:3 + 4 * n[2]] for n in tx[1:-1]) == struct.pack("<62I", *range(1, 63))
    assert not e.ops or min(op[0] for op in e.ops) < 100                        # reading writes nothing (boot: stock's erases)


def test_the_half_hour_temperature_still_stores_while_the_log_is_in_use(ca3, monkeypatch):
    # The stock test's scenario over two slots (13:30 and 14:00, worn), on stock and on ca0003 with the log storing every
    # minute and the phone reading it: the same day record, the same writes and erases outside the log area, the same
    # bytes in 0x872000..0x87E000 (the temperature sector 0x87D000 among them), and in the log area only our writes.
    ms = 33_500 + 1_800_000 + 30_000
    def scenario(image):
        monkeypatch.setattr(stock_tests, "R09", image)
        box = []
        def setup(e):
            watch_flash(e)
            e.command(ms - 12000, LOG0E)
            box.extend(fetch(e, ms - 10000))
        e, day = stock_tests.r09_half_hour(33.0, ms, setup)
        assert e.resets == 0 and not e.hung
        return e, day, box
    (stock, day0, _), (e, day, (got, heads)) = scenario(STOCK), scenario(CA3)
    assert day == day0 and len(day) == 56 and day[8 + 27] == 0xA6 and day[8 + 28] == 0xA6
    rest = lambda emu: [n for n in emu.notified if n[0] != 0xA1]                # a1: ours answers, stock says a1 ff
    assert rest(e) == rest(stock) and len(rest(e)) >= 4
    assert [op[1:] for op in e.ops if not in_area(op)] == [op[1:] for op in stock.ops]
    assert any(0x87D000 <= op[2] < AREA for op in stock.ops)                    # the temperature sector was written
    low = lambda emu: bytes(emu.uc.mem_read(0x872000, AREA - 0x872000))
    assert low(e) == low(stock) and low(e)[0xB000:] != b"\xff" * 0x1000
    ours = [op for op in e.ops if in_area(op)]                                  # a write a record: page 0 holds the
    assert all(op[1] == "write" and op[2] < AREA + 512 for op in ours) and len(ours) == 31     # 30 s to 13:30, page 1 the minutes
    assert bytes(stock.uc.mem_read(AREA, 0x2000)) == b"\xff" * 0x2000
    half = struct.unpack("<I", e.uc.mem_read(AREA + 256 + 4, 4))[0]
    assert status(a1(e, 0x0E)[0]) == (0, 31, 0) and half % 1800 == 0
    assert [(s, t) for s, t, _ in got] == [(0, half - 30)] + [(i + 1, half + 60 * i) for i in range(30)]


RND = random.Random(9)
noise = lambda n: bytes(RND.randrange(256) for _ in range(n))
FILLS = {
    "random": noise(0x2000),
    "zeros": bytes(0x2000),
    "a page header, then garbage": log_page(7, SIX - 3600, []) + noise(0x2000 - 8),
    "the RY02 test's 16 foreign bytes": bytes(range(1, 17)) + b"\xff" * (0x2000 - 16),
    "a header on every page, garbage records": b"".join(log_page(62 * p, SIX - 600000 + 3720 * p, []) + noise(248) for p in range(32)),
    "one good page, the next one dirty past its first word": (log_page(0, SIX - 7200, [STILL_MINUTE] * 62) + b"\xff" * 16 + b"\x12").ljust(0x2000, b"\xff"),
    "a page of ours with a hole in it": (log_page(0, SIX - 7200, [STILL_MINUTE]) + b"\xff" * 4 + struct.pack("<I", STILL_MINUTE)).ljust(0x2000, b"\xff"),
}


@pytest.mark.parametrize("name", FILLS)
def test_a_log_area_that_is_not_blank_or_ours_is_left_alone_until_wiped(ca3, name):
    # Not on the RY02 (STORE's CHECK, a1 0e "WIPE").  Whatever 0x87E000..0x880000 holds at the first boot: the ring
    # boots, answers, streams, takes an update; the first store reads the area, finds it neither blank nor ours, and the
    # log stops (state 1) with no write and no erase; a1 0d answers what a scan of the bytes gives, in bounded packets.
    # a1 0e "WIPE" erases the two sectors, and the log runs from seq 0.
    fill, seen = FILLS[name], []
    def setup(e):
        e.still = True
        e.uc.mem_write(AREA, fill)
        watch_flash(e)
        e.hw["seen"] = at(219000, lambda: seen.append(bytes(e.uc.mem_read(AREA, 0x2000))))
    stock = STOCK.read_bytes()
    e, flags = update(CA3, [(2000, cmdmap.SET_TIME), (30000, LOG0E), (200000, LOG0E), (201000, LOG0D + bytes(4)), (202000, LOG0D + b"\x07\0\0\0"),
                            (205000, ON), (215000, OFF), (220000, WIPE), (370000, LOG0E), (371000, LOG0D + bytes(4)),
                            (380000, stock), (392000, VERSION)], 395000, setup)
    assert e.resets == 1 and e.ota["state"] == 5 and flags == [0xFFFF] + INSTALLED and not e.hung
    assert not any(ev["text"].startswith("HANG") for ev in e.trace) and words(e)[-1][:15] == b"\x933.10.22_260420"
    assert seen == [fill] and not [op for op in e.ops if in_area(op) and op[0] < 220000]
    first, stopped, wiped, running = (status(n) for n in a1(e, 0x0E))
    assert first[2] == 0 and stopped[2] == 1                    # state 0 until the first store after a boot looks
    assert wiped == (0, 0, 0) and running == (0, 3, 0)          # the ticks at 242, 302 and 362 s close 06:03, 06:04, 06:05
    reads = a1(e, 0x0D)
    assert 3 <= len(reads) <= 3 * 22 and sum(n[2] == 0x80 for n in reads) == 3
    recs = struct.unpack("<3I", e.uc.mem_read(AREA + 8, 12))            # 06:03 has the 10 s that streamed
    assert 8 <= recs[0] >> 6 & 63 <= 11 and recs[1:] == (STILL_MINUTE,) * 2
    assert reads[-2][2:12] == bytes([0x80]) + struct.pack("<IIB", 0, SIX + 180, 3) and reads[-1][2:15] == bytes([3]) + struct.pack("<3I", *recs)
    assert len(a1(e, 0x14)) > 10 and ringprobe.pkt(ON) in e.notified and ringprobe.pkt(OFF) in e.notified
    ours = [op for op in e.ops if in_area(op)]
    assert [op[1:] for op in ours] == [("erase", AREA, 0x1000), ("erase", AREA + 0x1000, 0x1000), ("write", AREA, 12),
                                       ("write", AREA + 12, 4), ("write", AREA + 16, 4)]
    assert bytes(e.uc.mem_read(AREA, 0x2000)) == log_page(0, SIX + 180, recs).ljust(0x2000, b"\xff")


def test_wipe_needs_its_four_letters(ca3):
    # a1 0e alone, or with any other bytes, only reports; a1 0d never erases.
    pages = {0: log_page(0, SIX - 7200, [STILL_MINUTE] * 5)}
    e = go(log_ring([(10000, LOG0E), (11000, LOG0E + b"WIPF"), (12000, LOG0E + b"\0WIPE"), (13000, LOG0D + b"WIPE")], pages), 15000)
    assert [status(n) for n in a1(e, 0x0E)] == [(0, 5, 0)] * 3 and not [op for op in e.ops if in_area(op)]
    assert bytes(e.uc.mem_read(AREA, 0x2000)) == pages[0].ljust(0x2000, b"\xff")


def test_the_log_survives_restarts_and_updates(ca3):
    # ca0002 -> ca0003 by update; records; stock 3.10.22 over it (stock never touches the area); ca0003 again; a chip
    # reset.  As the RY02 design says: every record stored in flash survives and keeps its seq, the minute that was
    # open at a restart is lost (its sums are RAM), and each boot of ca0003 starts a new page.
    stock, box = STOCK.read_bytes(), []
    def setup(e):
        e.still = True
        watch_flash(e)
        box.extend(fetch(e, 700000))
    steps = [(2000, cmdmap.SET_TIME), (2500, VERSION), (3000, ca3), (14000, VERSION), (200000, LOG0E), (210000, stock),
             (222000, VERSION), (223000, LOG0E), (300000, ca3), (312000, VERSION), (313000, LOG0E), (500000, bytes([0x08])),
             (510000, LOG0E), (690000, LOG0E)]
    e, flags = update(IMAGE[2], steps, 720000, setup)
    assert e.resets == 4 and e.ota["state"] == 5 and flags == [0xFFFF] + INSTALLED * 3 and not e.hung
    assert [n[:15] for n in e.notified if n[0] == 0x93 and any(n[1:15])] == [b"\x933.10.22_" + t for t in (b"ca0002", b"ca0003", b"260420", b"ca0003")]
    got, heads = box
    before, back, after_reset, end = (status(n) for n in a1(e, 0x0E))           # stock in between answers a1 ff
    assert (before, back, after_reset, end) == ((0, 3, 0), (0, 3, 0), (0, 6, 0), (0, 9, 0)) and len(a1(e, 0xFF)) == 1
    pages = [bytes(e.uc.mem_read(AREA + 256 * p, 256)) for p in range(4)]
    assert [(int.from_bytes(pg[1:4], "little"), count(pg)) for pg in pages] == [(0, 3), (3, 3), (6, 3), (0xFFFFFF, 0)]
    assert [s for s, t, r in got] == list(range(9)) and all(r == STILL_MINUTE for s, t, r in got)
    assert all(b[1] > a[1] for a, b in zip(got, got[1:]))                       # minutes in order; gaps where it restarted
    stock_ran = [op for op in e.ops if 222000 <= op[0] < 300000]
    assert not [op for op in e.ops if in_area(op) and op[1] == "erase"] and not [op for op in stock_ran if in_area(op)]
    assert all(op[1] == "write" and op[3] in (4, 12) for op in e.ops if in_area(op))


# ---- ca0004: the optical patches (FW7a light copy, FW15b wear state; FW17 has nothing to port, docs/FIRMWARE-R09.md 8)
CA4 = IMAGE[4]
LIGHT_ON, LIGHT_OFF, WEAR_ASK = bytes([0xA1, 0x0A]), bytes([0xA1, 0x0B]), bytes([0xA1, 0x0F])
HR, HR_OFF, SPO2 = bytes([0x69, 1]), bytes([0x6A, 1]), bytes([0x69, 3])


@pytest.fixture(scope="module")
def ca4():
    out = full.patch(STOCK.read_bytes(), 4)
    CA4.write_bytes(out)
    return out


def framed_chip(e):
    """ringemu's chip model queues its 16-byte heart-rate frame whatever the driver set up.  This one queues the frame
    the driver's own read expects (0x8377AC): 5 samples of each enabled light slot (registers 40 and 44, bit 7), then
    the model's three extra words (1000, 1000, proximity).  Heart rate: the model's bytes; blood oxygen and raw: 26
    bytes; the driver's not-worn set-up (both light slots off): 6.  Without it a ring found not worn never reads its
    proximity word again.  A model of the chip as the driver reads it, not of a measured chip."""
    stock, st = e.vc30_frame, {"w": 0, "fifo": bytearray(0x80)}
    def frame(regs):
        k, slots = e.vc30_k, [r for r in (0x40, 0x44) if regs.get(r, 0) & 0x80]
        if k == 0: st["w"] = 0
        light = [int(20000 + 600 * math.sin(2 * math.pi * ringemu.PULSE_BPM / 60 * (5 * k + i) / 25)) + 256 * s
                 for i in range(5) for s in range(len(slots))]
        for b in struct.pack(f">{len(light) + 3}H", *light, 1000, 1000, ringemu.VC30_PROX[e.on_finger]):
            st["fifo"][st["w"]] = b
            st["w"] = (st["w"] + 1) % 0x80
        stock(regs)
        e.vc30_fifo[:] = st["fifo"]
        regs[4] = st["w"]
    e.vc30_frame = frame


def optical(image, cmds, ms, setup=lambda e: None, kernel="model"):
    """A ring with the framed chip -> emu; e.reads: every read of the chip's queue as (ms, bytes); e.tx: a1 packets as (ms, packet)."""
    e = ringemu.Emu(quiet_mem=True, trace=True, image=image, kernel=kernel)
    framed_chip(e)
    for t, c in cmds: e.command(t, c)
    setup(e)
    go(e, ms)
    e.reads = [(ev["t"], bytes.fromhex(ev["rx"])) for ev in e.trace if ev["kind"] == "bus" and ev.get("dev") == ringemu.VC30 and ev["tx"] == "ff"]
    e.tx = [(ev["t"], bytes.fromhex(ev["data"])) for ev in e.trace if ev["kind"] == "ble_tx" and ev["data"][:2] == "a1"]
    return e


def copies(tx):
    """The a1 0c packets put together as the phone does: [[read number, bytes, samples a frame, slots, extras, data]].
    A head (n = 0) opens a read, the packets after it carry 1..12 bytes each; every read must be complete."""
    out = []
    for t, n in tx:
        if n[1] != 0x0C: continue
        if n[2] == 0:
            assert not any(n[8:15])
            out.append([*n[3:8], b""])
        else:
            assert 1 <= n[2] <= 12 and not any(n[3 + n[2]:15])
            out[-1][5] += n[3:3 + n[2]]
    assert all(len(r[5]) == r[1] for r in out)
    return out


rest = lambda e: [n for n in e.notified if n[0] != 0xA1]


@pytest.mark.parametrize("ask, frame, slots", [(HR, 16, 1), (SPO2, 52, 2)])
def test_light_copy_sends_every_queue_read_once_in_order(ca4, ca3, ask, frame, slots):
    # FW7a, the RY02 test: a live measurement, a1 0a at 5 s, a1 0b at 20 s (50 ms off the chip's 200 ms grid, as every command here).  Every read of the chip's queue between the
    # two arrives whole, numbered from 0, with its frame's shape; nothing before or after.  The measurement itself is the
    # same run on ca0003: the same packets.
    ringemu.PULSE_BPM = 60
    cmds = [(3000, ask), (5050, LIGHT_ON), (20050, LIGHT_OFF)]
    rests = lambda e: setattr(e, "still", True)         # motion is mixed into the pulse
    e, before = optical(CA4, cmds, 36000, rests), optical(CA3, cmds, 36000, rests)
    got = copies(e.tx)
    assert [n[1] for t, n in e.tx if n[1] != 0x0C] == [0x0A, 0x0B] and e.tx[0][1] == ringprobe.pkt(LIGHT_ON)     # echoed
    fed = [rx for t, rx in e.reads if 5050 < t < 20050]
    assert [r[0] for r in got] == list(range(len(got))) and [r[5] for r in got] == fed
    assert len(fed) >= 15 * 5 * 16 // frame - 2 and all(r[1:5] == [frame, 5, slots, 3] for r in got)
    assert all(5050 < t < 20050 for t, n in e.tx if n[1] == 0x0C) and any(t > 20050 for t, rx in e.reads)
    assert rest(e) == rest(before) and [n for n in before.notified if n[0] == 0xA1] == [ca1.A1FF] * 2
    if ask == HR:
        readings = [n[3] for n in e.notified if n[:2] == HR and n[3]]
        assert readings and all(abs(r - 60) <= 2 for r in readings), readings


def plug(e, on):
    e.charging = on
    e.raise_pin(13)


ENDS = {    # how the measurement ends: commands, events (ms, what), when it has ended by
    "6a 01": ([(8050, HR_OFF)], [], 8500),
    "the 30.5 s limit": ([], [], 34000),
    "found not worn": ([], [(8000, lambda e: setattr(e, "on_finger", False)), (9500, lambda e: setattr(e, "on_finger", True))], 9000),
    "the charger": ([], [(8000, lambda e: plug(e, True)), (9500, lambda e: plug(e, False))], 8500),
    "the raw stream's start": ([(8050, bytes([0xA1, 4])), (9050, bytes([0xA1, 5]))], [], 9500),
}


@pytest.mark.parametrize("how", ENDS)
def test_light_copy_ends_with_the_measurement(ca4, how):
    # FW7a, the RY02 test (there: a copy left on over the stock stop killed the ring).  Live heart rate at 3 s, a1 0a at
    # 4 s; the measurement ends; the next one (at t2) is not copied until a1 0a (t2 + 3 s) asks again, numbered from 0.
    cmds, events, ended = ENDS[how]
    t2 = ended + 2000
    e = optical(CA4, [(3000, HR), (4050, LIGHT_ON), (t2, HR), (t2 + 3050, LIGHT_ON), *cmds], t2 + 6000,
                lambda e: e.hw.update({f"ev{t}": at(t, lambda f=f: f(e)) for t, f in events}))
    light = [t for t, n in e.tx if n[1] == 0x0C]
    reads = [t for t, rx in e.reads]
    assert any(t < ended for t in light)
    # it ended (on the charger stock stops it and starts the chip again 0.7 s later by itself: reads go on, uncopied)
    assert how == "the charger" or max(t for t in reads if t < t2) <= ended
    assert e.uc.mem_read(full.LIGHT, 1)[0] == 1 and not [t for t in light if ended <= t < t2 + 3050]
    assert sum(t2 < t < t2 + 3000 for t in reads) >= 5                                    # measuring again, not copied
    again = copies([(t, n) for t, n in e.tx if t > t2])
    assert again and [r[0] for r in again] == list(range(len(again)))
    assert [r[5] for r in again] == [rx for t, rx in e.reads if t > t2 + 3050]
    assert [n[1] for t, n in e.tx if n[1] in (0x0A, 0x0B)] == [0x0A, 0x0A]


def test_light_copy_ends_when_the_phone_leaves(ca4):
    # FW7a, the RY02 test.  The stock R09 goes on measuring when the link drops (to its 30.5 s limit): the copy's own check ends it.
    e = optical(CA4, [(3000, HR), (4050, LIGHT_ON)], 12000, lambda e: e.hw.update(leave=at(8000, e.ble_disconnect)))
    assert any(n[1] == 0x0C and t < 8000 for t, n in e.tx) and any(t > 9000 for t, rx in e.reads)
    assert e.uc.mem_read(full.LIGHT, 1)[0] == 0


def test_light_copy_skips_whole_reads_on_a_slow_link(ca4):
    # FW7a, the RY02 test: a link that takes 4 notifications a second, the copy makes 15.  The send ring never wraps,
    # the stock readings arrive, and what is copied is whole reads: the phone sees the missing ones as gaps in the numbers.
    ringemu.PULSE_BPM = 60
    sent, waiting = {}, [0]
    def setup(e):
        e.still = True
        stock_call = e.rom_SystemCall_Stack
        def slow_link():
            if e.arg(0) == 0x3108 and e.now > 5050:
                if sent.get(e.now // 500, 0) >= 2:
                    e.uc.mem_write(e.arg(7), bytes(1))
                    return 0
                sent[e.now // 500] = sent.get(e.now // 500, 0) + 1
            return stock_call()
        e.rom_SystemCall_Stack = slow_link
        e.hw["credits"] = {"at": 5000, "interval": 500, "fire": lambda: e.spawn("ble:done", 0x82DB7E | 1), "keep": True}
        def queued(uc, a, size, _):
            r, w = struct.unpack("<HH", uc.mem_read(full.TX_RING, 4))
            waiting[0] = max(waiting[0], (w - r) % 128)
        e.uc.hook_add(ringemu.UC_HOOK_CODE, queued, begin=full.QUEUE_PACKET, end=full.QUEUE_PACKET)
    e = optical(CA4, [(3000, HR), (5050, LIGHT_ON)], 36000, setup)
    got = copies(e.tx)
    numbers = [r[0] for r in got]
    assert waiting[0] <= patch_fw.LIGHT_ROOM + 3 and len(got) > 20 and numbers == sorted(numbers) and numbers[-1] > 2 * len(got)
    fed = [rx for t, rx in e.reads if t > 5050]
    assert all(r[5] == fed[r[0]] for r in got)                                  # each one the read its number says
    readings = [n[3] for n in e.notified if n[:2] == HR and n[3]]
    assert readings and all(abs(r - 60) <= 2 for r in readings), readings


def test_with_the_copy_off_ca0004_sends_what_ca0003_sends(ca4, ca3):
    # No a1 0a, no a1 0f: live heart rate, blood oxygen, the stock raw stream, ours, the log's status; taken off and put back.
    cmds = [(2000, cmdmap.SET_TIME), (3000, HR), (9000, HR_OFF), (10000, SPO2), (18000, bytes([0x6A, 3])), (20000, bytes([0xA1, 4])),
            (24000, bytes([0xA1, 5])), (25000, ON), (27000, OFF), (28000, LOG0E), (29000, bytes([0xA1, 0x0C])), (30000, HR)]
    setup = lambda e: e.hw.update(off=at(33000, lambda: setattr(e, "on_finger", False)), on=at(36000, lambda: setattr(e, "on_finger", True)))
    e, before = (optical(image, cmds, 40000, setup) for image in (CA4, CA3))
    assert e.notified == before.notified and len(e.notified) > 60 and not a1(e, 0x0C)
    assert [rx for t, rx in e.reads] == [rx for t, rx in before.reads]


def test_wear_state_and_when_it_changed(ca4):
    # FW15b, the RY02 test.  The clock is 06:00:00 at 2 s and steps a minute at a time.  Unknown until a measurement has
    # looked (not "worn" from the driver's start value, nor in a measurement's first reads); worn; taken off at 130 s in a
    # measurement: not worn, with the minute; put back at 200 s: the next measurement (250 s) finds it.  The hook only
    # observes: every other packet and every queue read is stock's.
    asks = [2500, 3350, 6000, 6500, 131000, 140000, 201000, 255000, 255500]
    cmds = [(2000, cmdmap.SET_TIME), (3000, HR), (125000, HR), (250000, HR)] + [(t, WEAR_ASK) for t in asks]
    setup = lambda e: e.hw.update(off=at(130000, lambda: setattr(e, "on_finger", False)), on=at(200000, lambda: setattr(e, "on_finger", True)))
    e, stock = (optical(image, cmds, 256000, setup) for image in (CA4, STOCK))
    got = a1(e, 0x0F)
    assert len(got) == len(asks) and not any(any(n[7:15]) for n in got) and e.notified.count(ca1.A1FF) == 0
    state = [(n[2], int.from_bytes(n[3:7], "little")) for n in got]
    assert state[0] == state[1] == (0, 0)                                       # before any verdict, and 0.35 s into the first
    assert state[2] == state[3] == (1, SIX)                                     # worn: seen within 3 s
    assert state[4] == state[5] == state[6] and state[4][0] == 2 and 0 <= SIX + 128 - state[4][1] < 60     # off at 130 s
    assert state[7] == state[8] and state[7][0] == 1 and 0 <= SIX + 248 - state[7][1] < 60                # on: the 250 s one
    assert state[7][1] > state[4][1] > SIX
    assert rest(e) == rest(stock) and stock.notified.count(ca1.A1FF) == len(asks)
    assert [rx for t, rx in e.reads] == [rx for t, rx in stock.reads] and len(e.reads) > 100


STEPS = range(0, 200, 25)                   # a stop request at each 25 ms of the chip's 200 ms between two queue reads


def stops_in_the_batch(image, copy, cut=None):
    """Real kernel: eight live measurements, 4 s apart, each ended by 6a 01 at 2 s + one of STEPS.  cut: the measurement
    in whose queue read (hub, right after the bus read) the chip stop's own writes are made, as 0x8355D4 called from
    another task would: the two flags to 0, the chip stopped."""
    cmds, done = [], []
    for i, step in enumerate(STEPS):
        t = 3000 + 4000 * i
        cmds += [(t, HR), (t + 2000 + step, HR_OFF)] + ([(t + 350, LIGHT_ON)] if copy else [])
    def setup(e):
        def mid_read(uc, a, size, _):
            if cut is not None and not done and e.now > 3000 + 4000 * cut + 1000:
                done.append(e.now)
                e.uc.mem_write(0x20C101, b"\0")
                e.uc.mem_write(0x20C014, b"\0")
                e.hw.pop("vc30", None)
        e.uc.hook_add(ringemu.UC_HOOK_CODE, mid_read, begin=0x8378AE, end=0x8378AE)
    e = optical(image, cmds, 3000 + 4000 * len(STEPS), setup, kernel="real")
    assert cut is None or done
    return e


@stock_tests.needs_rom
@pytest.mark.parametrize("copy, cut", [(False, None), (True, None), (True, 3)])
def test_measurement_stop_at_every_point_of_a_sample_batch(ca4, copy, cut):
    # FW17 on the R09: nothing to patch (the sample handler and every protocol stop run in one task, hub; the direct
    # chip stop writes two flags and a chip register).  The check: under the real kernel, stops swept over the batch,
    # with and without the copy, and one made in the middle of a queue read: no fault, no hang (optical's go), every
    # measurement ended where it was asked to, and the phone got what stock sends.
    e = stops_in_the_batch(CA4, copy, cut)
    for i, step in enumerate(STEPS):
        t = 3000 + 4000 * i
        mine = [r for r, rx in e.reads if t <= r < t + 4000]
        assert len(mine) >= (5 if cut == i else 8) and mine[-1] <= t + 2000 + step + 30, (i, mine[-3:])
    if copy:
        got = copies(e.tx)
        assert sum(r[0] == 0 for r in got) == len(STEPS) and len(got) > 6 * len(STEPS)
    if cut is None:
        stock = stops_in_the_batch(STOCK, False)
        assert [n[:3] for n in rest(e)] == [n[:3] for n in rest(stock)] and len(rest(e)) > 2 * len(STEPS)


# ---- ca0005: honest values (docs/FIRMWARE-R09.md 10).  Every test runs stock too: what it invents, what ca0005 sends.
CA5 = IMAGE[5]
PULSE_OUT = 0x83557A                        # the pulse getter's return while the algorithm holds a value (0x83556C)
chip_reads = lambda e: [ev["t"] for ev in e.trace if ev["kind"] == "bus" and ev.get("dev") == ringemu.VC30 and ev["tx"] == "ff"]


@pytest.fixture(scope="module")
def ca5():
    out = full.patch(STOCK.read_bytes(), 5)
    CA5.write_bytes(out)
    return out


def pulse(image, bpm, force=None):
    """Lying still, heart-rate log on (every 5 minutes), clock 13:29:30, a live 69 01 from 4 s.  With `force` the pulse
    getter returns that value to every caller: the vendor's algorithm gives no value under 43 on the model's pulse, at
    any rate.  Returns the 13:30 slot of the log (command 15) and the live values the ring sent once it had one."""
    old, ringemu.PULSE_BPM = ringemu.PULSE_BPM, bpm
    try:
        e = ringemu.Emu(quiet_mem=True, trace=True, image=image, kernel="model")
        e.still = True
        for t, c in ((3000, "16020105"), (3500, "01261220132930"), (4000, "6901"), (100000, "15801a276b")): e.command(t, bytes.fromhex(c))
        if force is not None:
            e.uc.hook_add(ringemu.UC_HOOK_CODE, lambda uc, *a: uc.reg_write(ringemu.UC_ARM_REG_R0, force), begin=PULSE_OUT, end=PULSE_OUT)
        go(e, 104000)
    finally:
        ringemu.PULSE_BPM = old
    log = [n for n in e.notified if n[0] == 0x15]
    slots = log[1][6:15] + b"".join(n[2:15] for n in log[2:]) if log[1:] else bytes(288)     # an empty day: one packet
    assert len(slots) >= 288 and not any(slots[:162]) and not any(slots[163:])
    live = [n[3] for n in e.notified if n[:2] == HR and not n[2]]
    assert len(live) == 61 and not any(live[:51])                   # 500 ms apart; the first 51 carry no value on either
    return slots[162], set(live[51:])


@pytest.mark.parametrize("bpm, force, ours, stock_log, stock_live", [
    (60, 35, 35, range(40, 50), range(95, 99)),     # under 40: stock stores a random 40..49 and sends a random 95..98
    (130, None, 130, range(95, 105), [130]),        # over 120 with a still hand: stock stores a random 95..104
    (60, 0, 0, range(40, 50), range(95, 99))])      # no value: ca0005 stores nothing and sends 0
def test_pulse_is_stored_and_sent_as_measured(ca5, bpm, force, ours, stock_log, stock_live):
    log, live = pulse(STOCK, bpm, force)
    assert log in stock_log and live <= set(stock_live)
    assert pulse(CA5, bpm, force) == (ours, {ours})


def temperature(image, skin_c):
    """Temperature log on, clock 13:29:00: a live 69 0B from 4 s, stopped at 36 s, a live 69 0C from 38 s, the 13:30
    measurement from 63.5 s, the day's V2 record at 118 s.  Returns every temperature byte the ring sent or stored."""
    e = ringemu.Emu(quiet_mem=True, trace=True, image=image, kernel="model")
    e.skin_c = skin_c
    for t, c in ((3000, "3a030201"), (3500, "01261220132900"), (4000, "690b"), (36000, "6a0b"), (38000, "690c")): e.command(t, bytes.fromhex(c))
    e.command(118000, bytes.fromhex("bc2501003e8102"), v2=True)
    go(e, 120000)
    assert struct.unpack("<i", e.uc.mem_read(full.TEMP_RAW, 4))[0] == round(skin_c * 10)      # what the driver measured
    day = b"".join(e.notified_v2)
    sent = lambda head, i: {n[i] for n in e.notified if n[:2] == bytes.fromhex(head)}
    return {"live": sent("690b", 3) - {0}, "stopped": sent("6a0b", 2), "all": sent("690c", 8) - {0}, "event": sent("7327", 2),
            "slots": {i: v for i, v in enumerate(day[8:]) if v}, "ram": e.uc.mem_read(full.TEMP_BYTE, 1)[0]}, e


@pytest.mark.parametrize("skin_c, ours, stock", [(33.0, 130, 0xA6), (37.2, 172, 182)])
def test_temperature_is_stored_and_sent_as_measured(ca5, skin_c, ours, stock):
    # tenths of a degree minus 200: no squeeze toward 36 under 36.0, no +1.0 from 36.0
    for image, byte in ((STOCK, stock), (CA5, ours)):
        got = temperature(image, skin_c)[0]
        assert got == {"live": {byte}, "stopped": {byte}, "all": {byte}, "event": {byte}, "slots": {27: byte}, "ram": byte}, image.name


def test_no_temperature_reading_is_stored_and_sent_as_none(ca5):
    # The sensor at 5.0 C: under the image's 10.0 C floor, no reading.  Stock stores 36.0 or 36.1 at second 50 of the half-hour
    # measurement and sends a random 36.0..36.9 live; ca0005 sends 0, stores nothing and ends the measurement as stock.
    stock, e0 = temperature(STOCK, 5.0)
    assert stock["live"] and stock["live"] <= set(range(160, 170))
    assert stock["slots"] in ({27: 160}, {27: 161}) and stock["event"] == set(stock["slots"].values())
    got, e = temperature(CA5, 5.0)
    assert got == {"live": set(), "stopped": {0}, "all": set(), "event": set(), "slots": {}, "ram": 0}
    assert chip_reads(e)[-1] == chip_reads(e0)[-1] < 116000


def test_update_installs_ca0005_over_ca0004_and_the_earlier_commands_answer(ca5, ca4):
    asks = [(14000, VERSION), (14300, bytes([0xA1, 0x11])), (14600, LOG0E), (14900, WEAR_ASK), (15200, ON), (16200, OFF)]
    e, flags = update(CA4, [(2500, VERSION), (3000, ca5)] + asks, 17500)
    assert e.resets == 1 and e.ota["state"] == 5 and flags == [0xFFFF] + INSTALLED and not e.hung
    assert [n[:15] for n in words(e) if n[0] == 0x93] == [b"\x933.10.22_ca0004", b"\x933.10.22_ca0005"]
    assert [n[2] for n in a1(e, 0x11)] == list(range(6)) and len(a1(e, 0x0E)) == len(a1(e, 0x0F)) == 1 and a1(e, 0x14) and not a1(e, 0xFF)
    assert bytes(e.uc.mem_read(ca1.BASE + 4, len(ca5) - ca1.WRAP - 4)) == ca5[ca1.WRAP + 4:]


# R09-20: the same on the flash of the user's ring.  firmware/flash_r09.bin and firmware/dump_r09_20261221/ were read off
# the ring while it ran ca0001 (ringprobe dump, 2026-12-21); they hold its address and calibration and stay local.
DUMP, PARTS = ringemu.HERE / "firmware" / "flash_r09.bin", ringemu.HERE / "firmware" / "dump_r09_20261221"
CA1 = ringemu.HERE / "firmware" / "RT09_3.10.22_ca0001.bin"
on_the_ring = pytest.mark.skipif(not (DUMP.exists() and (PARTS / "00200000.bin").exists() and ringemu.ROM_FILE and ringemu.ROM_FILE.exists()),
                                 reason="needs the R09's flash dump, its memory dump and the ROM (local files)")
KERNELS = pytest.mark.parametrize("kernel", ["model", "real"])     # "real": the ROM's kernel and the ring's own Bluetooth stack
part = lambda base, a, k: (PARTS / ("%08X.bin" % base)).read_bytes()[a - base:a - base + k]
blank = lambda flash, a, b: flash[a - 0x800000:b - 0x800000] == b"\xff" * (b - a)


def ring(image, kernel="model"):
    e = ringemu.Emu(quiet_mem=True, trace=True, image=image, kernel=kernel, stack=kernel, flash=DUMP)
    e.mtu = 247     # the phone's when the dump was read (piece size 244 in the ring's RAM); at 23 the image's V2 queue is too short for the stored days
    return e


@on_the_ring
def test_ring_flash_is_laid_out_as_the_emulator_guessed():
    d, ca = DUMP.read_bytes(), CA1.read_bytes()[ringemu.OTA_HDR:]
    e = ring(CA1)
    assert e.ftl_rom and e.layout[:8] == ringemu.LAYOUT_RT09                    # the config block's eight layout items
    assert struct.unpack_from("<4I", d, 0x21A0) == (0x803000, 0xA000, 0x826000, 0x24000)    # image table: ROM patch, app
    assert struct.unpack_from("<2I", d, 0x21E0) == (0x80E000, 0x18000)                      # upper stack
    app, staged = (d[a:a + len(ca)] for a in (0x26000, 0x4E000))
    assert app[4:] == staged[4:] == ca[4:] and (app[2:4], staged[2:4]) == (b"\x01\x09", b"\x01\x08")
    # what ca0002..ca0004 add is blank on the ring: the rest of the app slot, the rest of the staging area, the motion log
    assert blank(d, 0x826000 + len(ca), 0x84A000) and blank(d, 0x84E000 + len(ca), 0x872000) and blank(d, AREA, AREA_END)
    assert all(len(ca) < IMAGE[v].stat().st_size - ringemu.OTA_HDR <= 0x24000 for v in full.VERSIONS)
    assert bytes(e.uc.mem_read(0x800000, 0x80000)) == d                         # the emulator's ring: the dump, the image's "not ready" cleared


@on_the_ring
@KERNELS
def test_ca0001_on_the_ring_flash_answers_as_the_ring(kernel):
    # No reset at the start (the image compares the config block's address with the ROM's copy in RAM and rewrites the
    # block on a difference).  Version, battery shape, the heart-rate setting of capture1.txt, the three stored days,
    # and memory reads that return what ringprobe read from the ring at the same addresses.
    asks = [(0x1000, 12, 0x1000), (0x802000, 12, None), (0x826400, 12, None), (OVERLAY[0], 12, 0x200000), (0x207C00, 12, 0x200000)]
    e = ring(CA1, kernel)
    for t, c in [(3000, VERSION), (3300, b"\x03"), (3600, b"\x16\x01")] + ca1.peeks([a[:2] for a in asks], 4000): e.command(t, c)
    e.command(5500, bytes.fromhex("bc2501003e8102"), v2=True)
    if kernel == "real":
        for i, uuid in enumerate((0x2A26, 0x2A27)): e.hw["read%d" % i] = at(6000 + 300 * i, lambda u=uuid: e.att_req(struct.pack("<BHHH", 8, 1, 0xFFFF, u)))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(8000)
    assert e.resets == 0 and not any(ev["text"].startswith(("CRASH", "HANG")) for ev in e.trace)
    reply = lambda c: [n for n in e.notified if n[0] == c and any(n[1:15])]
    assert [n[:15] for n in reply(0x93)] == [b"\x933.10.22_ca0001"]
    (battery,) = reply(3)
    assert 1 <= battery[1] <= 100 and not any(battery[2:15])                    # the ring: 03 51 00, not charging
    assert [n[:5] for n in reply(0x16)] == [bytes.fromhex("1601010505")]        # capture1.txt, byte for byte
    for n, (addr, k, base) in zip(a1(e, 0x10), asks, strict=True):
        assert n[3:3 + k] == (part(base, addr, k) if base else DUMP.read_bytes()[addr - 0x800000:][:k]), hex(addr)
    assert [n[:4] for n in e.notified_v2] == [bytes.fromhex("bc253200")] * 3    # three 50-byte day records
    if kernel == "real":
        assert e.att_read == [b"RT09_3.10.22_ca0001", b"RT09_V3.1"] and len(e.services) == 7


@on_the_ring
@KERNELS
@pytest.mark.parametrize("name", ["stock", "ca0001", "ca0002", "ca0003", "ca0004", "ca0005"])
def test_update_on_the_ring_flash_installs_restarts_and_answers(kernel, name):
    # From the ring's flash as dumped (ca0001 installed, its staged copy marked used), the phone sends the image.  The
    # flags go the way INSTALLED says, and both copies end as the ring's did after the real install of ca0001: the app
    # with 0x0901, the staging area with 0x0801, blank flash behind each.  Over the ring's own stack the transfer takes
    # 47 s: one 200-byte write per connection event.
    d, path = DUMP.read_bytes(), STOCK if name == "stock" else ringemu.HERE / "firmware" / f"RT09_3.10.22_{name}.bin"
    new, flags, t = path.read_bytes()[ringemu.OTA_HDR:], [], 62000 if kernel == "real" else 16000
    e = ring(CA1, kernel)
    e.still = True      # a moving ring adds to its activity log at 0x874000
    e.hw["flags"] = {"at": 2900, "interval": 50, "keep": True,
                     "fire": lambda: flags.append(e.uc.mem_read(0x84E002, 2)) if flags[-1:] != [e.uc.mem_read(0x84E002, 2)] else None}
    e.ota_start(3000, path.read_bytes())
    e.command(t, VERSION)
    e.command(t + 500, b"\x03")
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(t + 3000)
    assert e.resets == 1 and e.ota["state"] == 5 and not any(ev["text"].startswith(("CRASH", "HANG")) for ev in e.trace)
    assert [f for f in (struct.unpack("<H", f)[0] for f in flags) if f != 0xFFFF] == [0x0801] + INSTALLED    # 0xFFFF: erased, in between
    assert [n[:15] for n in e.notified if n[0] == 0x93 and n[1]] == [b"\x933.10.22_" + (b"260420" if name == "stock" else name.encode())]
    assert [n[0] for n in e.notified if n[0] == 3] == [3]
    flash = bytes(e.uc.mem_read(0x800000, 0x80000))
    app, staged = (flash[a:a + len(new)] for a in (0x26000, 0x4E000))
    assert app[4:] == staged[4:] == new[4:] and (app[2:4], staged[2:4]) == (b"\x01\x09", b"\x01\x08")
    assert blank(flash, 0x826000 + len(new), 0x84A000) and blank(flash, 0x84E000 + len(new), 0x872000)
    if name == "ca0001":    # the ring's own state again; 0x84C000: the settings the image saves (FTL)
        assert {i & ~0xFFF for i in range(0x80000) if flash[i] != d[i]} <= {0x4C000}


@on_the_ring
@pytest.mark.parametrize("v", full.VERSIONS)
def test_patch_ram_starts_from_the_rings_power_up_noise(v):
    # 0x20E7E4..0x20EC00 is not zero on the ring, as it is in the emulator: almost every byte is set and nothing in it
    # looks like a pointer (RAM nothing has written since power-up).  With those bytes in place the image starts as
    # from zeros: its state cleared, boot 1 with no crash record, the same answers (log state too), nothing written
    # above LOG + 88.
    noise = part(0x200000, full.TAP_STATE, 0x20EC00 - full.TAP_STATE)
    assert sum(1 for b in noise if b) > len(noise) * 9 // 10
    def start(ram):
        e = ring(IMAGE[v])
        e.uc.mem_write(full.TAP_STATE, ram)
        for i, c in enumerate([cmdmap.SET_TIME, VERSION, bytes([0xA1, 0x11]), LOG0E]): e.command(2000 + 500 * i, c)
        return go(e, 6000)
    e, clean = start(noise), start(bytes(len(noise)))
    assert e.notified == clean.notified and e.uc.mem_read(AREA, AREA_END - AREA) == clean.uc.mem_read(AREA, AREA_END - AREA)
    assert [n[:15] for n in e.notified if n[0] == 0x93 and n[1]] == [b"\x933.10.22_ca%04d" % v]
    assert not any(e.uc.mem_read(full.SEQ, full.CRASH - full.SEQ))
    assert struct.unpack("<4I", e.uc.mem_read(full.CRASH, 16))[:2] == (patch_fw.BOOT_MAGIC, 1) and records(e)[1] == [(1, 0x101) + (0,) * 16]
    assert bytes(e.uc.mem_read(full.LOG + 88, 0x20EC00 - full.LOG - 88)) == noise[full.LOG + 88 - full.TAP_STATE:]
    assert len(a1(e, 0x0E)) == (v >= 3)
