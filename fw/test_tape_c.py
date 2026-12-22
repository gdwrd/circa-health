"""Runs the ring's tape code (tape.c) on this machine, over a flash that behaves like flash, and decodes what it wrote with the
backend's decoder: python -m pytest -q fw/test_tape_c.py.  Needs clang or gcc; skipped without one."""
import ctypes as C
import json
import random
import shutil
import subprocess
import sys
from pathlib import Path

import pytest

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "backend"))
from app.tape import NAMES, Damage, decode, date  # noqa: E402

VECTORS = json.loads((HERE / "tape_vectors.json").read_text())
FRAMES = {v["name"]: v for v in VECTORS["frames"]}
CODE = {name: code for code, name in NAMES.items()}
CC = shutil.which("clang") or shutil.which("gcc")
SECTOR, REGION = 4096, 14 * 4096
BAD = GONE = -1

READ = C.CFUNCTYPE(None, C.c_uint32, C.c_void_p, C.c_uint32)
ERASE = C.CFUNCTYPE(None, C.c_uint32)


class Io(C.Structure):
    _fields_ = [("read", READ), ("program", READ), ("erase", ERASE)]


class State(C.Structure):
    _fields_ = [("io", C.c_void_p), ("pos", C.c_uint32), ("oldest", C.c_uint32), ("base", C.c_uint32), ("boot", C.c_uint16), ("ready", C.c_uint8)]


def c_payload(v: dict) -> str:
    """C code that fills `out` through the structs of tape.h, by field name, and returns the length."""
    f, kind = dict(v["fields"]), v["type"].lower()
    init = lambda d: "{" + ", ".join(f".{k} = {x}" for k, x in d.items()) + "}"
    if kind == "unknown":
        raw = bytes.fromhex(f["payload"])
        return f"static const uint8_t p[] = {{{', '.join(map(str, raw))}}}; memcpy(out, p, sizeof p); return sizeof p;"
    if kind == "motion":
        return f"tape_motion_t p[] = {{{', '.join(map(init, f['epochs']))}}}; memcpy(out, p, sizeof p); return sizeof p;"
    if kind == "beats":
        (first, low), *rest = f.pop("beats")
        calls = " ".join(f"n += tape_beat(out + n, &prev, {ticks}, {k});" for ticks, k in rest)
        return f"tape_beats_t p = {init(f | {'first': first | low << 15})}; uint16_t prev = {first}; uint32_t n = sizeof p; memcpy(out, &p, n); {calls} return n;"
    size = 1 + (1 if f["value"] < 256 else 2 if f["value"] < 65536 else 4) if kind == "event" else "sizeof p"
    return f"tape_{kind}_t p = {init(f)}; memcpy(out, &p, {size}); return {size};"


@pytest.fixture(scope="module")
def lib(tmp_path_factory: pytest.TempPathFactory) -> C.CDLL:
    if not CC:
        pytest.skip("no host C compiler (clang or gcc) on the PATH: tape.c was not run")
    out = tmp_path_factory.mktemp("tape")
    cases = "\n".join(f"case {i}: {{ {c_payload(v)} }}" for i, v in enumerate(FRAMES.values()))
    (out / "vectors.c").write_text(f'#include <string.h>\n#include "tape.h"\nuint32_t vector(int i, uint8_t *out) {{ switch (i) {{\n{cases}\n}} return 0; }}\n')
    names = ("tape_mount", "tape_append", "tape_erase_ahead", "tape_read", "tape_beat", "vector")
    export = [f"-Wl,/EXPORT:{n}" for n in names] if sys.platform == "win32" and "clang" in CC else ["-fPIC"] if sys.platform != "win32" else []
    dll = out / "tape.dll"
    subprocess.run([CC, "-shared", "-O1", "-std=c99", "-Wall", "-Wextra", "-Werror", f"-I{HERE}", *export, str(HERE / "tape.c"), str(out / "vectors.c"),
                    "-o", str(dll)], check=True)
    lib = C.CDLL(str(dll))
    lib.tape_mount.argtypes, lib.tape_mount.restype = [C.c_void_p, C.c_void_p], None
    lib.tape_append.argtypes, lib.tape_append.restype = [C.c_void_p, C.c_uint8, C.c_char_p, C.c_uint32, C.c_uint32], C.c_int32
    lib.tape_erase_ahead.argtypes, lib.tape_erase_ahead.restype = [C.c_void_p], None
    lib.tape_read.argtypes, lib.tape_read.restype = [C.c_void_p, C.c_uint32, C.c_char_p, C.c_uint32], C.c_int32
    lib.vector.argtypes, lib.vector.restype = [C.c_int, C.c_char_p], C.c_uint32
    return lib


