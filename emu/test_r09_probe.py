"""The R09 probe image (patch_r09_probe.py, tag RT09_3.10.22_ca0000) in the emulator: stock behaviour kept while nothing is asked, each
probe command against the chip models, a light stream that ends and leaves the chip as stock has it, the install through the stock
update and the way back, and ringprobe.py's probe commands against the image itself.  Nothing here touches a ring.

Run: python -m pytest -q -p no:faulthandler test_r09_probe.py
"""
import asyncio, contextlib, inspect, io, struct, types

import pytest

import cmdmap, patch_r09, patch_r09_probe as probe, ringemu, ringprobe
import test_r09_full as full_tests, test_r09_patch as ca1, test_ringemu as stock_tests

STOCK = stock_tests.R09
CA = ringemu.HERE / "firmware" / "RT09_3.10.22_ca0000.bin"
VC30, ACCEL, MP2662 = ringemu.VC30, ringemu.ACCEL, ringemu.MP2662
HR, HR_OFF = bytes([0x69, 1]), bytes([0x6A, 1])
off, a1, optical, at = ca1.off, ca1.a1, full_tests.optical, full_tests.at
chip = lambda *a: bytes([0xA1, 0x17, *a])
word = lambda addr, n: bytes([0xA1, 0x18]) + struct.pack("<IB", addr, n)
light = lambda reads, code=0: bytes([0xA1, 0x19, reads, code])
rests = lambda e: setattr(e, "still", True)
state = lambda e: bytes(e.uc.mem_read(probe.STATE, 9))
bus = lambda e, since=0: [(ev["t"], ev["dev"], ev["tx"], ev["rx"]) for ev in e.trace if ev["kind"] == "bus" and ev["t"] >= since]
flash = lambda e: bytes(e.uc.mem_read(0x800000, 0x80000))
every = lambda cmds, gap=100, t=3000: [(t + gap * i, c) for i, c in enumerate(cmds)]


@pytest.fixture(scope="module", autouse=True)
def built():
    out = probe.patch(STOCK.read_bytes())
    CA.write_bytes(out)
    return out


def test_build_changes_only_the_hooks_the_tag_the_header_and_the_wrapper(built):
    stock = STOCK.read_bytes()
    assert probe.patch(stock) == built and set(probe.patch.hooks) == {0x8280A2, 0x8378AA, 0x836CC6, 0x826730, 0x845534, 0x844E80}
    allowed = {i for t in (0x1D, off(0x827EB8), off(0x82D6F4), off(0x82F0E8)) for i in range(t, t + 6)}
    allowed |= {i for s in probe.patch.hooks for i in range(off(s), off(s) + 4)}
    allowed |= {*range(4, 0x10), *range(ca1.WRAP + 8, ca1.WRAP + 12), *range(ca1.WRAP + 0x174, ca1.WRAP + 0x194)}
    assert {i for i in range(len(stock)) if stock[i] != built[i]} <= allowed
    assert built[off(ca1.NEW):off(ca1.NEW) + 200] == patch_r09.patch(stock)[off(ca1.NEW):off(ca1.NEW) + 200]     # ca0001's code, as it ran on the ring
    assert len(built) < full_tests.IMAGE[2].stat().st_size                      # inside what the ring has taken before


@pytest.mark.parametrize("scenario", [
    stock_tests.test_r09_image_boots_to_idle, stock_tests.test_r09_answers_the_phone_as_the_real_ring_did,
    stock_tests.test_r09_real_time_heart_rate_tracks_fake_pulse, lambda: stock_tests.test_r09_temperature_adjustment(33.0, 0xA6),
    pytest.param(stock_tests.test_r09_under_the_real_kernel, marks=stock_tests.needs_rom),
    pytest.param(stock_tests.test_stock_r09_sleeps_through_a_still_minute, marks=stock_tests.needs_rom)])
def test_stock_r09_tests_pass_on_the_probe_image(monkeypatch, scenario):
    used, emu = set(), ringemu.Emu
    monkeypatch.setattr(stock_tests, "R09", CA)
    monkeypatch.setattr(ringemu, "Emu", lambda *a, **k: (used.add(k["image"]), emu(*a, **k))[1])
    scenario()
    assert used == {CA}


