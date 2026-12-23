"""Main (fw/ring.c, link.c, sensors.c, sleep.c; docs/newfw/MAIN.md) in the emulator, through a phone that speaks PROTOCOL.md; what
it downloads goes through the backend's decoder and metrics.

Run: python -m pytest -q -p no:faulthandler emu/test_main.py  (needs the same dumps, SDK and GCC as test_rescue.py)."""
import json, random, re, struct, subprocess, sys
from binascii import crc_hqx

import pytest

import main_emu, proto, ringemu, romboot
from main_emu import CHARGER, DAY, LOG, LOW, MAIN, OFF, SERVICE, SLEEP, TAPE, UTC0, WORKOUT, Ring, flash_with, metrics

sys.path.insert(0, str(ringemu.HERE.parent / "fw"))
import build, get_sdk, mkimg
from app import tape, tape_metrics

VECTORS = json.loads((ringemu.HERE.parent / "fw" / "proto_vectors.json").read_text())
HEALTHY, MINUTE, HOUR = 0xFFFF0000, 60_000, 3_600_000
CHARGER_PIN = 13
ACCEL, OPTIC, MP2662 = 0x19, 0x33, 0x07

pytestmark = [pytest.mark.skipif(not (ringemu.ROM_FILE and ringemu.ROM_FILE.exists()), reason="needs the ROM dump"),
              pytest.mark.skipif(not ringemu.FLASH_R09.exists(), reason="needs the ring's flash dump"),
              pytest.mark.skipif(not ringemu.PATCH_RAM.exists(), reason="needs the ring's RAM dump (ROM patch)")]


@pytest.fixture(autouse=True)
def finger(monkeypatch):
    """The dump holds a real calibration: 85 in the air, 254 on the finger."""
    monkeypatch.setattr(ringemu, "VC30_PROX", {True: 200 << 8, False: 90 << 8})
    monkeypatch.setattr(ringemu, "PULSE_BPM", 75)


@pytest.fixture(scope="module")
def fw():
    if not get_sdk.SDK.exists(): pytest.skip("needs the SDK: python fw/get_sdk.py")
    if not build.compiler(): pytest.skip("needs arm-none-eabi-gcc (docs/newfw/NF1-toolchain.md section 5)")
    build.build()
    return type("Files", (), {n: (build.OUT / f"{n}.bin").read_bytes() for n in ("rescue", "main", "first")})


@pytest.fixture
def start(fw):
    def start(ms=2000, log=(HEALTHY,), tape_data=b"", still=True, prepare=lambda e: None):
        e = Ring(flash_with(fw.rescue, fw.main, log, tape_data))
        e.still = still
        prepare(e)
        return e.go(ms, boot=True)
    yield start


def tool(name, *a): return subprocess.run([build.compiler().replace("gcc", name), *map(str, a)], capture_output=True, text=True, check=True).stdout
def symbols():
    return {m[2]: int(m[1], 16) for m in re.finditer(r"^([0-9a-f]{8}) .* (\S+)$", tool("objdump", "-t", build.OUT / "main.elf"), re.M)}
def quiet(e): return e.resets == 0 and not e.i2c_cuts and not [t for t in e.trace if t["kind"] in ("fault", "heap", "reset")]


# ---- the files
def test_files_and_budgets(fw):
    img, first = romboot.body(fw.main), romboot.body(fw.first)
    assert first[mkimg.RESCUE:] == img and first[0x400:mkimg.RESCUE] == romboot.body(fw.rescue)[0x400:mkimg.RESCUE]
    assert len(img) <= 100 * 1024
    size = {f[0]: int(f[1]) for f in map(str.split, tool("size", "-A", build.OUT / "main.elf").splitlines()) if len(f) == 3 and f[1].isdigit()}
    assert size[".data"] + size[".bss"] <= 8192
    assert not [w for w in struct.unpack_from(f"<{len(img) // 4}I", img) if 0x826000 <= w < MAIN]       # nothing of the rescue's


def test_the_only_watchdog_kick_is_start_feeds(fw):
    at, asm = symbols(), tool("objdump", "-d", build.OUT / "main.elf")
    calls = lambda to: [int(a, 16) for a in re.findall(rf"^ +(\w+):.*\bbl\s+{to:x}\b", asm, re.M)]
    kicks = calls(0x129EE)
    assert len(kicks) == 1 and 0 < kicks[0] - (at["start_feed"] & ~1) < 0x80
    assert len(calls(at["start_feed"] & ~1)) == 1


# ---- advertising
def adv(e):
    """(interval in ms, data) as the controller has them."""
    last = lambda op: next(p for _, o, p in reversed(e.hci_sent) if o == op)
    return struct.unpack_from("<H", last(0x2006))[0] * 5 / 8, last(0x2008)[1:1 + last(0x2008)[0]]


def test_advertises_as_the_protocol_says(start):
    e = start()
    assert e.advertised == "Circa"
    assert adv(e) == (1000, bytes.fromhex("020106 1107 46486E5D23D35E8B2C4C982F01000FE1 0609") + b"Circa")
    assert adv(e.go(MINUTE + 3000))[0] == 5000                    # not only when no phone came for 2 h
    assert e.ask("CONFIG_SET", key=3, value=3000)["value"] == 3000
    e.ble_disconnect()
    assert adv(e.go(3000))[0] == 3000
    e.go(2 * HOUR)
    assert adv(e)[0] == 5000 and e.advertised == "Circa" and quiet(e)
    assert e.ask("HELLO")["uptime"] > 7200


# ---- commands
def test_every_vector_gets_an_answer_of_its_kind(start):
    e = start()
    e.go(100)
    state = {"config get", "workout start on the charger", "go to rescue, the mark was not written"}        # need another state
    for v in VECTORS["exchanges"]:
        if v["name"] in state or v["command"] in ("REBOOT", "GO_TO_RESCUE") and v["status"] == "OK": continue
        n = len(e.notified)
        asked = bytes.fromhex(v["request_hex"])
        if v["command"] == "LOG_READ" and v["status"] == "OK": asked = proto.request("LOG_READ", v["tag"], position=0, length=v["request"]["length"])
        if v["command"] == "LOG_ACK" and v["status"] == "OK": asked = proto.request("LOG_ACK", v["tag"], position=0)     # this tape is short
        e.ble_write(asked, SERVICE)
        replies = lambda: [r for r in e.notified[n:] if r[0] & 0x80]
        assert e.until(replies), v["name"]
        got, want = replies()[0], bytes.fromhex(v["reply_hex"])
        assert (len(got), got[:3]) == (len(want), want[:3]), v["name"]
        proto.decode(got)
        e.go(200)
    assert e.ask("CONFIG_GET", key=1)["value"] == 340 and quiet(e)


def test_hello_status_time_counters(start):
    e = start(5000)
    h = e.ask("HELLO")
    assert (h["protocol"], h["board"], h["boot"], h["cause"], h["sectors"]) == (1, 1, 1, 3, 0) and h["bits"] == 0b1101    # not healthy, both sensors
    assert abs(h["uptime"] * 1000 - e.now) < 1500
    before = e.now
    t = e.set_time()
    assert before - 200 <= t["uptime"] * 1000 + t["uptime_ms"] <= e.now
    assert e.ask("HELLO")["bits"] == 0b1111
    s = e.ask("STATUS")
    assert (s["state"], s["charger"], s["percent"]) == (DAY, 0, 41) and abs(s["mv"] - 3771) <= 2
    assert s["heap"] >= 16 * 1024 and s["buffers"] >= 1024
    frame = [r for r in e.records if r.type == "TIME"][-1].fields
    assert (frame["uptime"], frame["uptime_ms"], frame["offset_min"]) == (t["uptime"], t["uptime_ms"], 120)
    e.go(MINUTE)
    c = [v for f in (0, 4, 8) for k, v in e.ask("COUNTERS", first=f).items() if k[0] == "c"]
    assert c[2] > 0 and c[3] == c[2] * 0x40 and c[5] > 0 and c[9] >= 1 and c[10:] == [0, 0]
    assert e.ask("COUNTERS", first=3)["status"] == "BAD_ARGUMENT"


