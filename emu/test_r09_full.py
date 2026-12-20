"""The second patched R09 image (patch_r09_full.py, tag RT09_3.10.22_ca0002) in the emulator: stock behaviour kept, what
ca0001 does, the RY02 tests of FW1, FW12, FW4 (auto-off), FW6 and FW16 on it, the install through the stock update and
the ways back.  Nothing here touches a ring.

Run: python -m pytest -q -p no:faulthandler test_r09_full.py
"""
import contextlib, csv, hashlib, inspect, io, struct

import pytest
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB, CS_MODE_MCLASS

import patch_fw, patch_r09_full as full, ringemu, ringprobe
import test_r09_patch as ca1            # the ca0001 tests: their helpers, and the tests themselves run on this image
import test_ringemu as stock_tests

STOCK = stock_tests.R09
OLDER = ringemu.HERE / "firmware" / "RT09_3.10.21_251107" / "RT09_3.10.21_251107.bin"   # the build with a real-world rollback record
CA = ringemu.HERE / "firmware" / "RT09_3.10.22_ca0002.bin"
NEW, off, run, a1 = ca1.NEW, ca1.off, ca1.run, ca1.a1
SAMPLES, ON, OFF = bytes([0xA1, 0x14]), bytes([0xA1, 0x15]), bytes([0xA1, 0x16])
ACTIVE, READ_TIMER = 0x20BDBD, "os_timer_stop(0x20bd9c"     # sampling-active flag; the g-sensor read timer: stopped = tap-wait
OVERLAY = (0x20E71C, 0x20E7E4)              # the RAM-code overlay, copied in after the .bss fill
SITES = {0x83244E: "73b0f0bd", 0x8280A2: "7e70be70", 0x832E76: "00f0c4fa", 0x8269B8: "ecf703dc",    # four calls,
         0x8267C0: "07658200", 0x826730: "905d0000"}                                                # two literals
VERSION = bytes([0x93])
low6 = lambda b: bytes(v & 0xC0 if i % 2 == 0 else v for i, v in enumerate(b))     # FW12 counter bits out
seq_of = lambda n: (n[3] & 63) | (n[5] & 63) << 6 | (n[7] & 63) << 12
at = lambda ms, fire: {"at": ms, "interval": None, "fire": fire}


@pytest.fixture(scope="module")
def built():
    out = full.patch(STOCK.read_bytes())
    CA.write_bytes(out)
    return out


def test_build_changes_only_the_hooks_the_tag_the_header_and_the_wrapper(built):
    stock = STOCK.read_bytes()
    assert full.patch(stock) == built
    tags = (0x1D, off(0x827EB8), off(0x82D6F4), off(0x82F0E8))
    assert all(stock[t:t + 6] == b"260420" and built[t:t + 6] == b"ca0002" for t in tags)
    assert all(stock[off(s):off(s) + 4].hex() == code for s, code in SITES.items())
    allowed = {i for t in tags for i in range(t, t + 6)} | {i for s in SITES for i in range(off(s), off(s) + 4)}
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
    for site in list(SITES)[:4]:                                    # each call goes into the appended code
        ins = next(md.disasm(built[off(site):off(site) + 4], site))
        assert ins.mnemonic == "bl" and NEW <= int(ins.op_str[1:], 16) < end, hex(site)
    cb, bss = (struct.unpack_from("<I", built, off(s))[0] for s in (0x8267C0, 0x826730))
    assert cb & 1 and NEW <= cb < end and 0x20898C + bss == full.CRASH == 0x20E7FC            # zero-fill ends where CRASH starts
    assert full.LOG + 88 == 0x20E8A0 <= 0x20EC00
    assert built[off(full.patch.spin):off(full.patch.spin) + 4] == b"\xfe\xe7" * 2
    assert len(stock) == off(NEW) and 0 < len(built) - len(stock) <= 9876 and len(built) <= 0x24050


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
    have = {"built": built, "reads": reads, "tmp_path": tmp_path}
    check(*(have[p] for p in inspect.signature(check).parameters))


