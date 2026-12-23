"""The power meter (ringemu.Emu.power) and the scripted day (day.py): the arithmetic, the bookkeeping, and what our firmware may draw.

Run: python -m pytest -q -p no:faulthandler emu/test_power.py       about 5 minutes; with RINGEMU_LONG=1 also the whole days, for stock and for ours
Needs the dumps, SDK and GCC of test_main.py; the build goes to a folder of its own."""
import collections, contextlib, io, os, sys

import pytest

import day, ringemu

sys.path.insert(0, str(ringemu.HERE.parent / "fw"))
import build, get_sdk

HOUR = 3_600_000
# What our main may draw on the reference day, uA: measured (50.9 and 44.6, docs/newfw/POWER.md) plus 7 %; 2b9579c drew 62.0 and 51.7; at b379f82 the LED stayed too
# bright once the ring was off the finger: that one draws 76.7 and 60.7 and would fail here.  A firmware change that ends above the budget costs battery: read
# the breakdown it prints.  A lower result is a reason to lower the budget, a deliberate rise one to raise it and docs/newfw/POWER.md.
BUDGET_DAY, BUDGET_SLICE = 54.5, 47.7
NF3_GATED = 62, 0.4                             # "rich, gated", and the model's own +-40 % (NF3 1)

dumps = pytest.mark.skipif(not (ringemu.ROM_FILE and ringemu.ROM_FILE.exists() and ringemu.FLASH_R09.exists() and ringemu.PATCH_RAM.exists()),
                           reason="needs the ROM dump and the ring's flash and RAM dumps")
long = pytest.mark.skipif(not os.environ.get("RINGEMU_LONG"), reason="a whole day, 23 to 36 minutes: set RINGEMU_LONG=1")


@pytest.fixture(scope="module")
def first(tmp_path_factory):
    if not get_sdk.SDK.exists(): pytest.skip("needs the SDK: python fw/get_sdk.py")
    if not build.compiler(): pytest.skip("needs arm-none-eabi-gcc (docs/newfw/NF1-toolchain.md section 5)")
    was, build.OUT = build.OUT, tmp_path_factory.mktemp("fw")       # not fw/build: other work may be rebuilding that
    try:
        build.build()
        return build.OUT / "first.bin"
    finally: build.OUT = was


def quietly(fn, *a, **k):
    with contextlib.redirect_stdout(io.StringIO()): return fn(*a, **k)


def counts(**k): return collections.Counter({a.replace("_", " "): v for a, v in k.items()})


# ---- arithmetic
def test_a_known_hour_gives_the_charge_worked_out_by_hand():
    # An hour: 3.6 s running, 7.2 s waiting, 3589.2 s asleep; 3600 wake-ups, each for an advertisement of 23 bytes on three channels; the
    # accelerometer at 25 Hz in its lowest mode; 600 s of green light at code 40, 25 a second.
    n = counts(us=3600e6, active=3.6e6, idle=7.2e6, dlps=3589.2e6, wakes=3600, adv_packets=3 * 3600, adv_sent=3 * 3600 * 39 * 8, optic_on=600e6,
               led_green=600 * 25 * 0x41, charger=3600e6) + collections.Counter({"accel lp1 25": 3600e6})
    p = ringemu.power_of(n)
    by_hand = {"CPU running": 3.0, "CPU waiting": 1.0, "chip asleep": 3.9 * 0.997, "wake-ups": 0.8,             # 3 mA x 3.6 s / 3600 ...
               "advertising": 3 * (0.312 * 5.9 + 0.2 * 5.3),                                                     # uC an event = uA at one a second
               "accelerometer": 1.5, "optical chip": (15 * 600 + 0.4 * 3000) / 3600,
               "green light": 81.25 * 27.7 * 15000 / 1e3 / 3600,                                                 # 81.25 mA x 27.7 us x 15,000 samples
               "charger chip": 6.5, "regulator": 3.0, "self-discharge": 0.6}
    for k, (value, low, high) in p["uAh"].items():
        assert value == pytest.approx(by_hand.get(k, 0), rel=1e-6), k
        assert low <= value <= high, k
    assert p["hours"] == 1 and p["uA"][0] == pytest.approx(sum(by_hand.values())) and p["days"][0] == pytest.approx(525 / p["uA"][0])
    assert p["days"][1] < p["days"][0] < p["days"][2]


def test_the_coefficients_give_back_the_figures_they_come_from():
    c = {k: v[0] for k, v in ringemu.POWER.items()}
    assert all(low <= value <= high and unit in ("uA", "mA", "uC", "us", "ppm") and source for value, low, high, unit, source in ringemu.POWER.values())
    total = lambda **k: sum(ringemu.charge(counts(**k), c).values())
    # The datasheet's 16.5 uA: advertising every second, 23 bytes; the wake-up for it as the ROM does it here (Emu.nap_us: 0.60 ms running, 2.58 waiting).
    assert 3.9 + total(wakes=1, active=598, idle=2575, adv_packets=3, adv_sent=3 * 39 * 8) == pytest.approx(16.5, abs=0.1)
    # VC30F: 80 uA for heart rate and 500 for blood oxygen, at stock's settings: code 40, 25 samples a second, the proximity light 5 times.
    second = dict(optic_on=1e6, led_proximity=5 * 12)
    assert total(**second, led_green=25 * 65) == pytest.approx(80, abs=0.5) and total(**second, led_red=2 * 25 * 65) == pytest.approx(500, abs=3)
    # NF3 3's connection events without their 3.9 uC of wake-up, and its packet of 244 bytes.
    for gap, uc in ((7.5, 6.4), (48.75, 6.5), (100, 6.7), (1000, 9.3), (4000, 18)):
        assert total(link_events=1, link_gaps=gap * 1000) == pytest.approx(uc - 3.9, abs=0.15)
    assert total(link_packets=1, bytes_sent=251) == pytest.approx(15, rel=0.06)


