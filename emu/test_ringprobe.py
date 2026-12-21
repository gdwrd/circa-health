"""ringprobe.py's memory-read path against a fake ring: no Bluetooth.

  python -m pytest -q -p no:faulthandler emu/test_ringprobe.py
"""
import asyncio, re
from pathlib import Path
import pytest
import ringprobe

APP = Path(__file__).resolve().parent.parent / "app" / "src"
ADDRESS = "AA:BB:CC:DD:EE:FF"


def mem(addr: int, n: int) -> bytes:
    """The fake ring's memory: every byte depends on its address, so shifted data cannot pass."""
    return bytes((a * 7 + (a >> 8) * 13 + (a >> 16)) & 0xFF for a in range(addr, addr + n))


class Fake(ringprobe.Ring):
    """A Ring whose link is this object.  plan: {request number from 1: "drop" (no reply) | "late" (the reply arrives
    just after the next request was written) | "refuse" (a1 10 ff) | bytes (that reply)}."""
    timeout, pause = 0.05, 0

    def __init__(self, fw="RT09_3.10.22_ca0001", plan=None):
        super().__init__(ADDRESS)
        self.fw, self.plan, self.sent, self.held = fw, plan or {}, [], None

    async def text(self, uuid):
        return self.fw if uuid == ringprobe.FW_REV else "RT09_V3.1"

    async def send(self, data):
        self.sent.append(data)
        addr, n = int.from_bytes(data[2:6], "little"), data[6]
        reply, how = ringprobe.pkt(b"\xa1\x10" + bytes([n]) + mem(addr, n)), self.plan.get(len(self.sent))
        if self.held: self.rx.put_nowait(self.held)
        self.held = reply if how == "late" else None
        if how == "refuse": self.rx.put_nowait(ringprobe.pkt(b"\xa1\x10\xff"))
        elif isinstance(how, bytes): self.rx.put_nowait(how)
        elif how is None: self.rx.put_nowait(reply)

    def asked(self):
        return [(int.from_bytes(d[2:6], "little"), d[6]) for d in self.sent]


def read(ring, addr, n, done=0):
    got, retries = bytearray(), []
    try: asyncio.run(ringprobe.read(ring, addr, n, got.extend, done, retries))
    except Exception as e: return bytes(got), retries, e
    return bytes(got), retries, None


def test_late_replies_do_not_shift_the_data():
    # Replies 1 and 2 each arrive only after the next request went out.  Asking 12 again (the old read) took reply 1
    # for the retry and reply 2, the same 12 bytes, for the next chunk: every later chunk one request behind.
    ring = Fake(plan={1: "late", 2: "late"})
    got, retries, err = read(ring, 0x826000, 50)
    assert err is None and got == mem(0x826000, 50) and retries == [0x826000] * 2
    assert ring.asked() == [(0x826000, 12), (0x826000, 11), (0x826000, 10), (0x82600A, 12), (0x826016, 12), (0x826022, 12), (0x82602E, 4)]


def test_missing_reply_is_asked_again_one_byte_shorter():
    ring = Fake(plan={2: "drop"})
    got, retries, err = read(ring, 0x200000, 30)
    assert err is None and got == mem(0x200000, 30) and retries == [0x20000C]
    assert ring.asked() == [(0x200000, 12), (0x20000C, 12), (0x20000C, 11), (0x200017, 7)]


def test_five_missing_replies_end_with_an_error_and_keep_what_was_read():
    ring = Fake(plan={k: "drop" for k in range(2, 7)})
    got, retries, err = read(ring, 0x200000, 30)
    assert isinstance(err, IOError) and "0x20000c" in str(err) and got == mem(0x200000, 12) and retries == [0x20000C] * 5
    assert ring.asked()[1:] == [(0x20000C, n) for n in (12, 11, 10, 9, 8)]
    ring = Fake(plan={k: "drop" for k in range(1, 9)})          # a short tail: 3, 2, 1 and no request for 0 bytes
    assert isinstance(read(ring, 0x200000, 3)[2], IOError) and ring.asked() == [(0x200000, n) for n in (3, 2, 1)]


def test_refusal_ends_without_retries():
    ring = Fake(plan={2: "refuse"})
    got, retries, err = read(ring, 0x87FFF4, 24)
    assert isinstance(err, ValueError) and got == mem(0x87FFF4, 12) and retries == [] and len(ring.sent) == 2


def test_bad_checksum_and_other_packets_are_skipped():
    bad = bytearray(ringprobe.pkt(b"\xa1\x10\x0c" + bytes(12)))
    bad[15] ^= 1
    ring = Fake(plan={1: bytes(bad)})
    got, retries, err = read(ring, 0x1000, 12)
    assert err is None and got == mem(0x1000, 11) + mem(0x100B, 1) and ring.asked() == [(0x1000, 12), (0x1000, 11), (0x100B, 1)]