def test_version_command_shows_the_tag(built):
    assert run(CA, [(3000, VERSION)], 4000).notified[-1][:15] == b"\x933.10.22_ca0002"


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
    assert bytes(ours.uc.mem_read(full.LOG, 88)) == b"\xee" * 88                       # kept for the motion log: not touched


def test_every_other_sub_type_answers_as_stock(built):
    # Not a1 01 / a1 06: on the R09 they zero the factory calibration.  07 / 08 are the stock R09's own commands, a1 05
    # its own packet (in every raw mode); 0a..0f are not in this image.  While 07 runs (mode byte 0) we send nothing.
    subs = (0x00, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x14, 0x17, 0xFE)
    cmds = [(3000 + 100 * i, bytes([0xA1, s])) for i, s in enumerate(subs)]
    cmds += [(4500, bytes([0xA1, 3])), (5000, bytes.fromhex("a1073412")), (8200, bytes([0xA1, 8])),
             (9000, bytes([0xA1, 4])), (12200, bytes([0xA1, 5])), (13000, bytes([0xA1, 2]))]
    moving = lambda e: e.hw.update(motion=at(8900, lambda: e.raise_pin(22)))
    stock, ours = (run(image, cmds, 15000, moving) for image in (STOCK, CA))
    assert [n for n in ours.notified if n[:2] != SAMPLES] == stock.notified and stock.notified[:len(subs)] == [ca1.A1FF] * len(subs)
    assert len(a1(stock, 5)) >= 7 and len(a1(stock, 8)) == 1 and len(a1(stock, 1)) >= 7
    times = [ev["t"] for ev in ours.trace if ev["kind"] == "ble_tx" and ev["data"][:4] == "a114"]
    assert times and 9000 <= times[0] and times[-1] <= 12200                           # only while a1 04 ran
    assert ours.uc.mem_read(0x209CA4, 4) == stock.uc.mem_read(0x209CA4, 4) and stock.uc.mem_read(0x209CA4, 3) == bytes(3)
    assert ours.uc.mem_read(0x208A0E, 4) == stock.uc.mem_read(0x208A0E, 4)             # the two words a1 07 / 08 swap


