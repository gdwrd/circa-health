"""Writes tapes from logical records, for the tests (docs/newfw/TAPE.md). Ring time in, raw bytes out."""
import struct
from binascii import crc_hqx

from app.tape import EPOCH, crc8

PAGE, SECTOR = 256, 4096


class Tape:
    """Appends frames as the ring does; `data` starts at position `first`."""

    def __init__(self, boot: int = 1, sector: int = 0) -> None:
        self.boot_no, self.number, self.base, self.data, self.first = boot, sector, 0, bytearray(), sector * SECTOR

    @property
    def end(self) -> int:
        return self.first + len(self.data)

    def _pad(self, size: int) -> None:
        self.data += b"\xff" * (-len(self.data) % size)

    def next_sector(self, base: int) -> None:
        self._pad(SECTOR)
        h = struct.pack("<HBBIHI", 0x7AC1, 1, 0, self.number, self.boot_no, base)
        self.data += h + struct.pack("<H", crc_hqx(h, 0xFFFF))
        self.number, self.base = self.number + 1, base

    def frame(self, kind: int, up: int, payload: bytes) -> None:
        size = len(payload) + 5
        if self.data and (left := -len(self.data) % PAGE) < size:
            self.data += b"\0" * bool(left)
            self._pad(PAGE)
        if len(self.data) % SECTOR == 0 or up - self.base > 65000:
            self.next_sector(0 if kind == 1 else max(up - 600, 0))
        b = struct.pack("<BBH", kind, len(payload), up - self.base) + payload
        self.data += b + bytes([crc8(b)])

    def boot(self, number: int, up: int = 0, utc: int = 0, mv: int = 4000) -> None:
        self.boot_no, self.base = number, 0
        self.frame(1, up, struct.pack("<BHHBIH", 0, 1, mv, bool(utc), utc, number))

    def time(self, up: int, utc: int) -> None:
        self.frame(2, up, struct.pack("<IHhIH", utc, 0, 0, up, 0))

    def status(self, up: int, state: int = 2, percent: int = 80) -> None:
        self.frame(3, up, struct.pack("<BBHBBBB", state, 0, 3900, percent, 0, 0, 0))

    def motion(self, up: int, *epochs: dict[str, int]) -> None:
        """Epochs of 60 s unless len says otherwise; up = the end of the last."""
        out = b""
        for e in epochs:
            v = dict.fromkeys(EPOCH, 0) | {k: x for k, x in e.items() if k in EPOCH}
            v["b11"], v["b15"] = e.get("rhythm", 0), e.get("len", 2) << 5
            out += struct.pack("<3b13B", *(v[k] for k in EPOCH))
        self.frame(0x10, up, out)

    def still(self, up: int, units: int) -> None:
        self.frame(0x11, up, struct.pack("<Bbbb", units, 0, 0, 62))

    def event(self, up: int, code: int) -> None:
        self.frame(0x12, up, bytes([code, 0]))

    def beats(self, up: int, intervals: list[tuple[int, int]], sub: int = 0) -> None:
        """[(1/256 s, 0 clean | 1 low | 2 gap)]; every interval after the first is written in full."""
        (v, low), *rest = intervals
        p = struct.pack("<BBHBB", sub, 1, v | low << 15, 50, 9)
        for v, k in rest:
            p += b"\xff" + struct.pack("<H", v) if k == 2 else b"\x7f" + struct.pack("<H", v | k << 15)
        self.frame(0x20, up, p)

    def optic(self, up: int, ntc: int) -> None:
        self.frame(0x21, up, struct.pack("<BBBHBBHBBHB", 60, 90, 0, 1000, 50, 9, ntc, 100, 10, 160, 0))