class Ring:
    """The C code over 56 KB of flash. `power`: units left before the supply dies: one a programmed byte, 16 an erase."""

    def __init__(self, lib: C.CDLL, flash: bytes = b"\xff" * REGION) -> None:
        self.lib, self.flash, self.power, self.rng, self.spent, self.erases = lib, bytearray(flash), 1 << 60, random.Random(1), 0, []
        self.errors: list[str] = []     # an exception inside a ctypes callback is swallowed
        self.io = Io(READ(self._read), READ(self._program), ERASE(self._erase))
        self.mount()

    def _read(self, addr: int, buf: int, n: int) -> None:
        if addr + n > REGION:
            self.errors.append(f"read {addr}+{n}")
        C.memmove(buf, bytes(self.flash[addr:addr + n]), n)

    def _program(self, addr: int, data: int, n: int) -> None:
        if not n or addr // 256 != (addr + n - 1) // 256 or addr + n > REGION:
            self.errors.append(f"program {addr}+{n}")
        if not self.power:
            return
        for i, b in enumerate(C.string_at(data, n), addr):
            if self.flash[i] != 0xFF:
                self.errors.append(f"programmed twice: {i}")
            if self.power:
                self.power -= 1
                self.spent += 1
            self.flash[i] = b if self.power else b | self.rng.randrange(256)      # cut: any of the bits still to clear may be cleared

    def _erase(self, addr: int) -> None:
        if addr % SECTOR or addr >= REGION:
            self.errors.append(f"erase {addr}")
        if not self.power:
            return
        done = min(self.power, 16)
        self.power -= done
        self.spent += done
        self.erases.append(addr)
        for i in range(addr, addr + SECTOR):                                      # cut: bits go to 1 in no order, more of them later
            if self.rng.random() < done / 16:
                self.flash[i] = 0xFF
            elif not self.power:
                self.flash[i] |= self.rng.randrange(256)

    def mount(self) -> None:
        self.t = State()
        self.lib.tape_mount(C.byref(self.t), C.byref(self.io))

    def append(self, kind: int, payload: bytes, uptime: int) -> int:
        r = self.lib.tape_append(C.byref(self.t), kind, payload, len(payload), uptime)
        assert not self.errors, self.errors
        return r

    def erase_ahead(self) -> None:
        self.lib.tape_erase_ahead(C.byref(self.t))

    def read(self, pos: int, n: int = 239) -> bytes | None:
        buf = C.create_string_buffer(n)
        got = self.lib.tape_read(C.byref(self.t), pos, buf, n)
        return None if got == GONE else buf.raw[:got]

    def download(self, pos: int | None = None) -> bytes:
        out, pos = [], self.t.oldest if pos is None else pos
        while part := self.read(pos):
            out.append(part)
            pos += len(part)
        assert pos == self.t.pos
        return b"".join(out)


def boot(number: int) -> bytes:
    return bytes(10) + number.to_bytes(2, "little")


def numbered(i: int, n: int) -> bytes:
    """A payload that says which one it is; type 0x30, so the decoder hands it back whole."""
    return i.to_bytes(4, "little") + random.Random(i).randbytes(n - 4)


def seen(ring: Ring) -> list[bytes]:
    return [r.fields["payload"] for r in decode(ring.download()).records if r.type == "UNKNOWN"]


