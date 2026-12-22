"""End-to-end check: the real firmware boots, takes a start-heart-rate command and reports the fake pulse.

Run: python -m pytest -q -p no:faulthandler test_ringemu.py
(unicorn trips a harmless, handled access violation on Windows that faulthandler would print.)
"""
import collections, contextlib, hashlib, io, math, struct

import pytest

import ringemu

needs_rom = pytest.mark.skipif(not (ringemu.ROM_FILE and ringemu.ROM_FILE.exists()),
                               reason="needs the ROM dump firmware/rom_rtl8762.bin (untracked; FW16b) and RINGEMU_NO_ROM unset")
model_kernel = pytest.mark.skipif(ringemu.KERNEL == "real", reason="drives the modelled scheduler's tasks directly")


@needs_rom
@pytest.mark.parametrize("psp", [0x23CF00, 0x23CEFC])         # 8-byte aligned, and one word off (frame padded, xPSR bit 9)
def test_exception_layer_masks_takes_and_returns(psp):
    # Thread on PSP: enable IRQ 5, pend it with interrupts off, record the count, set Z, cpsie, then beq uses Z.
    # Handler on MSP: count, record its sp, clobber r0, return.  Hand-assembled Thumb (no assembler installed).
    e = ringemu.Emu(quiet_mem=True, kernel="real")
    b, flag = 0x23D000, 0x23D080
    code = [0x2001, 0x2102, 0x2203, 0x2304, 0x4C0C, 0x2520, 0x6025, 0xB672, 0x4C0B, 0x6025, 0x4E0B, 0x6837, 0x6077,
            0x4280, 0xB662, 0xD000, 0xE7FE, 0x6837, 0x60B7, 0xE7FE,                     # thread; 0x20 bad, 0x26 ok
            0xB4C0, 0x4E06, 0x6837, 0x3701, 0x6037, 0x466F, 0x60F7, 0x2063, 0xBCC0, 0x4770]  # handler at 0x28
    e.uc.mem_write(b, struct.pack(f"<{len(code)}H3I", *code, ringemu.SCS + 0x100, ringemu.SCS + 0x200, flag))
    e.w32(0x200000 + 4 * (16 + 5), b + 0x28 | 1)
    e.uc.reg_write(ringemu.UC_ARM_REG_PSP, psp)
    e.uc.reg_write(ringemu.UC_ARM_REG_CONTROL, 2)
    e.uc.reg_write(ringemu.UC_ARM_REG_PC, b)
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(2)
    count, before, after, handler_sp = struct.unpack("<4I", e.uc.mem_read(flag, 16))
    assert (count, before, after) == (1, 0, 1)                      # not while masked; once, right at cpsie
    assert handler_sp == 0x203800 - 8                                # on MSP, below its two pushed registers
    assert e.r(ringemu.UC_ARM_REG_PC) == b + 0x26                    # beq saw Z again: flags came back
    assert [e.r(r) for r in ringemu.REGS[:4]] == [1, 2, 3, 4]        # r0 restored from the frame
    assert e.r(ringemu.UC_ARM_REG_SP) == psp and e.r(ringemu.UC_ARM_REG_IPSR) == 0 and not e.exc_active
    assert e.stats["exception 21"] == 1