def test_raw_stream_sends_every_accelerometer_sample_numbered(built):
    # FW1 + FW12, the RY02 test: every sample the chip gave after a1 04, in order, numbered from 1 without a gap.
    moving = lambda e: e.hw.update(motion=at(2500, lambda: e.raise_pin(22)))
    stock, e = (run(image, [(3000, bytes([0xA1, 4]))], 7000, moving) for image in (STOCK, CA))
    got = a1(e, 0x14)
    sent = b"".join(n[3:3 + n[2]] for n in got)
    fed = b"".join(bytes.fromhex(ev["rx"])[1:] for ev in e.trace if ev["kind"] == "bus" and ev["tx"] == "a7" and ev["t"] >= 3000)
    assert len(sent) >= 6 * 25 * 3 and low6(sent) == low6(fed)
    assert all(n[2] in (6, 12) and not any(n[3 + n[2]:15]) for n in got)
    total = 0
    for n in got:
        total += n[2] // 6
        assert seq_of(n) == total
    assert [n for n in e.notified if n[:2] != SAMPLES] == stock.notified and len(a1(stock, 5)) >= 3   # stock's packets, its a1 05 too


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
        def start(): e.recording, e.accel_k = [tuple(int(v) for v in r[2:5]) for r in rows], 0
        e.hw["rec"] = at(4000, start)
    e = run(CA, [(3000, bytes([0xA1, 9])), (4000, ON)], 4000 + len(rows) * 40, setup)     # a1 09 only goes ring -> phone
    assert e.notified[0] == ca1.A1FF and len(a1(e, 0xFF)) == 1
    sent, taps = 0, []                                  # first sample of the batch each a1 09 was found in
    for n in e.notified:
        if n[:2] == SAMPLES: sent += n[2] // 6
        if n[:2] == bytes([0xA1, 9]): taps.append((sent, n[2]))
    assert [c for _, c in taps] == list(range(1, len(taps) + 1))
    where = [i for i, _ in taps]
    early = [i for i in where if i <= 440]
    assert len(early) == 8 and all(i <= t < i + 32 for i, t in zip(early, (122, 242, 278, 308, 319, 366, 397, 435))), where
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
def test_crash_record_survives_the_restart(built):
    # FW16, the RY02 test: boot count, a fault's record, a1 11 01 wipes it, a WDG_SystemReset's record (08: stock restart).
    A11 = bytes([0xA1, 0x11])
    e = crashing([(3000, A11), (11000, A11), (12000, A11 + b"\x01"), (13000, bytes([8])), (21000, A11), (21500, VERSION)], 23000,
                 lambda e: e.hw.update(crash=at(4000, lambda: crash_task(e))))
    assert e.resets == 2                                # the fault (its spin ended by the watchdog), 08
    data, (first, fault, cleared, reset) = records(e)
    assert first[0] == 1 and first[1] == e.hardfault_vec and first[3] == 0     # boot 1, the stock handler kept, no record
    hang = next(ev["t"] for ev in e.trace if ev["text"].startswith("HANG (HardFault: b ."))
    assert 4000 <= hang < next(ev["t"] for ev in e.trace if ev["text"].startswith("CHIP RESET #1")) <= hang + ringemu.WDG_TIMEOUT_MS
    w = fault[3:]
    assert fault[0] == 2 and w[:4] == (patch_fw.REC_MAGIC, 1, 1, 0x20F000)                # boot 2; a HardFault in boot 1
    assert w[4:8] == (0x11, 0x22, 0x33, 0x44) and w[10:12] == (0x10000000, 1 << 24) and w[12:14] == (0x215F00 - 32, 0xFFFFFFFD)
    assert "check ok" in ringprobe.decode(data[1])
    assert cleared[0] == 2 and not any(cleared[3:]) and "no record" in ringprobe.decode(data[2])
    wdg = next(ev["text"] for ev in e.trace if ev["text"].startswith("WDG_SystemReset(") and ev["t"] >= 13000)
    w = reset[3:]
    assert reset[0] == 3 and w[:3] == (patch_fw.REC_MAGIC, 2, 2)                          # a reset in boot 2
    assert [w[4], w[5]] == [int(x, 16) for x in wdg[16:-1].split(", ")[:2]] and "check ok" in ringprobe.decode(data[3])
    if e.rom: assert [first[2], fault[2], reset[2]] == [stock_reason(), 1, 0xD3]         # reset_reason_get(): the watchdog, then 08
    assert e.notified[-1][:15] == b"\x933.10.22_ca0002"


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
def test_fault_hook_leaves_the_selected_word_in_the_latch(built, monkeypatch, sel, name):
    # FW16g, the RY02 test: a1 13 picks the word; a fault (thread mode on PSP, or the handler entered on MSP with a
    # hand-made frame); the hook records and spins, the watchdog resets the chip, a1 12 after the boot reads pc = the
    # spin, lr = the word; the selector is 0 again.  The hook never faults itself.
    spin = full.patch.spin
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
    e = crashing(cmds, 10500, lambda e: e.hw.update(crash=at(4000, lambda: crash(e))))
    hang = next(ev["t"] for ev in e.trace if ev["text"].startswith("HANG (HardFault: b ."))
    assert e.resets == 1 and hang + ringemu.WDG_TIMEOUT_MS == next(ev["t"] for ev in e.trace if ev["text"].startswith("CHIP RESET #1"))
    assert sum(ev["text"].startswith("CRASH") for ev in e.trace) == (0 if msp else 1)       # no second fault
    assert [n[2] for n in a1(e, 0x13)] == [sel, sel, 0]
    assert stock_tests.latch(e) == ((spin + 2, 0xFFFFFFFD) if expect == 0 else (spin, expect)), [hex(v) for v in stock_tests.latch(e)]
    rec = struct.unpack("<15I", e.uc.mem_read(full.REC, 60))
    assert rec[:2] == (patch_fw.REC_MAGIC, 1) and rec[13] == (0xFFFFFFF1 if msp else 0xFFFFFFFD)
    v = {}
    for n, reg in zip(a1(e, 0x12), (0x1C0, 0x1CC, 0x14)): v.update(zip(range(reg, reg + 2 * n[2], 2), struct.unpack_from(f"<{n[2]}H", n, 3)))
    monkeypatch.setattr(ringprobe, "FAULT_SPIN", spin)                  # ringprobe.py holds the RY02's address only
    assert f"HardFault, word <selector name unknown after reset> = {expect:#010x}" in ringprobe.decode_aon(v)
    assert not any(ev["text"].startswith("WDG_Config(0x1, 0x0, 0x0") and ev["t"] > hang for ev in e.trace)   # no self-test