@pytest.fixture(scope="module")
def reads(built):
    e = ca1.run(CA, ca1.peeks(ca1.READS + ca1.REFUSED), 7000)
    return e, a1(e, 0x10)


@pytest.mark.parametrize("check", [
    ca1.test_memory_read_returns_flash_ram_and_rom_byte_for_byte, ca1.test_memory_read_refuses_what_the_ry02_refuses,
    ca1.test_aon_read_answers_the_registers_and_refuses_the_rest, ca1.test_reads_work_on_the_charger, ca1.test_every_other_sub_type_answers_as_stock,
    ca1.test_integrity_check_passes_on_the_built_image_only,
    pytest.param(ca1.test_the_roms_own_integrity_check_passes_on_the_built_image_only, marks=stock_tests.needs_rom)])
def test_ca0001_checks_hold_on_the_probe_image(built, reads, tmp_path, monkeypatch, check):
    monkeypatch.setattr(ca1, "CA", CA)
    have = {"built": built, "reads": reads, "tmp_path": tmp_path}
    check(*(have[p] for p in inspect.signature(check).parameters))


@pytest.mark.parametrize("kernel", ["model", pytest.param("real", marks=stock_tests.needs_rom)])
def test_without_a_probe_command_it_does_what_stock_does(kernel):
    # A clock set, live pulse, blood oxygen, stock's raw stream, off the finger and on, the charger: every packet, every transfer on the
    # sensor bus and every byte of flash (but for the image) as on stock.
    cmds = [(2000, cmdmap.SET_TIME), (3000, HR), (9000, HR_OFF), (10000, bytes([0x69, 3])), (18000, bytes([0x6A, 3])), (20000, bytes([0xA1, 4])),
            (24000, bytes([0xA1, 5])), (30000, HR), (62000, bytes([3]))]
    def setup(e):
        e.hw.update(off=at(33000, lambda: setattr(e, "on_finger", False)), on=at(36000, lambda: setattr(e, "on_finger", True)))
        e.hw.update(plug=at(50000, lambda: full_tests.plug(e, True)), pull=at(60000, lambda: full_tests.plug(e, False)))
    ours, stock = (optical(image, cmds, 70000, setup, kernel) for image in (CA, STOCK))
    assert ours.notified == stock.notified and len(stock.notified) >= 60
    strip = lambda e: [(dev, tx, rx if dev == MP2662 or kernel == "model" else len(rx)) for _, dev, tx, rx in bus(e)]     # real: moments differ by the few instructions more
    assert strip(ours) == strip(stock) and len(bus(stock)) > 1000
    image = slice(0x26000, 0x4A000)
    a, b = bytearray(flash(ours)), bytearray(flash(stock))
    a[image] = b[image] = b""
    assert a == b and state(ours)[:4] == bytes(4) and not state(ours)[8]


def test_chip_registers_come_back_as_the_models_hold_them():
    asks = [(ACCEL, 0x0F, 1), (ACCEL, 0x20, 7), (ACCEL, 0x2E, 9), (MP2662, 0x00, 10), (VC30, 0x00, 2), (VC30, 0x40, 10), (VC30, 0x4A, 10), (VC30, 0x54, 4)]
    e = optical(CA, [(3000, HR)] + every([chip(*a) for a in asks], t=6050, gap=200), 9000)             # the ring moves: stock streams the accelerometer
    got = a1(e, 0x17)
    regs = e.bus["I2C0"]["devs"]
    assert [n[2] for n in got] == [n for _, _, n in asks] and not any(any(n[5 + n[2]:15]) for n in got)
    data = [n[5:5 + n[2]] for n in got]
    assert data[0] == b"\x44" and data[1][:6] == bytes(e.lis.regs[r] for r in range(0x20, 0x26)) and data[2][0] == e.lis.regs[0x2E] and data[2][6] == e.lis.regs[0x34]
    assert data[1][0] == 0x32 and data[1][5] == 0x50                                     # stock's stream: 25 Hz, low power 3, +-4 g
    assert data[3][:8] == bytes(regs[MP2662][r] for r in range(8)) and data[3][2] == 0x01 and data[4] == b"\x25\x10"
    assert b"".join(data[5:]) == bytes(regs[VC30].get(r, 0) for r in range(0x40, 0x58))


