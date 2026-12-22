"""Replay (README "Replay"): Ring lab recordings instead of the fake sensor signals.

Run: python -m pytest -q -p no:faulthandler test_replay.py
The round trips need no recording.  The tests on ../recordings (the user's own, untracked) skip without that folder.
"""
import contextlib, io, math

import pytest

import patch_fw, ringemu

REC = ringemu.HERE.parent / "recordings"
LIGHT = sorted(REC.glob("circa-light-*.csv"))
MEASURE = 1500      # queue entries in one live measurement (30 s at 50 a second; the recordings show 1514)


@pytest.fixture(scope="module")
def images(tmp_path_factory):
    d, stock = tmp_path_factory.mktemp("fw"), ringemu.IMAGE.read_bytes()
    (d / "ca0009.bin").write_bytes(patch_fw.patch(stock))
    (d / "ca0010.bin").write_bytes(patch_fw.patch(stock, 10))
    return {"stock": ringemu.IMAGE, "ca0009": d / "ca0009.bin", "ca0010": d / "ca0010.bin"}


def run(image, ms, cmds, light=None, motion=None):
    """Boot image, send cmds {ms: hex}, run ms -> the Emu."""
    e = ringemu.Emu(quiet_mem=True, image=image)
    e.light, e.recording = light, motion
    for at, hx in cmds.items(): e.command(at, bytes.fromhex(hx))
    e.boot()
    with contextlib.redirect_stdout(io.StringIO()):
        e.run(ms)
    assert e.resets == 1 and not e.hung
    return e


def pulses(e): return [n[3] for n in e.notified if n[0] == 0x69 and n[3]]


def light_sent(e):
    """The light copy's values (a1 0c), as the app's parseLightPacket reads them."""
    return [int.from_bytes(n[3 + i:6 + i], "little") for n in e.notified if n[:2] == b"\xa1\x0c" for i in range(0, n[2], 3)]


def motion_sent(e):
    """The motion stream's samples (a1 05) in mg with their seq, as the app's parseMotionPacket and recordMotion give them."""
    out = []
    for n in e.notified:
        if n[:2] != b"\xa1\x05": continue
        k, seq = n[2] // 6, n[3] & 63 | (n[5] & 63) << 6 | (n[7] & 63) << 12
        mg = [(int.from_bytes(n[3 + 2 * i:5 + 2 * i], "little", signed=True) >> 6) * 8 for i in range(3 * k)]
        out += [(*mg[3 * i:3 * i + 3], seq - (k - 1 - i)) for i in range(k)]
    return out


def write_light(path, values):
    path.write_text("n,arrival_ms,value\n" + "".join(f"{i},0,{v}\n" for i, v in enumerate(values)))


def write_motion(path, rows):
    path.write_text("# label=other\nn,arrival_ms,x_mg,y_mg,z_mg,seq\n" + "".join(f"{i},0,{x},{y},{z},{seq}\n" for i, (x, y, z, seq) in enumerate(rows)))


def looped(rec, sent):
    """True when sent is one unbroken stretch of rec, read round and round."""
    return any(all(rec[(k + i) % len(rec)] == s for i, s in enumerate(sent)) for k in range(len(rec)))


def estimate(values):
    """Pulse of a light recording, not the firmware's way: the strongest spectral line in 40..200 bpm (half-bpm steps)
    of channel 1 (bits 21..22 = 1; 21 bits, signed; 25 a second) less its 1 s moving mean."""
    x = [(v & 0x1FFFFF) - (0x200000 if v & 0x100000 else 0) for v in values if v >> 21 == 1]
    x = [v - sum(w) / len(w) for i, v in enumerate(x) for w in [x[max(0, i - 12):i + 13]]]
    power = lambda bpm: abs(sum(v * complex(math.cos(a), -math.sin(a)) for i, v in enumerate(x) for a in [2 * math.pi * bpm / 60 / 25 * i]))
    return max((b / 2 for b in range(80, 401)), key=power)


def rough_steps(rec):
    """Steps in a motion recording, roughly: upward crossings of 150 mg by |a| less its 1 s moving mean, at least 0.32 s apart."""
    a = [math.sqrt(x * x + y * y + z * z) for x, y, z in rec]
    a = [v - sum(w) / len(w) for i, v in enumerate(a) for w in [a[max(0, i - 12):i + 13]]]
    steps, last = 0, -8
    for i in range(1, len(a)):
        if a[i - 1] < 150 <= a[i] and i - last >= 8: steps, last = steps + 1, i
    return steps


def steps_counted(e):
    """The stock step total: the firmware's own 73 12 <steps, 3 bytes big-endian> notifications."""
    return max((int.from_bytes(n[2:5], "big") for n in e.notified if n[:2] == b"\x73\x12"), default=0)