def test_config_survives_a_reset_and_the_calibration_stays(start):
    e = start()
    assert e.ask("CONFIG_SET", key=2, value=0)["value"] == 0 and e.ask("CONFIG_SET", key=1, value=1441)["status"] == "BAD_ARGUMENT"
    ops = len(e.ops)
    assert e.ask("CONFIG_SET", key=2, value=0)["value"] == 0 and not [o for o in e.ops[ops:] if main_emu.FTL <= o[1] < 0x84E000]    # equal: not written
    assert e.ask("REBOOT", guard=proto.REBOOT_GUARD)["status"] == "OK"
    e.go(4000)
    assert e.resets == 1 and e.ask("CONFIG_GET", key=2)["value"] == 0 and e.ask("CONFIG_GET", key=1)["value"] == 340
    e.ask("CONFIG_SET", key=2, value=10)
    e.go(MINUTE)
    assert e.ask("STATUS")["worn"] == 1                           # it knows the finger: the calibration is readable


def test_att_errors(start):
    e = start()
    e.link_up()
    e.go(1000)
    at = next(s for s in e.services if s["uuid"].startswith(SERVICE))["start"]
    write = lambda data: e.att_req(struct.pack("<BH", 0x12, at + 2) + data)
    write(b"\x01\x01"); e.go(300)
    assert e.att_errors[-1] == 0xFD and not e.notified           # notifications off
    assert e.ask("HELLO")
    for bad in (b"\x01", bytes(21)): write(bad); e.go(300); assert e.att_errors[-1] == 0x0D
    credits = symbols()["credits"]
    n, was = len(e.att_errors), bytes(e.uc.mem_read(credits, 2))
    e.uc.mem_write(credits, bytes(2))                            # as if the stack took nothing more: the answer waits
    write(proto.request("STATUS", 9)); e.go(300)
    assert e.att_errors[n:] == []
    write(proto.request("STATUS", 10)); e.go(300)
    assert e.att_errors[n:] == [0xC3]
    e.uc.mem_write(credits, was)
    assert e.until(lambda: proto.decode(e.notified[-1])["tag"] == 9) and e.ask("STATUS")["status"] == "OK"


# ---- the tape over the air
def whole(e, d): return bytes(d.data) == e.tape_bytes[d.start:d.end]


@pytest.mark.parametrize("mtu", [23, 247])
def test_hourly_sync(start, mtu):
    e = start(prepare=lambda e: setattr(e, "mtu", mtu), log=())
    h, d = e.sync()                                              # the first after an install
    assert h["bits"] & 1 and d.complete and whole(e, d) and not e.connected
    p = d.end
    e.go(HOUR - e.now)
    h, d2 = e.sync(p, ack=0)
    assert not h["bits"] & 1 and d2.start == p and d2.complete and whole(e, d2) and h["head"] > p + 1000
    assert max(len(n) for n in e.notified) == min(mtu, 247) - 3
    records = tape.decode(bytes(d.data) + bytes(d2.data))
    assert not records.damage and {r.type for r in records.records} >= {"BOOT", "TIME", "STATUS", "BEATS", "OPTIC", "STILL"}
    e.go(1000)
    h, d3 = e.sync(d2.end, ack=d2.end)
    assert d3.complete and e.ask("LOG_ACK", position=0)["acked"] == d2.end and quiet(e)


def test_a_lost_notification_is_read_again(start):
    e = start(30 * MINUTE, prepare=lambda e: setattr(e, "mtu", 23))
    e.ask("HELLO")
    e.link_rate = 20
    def lose(): e.lose = 1
    e.later(lose, 1000)
    d = e.read(0)
    assert d.lost and 0 < d.next < d.end
    d2 = e.read(d.next)
    assert d2.complete and bytes(d.data + d2.data) == e.tape_bytes[:d2.end] and e.lost[0][5:] in bytes(d2.data)


def test_a_dropped_link_and_a_stopped_read(start):
    e = start(30 * MINUTE, prepare=lambda e: setattr(e, "mtu", 23))
    e.ask("HELLO")
    e.link_rate = 20
    e.later(e.ble_disconnect, 1500)
    d = e.read(0, ms=10_000)
    assert not d.over and 0 < d.next < d.end and not e.connected
    e.link_rate = None
    e.go(2000)
    assert e.advertised == "Circa" and e.ask("HELLO")["boot"] == 1
    d2 = e.read(d.next)
    assert d2.complete and bytes(d.data + d2.data) == e.tape_bytes[:d2.end]
    e.link_rate = 20
    e.ble_write(proto.request("LOG_READ", 7, position=0, length=proto.ALL), SERVICE); e.go(1000)
    assert e.ask("LOG_READ", position=0, length=0)["status"] == "OK"      # length 0 stops it, without a LOG_END
    n = len(e.notified)
    e.go(1500)
    assert e.notified[n:] == [] and quiet(e)
    assert e.ask("LOG_READ", position=1 << 20, length=1)["status"] == "BAD_POSITION"