def test_chip_read_refuses_other_chips_and_lengths_and_says_when_the_bus_failed():
    bad = [(0x18, 0, 1), (0x00, 0, 1), (0x33, 0, 0), (0x33, 0, 11), (0x19, 0x0F, 255)]
    e = ca1.run(CA, every([chip(*a) for a in bad] + [chip(ACCEL, 0x0F, 1)] * 2), 5000, lambda e: e.hw.update(nack=at(3450, lambda: e.i2c_nack(ACCEL, reg=0x0F))))
    got = a1(e, 0x17)
    assert [n[2] for n in got] == [0xFF] * 5 + [0xFE, 1] and got[-1][5] == 0x44 and not any(any(n[3:15]) for n in got[:5])


@stock_tests.needs_rom
def test_stocks_read_returns_before_the_bus_is_idle():
    # The real kernel's bus takes time: after the last byte the stop condition is still on the wire (the emulator skips the polls of a wait: at least one).
    e = optical(CA, [(3000, chip(ACCEL, 0x0F, 1)), (3500, chip(VC30, 0x40, 10))], 4500, rests, "real")
    assert all(n[3] | n[4] << 8 >= 1 for n in a1(e, 0x17)) and a1(e, 0x17)[0][5] == 0x44 and e.i2c_cuts == []


def test_word_read_answers_the_listed_registers_and_refuses_the_rest():
    ask = [(0x40000280, 3), (0x40000190, 1), (0x40001030, 3), (0x40015000, 1), (0x40006000, 1)]
    edges = [(lo, 1) for lo, _ in probe.WORDS] + [(hi - 4, 1) for _, hi in probe.WORDS]
    bad = [(hi - 4, 2) for _, hi in probe.WORDS] + [(lo - 4, 1) for lo, _ in probe.WORDS]
    bad += [(0x40015010, 1), (0x40015040, 1), (0x40015068, 1), (0x40000101, 1), (0x40000280, 0), (0x40000280, 4), (0xFFFFFFFC, 3), (0x200000, 1), (0, 1)]
    e = ca1.run(CA, every([word(*a) for a in ask + edges + bad], gap=50), 7000)
    got = a1(e, 0x18)
    good = len(ask + edges)
    assert len(got) == good + len(bad) and [n[2] for n in got[:good]] == [n for _, n in ask + edges]
    assert all(n[2] == 0xFF and not any(n[3:15]) for n in got[good:])
    value = lambda n: struct.unpack_from(f"<{n[2]}I", n, 3)
    assert value(got[0]) == tuple(e.r32(0x40000280 + 4 * i) for i in range(3)) and value(got[1]) == (e.aon_wdg,)
    assert value(got[2]) == tuple(e.r32(0x40001030 + 4 * i) for i in range(3)) and value(got[4]) == (e.wdg,)


def frames(e): return ringprobe.light_reads(e.tx)


def test_light_stream_copies_the_queue_and_ends_by_itself():
    e = optical(CA, [(3000, HR), (5050, light(20))], 14000, rests)
    got = frames(e)
    assert [n[1] for _, n in e.tx if n[1] != 0x0C] == [0x19] and a1(e, 0x19)[0][:4] == light(20)
    assert [r[6] for r in got] == [rx for t, rx in e.reads if t > 5050][:20] and [r[1] for r in got] == list(range(1, 21))
    assert all(r[2:5] == (5, 1, 3) and r[5] == bytes.fromhex("90154095000000") for r in got)
    assert sum(t > 9200 for t, _ in e.reads) > 15 and state(e)[0] == 0                    # stock measures on, uncopied


ENDS = {"the count": ([(5050, light(20, 0x20))], None), "a1 19 00": ([(5050, light(255, 0x20)), (9050, light(0))], None),
        "6a 01": ([(5050, light(255, 0x20)), (9050, HR_OFF)], None), "the phone leaves": ([(5050, light(255, 0x20))], 9050),
        "stock's 30 s": ([(5050, light(255, 0x20))], None)}