def test_light_round_trip(images, tmp_path, monkeypatch):
    # The fake pulse through ca0009's light copy into a Ring lab file, that file replayed: the copy then sends the file's
    # values, exactly and in order.  Not compared: the pulse.  The fake's entries carry no channel bits and come 7 to a
    # drain, which the firmware reads as 74; the same entries from the ring's kind of queue (50 a second) it reads as 68.
    monkeypatch.setattr(ringemu, "PULSE_BPM", 75)
    cmds = {3000: "6901", 3100: "a10a"}
    first = run(images["ca0009"], 36000, cmds)
    fake = light_sent(first)
    assert len(fake) > 500 and abs(pulses(first)[-1] - 75) <= 2
    write_light(tmp_path / "fake.csv", fake)
    fed = ringemu.load_light(tmp_path / "fake.csv")
    assert fed == fake
    again = light_sent(run(images["ca0009"], 36000, cmds, light=fed))
    assert len(again) > MEASURE and again == [fed[i % len(fed)] for i in range(len(again))]


def test_motion_round_trip(images, tmp_path):
    # The fake spin through ca0009's motion stream into a Ring lab file with 5 samples lost on the way, that file
    # replayed: the stream sends the file's samples (8 mg steps, as the file has them: no tolerance), the lost ones as
    # the sample before them.
    cmds = {3000: "a107"}
    rows = motion_sent(run(images["ca0009"], 14000, cmds))
    assert len(rows) > 250 and [r[3] for r in rows] == list(range(1, len(rows) + 1))
    write_motion(tmp_path / "spin.csv", rows[:100] + rows[105:])
    fed = ringemu.load_motion(tmp_path / "spin.csv")
    assert fed == [r[:3] for r in rows[:100]] + [rows[99][:3]] * 5 + [r[:3] for r in rows[105:]]
    again = [r[:3] for r in motion_sent(run(images["ca0009"], 14000, cmds, motion=fed))]
    assert len(again) > 250 and looped(fed, again)


def test_light_pulse_round_trip(images, tmp_path):
    # Entries as the ring's chip makes them (channel 0 a steady level, channel 1 a 75 bpm wave, 25 pairs a second): the
    # firmware reports that pulse; its light copy, written to a file and replayed, gives the same values and pulse again.
    made = [v for i in range(2 * MEASURE) for v in (5500, 1 << 21 | 52000 + int(500 * math.sin(2 * math.pi * 75 / 60 * i / 25)))]
    cmds = {3000: "6901", 3100: "a10a"}
    first = run(images["ca0009"], 36000, cmds, light=made)
    sent = light_sent(first)
    assert len(sent) > MEASURE and sent == made[:len(sent)]
    assert estimate(sent) == 75 and all(abs(p - 75) <= 2 for p in pulses(first)) and pulses(first)
    write_light(tmp_path / "made.csv", sent)
    again = run(images["ca0009"], 36000, cmds, light=ringemu.load_light(tmp_path / "made.csv"))
    assert light_sent(again) == sent and pulses(again) == pulses(first)


@pytest.mark.parametrize("path", LIGHT, ids=lambda p: p.name)
def test_recorded_light_gives_a_pulse(images, path):
    # Each of the user's light recordings under one live measurement (69 01, 30.5 s) on stock and on ca0010.  Asserted
    # for a recording that holds a whole measurement (no loop): readings come, all in 40..200, the same on both images
    # (ca0010 only differs outside 40..220).  How close they are to estimate() is in the task report, not asserted.
    light = ringemu.load_light(path)
    if not light: pytest.skip("no samples")
    stock, honest = (pulses(run(images[k], 36000, {3000: "6901"}, light=light)) for k in ("stock", "ca0010"))
    if len(light) >= MEASURE - 100: assert stock and all(40 <= p <= 200 for p in stock) and honest == stock, (stock, honest)


def test_recorded_motion_streams_and_steps(images):
    # The first desk, walk and ride recording of 1000 samples or more, at most 5 minutes of each, under ca0009's motion
    # stream: the stream is the recording, sample for sample.  Steps: none at the desk; on the walk the stock counter is
    # within half to double of rough_steps().
    if not REC.exists(): pytest.skip("no recordings folder")
    for label in ("desk", "walk", "ride"):
        rec = next((r[:7500] for p in sorted(REC.glob(f"circa-motion-{label}-*.csv")) for r in [ringemu.load_motion(p)] if len(r) >= 1000), None)
        if not rec: continue
        e = run(images["ca0009"], 3000 + len(rec) * 40, {3000: "a107"}, motion=rec)
        sent, steps = [r[:3] for r in motion_sent(e)], steps_counted(e)
        assert abs(len(sent) - len(rec)) <= 50 and looped(rec, sent), label
        if label == "desk": assert steps == 0
        if label == "walk": assert rough_steps(rec) / 2 <= steps <= rough_steps(rec) * 2, (steps, rough_steps(rec))