@pytest.mark.parametrize("fw", ["RT09_3.10.22_260420", "RT09_3.10.21_ca0001", "RY02_3.00.33_250117", "RT09_3.10.22_ca0001x", None])
def test_gate_sends_nothing_to_other_firmware(fw, tmp_path):
    ring = Fake(fw=fw)
    with pytest.raises(SystemExit) as e: asyncio.run(ringprobe.read(ring, 0x826000, 12, bytearray().extend))
    assert e.value.code not in (0, None) and (fw or "nothing") in str(e.value.code) and ring.sent == []
    with pytest.raises(SystemExit): asyncio.run(ringprobe.dumpall(ring, str(tmp_path / "d")))
    assert ring.sent == [] and not (tmp_path / "d").exists()


@pytest.mark.parametrize("fw", ["RT09_3.10.22_ca0001", "RY02_3.00.33_ca0008"])
def test_gate_lets_our_builds_through(fw):
    ring = Fake(fw=fw)
    assert read(ring, 0x826000, 12)[0] == mem(0x826000, 12) and len(ring.sent) == 1


def test_dump_ranges_are_the_apps():
    kt = (APP / "main/java/com/nsheremet/circa/RingLab.kt").read_text(encoding="utf-8")
    body = kt[kt.index("val DUMP_RANGES = listOf("):]
    body = body[:body.index("\n)")]
    app = tuple((int(a, 16), int(n, 16)) for a, n in re.findall(r"0x([0-9A-Fa-f]+)L to 0x([0-9A-Fa-f]+)", body))
    assert len(app) == 9 and ringprobe.DUMP_RANGES == app
    gate = re.search(r'val DUMP_FIRMWARE = Regex\("\^(.+)\$"\)', kt).group(1).replace("\\\\", "\\")
    assert ringprobe.OURS.pattern == gate


def test_dumpall_resumes_each_file_and_writes_the_facts(tmp_path, monkeypatch):
    monkeypatch.setattr(ringprobe, "DUMP_RANGES", ((0x1000, 30), (0x800000, 20), (0x200000, 25)))
    (tmp_path / "00001000.bin").write_bytes(mem(0x1000, 30))        # complete: skipped
    (tmp_path / "00800000.bin").write_bytes(mem(0x800000, 7))       # partial: goes on at 0x800007
    ring = Fake(plan={3: "drop"})
    asyncio.run(ringprobe.dumpall(ring, str(tmp_path)))
    assert ring.asked() == [(0x800007, 12), (0x800013, 1), (0x200000, 12), (0x200000, 11), (0x20000B, 12), (0x200017, 2)]
    assert {p.name: p.read_bytes() for p in tmp_path.glob("*.bin")} == {
        "00001000.bin": mem(0x1000, 30), "00800000.bin": mem(0x800000, 20), "00200000.bin": mem(0x200000, 25)}
    info = (tmp_path / "info.txt").read_text()
    assert "firmware RT09_3.10.22_ca0001\nhardware RT09_V3.1\nstarted " in info and ADDRESS not in info
    assert "range 0x00001000  asked 30  read 30  retries none" in info
    assert "range 0x00200000  asked 25  read 25  retries 0x00200000" in info and ": complete" in info
    # stopped by five missing replies: what was read stays, info.txt says how it ended, the next run goes on from there
    (tmp_path / "00200000.bin").write_bytes(mem(0x200000, 5))
    ring = Fake(plan={k: "drop" for k in range(2, 7)})
    with pytest.raises(IOError): asyncio.run(ringprobe.dumpall(ring, str(tmp_path)))
    assert (tmp_path / "00200000.bin").read_bytes() == mem(0x200000, 17) and ring.asked()[0] == (0x200005, 12)
    assert "range 0x00200000  asked 25  read 17  retries" in (tmp_path / "info.txt").read_text().split("\n\n")[1]
    assert "OSError no answer for 0x200011 after 5 tries" in (tmp_path / "info.txt").read_text()
    (tmp_path / "00001000.bin").write_bytes(bytes(31))              # longer than its range: someone else's file
    ring = Fake()
    with pytest.raises(IOError): asyncio.run(ringprobe.dumpall(ring, str(tmp_path)))
    assert ring.sent == []


def test_request_and_reply_bytes_match_the_emulator_pairs():
    # The three request / reply pairs recorded from the emulated firmware in the app's RingLabTest.kt.
    kt = (APP / "test/java/com/nsheremet/circa/RingLabTest.kt").read_text(encoding="utf-8")
    pair = {name: (bytes.fromhex(a), bytes.fromhex(b)) for name, a, b in re.findall(r'private val (peek\w+) = "([^"]+)" to "([^"]+)"', kt)}
    assert sorted(pair) == ["peekFlash", "peekRam", "peekRefused"]
    for name, addr, n, want in (("peekFlash", 0x826000, 12, bytes.fromhex("0c008109932700004c160200")),
                                ("peekRam", 0x200040, 5, bytes.fromhex("2105830000")), ("peekRefused", 0x880000, 1, None)):
        assert ringprobe.peek_request(addr, n) == pair[name][0]
        ring = Fake(plan={1: pair[name][1]})
        got, _, err = read(ring, addr, n)
        assert ring.sent == [pair[name][0]] and (got == want and err is None if want else got == b"" and isinstance(err, ValueError))