@pytest.mark.parametrize("how", ENDS)
def test_a_held_led_code_ends_with_the_stream_and_the_next_measurement_is_stocks(how):
    # The LED is held at 20 (stock: 40), so the level loop steps its own code; at the end that one goes back into the chip, and the loop
    # goes on from it.  Then a second measurement: the same writes to the chip as on stock.
    cmds, leaves = ENDS[how]
    second = [(45000, HR), (50000, HR_OFF)]
    def setup(e):
        rests(e)
        if leaves: e.hw["leave"] = at(leaves, e.ble_disconnect)
    e = optical(CA, [(3000, HR), *cmds, *second], 52000, setup)
    stock = optical(STOCK, [(3000, HR), *[c for c in cmds if c[1] == HR_OFF], *second], 52000, setup)
    codes = [(t, tx[2:]) for t, dev, tx, _ in bus(e) if dev == VC30 and tx[:2] == "42" and len(tx) == 4]
    held = [t for t, c in codes if c == "20"]
    assert held and 5050 < held[0] < 5300 and all(b - a <= 200 for a, b in zip(held, held[1:]))
    end = {"the count": 9100, "stock's 30 s": 34000}.get(how, 9300)
    assert held[-1] <= end and state(e)[:4:2] == b"\0\0" and state(e)[3] == state(e)[8] == 0
    after = [c for t, c in codes if t >= held[-1] and c != "20"]
    assert after and after[0] != "20"
    assert all(r[5][2] == 0x20 for r in frames(e)[2:-1] if r[0] < held[-1])                # the header says what the frame was made with
    writes = lambda e: [(dev, tx) for t, dev, tx, _ in bus(e, 45000) if len(tx) > 2]
    assert writes(e) == writes(stock) and len(writes(e)) > 20
    assert {r: v for r, v in e.bus["I2C0"]["devs"][VC30].items() if r >= 0x40} == {r: v for r, v in stock.bus["I2C0"]["devs"][VC30].items() if r >= 0x40}
    if how in ("the count", "a1 19 00"): assert [int(c, 16) for t, c in codes if t < 40000][-1] >= 0x38       # stock's own loop brought the light back


def test_light_stream_starts_no_measurement():
    e = optical(CA, [(3000, light(50, 0x7F))], 8000, rests)
    assert e.reads == [] and not [1 for t, dev, tx, _ in bus(e, 3000) if dev == VC30] and a1(e, 0x19)[0][:4] == light(50, 0x7F)


def test_probe_commands_write_no_flash_and_no_charger_register():
    cmds = [(3000, HR), (5050, light(30, 0x30)), *every([chip(MP2662, 0, 10), chip(ACCEL, 0x20, 7), word(0x40000130, 1), bytes.fromhex("a112c00106")], t=6050)]
    ours, stock = (optical(image, c, 20000, rests) for image, c in ((CA, cmds), (STOCK, cmds[:1])))
    a, b = bytearray(flash(ours)), bytearray(flash(stock))
    a[0x26000:0x4A000] = b[0x26000:0x4A000] = b""
    writes = lambda e, d: [tx for _, dev, tx, _ in bus(e) if dev == d and len(tx) > 2]
    assert a == b and writes(ours, MP2662) == writes(stock, MP2662) and writes(ours, ACCEL) == writes(stock, ACCEL)


@stock_tests.needs_rom
def test_pad_wake_counters_count_each_pin(monkeypatch):
    monkeypatch.setattr(stock_tests, "R09", CA)
    counts = lambda e: struct.unpack("<HH", e.uc.mem_read(probe.WAKES, 4))
    quiet = stock_tests.asleep(23000)
    moved = stock_tests.asleep(23000, lambda e: stock_tests.later(e, 20300, lambda: setattr(e, "still", False)))
    plugged = stock_tests.asleep(23000, lambda e: stock_tests.later(e, 20300, lambda: full_tests.plug(e, True)))
    assert counts(quiet) == (0, 0) and counts(moved)[0] >= 1 and counts(moved)[1] == 0 and counts(plugged)[0] == 0 and counts(plugged)[1] >= 1
    assert all(any(why & 8 for _, why in e.ups) for e in (moved, plugged))


def test_update_installs_the_probe_from_stock_and_from_ca0005_and_goes_back(built):
    stock, version = STOCK.read_bytes(), full_tests.VERSION
    for start in (STOCK, full_tests.IMAGE[5]):
        e, flags = full_tests.update(start, [(3000, built), (14000, version), (14200, chip(ACCEL, 0x0F, 1)), (17000, stock), (28000, version), (28200, chip(ACCEL, 0x0F, 1))], 30000)
        assert e.resets == 2 and e.ota["state"] == 5 and flags == [0xFFFF] + full_tests.INSTALLED * 2
        v1, who, v2, no = full_tests.words(e)
        assert v1[:15] == b"\x933.10.22_ca0000" and who[2] == 1 and who[5] == 0x44 and v2[:15] == b"\x933.10.22_260420" and no == ca1.A1FF


