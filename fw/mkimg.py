"""Raw linker output -> the Colmi update file a phone sends: padding, header fields, SHA-256, 0x50-byte wrapper.

Fields: docs/newfw/NF1-toolchain.md section 3.  Run: python fw/mkimg.py checks it against Colmi's own file.
"""
import hashlib, struct
from pathlib import Path

STOCK = Path(__file__).resolve().parents[1] / "emu/firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin"
WRAP, HDR, DIGEST = 0x50, 0x400, 0x174
BASE, SLOT, MIN_FILE = 0x826000, 0x24000, 0x2800       # the app's place in the R09's image table; the stock updater refuses smaller files


def make(raw, version):
    img = bytearray(raw)
    img += b"\xff" * max(0, MIN_FILE - WRAP - len(img))
    img += b"\xff" * (-len(img) % 4)
    if img[0] != 0x0C or struct.unpack_from("<H", img, 4)[0] != 0x2793: raise ValueError("no app image header at the start")
    entry, base = struct.unpack_from("<I8xI", img, 0x1C)
    if base != BASE or not BASE + HDR <= entry < BASE + len(img): raise ValueError(f"linked for {base:#x}, entry {entry:#x}: not the R09's app slot")
    if len(img) > SLOT: raise ValueError(f"image of {len(img):#x} bytes, the slot holds {SLOT:#x}")
    img[2] |= 0x80                                      # "not ready": the updater clears it once the file has passed
    struct.pack_into("<HI", img, 6, 0, len(img) - HDR)  # crc16 0: the ROM checks the SHA-256 instead
    img[DIGEST:DIGEST + 32] = hashlib.sha256(img[0xC:DIGEST] + img[DIGEST + 32:0x2F0] + img[0x3F0:]).digest()
    head = struct.pack("<4s3I32s16s", bytes.fromhex("e5c3bd81"), len(img), len(img), sum(img), version, b"RT09_V3.1")
    return head.ljust(WRAP, b"\0") + img


def rebuilds_stock():
    """Colmi's file with the fields make() fills in taken out comes back byte for byte."""
    stock = STOCK.read_bytes()
    raw = bytearray(stock[WRAP:])
    raw[2] &= 0x7F
    raw[6:12] = b"\xee" * 6
    raw[DIGEST:DIGEST + 32] = bytes(32)
    return make(raw, stock[0x10:0x30]) == stock


if __name__ == "__main__":
    if not STOCK.exists(): raise SystemExit("skipped: the stock image is not here")
    if not rebuilds_stock(): raise SystemExit("FAILED: the stock image does not come back")
    print("stock image rebuilt byte for byte")