def test_every_frame_as_in_the_vectors(lib: C.CDLL) -> None:
    for i, v in enumerate(FRAMES.values()):
        want, buf = bytes.fromhex(v["bytes"]), C.create_string_buffer(256)
        payload = buf.raw[:0] if not (n := lib.vector(i, buf)) else buf.raw[:n]
        ring = Ring(lib)
        assert ring.append(CODE.get(v["type"], 0x30), payload, v["time"]) == 0
        assert bytes(ring.flash[16:ring.t.pos]) == want, v["name"]
        r, = decode(ring.download()).records
        fields = r.fields | ({"payload": r.fields["payload"].hex()} if r.type == "UNKNOWN" else {})
        assert (r.type, r.time, fields) == (v["type"], v["time"], v["fields"])


@pytest.mark.parametrize("v", VECTORS["tapes"], ids=lambda v: v["name"])
def test_whole_tapes_as_in_the_vectors(lib: C.CDLL, v: dict) -> None:
    image = b"".join(bytes.fromhex(s).ljust(SECTOR, b"\xff") for s in v["sectors"]).ljust(REGION, b"\xff")
    if v["by_append"]:
        ring = Ring(lib)
        for name, uptime in v["appends"]:
            raw = bytes.fromhex(FRAMES[name]["bytes"])
            assert ring.append(raw[0], raw[4:-1], uptime) == 0
        assert ring.flash == image and ring.t.pos == v["head"]
        written = ring.t
    ring = Ring(lib, image)
    assert ring.t.pos == v["head"] and ring.flash == image
    if v["by_append"]:
        assert (ring.t.base, ring.t.boot, ring.t.oldest) == (written.base, written.boot, written.oldest)
    tape = decode(ring.download())
    assert [[r.pos, r.type, r.boot, r.uptime, r.utc, r.approx] for r in date(tape.records)] == v["records"]
    assert tape.damage == [Damage(*d) for d in v["damage"]]


def test_blank_and_foreign_flash(lib: C.CDLL) -> None:
    for flash in (b"\xff" * REGION, random.Random(2).randbytes(REGION), bytes(REGION)):
        ring = Ring(lib, flash)
        assert (ring.t.pos, ring.t.oldest, ring.t.boot, ring.read(0), ring.erases) == (0, 0, 0, b"", [])
        assert ring.append(1, boot(1), 0) == 0
        assert ring.erases == [0] and [r.type for r in decode(ring.download()).records] == ["BOOT"]


def test_illegal_frames_write_nothing(lib: C.CDLL) -> None:
    ring = Ring(lib)
    ring.append(3, bytes(8), 5000)
    before, pos = bytes(ring.flash), ring.t.pos
    for kind, n, uptime in ((0, 1, 5000), (255, 1, 5000), (3, 251, 5000), (1, 11, 0), (1, 12, 65001), (3, 8, 4399)):
        assert ring.append(kind, bytes(n), uptime) == BAD
    assert (ring.flash, ring.t.pos, ring.t.boot) == (before, pos, 0)
    assert ring.append(3, bytes(8), 4400) == 0


def test_wrap_positions_grow_and_the_oldest_goes(lib: C.CDLL) -> None:
    ring, rng, last, wrote = Ring(lib), random.Random(3), 0, []
    for i in range(1700):                                    # over three laps
        p = numbered(i, rng.randint(4, 250))
        old = ring.t.oldest
        assert ring.append(0x30, p, 60 * i) == 0
        start = ring.t.pos - len(p) - 5
        assert start >= last and start // 256 == (ring.t.pos - 1) // 256
        last = ring.t.pos
        wrote.append((start, p, 60 * i))
        if ring.t.oldest != old and old:
            assert ring.read(old) is None and ring.read(ring.t.oldest, 2) == b"\xc1\x7a"
        if i % 97 == 0:                                      # a reset anywhere finds the same place
            was = ring.t.pos, ring.t.base, ring.t.oldest
            ring.mount()
            assert (ring.t.pos, ring.t.base, ring.t.oldest) == was
    assert ring.t.pos > 3 * REGION and ring.t.pos - ring.t.oldest > 13 * SECTOR
    assert ring.erases == [i % 14 * SECTOR for i in range(len(ring.erases))]
    tape = decode(ring.download())
    assert not tape.damage
    assert [(r.pos, r.fields["payload"], r.uptime) for r in tape.records] == [w for w in wrote if w[0] >= ring.t.oldest]
    assert ring.read(ring.t.pos) == b"" and ring.read(ring.t.pos + 1) is None