def test_update_installs_ca0005_over_the_probe_and_ca0005_behaves():
    # The way back in one step: version, log, wear state, motion stream, the temperature as measured, and none of the probe's commands.
    ca5, version, log0e = full_tests.IMAGE[5].read_bytes(), full_tests.VERSION, full_tests.LOG0E
    temp, temp_off = bytes([0x69, 0x0B]), bytes([0x6A, 0x0B])
    e, flags = full_tests.update(CA, [(2000, cmdmap.SET_TIME), (2300, version), (2500, chip(ACCEL, 0x0F, 1)), (3000, ca5), (14000, version), (14300, bytes([0xA1, 0x11])),
        (14600, chip(ACCEL, 0x0F, 1)), (15000, full_tests.ON), (18000, full_tests.OFF), (20000, HR), (27000, full_tests.WEAR_ASK), (27500, HR_OFF),
        (30000, temp), (62000, temp_off), (240000, log0e)], 242000, lambda e: (rests(e), setattr(e, "skin_c", 33.0)))
    assert e.resets == 1 and e.ota["state"] == 5 and flags == [0xFFFF] + full_tests.INSTALLED and not e.hung
    assert [n[:15] for n in full_tests.words(e) if n[0] == 0x93] == [b"\x933.10.22_ca0000", b"\x933.10.22_ca0005"]
    assert bytes(e.uc.mem_read(ca1.BASE + 4, len(ca5) - ca1.WRAP - 4)) == ca5[ca1.WRAP + 4:]
    assert [n[2] for n in a1(e, 0x11)] == list(range(6)) and len(a1(e, 0x17)) == 1 and e.notified.count(ca1.A1FF) == 1
    assert len(a1(e, 0x14)) > 10 and [n[2] for n in a1(e, 0x0F)] == [1]                  # the motion stream; worn
    assert {n[3] for n in e.notified if n[:2] == temp} - {0} == {130}                     # 33.0 C as measured; stock sends 0xA6
    oldest, seq, busy = full_tests.status(a1(e, 0x0E)[0])
    assert (oldest, busy) == (0, 0) and seq >= 2                                          # a minute at a time into the motion log


def test_damaged_probe_is_not_installed(built):
    e, flags = full_tests.update(STOCK, [(3000, ca1.flip(built)), (14000, full_tests.VERSION)], 16000)
    assert e.resets == 1 and flags == [0xFFFF, 0x0981] and full_tests.words(e)[0][:15] == b"\x933.10.22_260420"


@full_tests.on_the_ring
@full_tests.KERNELS
def test_the_probe_installs_and_answers_on_the_ring_flash(kernel):
    full_tests.test_update_on_the_ring_flash_installs_restarts_and_answers(kernel, "ca0000")


@full_tests.on_the_ring
@full_tests.KERNELS
def test_ca0005_installs_over_the_probe_on_the_ring_flash(kernel, monkeypatch):
    monkeypatch.setattr(full_tests, "CA1", CA)          # the image the ring starts on
    full_tests.test_update_on_the_ring_flash_installs_restarts_and_answers(kernel, "ca0005")


# ---- ringprobe.py's probe commands with the image as their ring
class Emulated(ringprobe.Ring):
    """send() writes to the emulated ring and lets half a second pass; sleeps of the script pass there too."""

    def __init__(self, monkeypatch, image=CA):
        super().__init__("AA:BB:CC:DD:EE:FF")
        self.e = ringemu.Emu(quiet_mem=True, trace=True, image=image, kernel="model")
        self.e.still, self.seen = True, 0
        self.e.boot()
        self.pass_ms(3000)
        async def sleep(s): self.pass_ms(round(1000 * s))
        monkeypatch.setattr(ringprobe, "asyncio", types.SimpleNamespace(**{k: getattr(asyncio, k) for k in ("wait_for", "TimeoutError", "Queue", "Event")}, sleep=sleep))
        monkeypatch.setattr(ringprobe, "time", types.SimpleNamespace(monotonic=lambda: self.e.now / 1000, strftime=lambda f: "now"))

    def now(self): return self.e.now / 1000

    def pass_ms(self, ms):
        with contextlib.redirect_stdout(io.StringIO()): self.e.run(self.e.now + ms)
        for n in self.e.notified[self.seen:]: self.on(None, n)
        self.seen = len(self.e.notified)

    async def text(self, uuid): return ringprobe.PROBE

    async def send(self, data):
        with contextlib.redirect_stdout(io.StringIO()): self.e.ble_write(data)
        self.pass_ms(100)