@needs_rom
def test_real_kernel_runs_the_measurement():
    # The ROM's FreeRTOS schedules the app: SysTick from the 32 kHz reference at 100 Hz, PendSV switches; the pulse comes out as
    # with the model.  The chip sleeps between the samples: the ticks of the sleep come from the power manager's RTC, and TIM5
    # (the app's 2 s watchdog kick) starts anew at every wake-up and so never ends; the power manager starts the watchdog anew too.
    ringemu.PULSE_BPM = 60
    e = ringemu.Emu(quiet_mem=True, kernel="real")
    e.command(3000, bytes([0x69, 0x01]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(30000)
    readings = [n[3] for n in e.notified if n[0] == 0x69 and n[3]]
    assert readings and all(abs(r - 60) <= 2 for r in readings), readings
    assert 2900 <= e.r32(ringemu.TICK_COUNT) <= 3000 and e.stats["exception 15"] < 1000 and e.stats["exception 14"] > 100
    assert e.time_account()["dlps"] > 25_000_000 and e.stats["exception 24"] < 3
    assert e.resets == 1 and e.sched_started                       # only the first-boot config write


@needs_rom
@pytest.mark.parametrize("erase_ms, restarts", [(300, False), (4500, True)])
def test_real_kernel_watchdog_ends_a_long_interrupts_off_window(erase_ms, restarts):
    # A flash erase holds interrupts off (ROM flash lock): the TIM5 kick waits.  4 s without a kick resets the chip
    # and the latch holds where it was.  A real 4 KB erase (tens to a few hundred ms) stays well inside.
    e = ringemu.Emu(quiet_mem=True, trace=True, kernel="real")
    e.hw["erase"] = {"at": 5000, "interval": None, "fire": lambda: setattr(e, "flash_erase_ms", erase_ms)}
    e.hw["dirty"] = {"at": 80000, "interval": None, "fire": lambda: e.uc.mem_write(0x878040, bytes(0x20))}    # slot rewrite: erase
    e.command(5500, bytes.fromhex("01250120060400") + b"\x01")
    e.command(5700, bytes.fromhex("16020105"))
    import cmdmap
    e.hw["rtc"] = {"at": 65500, "interval": 60000, "fire": cmdmap.minute_tick(e), "keep": True}
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(100000)
    fired = [ev for ev in e.trace if ev["text"].startswith("WATCHDOG")]
    assert any(ev["text"].startswith("flash erase 0x878000") for ev in e.trace)
    assert bool(fired) == restarts and e.resets == 1 + restarts


@needs_rom
def test_skipped_ticks_change_nothing():
    # 120 s with a measurement in it: stepping xTickCount over ticks that wake no task gives the same packets, tick
    # count and app RAM as running every tick.
    def run(tickless):
        e = ringemu.Emu(quiet_mem=True, image=R09, kernel="real")
        e.tickless = tickless
        e.command(3000, bytes.fromhex("01261220132930"))
        e.command(5000, bytes.fromhex("6901"))
        e.boot()
        with contextlib.redirect_stdout(io.StringIO()):
            e.run(120000)
        return e.notified, e.r32(ringemu.TICK_COUNT), e.stats["exception 15"], bytes(e.uc.mem_read(ringemu.APP_GLOBALS, ringemu.RAM_END - ringemu.APP_GLOBALS))
    every, skipped = run(False), run(True)
    assert len(every[0]) >= 10 and every[1] > 11900 and every == skipped


def test_what_has_no_model_stops_the_run():
    # A ROM function that would only return 0, a register block nobody models, RAM past the chip's end: each names itself
    # and its caller.  Thumb by hand: ldr r1,[pc,#4]; ldr r0,[r1]; bx lr; nop; .word.
    e = ringemu.Emu(quiet_mem=True)
    e.boot()
    code, aes, gate = ringemu.SCRATCH, e.sym("hw_aes_init"), e.sym("platform_pm_set_power_mode")
    def access(address):
        e.uc.mem_write(code, struct.pack("<4HI", 0x4901, 0x6808, 0x4770, 0xBF00, address))
        with contextlib.redirect_stdout(io.StringIO()):
            return e.call(code)
    assert access(ringemu.RAM_END - 4) == e.r32(ringemu.RAM_END - 4) and access(0x40000200) == 0      # the last word of RAM; an allowed block
    with contextlib.redirect_stdout(io.StringIO()):
        e.call(gate)                                                    # an allowed function
        with pytest.raises(ringemu.NotModelled, match=f"hw_aes_init \\({aes:#x}\\) called from {ringemu.CALL_RET:#x}"): e.call(aes)
    for address, what in ((0x40000170, "RTC"), (0x40014000, "HW_AES"), (ringemu.RAM_END, "no RAM"), (0x230000, "no RAM"), (0x284000, "no RAM")):
        if address == 0x230000 and not e.rom: continue                  # the app's own heap in that mode
        with pytest.raises(ringemu.NotModelled, match=f"{address:#x}.*{what}.*pc={code + 2:#x}"): access(address)


@needs_rom
def test_idle_is_skipped_with_the_watchdog_off():
    # A firmware that turns the watchdog off and never kicks it: no reset, and past 4 s the idle time
    # is still skipped (it ran the idle loop pass by pass: some 130,000 a second).
    e = ringemu.Emu(quiet_mem=True, kernel="real")
    e.rom_WDG_Restart = lambda: None
    e.hw["off"] = {"at": 100, "interval": 100, "fire": lambda: e.dlps or e.rom_WDG_Disable(), "keep": True}      # no clock in deep sleep
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(6000)
    assert e.resets == 1 and 0 < e.stats["flash_get_flash_exist"] < 5000


def bare():
    """An emulator with no firmware running, and a store to a register by an instruction."""
    e = ringemu.Emu(quiet_mem=True, trace=True)
    e.boot = lambda: None
    e.wdg_clock()
    e.uc.mem_write(ringemu.SCRATCH, struct.pack("<2H", 0x6001, 0x4770))       # str r1, [r0]; bx lr
    def store(address, value):
        with contextlib.redirect_stdout(io.StringIO()): e.call(ringemu.SCRATCH, address, value)
    return e, store


def run_bare(e, ms):
    with contextlib.redirect_stdout(io.StringIO()): e.run(ms)
    return [ev["t"] for ev in e.trace if "WATCHDOG" in ev["text"]]


WDG, WDG_1S = 0x40006000, 124 | 0xA5 << 16 | 7 << 25      # 125 / 32000 * 255 = 0.996 s


def test_watchdog_is_off_until_started_and_runs_from_its_register():
    e, store = bare()
    e.hw["late"] = {"at": 20000, "interval": None, "fire": lambda: store(WDG, WDG_1S | 3 << 29)}     # nothing on for 20 s: no reset
    e.hw["kick"] = {"at": 20600, "interval": None, "fire": lambda: store(WDG, e.wdg | 1 << 24)}
    e.aon[0x100] = 0x1234
    assert run_bare(e, 60000) == [20600 + 997] and e.resets == 1 and e.wdg == 0     # the kick moved it; off again after the reset
    assert 0x100 not in e.aon and set(ringemu.AON_LATCH) <= e.aon.keys()            # mode 3, reset all: the AON registers go, the latch stays
    e, store = bare()
    store(WDG, WDG_1S | 1 << 29)
    e.aon[0x100] = 0x1234
    assert run_bare(e, 5000) == [997] and e.aon[0x100] == 0x1234                    # mode 1: all but AON
    e, store = bare()
    store(WDG, WDG_1S)                                                              # mode 0: an interrupt and the flag, no reset
    assert run_bare(e, 5000) == [] and e.resets == 0 and e.wdg >> 31 and e.now == 997
    store(WDG, e.wdg)                                                               # write 1 clears the flag
    assert not e.wdg >> 31


def test_the_rom_starts_the_watchdog_only_if_the_app_asked():
    # 0x20037A bit 4, clear in the ROM's own data: the stock image's SystemInit sets it, the ROM looks after the app's entry.
    e, _ = bare()
    e.wdg_start()
    assert e.wdg == 0 and bytes(e.uc.mem_read(0x200379, 2)) == ringemu.WDG_ROM
    for image in (ringemu.IMAGE, R09):
        e = ringemu.Emu(quiet_mem=True, image=image)
        e.boot()
        assert e.wdg == 0
        with contextlib.redirect_stdout(io.StringIO()): e.run(1000)
        assert e.wdg == 31 | 0xA5 << 16 | 15 << 25 | 3 << 29                        # 4.095 s, reset all


def test_aon_watchdog_resets_unless_fed():
    e, store = bare()
    on = 1 | 1 << 2 | 1 << 3 | 2300 << 8                                            # counts in deep sleep, resets the whole chip, 1 s
    store(0x40000190, on)
    assert e.aon_wdg == ringemu.AON_WDG_OFF                                         # write-protected
    store(0x40000198, 1); store(0x40000190, on)
    e.hw["feed"] = {"at": 500, "interval": None, "fire": lambda: store(0x40000194, 1)}
    assert run_bare(e, 5000) == [1500] and e.resets == 1 and e.aon_wdg == ringemu.AON_WDG_OFF
    assert set(ringemu.AON_WDG_LATCH) <= e.aon.keys()


@needs_rom
@pytest.mark.parametrize("kernel", ["model", "real"])
def test_ram_is_noise_after_a_reset_and_the_reason_is_not(kernel):
    # 08 (WDG_SystemReset): what the app had in its RAM and in the buffer RAM is gone, the reset reason comes through.
    def restart():
        e, marks = ringemu.Emu(quiet_mem=True, image=R09, kernel=kernel), (0x20E800, 0x283F00)      # stock uses neither
        def mark():
            for a in marks: e.uc.mem_write(a, b"still here")
        e.hw["mark"] = {"at": 4000, "interval": None, "fire": mark}
        e.command(5000, bytes([8]))
        e.boot()
        with contextlib.redirect_stdout(io.StringIO()):
            e.run(9000)
            assert e.resets == 1 + e.real and e.call(e.sym("reset_reason_get") | 1) == (0xD0 if e.real else 0xD3)
        return [bytes(e.uc.mem_read(a, 10)) for a in marks]
    first = restart()       # real kernel: after the 08 the image restarts once more (reason D0), to add its address to the config block
    assert first == restart() and b"still here" not in first            # the same in every run
    assert any(first[0])                                                # noise (the second is in a heap: the ROM's kernel start zeroes it)


def test_real_time_heart_rate_tracks_fake_pulse():
    ringemu.PULSE_BPM = 60
    e = ringemu.Emu(quiet_mem=True)
    e.command(3000, bytes([0x69, 0x01]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(30000)
    assert e.sched_started
    readings = [n[3] for n in e.notified if n[0] == 0x69 and n[3]]
    assert readings and all(abs(r - 60) <= 2 for r in readings), readings


def test_patched_firmware_streams_every_accelerometer_sample():
    import patch_fw
    patched = ringemu.HERE / "firmware" / "RY02_3.00.33_fullaccel.bin"
    patched.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e = ringemu.Emu(quiet_mem=True, trace=True, image=patched)
    e.hw["motion"] = {"at": 2500, "interval": None, "fire": lambda: e.raise_pin(22)}
    e.command(3000, bytes([0xA1, 0x04]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(6000)
    sent = b"".join(n[3:3 + n[2]] for n in e.notified if n[:2] == bytes([0xA1, 5]))
    fed = b"".join(bytes.fromhex(ev["rx"])[1:] for ev in e.trace if ev["kind"] == "bus" and ev["tx"] == "a7" and ev["t"] >= 3000)
    low6 = lambda b: bytes(v & 0xC0 if i % 2 == 0 else v for i, v in enumerate(b))     # FW12 counter bits out
    assert len(sent) >= 6 * 25 * 2 and low6(sent) == low6(fed)   # every sample the chip read after the command, in order
    assert all(sum(n[:15]) & 0xFF == n[15] for n in e.notified)


def test_bluetooth_update_installs_patched_firmware():
    import patch_fw
    e = ringemu.Emu(quiet_mem=True)                     # starts on stock firmware
    e.ota_start(3000, patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e.hw["motion"] = {"at": 11000, "interval": None, "fire": lambda: e.raise_pin(22)}
    e.command(11500, bytes([0xA1, 0x04]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(14000)
    assert e.resets == 2                                # first-boot config reset, then the reset that ends the update
    assert e.ota["state"] == 5
    assert sum(n[:2] == bytes([0xA1, 5]) for n in e.notified) > 20   # only the patched firmware sends these


def test_motion_only_stream_has_no_gaps_while_still():
    import patch_fw
    e = ringemu.Emu(quiet_mem=True, trace=True)         # starts on stock firmware, installs the patch over Bluetooth
    e.still = True                                      # and no motion interrupt is ever raised
    e.ota_start(3000, patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e.command(11500, bytes([0xA1, 0x07]))
    e.command(71500, bytes([0xA1, 0x08]))
    start = patch_fw.SEQ_MAX - 1000                     # FW12: about 40 s before the counter wraps
    e.hw["seq"] = {"at": 11000, "interval": None, "fire": lambda: e.uc.mem_write(patch_fw.SEQ, start.to_bytes(4, "little"))}
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(80000)
    assert e.resets == 2 and e.ota["state"] == 5
    tx = [(ev["t"], bytes.fromhex(ev["data"])) for ev in e.trace if ev["kind"] == "ble_tx" and ev["data"][:2] == "a1"]
    prev, wraps = start, 0                              # FW12: seq runs on by each packet's samples, no gap, 0 skipped
    for t, n in tx:
        if n[1] != 5: continue
        seq = (n[3] & 63) | (n[5] & 63) << 6 | (n[7] & 63) << 12
        want = prev + n[2] // 6
        wraps += want > patch_fw.SEQ_MAX
        assert seq == (want - patch_fw.SEQ_MAX if want > patch_fw.SEQ_MAX else want), (t, prev, seq)
        prev = seq
    assert wraps == 1
    assert [n[1] for t, n in tx if n[1] != 5] == [7, 8]                     # both commands echoed, no a1 ff
    times = [t for t, n in tx if n[1] == 5]
    samples = sum(n[2] // 6 for t, n in tx if n[1] == 5)
    assert times[0] < 13000 and times[-1] < 72000 and 60 * 24 <= samples <= 61 * 26, (times[:3], times[-3:], samples)
    assert max(b - a for a, b in zip(times, times[1:])) <= 1000                # no gap while still
    assert not any(ev["kind"] == "bus" and ev["dev"] == ringemu.PPG and ev["t"] >= 11500 for ev in e.trace)
    stops = [ev["t"] for ev in e.trace if ev["text"].startswith("os_timer_stop(0x20ba28")]
    assert stops and 71500 < stops[-1] < 80000                                 # back to tap-wait after a1 08


def dropped_link(mode):
    """Patched over Bluetooth, still ring, a1 <mode> at 11.5 s, the phone leaves at 15 s -> (emu, timer stops)."""
    import patch_fw
    e = ringemu.Emu(quiet_mem=True, trace=True)
    e.still = True
    e.ota_start(3000, patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e.hw["motion"] = {"at": 11000, "interval": None, "fire": lambda: e.raise_pin(22)}
    e.command(11500, bytes([0xA1, mode]))
    e.hw["leave"] = {"at": 15000, "interval": None, "fire": e.ble_disconnect}
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(26000)
    assert e.resets == 2 and e.ota["state"] == 5
    assert any(ev["kind"] == "ble_tx" and ev["data"][:4] == "a105" and ev["t"] < 15000 for ev in e.trace)
    return e, [ev["t"] for ev in e.trace if ev["text"].startswith("os_timer_stop(0x20ba28")]


def test_motion_only_stream_ends_when_the_phone_leaves():
    e, stops = dropped_link(0x07)
    assert e.uc.mem_read(0x2098B0, 1)[0] == 0 and e.uc.mem_read(0x20BA3B, 1)[0] == 0    # mode cleared, tap-wait
    assert stops and 15000 < stops[-1] < 25000, stops


def test_raw_stream_mode_survives_the_phone_leaving():
    e, stops = dropped_link(0x04)
    assert e.uc.mem_read(0x2098B0, 1)[0] == 4


def test_double_taps_in_a_real_recording():
    # testdata/taps.csv: 51 s recorded on the ring (firmware version 4) while trying double taps of every kind,
    # then shaking and moving.  Clear, separate double taps end at samples 122 and 242 (gentle) and 278, 308, 319,
    # 366, 397 and 435 (firm); a gentle one at 163 is missed.  Samples 546-720 are shaking and must count nothing.
    import csv, patch_fw
    rows = [r for r in csv.reader((ringemu.HERE / "testdata" / "taps.csv").open()) if r and r[0].isdigit()]
    e = ringemu.Emu(quiet_mem=True, trace=True)         # starts on stock firmware, installs the patch over Bluetooth
    e.ota_start(3000, patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e.recording = [(0, 0, 1000)]
    def start():
        e.recording, e.accel_k = [tuple(int(v) for v in r[2:5]) for r in rows], 0
    e.hw["rec"] = {"at": 12000, "interval": None, "fire": start}
    e.command(12000, bytes([0xA1, 0x07]))
    e.command(11000, bytes([0xA1, 0x09]))              # a1 09 only goes ring -> phone
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(12000 + len(rows) * 40)
    assert e.resets == 2 and e.ota["state"] == 5
    tx = [bytes.fromhex(ev["data"]) for ev in e.trace if ev["kind"] == "ble_tx" and ev["data"][:2] == "a1"]
    assert tx[0][1] == 0xFF and all(sum(n[:15]) & 0xFF == n[15] for n in tx)
    sent, taps = 0, []                                  # first sample of the batch each a1 09 was found in
    for n in tx:
        if n[1] == 5: sent += n[2] // 6
        if n[1] == 9: taps.append((sent, n[2]))
    assert [c for _, c in taps] == list(range(1, len(taps) + 1))
    at = [i for i, _ in taps]
    early = [i for i in at if i <= 440]
    assert len(early) == 8 and all(i <= t < i + 32 for i, t in zip(early, (122, 242, 278, 308, 319, 366, 397, 435))), at
    assert not [i for i in at if 540 <= i <= 720] and len(at) <= 22, at


class MotionLog:
    """docs/FIRMWARE.md "Motion log": the design's integer steps, in Python, fed what the firmware saw."""
    def __init__(self):
        self.prev, self.ws, self.wq, self.wk, self.acc = None, 0, 0, 0, 0
        self.m = dict.fromkeys(("jsum", "s0", "s1", "s2", "vsum", "n", "done", "moving"), 0)

    def batch(self, samples):
        b = dict.fromkeys(self.m, 0)
        for v in samples:
            a = math.isqrt(sum(c * c for c in v))
            if self.prev: b["jsum"] += sum(abs(c - p) for c, p in zip(v, self.prev))
            self.prev = v
            for k in range(3): b[f"s{k}"] += v[k]
            b["n"] += 1
            self.ws, self.wq, self.wk = self.ws + a, self.wq + a * a, self.wk + 1
            if self.wk == 25:
                d = 25 * self.wq - self.ws * self.ws
                b["vsum"], b["done"], b["moving"] = b["vsum"] + (d >> 2), b["done"] + 1, b["moving"] + (d > 24414)
                self.ws = self.wq = self.wk = 0
        if self.m["n"] < 1700:
            for f in b: self.m[f] += b[f]

    def close(self, c):
        """-> (t, record), or None when the closer makes no record."""
        if c == self.acc: return None
        m, t, self.acc = self.m, self.acc, c
        self.m = dict.fromkeys(m, 0)
        if t < 789004800: return None
        s = [m[f"s{k}"] for k in range(3)]
        k = max(range(3), key=lambda k: (abs(s[k]), -k))                   # ties: x before y before z
        pointing = 7 if m["n"] == 0 else 2 * k + (s[k] < 0)
        assert m["jsum"] * 348 < 1 << 32 and m["vsum"] < 1 << 32
        jerk, level = min(m["jsum"] * 348 >> 20, 255), min(math.isqrt(m["vsum"]) * 677 >> 16, 255)
        return t, (60 - min(m["moving"], 60)) | min(m["done"], 60) << 6 | pointing << 12 | jerk << 16 | level << 24


@model_kernel   # the reference takes batches in hook-entry order; only the cooperative model keeps that the merge order
def test_motion_log_builds_a_record_every_minute(tmp_path):
    # FW8b: an hour of scripted motion, minute ticks, A1 07 / 08 for a stretch of tap-wait; each minute's record read
    # back with A1 10 and compared with MotionLog fed the exact batches and closes the firmware ran.
    import cmdmap, patch_fw
    patched = tmp_path / "patched.bin"
    patched.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e = ringemu.Emu(quiet_mem=True, image=patched)
    flat, side = [(0, 0, 1000)], [(-1000, 0, 0)]
    down, ahead = [(0, -1000, 0), (0, -200, 0)], [(1000, 0, 0), (200, 0, 0)]      # |a| 125 / 25 steps: never still
    plan = {0: flat, 10: down, 20: None, 25: flat, 30: flat, 40: side, 50: ahead}  # from minute: pattern (None: the fake spin)
    for r in range(25, 30): plan[r], plan[r + 0.5] = flat, down                     # mixed: half flat, half down
    for at, rec in plan.items():
        e.hw[f"rec{at}"] = {"at": int(at * 60000) + 1, "interval": None, "fire": lambda rec=rec: setattr(e, "recording", rec)}
    e.command(2000, cmdmap.SET_TIME)
    e.command(12000, bytes([0xA1, 0x07]))
    e.command(30 * 60000 + 20000, bytes([0xA1, 0x08]))                              # minutes 32..40: tap-wait
    e.command(40 * 60000 + 1000, bytes([0xA1, 0x07]))
    for r in range(1, 61): e.command(r * 60000 + 500, bytes([0xA1, 0x10]) + struct.pack("<IB", patch_fw.LOG + 0x50, 8))
    e.hw["rtc"] = {"at": 60000, "interval": 60000, "fire": cmdmap.minute_tick(e), "keep": True}
    events = []
    def batch(uc, a, size, _):
        sp, n = e.r(ringemu.UC_ARM_REG_SP), e.r(ringemu.UC_ARM_REG_R4)
        raw = struct.unpack(f"<{n // 2}h", e.uc.mem_read(sp + 0x11, n))
        events.append(("batch", e.resets, [tuple(c >> 6 for c in raw[i:i + 3]) for i in range(0, len(raw), 3)]))
    e.uc.hook_add(ringemu.UC_HOOK_CODE, batch, begin=patch_fw.HOOK, end=patch_fw.HOOK)
    after_close = patch_fw.CLOCK_CALL + 4
    e.uc.hook_add(ringemu.UC_HOOK_CODE, lambda uc, a, size, _: events.append(("close", e.resets, e.r32(patch_fw.CLOCK))),
                  begin=after_close, end=after_close)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(60 * 60000 + 1000)
    assert e.resets == 1 and not e.hung
    ref, want, boot = MotionLog(), [], None
    for kind, resets, arg in events:
        if resets != boot: ref, boot = MotionLog(), resets                         # the boot hook zeroes the block
        if kind == "batch": ref.batch(arg)
        elif (rec := ref.close(arg)): want.append(rec)
    six = 790668000                                                                 # cmdmap.SET_TIME
    assert [t for t, _ in want] == [six + 60 * i for i in range(60)]
    got = [struct.unpack("<II", n[3:11])[::-1] for n in e.notified if n[:3] == bytes([0xA1, 0x10, 8])]
    assert got == want                                                              # 60 records, each read after its close
    rec = {i + 1: r for i, (_, r) in enumerate(want)}
    field = lambda r, lo, bits: rec[r] >> lo & (1 << bits) - 1
    for r in range(2, 11): assert rec[r] == 60 | 60 << 6 | 4 << 12                # flat: still, +z, no jerk, no level
    for r in range(42, 51): assert rec[r] == 60 | 60 << 6 | 1 << 12               # on its side: -x
    for r in range(32, 41): assert rec[r] == 60 | 7 << 12                         # tap-wait: no samples
    # |a| 125 / 25 in turn: jerk 1500 pairs x 100 x 348 >> 20 = 49; every window d = 1560000, level isqrt(60 x 390000) x 677 >> 16 = 49
    for r, axis in [*((r, 3) for r in range(12, 21)), *((r, 0) for r in range(52, 61))]:
        assert rec[r] == 60 << 6 | axis << 12 | 49 << 16 | 49 << 24, (r, hex(rec[r]))
    assert all(20 <= field(r, 0, 6) <= 40 and field(r, 6, 6) == 60 for r in range(27, 31))   # half still
    assert 40 <= field(1, 6, 6) < 60 and 15 <= field(31, 6, 6) < 40 and 0 < field(41, 6, 6) < 60    # partly sampled


STILL_MINUTE = 60 | 7 << 12             # FW8b record of a minute in tap-wait: still 60, sampled 0, pointing 7, no jerk or level


def set_time(h, m):
    bcd = lambda v: v // 10 << 4 | v % 10
    return bytes([0x01, 0x25, 0x01, 0x20, bcd(h), bcd(m), 0, 1])            # 2025-01-20 h:m, as cmdmap.SET_TIME


def log_page(seq, t, records):
    """A motion log page as FW8c writes it: marker, u24 seq and t of slot 0, then the records."""
    return bytes([0x4D]) + seq.to_bytes(3, "little") + struct.pack(f"<I{len(records)}I", t, *records)


def motion_log(tmp_path, cmds=(), pages=None):
    """FW8c: the patched image on a still ring (tap-wait all along: no samples, so the closer alone runs), clock set at 2 s,
    a minute tick every 60 s, pages preloaded into the log area -> emu, not booted.  e.erased: FLASH_ERASE's addresses in the
    log area (the stock first boot erases 0x872000 and 0x873000)."""
    import cmdmap, patch_fw
    patched = tmp_path / "patched.bin"
    patched.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e = ringemu.Emu(quiet_mem=True, image=patched)
    e.still = True
    for p, page in (pages or {}).items(): e.uc.mem_write(patch_fw.AREA + 256 * p, page)
    e.command(2000, cmdmap.SET_TIME)
    for t, cmd in cmds: e.command(t, cmd)
    e.hw["rtc"] = {"at": 60000, "interval": 60000, "fire": cmdmap.minute_tick(e), "keep": True}
    e.erased = []
    e.uc.hook_add(ringemu.UC_HOOK_CODE, lambda uc, a, size, _: e.r(ringemu.UC_ARM_REG_R0) >= patch_fw.AREA and e.erased.append(e.r(ringemu.UC_ARM_REG_R0)),
                  begin=patch_fw.FLASH_ERASE, end=patch_fw.FLASH_ERASE)
    return e


def fetch(e, at, start=0):
    """The phone loop of the design (FW8d) from `at`: a1 0d <watermark> until a head with n = 0, watermark = head seq + n,
    again after a busy reply -> ([(seq, minute, record)], [(from, head seq, minute, n)]), filled while e runs."""
    got, heads, st = [], [], {"w": start, "seen": None, "wait": False, "done": False}
    def tick():
        if st["seen"] is None: st["seen"] = len(e.notified)
        for n in e.notified[st["seen"]:]:
            if n[:2] != bytes([0xA1, 0x0D]): continue
            if n[2] == 0xFE: st["wait"] = False
            elif n[2] == 0x80:
                st["seq"], st["t"], st["left"] = struct.unpack("<IIB", n[3:12])
                heads.append((st["w"], st["seq"], st["t"], st["left"]))
                st["done"] = st["left"] == 0
            else:
                for j in range(n[2]):
                    got.append((st["seq"], st["t"], struct.unpack_from("<I", n, 3 + 4 * j)[0]))
                    st["seq"], st["t"], st["left"] = st["seq"] + 1, st["t"] + 60, st["left"] - 1
            if n[2] != 0xFE and st["left"] == 0: st["wait"], st["w"] = False, st["seq"]
        st["seen"] = len(e.notified)
        if not st["done"] and not st["wait"]:
            pkt = (bytes([0xA1, 0x0D]) + struct.pack("<I", st["w"])).ljust(15, bytes(1))
            e.ble_write(pkt + bytes([sum(pkt) & 0xFF]))
            st["wait"] = True
    e.hw[f"fetch{at}"] = {"at": at, "interval": 300, "fire": tick, "keep": True}
    return got, heads


def replies(e, sub):
    return [n for n in e.notified if n[:2] == bytes([0xA1, sub])]


def test_motion_log_survives_a_reset_and_a_gap_starts_a_page(tmp_path):
    # FW8c: 20 records, a chip reset (08: the boot starts a new page; the emulator keeps the clock through it), the clock
    # set to 06:30, then to 08:00: four pages, seqs running on; a1 0e right after the reset sees the 20 records in flash.
    import patch_fw
    e = motion_log(tmp_path, cmds=[(1230000, bytes([0x08])), (1245000, bytes([0xA1, 0x0E])), (1290000, set_time(6, 30)),
                                   (2430000, set_time(8, 0))])
    got, heads = fetch(e, 50 * 60000)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(52 * 60000)
    assert e.resets == 2 and not e.hung and not e.erased
    assert replies(e, 0x0E)[0][2:11] == struct.pack("<IIB", 0, 20, 0)          # oldest 0, next 20, logging
    six = 790668000
    pages = [bytes(e.uc.mem_read(patch_fw.AREA + 256 * p, 256)) for p in range(48)]
    count = lambda pg: next((i for i in range(62) if pg[8 + 4 * i:12 + 4 * i] == b"\xff" * 4), 62)
    kept = [(int.from_bytes(pg[1:4], "little"), struct.unpack_from("<I", pg, 4)[0], count(pg)) for pg in pages[:4]]
    assert kept == [(0, six, 20), (20, six + 1200, 2), (22, six + 1800, 20), (42, six + 7200, 12)]
    assert all(pg[0] == 0x4D and pg[8 + 4 * n:] == b"\xff" * (248 - 4 * n) for pg, (_, _, n) in zip(pages, kept))
    assert all(pg == b"\xff" * 256 for pg in pages[4:])
    want = [(s0 + i, t0 + 60 * i, STILL_MINUTE) for s0, t0, n in kept for i in range(n)]
    assert len(got) >= 50 and got == want[:len(got)]                            # fetched at 50 min: page 3 still growing
    assert [h[:2] for h in heads] == [(0, 0), (20, 20), (22, 22), (42, 42), (len(got), len(got))]   # a page per request
    assert heads[-1][2:] == (0, 0)                                              # from = next: n = 0


def test_motion_log_wraps_keeping_the_newest_day(tmp_path):
    # FW8c: pages 0..46 preloaded full (seq 0..2913, as 47 x 62 minutes before the clock's 06:00); the firmware fills page 47,
    # then page 0 erases sector 0 once.  The phone fetches everything from 0: the oldest 16 pages are gone, the rest (and
    # so the newest 1440 minutes) comes back in one seq run.  The stock history area ends byte-identical to a stock run's.
    import cmdmap, patch_fw
    six = 790668000
    base = six - 60 * 47 * 62
    rec = lambda s: s * 2654435761 & 0x7FFFFFFF                                 # any record but blank
    pages = {p: log_page(62 * p, base + 60 * 62 * p, [rec(62 * p + i) for i in range(62)]) for p in range(47)}
    cmds = [(30 * 60000, bytes([0xA1, 0x0E])), (75 * 60000, bytes([0xA1, 0x0E])), (75 * 60000 + 500, bytes([0xA1, 0x0D]) + struct.pack("<I", 1000)),
            (75 * 60000 + 1000, bytes([0xA1, 0x0D]) + struct.pack("<I", 99999))]
    e = motion_log(tmp_path, cmds=cmds, pages=pages)
    got, heads = fetch(e, 76 * 60000)
    stock = ringemu.Emu(quiet_mem=True)                                         # the same 80 minutes on the stock image
    stock.still = True
    stock.command(2000, cmdmap.SET_TIME)
    stock.hw["rtc"] = {"at": 60000, "interval": 60000, "fire": cmdmap.minute_tick(stock), "keep": True}
    for emu in (e, stock):
        emu.boot()
        with contextlib.redirect_stdout(io.StringIO()):
            emu.run(80 * 60000)
    assert e.resets == 1 and not e.hung
    assert e.erased == [patch_fw.AREA]                                          # sector 0, once
    history = lambda emu: bytes(emu.uc.mem_read(0x872000, 0xB000))
    assert history(e) == history(stock) and history(e) != b"\xff" * 0xB000     # stock history as stock writes it
    assert replies(e, 0x0E)[0][2:11] == struct.pack("<IIB", 0, 47 * 62 + 29, 0)  # before the wrap: 29 records in page 47
    oldest, nxt, state = struct.unpack("<IIB", replies(e, 0x0E)[1][2:11])   # after: the oldest seq jumped by 16 pages
    assert oldest == 16 * 62 and state == 0 and 47 * 62 + 62 < nxt < 47 * 62 + 62 + 16
    tx = replies(e, 0x0D)
    assert tx[0][2:12] == bytes([0x80]) + struct.pack("<IIB", 1000, base + 60 * 1000, 62 - 8)  # from inside page 16
    assert [n[2] for n in tx[1:19]] == [3] * 18 and tx[1][3:7] == struct.pack("<I", rec(1000))
    assert tx[19][2:12] == bytes([0x80]) + struct.pack("<IIB", 99999, 0, 0)  # from >= next: n = 0
    assert [s for s, t, r in got] == list(range(oldest, len(got) + oldest)) and got[-1][0] >= nxt - 1
    assert heads[0][:2] == (0, oldest)                                      # from older than kept: the oldest record
    assert got[:31 * 62] == [(s, base + 60 * s, rec(s)) for s in range(oldest, 47 * 62)]
    new = got[31 * 62:]
    assert all(r == STILL_MINUTE for s, t, r in new) and [t for s, t, r in new] == [new[0][1] + 60 * i for i in range(len(new))]
    assert len(got) >= 1440 and new[0][1] >= six
    page0 = bytes(e.uc.mem_read(patch_fw.AREA, 16))
    assert page0[:4] == bytes([0x4D]) + (47 * 62 + 62).to_bytes(3, "little")
    assert bytes(e.uc.mem_read(patch_fw.AREA + 256, 0xF00)) == b"\xff" * 0xF00  # rest of sector 0 erased


def test_motion_log_stops_on_foreign_data(tmp_path):
    # FW8c: the first page of a sector holds a byte that is neither 0x4D nor blank: the log stops (state 1), nothing is
    # written or erased.
    import patch_fw
    foreign = bytes(range(1, 17))
    e = motion_log(tmp_path, cmds=[(5 * 60000, bytes([0xA1, 0x0E]))], pages={0: foreign})
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(5 * 60000 + 2000)
    assert not e.erased and e.uc.mem_read(patch_fw.LOG + 0x4F, 1)[0] == 1
    assert bytes(e.uc.mem_read(patch_fw.AREA, 0x3000)) == foreign + b"\xff" * (0x3000 - 16)
    assert replies(e, 0x0E)[0][2:11] == struct.pack("<IIB", 0, 0, 1)


def test_motion_log_answers_busy_while_the_send_ring_is_full(tmp_path):
    # FW8c: one full page; the link takes no notification from 10 s to 13 s.  The first a1 0d queues its 22 packets, the
    # second finds them waiting and answers busy; both go out in order once the link takes them again.
    t0 = 790668000 - 3720
    e = motion_log(tmp_path, cmds=[(10000, bytes([0xA1, 0x0D]) + bytes(4)), (11000, bytes([0xA1, 0x0D]) + bytes(4))],
                   pages={0: log_page(0, t0, list(range(1, 63)))})
    stock_call = e.rom_SystemCall_Stack
    def blocked():
        if e.arg(0) == 0x3108 and 9500 < e.now < 13000:
            e.uc.mem_write(e.arg(7), bytes(1))
            return 0
        return stock_call()
    e.rom_SystemCall_Stack = blocked
    e.hw["credits"] = {"at": 13000, "interval": 500, "fire": lambda: e.spawn("ble:done", 0x82A5CE | 1), "keep": True}
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(16000)
    tx = replies(e, 0x0D)
    assert [n[2] for n in tx] == [0x80] + [3] * 20 + [2, 0xFE]
    assert tx[0][3:12] == struct.pack("<IIB", 0, t0, 62)
    assert b"".join(n[3:3 + 4 * n[2]] for n in tx[1:-1]) == struct.pack("<62I", *range(1, 63))
    assert all(sum(n[:15]) & 0xFF == n[15] for n in tx)


def worn(image):
    """30 s on a moving finger with the phone connected -> (accelerometer interrupts, double-tap packets, resets)."""
    e = ringemu.Emu(quiet_mem=True, trace=True, image=image)
    e.command(2500, bytes([0x03]))
    e.wear(3000)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(33000)
    return (sum(ev["kind"] == "irq" and ev.get("pin") == 22 for ev in e.trace),
            sum(n[:2] == bytes([0xA1, 9]) for n in e.notified), e.resets)


def test_wearing_the_ring_interrupts_stock_only_to_wake():
    interrupts, taps, resets = worn(ringemu.IMAGE)
    assert 0 < interrupts <= 10 and taps == 0 and resets == 1      # reset 1 is the first-boot config write


def test_wearing_the_patched_ring_sends_no_taps():
    # Firmware version 2 kept double clicks on the interrupt pin while sampling: about 8 interrupts a second here.
    interrupts, taps, resets = worn(ringemu.HERE / "firmware" / "RY02_3.00.33_fullaccel.bin")
    assert interrupts <= 10 and taps == 0 and resets == 1


def light(on_ms, off_ms=None, leave_ms=None, credits=None, cmds=(), ms=44000):
    """Patched over Bluetooth, live heart rate from 11.5 s, a1 0a at on_ms -> (emu, a1 packets with times, queue reads).
    credits: notifications the link takes per 500 ms from on_ms (default: all), or a function of the time giving it.
    e.waiting: most packets ever waiting in the firmware's send ring."""
    import patch_fw
    ringemu.PULSE_BPM = 60
    e = ringemu.Emu(quiet_mem=True, trace=True)
    e.ota_start(3000, patch_fw.patch(ringemu.IMAGE.read_bytes()))
    stock_call, sent, e.waiting = e.rom_SystemCall_Stack, collections.Counter(), 0
    def slow_link():                                    # the stack refuses a notify once this interval's credits are used
        if credits and e.arg(0) == 0x3108 and e.now > on_ms and not e.services[e.arg(2) - 1]["uuid"].startswith(ringemu.OTA_UUID):
            if sent[e.now // 500] >= (credits(e.now) if callable(credits) else credits):
                e.uc.mem_write(e.arg(7), bytes(1))
                return 0
            sent[e.now // 500] += 1
        return stock_call()
    e.rom_SystemCall_Stack = slow_link
    if credits:     # credits back each interval: the stack's "send data complete" makes the app callback 0x829970 call 0x82A5CE
        e.hw["credits"] = {"at": on_ms, "interval": 500, "fire": lambda: e.spawn("ble:done", 0x82A5CE | 1), "keep": True}
    def queued(uc, addr, size, _):                      # QUEUE_PACKET entry
        r, w = struct.unpack("<HH", uc.mem_read(patch_fw.TX_RING, 4))
        e.waiting = max(e.waiting, (w - r) % 128)
    e.uc.hook_add(ringemu.UC_HOOK_CODE, queued, begin=patch_fw.QUEUE_PACKET, end=patch_fw.QUEUE_PACKET)
    e.command(11500, bytes([0x69, 0x01]))
    if on_ms: e.command(on_ms, bytes([0xA1, 0x0A]))
    if off_ms: e.command(off_ms, bytes([0xA1, 0x0B]))
    if leave_ms: e.hw["leave"] = {"at": leave_ms, "interval": None, "fire": e.ble_disconnect}
    for t, cmd in cmds: e.command(t, cmd)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(ms)
    assert e.resets == 2 and e.ota["state"] == 5
    tx = [(ev["t"], bytes.fromhex(ev["data"])) for ev in e.trace if ev["kind"] == "ble_tx" and ev["data"][:2] == "a1"]
    reads = [(ev["t"], bytes.fromhex(ev["rx"])) for ev in e.trace if ev["kind"] == "bus" and ev["dev"] == ringemu.PPG and ev["tx"] == "41"]
    return e, tx, reads


def test_light_samples_arrive_in_order():
    e, tx, reads = light(15000, 40000)
    assert [n[1] for t, n in tx if n[1] != 0x0C] == [0x0A, 0x0B]           # both echoed, no a1 ff
    light_tx = [(t, n) for t, n in tx if n[1] == 0x0C]
    assert all(3 <= n[2] <= 12 and n[2] % 3 == 0 and not any(n[3 + n[2]:15]) for t, n in light_tx)
    assert all(sum(n[:15]) & 0xFF == n[15] for t, n in tx)
    sent = b"".join(n[3:3 + n[2]] for t, n in light_tx)
    fed = b"".join(rx for t, rx in reads if 15000 < t < 40000)
    assert len(sent) >= 3 * 20 * 10 and sent == fed                       # every queued sample, in order, only while on
    assert light_tx[-1][0] < 40000 and any(t > 40000 for t, rx in reads)  # a1 0b stops them, the drain goes on
    readings = [n[3] for n in e.notified if n[0] == 0x69 and n[3]]
    assert readings and all(abs(r - 60) <= 2 for r in readings), readings  # the stock algorithm saw the same samples


def test_light_mode_ends_when_the_phone_leaves():
    import patch_fw
    e, tx, reads = light(15000, leave_ms=20000)
    assert any(n[1] == 0x0C and t < 20000 for t, n in tx)
    assert any(t > 20500 for t, rx in reads), "no queue read after the phone left"
    assert e.uc.mem_read(patch_fw.LIGHT, 1)[0] == 0


def test_light_samples_leave_room_on_a_slow_link():
    # circaA restarted the real ring about 30 s into a light recording (2026-11-13); not reproduced here.  What is: on a
    # link slower than the samples, the copy filled the stock send ring (128 slots, no full check) and overwrote unsent
    # packets, the stock 69 readings with them.
    e, tx, reads = light(15000, credits=2)              # 4 notifications a second; light alone makes about 10
    assert e.waiting < 127                              # the ring never wrapped onto unsent packets
    assert sum(n[1] == 0x0C for t, n in tx) > 40
    readings = [n[3] for n in e.notified if n[0] == 0x69 and n[3]]
    assert readings and all(abs(r - 60) <= 2 for r in readings), readings


def test_light_copy_ends_with_the_measurement():
    # ca0001 on the real ring: the stock stop 30.5 s after 69 01 with the copy still on killed the ring ~8 s later.
    e, tx, reads = light(15000, cmds=[(46000, bytes([0x69, 0x01])), (48000, bytes([0xA1, 0x0A]))], ms=50000)
    light_tx = [t for t, n in tx if n[1] == 0x0C]
    assert any(t < 42000 for t in light_tx)
    assert any(46000 < t < 48000 for t, rx in reads)                      # measuring again, copy off: no a1 0c
    assert not [t for t in light_tx if 42000 <= t < 48000], light_tx[-5:]
    assert any(t > 48000 for t in light_tx)                              # a1 0a turns it back on
    assert [n[1] for t, n in tx if n[1] != 0x0C] == [0x0A, 0x0A]           # both echoed


def test_light_mode_off_keeps_stock_behaviour():
    e, tx, reads = light(None)
    assert reads and not any(n[1] == 0x0C for t, n in tx)
    readings = [n[3] for n in e.notified if n[0] == 0x69 and n[3]]
    assert readings and all(abs(r - 60) <= 2 for r in readings), readings


@needs_rom
@pytest.mark.parametrize("patched, site, fault", [(False, 0x83A400, (0x83A482, 0x0, 0xF20)),          # ring: pc 0x83A482
                                                  (False, 0x83A090, (0x83A26E, 0x20C194, 0x1080)),     # ring: r5 0x1080
                                                  (True, 0x83A400, None), (True, 0x83A090, None)])
def test_measurement_stop_inside_the_ppg_batch(tmp_path, patched, site, fault):
    # FW17.  The live-HR stop (hub, priority 2) preempts qc_app (priority 1) half way through the PPG batch and sets the
    # work-area pointer 0x20850C to 0; the algorithm reloads it and stores into ROM: HardFault (r4 = the pointer).  Here
    # qc_app is held inside the last batch before the stop until the stop is due.  Stock faults; the patch runs the
    # batch with the scheduler suspended, so the stop comes right after it: no fault, the measurement still ends.
    import patch_fw, sweep
    ringemu.PULSE_BPM = 60
    img = tmp_path / "fw.bin"
    img.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()) if patched else ringemu.IMAGE.read_bytes())
    e = ringemu.Emu(quiet_mem=True, trace=True, image=img, kernel="real")
    stop = 3000 + 30490                                     # 69 01 + 30.5 s: the live-HR stop (seen at 33,493 ms)
    held = sweep.hold_batch(e, lambda now: (site, stop + 20 - now) if stop - 330 <= now < stop else None)
    got, clears, enter = [], [], e.exc_enter
    def exc_enter(n):
        if n == 3: got.append(tuple(e.r(r) for r in (ringemu.UC_ARM_REG_PC, ringemu.UC_ARM_REG_R4, ringemu.UC_ARM_REG_R5)))
        return enter(n)
    e.exc_enter = exc_enter
    e.uc.hook_add(ringemu.UC_HOOK_MEM_WRITE, lambda uc, acc, a, size, v, _: clears.append((e.now, v)),
                  begin=patch_fw.WORK_PTR, end=patch_fw.WORK_PTR)
    e.command(3000, bytes([0x69, 0x01]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(40000)
    assert len(held) == 1 and held[0][1] >= stop                             # one batch, held across the stop instant
    if fault:
        assert got[:1] == [fault], [tuple(map(hex, g)) for g in got]
        assert e.resets == 2                                                 # the ROM handler spins, the watchdog resets
    else:
        assert not got and e.resets == 1, [ev["text"] for ev in e.trace if ev["kind"] in ("fault", "reset")]
        assert clears[-1][1] == 0 and clears[-1][0] >= held[0][1]            # the stop ran, after the batch
        readings = [n[3] for n in e.notified if n[0] == 0x69 and n[3]]
        assert readings and all(abs(r - 60) <= 2 for r in readings), readings


def test_memory_read_answers_rom_ram_and_flash_and_refuses_the_rest():
    import patch_fw
    img = patch_fw.patch(ringemu.IMAGE.read_bytes())
    asks = [(0x824400, 12), (0x200040, 4), (0x20000C, 4), (0x0, 4),          # flash, RAM (vector slots 16 and 3), ROM
            (0x43F40, 12),                                                   # the last 12 bytes of the ROM's .data image
            (0x43F44, 9), (0x880000, 1), (0x215FFC, 8), (0x40000000, 4), (0xE000ED00, 4), (0xFFFFFFFC, 8), (0x824400, 0), (0x824400, 13)]
    e = ringemu.Emu(quiet_mem=True, trace=True)
    e.ota_start(3000, img)
    for i, (a, n) in enumerate(asks): e.command(12000 + 200 * i, bytes([0xA1, 0x10]) + struct.pack("<IB", a, n))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(16000)
    assert e.resets == 2 and e.ota["state"] == 5 and not any(ev["text"].startswith("CRASH") for ev in e.trace)
    got = [n for n in e.notified if n[:2] == bytes([0xA1, 0x10])]
    assert len(got) == len(asks) and all(sum(n[:15]) & 0xFF == n[15] for n in got)
    assert got[0][2:15] == bytes([12]) + img[0x450:0x45C]                     # the image's bytes
    assert got[1][2:7] == bytes([4]) + struct.pack("<I", 0x82B7C5)          # RAM: the app's handler in slot 16
    hook = struct.unpack("<I", got[2][3:7])[0]                               # slot 3 holds the fault hook (appended code)
    assert got[2][2] == 4 and hook == e.r32(0x20000C) and len(ringemu.IMAGE.read_bytes()) < hook - 0x824000 + 0x50 < len(img)
    assert got[3][2:7] == bytes([4]) + bytes(e.uc.mem_read(0, 4))         # the ROM dump, or the emulator's filler
    assert got[4][2:15] == bytes([12]) + bytes(e.uc.mem_read(0x43F40, 12))
    assert all(n[2] == 0xFF and not any(n[3:15]) for n in got[5:])          # refused: past ROM, flash and RAM, peripherals, wrap, len 0 and 13


def aon_reads(e, at_ms, asks):
    """Schedule a1 12 <reg> <count> requests 200 ms apart from at_ms."""
    for i, (reg, n) in enumerate(asks): e.command(at_ms + 200 * i, bytes([0xA1, 0x12]) + struct.pack("<HB", reg, n))


def test_aon_read_answers_the_registers_and_refuses_the_rest(tmp_path):
    import patch_fw
    patched = tmp_path / "patched.bin"
    patched.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e = ringemu.Emu(quiet_mem=True, trace=True, image=patched)
    e.hw["set"] = {"at": 9000, "interval": None, "fire": lambda: e.aon.update({0x100: 0xBEEF, 0x1DE: 0x1234})}
    asks = [(0x1C0, 6), (0x1CC, 6), (0x14, 1), (0x100, 1), (0x1DE, 1),
            (0x1E0, 1), (0x1DA, 4), (0x15, 1), (0x14, 0), (0x14, 7), (0xFFFE, 1)]    # past 0x1DE, odd, count 0 and 7, wrap
    aon_reads(e, 10000, asks)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(13000)
    got = [n for n in e.notified if n[:2] == bytes([0xA1, 0x12])]
    assert len(got) == len(asks) and all(sum(n[:15]) & 0xFF == n[15] for n in got)
    for n, (reg, k) in zip(got[:5], asks):
        assert n[2] == k and list(struct.unpack_from(f"<{k}H", n, 3)) == [e.aon.get(r, 0) for r in range(reg, reg + 2 * k, 2)]
    assert got[3][3:5] == bytes.fromhex("efbe") and got[4][3:5] == bytes.fromhex("3412")
    assert all(n[2] == 0xFF and not any(n[3:15]) for n in got[5:])
    assert e.resets == 1                                # only the first-boot config write
    pc = (e.aon[0x1C2] << 17) | (e.aon[0x1C0] << 1)
    assert pc == 0x12B08                                # its WDG_SystemReset spin, latched and kept through the boot


@model_kernel
def test_crash_record_is_written_and_lost_with_the_restart():
    import patch_fw, ringprobe
    e = ringemu.Emu(quiet_mem=True, trace=True)
    e.ota_start(3000, patch_fw.patch(ringemu.IMAGE.read_bytes()))
    def crash():                                        # a task jumps to where nothing is; its stack in the chip's RAM
        e.uc.mem_write(patch_fw.CURRENT_TCB, struct.pack("<I", 0x20F000))
        e.spawn("crash", 0x10000000, (0x11, 0x22, 0x33, 0x44))
        e.tasks[-1].ctx[ringemu.UC_ARM_REG_SP] = 0x215F00
    kept = before_resets(e, patch_fw.REC, 60)
    e.command(12000, bytes([0xA1, 0x11]))
    e.hw["crash"] = {"at": 13000, "interval": None, "fire": crash}
    e.command(20000, bytes([0xA1, 0x11]))
    e.command(21000, bytes([0xA1, 0x11, 0x01]))
    e.command(22000, bytes([0x08]))                     # stock: restarts the ring through WDG_SystemReset
    e.command(30000, bytes([0xA1, 0x11]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(32000)
    assert e.resets == 4 and e.ota["state"] == 5        # update, the fault (its spin ended by the watchdog), 08
    got = [n for n in e.notified if n[:2] == bytes([0xA1, 0x11])]
    assert [n[2] for n in got] == list(range(6)) * 4 and all(sum(n[:15]) & 0xFF == n[15] for n in got)
    reads = [b"".join(n[3:15] for n in got[i:i + 6]) for i in range(0, 24, 6)]
    first, fault, cleared, reset = [struct.unpack("<18I", d[:72]) for d in reads]
    reasons = [r[2] for r in (first, fault, cleared, reset)]
    assert first[:2] == fault[:2] == reset[:2] == (1, e.hardfault_vec)         # RAM is lost with every reset: always boot 1, no record
    assert not any(first[3:] + fault[3:] + cleared[3:] + reset[3:]) and "no record" in ringprobe.decode(reads[1])
    fault, reset = (struct.unpack("<15I", r) for r in kept[-2:])               # as the restarts found them
    hang = next(ev["t"] for ev in e.trace if ev["text"].startswith("HANG (HardFault: b ."))
    assert 13000 <= hang < next(ev["t"] for ev in e.trace if ev["text"].startswith("CHIP RESET #3")) <= hang + ringemu.WDG_TIMEOUT_MS
    assert fault[:4] == (patch_fw.REC_MAGIC, 1, 1, 0x20F000)                              # a HardFault in boot 1
    assert fault[4:8] == (0x11, 0x22, 0x33, 0x44) and fault[10:12] == (0x10000000, 1 << 24) and fault[12:14] == (0x215F00 - 32, 0xFFFFFFFD)
    wdg = next(ev["text"] for ev in e.trace if ev["text"].startswith("WDG_SystemReset(") and ev["t"] >= 22000)
    assert reset[:3] == (patch_fw.REC_MAGIC, 2, 1)                                        # a reset the image asked for
    assert [reset[4], reset[5]] == [int(x, 16) for x in wdg[16:-1].split(", ")[:2]]
    if e.rom:   # reset reasons, word +12 of each read: the fault no longer goes through WDG_SystemReset(3, 5)
        assert reasons == [0xD3, 1, 1, 0xD3]                               # end of the update, the watchdog, 08


def on_and_off(image, reads, off_ms=605000, on_ms=750000):
    """Image installed over Bluetooth, clock set to 06:00 at 12 s, HR log every 5 min, minute ticks, a1 0f at reads;
    a calibrated ring (four offsets of 100) on the finger, taken off at off_ms, back on at on_ms.  The optical chip's
    reflection registers are faked (FW15a): 19500 on the finger, -200 off; its light queue is the stock fake."""
    import cmdmap
    e = ringemu.Emu(quiet_mem=True, trace=True)
    skin = {"on": True}
    def chan(base):
        if base == 0xC8: return 20000 if skin["on"] else 300
        if base == 0xC5: return 500
        if base == 0xBF and not e.uc.mem_read(0x20D5C9, 1)[0]: return chan(0xC8)   # once equal, which enables the reading
        return 400
    stock_ppg = e.ppg_read
    def ppg(st, v):
        reg = st["reg"]
        if 0xBC <= reg <= 0xCA and not (st["tx"] and st["tx"][0] == 0x41):
            base = 0xBC + (reg - 0xBC) // 3 * 3
            return (chan(base) << 4) >> 8 * (reg - base) & (0x0F if reg - base == 2 else 0xFF)
        return stock_ppg(st, v)
    e.ppg_read = ppg
    cal = lambda uc, a, size, _: uc.mem_write(0x2086B8, bytes([100, 0] * 4))    # after 0x83286C copies the stored one
    e.uc.hook_add(ringemu.UC_HOOK_CODE, cal, begin=0x832870, end=0x832870)
    e.hw["off"] = {"at": off_ms, "interval": None, "fire": lambda: skin.update(on=False)}
    e.hw["on"] = {"at": on_ms, "interval": None, "fire": lambda: skin.update(on=True)}
    e.ota_start(3000, image)
    e.command(12000, cmdmap.SET_TIME)
    e.command(13000, bytes.fromhex("16020105"))
    for t in reads: e.command(t, bytes([0xA1, 0x0F]))
    e.hw["rtc"] = {"at": 60000, "interval": 60000, "fire": cmdmap.minute_tick(e), "keep": True}
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(1010000)
    assert e.resets == 2 and e.ota["state"] == 5
    return e


@pytest.mark.skipif(ringemu.KERNEL == "real", reason="compares a stock and a patched run byte for byte; under the real kernel the patch's extra cycles move the samples")
def test_wear_state_and_when_it_changed():
    import patch_fw
    ringemu.PULSE_BPM = 60
    six = 790668000                                     # cmdmap.SET_TIME, 2025-01-20 06:00:00, in seconds since 2000
    reads = [30000, 350000, 355000, 640000, 645000, 1000000, 1005000]
    e = on_and_off(patch_fw.patch(ringemu.IMAGE.read_bytes()), reads)
    got = [bytes(n) for n in e.notified if n[:2] == bytes([0xA1, 0x0F])]
    assert len(got) == len(reads) and all(sum(n[:15]) & 0xFF == n[15] and not any(n[7:15]) for n in got)
    state = [(n[2], int.from_bytes(n[3:7], "little")) for n in got]
    assert state[0] == (0, 0)                           # no verdict yet: unknown, not "worn"
    assert state[1] == (1, six + 300)                   # first measurement (06:05) on the finger
    assert state[3][0] == 2 and 0 <= 605 - (state[3][1] - six) < 60        # off at 605 s, the minute it happened
    assert state[5][0] == 1 and 0 < state[5][1] - six - 750 < 60           # back on at 750 s, the next check found it
    assert state[1] == state[2] and state[3] == state[4] and state[5] == state[6]   # repeated reads, same answer
    stock = on_and_off(ringemu.IMAGE.read_bytes(), reads)
    assert [n for n in stock.notified if n[0] == 0xA1] == [bytes([0xA1, 0xFF]) + bytes(13) + b"\xa0"] * len(reads)
    log = lambda em: bytes(em.uc.mem_read(0x878000, 0x100))
    assert log(e) == log(stock) and e.uc.mem_read(0x8780EC, 1)[0] == 60     # the hook only observes
    assert [n for n in e.notified if n[0] != 0xA1] == [n for n in stock.notified if n[0] != 0xA1]


def test_bluetooth_update_restores_stock_firmware(tmp_path):
    import patch_fw
    patched = tmp_path / "patched.bin"
    patched.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e = ringemu.Emu(quiet_mem=True, image=patched)      # starts on the patched firmware
    e.ota_start(3000, ringemu.IMAGE.read_bytes())
    e.hw["motion"] = {"at": 11000, "interval": None, "fire": lambda: e.raise_pin(22)}
    e.command(11500, bytes([0xA1, 0x04]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(14000)
    assert e.resets == 2 and e.ota["state"] == 5
    after = [n for n in e.notified if n[0] == 0xA1]
    assert after and not any(n[1] == 5 for n in after), after   # the stream runs, but at the stock 1-a-second rate


def ry02_updates(images, asks=()):
    """A ring on the stock RY02 firmware; the phone sends each image 14 s apart from 3 s and asks the version (93) 11 s
    after each, then sends the commands in asks (ms, bytes).  Returns the emulator, every value the staged image's ctrl_flag took (read every 50 ms), the times the
    ROM's own check_image_chksum was entered, and the version answers."""
    e = ringemu.Emu(quiet_mem=True, trace=True)
    flags, rom_checks = [], []
    def probe():
        v = struct.unpack("<H", e.uc.mem_read(ringemu.OTA_TMP + 2, 2))[0]
        if flags[-1:] != [v]: flags.append(v)
    e.hw["probe"] = {"at": 2900, "interval": 50, "fire": probe, "keep": True}
    check = e.sym("check_image_chksum")
    e.uc.hook_add(ringemu.UC_HOOK_CODE, lambda *a: rom_checks.append(e.now), begin=check, end=check)
    for i, image in enumerate(images):
        t = 3000 + 14000 * i
        if i == 0: e.ota_start(t, image)
        else: e.hw[f"again{i}"] = {"at": t - 500, "interval": None, "fire": lambda t=t, image=image: e.ota_start(t, image)}
        e.command(t + 11000, bytes([0x93]))
    for t, c in asks: e.command(t, c)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(3000 + 14000 * len(images))
    assert e.ota["state"] == 5 and not any(ev["text"].startswith("CRASH") for ev in e.trace)
    return e, flags, rom_checks, [bytes(n[1:15]) for n in e.notified if n[0] == 0x93 and any(n[1:15])]


def test_bluetooth_update_installs_the_built_image_the_vendors_way():
    # ca0009 (R09-18): ctrl_flag as stock and a recomputed digest.  Each update: staged "not ready" (0x0981), the ROM's
    # check passes, the running firmware marks it ready (0x0901), the reset copies it (0x0801: used).  Stock installs
    # it, it installs itself, and stock again.  The check is the ROM's code (its Python copy without the dump); the
    # copy is the emulator's model of the ROM's boot step (Emu.rom_boot_copy).
    import patch_fw
    stock = ringemu.IMAGE.read_bytes()
    built = patch_fw.patch(stock)
    assert built == patch_fw.patch(stock) and struct.unpack_from("<H", built, ringemu.OTA_HDR + 2)[0] == 0x0981
    assert built[ringemu.OTA_HDR + 0x174:ringemu.OTA_HDR + 0x194] != stock[ringemu.OTA_HDR + 0x174:ringemu.OTA_HDR + 0x194]
    e, flags, rom_checks, versions = ry02_updates([built, built, stock])
    assert e.resets == 4 and flags == [0xFFFF] + [0x0981, 0x0901, 0x0801] * 3
    python_checks = [ev["text"].split()[-1] for ev in e.trace if "ROM integrity check" in ev["text"]]
    assert (len(rom_checks), python_checks) == ((3, []) if e.rom else (0, ["pass"] * 3))
    assert versions == [b"3.00.33_ca0009", b"3.00.33_ca0009", b"3.00.33_250117"]
    app = bytes(e.uc.mem_read(ringemu.APP_BASE, len(stock) - ringemu.OTA_HDR))
    assert app[2:4] == b"\x01\x09" and app[:2] + app[4:] == stock[ringemu.OTA_HDR:ringemu.OTA_HDR + 2] + stock[ringemu.OTA_HDR + 4:]


def test_damaged_built_image_is_not_installed():
    # The safety net ca0009 relies on: one changed payload bit, the check fails, nothing marks the image ready, the
    # reset leaves stock in place.
    import patch_fw
    stock = ringemu.IMAGE.read_bytes()
    image = bytearray(patch_fw.patch(stock))
    image[0x10000] ^= 1
    struct.pack_into("<I", image, 0x0C, sum(image[ringemu.OTA_HDR:]) & 0xFFFFFFFF)
    e, flags, rom_checks, versions = ry02_updates([bytes(image)])
    assert e.resets == 2 and flags == [0xFFFF, 0x0981] and versions == [b"3.00.33_250117"]
    assert [ev["text"].split()[-1] for ev in e.trace if "ROM integrity check" in ev["text"]] == ([] if e.rom else ["FAIL"])
    assert len(rom_checks) == bool(e.rom)
    assert bytes(e.uc.mem_read(ringemu.APP_BASE + 4, len(stock) - ringemu.OTA_HDR - 4)) == stock[ringemu.OTA_HDR + 4:]


# ---- ca0010: the pulse as measured (docs/FIRMWARE.md "Honest pulse").  Every case runs stock too: what it invents.
CA10 = ringemu.HERE / "firmware" / "RY02_3.00.33_ca0010.bin"
PULSE_OUT = (0x830CCC, 0x830CD0)        # the two returns of the pulse getter 0x830CC2
ASLEEP = 0x20B9C8                       # the sleep state as the heart-rate log's tick reads it (0x82D120); 0 = awake


@pytest.fixture(scope="module")
def ca10():
    import patch_fw
    out = patch_fw.patch(ringemu.IMAGE.read_bytes(), 10)
    CA10.write_bytes(out)
    return out


def ry02_pulse(image, bpm, force=None, asleep=False):
    """Lying still, clock 06:04, heart-rate log on (every 5 minutes), the minute tick at 10 s starts the 06:05
    measurement, a live 69 01 from 38 s, the day's log (command 15) at 72 s.  With `force` the pulse getter returns
    that value to every caller: the model's light gives the algorithm no pulse under 40 and never none.  With `asleep`
    the sleep state byte is set to 2 once the measurement runs: the model has no night.  Returns the 06:05 slot as
    command 15 shows it (0 when the day has no record) and the live values of the ten replies that carry one."""
    import cmdmap
    old, ringemu.PULSE_BPM = ringemu.PULSE_BPM, bpm
    try:
        e = ringemu.Emu(quiet_mem=True, image=image, kernel="model")
        e.still = True
        for t, c in ((3000, "0125012006040001"), (3500, "16020105"), (38000, "6901"), (72000, "1580e38e67")): e.command(t, bytes.fromhex(c))
        e.hw["rtc"] = {"at": 10000, "interval": 60000, "fire": cmdmap.minute_tick(e), "keep": True}
        for a in PULSE_OUT if force is not None else ():
            e.uc.hook_add(ringemu.UC_HOOK_CODE, lambda uc, *x: uc.reg_write(ringemu.UC_ARM_REG_R0, force), begin=a, end=a)
        if asleep: e.hw["asleep"] = {"at": 12000, "interval": None, "fire": lambda: e.uc.mem_write(ASLEEP, b"\x02")}
        e.boot()
        with contextlib.redirect_stdout(io.StringIO()):
            e.run(75000)
    finally:
        ringemu.PULSE_BPM = old
    log = [n for n in e.notified if n[0] == 0x15]
    slots = log[1][6:15] + b"".join(n[2:15] for n in log[2:]) if log[1:] else bytes(288)    # no record: one packet, 15 ff
    filled = {i: v for i, v in enumerate(slots) if v}       # the emulator's clock jumps 37 h (2^32 / 32000 s) in the minute tick: slot 232
    assert len(slots) >= 288 and set(filled) <= {232}
    live = [n[3] for n in e.notified if n[:3] == bytes([0x69, 1, 0])]
    assert len(live) == 11 and not live[0]                  # the answer to the command, then 25.5 s later ten 500 ms apart
    return filled.get(232, 0), set(live[1:])


@pytest.mark.parametrize("bpm, force, asleep, ours, stock_log, stock_live", [
    (60, 35, False, 35, range(40, 50), range(95, 99)),      # under 40: stock stores a random 40..49 and sends a random 95..98
    (130, None, False, 130, range(95, 105), [130]),         # over 120 with a still hand: stock stores a random 95..104
    (110, None, True, 111, range(90, 100), [111]),          # 100 and up asleep (the model's 110 measures as 111): a random 90..99
    (60, 0, False, 0, range(40, 50), range(95, 99))])       # no value: ca0010 stores nothing and sends 0
def test_ry02_pulse_is_stored_and_sent_as_measured(ca10, bpm, force, asleep, ours, stock_log, stock_live):
    log, live = ry02_pulse(ringemu.IMAGE, bpm, force, asleep)
    assert log in stock_log and live <= set(stock_live)
    assert ry02_pulse(CA10, bpm, force, asleep) == (ours, {ours})


def test_update_installs_ca0010_over_ca0009_and_the_earlier_commands_answer(ca10):
    import patch_fw
    ca9 = patch_fw.patch(ringemu.IMAGE.read_bytes())
    assert hashlib.sha256(ca9).hexdigest().startswith("5f7d8aacf67556ee")     # the committed fullaccel.bin, unchanged
    asks = [(28300 + 300 * i, bytes.fromhex(c)) for i, c in enumerate(("a111", "a10e", "a10f", "a1100000820004", "a10a", "a10b"))]
    e, flags, rom_checks, versions = ry02_updates([ca9, ca10], asks)
    assert e.resets == 3 and flags == [0xFFFF] + [0x0981, 0x0901, 0x0801] * 2
    assert versions == [b"3.00.33_ca0009", b"3.00.33_ca0010"]
    a1 = lambda sub: [n for n in e.notified if n[:2] == bytes([0xA1, sub])]
    assert [n[2] for n in a1(0x11)] == list(range(6)) and len(a1(0x0E)) == len(a1(0x0F)) == len(a1(0x0A)) == len(a1(0x0B)) == 1
    assert a1(0x10)[0][2:7] == b"\x04" + bytes(e.uc.mem_read(0x820000, 4)) and not a1(0xFF)
    assert bytes(e.uc.mem_read(ringemu.APP_BASE + 4, len(ca10) - ringemu.OTA_HDR - 4)) == ca10[ringemu.OTA_HDR + 4:]


def heap(e):
    """(data free, data lowest-ever free, data total) from the ROM's heap words."""
    w = struct.unpack("<6I", e.uc.mem_read(ringemu.HEAP_WORDS, 24))
    return w[0], w[2], w[4]


def leave_free(e, at_ms, free, buffer_free=None):
    """At at_ms take the data heap down to `free` bytes (and the buffer heap to `buffer_free`), standing in for what
    the ring's closed code holds."""
    def fill():
        e.call(e.sym("pvPortMalloc"), 0, heap(e)[0] - free - 8)
        if buffer_free is not None:
            e.call(e.sym("pvPortMalloc"), 1, 8)                     # the buffer heap starts on first use
            e.call(e.sym("pvPortMalloc"), 1, e.r32(ringemu.HEAP_WORDS + 4) - buffer_free - 8)
    e.hw["fill"] = {"at": at_ms, "interval": None, "fire": fill}


@needs_rom
def test_rom_heap_holds_through_the_light_restart_scenario():
    # The ring (FW16b, idle): data heap 528 free of 29,688, lowest ever 448.  Here: 69 01, a1 0a, a link taking 12-16
    # notifications a second with stalls of 1.2 to 2.5 s, the stock stop at 42 s, 30 s idle, from the ring's 528.
    stalls = ((20000, 21500), (27000, 29000), (35000, 36200), (40500, 43000))
    credits = lambda now: 0 if any(a <= now < b for a, b in stalls) else 6 + now // 500 % 3
    seen, lowest = [], {}
    orig_boot = ringemu.Emu.boot
    def boot(e):
        leave_free(e, 11400, 528)
        e.hw["heap"] = {"at": 11500, "interval": 250, "fire": lambda: seen.append(heap(e))}
        seen.clear()
        orig_boot(e)
    try:
        ringemu.Emu.boot = boot
        e, tx, reads = light(12000, credits=credits, ms=72000)
    finally:
        ringemu.Emu.boot = orig_boot
    assert seen[0][2] == 0x73F8                                            # same total as the ring
    assert sum(n[1] == 0x0C for t, n in tx) > 200                          # the stream ran
    assert all(f == 528 for f, low, tot in seen[-40:])                     # back to idle after the stop
    assert min(low for f, low, tot in seen) >= 528 - 48                    # the app holds at most two 24-byte blocks
    assert not any(ev["kind"] == "heap" or "HANG" in ev["text"] for ev in e.trace)


@needs_rom
def test_rom_heap_exhaustion_hangs_until_the_watchdog():
    # What the ROM does when an allocation fails: os_mem_alloc(data) tries the data heap, then the buffer heap; when
    # both are full, 0x11124 -> vAssertHandler, which the stock SystemInit turned on (0x200378 |= 0x26): interrupts
    # off, spin.  The chip goes silent; only a watchdog restarts it.
    e = ringemu.Emu(quiet_mem=True, trace=True)
    e.command(3000, bytes([0x69, 0x01]))
    leave_free(e, 2900, 0, 0)                           # the app's 12-byte blocks need 24
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(12000)
    fail = next(ev["t"] for ev in e.trace if ev["kind"] == "heap")
    hang = next(ev["t"] for ev in e.trace if ev["text"].startswith("HANG (ROM assert)"))
    reset = next(ev["t"] for ev in e.trace if ev["text"].startswith("CHIP RESET #2"))
    assert 3000 <= fail == hang and hang < reset <= hang + ringemu.WDG_TIMEOUT_MS     # 4 s after the last kick (real kernel: before the hang)
    assert not any(ev["kind"] == "ble_tx" and hang < ev["t"] < reset for ev in e.trace)    # silent while hung
    assert e.call(e.sym("reset_reason_get")) == 1       # no WDG_SystemReset: the default the ROM set at boot


@needs_rom
def test_rom_watchdog_latch_shows_the_hang_after_the_restart(tmp_path):
    # ca0004 on a ring that hangs (heap exhausted -> ROM assert spin, interrupts off) and is restarted by its watchdog: the
    # phone's a1 12 after the restart reads the hang's pc from the latch; the stock boot left it alone (its self-test runs
    # only while the latched lr is 0).
    import patch_fw, ringprobe
    patched = tmp_path / "patched.bin"
    patched.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e = ringemu.Emu(quiet_mem=True, trace=True, image=patched)
    e.command(3000, bytes([0x69, 0x01]))
    leave_free(e, 2900, 0, 0)
    aon_reads(e, 10000, [(0x1C0, 6), (0x1CC, 6), (0x14, 1)])
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(11000)
    hang = next(ev["t"] for ev in e.trace if ev["text"].startswith("HANG (ROM assert)"))
    assert e.resets == 2 and hang < next(ev["t"] for ev in e.trace if ev["text"].startswith("CHIP RESET #2")) <= hang + ringemu.WDG_TIMEOUT_MS
    assert not any(ev["text"].startswith("WDG_Config(0x1, 0x0, 0x0") and ev["t"] > hang for ev in e.trace)   # no self-test
    got = [n for n in e.notified if n[:2] == bytes([0xA1, 0x12])]
    v = {}
    for n, reg in zip(got, (0x1C0, 0x1CC, 0x14)): v.update(zip(range(reg, reg + 2 * n[2], 2), struct.unpack_from(f"<{n[2]}H", n, 3)))
    text = ringprobe.decode_aon(v)
    assert "watchdog latch: pc 0x00008d38" in text      # the ROM's assert spin
    assert "AON 0x15 (reset-reason byte, re-armed to 1 at boot) 0x01" in text


def before_resets(e, at, n):
    """The n bytes of RAM at `at` as each reset finds them: afterwards they are gone."""
    kept, reset = [], e.reset
    def keep(mode=None):
        kept.append(bytes(e.uc.mem_read(at, n)))
        reset(mode)
    e.reset = keep
    return kept


def latch(e):
    """The watchdog latch as the AON registers hold it: (pc, lr)."""
    return e.aon[0x1C2] << 17 | e.aon[0x1C0] << 1, e.aon[0x1C6] << 16 | e.aon[0x1C4]


CODE = 0x215E00                 # chip RAM (a1 10 reads it): a task's code that faults on its first instruction
LOAD = 0x6808                   # ldr r0, [r1]  with r1 = 0x30000000: nothing is mapped there
FRAME_MSP = 0x215C00            # a hand-made exception frame in chip RAM


def fault_case(case):
    """(task setup, expected latch lr) for a fault from the modelled scheduler; the frame sp - 32 = 0x215EE0."""
    import patch_fw
    task = {"pc": 0x10001234, "lr": 0x0824ABCD, "sp": 0x215F00, "regs": {}}
    sel, expect = case
    if expect in ("ldr", "before"):     # the faulting instruction's bytes (ldr, nop), or the two nops before it
        task["pc"] = CODE
    return sel, task, {"pc": 0x10001234, "lr": 0x0824ABCD, "sp": 0x215F00 - 32, "exc": 0xFFFFFFFD, "tcb": 0x20F000,
                       "r4": 0x44444444, "r11": 0xBBBBBBBB, "xpsr": 1 << 24, "dead": patch_fw.UNREADABLE | 0x1234,
                       "ldr": LOAD | 0xBF00 << 16, "before": 0xBF00BF00, "bad": patch_fw.BAD_FRAME, "zero": 0}.get(expect, expect)


@model_kernel
@pytest.mark.parametrize("case", [(0, "pc"), (1, "lr"), (8, "sp"), (9, "exc"), (10, "tcb"), (13, "r4"), (20, "r11"),
                                  (7, "xpsr"), (12, "dead"), (12, "ldr"), (11, "before"), (99, "pc"), (0, "bad"),
                                  (8, 0x23F000 - 32), (0, "msp"), (8, "msp"), (15, "zero")])
def test_fault_hook_leaves_the_selected_word_in_the_latch(tmp_path, case):
    # ca0006: a1 13 picks the word; a task faults (thread mode, PSP; or the handler entered on MSP with a hand-made frame);
    # the hook records, spins, the watchdog resets the chip 4 s later, and a1 12 after the boot reads pc = the spin and
    # lr = the word.  The selector echoes, reads back, and is 0 again after the restart.  One fault only: the hook never
    # faults itself, also for an unreadable pc (selector 12) or a frame outside the chip's RAM.  A word of 0 (r6 here)
    # spins at FAULT_SPIN + 2 with lr = EXC_RETURN: a latched lr of 0 would make the boot's self-test overwrite the latch.
    import patch_fw, ringprobe
    img = tmp_path / "patched.bin"
    img.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()))
    sel, task, expect = fault_case(case)
    e = ringemu.Emu(quiet_mem=True, trace=True, image=img)
    msp = expect == "msp"
    if msp: expect = 0x08246789 if sel == 0 else FRAME_MSP
    elif case[1] == 0x23F000 - 32 or case[1] == "bad": task["sp"] = 0x23F000      # emulator RAM, past the chip's 88 KB
    def crash():
        e.uc.mem_write(patch_fw.CURRENT_TCB, struct.pack("<I", 0x20F000))
        e.uc.mem_write(CODE - 4, struct.pack("<4H", 0xBF00, 0xBF00, LOAD, 0xBF00))        # nop, nop, ldr, nop
        if msp:                 # entry as for a fault in handler mode: frame on MSP, lr = 0xFFFFFFF1
            e.uc.mem_write(FRAME_MSP, struct.pack("<8I", 1, 2, 3, 4, 12, 0x0824ABCD, 0x08246789, 1 << 24))
            e.spawn("HardFault", e.r32(0x20000C))
            e.tasks[-1].ctx.update({ringemu.UC_ARM_REG_SP: FRAME_MSP, ringemu.UC_ARM_REG_LR: 0xFFFFFFF1})
            return
        e.spawn("crash", task["pc"], (0x11, 0x30000000, 0x33, 0x44))
        e.tasks[-1].ctx.update({ringemu.UC_ARM_REG_SP: task["sp"], ringemu.UC_ARM_REG_LR: task["lr"],
                                ringemu.UC_ARM_REG_R4: 0x44444444, ringemu.UC_ARM_REG_R11: 0xBBBBBBBB})
    kept = before_resets(e, patch_fw.REC, 60)
    e.command(10000, bytes([0xA1, 0x13, sel]))
    e.command(10200, bytes([0xA1, 0x13, 0xFF]))
    e.hw["crash"] = {"at": 11000, "interval": None, "fire": crash}
    e.command(19000, bytes([0xA1, 0x13, 0xFF]))
    aon_reads(e, 19200, [(0x1C0, 6), (0x1CC, 6), (0x14, 1)])
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(20000)
    hang = next(ev["t"] for ev in e.trace if ev["text"].startswith("HANG (HardFault: b ."))
    assert e.resets == 2 and hang < next(ev["t"] for ev in e.trace if ev["text"].startswith("CHIP RESET #2")) <= hang + ringemu.WDG_TIMEOUT_MS
    assert sum(ev["text"].startswith("CRASH") for ev in e.trace) == (0 if msp else 1)       # no second fault
    sels = [n[2] for n in e.notified if n[:2] == bytes([0xA1, 0x13])]
    assert sels == [sel, sel, 0]
    zero = expect == 0
    assert latch(e) == ((patch_fw.FAULT_SPIN + 2, 0xFFFFFFFD) if zero else (patch_fw.FAULT_SPIN, expect)), [hex(v) for v in latch(e)]
    rec = struct.unpack("<15I", kept[-1])       # the RAM record is still written (and lost with the restart)
    assert rec[:2] == (patch_fw.REC_MAGIC, 1) and rec[13] == (0xFFFFFFF1 if msp else 0xFFFFFFFD)
    got = [n for n in e.notified if n[:2] == bytes([0xA1, 0x12])]
    v = {}
    for n, reg in zip(got, (0x1C0, 0x1CC, 0x14)): v.update(zip(range(reg, reg + 2 * n[2], 2), struct.unpack_from(f"<{n[2]}H", n, 3)))
    assert f"HardFault, word <selector name unknown after reset> = {expect:#010x}" in ringprobe.decode_aon(v)
    assert not any(ev["text"].startswith("WDG_Config(0x1, 0x0, 0x0") and ev["t"] > hang for ev in e.trace)   # no self-test
    assert ringprobe.FAULT_SPIN == patch_fw.FAULT_SPIN


BUSY = 0x23D000                 # spare emulator RAM (cleared at a reset): test code, its flag at BUSY + 0x800


def add_busy_task(e):
    """After Emu.boot(): the test's priority-3 task at BUSY, created just before app_main (the kernel's heap starts after boot())."""
    services = e.boot_chain.pop()
    def chain():
        entry = services()
        assert e.call(e.sym("xTaskCreate"), BUSY | 1, BUSY + 0x7E0, 128, 0, 3, BUSY + 0x7F0) == 1
        return entry
    e.boot_chain.append(chain)


@needs_rom
@pytest.mark.parametrize("where, sel", [("task", 0), ("task", 1), ("irq", 0), ("irq", 8), ("irq", 9)])
def test_fault_hook_real_kernel_thread_psp_and_nested_msp(tmp_path, monkeypatch, where, sel):
    # Real kernel: a priority-3 task (thread mode, PSP) or an interrupt handler (IRQ 5, handler mode: the frame on MSP)
    # loads from an unmapped address.  The hook spins in handler mode; nothing kicks; the watchdog resets the chip and
    # latches pc = the spin, lr = the selected word: the faulting pc, the task's lr (the busy loop's bl return), the MSP
    # frame address (as the record's sp), EXC_RETURN 0xFFFFFFF1 (nested).
    import patch_fw
    img = tmp_path / "patched.bin"
    img.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e = ringemu.Emu(quiet_mem=True, trace=True, image=img, kernel="real")
    monkeypatch.setattr(ringemu, "UPPER_HEAP", (ringemu.UPPER_HEAP[0] - 1024, ringemu.UPPER_HEAP[1]))   # room for the test's task
    code = patch_fw.asm(f"""
    loop:
        ldr   r0, =0x{BUSY + 0x800:x}
        ldr   r0, [r0]
        cmp   r0, #0
        bne   fault
        movs  r0, #10
        bl    0x{e.sym("vTaskDelay"):x}
        b     loop
    fault:
        ldr   r1, =0x30000000
        ldr   r0, [r1]
        b     loop
    """, BUSY)
    handler = patch_fw.asm("ldr r1, =0x30000000\nldr r0, [r1]\nbx lr", BUSY + 0x100)
    boot = e.boot
    def task_boot():
        boot()
        e.uc.mem_write(BUSY, code)
        e.uc.mem_write(BUSY + 0x100, handler)
        e.uc.mem_write(BUSY + 0x7E0, b"busy\0")
        add_busy_task(e)
    def fire():
        if e.dlps:          # an interrupt while the chip is up
            e.hw["fault"] = {"at": e.now + 1, "interval": None, "fire": fire}
            return
        if where == "task": return e.w32(BUSY + 0x800, 1)
        e.w32(0x200000 + 4 * (16 + 5), BUSY + 0x100 | 1)
        e.nv_en |= 1 << 5
        e.pend(16 + 5)
    e.boot = task_boot
    kept = before_resets(e, patch_fw.REC, 60)
    e.command(10000, bytes([0xA1, 0x13, sel]))
    e.naps = False      # an interrupt out of nowhere needs a chip that is up
    e.hw["fault"] = {"at": 11000, "interval": None, "fire": fire}
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(17000)
    fired = [ev["t"] for ev in e.trace if ev["text"].startswith("WATCHDOG")]
    assert len(fired) == 1 and 11000 < fired[0] <= 11200 + ringemu.WDG_TIMEOUT_MS and e.resets == 2       # up within 100 ms, the task's next look 100 ms on
    assert any(ev["text"].startswith("HANG (HardFault: b .") for ev in e.trace)
    assert sum(ev["kind"] == "fault" for ev in e.trace) == 1             # the hook did not fault
    rec = struct.unpack("<15I", kept[-1])
    pc_at = BUSY + 0x102 if where == "irq" else BUSY + code.index(bytes.fromhex("0868"))
    assert rec[:2] == (patch_fw.REC_MAGIC, 1) and rec[10] == pc_at
    assert rec[13] == (0xFFFFFFF1 if where == "irq" else 0xFFFFFFFD)
    assert (0x203000 <= rec[12] < 0x203800) == (where == "irq")         # the frame on MSP (main stack) or a task stack
    expect = {0: pc_at, 1: rec[9], 8: rec[12], 9: rec[13]}[sel]
    assert latch(e) == (patch_fw.FAULT_SPIN, expect), [hex(v) for v in latch(e)]


def test_patched_normal_run_kicks_as_stock(tmp_path):
    # ca0006, 60 s with two live measurements: no restart, no fault, one watchdog kick per TIM5 tick (the app task's, as
    # stock: FW16f's handler kicks are gone); a1 11 answers 6 packets; the fault selector reads 0.
    import patch_fw
    img = tmp_path / "patched.bin"
    img.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()))
    ringemu.PULSE_BPM = 60
    e = ringemu.Emu(quiet_mem=True, trace=True, image=img)
    e.command(3000, bytes([0x69, 0x01]))
    e.command(40000, bytes([0x69, 0x01]))
    e.command(60000, bytes([0xA1, 0x11]))
    e.command(60200, bytes([0xA1, 0x13, 0xFF]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(61000)
    readings = [n[3] for n in e.notified if n[0] == 0x69 and n[3]]
    assert readings and all(abs(r - 60) <= 2 for r in readings), readings
    assert e.resets == 1 and not any(ev["text"].startswith(("HANG", "CRASH", "FAULT")) for ev in e.trace)
    assert 28 <= e.stats["WDG_Restart"] <= 31
    assert [n[2] for n in e.notified if n[:2] == bytes([0xA1, 0x11])] == list(range(6))
    assert [n[2] for n in e.notified if n[:2] == bytes([0xA1, 0x13])] == [0]


@needs_rom
@pytest.mark.parametrize("patched", [True, False])
def test_starved_app_task_restarts_patched_as_stock(tmp_path, monkeypatch, patched):
    # The app task held off the CPU for 10 s by a priority-3 busy task (real kernel): no kick for 4 s, the watchdog
    # restarts the ring at about 24 s, stock and ca0006 alike (ca0005's stand-in kicks carried it through; removed).
    import patch_fw
    img = tmp_path / "patched.bin"
    img.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()) if patched else ringemu.IMAGE.read_bytes())
    e = ringemu.Emu(quiet_mem=True, trace=True, image=img, kernel="real")
    monkeypatch.setattr(ringemu, "UPPER_HEAP", (ringemu.UPPER_HEAP[0] - 1024, ringemu.UPPER_HEAP[1]))   # room for the test's task
    code = patch_fw.asm(f"""
    loop:
        ldr   r0, =0x{BUSY + 0x800:x}
        ldr   r0, [r0]
        cmp   r0, #0
        bne   spin
        movs  r0, #10
        bl    0x{e.sym("vTaskDelay"):x}
        b     loop
    spin:
    """ + "    nop\n" * 480 + "    b     loop\n", BUSY)       # long blocks: the emulator's cost is per block
    boot = e.boot
    def busy_boot():
        boot()
        e.uc.mem_write(BUSY, code)
        e.uc.mem_write(BUSY + 0x7E0, b"busy\0")
        add_busy_task(e)
    e.boot = busy_boot
    e.hw["busy"] = {"at": 20000, "interval": None, "fire": lambda: e.w32(BUSY + 0x800, 1)}
    e.hw["free"] = {"at": 30000, "interval": None, "fire": lambda: e.w32(BUSY + 0x800, 0)}
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(26000)
    fired = [ev["t"] for ev in e.trace if ev["text"].startswith("WATCHDOG")]
    assert fired and 23000 <= fired[0] <= 24200 and e.resets == 2
    assert BUSY <= latch(e)[0] < BUSY + 0x400                      # the latch: where the CPU was kept busy


needs_flash = pytest.mark.skipif(not (ringemu.FLASH_FILE and ringemu.FLASH_FILE.exists() and ringemu.ROM_FILE and ringemu.ROM_FILE.exists()),
                                 reason="needs the ROM dump and the ring's flash dump firmware/flash_ring.bin (both untracked)")


@needs_flash
def test_real_upper_stack_answers_over_hci():
    # The upper stack from the ring's flash runs as UpperStackTask (priority 5 from the ROM config) and brings the
    # controller up over the ROM's hci_if; the phone connects, finds the services over ATT, and the 03 answer comes back
    # as a GATT notification through the stack's queues, credits and ACL.
    e = ringemu.Emu(quiet_mem=True, trace=True, kernel="real", stack="real")
    sent, write = [], e.rom_hci_if_write
    e.rom_hci_if_write = lambda: sent.append(bytes(e.uc.mem_read(e.arg(0), e.arg(1)))) or write()
    e.command(3000, bytes([0x03]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(5000)
    ops = [struct.unpack_from("<H", p, 1)[0] for p in sent if p[0] == 1]
    assert ops[:3] == [0x1009, 0x1002, 0x1005] and 0x2002 in ops and ops.index(0x200A) < ops.index(0x2016)   # advertising, then the link
    assert {"6e40fff0", ringemu.OTA_UUID} <= {s["uuid"][:8] for s in e.services}
    assert e.notified[-1][:2] == bytes([0x03, 0x00]) and e.resets == 1
    tcb = e.r32(0x207564)
    assert e.cstr(tcb + 0x34) == "UpperStac" and e.r32(tcb + 0x2C) == 5
    assert struct.unpack("<H", e.uc.mem_read(0x207660, 2))[0] == ringemu.LE_ACL_BUFS      # every ACL credit back


@needs_flash
def test_real_upper_stack_holds_a_stalled_light_stream(tmp_path):
    # Light stream at 12 notifications a second, then 4.5 s with no traffic.  The controller's 10 buffers fill, the stack's
    # 10 notification credits (0x207784) run out and server_send_data refuses (exit 3, not a missing buffer); the app
    # retries (os_delay 20) without reaching its 20-refusal drop and stays clear of the 4 s watchdog; the samples that
    # arrive come in order once the link is back (the patch's light copy skips samples rather than fill the send ring).
    import patch_fw, sweep
    img = tmp_path / "patched.bin"
    img.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e = ringemu.Emu(quiet_mem=True, trace=True, image=img, kernel="real", stack="real")
    e.link_rate, e.link_stalls = 12, ((15000, 19500),)
    blocks, credits, retry = sweep.app_blocks(e), [], [0]
    e.uc.hook_add(ringemu.UC_HOOK_MEM_WRITE, lambda uc, a, ad, s, v, _: credits.append((e.now, v & 0xFFFF)), begin=sweep.CREDITS, end=sweep.CREDITS + 1)
    e.uc.hook_add(ringemu.UC_HOOK_MEM_WRITE, lambda uc, a, ad, s, v, _: retry.__setitem__(0, max(retry[0], v & 0xFF)), begin=sweep.RETRY, end=sweep.RETRY)
    e.uc.hook_add(ringemu.UC_HOOK_CODE, lambda *a: pytest.fail("server_send_data refused"), begin=sweep.NO_BUF, end=sweep.NO_BUF)
    e.command(3000, bytes([0x69, 0x01]))
    e.command(4000, bytes([0xA1, 0x0A]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(36000)
    light = [(ev["t"], bytes.fromhex(ev["data"])) for ev in e.trace if ev["kind"] == "ble_tx" and ev["data"][:4] == "a10c"]
    reads = b"".join(bytes.fromhex(ev["rx"]) for ev in e.trace if ev["kind"] == "bus" and ev["dev"] == ringemu.PPG and ev["tx"] == "41" and ev["t"] > 4000)
    sent = b"".join(n[3:3 + n[2]] for t, n in light)
    it = iter(reads[i:i + 3] for i in range(0, len(reads), 3))
    assert len(sent) > 1500 and all(any(s == r for r in it) for s in (sent[i:i + 3] for i in range(0, len(sent), 3)))   # in order
    assert not any(15000 <= t < 19500 for t, n in light) and light[-1][0] > 19500
    assert min(v for t, v in credits if t > 4000) == 0 and credits[-1][1] == ringemu.LE_ACL_BUFS
    assert 0 < retry[0] < 20
    assert max(g[0] for g in blocks["gaps"] if g[1] > 3000) < 2100 and e.resets == 1


@needs_rom
def test_rom_lower_stack_answers_hci():
    # The ROM's reset handler runs the Bluetooth lower stack's whole init (three more register models, rombootprobe.py);
    # then the upper stack's HCI init goes through the real hci_if and low_stack_task's dispatcher, and the ROM's own HCI
    # layer gives the answers the emulator's controller gives in stack mode (ringemu.ROM_HCI; LE buffers 251 x 10).
    import rombootprobe
    b = rombootprobe.boot()
    assert b.pc == rombootprobe.OS_SCHED_START and ("low_stack_task", 0x1460B, 0xC00 // 4, 6) in b.tasks
    assert sum((s + 15) & ~7 for t, s, at in b.allocs if t == 1 and at >= 0x14000) == 10184     # its buffer-heap blocks
    got = dict(rombootprobe.hci(b))
    for op, evs in got.items():     # one Command Complete each, status 0
        assert len(evs) == 1 and evs[0][:2] == b"\x04\x0e" and struct.unpack_from("<HB", evs[0], 4) == (op, 0), hex(op)
    assert {op: got[op][0][7:] for op in ringemu.ROM_HCI} == ringemu.ROM_HCI


@needs_rom
def test_rom_lower_stack_spins_with_interrupts_masked():
    # Read off the code, run here with the hardware held busy: the bzdma command write on the packet TX path (0x152FE)
    # waits for its busy bit under os_lock with no bound; the radio port (0x226A2) gives up after 1,000,000 polls, all
    # masked (about 0.6 s at 40 MHz); the baseband ISR loops while an unmasked status bit it has no handler for stays
    # set; a baseband write while the MAC sleeps only asks for the wake-up and does not wait.
    import rombootprobe as rb
    b = rb.boot()
    back, masked, primask = rb.spin(b, 0x152FE, (0, 0), 0x40058460, 0x400)
    assert not back and primask and masked > 10_000_000
    back, masked, primask = rb.spin(b, 0x226A2, (0x10, 0), 0x40051244, 0x8000)
    assert back and 20_000_000 < masked < 30_000_000 and not primask
    assert not rb.spin(b, 0x35C, (), 0x400500BE, 1)[0]
    assert rb.spin(b, 0x225CC, (0xDA, 0x100), 0x400500BE, 0, asleep=True)[0]


@needs_flash
@pytest.mark.parametrize("hold_ms, resets", [(600, 1), (4500, 2)])
def test_lower_stack_masked_hold_at_a_connection_event(tmp_path, hold_ms, resets):
    # What the lower stack's code can do (docs/FIRMWARE.md "Lower stack"): mask interrupts at a connection event, about
    # 0.6 s per radio-port timeout, without a bound in a bzdma or ISR spin.  One timeout is survived; a hold past the
    # watchdog resets the patched image too (sweep.py --hold).
    import patch_fw
    img = tmp_path / "patched.bin"
    img.write_bytes(patch_fw.patch(ringemu.IMAGE.read_bytes()))
    e = ringemu.Emu(quiet_mem=True, trace=True, image=img, kernel="real", stack="real")
    done, stock = [], e.conn_event
    def conn_event():
        if not done and e.now >= 8000:
            done.append(e.now)
            e.busy(hold_ms)
        return stock()
    e.conn_event = conn_event
    e.command(3000, bytes([0x03]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(16000)
    assert done and e.resets == resets
    assert any("WATCHDOG" in ev["text"] for ev in e.trace) == (resets == 2)


@needs_flash
def test_rom_patch_ram_part_is_encrypted_in_flash():
    # The ROM loads the patch's RAM part through its AES engine (ROM 0x5082; key select 1: a key derived from the efuse
    # page at flash 0x800095 / 0x8000A7, which reads as erased once the ring runs).  The dump holds the ciphertext:
    # what runs here (Emu.rom_patch) is the decrypted copy in the RAM of a running ring.
    import math
    f = ringemu.FLASH_FILE.read_bytes()
    _, _, flags, image_id, _, _ = struct.unpack_from("<BBHHHI", f, 0x3000)
    exe, load, n = struct.unpack_from("<3I", f, 0x301C)
    assert (image_id, flags & 2, flags >> 4 & 7, exe, load & 0xFFFFFF, n) == (0x2792, 2, 1, 0x203800, 0x809404, 0x3510)
    ent = lambda b: -sum(c / len(b) * math.log2(c / len(b)) for c in collections.Counter(b).values())
    assert ent(f[0x9404:0x9404 + n]) > 7.9 and ent(f[0x3400:0x9404]) < 7.2       # ciphertext; the flash part is plain code
    assert f[0x95:0xB8] == b"\xff" * 0x23


@needs_flash
@pytest.mark.skipif(not (ringemu.PATCH_RAM.exists() and ringemu.PATCH_FLASH.exists()), reason="needs the R09's dumps in firmware/dump_r09_20261221")
@pytest.mark.parametrize("name", ["RY02", "RT09"])
def test_rom_patch_hooks_and_free_heap_are_the_rings(name):
    # The patch's entry (0x203801) runs before the app, as on a ring, and stock then runs through its hooks.  Compared with
    # the RAM of the ring: every hook pointer into the patch (the one at 0x201AC8 is set later, by the lower stack), and the
    # heap, to the byte for the R09 on its own flash; the RY02's ring had 528 bytes of the data heap free (FW16b).
    flash = ringemu.HERE / "firmware" / "flash_r09.bin" if name == "RT09" else None
    if flash and not flash.exists(): pytest.skip("needs firmware/flash_r09.bin")
    e = ringemu.Emu(quiet_mem=True, image=R09 if flash else ringemu.IMAGE, kernel="real", stack="real", flash=flash)
    e.command(3000, b"\x03")
    e.command(4000, bytes([0x69, 0x01]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(12000)
    words = lambda ram: dict(zip(range(0x2000E8, 0x203154, 4), struct.unpack("<3099I", ram[0xE8:0x3154])))
    hooks = lambda ram: {a: v for a, v in words(ram).items() if v & 1 and (0x203800 <= v < 0x207400 or 0x803000 <= v & ~0x1000000 < 0x80D000)}
    ring = hooks(ringemu.PATCH_RAM.read_bytes())
    assert ring.pop(0x201AC8) == 0x203AC5
    assert len(ring) == 104 and hooks(bytes(e.uc.mem_read(0x200000, 0x3800))) == ring
    data, buf, data_low, buf_low, *total = struct.unpack("<6I", e.uc.mem_read(ringemu.HEAP_WORDS, 24))
    assert total == [29688, 14440] and buf == buf_low == 3680
    if name == "RT09": assert (data, data_low) == (264, 104)
    else: assert 528 <= data < 528 + 100
    assert e.resets == (name == "RY02")         # the RY02's first start writes its config block and resets
    assert any(n[0] == 3 for n in e.notified) and any(n[:2] == b"\x69\x01" for n in e.notified)


def test_ringprobe_plan_steps_parse():
    import ringprobe
    assert ringprobe.parse_steps(["0:03", "2:v2:bc2501003e8102", "1:a10f"]) == [
        (0.0, False, bytes([3])), (1.0, False, bytes([0xA1, 0x0F])), (2.0, True, bytes.fromhex("bc2501003e8102"))]


R09 = ringemu.HERE / "firmware" / "RT09_3.10.22_260420" / "RT09_3.10.22_260420.bin"     # the Colmi R09's stock image
R09_OLD = ringemu.HERE / "firmware" / "RT09_3.10.21_251107" / "RT09_3.10.21_251107.bin"  # the rollback image (R09-hardware.md 5)
# The tests here run on blank storage whatever the owner keeps in firmware/flash_r09.bin; the dump test passes its own file.
ringemu.FLASH_R09 = ringemu.HERE / "firmware" / "flash_r09.not-in-tests"


def r09(cmds, ms, kernel="model", still=False):
    e = ringemu.Emu(quiet_mem=True, image=R09, kernel=kernel)
    e.still = still
    for i, c in enumerate(cmds):
        e.command(3000 + 500 * i, bytes.fromhex(c.removeprefix("v2:")), v2=c.startswith("v2:"))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(ms)
    return e


def test_r09_image_boots_to_idle():
    # Same chip and wrapper as the RY02, loaded at the header's image_base 0x826000 (emu/R09.md).
    e = r09([], 10000)
    assert e.app_base == 0x826000 and e.sched_started and e.resets == 0
    assert {t.name for t in e.tasks} >= {"app", "qc_app", "hub"}
    assert [s["uuid"][:8] for s in e.services[:2]] == ["6e40fff0", "de5bf728"]


def r09_capture(n):
    """A probe capture of the user's R09. It names the ring's address, so it is not in git: without the file the test skips."""
    path = ringemu.HERE / "testdata" / "r09" / f"capture{n}.txt"
    if not path.exists(): pytest.skip(f"{path.name} is not here (kept out of git)")
    return path.read_text()


def test_r09_answers_the_phone_as_the_real_ring_did(kernel="model"):
    # testdata/r09/capture1.txt: what the user's R09 answered (ringprobe plan).  The clock is set before the V2 read:
    # with no clock the image first sends an empty 50-byte day record, which the real ring (clock set) did not.
    real, ask = {}, None
    for w in map(str.split, r09_capture(1).split("## plan")[1].splitlines()):
        if w[1:2] in (["->"], ["->V2"]): ask = w[2]
        if w[1:2] in (["<-"], ["<-V2"]): real.setdefault(ask, bytes.fromhex(w[2]))      # later lines are unasked packets
    e = r09(["03", "1601", "2c01", "3601", "3801", "3a0301", "01261220132800", "v2:bc2501003e8102"], 8000, kernel)
    reply = lambda c: next(n for n in e.notified if n.startswith(bytes.fromhex(c)))
    for c in ("2c01", "3601", "3801", "3a0301"): assert reply(c) == real[c], c
    assert reply("2c01")[:4] == bytes.fromhex("2c01001e")
    assert 1 <= reply("03")[1] <= 100                                           # ADC_RAW_RT09; the real ring said 41
    assert reply("0101")
    assert e.notified_v2 == [real["bc2501003e8102"]] == [bytes.fromhex("bc25020081b8001e")]
    # Not the capture's 16 01 01 05 05: this is the image's default on empty settings storage; the ring's was written by an app.
    assert reply("1601")[:5] == bytes.fromhex("1601021e05")


def test_r09_real_time_heart_rate_tracks_fake_pulse(kernel="model"):
    # Stage 3 of emu/R09.md: the image's own driver and pulse algorithm on the modelled Vcare chip (I2C 0x33, R09-optical.md).
    # At rest: the fake spin wakes the accelerometer, and the image mixes the motion into the pulse.
    ringemu.PULSE_BPM = 60
    e = r09(["6901"], 40000, kernel, still=True)
    assert all(n[2] == 0 for n in e.notified if n[:2] == b"\x69\x01")              # no "not worn" / "not calibrated" error
    readings = [n[3] for n in e.notified if n[:2] == b"\x69\x01" and n[3]]
    assert readings and all(abs(r - 60) <= 2 for r in readings), readings


@needs_rom
def test_r09_under_the_real_kernel():
    # The first write after connecting used to get no answer here (Emu.ble_write: the callback ran before CONNECTED was handled).
    test_r09_answers_the_phone_as_the_real_ring_did("real")
    test_r09_real_time_heart_rate_tracks_fake_pulse("real")


def asleep(ms, setup=lambda e: None, still=True, stack="model"):
    """Stock R09 on the ROM's kernel and power manager for ms; every wake-up from deep sleep with its AON reason bits is in e.ups."""
    e = ringemu.Emu(quiet_mem=True, trace=True, image=R09, kernel="real", stack=stack)
    e.still, e.ups, wake = still, [], e.dlps_exit
    def up(why):
        e.ups.append((e.now, why))
        wake(why)
    e.dlps_exit = up
    setup(e)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()): e.run(ms)
    return e


def later(e, ms, fire): e.hw[f"later{ms}"] = {"at": ms, "interval": None, "fire": fire}


def when_up(e, ms, fire):
    """fire at the first wake-up after ms, once its callbacks are through."""
    e.naps = False
    later(e, ms, lambda: when_up(e, e.now + 1, fire) if e.dlps or e.now < e.ups[-1][0] + 2 else fire())


@needs_rom
def test_stock_r09_sleeps_through_a_still_minute():
    # Stock's rate: it wakes for each advertising event (1000 ms and a random 0..10) and for nothing else, 3 ms at a time.
    # The RTC's minute interrupt does not wake it (CR0 = 0x60010001: no bit 20), it is served at the next of these wake-ups.
    marks = {}
    def mark(e): marks[e.now] = e.time_account(), e.us()
    def setup(e):
        for ms in (60000, 120000): later(e, ms, lambda: mark(e))
    e = asleep(130000, setup)
    (a, from_us), (b, to_us) = marks[60000], marks[120000]
    minute = {k: b[k] - a[k] for k in ("active", "idle", "dlps")}
    assert sum(minute.values()) == to_us - from_us == 60_000_000                        # the account adds up to the time
    assert {k: b["wakes"][k] - a["wakes"].get(k, 0) for k in b["wakes"]} == {"timer": 0, "radio": 60}
    assert 0.99 < minute["dlps"] / 60e6 < 1 and 1000 < (minute["active"] + minute["idle"]) / 60 < 6000
    assert all(0 < b["on"][n] - a["on"][n] < 60 * 6000 for n in ("GPIO", "I2C0", "TIM", "WDG"))       # their clocks are lost in deep sleep
    ticks = [(ev["t"], int(ev["text"].split("= ")[1], 16)) for ev in e.trace if ev["text"].startswith("RTC COMP0")]
    minutes = [(t, c) for t, c in ticks if t > 50000]
    assert e.r32(0x40000100) == 0x60010001 and len(minutes) == 2 and minutes[1][1] - minutes[0][1] == 60 * ringemu.LOW_HZ
    assert all(0 <= t - (c / ringemu.LOW_HZ - 60) * 1000 < 1010 for t, c in minutes), minutes


@needs_flash
def test_counted_radio_wake_ups_are_the_run_ones():
    # Emu.radio_nap against every wake-up run: the same packets, wake-ups within 0.5 %, the same time asleep; the tick within 0.1 %.
    def one(naps):
        def setup(e):
            e.naps = naps
            e.command(3000, bytes.fromhex("01261220132930"))        # a phone stays connected: an event every 49 ms
        e = asleep(60000, setup, stack="real")
        return e.notified, e.time_account(), e.r32(ringemu.TICK_COUNT)
    (n1, a1, t1), (n2, a2, t2) = one(False), one(True)
    assert n1 == n2 and n1 and abs(a1["wakes"]["radio"] - a2["wakes"]["radio"]) <= 0.005 * a1["wakes"]["radio"] and a1["wakes"]["radio"] > 1000
    assert abs(a1["dlps"] - a2["dlps"]) < 100_000 and abs(a1["active"] - a2["active"]) < 0.03 * a1["active"] and abs(t1 - t2) <= 10


@needs_rom
def test_the_accelerometers_pin_wakes_the_chip_only_when_enabled():
    # The ring moves from 20.3 s on: INT1 goes high, the pad ends the deep sleep, stock's GPIO interrupt starts its motion read.
    # With the pad's wake-up bit clear nothing happens until the radio's next wake-up connects the pad.
    pad = ringemu.PAD_REG[ringemu.ACCEL_PIN]
    def setup(on):
        def go(e):
            if not on: when_up(e, 10000, lambda: e.aon.update({pad: e.aon[pad] & ~ringemu.PAD_WAKE_EN}))
            later(e, 20300, lambda: setattr(e, "still", False))
        return go
    moved = lambda e: next(ev["t"] for ev in e.trace if ev["t"] >= 20300 and ev["kind"] == "irq" and ev["text"] == "GPIO pin 22 interrupt raised")
    woken, deaf = asleep(23000, setup(True)), asleep(23000, setup(False))
    first = next(t for t, why in woken.ups if why == 8)
    assert 20300 < first < 20700 and moved(woken) - first <= 1
    assert not any(why & 8 for _, why in deaf.ups) and moved(deaf) > first + 100
    assert any(t <= moved(deaf) <= t + 1 for t, why in deaf.ups if why == 1)


@needs_rom
@pytest.mark.parametrize("wake", [True, False])
def test_an_rtc_comparator_wakes_the_chip_at_its_time(wake):
    # Comparator 2 at 20.5 s; its wake-up (CR0 bit 22) ends the deep sleep there and the reason reads RTC; its interrupt
    # alone (bit 18) does not, the status bit waits.
    seen = {}
    def arm(e):
        e.rtc_write(0x18, e.rtc_count() + ringemu.LOW_HZ // 2)
        e.rtc_write(0x00, e.r32(0x40000100) | (1 << 22 if wake else 1 << 18))
    def after(e):
        seen["sr"], seen["reason"] = e.r32(0x40000108), e.aon.get(0x1C, 0) & 0x1F
        e.rtc_write(0x00, e.r32(0x40000100) & ~(1 << 22 | 1 << 18))
        e.rtc_write(0x04, 0x4400)
    def setup(e): later(e, 20000, lambda: arm(e)); later(e, 20501, lambda: after(e))
    e = asleep(20800, setup)
    rtc = [t for t, why in e.ups if why & 2]
    assert (rtc[:1] == [20500] and seen == {"sr": 0x4000, "reason": 2}) if wake else (not rtc and seen["sr"] == 0x400), (rtc, seen)


def test_the_rtc_counts_divides_compares_and_overflows():
    e = ringemu.Emu(quiet_mem=True, trace=True, image=R09)
    e.boot = lambda: None
    fired = []
    e.irq = lambda name, slot: fired.append((e.now, name, slot, e.r32(0x40000108)))
    port = e.rtc_write
    e.hw["ms"] = {"at": 0, "interval": 1, "fire": lambda: None}         # else run() jumps to the next event, past its end
    port(0x0C, 31)                                                      # divided by 32
    for i, c in enumerate((100, 200, 300, 400)): port(0x10 + 4 * i, c)
    port(0x00, 1 | 0xF0000 | 1 << 9)                                    # runs, comparators 0..3 and the overflow interrupt
    e.run(50)
    assert e.rtc_count() == e.low() // 32 >= 50
    e.run(1000)
    at_ms = [-(-c * 32 * 1000 // ringemu.LOW_HZ) for c in (100, 200, 300, 400)]
    assert fired == [(t, "RTC", 29, sum(0x100 << k for k in range(i + 1))) for i, t in enumerate(at_ms)]
    port(0x04, 0xF00)
    e.rtc_val, e.rtc_since = 0xFFFFFFF0, e.low()                        # near the end: the overflow, then comparator 0 again
    port(0x10, 5)
    e.run(1100)
    assert [f[3] for f in fired[4:]] == [2, 0x102]
    port(0x00, 0)
    stopped = e.rtc_count()
    e.run(1200)
    assert e.rtc_count() == stopped
    with pytest.raises(ringemu.NotModelled, match="tick"): port(0x00, 1 | 1 << 8)


@needs_rom
def test_a_peripheral_register_is_lost_in_deep_sleep_unless_restored():
    # A GPIO direction bit stock does not use, set at 20 s: through the SDK's callbacks (DLPS_IO_EnterDlpsCb, DLPS_IO_ExitDlpsCb)
    # it comes back; with the exit callback gone it does not, and the first measurement the phone asks for finds a block without a clock.
    seen = {}
    def setup(restore):
        def poke(e):
            e.w32(0x40001004, e.r32(0x40001004) | 1 << 5)
            if not restore: e.uc.mem_write(0x207F48, b"\x70\x47")       # DLPS_IO_ExitDlpsCb: bx lr
        def go(e):
            when_up(e, 20000, lambda: poke(e))
            if not restore: e.command(23000, bytes.fromhex("6901"))
            wfi = e.dlps_enter
            def enter():
                seen["before"] = e.r32(0x40001004)
                wfi()
                seen["asleep"] = e.r32(0x40001004)
            e.dlps_enter = enter
        return go
    asleep(25000, setup(True))
    assert seen["before"] >> 5 & 1 and seen["asleep"] == 0              # restored at every wake-up since, gone in every sleep
    with pytest.raises(ringemu.NotModelled, match="(GPIO|I2C0|TIM) is used but its clock is not on.*lost in deep sleep"): asleep(25000, setup(False))


def test_a_block_without_its_clock_fails():
    e, store = bare()
    store(0x40000360, 0)
    e.clock_reset(ringemu.ROM_CLOCKS)                                   # what the ROM leaves: no clock of these is on
    for name, address in (("I2C0", 0x40015000), ("I2C1", 0x40015400), ("SPI0", 0x40013000), ("ADC", 0x40010000), ("GPIO", 0x40001004), ("TIM", 0x40002000), ("WDG", 0x40006000)):
        base = next(b for b, n in e.periph if n[:3] == name[:3] and (n == name or name == "TIM"))
        with pytest.raises(ringemu.NotModelled, match=f"{name} is used but its clock is not on.*pc={ringemu.SCRATCH:#x}"): store(base + 4 * (name == "GPIO"), 0)
        for reg, bits in ringemu.GATES[name]: store(0x40000000 + reg, e.r32(0x40000000 + reg) | bits)
        store(base + 4 * (name == "GPIO"), 0)                           # with it on: works
    with pytest.raises(ringemu.NotModelled, match="WDG"):
        store(0x40000360, 0)
        e.rom_WDG_Restart()


@needs_rom
@pytest.mark.parametrize("bits, resets", [(4, [21000]), (0, []), (0x14, [])])
def test_the_aon_watchdog_across_deep_sleep(bits, resets):
    # Bit 2: it counts in deep sleep, and unfed resets the chip; clear: it only counts while the chip is up, 3 ms a second;
    # with bit 4 every wake-up feeds it (advertising: one a second, under its 1.1 s).
    count = 2530 if bits & 0x10 else 2300
    def on(e):
        e.w32(0x40000198, 1)
        e.aon_wdg_reg("AON_WDG", 0, True, 1 | bits | 1 << 3 | count << 8)
    e = asleep(30000, lambda e: later(e, 20000, lambda: on(e)))
    fired = [ev["t"] for ev in e.trace if ev["text"].startswith("AON WATCHDOG")]
    assert [t for t in fired[:1]] == resets, fired


@needs_rom
def test_a_floating_wake_up_pad_is_an_error():
    # The charger chip's line is open drain (NF2): without the pad's pull-up it is anything.
    pad = ringemu.PAD_REG[0x20]
    def setup(e):       # at the last moment: stock sets its pads up again before every sleep
        wfi = e.dlps_enter
        def enter():
            if e.now > 20000: e.aon[pad] &= ~ringemu.PAD_PULL
            wfi()
        e.naps, e.dlps_enter = False, enter
    with pytest.raises(ringemu.NotModelled, match="pad 0x20 .*floats"): asleep(25000, setup)


def r09_half_hour(skin_c, ms=60000, setup=lambda e: None):
    """Temperature logging on, clock set to 13:29:30 at 3.5 s.  Nothing is started by hand: the image's minute tick (RTC
    comparator interrupt) starts the 13:30 measurement at 33.5 s.  Returns the V2 answer to a BC 25 read 2 s before the end."""
    e = ringemu.Emu(quiet_mem=True, image=R09, kernel="model")
    e.skin_c = skin_c
    e.command(3000, bytes.fromhex("3a030201"))
    e.command(3500, bytes.fromhex("01261220132930"))
    e.command(ms - 2000, bytes.fromhex("bc2501003e8102"), v2=True)
    setup(e)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(ms)
    return e, b"".join(e.notified_v2)


def test_r09_logs_a_half_hour_temperature_only_when_worn():
    # Stage 4.  Worn at 13:30, taken off at 13:45: the 14:00 measurement stops when the driver reports no finger.
    off = lambda e: e.hw.update(off={"at": 900_000, "interval": None, "fire": lambda: setattr(e, "on_finger", False)})
    e, day = r09_half_hour(33.0, 33_500 + 1_800_000 + 20_000, off)
    assert [n[:3].hex() for n in e.notified if n[0] == 0x73 and n[1] == 0x27] == ["7327a6"]
    # testdata/r09/capture2.txt layout: bc 25, length 50, crc16, then <days ago> 1e and one byte per half hour
    assert day[:6] == struct.pack("<BBHH", 0xBC, 0x25, 50, ringemu.crc16(day[6:])) and day[6:8] == bytes([0, 0x1E])
    assert day[8:] == bytes(27) + b"\xa6" + bytes(20)                               # 13:30 = slot 27; 14:00 stays 0
    assert 0xA6 / 10 + 20 == 36.6                                                   # what the app shows for a 33.0 C NTC


# What the image stores for a temperature at the chip's NTC: its own conversion and adjustment code (R09-optical.md
# section 2), observed here, not computed.  Below 36.0 C the reading is squeezed toward 36, from 36.0 C it gets +1.0.
@pytest.mark.parametrize("ntc_c, stored", [(26.0, 0x9E), (30.0, 0xA2), (32.8, 0xA6), (33.0, 0xA6), (33.5, 0xA6), (35.9, 0xA9),
                                           (36.0, 0xAA), (36.5, 0xAF), (37.5, 0xB9), (39.0, 0xC8)])
def test_r09_temperature_adjustment(ntc_c, stored):
    e, day = r09_half_hour(ntc_c)
    assert struct.unpack("<h", e.uc.mem_read(0x208580, 2))[0] == round(ntc_c * 10)   # the driver's NTC reading, tenths of a degree
    assert len(day) == 56 and day[8 + 27] == stored, day.hex()
    assert bytes([0x73, 0x27, stored]) in [n[:3] for n in e.notified]


@pytest.fixture(scope="module")
def r09_day():
    """One worn night on the stock R09 image: clock set to 2026-12-19 22:30, the five logging settings on as the app
    sets them, a walk until 23:00, in bed until 07:00 (pulse 55, a turn every 20 minutes: with none the image takes the
    ring for taken off after 150 minutes, 0x844384), a walk until 07:30, then every history read, then the charger
    (still worn, so that only the charger explains what stops) over the 08:00 measurements.
    Returns (emulator, replies before the charger, V2 answers before it, replies on it, V2 answers on it)."""
    old, ringemu.PULSE_BPM = ringemu.PULSE_BPM, 55
    e = ringemu.Emu(quiet_mem=True, image=R09, kernel="model")
    e.walk_hz = 2
    # 2C 02 01 1E: the app writes back byte 3 of the 2C 01 reply, which is 1E (capture1.txt)
    for i, c in enumerate(("16020105", "2c02011e", "360201", "380201", "3a030201", "01261219223000")):
        e.command(3000 + 300 * i, bytes.fromhex(c))
    e.wear(6000)
    at = lambda minute: 6000 + minute * 60000
    lie = lambda still: lambda: setattr(e, "still", still)
    e.hw["lie"], e.hw["rise"] = {"at": at(30), "interval": None, "fire": lie(True)}, {"at": at(510), "interval": None, "fire": lie(False)}
    for i, m in enumerate(range(50, 510, 20)):
        e.hw[f"turn{m}"] = {"at": at(m) + 7000, "interval": None, "fire": lambda i=i: e.turn((30, -20, 50, 0)[i % 4])}
    reads = ("15801a276b", "3900000000", "3700", "43000f005f01", "4301" "0f005f01", "03", "a104", "a105")
    for i, c in enumerate(reads): e.command(at(540) + 1000 * i, bytes.fromhex(c))
    for i, c in enumerate(("bc2501003e8102", "bc2a0100ff00ff", "bc270100ff00ff")): e.command(at(540) + 10000 + 1500 * i, bytes.fromhex(c), v2=True)
    cut = []
    def plug(): cut[:] = len(e.notified), len(e.notified_v2); e.charging = e.still = True; e.raise_pin(13)
    e.hw["plug"] = {"at": at(541), "interval": None, "fire": plug}
    for i, c in enumerate(("03", "a104", "6901")): e.command(at(542) + 1000 * i, bytes.fromhex(c))
    e.command(at(575), bytes.fromhex("bc2501003e8102"), v2=True)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(at(575) + 3000)
    ringemu.PULSE_BPM = old
    assert e.resets == 0
    return e, e.notified[:cut[0]], b"".join(e.notified_v2[:cut[1]]), e.notified[cut[0]:], b"".join(e.notified_v2[cut[1]:])


def r09_real(ask):
    """What the user's ring answered to one request in testdata/r09/capture2.txt (V2 answers joined)."""
    out, on = [], False
    for w in map(str.split, r09_capture(2).splitlines()):
        if w[1:2] in (["->"], ["->V2"]): on = w[2] == ask
        elif on and w[1:2] == ["<-"]: out.append(bytes.fromhex(w[2]))
        elif on and w[1:2] == ["<-V2"]: out = [b"".join(out) + bytes.fromhex(w[2])]
    return out


def v2_days(answer, kind):
    """V2 answers cut into their bc <kind> <length> <crc16> <payload> messages, checked; the payloads of one kind."""
    out = []
    while answer:
        k, n, crc = struct.unpack_from("<xBHH", answer)
        assert answer[0] == 0xBC and crc == ringemu.crc16(answer[6:6 + n]), answer.hex()
        out += [answer[6:6 + n]] * (k == kind); answer = answer[6 + n:]
    return out


def half_hours(packets):
    # ColmiProtocol.parseHrvPacket / parseStressPacket: packet 1 holds 12 slots from byte 3, the others 13 from byte 2
    return b"".join(p[3:15] if p[1] == 1 else p[2:15] for p in packets[1:])


def test_r09_day_heart_rate_log(r09_day):
    # 15 <day's timestamp, little-endian>: 2026-12-20, the day testdata/r09/capture2.txt asked for.
    got, real = [n for n in r09_day[1] if n[0] == 0x15], r09_real("15801a276b")
    assert got[0] == real[0] and got[0][:4] == bytes.fromhex("15001805")           # 0x18 packets, a slot is 5 minutes
    assert [p[:2] for p in got] == [p[:2] for p in real] and got[1][2:6] == real[1][2:6] == bytes.fromhex("801a276b")
    slots = (got[1][6:15] + b"".join(p[2:15] for p in got[2:]))[:288]
    assert all(abs(v - 55) <= 2 for v in slots[:84]), slots.hex()                   # in bed until 07:00: the fed pulse
    # Walking 07:00..07:30: the image feeds the motion to its pulse algorithm (0x834E4C) and reads 77..83 for the fed 55.
    assert all(40 <= v <= 120 for v in slots[84:90]) and not any(slots[91:])


def test_r09_day_hrv_and_stress(r09_day):
    # The real ring had neither (39 ff, 37 ff: the settings were off), so the shape is the one the app parses.
    for cmd, step in ((0x39, 2), (0x37, 1)):                                        # HRV on the hour, stress every half hour
        got = [n for n in r09_day[1] if n[0] == cmd and n[1] < 0x10]
        assert got[0][:4] == bytes([cmd, 0, 5, 30]) and [p[1] for p in got] == [0, 1, 2, 3, 4]
        slots = half_hours(got)
        assert len(slots) >= 48 and all(slots[i] for i in range(0, 15, step)) and not any(slots[16:]), slots.hex()
        if step == 2: assert not any(slots[1:16:2])


def test_r09_day_spo2(r09_day):
    # Yesterday and today, each <days ago> then a (low, high) pair per hour; the real ring's answer was the empty bc 2a 00 00 ff ff.
    assert r09_real("bc2a0100ff00ff") == [bytes.fromhex("bc2a0000ffff")]
    (days,) = v2_days(r09_day[2], 0x2A)
    assert len(days) == 98 and days[0] == 1 and days[49] == 0
    night = days[1 + 2 * 22:49] + days[50:50 + 2 * 7]                               # the hours 22 .. 06
    # shortcut: the fake light has no red / infrared difference, so the percentage itself means nothing; a real
    # sensor recording decides whether 94..99 is the algorithm or its fallback (0x5F + rand() % 4).
    assert all(90 <= v <= 100 for v in night) and all(v == 0 or 90 <= v <= 100 for v in days[1:49] + days[50:]), days.hex()


def test_r09_day_steps(r09_day):
    # 43 <days ago> 0f 00 5f 01: a 43 f0 <n> 01 header, then per hour with activity
    # 43 <yy mm dd, BCD> <hour * 4> <index> <n> <calories> <steps> <distance>, as in the capture.  Fed: 2 steps a second.
    got, real = [n for n in r09_day[1] if n[0] == 0x43], r09_real("43000f005f01")
    assert real[0][:4] == bytes.fromhex("43f00801") and [p[5:7] for p in real[1:]] == [bytes([i, 8]) for i in range(8)]
    assert got[0][:4] == bytes.fromhex("43f00101") and got[2][:4] == bytes.fromhex("43f00201")
    today, late, bed = got[1], got[3], got[4]
    assert today[1:7] == bytes.fromhex("2612201c0001") and late[1:7] == bytes.fromhex("261219580002") and bed[1:7] == bytes.fromhex("2612195c0102")
    steps = lambda p: struct.unpack_from("<H", p, 9)[0]
    assert abs(steps(today) - 3600) <= 60 and abs(steps(late) - 3600) <= 60 and steps(bed) <= 10, (steps(today), steps(late), steps(bed))
    assert all(struct.unpack_from("<H", p, 7)[0] and struct.unpack_from("<H", p, 11)[0] for p in (today, late))


def sleep_session(day):
    # <days ago> <length> <start minute u16> <end minute u16>, then (stage, minutes) pairs that fill the session
    ago, n, start, end = struct.unpack_from("<BBHH", day)
    stages = day[6:2 + n]
    assert n == len(day) - 2 and set(stages[::2]) <= {2, 3, 4, 5} and sum(stages[1::2]) == (end - start) % 1440, day.hex()
    return ago, start, end


def test_r09_day_sleep(r09_day):
    (real,) = v2_days(r09_real("bc270100ff00ff")[0], 0x27)
    (got,) = v2_days(r09_day[2], 0x27)
    assert real[0] == got[0] == 1                                                   # one day with a session
    assert sleep_session(real[1:]) == (0, 0xCA, 0x212)                              # the user's night: 03:22 .. 08:50
    ago, start, end = sleep_session(got[1:])
    assert ago == 0 and 23 * 60 <= start <= 23 * 60 + 60 and 7 * 60 - 10 <= end <= 7 * 60 + 10, (start, end)


def test_r09_day_temperature(r09_day):
    yesterday, today = v2_days(r09_day[2], 0x25)
    assert yesterday == bytes([1, 30]) + bytes(46) + b"\xa6\xa6"                    # 23:00 and 23:30
    assert today == bytes([0, 30]) + b"\xa6" * 16 + bytes(32)                       # 00:00 .. 07:30, all night


def test_r09_day_battery_and_charger(r09_day):
    e, v1, v2, on_v1, on_v2 = r09_day
    reply = lambda packets, head: next(n for n in packets if n.startswith(bytes.fromhex(head)))
    assert reply(v1, "03")[1:3] == bytes([41, 0]) and r09_real("03")[0][2] == 0     # percent (ADC_RAW_RT09), not charging
    assert reply(v1, "a101") and not any(n[:2] == b"\xa1\xff" for n in v1)          # A1 04: the raw packets
    # On the charger (chip status at I2C 0x07 register 8, interrupt on pin 13): event 73 0C, 03 says charging,
    assert reply(on_v1, "730c")[1:4] == bytes([0x0C, 41, 1]) and reply(on_v1, "03")[1:3] == bytes([41, 1])
    assert [n[:2] for n in on_v1 if n[0] == 0xA1] == [b"\xa1\xff"]                   # A1 04 is refused (0x828060),
    assert [n[:3] for n in on_v1 if n[0] == 0x69] == [bytes.fromhex("690101")]      # a real-time measurement too,
    assert not any(n[:2] in (b"\x73\x27", b"\x73\x01", b"\x73\x2c", b"\x73\x2b") for n in on_v1)   # and nothing is logged at 08:00:
    assert v2_days(on_v2, 0x25)[1] == bytes([0, 30]) + b"\xa6" * 16 + bytes(32)     # worn, yet no temperature slot


OK2 = bytes.fromhex("bc010100bf4000")           # the ring's "accepted" answer to update packet type 1; types 2..4 alike


def r09_update(image):
    """The phone sends `image` to a ring on the stock R09 firmware at 3 s and asks 03 at 14 s.  Returns the emulator and
    the staged image's ctrl_flag: 0xFFFF nothing staged, 0x0981 staged but not ready, 0x0801 ready and then installed."""
    e = ringemu.Emu(quiet_mem=True, image=R09, kernel="model")
    e.ota_start(3000, image)
    e.command(14000, bytes([3]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(16000)
    assert [n[:1] for n in e.notified] == [b"\x03"]                                 # the ring runs and answers, whatever happened
    return e, struct.unpack("<H", e.uc.mem_read(ringemu.OTA_TMP_RT09 + 2, 2))[0]


def r09_changed(ctrl_flag):
    """The stock R09 image with one bit of a name string changed (wrapper sum fixed), and where that byte lands in flash."""
    img = bytearray(R09.read_bytes())
    at = img.index(b"RT08_TP_FILE")
    img[at] ^= 1
    struct.pack_into("<H", img, ringemu.OTA_HDR + 2, ctrl_flag)
    struct.pack_into("<I", img, 0x0C, sum(img[ringemu.OTA_HDR:]) & 0xFFFFFFFF)
    return bytes(img), 0x826000 + at - ringemu.OTA_HDR


BAD_HEADERS = pytest.mark.parametrize("off, value, why", [
    (0x00, b"\x0b", "ic_type"), (0x0C, b"\x00", "UUID"), (0x02, b"\x81", "not ready"), (0x04, b"\x94", "image id"),
    (0x08, struct.pack("<I", 0x24000 - 0x400 + 4), "larger"), (0x03, b"\x0b", "integrity")])


@BAD_HEADERS
def test_an_app_the_rom_refuses_does_not_start(off, value, why):
    # One header field of the app in its slot changed: the ROM's own check (0x4BD4) or its Python copy refuses it.  The
    # integrity check runs only when ctrl_flag bit 9 asks for it (0x0B01), and then fails on a changed byte.
    e = ringemu.Emu(quiet_mem=True, image=R09)
    e.uc.mem_write(0x826000 + off, value)
    if why == "integrity": e.uc.mem_write(0x840000, bytes([e.uc.mem_read(0x840000, 1)[0] ^ 1]))
    with pytest.raises(ringemu.NotStarted, match=why): e.boot()


@BAD_HEADERS
def test_a_staged_image_the_rom_refuses_is_not_copied(off, value, why):
    # The same in the temp area at a reset, marked ready: the app in place stays and starts.  Unchanged it is copied, and
    # its flags end as on the ring.
    e = ringemu.Emu(quiet_mem=True, image=R09)
    app, new, tmp = bytes(e.uc.mem_read(0x826000, 0x24000)), bytearray(R09_OLD.read_bytes()[ringemu.OTA_HDR:]), ringemu.OTA_TMP_RT09
    new[2:4] = b"\x01\x09"
    e.uc.mem_write(tmp, bytes(new))
    e.uc.mem_write(tmp + off, value)
    if why == "integrity": e.uc.mem_write(tmp + 0x10000, bytes([new[0x10000] ^ 1]))
    e.boot()
    assert e.uc.mem_read(0x826000, 0x24000) == app
    e.uc.mem_write(tmp, bytes(new))
    e.boot()
    assert e.uc.mem_read(0x826000, len(new)) == new and e.uc.mem_read(tmp + 2, 2) == b"\x01\x08"


def test_a_damaged_image_table_starts_nothing():
    e = ringemu.Emu(quiet_mem=True, image=R09)
    e.uc.mem_write(ringemu.IMG_TABLE, b"\xff" * 0x400)
    with pytest.raises(ringemu.NotStarted): e.boot()


@pytest.mark.parametrize("kernel", ["model", pytest.param("real", marks=needs_rom)])
def test_the_app_is_entered_at_the_headers_exe_base(kernel):
    # exe_base moved from header + 0x400 to the free end of the slot, a jump to the old entry there: the image runs as before.
    e = ringemu.Emu(quiet_mem=True, image=R09, kernel=kernel)
    at, seen = 0x849F00, []
    e.uc.mem_write(at, struct.pack("<2HI", 0x4B00, 0x4718, 0x826401))      # ldr r3, [pc]; bx r3
    e.w32(0x82601C, at)
    e.uc.hook_add(ringemu.UC_HOOK_CODE, lambda uc, a, *_: seen.append(a), begin=at, end=at)
    e.command(3000, bytes([3]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(4000)
    assert seen == [at] and e.resets == 0 and [n[0] for n in e.notified] == [3]


@needs_rom
@pytest.mark.parametrize("kernel", ["model", "real"])
def test_the_images_own_ram_layout_sets_the_heap(kernel):
    # The app size SystemInit passes to update_ram_layout (0x8266A2) made 0x7400: the data heap starts there and is 1 KB smaller.
    e = ringemu.Emu(quiet_mem=True, image=R09, kernel=kernel)
    e.uc.hook_add(ringemu.UC_HOOK_CODE, lambda *_: (e.uc.reg_write(ringemu.UC_ARM_REG_R0, 0x7400), e.uc.reg_write(ringemu.UC_ARM_REG_R1, 0x7000)),
                  begin=e.sym("update_ram_layout"), end=e.sym("update_ram_layout"))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(1000)
    assert e.sched_started and e.r32(ringemu.HEAP_WORDS + 16) == 29688 - 0x400


def test_r09_bluetooth_update_installs_the_stock_image():
    # Staged at 0x84E000 by the image's own handler, checked by the ROM (its own SHA-256 code when the dump is there),
    # marked ready by the image, copied at the reset (modelled copy, the ROM's conditions).
    image = R09.read_bytes()
    e, staged = r09_update(image)
    assert e.resets == 1 and e.ota["state"] == 5 and staged == 0x0801
    assert e.notified_v2[:3] == [OK2, OK2[:1] + b"\x02" + OK2[2:], OK2[:1] + b"\x03" + OK2[2:]]
    app = bytes(e.uc.mem_read(0x826000, len(image) - ringemu.OTA_HDR))
    assert app[2:4] == b"\x01\x09" and app[4:] == image[ringemu.OTA_HDR + 4:]     # the staged copy: its "not ready" bit is clear


def test_r09_refuses_another_rings_image():
    # The handler compares 9 bytes of the wrapper's hardware string with "RT09_V3.1" on the first data packet (0x82E330).
    image = bytearray(R09.read_bytes())
    image[0x30:0x39] = b"RY02_V3.0"
    e, staged = r09_update(bytes(image))
    assert e.notified_v2 == [OK2, OK2[:1] + b"\x02" + OK2[2:], bytes.fromhex("bc0301003e8102")]     # type 3, error 2
    assert e.resets == 0 and e.ota["state"] == 3 and staged == 0xFFFF               # the phone stopped; nothing was written


def test_r09_changed_image_is_not_installed_unless_marked_ready():
    # 0x0981: the integrity check fails (the header's SHA-256 no longer fits), the image never marks it ready, the reset
    # leaves the old firmware.  0x0901, "not ready" cleared beforehand: the same check fails, and the boot step takes
    # the image anyway.  The check is the ROM's code (a Python copy of it without the dump); the boot step is the model
    # in Emu.rom_boot_copy with the conditions read in the ROM, so the second half rests on that model.
    image, at = r09_changed(0x0981)
    e, staged = r09_update(image)
    assert e.resets == 1 and e.ota["state"] == 5 and staged == 0x0981
    assert e.uc.mem_read(at, 1)[0] == R09.read_bytes()[at - 0x826000 + ringemu.OTA_HDR]
    image, at = r09_changed(0x0901)
    e, staged = r09_update(image)
    assert e.resets == 1 and e.ota["state"] == 5 and staged == 0x0801
    assert e.uc.mem_read(at, 1)[0] == image[at - 0x826000 + ringemu.OTA_HDR]


@needs_rom
def test_rom_integrity_check_matches_its_python_copy():
    # ROM check_image_chksum (0x8A5C) on the loaded R09 image, stock and with one payload bit changed, against the
    # stand-in used without the dump.
    e = ringemu.Emu(quiet_mem=True, image=R09, kernel="model")
    def both():
        e.uc.reg_write(ringemu.UC_ARM_REG_R0, 0x826000)
        with contextlib.redirect_stdout(io.StringIO()):
            return e.call(e.sym("check_image_chksum"), 0x826000), e.rom_check_image_chksum()
    assert both() == (1, 1)
    e.uc.mem_write(0x826000 + 0x10000, bytes([e.uc.mem_read(0x826000 + 0x10000, 1)[0] ^ 1]))
    assert both() == (0, 0)


def r09_run(ms, cmds=(), image=R09, **state):
    """An R09 image under the modelled kernel with Emu attributes set before boot; cmds are (ms, hex)."""
    e = ringemu.Emu(quiet_mem=True, image=image, kernel="model")
    for k, v in state.items(): setattr(e, k, v)
    for at, c in cmds: e.command(at, bytes.fromhex(c))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(ms)
    return e


def r09_i2c(e, dev, reg, write=None):
    """One register through the image's own I2C routines (read 0x833C2A, write 0x833B26): (their result, the byte)."""
    buf = e.alloc(4)
    e.uc.mem_write(buf, bytes([write or 0]))
    with contextlib.redirect_stdout(io.StringIO()):
        ret = e.call(0x833B27 if write is not None else 0x833C2B, dev, reg, buf, 1)
    return ret, e.uc.mem_read(buf, 1)[0]


def test_r09_charger_chip_registers():
    # MP2662 at 0x07 (R09-hardware.md 3.4), register map from its datasheet.  What the image does with it is the image's
    # code: 02 = 80 (register reset) at boot, the I2C watchdog off (05 bits 6..5), bit 2 of 0A set, and from status 08
    # its "charging" flag (RAM 0x209CEE) and, after four "done" reads a second apart, its "full" flag (0x209CF0).
    for state, status, flags in (({}, 0x40, (0, 0)), ({"charging": True}, 0x52, (1, 0)), ({"charging": True, "charged": True}, 0x5A, (1, 1))):
        e = r09_run(8000, **state)
        assert r09_i2c(e, 7, 8) == (0, status), state
        assert (e.uc.mem_read(0x209CEE, 1)[0], e.uc.mem_read(0x209CF0, 1)[0]) == flags, state
    regs = lambda: bytes(r09_i2c(e, 7, i)[1] for i in range(11))
    assert regs()[0xA] == 0xE4 and not regs()[5] & 0x60 and not regs()[2] & 0x80 and regs()[9] == 0
    r09_i2c(e, 7, 8, write=0xFF); r09_i2c(e, 7, 9, write=0xFF); r09_i2c(e, 7, 0xA, write=0xE0)
    assert regs()[8:] == bytes([0x5A, 0xC0, 0xE0])                                  # 08 and the fault bits of 09 are read-only
    r09_i2c(e, 7, 2, write=0x80)
    assert regs() == ringemu.MP2662_REGS[:8] + bytes([0x42]) + ringemu.MP2662_REGS[9:]    # register reset: every default back, so charging off (01 bit 3)


def test_r09_battery_percent_follows_the_cell_voltage():
    # Emu.battery_mv through the image's own ADC conversion (0x828896; its result in RAM 0x209CDE) and table (0x844E98).
    for mv, percent in ((3000, 0), (3750, 35), (3900, 82), (4080, 100), (4200, 100)):
        e = r09_run(4000, [(3000, "03")], battery_mv=mv)
        assert abs(struct.unpack("<H", e.uc.mem_read(0x209CDE, 2))[0] - mv) <= 2
        assert [n[1:3] for n in e.notified if n[0] == 3] == [bytes([percent, 0])], mv
    # On the charger from boot the image keeps the stored percentage (0x8289FC), which is 0 on blank storage, and
    # then counts up about 1.5 % a minute toward the table's value (0x828A1A): the firmware's rule, not the model's.
    e = r09_run(304000, [(3000, "03"), (303000, "03")], battery_mv=3900, charging=True)
    first, later = [n[1:3] for n in e.notified if n[0] == 3]
    assert first == bytes([0, 1]) and 4 <= later[0] <= 10 and later[1] == 1, (first, later)


def test_r09_nothing_answers_at_0x1f_and_0x20():
    # Only the charger, the accelerometer and the optical chip are on the bus (R09-hardware.md 3.5).  The image's probe
    # (0x8320C2) finds 0x19, a LIS2DW12 by its WHO_AM_I (id 0x44 in RAM 0x20BD8C), and never tries the others;
    # asked through the image's own routines, 0x1F (STK8321), 0x20 and 0x15 (a touch part) do not acknowledge.
    e = r09_run(3000)
    assert sorted(d for st in e.bus.values() for d in st["devs"]) == [0x07, 0x19, 0x33] and e.uc.mem_read(0x20BD8C, 1)[0] == 0x44
    assert r09_i2c(e, 0x19, 0x0F) == (0, 0x44) and r09_i2c(e, 0x19, 0x20, write=0x37)[0] == 0
    for dev in (0x1F, 0x20, 0x15):
        assert r09_i2c(e, dev, 0x0F)[0] and r09_i2c(e, dev, 0x14, write=0xB6)[0], hex(dev)
    assert sorted(d for st in e.bus.values() for d in st["devs"]) == [0x07, 0x19, 0x33]


def test_r09_rollback_image_boots_and_the_update_chain_installs():
    # 3.10.21 (sha256 in R09-hardware.md 5) straight from its file: boots, registers its services (the model's
    # "advertises"), answers battery and a V2 read.  Its version is the string in the image: the phone reads it from
    # characteristic 2A26, which the upper stack serves and the modelled stack does not.
    assert hashlib.sha256(R09_OLD.read_bytes()).hexdigest() == "ac833c69852ccfeae7b4f4ae18b664d26a036f96ecc23e6111f78b88b11c23f2"
    e = r09_run(8000, [(3000, "03")], image=R09_OLD)
    assert e.sched_started and e.resets == 0 and [s["uuid"][:8] for s in e.services[:2]] == ["6e40fff0", "de5bf728"]
    assert [n[1:3] for n in e.notified if n[0] == 3] == [bytes([42, 0])]            # 41 on 3.10.22: its ADC factor changed
    assert b"3.10.21_" in bytes(e.uc.mem_read(0x826000, 0x22000))
    # ca0003 -> 3.10.21 -> stock 3.10.22, each sent by the phone, staged, checked and copied at the reset; after each
    # the new image is the one in the app slot, registers its services again and takes the next update.
    e = ringemu.Emu(quiet_mem=True, image=ringemu.HERE / "firmware" / "RT09_3.10.22_ca0003.bin", kernel="model")
    e.boot()
    for n, (path, version) in enumerate(((R09_OLD, b"3.10.21_"), (R09, b"3.10.22_")), 1):
        image = path.read_bytes()
        e.ota_start(e.now + 3000, image)
        e.command(e.now + 14000, bytes([3]))
        with contextlib.redirect_stdout(io.StringIO()):
            e.run(e.now + 16000)
        app = bytes(e.uc.mem_read(0x826000, len(image) - ringemu.OTA_HDR))
        assert e.resets == n and e.ota["state"] == 5 and app[4:] == image[ringemu.OTA_HDR + 4:] and version in app
        assert [s["uuid"][:8] for s in e.services[:2]] == ["6e40fff0", "de5bf728"] and len([m for m in e.notified if m[0] == 3]) == n


@needs_rom      # without the ROM a dump's saved settings are ignored (Emu.flash_load), and the image then drops its history
def test_r09_starts_from_a_saved_flash_dump(tmp_path):
    # A ring with an app's settings (heart rate every 5 minutes, temperature on, a 10000-step goal), worn on a walk from
    # 13:29:30: the 13:30 temperature, the 13:30 and 13:35 heart rates, the steps.  08 restarts it in order, which is
    # when the image writes its settings (0x827582).  Then the whole flash goes to a file, and a new emulator started
    # from that file answers the same reads the same way: the settings through the ROM's own FTL code, the history from
    # the areas the image wrote.
    reads = ("1601", "2101", "15801a276b", "43000f005f01", "v2:bc2501003e8102")
    def ask(e, at):
        e.command(at, bytes.fromhex("01261220133800"))
        for i, c in enumerate(reads): e.command(at + 500 + 700 * i, bytes.fromhex(c.removeprefix("v2:")), v2=c.startswith("v2:"))
        n1, n2 = len(e.notified), len(e.notified_v2)
        with contextlib.redirect_stdout(io.StringIO()):
            e.run(at + 6000)
        return [n for n in e.notified[n1:] if n[0] in (0x16, 0x21, 0x15, 0x43)], b"".join(e.notified_v2[n2:])
    e = ringemu.Emu(quiet_mem=True, image=R09, kernel="model")
    e.walk_hz = 2
    for i, c in enumerate(("16020105", "3a030201", "2102102700e09304b80b007800e001", "01261220132930")): e.command(3000 + 300 * i, bytes.fromhex(c))
    e.wear(6000)
    e.command(430000, bytes([8]))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(436000)
    assert e.resets == 1 and not e.ftl_rom
    before, ram = ask(e, 437000), bytes(e.uc.mem_read(0x200000, 0x40000))
    e.save_flash(tmp_path / "flash.bin")
    assert bytes(e.uc.mem_read(0x200000, 0x40000)) == ram and (tmp_path / "flash.bin").stat().st_size == 0x80000
    assert not (ringemu.HERE / "firmware" / "flash_r09.bin").exists() or ringemu.FLASH_R09.name != "flash_r09.bin"
    new = ringemu.Emu(quiet_mem=True, image=R09, kernel="model", flash=tmp_path / "flash.bin")
    assert new.ftl_rom and new.layout[4:8] == (0x84A000, 0x4000, 0x84E000, 0x24000)
    new.walk_hz = 2
    new.boot()
    v1, v2 = after = ask(new, 3000)
    assert after == before and new.resets == 0
    assert v1[0][:4] == bytes.fromhex("16010105") and v1[1][:5] == bytes.fromhex("2101102700")       # the settings
    slots = b"".join(p[2:15] for p in v1 if p[0] == 0x15 and p[1] >= 2)
    assert sum(1 for v in slots if 40 <= v <= 120) == 2                                                # two heart-rate slots
    assert struct.unpack_from("<H", [p for p in v1 if p[0] == 0x43][-1], 9)[0] > 500                   # steps
    assert v2_days(v2, 0x25)[-1] == bytes([0, 30]) + bytes(27) + b"\xa6" + bytes(20)                   # the 13:30 temperature
    with pytest.raises(RuntimeError):                                                                  # a partial dump is refused
        (tmp_path / "short.bin").write_bytes(bytes(0x1000)); ringemu.Emu(quiet_mem=True, image=R09, flash=tmp_path / "short.bin")


# ---- NW10: the I2C block, the optical chip and the link as the parts behave (emu/README.md)
def i2c_block():
    """The I2C controller and its bus by themselves, set up as stock does (300 kHz); nothing of the image runs, e.cyc is moved by hand."""
    e = ringemu.Emu(quiet_mem=True, trace=True, image=R09, kernel="real", stack="model")
    e.w32(0x40015000, 0x65); e.w32(0x4001501C, 0x34); e.w32(0x40015020, 0x45); e.w32(0x4001506C, 1)
    for pad, fn in ringemu.I2C_PADS:
        e.uc.mem_write(0x40000280 + pad, bytes([fn]))
        e.aon[ringemu.PAD_REG[pad]] = ringemu.PAD_POWER | ringemu.PAD_PINMUX | ringemu.PAD_PULL
    e.stop_cyc = 1 << 60
    e.skips = False
    e.i2c("I2C0", 0x04, True, ringemu.VC30)
    e.cyc = 0
    return e, lambda off: e.i2c("I2C0", off, False, 0), lambda *b: [e.i2c("I2C0", 0x10, True, v) for v in b]


BIT = 133                       # cycles a bit at stock's SCL counts
regs_of = lambda e, dev=ringemu.VC30: e.bus["I2C0"]["devs"].get(dev, {})


@needs_rom
def test_an_i2c_transfer_takes_its_time_on_the_bus():
    e, get, put = i2c_block()
    put(0x40, 0x11, 0x222)                                              # register 40 = 11, 41 = 22, stop
    assert get(0x74) == 3 and get(0x70) & 0x27 == 0x23 and regs_of(e) == {}      # queued: active, room in the queue, not empty
    e.cyc = 10 * BIT                                                    # start, address, acknowledge: the first byte goes on the wire
    assert get(0x74) == 2
    e.cyc = 28 * BIT                                                    # the last byte has left the queue and not the wire
    assert get(0x74) == 0 and get(0x70) & 5 == 5 and regs_of(e) == {0x40: 0x11} and not get(0x34) & 1 << 9
    e.cyc = 37 * BIT
    assert get(0x70) & 1 and regs_of(e) == {0x40: 0x11, 0x41: 0x22}
    e.cyc = 38 * BIT                                                    # and the stop
    assert get(0x70) & 0x27 == 6 and get(0x34) & 1 << 9 and get(0x60) == 0 and not get(0x34) & 1 << 9
    put(0x40, 0x100, 0x300)                                             # a read: repeated start, two bytes
    e.cyc += (10 + 9 + 10 + 9) * BIT
    assert get(0x78) == 1 and get(0x70) & 8 and get(0x10) == 0x11
    e.cyc += 10 * BIT
    assert get(0x10) == 0x22 and get(0x70) & 0x2F == 6
    e.i2c_stretch[ringemu.VC30] = 100                                   # it holds SCL low 100 us after its address
    at = e.cyc
    put(0x240)
    e.cyc = at + 20 * BIT
    assert get(0x70) & 1
    e.cyc += 4000
    assert not get(0x70) & 1
    put(*range(25))                                                     # one too many for the queue's 24 (the first is not on the wire yet)
    assert get(0x34) & 8 and any("queue full" in ev["text"] for ev in e.trace)


@needs_rom
@pytest.mark.parametrize("off", ["disabled", "deep sleep"])
def test_a_controller_turned_off_cuts_the_transfer(off):
    e, get, put = i2c_block()
    put(0x40, 0x11, 0x222)
    e.cyc = 30 * BIT                                                    # queue empty, the second byte on the wire: too early
    if off == "disabled": e.i2c("I2C0", 0x6C, True, 0)
    else: e.i2c_off(off)
    assert regs_of(e) == {0x40: 0x11} and get(0x70) & 1 == 0
    assert [c[1:] for c in e.i2c_cuts] == [(ringemu.VC30, b"\x40\x11", b"", "data")] and any(ev["kind"] == "cut" for ev in e.trace)
    e.w32(0x4001506C, 0)
    with pytest.raises(ringemu.NotModelled, match="controller that is off"): put(0x40)


@needs_rom
def test_no_acknowledge_aborts_until_it_is_cleared():
    e, get, put = i2c_block()
    def write(*b):
        put(*b[:-1], b[-1] | 0x200)
        e.cyc += 60 * BIT
        return get(0x80)
    e.absent.add(ringemu.VC30)
    assert write(0x40, 1) == 1 and get(0x34) & 1 << 6                   # address, IC_TX_ABRT_SOURCE bit 0
    e.absent.clear()
    assert write(0x40, 1) == 1 and regs_of(e) == {}                     # the queue takes nothing before IC_CLR_TX_ABRT is read
    get(0x54)
    assert write(0x40, 1) == 0 and regs_of(e) == {0x40: 1}
    e.i2c_nack(ringemu.VC30, 2, reg=0x41, byte=2)                       # the first data byte, twice, only behind register 41
    assert write(0x42, 5) == 0 and write(0x41, 6) == 8 and get(0x54) == 0 and write(0x41, 6) == 8
    get(0x54)
    assert write(0x41, 7) == 0 and regs_of(e) == {0x40: 1, 0x42: 5, 0x41: 7}


@needs_rom
def test_sda_held_low_needs_nine_clocks_by_hand():
    e, get, put = i2c_block()
    e.sda_low = 9
    put(0x40, 0x211)
    e.cyc += 1000 * BIT
    assert get(0x70) & 5 == 1 and get(0x80) == 0 and regs_of(e) == {}   # busy for ever, and no error
    scl = ringemu.PAD_REG[ringemu.I2C_PADS[0][0]]
    for n in range(9):
        assert e.sda_low == 9 - n
        e.aon_write(scl, 0x10A)                                         # Pad_Config as software: output on, low
        e.aon_write(scl, 0x107)                                         # high
    e.aon_write(scl, ringemu.PAD_POWER | ringemu.PAD_PINMUX | ringemu.PAD_PULL)
    e.cyc += 40 * BIT
    assert e.sda_low == 0 and get(0x70) & 5 == 4 and regs_of(e) == {0x40: 0x11}
    put(0x140, 0x300)
    e.cyc += 12 * BIT
    e.i2c_off("chip reset")                                             # in the middle of a byte read: the chip may keep SDA
    assert e.i2c_cuts[-1][4] == "data" and e.sda_low > 0


def stock_real(ms, cmds, setup=lambda e: None, still=True, stack="model", mtu=23):
    e = ringemu.Emu(quiet_mem=True, trace=True, image=R09, kernel="real", stack=stack)
    e.still, e.mtu = still, mtu
    for t, c in cmds: e.command(t, bytes.fromhex(c))
    setup(e)
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()): e.run(ms)
    return e


bus_after = lambda e, ms: sum(ev["kind"] == "bus" and ev["t"] >= ms for ev in e.trace)
heart = lambda e: [n[3] for n in e.notified if n[:2] == b"\x69\x01"]


@needs_rom
def test_stocks_transfers_are_whole_and_well_inside_its_waits():
    # A heart rate: stock leaves the controller on and waits for the bus before each transfer, up to 5 ms (0x83945E..): no transfer is cut.
    e = stock_real(12000, [(3000, "6901")])
    assert e.i2c_cuts == [] and bus_after(e, 3000) > 300 and 20 < e.i2c_polls < 500
    slow = stock_real(6000, [(3000, "6901")], lambda e: setattr(e, "skips", False))        # every poll run: the same traffic
    shape = lambda e: [(ev["tx"], len(ev["rx"])) for ev in e.trace if ev["kind"] == "bus" and ev["dev"] == ringemu.VC30 and ev["t"] < 5500]
    assert shape(slow) == shape(e) and slow.i2c_polls == 0


@needs_rom
def test_stock_without_its_optical_chip_and_with_one_refused_write():
    gone = stock_real(12000, [(3000, "6901")], lambda e: e.absent.add(ringemu.VC30))
    assert not any(heart(gone)) and any(n[:3] == b"\x69\x01\x01" for n in gone.notified) and gone.resets == 0      # it says it failed
    # Its write returns as soon as the bytes are queued: the refusal of 7b = a5 stops the transfer after it too
    e = stock_real(6000, [(3000, "6901")], lambda e: later(e, 2900, lambda: e.i2c_nack(ringemu.VC30, reg=0x7B)))
    after = [ev for ev in e.trace if ev["kind"] in ("nack", "bus") and ev["dev"] == ringemu.VC30 and ev["t"] >= 2900]
    i = next(i for i, ev in enumerate(after) if ev["kind"] == "nack")
    assert after[i - 1]["tx"] == "01" and after[i + 1]["tx"] not in ("7ba5", "4cc8"), [ev["tx"] for ev in after[i - 1:i + 3]]


@needs_rom
def test_stock_frees_a_stuck_bus_after_ten_failures():
    e = stock_real(12000, [(3000, "6901")], lambda e: later(e, 6000, lambda: setattr(e, "sda_low", 9)))
    free = next(ev["t"] for ev in e.trace if "lets SDA go" in ev["text"])
    assert 6000 < free < 7000 and bus_after(e, free + 100) > 100
    # nobody clocks it out: not one transfer more
    e = stock_real(6800, [(3000, "6901")], lambda e: later(e, 6000, lambda: setattr(e, "sda_low", 10 ** 9)))
    assert e.sda_low < 10 ** 9 and bus_after(e, 6010) == 0


# ---- the optical chip
def optical_e(setup, bpm=75, ms=30000, kernel="model", **k):
    old, ringemu.PULSE_BPM = ringemu.PULSE_BPM, bpm
    try:
        e = ringemu.Emu(quiet_mem=True, trace=True, image=R09, kernel=kernel, stack="model")
        e.still = True
        for name, v in k.items(): setattr(e, name, v)
        e.command(3000, bytes.fromhex(setup))
        e.boot()
        with contextlib.redirect_stdout(io.StringIO()): e.run(ms)
    finally: ringemu.PULSE_BPM = old
    return e


@needs_rom
@pytest.mark.parametrize("bpm", [55, 75, 110])
def test_stock_reads_the_fed_pulse_at_rest(bpm):
    # With breathing and 40 ms of beat-to-beat difference: within 3 beats a minute.
    e = optical_e("6901", bpm, kernel="real", rmssd_ms=40, breath=0.2)
    assert heart(e)[-1] and all(abs(v - bpm) <= 3 for v in heart(e) if v), heart(e)
    d = [b - a for a, b in zip(e.beats, e.beats[1:])]
    got = math.sqrt(sum((b - a) ** 2 for a, b in zip(d, d[1:])) / (len(d) - 1)) / 1000
    assert 20 < got < 60


@needs_rom
def test_motion_in_the_light_spoils_stocks_pulse():
    off = lambda **k: abs(heart(optical_e("6901", 55, kernel="real", **k))[-1] - 55)
    assert off() <= 3 and off(artefact=0.3) <= 3 and off(artefact=0.3, still=False, walk_hz=1.8) > 20


@pytest.mark.parametrize("dc, ambient", [(12000, 0), (60000, 0), (26000, 30000)])
def test_stock_steps_the_led_until_the_level_is_in_its_window(monkeypatch, dc, ambient):
    monkeypatch.setattr(ringemu, "LIGHT_DC", dc)
    e = optical_e("6901", ambient=ambient)
    status = [bytes.fromhex(ev["rx"])[0] for ev in e.trace if ev["kind"] == "bus" and ev["dev"] == ringemu.VC30 and ev["tx"] == "02"]
    assert status[0] == 5 and status[-1] == 4                           # bit 0: outside the window
    led = regs_of(e)[0x42]
    assert led > 0x40 if dc == 12000 else led < 0x40
    assert abs(heart(e)[-1] - 75) <= 3


def test_the_optical_chips_light_saturates_at_both_ends_and_knows_a_finger():
    e = ringemu.Emu(quiet_mem=True, image=R09)
    regs = {0x40: 0x90, 0x41: 0x15, 0x42: 0x40, 0x43: 0x95}
    level = lambda: [e.vc30_light(regs, 0x40, 40_000 * i) for i in range(50)]
    clean = level()
    assert max(abs(v / ringemu.LIGHT_DC - 1) for v in clean) < 0.035 and max(clean) - min(clean) > 0.04 * ringemu.LIGHT_DC
    e.perfusion = 0.01
    assert max(level()) - min(level()) < 0.025 * ringemu.LIGHT_DC
    e.ambient = 60000
    assert set(level()) == {0xFFFF}
    e.ambient = -60000
    assert set(level()) == {0}
    e.ambient, e.on_finger = 0, False
    assert max(level()) == min(level()) < 1000


def test_the_optical_chips_frame_follows_its_registers():
    # Sample period 4D:4E, samples 4F, frames an interrupt 50, extras 53; what has no model stops the run.
    e = ringemu.Emu(quiet_mem=True, trace=True, image=R09, kernel="model")
    e.boot = lambda: None
    regs, fired = {}, []
    e.raise_pin = lambda pin: fired.append(e.now)
    e.w32(0x40001030, 1 << ringemu.VC30_PIN)
    e.hw["ms"] = {"at": 0, "interval": 1, "fire": lambda: None}
    def on(**k):
        fired.clear()
        for r, v in {0x7B: 0xA5, 0x40: 0x90, 0x41: 0x15, 0x42: 0x40, 0x43: 0x95, 0x4D: 3, 0x4E: 0x1F, 0x4F: 4, 0x50: 0, 0x51: 0xA6, 0x52: 0x27, 0x53: 0xF2,
                     **{int(n[1:], 16): v for n, v in k.items()}}.items(): e.vc30_write(regs, r, v)
        e.vc30_write(regs, 0x7B, 0x5A)
        e.run(e.now + 1201)
        assert e.vc30_write(regs, 0x7B, 0) is None and 0x40 not in regs         # a stop forgets the setting
        return [b - a for a, b in zip(fired, fired[1:])]
    assert set(on()) == {200} and regs[4] == 6 * 16 % 128
    assert set(on(r50=1)) == {400} and set(on(r4F=9)) == {400} and set(on(r4D=1, r4E=0x8F)) == {100}
    on(r53=0x12)
    assert regs[4] == 6 * 10
    assert on(r52=0x20) == []
    for reg, v in ((0x7B, 0x33), (0x60, 0)):
        with pytest.raises(ringemu.NotModelled, match="optical chip"): e.vc30_write(regs, reg, v)
    e.bus["I2C0"] = {**e.busstate("I2C0"), "reg": 0x30, "devs": {ringemu.VC30: regs}}
    with pytest.raises(ringemu.NotModelled, match="optical chip"): e.vc30_read(e.bus["I2C0"], 0)


def test_stocks_blood_oxygen_does_not_follow_the_light():
    # Fed 97 and 85 (the red pulse 0.52 and 1.0 of the infrared one): it says 96..99 to both.  A caution: which slot is red is not certain.
    for spo2 in (97, 85):
        e = optical_e("6903", ms=40000, spo2=spo2)
        frames = [struct.unpack(">26H", bytes.fromhex(ev["rx"])) for ev in e.trace if ev["kind"] == "bus" and ev["dev"] == ringemu.VC30 and ev["tx"] == "ff" and len(ev["rx"]) == 104]
        slot = lambda i: [v for f in frames[-30:] for k in (0, 13) for v in f[k + i:k + 10:2]]
        size = lambda v: (max(v) - min(v)) / sum(v) * len(v)
        assert abs(size(slot(1)) / size(slot(0)) - (110 - spo2) / 25) < 0.05                # slot 0 infrared, slot 1 red
        got = {n[3] for n in e.notified if n[:2] == b"\x69\x03" and n[3]}
        assert got and got <= set(range(96, 100)), got


# ---- the link
def linked(ms, cmds=((3000, "03"),), setup=lambda e: None): return stock_real(ms, cmds, setup, stack="real", mtu=247)


@needs_flash
def test_stocks_wake_ups_on_the_link_of_the_dump():
    # The dump: 45 ms, latency 4 (ringemu.LINK_RT09), 46,024 wake-ups in 5,690 s = 8.1/s while ringprobe read it, 3.6 to 3.7 requests a second.
    # Idle, that link has an event every 225 ms; a request waits for one, its answer goes out at the next, 45 ms later: 270 ms, two wake-ups.
    def rate(reading):
        marks, asked = [], []
        def reader(e):
            if len(e.notified) > len(asked):
                asked.append(e.now)
                e.ble_write(bytes([0xA1, 0x10]).ljust(15, b"\0") + b"\xb1")
            e.hw["reader"] = {"at": e.now + 5, "interval": None, "fire": lambda: reader(e)}
        def setup(e):
            e.phone_link = ringemu.LINK_RT09
            for ms in (10000, 40000): later(e, ms, lambda: marks.append(e.time_account()["wakes"]))
            if reading: later(e, 5000, lambda: reader(e))
        e = linked(40100, setup=setup)
        assert e.resets == 1
        return sum(marks[1][k] - marks[0].get(k, 0) for k in marks[1]) / 30, sum(t >= 10000 for t in asked) / 30
    idle, _ = rate(False)
    busy, asked = rate(True)
    assert 4.3 < idle < 5.0 and 7.2 < busy < 8.2 and 3.5 < asked < 3.8, (idle, busy, asked)


@needs_flash
def test_stock_asks_for_a_slow_link_when_the_phone_comes_back():
    # 25..50 ms, latency 4, 5 s, and 16 s later 100..125 ms: the dump's 45 ms is a phone's answer to the first.  On the first link after a
    # start it asks for nothing here: 20 wake-ups a second.
    wakes = []
    def setup(e):
        later(e, 6001, e.ble_disconnect)
        for ms in (5000, 6000, 32000, 42000): later(e, ms, lambda: wakes.append(e.time_account()["wakes"]["radio"]))
    e = linked(42100, ((3000, "03"), (12000, "03")), setup)
    assert e.param_wishes == [(20, 40, 4, 500), (80, 100, 4, 500)] and e.hci["conn"]["iv"] == 125
    assert 18 <= wakes[1] - wakes[0] <= 22 and 15 <= wakes[3] - wakes[2] <= 18          # 1 s; 10 s at one in 625 ms


@needs_flash
@pytest.mark.parametrize("answer, got", [(None, (32, 2, 400)), (False, ringemu.LINK), ((24, 0, 300), (24, 0, 300))])
def test_the_phone_answers_a_wish_for_other_link_parameters(answer, got):
    ups = []
    def setup(e):
        e.phone_params, rx = answer, e.hci_rx
        e.hci_rx = lambda kind, data: (ups.append((kind, data)), rx(kind, data))
        wish = struct.pack("<HHHHBBH4H", 0x10, 16, 12, 5, 0x12, 7, 8, 16, 32, 2, 400)           # L2CAP, as our firmware asks
        later(e, 6000, lambda: e.phone_rx(wish))
    e = linked(9000, ((3000, "03"), (8000, "03")), setup)
    c = e.hci["conn"]
    assert e.param_wishes == [(16, 32, 2, 400)] and (c["iv"], c["latency"], c["sup"]) == (got[0] * 1.25, got[1], got[2] * 10)
    assert [d[8:] for k, d in ups if k == 2 and d[6] == 5] == [struct.pack("<BBHH", 0x13, 7, 2, answer is False)]
    assert (4, struct.pack("<BBBBHHHH", 0x3E, 10, 3, 0, 0x10, *got)) in ups or answer is False
    ram = bytes(e.uc.mem_read(0x200000, 0x16000))
    assert struct.pack("<3H", *got) in ram and len(e.notified) == 2     # the stack's own note of it


@needs_flash
def test_a_long_write_comes_in_pieces_and_one_cut_short_does_not_arrive():
    # A phone without the data length extension: 27 bytes a packet.  The stack puts the write together; if the phone goes in the middle of
    # one the update service hears nothing, and the ring takes the next phone.
    asked = b"\xbc\x25" + struct.pack("<HH", 100, ringemu.crc16(bytes(100))) + bytes(100)
    def setup(gone):
        def go(e):
            e.phone_len = 27
            later(e, 6000, lambda: (e.ble_write(asked, ringemu.OTA_UUID), gone and setattr(e, "leave_after", 4)))
        return go
    whole = linked(9000, setup=setup(False))
    assert whole.hci["conn"]["len"] == 27 and whole.notified_v2 and whole.connected
    e = linked(20000, ((3000, "03"), (15000, "03")), setup(True))
    assert not e.notified_v2 and len(e.notified) == 2 and e.resets == 1
    assert [ev["text"][:40] for ev in e.trace if ev["kind"] == "ble_conn"][1].startswith("BLE phone disconnected (reason 0x13)")


@needs_flash
def test_a_link_is_lost_by_its_timeout_and_a_silent_phone_is_borne():
    e = linked(20000, ((3000, "03"), (15000, "03")), lambda e: (setattr(e, "phone_link", (36, 4, 500)), setattr(e, "link_stalls", ((6000, 13000),))))
    lost = [ev["t"] for ev in e.trace if "reason 0x8" in ev["text"]]
    assert len(lost) == 1 and 10700 < lost[0] < 11100 and len(e.notified) == 2
    e = linked(60000, (), lambda e: later(e, 3000, lambda: e.link_up(discover=False)))
    assert e.connected and e.resets == 1 and not e.services and not e.notified


@needs_flash
def test_notifications_lost_behind_the_radio_and_a_phone_that_waits_for_advertising():
    def setup(e):
        later(e, 1, lambda: e.ble_write(bytes([3]).ljust(15, b"\0") + b"\3"))
        later(e, 4000, lambda: setattr(e, "lose", 1))
    e = linked(8000, ((5000, "03"), (6000, "03")), setup)
    assert len(e.lost) == 1 and e.lost[0][0] == 3 and e.phone_wait is None and [n[0] for n in e.notified][-1] == 3
    up = next(ev["t"] for ev in e.trace if ev["text"] == "BLE phone connected")
    assert 1 < up < 3000


@needs_flash
def test_a_phone_that_comes_back_at_once_leaves_the_stack_advertising_when_it_goes():
    """The link must not reach the stack before the answer to its "advertise": it would then think it advertises for ever."""
    def back(e): e.ble_disconnect(), e.link_up()
    e = linked(12000, (), lambda e: (later(e, 3000, e.link_up), later(e, 5000, lambda: back(e)), later(e, 8000, e.ble_disconnect)))
    assert sum(ev["text"] == "BLE phone connected" for ev in e.trace) == 2 and not e.connected and "adv" in e.hw
