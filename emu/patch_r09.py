"""Builds the first patched Colmi R09 update file from stock RT09_3.10.22_260420: tag RT09_3.10.22_ca0001.

The smallest image that lets ringprobe.py read the ring (peek, dump, aon), so the real R09's flash can be dumped:

  a1 10 <addr 4 bytes LE> <len>     memory read, a1 12 <reg lo> <reg hi> <count>  AON read: the RY02's code (patch_fw.py
       FW16a / FW16e, the peek and aon blocks of DEBUG_CMD, taken from there unchanged), same requests, answers, ranges
       and refusals.  Both only read.  They also answer on the charger, where the stock handler answers a1 ff to all.
  Version: the firmware texts end in _ca<VERSION, 4 digits> instead of _260420, in the file's wrapper too.

One hook: the a1 handler's unknown-sub-type fall-through (UNKNOWN_SUB) becomes a call to the appended code.  Any other
sub-type runs the two displaced instructions and returns: a1 ff as on stock.  No boot hook, no patch RAM, no flash
write, no .bss change: stock code runs untouched until a1 10 or a1 12 arrives.

The header's SHA-256 is recomputed and ctrl_flag stays 0x0981 ("not ready"), so the update takes the vendor's path: the
ROM checks the staged image, the running firmware marks it ready, the reset installs it.  A damaged transfer or a wrong
digest leaves the old firmware in place (README.md "What an update has to pass").

Usage: python patch_r09.py [stock.bin] [patched.bin]      (needs: pip install keystone-engine)
"""
import hashlib, struct, sys
from pathlib import Path

from patch_fw import DEBUG_CMD, HDR, WRAP, asm

HERE = Path(__file__).parent
STOCK_SHA256 = "5e85bb1a2fc0c4d2f25dd7ef8927bf00b17d15c78b60851f0183fe0aa4d71d2e"     # every address below is for this exact build
BASE = 0x826000                         # address of the image header in flash
VERSION = 1                             # build number, tag ca0001: memory read and AON read only
STOCK_TAG = b"260420"                   # the wrapper's text and three copies in the code (0x827EB8, 0x82D6F4, 0x82F0E8)
UNKNOWN_SUB = 0x8280A2                  # a1 handler 0x828060: sub-type 0, 9.. and every sub-type while charging land here
UNKNOWN_CODE = bytes.fromhex("7e70be70")    # strb r6, [r7, #1] ; strb r6, [r7, #2]: mode byte and the a1 07 flag off
REPLY = 0x8280AE                        # the handler's tail: checksum the 16-byte reply at sp, queue it, return
REPLY_CODE = bytes.fromhex("0f216846")  # movs r1, #0xf ; mov r0, sp
DIGEST = 0x174                          # header offset of the SHA-256 the ROM's check_image_chksum (0x8A5C) compares
MAX_FILE = 0x24050                      # the stock update handler's length limit: the staged image ends at 0x872000

# Called from the fall-through: r5 = the request, r6 = 0, r7 = 0x209CA4, r1 = 0xFF, sp = the zeroed reply, the handler's
# lr already pushed.  r0 is the charging flag when charging, so the sub-type is loaded again.  The handler's exit restores
# r4-r7, which the RY02 blocks use: r7 = the request, r4 = the reply.
CMD = f"""
    ldrb  r0, [r5, #1]
    cmp   r0, #0x10
    beq   debug
    cmp   r0, #0x12
    beq   debug
    strb  r6, [r7, #1]
    strb  r6, [r7, #2]
    bx    lr
debug:
    mov   r7, r5
    mov   r4, sp
    cmp   r0, #0x12
    beq   aon
{DEBUG_CMD[DEBUG_CMD.index("peek:"):DEBUG_CMD.index("crash:")]}
reply:
    ldr   r3, =0x{REPLY | 1:x}
    bx    r3
"""


def digest(img: bytes) -> bytes:
    """The ROM's SHA-256 over an update file's image: the header without ctrl_flag, the digest and 0x2F0..0x3F0, then the payload."""
    h = img[WRAP:]
    assert struct.unpack_from("<HI", h, 6) == (0, len(h) - HDR), "crc16 set or payload length wrong"
    return hashlib.sha256(h[0xC:DIGEST] + h[DIGEST + 32:0x2F0] + h[0x3F0:]).digest()


def patch(stock: bytes) -> bytes:
    assert hashlib.sha256(stock).hexdigest() == STOCK_SHA256, "not the stock RT09_3.10.22_260420.bin"
    img = bytearray(stock)
    off = lambda addr: addr - BASE + WRAP
    assert digest(stock) == stock[WRAP + DIGEST:WRAP + DIGEST + 32]     # the routine gives the vendor's own digest
    tag = b"ca%04d" % VERSION
    assert len(tag) == len(STOCK_TAG) and img.count(STOCK_TAG) == 4
    img[:] = img.replace(STOCK_TAG, tag)
    assert img[off(UNKNOWN_SUB):off(UNKNOWN_SUB) + 4] == UNKNOWN_CODE and img[off(REPLY):off(REPLY) + 4] == REPLY_CODE
    assert len(img) % 4 == 0
    new_addr = BASE + len(img) - WRAP
    img[off(UNKNOWN_SUB):off(UNKNOWN_SUB) + 4] = asm(f"bl 0x{new_addr:x}", UNKNOWN_SUB)
    img += asm(CMD, new_addr)
    while len(img) % 4: img.append(0xFF)
    assert len(img) <= MAX_FILE
    struct.pack_into("<I", img, WRAP + 8, len(img) - WRAP - HDR)        # Realtek header: payload length
    assert struct.unpack_from("<H", img, WRAP + 2)[0] == 0x0981         # left as stock: the firmware clears "not ready" itself
    img[WRAP + DIGEST:WRAP + DIGEST + 32] = digest(img)
    struct.pack_into("<II", img, 4, len(img) - WRAP, len(img) - WRAP)   # wrapper: length, twice
    struct.pack_into("<I", img, 0x0C, sum(img[WRAP:]) & 0xFFFFFFFF)     # wrapper: byte sum of everything after it
    return bytes(img)


if __name__ == "__main__":
    src = Path(sys.argv[1]) if len(sys.argv) > 1 else HERE / "firmware" / "RT09_3.10.22_260420" / "RT09_3.10.22_260420.bin"
    dst = Path(sys.argv[2]) if len(sys.argv) > 2 else HERE / "firmware" / ("RT09_3.10.22_ca%04d.bin" % VERSION)
    stock = src.read_bytes()
    out = patch(stock)
    dst.write_bytes(out)
    print(f"wrote {dst} ({len(out)} bytes, {len(out) - len(stock)} added at {BASE + len(stock) - WRAP:#x}, "
          f"sha256 {hashlib.sha256(out).hexdigest()})")
    print(f"hook {UNKNOWN_SUB:#x}: {UNKNOWN_CODE.hex()} -> {out[UNKNOWN_SUB - BASE + WRAP:UNKNOWN_SUB - BASE + WRAP + 4].hex()}; "
          f"ctrl_flag 0x0981 kept; header sha256 {out[WRAP + DIGEST:WRAP + DIGEST + 32].hex()}")