# ---- stock, and the bookkeeping
@dumps
def test_stock_for_a_still_unconnected_hour():
    e = ringemu.Emu(quiet_mem=True, image=day.STOCK, kernel="real", stack="real")
    e.still = True
    quietly(e.boot)
    e.command(3000, bytes.fromhex("16020205"))                   # no heart rate on a schedule
    quietly(e.run, 60_000)
    e.ble_disconnect()
    quietly(e.run, 120_000)
    e.power_mark()
    a, whole = e.time_account(), e.power_counts()
    quietly(e.run, e.now + HOUR // 2)
    half, middle = e.power(), e.power_counts()
    quietly(e.run, 120_000 + HOUR)
    b, p, n = e.time_account(), e.power(), e.power_counts() - whole
    # conservation: the times add up to the time, the states of each part too, the consumers to the average, two halves to the whole
    assert sum(b[k] - a[k] for k in ("active", "idle", "dlps")) == n["us"] == pytest.approx(HOUR * 1000, abs=5000)
    assert n["active"] + n["idle"] + n["dlps"] == n["us"]
    for part in ("accel ", "charger"): assert sum(v for k, v in n.items() if k.startswith(part)) == n["us"]
    assert sum(v for v, _, _ in p["uAh"].values()) == pytest.approx(p["uA"][0] * p["hours"])
    rest = ringemu.power_of(e.power_counts() - middle)
    for k, (v, _, _) in p["uAh"].items(): assert half["uAh"][k][0] + rest["uAh"][k][0] == pytest.approx(v)
    assert n["wakes"] == pytest.approx(sum(b["wakes"].values()) - sum(a["wakes"].values()), abs=2)      # some ends of sleep have two causes
    # NF3 6 for this case, profile A: 14.4 always + 13.7 advertising (its wake-ups included) + 5.6 accelerometer + 8.1 timer ticks = 41.8.  Two of them the
    # emulator corrects: stock's housekeeping tick does not wake the sleeping chip, so no 8.1 (NF7: 17 timer wake-ups an hour, not 5400), and the part
    # is an LIS2DW12 asleep at 12.5 Hz, 2.5 uA, not 5.6.  What is left, 30.6, has to agree within 10 %: the same datasheet figures, counted.
    print(p)
    assert p["uA"][0] == pytest.approx(14.4 + 13.7 + 2.5, rel=0.1)
    assert e.steady["charger"][0] == "charger" and n["accel lp3 12.5"] > 0.99 * n["us"] and n["adv packets"] == pytest.approx(3 * 3600 / 1.005, rel=0.01)


@dumps
def test_an_open_link_costs_what_nf3_says():
    # 48.75 ms without latency: 134 uA, 80 of them the wake-ups of 3.9 uC.  Here they take the time the emulator sees.
    e = day.Stock(day.STOCK)
    e.still = True
    e.go(5000, boot=True)
    e.say("16020205")
    e.go(3000)
    e.power_mark()
    e.go(60_000)
    p = e.power()
    link, wakes = p["uAh"]["link"][0] * 60, sum(p["uAh"][k][0] for k in ("CPU running", "CPU waiting", "wake-ups")) * 60
    assert e.connected and e.hci["conn"]["iv"] == 48.75 and p["uAh"]["advertising"][0] == 0
    assert link == pytest.approx(2.6 / 0.04875, rel=0.05) and link + wakes == pytest.approx(134, rel=0.2)


# ---- our firmware
def over(r, budget):
    ua = ringemu.power_of(r["all"])["uA"][0]
    print("\n" + day.report(r))
    return f"{ua:.1f} uA, the budget is {budget}: the breakdown is in the output" if ua > budget else None


@dumps
def test_two_hours_of_the_reference_day_stay_in_the_budget(first):
    """Every part of the day at a twelfth of its length.  Not a day: the night is too short for the light saved by day."""
    r = quietly(day.run, first, 2)
    n, e = r["all"], r["emu"]
    assert n["us"] == pytest.approx(2 * HOUR * 1000, abs=2e6) and r["resets"] == 0 and r["syncs"] == 2 and {"DAY", "SLEEP", "OFF"} <= set(r["states"])
    assert sum(k["us"] for _, k in r["parts"]) == n["us"] and n["active"] + n["idle"] + n["dlps"] == n["us"]
    lit = e.ask("COUNTERS", first=0)["c2"]                        # the ring's own count of light seconds since its start
    assert e.use["optic on"] / 1e6 == pytest.approx(lit, rel=0.03)
    # The light is the largest consumer and goes out early when no pulse is found: the night has to be measured with one (Ring.perfusion's sign).
    night = [x.fields for x in e.records if x.type == "OPTIC"][-3:]
    assert all(x["end"] == 1 and abs(x["bpm"] - 55) <= 3 for x in night), night
    assert not over(r, BUDGET_SLICE), over(r, BUDGET_SLICE)


@dumps
@long
def test_the_reference_day_of_our_main(first):
    r = quietly(day.run, first)
    assert r["resets"] == 0 and r["syncs"] in (23, 24)
    ua, (nf3, band) = ringemu.power_of(r["all"])["uA"][0], NF3_GATED
    assert abs(ua - nf3) <= band * nf3, f"NF3 says {nf3} uA for rich, gated, the meter {ua:.1f}"
    assert not over(r, BUDGET_DAY), over(r, BUDGET_DAY)


@dumps
@long
def test_the_reference_day_of_stock():
    r = quietly(day.run, "stock")
    print("\n" + day.report(r))
    assert r["resets"] == 0 and r["all"]["led red"] and r["all"]["led green"]