def test_full_tape_mount_and_erase_ahead(lib: C.CDLL) -> None:
    ring, i = Ring(lib), 0
    while ring.t.pos != 2 * REGION:                          # two frames of 128 bytes fill a page to its last byte
        assert ring.append(0x30, numbered(i, 123), i) == 0
        i += 1
    kept, flash = seen(ring), bytes(ring.flash)
    assert len(kept) == 14 * 31
    ring.mount()
    assert (ring.t.pos, ring.t.oldest, ring.flash) == (2 * REGION, REGION, flash) and seen(ring) == kept
    ring.erase_ahead()
    ring.erase_ahead()
    assert ring.erases.count(0) == 3 and ring.t.oldest == REGION + SECTOR and seen(ring) == kept[31:]
    ring.mount()                                             # it is erased once more: a cut erase can look finished
    assert ring.t.oldest == REGION + SECTOR
    assert ring.append(0x30, numbered(i, 50), i) == 0
    assert ring.erases.count(0) == 4 and ring.t.pos == 2 * REGION + 16 + 55 and seen(ring) == kept[31:] + [numbered(i, 50)]


def scene(lib: C.CDLL, where: str) -> Ring:
    """A full tape about to write 60 bytes in the middle of a page, over a page end, or into a new sector that needs an erase."""
    ring, i = Ring(lib), 0
    ring.append(1, boot(4), 0)
    room = range(80, 200) if where == "page" else range(20, 60)
    while not (ring.t.pos > REGION + SECTOR and 256 - ring.t.pos % 256 in room and (ring.t.pos % SECTOR // 256 == 15) == (where == "sector")):
        ring.append(0x30, numbered(i, 60 + i % 7), i)
        i += 1
    return ring


@pytest.mark.parametrize("where, extra", [("page", 0), ("next page", 1), ("sector", 1 + 16 + 16)])
def test_power_cut_anywhere_in_an_append(lib: C.CDLL, where: str, extra: int) -> None:
    ring, payload = scene(lib, where), numbered(9999, 60)
    start, flash, spent, oldest = ring.t.pos, bytes(ring.flash), ring.spent, ring.t.oldest
    here = start // SECTOR * SECTOR
    before = [r.fields["payload"] for r in decode(ring.download(here)).records]
    ring.append(0x30, payload, 2000)
    total = ring.spent - spent
    assert total == 65 + extra
    for cut in range(total + 2):
        for seed in range(6):
            ring = Ring(lib, flash)
            ring.power, ring.rng = cut, random.Random(seed)
            ring.append(0x30, payload, 2000)
            ring.power = 1 << 60
            ring.mount()
            assert ring.t.boot == 4 and ring.t.pos >= start
            for at in range(oldest + (SECTOR if where == "sector" else 0), here, SECTOR):       # the sectors before are as they were
                assert at >= ring.t.oldest and ring.flash[at % REGION:at % REGION + SECTOR] == flash[at % REGION:at % REGION + SECTOR]
            got = [r.fields["payload"] for r in decode(ring.download(here)).records]
            assert got == before + [payload] or got == before and cut <= total      # nothing lost, nothing made up
            assert ring.append(1, boot(5), 0) == 0 and ring.append(0x30, b"next", 9) == 0
            tape = decode(ring.download(here))
            assert [(r.boot, r.uptime) for r in tape.records[-2:]] == [(5, 0), (5, 9)] and tape.records[-1].fields["payload"] == b"next"
            again = Ring(lib, bytes(ring.flash))
            assert (again.t.pos, again.t.boot, again.t.oldest) == (ring.t.pos, 5, ring.t.oldest)


def test_the_last_minute_of_the_old_boot_is_written_before_boot(lib: C.CDLL) -> None:
    ring = Ring(lib)
    ring.append(1, boot(4), 0)
    ring.append(3, bytes(8), 70000)                          # a second sector, base 69400
    ring.mount()
    ring.append(3, bytes(8), 70060)
    ring.append(1, boot(ring.t.boot + 1), 1)
    ring.append(3, bytes(8), 30)
    assert [(r.boot, r.uptime) for r in decode(ring.download()).records] == [(4, 0), (4, 70000), (4, 70060), (5, 1), (5, 30)]