def test_ringprobe_reads_every_register_it_asks_for(monkeypatch, capsys):
    ring = Emulated(monkeypatch)
    asyncio.run(ringprobe.regs(ring))
    out = capsys.readouterr().out
    assert "refused" not in out and "no answer" not in out
    for line in ("chip 19 from 0d  00 08 44", "chip 07 from 00  9f a", "battery 37", "pad charger  AON 0xa6 = 0x", "proximity limits: air 4, finger 24", "woken by the accelerometer's pin 0 times"):
        assert line in out, (line, out)


def test_ringprobe_measures_the_low_speed_clock(monkeypatch):
    assert abs(asyncio.run(ringprobe.clock(Emulated(monkeypatch), 60)) - ringemu.LOW_HZ) < 0.01 * ringemu.LOW_HZ


@pytest.mark.parametrize("perfusion, says", [(0.03, "RISES"), (-0.03, "FALLS")])
def test_ringprobe_says_which_way_the_light_goes_at_a_beat(monkeypatch, capsys, tmp_path, perfusion, says):
    ringemu.PULSE_BPM = 75
    ring = Emulated(monkeypatch)
    ring.e.perfusion = perfusion
    asyncio.run(ringprobe.light(ring, 20, str(tmp_path / "raw.csv"), []))
    out = capsys.readouterr().out
    assert f"the light {says}" in out and "too small" not in out and "90 15 40 95" in out
    saved = [(int(a), bytes.fromhex(b)) for a, b in (line.split(",") for line in (tmp_path / "raw.csv").read_text().split())]
    assert len(ringprobe.light_reads(saved)) >= 95 and ringprobe.light_report(saved) in out


def test_ringprobe_steps_the_led_and_the_light_follows_the_code(monkeypatch, tmp_path):
    ring = Emulated(monkeypatch)
    asyncio.run(ringprobe.light(ring, 24, str(tmp_path / "raw.csv"), [0x20, 0x30, 0x40, 0x60]))
    by_code = {}
    for r in ringprobe.light_reads(ring.light):
        by_code.setdefault((r[5][2], r[5][3]), []).extend(struct.unpack(">8H", r[6])[:5])
    mean = {c: sum(v[10:]) / len(v[10:]) for c, v in by_code.items() if len(v) > 60}
    assert {c for c, _ in mean} >= {0x20, 0x30, 0x40, 0x60}
    assert all(abs(m / (c + 1) / (sum(mean.values()) / sum(k + 1 for k, _ in mean)) - 1) < 0.05 for (c, g), m in mean.items())     # the model: proportional
    assert not [r for r in ring.e.hw if r == "vc30"]                                    # measurement over, LED off


def test_ringprobe_copies_the_blood_oxygen_light_two_frames_a_read(monkeypatch, tmp_path):
    ring = Emulated(monkeypatch)
    asyncio.run(ringprobe.light(ring, 10, str(tmp_path / "raw.csv"), [], spo2=True))
    reads = ringprobe.light_reads(ring.light)
    assert len(reads) > 15 and {len(r[6]) for r in reads[1:]} == {52}
    ring.pass_ms(2000)
    assert not [r for r in ring.e.hw if r == "vc30"]                                    # 6a 03 ended it


@pytest.mark.parametrize("fw", ["RT09_3.10.22_ca0005", "RT09_3.10.22_260420", "RY02_3.00.33_ca0010", None])
def test_ringprobe_sends_probe_commands_to_the_probe_build_only(fw):
    ring = ringprobe.Ring("AA:BB:CC:DD:EE:FF")
    async def text(_): return fw
    ring.text = text
    with pytest.raises(SystemExit, match="Nothing was sent"): asyncio.run(ringprobe.probe_gate(ring))