@pytest.mark.parametrize("nth", [0, 1, 4, -1])
def test_any_notification_of_a_download_may_get_lost(start, nth):
    """The reply, the first data, one in the middle, the LOG_END: reading on from what came gives the same bytes."""
    e = start(30 * MINUTE, prepare=lambda e: setattr(e, "mtu", 23))
    e.ask("HELLO")
    total = 2 + -(-len(e.read(0).data) // 15)
    seen, real = [], e.phone_rx
    def rx(acl):                                                 # MTU 23: a notification is one packet
        if acl[8] == 0x1B:
            if len(seen) == nth % total: e.lose = 1
            seen.append(acl)
        real(acl)
    e.phone_rx = rx
    d = e.read(0, ms=5000)
    assert len(e.lost) == 1 and not d.complete
    del e.phone_rx
    d2 = e.read(d.next)
    assert d2.complete and bytes(d.data + d2.data) == e.tape_bytes[:d2.end] and quiet(e)


def test_the_supervision_timeout_in_a_download(start):
    def prepare(e): e.mtu, e.phone_link = 23, (24, 0, 300)        # the phone hears nothing for 3 s: gone
    e = start(30 * MINUTE, prepare=prepare)
    e.ask("HELLO")
    e.link_rate, e.link_stalls = 20, ((e.now + 1500, e.now + 9000),)
    d = e.read(0, ms=6000)
    assert not d.over and 0 < d.next < d.end and "reason 0x8" in [t["text"] for t in e.trace if t["kind"] == "ble_conn"][-1]
    e.go(5000)
    assert e.advertised == "Circa" and e.ask("HELLO")["boot"] == 1
    d2 = e.read(d.next)
    assert d2.complete and bytes(d.data + d2.data) == e.tape_bytes[:d2.end] and quiet(e)


@pytest.mark.parametrize("length", [27, 251])
def test_a_phone_that_changes_the_link_in_a_download(start, length):
    def prepare(e): e.mtu, e.phone_len = 247, length              # 27: long packets go in pieces
    e = start(30 * MINUTE, prepare=prepare)
    e.ask("HELLO")
    e.link_rate = 2
    e.later(lambda: e.link_change(100, 3, 600), 500)
    e.later(lambda: e.link_change(6, 0, 300), 6000)
    d = e.read(0)
    assert d.complete and whole(e, d) and not e.param_wishes and quiet(e)


def sector(number, frames, boot=5, uptime=1000):
    """A tape sector with that many frames of 250 bytes, one a page."""
    head = struct.pack("<HBBIHI", tape.MAGIC, 1, 0, number, boot, uptime)
    out = bytearray((head + struct.pack("<H", crc_hqx(head, 0xFFFF))).ljust(4096, b"\xff"))
    for i in range(frames):
        body = bytes([0x77, 230]) + struct.pack("<H", i) + bytes(230)
        out[256 * i + (16 if not i else 0):][:0] = b""
        at = 256 * i + (16 if not i else 0)
        out[at:at + len(body) + 1] = body + bytes([tape.crc8(body)])
    return bytes(out)


def full_tape(first=20):
    """14 sectors, the newest with one page left; in their places in flash."""
    all_ = {n % 14: sector(n, 15 if n == first + 13 else 16) for n in range(first, first + 14)}
    return b"".join(all_[i] for i in range(14))


def test_the_tape_wraps(start):
    e = start(tape_data=full_tape())
    h = e.ask("HELLO")
    assert h["boot"] == 6 and h["head"] // 4096 == 33 and h["sectors"] in (12, 13)
    oldest = (h["head"] // 4096 - h["sectors"]) * 4096
    assert e.ask("STATUS") and e.records[-1].boot == 6
    d = e.read(4096)                                             # long gone: the ring says from where it has data
    assert d.start == oldest and d.complete
    assert bytes(d.data) == b"".join(e.tape_bytes[p % (14 * 4096)] .to_bytes(1, "little") for p in range(d.start, d.end))
    # the writer catches up with a slow reader: LOG_END says where it had to stop
    e.ble_disconnect()
    e.go(1000)
    e.mtu = 23
    zone = 0
    def fill():                                                  # another time zone each time: the same clock again would write nothing
        nonlocal zone
        zone ^= 60
        e.set_time(zone)
    while e.ask("HELLO")["head"] < 35 * 4096 - 100: fill()       # sector 34 was erased ahead; 35 takes the oldest's place
    h = e.ask("HELLO")
    oldest = (h["head"] // 4096 - h["sectors"]) * 4096
    e.link_rate = 10
    n = len(e.notified)
    e.ble_write(proto.request("LOG_READ", 99, position=oldest, length=proto.ALL), SERVICE)
    for i in range(60):
        fill()
        if any(m and m.get("packet") == "LOG_END" for m in map(proto.decode, e.notified[n:])): break
    end = next(m for m in map(proto.decode, e.notified[n:]) if m and m.get("packet") == "LOG_END")
    now = e.ask("HELLO")
    assert end["status"] == "BAD_POSITION" and oldest <= end["position"] < (now["head"] // 4096 - now["sectors"]) * 4096 and quiet(e)


def test_frames_fill_the_pages(start):
    """Beats and epochs are cut where the page ends; before, 11 % of the tape stayed empty."""
    e = start(MINUTE)
    e.go(80 * MINUTE)                                             # asleep: a long window every 5 minutes
    e.still, e.walk_hz = False, 2
    e.go(20 * MINUTE)
    e.still = True
    e.go(6 * MINUTE)
    ends = [end for end in range(256, e.records[-1].pos, 256) if end % 4096]
    data = e.tape_bytes
    last = {r.pos // 256: r.pos + 5 + data[r.pos + 1] for r in e.records}
    empty = sum(end - last[end // 256 - 1] for end in ends)
    print(f"{empty} of {256 * len(ends)} bytes empty")
    assert len(ends) >= 12 and empty < 0.05 * 256 * len(ends)
    beats = [r for r in e.records if r.type == "BEATS"]
    begins = [r.uptime + r.fields["start"] / 256 for r in beats]
    stops = [t + sum(v for v, _ in r.fields["beats"]) / 256 for t, r in zip(begins, beats)]
    holes = [b - a for a, b in zip(stops, begins[1:])]
    assert all(h < 0.02 or h > 5 for h in holes) and sum(h < 0.02 for h in holes) >= 15         # a window's frames follow each other without a hole
    assert all(len(r.fields["beats"]) >= 10 for r, h in zip(beats, holes) if h < 0.02)     # only what is left at a window's end may be short
    walked = [r for r in e.records if r.type == "MOTION" and [x for x in r.fields["epochs"] if x["len"] == 2]]
    assert 5 in [len(r.fields["epochs"]) for r in walked] and sum(len(r.fields["epochs"]) for r in walked) >= 14 and quiet(e)


def test_status_every_half_hour(start):
    e = start(95 * MINUTE)
    assert [round(t / 60) for t, _, why in e.states() if why == 0] == pytest.approx([50, 80], abs=2) and quiet(e)     # SLEEP's own came at 20


def test_epochs_waiting_are_written_when_the_accelerometer_dies(start):
    """A frame's epochs follow each other: none may wait for those after the gap."""
    e = start(MINUTE, still=False)
    e.walk_hz = 2
    e.go(3 * MINUTE)
    e.absent.add(ACCEL)
    e.go(MINUTE)
    (r,) = [r for r in e.records if r.type == "MOTION"]
    assert len(r.fields["epochs"]) == 3 and abs(r.uptime - 182) <= 3 and quiet(e)             # the fourth was not complete


# ---- restarts, the rescue
def test_reboot_keeps_the_tape_and_counts_up(start):
    e = start(10 * MINUTE)
    h, d = e.sync()
    assert e.ask("REBOOT", guard=proto.REBOOT_GUARD)["status"] == "OK"
    e.go(4000)
    assert e.resets == 1 and e.advertised == "Circa"
    h2, d2 = e.sync(d.end)
    assert (h2["boot"], h2["cause"], h2["bits"] & 3) == (h["boot"] + 1, 3, 1) and d2.start == d.end and d2.complete
    r = tape.decode(bytes(d.data) + bytes(d2.data))
    assert not r.damage and 16 in [x.fields["reason"] for x in r.records if x.type == "STATUS" and x.boot == h["boot"]]
    assert sum(x.fields["units"] * 30 for x in r.records if x.type == "STILL") >= 8 * 60      # what was pending came along


def test_go_to_rescue_and_back(fw, start):
    e = start(5000)
    assert e.ask("GO_TO_RESCUE", guard=1)["status"] == "BAD_ARGUMENT" and e.go(3000).resets == 0
    assert e.ask("GO_TO_RESCUE", guard=proto.RESCUE_GUARD)["status"] == "OK"
    e.go(4000)
    assert e.resets == 1 and e.advertised == "Circa rescue"
    e.go(70_000)
    assert e.advertised == "Circa rescue"                        # it stays
    head = max(r.pos for r in e.records)
    assert e.update(fw.main) is None
    e.go(3000)
    h = e.ask("HELLO")
    assert e.advertised == "Circa" and h["boot"] == 2 and h["head"] > head and h["bits"] & 1


def test_an_unconfirmed_build_falls_back_after_15_minutes(start):
    e = start(14 * MINUTE, log=())
    assert e.resets == 0
    e.go(2 * MINUTE)
    assert e.resets == 1 and e.advertised == "Circa rescue"
    assert e.records[-1].fields["reason"] == 16 and e.records[-1].uptime == pytest.approx(900, abs=5)       # what was pending came along
    assert sum(r.fields["units"] * 30 for r in e.records if r.type == "STILL") >= 13 * 60
    e.go(75_000)
    assert e.resets == 2 and e.advertised == "Circa"              # nobody came: main again
    assert e.ask("HELLO") and e.ask("CONFIRM_HEALTHY")["status"] == "OK"
    assert struct.unpack_from("<I", e.flash, LOG - 0x800000 + 4 * 2)[0] & 0xFFFF == 0
    e.ble_disconnect()
    assert e.go(40 * MINUTE).resets == 2


def test_connecting_without_hello_does_not_count(start):
    e = start(10 * MINUTE, log=())
    assert e.ask("STATUS")
    e.go(6 * MINUTE)
    assert e.resets == 1 and e.advertised == "Circa rescue"


def test_a_hung_app_task_is_reset_by_the_watchdog(start):
    e, at = start(5000), symbols()["link_run"] & ~1
    was = bytes(e.uc.mem_read(at, 2))
    e.uc.mem_write(at, b"\xfe\xe7")
    e.uc.ctl_remove_cache(at, at + 2)
    t, reset = e.now, e.reset
    def mended(*a, **k):                                           # else the selector would find main damaged and stay in rescue
        e.uc.mem_write(at, was); e.uc.ctl_remove_cache(at, at + 2)
        return reset(*a, **k)
    e.reset = mended
    assert e.until(lambda: e.resets, 10_000, 100) and 3500 <= e.now - t <= 7000
    e.go(4000)
    assert e.advertised == "Circa" and e.ask("HELLO")["cause"] == 2


# ---- streams and workouts
def test_stream(start):
    e = start(5000)
    e.still, e.walk_hz = False, 2
    assert e.ask("STREAM", mask=0, seconds=5)["status"] == "BAD_ARGUMENT" and e.ask("STREAM", mask=3, seconds=601)["status"] == "BAD_ARGUMENT"
    n = len(e.notified)
    e.arrived.clear()
    assert e.ask("STREAM", mask=3, seconds=20)["status"] == "OK"
    e.go(23_000)
    when = {k: [t for t, op in e.arrived if op == k] for k in (3, 4)}
    got = [m for m in map(proto.decode, e.notified[n:]) if m and "packet" in m]
    assert got[-1] == {"packet": "STREAM_END", "reason": 1}
    for kind, low, high in (("LIGHT", 480, 520), ("MOTION", 480, 520)):
        p = [m for m in got if m["packet"] == kind]
        assert p[0]["count"] == 0 and all(proto.missing(a, b) == 0 for a, b in zip(p, p[1:]))
        assert low <= sum(len(m["items"]) for m in p) <= high
        assert all(b - a <= 500 for t in when.values() for a, b in zip(t, t[1:])) and abs(p[-1]["time"] - p[0]["time"] - 40 * p[-1]["count"]) <= 200
    light = [v / ringemu.LIGHT_DC - 1 for m in got if m["packet"] == "LIGHT" for v in m["items"]]      # LED 40: the model's level at rest and its pulse,
    swing = abs(e.perfusion)                                                                         # a wave of -1.1 to 0.9
    assert max(map(abs, light)) < 1.15 * swing and max(light) - min(light) > 1.8 * swing
    assert e.param_wishes == [(80, 100, 3, 600)]
    n = len(e.notified)
    e.go(5000)
    assert e.notified[n:] == []
    e.ask("STREAM", mask=1, seconds=600)
    assert e.ask("STREAM", mask=0, seconds=0)["status"] == "OK"
    n = len(e.notified)
    e.go(3000)
    assert e.notified[n:] == []
    e.ask("STREAM", mask=2, seconds=600)
    e.charging = True; e.raise_pin(CHARGER_PIN); n = len(e.notified)
    e.go(3000)
    assert proto.decode(e.notified[-1]) == {"packet": "STREAM_END", "reason": 2}
    assert e.ask("STREAM", mask=1, seconds=5)["status"] == "NOT_NOW" and quiet(e)


@pytest.mark.parametrize("answer", [None, False, (24, 0, 500), (39, 4, 500)])
def test_other_link_parameters_are_asked_for_once(start, answer):
    """The phone agrees, refuses, or takes its own: nothing of the streams is lost, and it is not asked again."""
    e = start(5000, still=False)
    e.walk_hz, e.phone_params = 2, answer
    e.ask("STREAM", mask=3, seconds=20)
    n = len(e.notified)
    e.go(23_000)
    got = [m for m in map(proto.decode, e.notified[n:]) if m and "packet" in m]
    for kind in ("LIGHT", "MOTION"):
        p = [m for m in got if m["packet"] == kind]
        assert sum(len(m["items"]) for m in p) >= 480 and all(proto.missing(a, b) == 0 for a, b in zip(p, p[1:]))
    assert e.param_wishes == [(80, 100, 3, 600)] and got[-1]["packet"] == "STREAM_END" and quiet(e)
    assert e.read(0).complete


def test_idle_links_are_closed(start):
    e = start()
    e.link_up()
    e.go(18_000); assert e.connected
    e.go(4000); assert not e.connected
    e.ask("HELLO"); e.go(8000); assert e.connected
    e.go(4000); assert not e.connected
    assert e.advertised == "Circa" and e.ask("STATUS")


def test_workout(start):
    e = start(5000, still=False)
    e.walk_hz = 2
    e.set_time()
    assert e.ask("WORKOUT", on=1, type=4)["status"] == "BAD_ARGUMENT"
    assert e.ask("WORKOUT", on=1, type=1)["status"] == "OK" and e.ask("STATUS")["state"] == WORKOUT
    e.ask("WORKOUT", on=1, type=1)                               # again: nothing
    e.ble_disconnect()
    e.go(10 * MINUTE)
    assert e.ask("WORKOUT", on=1, type=3)["status"] == "OK"       # another type ends the first
    e.ble_disconnect()
    e.go(5 * MINUTE)
    e.still = True
    e.go(17 * MINUTE)
    events = [(r.fields["code"], r.fields["value"]) for r in e.records if r.type == "EVENT" and r.fields["code"] in (2, 3)]
    assert events == [(2, 1), (3, 1), (2, 3), (3, 3)]
    assert e.states()[-1][1] != WORKOUT and WORKOUT in [s for _, s, _ in e.states()] and 11 in [r for *_, r in e.states()]
    beats = [r for r in e.records if r.type == "BEATS"]
    lit = sum(v for r in beats if r.uptime < 900 for v, _ in r.fields["beats"]) / 256
    assert lit > 0.9 * 15 * 60 * 0.9
    lengths = {x["len"] for r in e.records if r.type == "MOTION" and 120 < r.uptime < 600 for x in r.fields["epochs"]}
    assert lengths == {0} and quiet(e)
    assert e.ask("WORKOUT", on=0, type=0)["status"] == "OK"


# ---- the states
def test_charger(start):
    e = start(MINUTE)
    e.charging = True; e.raise_pin(CHARGER_PIN)
    e.go(3000)
    s = e.ask("STATUS")
    assert (s["state"], s["charger"]) == (CHARGER, 3) and e.ask("WORKOUT", on=1, type=0)["status"] == "NOT_NOW"
    e.ble_disconnect()
    e.charged = True; e.go(5000)
    assert e.ask("STATUS")["charger"] == 5
    e.ble_disconnect()
    lit = e.ask("COUNTERS", first=0)["c2"]
    e.go(HOUR)
    assert e.ask("COUNTERS", first=0)["c2"] == lit               # no light there
    e.ble_disconnect()
    e.go(1000); e.charging = e.charged = False; e.raise_pin(CHARGER_PIN)
    e.go(4000); assert e.ask("STATUS")["state"] == CHARGER
    e.go(6000); assert e.ask("STATUS")["state"] == DAY
    e.ble_disconnect(); e.go(1000)
    assert adv(e)[0] == 1000 and quiet(e)
    assert [(s, r) for _, s, r in e.states() if r in (2, 3, 15)] == [(CHARGER, 2), (CHARGER, 15), (DAY, 3)]
    regs = e.bus["I2C0"]["devs"][MP2662]
    assert (regs[2], regs[5], regs[1]) == (0x01, 0x1A, 0xA4)


def test_off_and_on_the_finger(start):
    e = start(2 * MINUTE)
    assert e.ask("STATUS")["worn"] == 1
    e.ble_disconnect()
    e.on_finger = False
    e.turn(90, 5000)
    e.go(12 * MINUTE)
    s = e.ask("STATUS")
    assert (s["state"], s["worn"]) == (OFF, 0)
    e.ble_disconnect()
    reads = e.ask("COUNTERS", first=4)["c1"]
    e.ble_disconnect()
    e.go(HOUR)
    assert e.ask("COUNTERS", first=4)["c1"] == reads              # nothing moves: no light, not even a check
    e.ble_disconnect()
    e.still = False                                               # in a pocket: a check a minute, then one every 10
    e.go(HOUR)
    checks = (e.ask("COUNTERS", first=4)["c1"] - reads) / 3
    assert 13 <= checks <= 16
    e.ble_disconnect()
    e.on_finger = True
    e.go(11 * MINUTE)
    assert e.ask("STATUS")["worn"] == 1 and [r for *_, r in e.states()][-1:] and 5 in [r for *_, r in e.states()] and 4 in [r for *_, r in e.states()]
    assert [r.fields["code"] for r in e.records if r.type == "EVENT"] == [5, 4, 5] and quiet(e)


@pytest.mark.parametrize("hz", [1.6, 2.0])
def test_walking_is_counted(start, hz):
    e = start(MINUTE)
    e.set_time(); e.ble_disconnect()
    e.walk_hz, e.still = hz, False
    e.go(15 * MINUTE)
    e.still = True
    e.go(3 * MINUTE)
    steps = sum(v for _, v in metrics(e.records)["biometric_steps"])
    assert steps == pytest.approx(15 * 60 * hz, rel=0.03)
    assert {x["len"] for r in e.records if r.type == "MOTION" for x in r.fields["epochs"]} == {2} and quiet(e)


def test_lying_still_becomes_sleep(start):
    e = start(MINUTE)
    e.go(24 * MINUTE)
    assert e.ask("STATUS")["state"] == SLEEP
    e.ble_disconnect()
    t = e.now // 1000
    e.go(2 * HOUR)
    lit = sum(r.fields["valid"] > 0 for r in e.records if r.type == "OPTIC" and r.uptime > t)
    seconds = sum(v for r in e.records if r.type == "BEATS" and r.uptime > t for v, _ in r.fields["beats"]) / 256
    assert 22 <= lit <= 25 and 75 / 300 <= seconds / 7200 <= 0.75      # a window every 5 minutes, 75 s to the allowance's share
    e.still, e.walk_hz = False, 2
    e.go(6 * MINUTE)
    assert e.ask("STATUS")["state"] == DAY and [r for *_, r in e.states()][-1] == 7 and quiet(e)


def test_allowance(start):
    e = start()
    e.ask("CONFIG_SET", key=1, value=0); e.ble_disconnect()
    c = e.ask("COUNTERS", first=0)["c2"]; e.ble_disconnect()
    e.go(HOUR)
    assert e.ask("COUNTERS", first=0)["c2"] <= c + 1 and e.ask("STATUS")["worn"] in (1, 2)
    e.ask("CONFIG_SET", key=1, value=60); e.ble_disconnect()      # an hour a day: the night gets its shortest windows, and pauses
    e.go(4 * HOUR)
    assert e.ask("COUNTERS", first=0)["c2"] - c <= 60 * 60 / 6 + 120


def test_deep_sleep(start):
    """The ROM's power manager runs in the emulator; the ring's own counters agree with the emulator's clock."""
    e = start(MINUTE)
    c = e.ask("COUNTERS", first=0); e.ble_disconnect()
    a = e.time_account()
    e.go(HOUR)
    b, d = e.time_account(), e.ask("COUNTERS", first=0)
    asleep, awake = ((b["dlps"] - a["dlps"]) / 1000, sum(b[k] - a[k] for k in ("active", "idle")) / 1000)
    assert asleep > 0.99 * HOUR and d["c1"] - c["c1"] == pytest.approx(awake, abs=0.1 * awake + 500)
    assert d["c0"] > c["c0"] and b["on"].get("ADC", 0) < 1e6 and quiet(e)
    e.ble_disconnect()
    a = e.time_account()
    e.still, e.walk_hz = False, 2                                 # the accelerometer's pin wakes it
    e.go(10 * MINUTE)
    b = e.time_account()
    assert b["wakes"]["pad"] - a["wakes"].get("pad", 0) > 400 and (b["dlps"] - a["dlps"]) / 1000 > 0.98 * 10 * MINUTE


def test_low_battery(start):
    e = start(MINUTE)
    e.battery_mv = 3400
    e.go(13 * MINUTE)
    s = e.ask("STATUS")
    assert s["state"] == LOW and s["mv"] == pytest.approx(3400, abs=3) and e.ask("STREAM", mask=1, seconds=9)["status"] == "NOT_NOW"
    assert e.ask("WORKOUT", on=1, type=0)["status"] == "NOT_NOW"
    e.ble_disconnect()
    t = e.now // 1000
    e.go(2 * HOUR)
    assert sum(r.type == "OPTIC" for r in e.records if r.uptime > t + 1800) <= 7
    e.battery_mv = 3900
    e.go(12 * MINUTE); assert e.ask("STATUS")["state"] == LOW      # until the charger
    e.ble_disconnect()
    e.charging = True; e.raise_pin(CHARGER_PIN); e.go(3000)
    assert e.ask("STATUS")["state"] == CHARGER and quiet(e)


def test_economy(start):
    """Nobody acknowledges: over 47,872 bytes unsent the ring records less, and full detail comes back after the acknowledgement."""
    e = start(tape_data=full_tape())
    assert 13 not in [r for *_, r in e.states()] and e.records[-1].fields["unsent_kb"] == 0     # after a reset it is not known what was sent
    h = e.ask("HELLO")
    oldest = (h["head"] // 4096 - h["sectors"]) * 4096
    assert e.ask("LOG_ACK", position=0)["acked"] == oldest        # now it is: nothing
    e.ble_disconnect(); e.go(2500)
    assert 13 in [r for *_, r in e.states()]
    e.go(30 * MINUTE)
    new = [r for r in e.records if r.boot == 6]
    assert not [r for r in new if r.type == "BEATS"] and [r for r in new if r.type == "OPTIC"]
    e.sync(0)
    e.ask("LOG_ACK", position=e.ask("HELLO")["head"]); e.go(2500)
    assert [r for *_, r in e.states()][-1] == 14


def test_economy_waits_for_a_whole_day(start):
    """Full detail up to 47,872 bytes unsent; a day is 47,927 with 24 syncs' TIME frames in it (MAIN.md 7)."""
    e = start(tape_data=full_tape())
    acked = e.ask("HELLO")["head"] - 47_500
    assert e.ask("LOG_ACK", position=acked)["acked"] == acked
    e.ble_disconnect(); e.go(2500)
    assert 13 not in [r for *_, r in e.states()]
    assert e.until(lambda: 13 in [r for *_, r in e.states()], HOUR, MINUTE)
    (r,) = [r for r in e.records if r.type == "STATUS" and r.fields["reason"] == 13]
    assert 47_872 < r.pos - acked < 47_872 + 512 and [r for r in e.records if r.boot == 6 and r.type == "BEATS"] and quiet(e)


@pytest.mark.parametrize("dead", [(ACCEL,), (OPTIC,), (MP2662,), (ACCEL, OPTIC, MP2662)])
def test_a_chip_that_does_not_answer(start, dead):
    e = start(3000, prepare=lambda e: e.absent.update(dead))
    h = e.ask("HELLO")
    assert h["bits"] >> 2 == (OPTIC not in dead) + 2 * (ACCEL not in dead) and e.advertised is not None
    assert (e.ask("STATUS")["charger"] == 8) == (MP2662 in dead)
    e.ble_disconnect()
    e.go(30 * MINUTE)
    kinds = {r.type for r in e.records}
    assert ("BEATS" in kinds) == (OPTIC not in dead) and ("STILL" in kinds) == (ACCEL not in dead) and quiet(e)


def test_a_chip_that_dies_and_comes_back(start):
    e = start(MINUTE)
    e.absent |= {ACCEL, OPTIC}
    e.still, e.walk_hz = False, 2
    e.go(10 * MINUTE)
    asleep = e.time_account()["dlps"]
    e.go(10 * MINUTE)                                             # its line stays high, and must not keep the chip awake
    assert e.time_account()["dlps"] - asleep > 0.99 * 10 * MINUTE * 1000
    assert e.ask("HELLO")["bits"] >> 2 == 0
    e.ble_disconnect()
    e.absent.clear()
    e.go(HOUR)                                                    # looked for again once an hour
    assert e.ask("HELLO")["bits"] >> 2 == 3 and quiet(e)
    e.ble_disconnect()


# ---- faults that pass (the second reader's findings, NW13b)
def test_one_refused_transfer_does_not_turn_walking_into_sleep(start):
    e = start(MINUTE)
    e.set_time(); e.ble_disconnect(); e.go(1000)
    e.i2c_nack(ACCEL, reg=0x2E)                                       # in the middle of the change from watching to streaming
    e.walk_hz, e.still = 2, False
    e.go(10 * MINUTE)
    assert not e.i2c_faults
    e.still = True
    e.go(2 * MINUTE)
    assert sum(v for _, v in metrics(e.records)["biometric_steps"]) == pytest.approx(1200, rel=0.03) and quiet(e)


@pytest.mark.parametrize("walking", [False, True])
def test_an_accelerometer_that_reset_itself_is_set_up_again(start, walking):
    e = start(MINUTE)
    e.set_time(); e.ble_disconnect()
    e.walk_hz, e.still = 2, not walking
    e.go(MINUTE)
    e.lis.reset(); e.lis.arm()                                    # powered down, no sample, no interrupt
    e.go(30_000)
    e.still = False
    e.go(10 * MINUTE)                                             # up to five epochs still wait for their frame
    steps = [x["regular"] for r in e.records if r.type == "MOTION" for i, x in enumerate(reversed(r.fields["epochs"])) if r.uptime - 60 * i > 185]
    assert len(steps) >= 4 and min(steps) >= 115
    assert e.ask("HELLO")["bits"] & 8 and quiet(e)


def test_an_accelerometer_that_reset_itself_off_the_finger_still_tells_when_the_ring_is_put_on(start):
    e = start(2 * MINUTE)
    e.on_finger = False
    e.turn(90, 5000)
    e.go(14 * MINUTE)
    assert e.ask("STATUS")["state"] == OFF and e.lis.regs[0x20] == 0x20
    e.ble_disconnect()
    e.lis.reset(); e.lis.arm()
    e.go(MINUTE)
    e.on_finger, e.still = True, False
    e.go(12 * MINUTE)
    assert e.ask("STATUS")["worn"] == 1 and quiet(e)


def test_a_short_glitch_of_the_bus_disables_nothing(start):
    e = start(5000, still=False)
    e.walk_hz = 2
    e.ask("WORKOUT", on=1, type=0); e.ble_disconnect()            # both sensors at work
    e.go(MINUTE)
    for _ in range(3):
        e.absent |= {ACCEL, OPTIC, MP2662}
        e.go(1000)
        e.absent.clear()
        e.go(30_000)
    assert e.ask("HELLO")["bits"] >> 2 == 3 and e.ask("STATUS")["state"] == WORKOUT
    e.ble_disconnect()
    ends = [r.fields["end"] for r in e.records if r.type == "OPTIC" and r.uptime > 10]
    assert ends and set(ends) == {6} and quiet(e)


def test_a_longer_glitch_costs_a_minute_and_the_light_goes_out(start):
    e = start(5000, still=False)
    e.walk_hz = 2
    e.ask("WORKOUT", on=1, type=0); e.ble_disconnect()
    e.go(MINUTE)
    e.absent |= {ACCEL, OPTIC}
    e.go(6000)
    e.absent.clear()
    assert e.ask("HELLO")["bits"] >> 2 == 0 and "vc30" in e.hw    # its light is on: nothing could be said to it
    off = []
    real = e.vc30_work
    e.vc30_work = lambda regs, b: (off.append(e.now) if b == 0 else None, real(regs, b))
    e.go(MINUTE + 5000)
    assert e.ask("HELLO")["bits"] >> 2 == 3 and off and quiet(e)


def test_a_light_that_does_not_hear_stop_is_told_again(start):
    e = start(500)
    assert e.until(lambda: "vc30" in e.hw, 5 * MINUTE)            # a window has begun
    e.go(30_000)
    e.i2c_nack(OPTIC, reg=0x7B)
    assert e.until(lambda: not e.i2c_faults, 2 * MINUTE)
    e.go(5000)
    assert "vc30" not in e.hw and quiet(e)


def test_the_last_byte_to_the_charger_is_not_cut_off(start):
    """The write that turns charging on is followed at once by main's own use of the bus."""
    e = start(MINUTE)
    regs = e.bus["I2C0"]["devs"][MP2662]
    regs[1] = 0x0C
    e.charging = True; e.raise_pin(CHARGER_PIN); e.go(3000)
    assert regs[1] == 0xA4 and e.i2c_cuts == [] and e.ask("STATUS")["charger"] == 3


@pytest.mark.parametrize("why", ["silent", "not charging"])
def test_a_charger_that_was_not_set_up_is_tried_every_minute(start, why):
    def prepare(e):
        e.charging = True
        if why == "silent": e.absent.add(MP2662)
    e = start(3000, prepare=prepare)
    regs = e.bus["I2C0"]["devs"].setdefault(MP2662, dict(enumerate(ringemu.MP2662_REGS)))
    assert why != "silent" or e.ask("STATUS")["charger"] == 8
    e.ble_disconnect()
    e.go(10_000)
    regs[1] |= 8                                                  # charging disabled, as after its own reset
    e.absent.clear()
    e.go(2 * MINUTE + 5000)
    assert (regs[1], regs[2]) == (0xA4, 1) and e.ask("STATUS")["charger"] == 3 and quiet(e)


def test_a_chip_that_holds_sda_is_clocked_free_before_the_chip_sleeps(start):
    """The transfer that waited for the bus used to be left in the controller, for deep sleep to cut off."""
    e = start(5000, still=False)
    e.walk_hz = 2
    e.ask("WORKOUT", on=1, type=0); e.ble_disconnect(); e.go(20_000)     # both sensors at work
    for i in range(8):
        e.sda_low = 9                                             # seven clocks a try: two tries
        e.go(5000 + 170 * i)
        assert not e.sda_low
    cuts = [t["text"] for t in e.trace if t["kind"] == "cut"]
    assert len(cuts) == 16 and all("controller turned off" in c and "nothing on the wire" in c for c in cuts), cuts
    e.go(MINUTE)
    assert e.ask("HELLO")["bits"] >> 2 == 3 and e.ask("STATUS")["state"] == WORKOUT and len(e.i2c_cuts) == 16
    ends = [r.fields["end"] for r in e.records if r.type == "OPTIC" and r.uptime > 10]
    assert ends and set(ends) == {6} and e.resets == 0


# ---- the pulse through the model of the optical chip
def true_rmssd(e, a, b):
    """Of the beats the model made between a and b seconds."""
    d = [(y - x) / 1000 for x, y in zip(e.beats, e.beats[1:]) if a * 1e6 <= x and y <= b * 1e6]
    return (sum((y - x) ** 2 for x, y in zip(d, d[1:])) / (len(d) - 1)) ** 0.5


@pytest.mark.parametrize("bpm, rmssd", [(55, 0), (55, 40), (75, 0), (75, 40), (110, 0), (110, 15)])
def test_pulse_and_rmssd_at_rest(start, monkeypatch, bpm, rmssd):
    monkeypatch.setattr(ringemu, "PULSE_BPM", bpm)
    e = start(1000, prepare=lambda e: setattr(e, "rmssd_ms", rmssd))
    e.set_time(); e.ble_disconnect()
    e.go(22 * MINUTE)
    m = metrics(e.records)
    found, hrv = m["biometric_hr_bpm"], m["biometric_hrv_rmssd"]
    assert len(found) >= 3 and all(abs(v - bpm) < 2 for _, v in found), found
    assert len(hrv) >= 2
    for t, v in hrv:
        end = next(r.uptime for r in e.records if r.type == "OPTIC" and r.uptime > t)
        assert v == pytest.approx(true_rmssd(e, t, end), rel=0.2, abs=4), (t, v)      # MAIN.md section 3: 13 % too much at 55, 4 % at 75; 25 Hz alone makes 3 ms
    assert quiet(e)


@pytest.mark.parametrize("bpm, hz, artefact", [(55, 1.8, 0.2), (75, 2.0, 0.1)])
def test_no_pulse_is_taken_from_a_walking_hand(start, monkeypatch, bpm, hz, artefact):
    """Without a workout.  The light follows the hand 3 to 7 times as much as the pulse, and the steps would pass as clean beats."""
    monkeypatch.setattr(ringemu, "PULSE_BPM", bpm)
    e = start(1000, prepare=lambda e: vars(e).update(walk_hz=hz, artefact=artefact), still=False)
    e.set_time(); e.ble_disconnect()
    e.go(15 * MINUTE)
    assert e.ask("COUNTERS", first=0)["c2"] == 0                  # no light for it either
    e.ble_disconnect()
    e.still = True
    e.go(2 * MINUTE)                                              # it stops: the window that was due
    for i in range(24):                                           # 40 s, 45 s still: some windows begin at rest and end in steps
        e.still = bool(i % 2)
        e.go(45_000 if i % 2 else 40_000)
    m = metrics(e.records)
    assert len(m["biometric_hr_bpm"]) >= 2 and all(abs(v - bpm) < 2 for _, v in m["biometric_hr_bpm"])
    assert all(v < 5 for _, v in m.get("biometric_hrv_rmssd", [])) and all(abs(r.fields["bpm"] - bpm) < 4 for r in e.records if r.type == "OPTIC" and r.fields["valid"])
    assert quiet(e)


@pytest.mark.parametrize("dc, ambient, led", [(26000, 30000, (0x20, 0x3F)), (200_000, 0, (8, 0x10)), (6000, 0, (0x7F, 0x7F))])
def test_the_led_follows_the_level(start, monkeypatch, dc, ambient, led):
    """Much light from outside, a finger that sends the light back into saturation, a dark one."""
    monkeypatch.setattr(ringemu, "LIGHT_DC", dc)
    e = start(1000, prepare=lambda e: setattr(e, "ambient", ambient))
    e.set_time(); e.ble_disconnect()
    e.go(12 * MINUTE)
    o = [r.fields for r in e.records if r.type == "OPTIC"]
    assert len(o) == 2 and all(led[0] <= x["led"] <= led[1] and x["bpm"] == 75 for x in o) and o[1]["valid"] > 90 and o[1]["level"] <= 52000
    assert quiet(e)


@pytest.mark.parametrize("ambient", [0, 60_000])
def test_off_the_finger_there_is_no_pulse_and_the_led_stays(start, ambient):
    def prepare(e): e.on_finger, e.ambient = False, ambient
    e = start(3 * MINUTE, prepare=prepare)
    assert e.ask("STATUS")["state"] == OFF
    e.ble_disconnect()
    e.on_finger, e.ambient, e.still = True, 0, False
    e.go(20_000)
    e.still = True
    e.go(4 * MINUTE)
    o = [r.fields for r in e.records if r.type == "OPTIC"]
    assert o[0]["valid"] == 0 and o[-1]["bpm"] == 75 and {x["led"] for x in o} == {0x40} and quiet(e)


def test_nearly_flat(start):
    e = start(MINUTE)
    e.ask("CONFIG_SET", key=3, value=2000); e.ble_disconnect()
    e.battery_mv = 3400
    e.go(13 * MINUTE)
    assert e.ask("STATUS")["state"] == LOW
    e.ble_disconnect(); e.go(5000)
    assert adv(e)[0] == 2000
    e.battery_mv = 3250
    e.go(12 * MINUTE)
    lit = e.ask("COUNTERS", first=4)["c1"]; e.ble_disconnect(); e.go(5000)
    assert adv(e)[0] == 5000
    e.go(2 * HOUR)
    assert e.ask("COUNTERS", first=4)["c1"] == lit and quiet(e)


def test_a_lost_event_does_not_stop_the_advertising(start):
    """The stack's messages of the first seconds never reach main: it asks the stack itself."""
    def prepare(e):
        def lose(uc, *_):
            if uc.reg_read(ringemu.UC_ARM_REG_R0) == 2 and e.now < 10_000: uc.reg_write(ringemu.UC_ARM_REG_PC, uc.reg_read(ringemu.UC_ARM_REG_LR))
        at = symbols()["link_event"] & ~1
        e.uc.hook_add(ringemu.UC_HOOK_CODE, lose, begin=at, end=at)
    e = start(MINUTE + 5000, prepare=prepare)
    assert e.advertised == "Circa" and adv(e)[0] == 5000 and quiet(e)


def words(e): return [w for w in struct.unpack("<1024I", e.flash[LOG - 0x800000:][:0x1000]) if w != 0xFFFFFFFF]


def test_a_dead_stack_is_reset_after_5_minutes_with_the_tape_saved(start):
    silent = lambda op, p: None                                   # the controller never answers
    e = start(4 * MINUTE + 50_000, prepare=lambda e: setattr(e, "hci_command", silent))
    assert e.advertised is None and e.resets == 0
    e.go(15_000)
    assert e.resets == 1
    old = [r for r in e.records if r.boot == 1]
    assert old[-1].fields["reason"] == 16 and any(r.type == "STILL" for r in old)
    del e.hci_command
    e.go(5 * MINUTE + 10_000)
    assert e.resets == 2 and e.advertised == "Circa" and words(e) == [HEALTHY] + [0xFFFFFF00] * 3
    h = e.ask("HELLO")
    assert h["cause"] == 3 and e.ask("CONFIRM_HEALTHY")["status"] == "OK"
    e.ble_disconnect()
    assert e.go(10 * MINUTE).resets == 2


def test_a_link_that_does_not_end_when_asked_is_a_dead_stack_too(start):
    e = start(3000)
    asked = []
    def ignore(uc, *_):
        asked.append(e.now)
        uc.reg_write(ringemu.UC_ARM_REG_R0, 0)
        uc.reg_write(ringemu.UC_ARM_REG_PC, uc.reg_read(ringemu.UC_ARM_REG_LR))
    at = symbols()["le_disconnect"] & ~1
    e.uc.hook_add(ringemu.UC_HOOK_CODE, ignore, begin=at, end=at)
    e.ask("HELLO")
    e.go(4 * MINUTE)
    assert e.connected and e.resets == 0 and 20 <= len(asked) <= 25
    e.go(MINUTE + 30_000)
    assert e.resets == 1 and not e.connected and e.advertised == "Circa"


def test_a_phone_in_a_loop_does_not_fill_the_tape(start):
    e = start()
    count = lambda *kinds: sum(r.type in kinds for r in e.records)
    for _ in range(20): t = e.set_time()
    assert abs(t["uptime"] * 1000 + t["uptime_ms"] - e.now) < 300 and count("TIME") == 1        # answered as ever
    e.set_time(60); assert count("TIME") == 2                     # another zone, another clock: written
    e.ask("TIME_SET", utc=UTC0 + e.now // 1000 + 100, utc_ms=0, offset_min=60); assert count("TIME") == 3
    e.set_time(60); assert count("TIME") == 4
    e.go(200); e.set_time(60); assert count("TIME") == 4
    for _ in range(8):
        e.go(8000); e.ask("STATUS")
    e.set_time(60); assert count("TIME") == 5
    got = [e.ask("WORKOUT", on=i % 2 ^ 1, type=0)["status"] for i in range(20)]
    assert got[:6] == ["OK"] * 6 and set(got[6::2]) == {"NOT_NOW"} and count("EVENT") <= 7
    for _ in range(8):
        e.go(8000); e.ask("STATUS")
    assert e.ask("WORKOUT", on=1, type=0)["status"] == "OK" and quiet(e)


# ---- a day
def test_a_day(start, monkeypatch):
    """24 h from 8:00: a desk with fidgeting, two walks, 45 minutes without the ring, an hour on the charger, a night of 8 h with a turn
    every 25 minutes; the phone syncs every hour by day.  All of it through the backend.  About 20 minutes."""
    r = random.Random(1)
    rests = [(0, 0, 1000), (400, 0, 917), (0, 500, 866), (-300, 300, 906)]
    desk = [tuple(int(v + (r.gauss(0, 70) if i % 1125 < 450 else 0)) for v in rests[i // 1125]) for i in range(4500)]      # 18 s of every 45, then a new posture
    clock = lambda h: int((h - 8) * HOUR)
    e = start(1000)
    raw, p, ack = b"", 0, None

    def until(h, **how):                                          # so it goes on until h o'clock
        nonlocal raw, p, ack
        for k, v in {"recording": None, "still": True, **how}.items(): setattr(e, k, v)
        while e.now < clock(h):
            hour = (e.now // HOUR + 1) * HOUR
            e.go(min(clock(h), hour) - e.now)
            if e.now >= hour and h <= 23:
                hello, d = e.sync(p, ack)
                assert d.complete and d.start == p
                raw += bytes(d.data)
                p = ack = d.end

    until(10, recording=desk)
    until(10.5, still=False, walk_hz=1.8)
    until(13, recording=desk)
    until(13.75, on_finger=False)
    until(17, recording=desk, on_finger=True)
    e.battery_mv = 4000
    e.charging = True; e.raise_pin(CHARGER_PIN); until(18)
    e.charging = False; e.raise_pin(CHARGER_PIN); until(19, recording=desk)
    until(19.25, still=False, walk_hz=2.0)
    until(23, recording=desk)
    monkeypatch.setattr(ringemu, "PULSE_BPM", 55)
    e.skin_c = 35.0
    for i in range(1, 20):
        until(min(31, 23 + i * 25 / 60))
        e.turn(70 * (i % 2), 5000)
    monkeypatch.setattr(ringemu, "PULSE_BPM", 75)
    e.skin_c = 33.0
    until(32, recording=desk)
    hello, d = e.sync(p, ack)
    raw += bytes(d.data)
    assert d.complete and d.start == p and quiet(e) and hello["boot"] == 1

    out = tape.decode(raw)
    assert not out.damage
    records = tape.date(out.records)
    m, size = metrics(records), {k: 0 for k in tape.NAMES.values()}
    for a, b in zip(records, records[1:]): size[a.type] += min(b.pos - a.pos, 255)
    at = lambda name, a, b: [v for t, v in m[name] if clock(a) <= t * 1000 < clock(b)]
    print(f"\n{len(raw)} bytes, with the page ends:", size, {k: (len(v), min(x for _, x in v), max(x for _, x in v)) for k, v in m.items()})
    print([(round(8 + x.uptime / 3600, 2), x.fields["state"], x.fields["reason"]) for x in records if x.type == "STATUS" and x.fields["reason"]], e.time_account())
    assert len(raw) < 49_152                                      # 12 sectors can always be read: a day has to fit (MAIN.md 7)
    day, night = at("biometric_hr_bpm", 8, 22.9), at("biometric_hr_bpm", 23.2, 30.9)
    # The ring finds a pulse in every window by day; the backend drops those near a step gap of this made-up fidgeting, although its rhythm is weak.
    found = [v for t, v in tape_metrics.pulse(records, []) if clock(8) <= (t - UTC0) * 1000 < clock(22.9)]
    print(f"pulses: {len(found)} by day on the tape, {len(day)} after the backend, {len(night)} at night")
    assert len(found) > 65 and all(abs(v - 75) < 1.5 for v in found)
    assert len(day) > 20 and all(abs(v - 75) < 1.5 for v in day)
    assert len(night) > 80 and all(abs(v - 55) < 1.5 for v in night)
    walked = sum(at("biometric_steps", 10, 11)) + sum(at("biometric_steps", 19, 20))
    assert walked == pytest.approx(1800 * 1.8 + 900 * 2.0, rel=0.05) and sum(at("biometric_steps", 8, 32)) - walked < 500
    assert all(abs(v - 33) < 0.3 for v in at("biometric_skin_temp_raw_c", 9, 13)) and abs(at("biometric_skin_temp_raw_c", 24, 30)[-1] - 35) < 0.3
    assert {41, 91} <= {round(v) for _, v in m["ring_battery_pct"]}
    worn = [(8 + t / 3600, v) for t, v in m["ring_worn"]]
    assert any(v == 0 and 13 <= h < 13.3 for h, v in worn) and any(v == 1 and 13.75 <= h < 14.1 for h, v in worn)
    (t, minutes), = m["biometric_sleep_total_min"]
    assert minutes == pytest.approx(480, abs=60)
    assert {CHARGER, OFF, DAY, SLEEP} == {x.fields["state"] for x in records if x.type == "STATUS"}