def test_patched_normal_run_kicks_as_stock(built):
    # The RY02 test: 60 s with two live measurements: no restart, no fault, the watchdog kicked as on stock, the same
    # packets; a1 11 answers 6 packets with no record; the selector reads 0.
    ringemu.PULSE_BPM = 60
    cmds = [(3000, bytes([0x69, 1])), (40000, bytes([0x69, 1]))]
    stock = run(STOCK, cmds, 61000)
    e = run(CA, cmds + [(60000, bytes([0xA1, 0x11])), (60200, bytes([0xA1, 0x13, 0xFF]))], 61000)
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
                      30000)
    assert e.resets == 2 and e.ota["state"] == 5 and flags == [0xFFFF] + INSTALLED * 2
    got = words(e)
    assert got[0][:15] == b"\x933.10.22_ca0002" and got[1] == ringprobe.pkt(ON) and got[-3] == ringprobe.pkt(OFF)
    assert all(n[:2] == SAMPLES for n in got[2:-3]) and len(got) > 10                   # the patch ran
    assert got[-2][:15] == b"\x933.10.22_260420" and got[-1] == ca1.A1FF                # the way back: stock again
    app = bytes(e.uc.mem_read(ca1.BASE, len(stock) - ca1.WRAP))
    assert app[2:4] == b"\x01\x09" and app[:2] + app[4:] == stock[ca1.WRAP:ca1.WRAP + 2] + stock[ca1.WRAP + 4:]


def test_update_installs_the_built_image_over_ca0001(built):
    e, flags = update(ca1.CA, [(2500, VERSION), (3000, built), (14000, VERSION), (14200, bytes([0xA1, 0x11]))], 16000)
    assert e.resets == 1 and e.ota["state"] == 5 and flags == [0xFFFF] + INSTALLED
    got = words(e)
    assert got[0][:15] == b"\x933.10.22_ca0001" and got[1][:15] == b"\x933.10.22_ca0002" and [n[2] for n in a1(e, 0x11)] == list(range(6))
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
def test_after_a_fault_the_ring_restarts_answers_holds_the_record_and_takes_an_update(built):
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
    assert got[0][:15] == b"\x933.10.22_ca0002" and got[-1][:15] == b"\x933.10.22_260420"
    rec = records(e)[1][0]
    assert rec[0] == 2 and rec[3:6] == (patch_fw.REC_MAGIC, 1, 1) and rec[13] == 0x10000000     # boot 2, the fault's pc
    assert ringprobe.pkt(ON) in got and ringprobe.pkt(OFF) in got and len(a1(e, 0x14)) > 10     # and it streams
