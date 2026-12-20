"""Builds the second patched Colmi R09 update file from stock RT09_3.10.22_260420: tag RT09_3.10.22_ca0002.

What ca0001 has (a1 10 memory read, a1 12 AON read) plus, ported from the RY02 set (patch_fw.py, where each is described):

  FW16  crash record: boot counter and HardFault hook (BOOT at main's os_sched_start call), the reset callback (RESET_SEEN
        in SystemInit's literal), a1 11 (the record, 6 packets; a1 11 01 wipes it) and a1 13 (the fault selector).
  FW1   every accelerometer sample while the raw-stream mode byte is not 0, numbered (FW12).  The packet is  a1 14 nn ..
        here, not a1 05: the stock R09 sends an a1 05 packet of its own.
  FW4   motion-only stream: a1 15 on, a1 16 off (the stock R09 has a1 07 / a1 08 commands), each echoed; the "still"
        veto; off by itself when the phone has left (FW11).
  FW6   double tap: a1 09 <count>.

No flash write, no optical hook.  The assembly is the RY02 builder's own text: its sources are imported and every
address in them is translated (MOVED, patch RAM by a fixed distance; an address this file does not know stops the
build).  patch_fw.py's sources are f-strings filled in at import, so taking per-ring addresses there would mean
rewriting that file; this way it is not touched.  Ring-specific: CMD (the R09's a1 handler keeps the request in r5,
0 in r6, its state in r7), the packet number in FULL_ACCEL, BOOT without the motion log's clear.

Patch RAM keeps the RY02's layout, moved to the R09's free RAM 0x20E7E4..: TAP_STATE 8, SEQ 4, LIGHT 1 (unused here),
FAULT_SEL 1, 2 spare, WEAR 8 (unused here) are zero-filled by the startup (.bss length raised); CRASH 76 above the fill;
LOG 88 above it (unused here).  Ends at 0x20E8A0, the heap starts at 0x20EC00.

The header's SHA-256 is recomputed and ctrl_flag stays 0x0981, as in patch_r09.py: the vendor's update path.

Usage: python patch_r09_full.py [stock.bin] [patched.bin]      (needs: pip install keystone-engine)
"""
import hashlib, re, struct, sys
from pathlib import Path

import patch_fw as ry
from patch_fw import HDR, WRAP, asm
from patch_r09 import BASE, DIGEST, MAX_FILE, REPLY, REPLY_CODE, STOCK_SHA256, STOCK_TAG, UNKNOWN_CODE, UNKNOWN_SUB, digest

HERE = Path(__file__).parent
VERSION = 2                             # build number, tag ca0002: ca0001 + crash record, full-rate samples, motion-only, taps
SAMPLES, MOTION_ON, MOTION_OFF = 0x14, 0x15, 0x16      # a1 sub-types that differ from the RY02's 05, 07, 08
HOOK = 0x83244E                         # batch read 0x8321D8: its epilogue, the RY02's bytes (ry.EPILOGUE), same frame
RAW_MODE = 0x209CA5                     # the a1 handler's mode byte, [r7, #1]: 1, 4, 6 stock; MOTION_ONLY ours
CHECKSUM, QUEUE_PACKET, CONNECTED = 0x829E98, 0x82DBB0, 0x82CF6A
STILL_CALL, STILL_CHECK = 0x832E76, 0x833402
START_SAMPLING, READ_TICK = 0x20BDC1, 0x832C9E
SCHED_CALL = 0x8269B8                   # main(): bl os_sched_start
WDG_CB_LITERAL, STOCK_WDG_CB = 0x8267C0, 0x826506
BSS_LEN, BSS, BSS_STOCK = 0x826730, 0x20898C, 0x5D90   # startup's .bss length literal; the fill runs to 0x20E71C on stock
TAP_STATE = 0x20E7E4                    # first free byte above the RAM-code overlay 0x20E71C..0x20E7E4
SHIFT = TAP_STATE - ry.TAP_STATE        # every patch RAM address keeps its RY02 offset
SEQ, FAULT_SEL, WEAR, CRASH, REC, LOG = (a + SHIFT for a in (ry.SEQ, ry.FAULT_SEL, ry.WEAR, ry.CRASH, ry.REC, ry.LOG))
MOVED = {ry.RAW_MODE: RAW_MODE, ry.CHECKSUM: CHECKSUM, ry.QUEUE_PACKET: QUEUE_PACKET, ry.CONNECTED: CONNECTED,
         ry.REPLY | 1: REPLY | 1, ry.STILL_CHECK | 1: STILL_CHECK | 1, ry.STOCK_WDG_CB | 1: STOCK_WDG_CB | 1}
# the same on both rings: ROM functions and ROM RAM, the readable ranges, magics and markers, the mrs encoding in FAULT_HOOK
SAME = {ry.MEMCPY, ry.SEQ_MAX, ry.ROM_END, ry.RAM_LO, ry.RAM_HI, ry.RAM_HI - 32, ry.FLASH_LO, ry.FLASH_HI, ry.AON_READ,
        ry.RESET_REASON_GET, ry.CURRENT_TCB, ry.HARDFAULT_SLOT, ry.OS_SCHED_START | 1, ry.BOOT_MAGIC, ry.REC_MAGIC,
        ry.BAD_FRAME, ry.UNREADABLE, 0xF3EF, 0x8109}


def r09(src: str) -> str:
    """An RY02 source with every address turned into the R09's."""
    def addr(m: re.Match) -> str:
        v = int(m[0], 16)
        if ry.TAP_STATE <= v < ry.LOG: v += SHIFT
        elif v in MOVED: v = MOVED[v]
        else: assert v < 0x1000 or v in SAME, f"RY02 address {v:#x} has no R09 value"
        return hex(v)
    return re.sub(r"0x[0-9a-fA-F]+", addr, src)


def once(src: str, old: str, new: str) -> str:
    assert src.count(old) == 1, old
    return src.replace(old, new)


FULL_ACCEL = once(ry.FULL_ACCEL, "movs  r0, #5\n", f"movs  r0, #0x{SAMPLES:x}\n")
BOOT = once(ry.BOOT, ry.BOOT[ry.BOOT.index(f"    ldr   r0, =0x{ry.LOG:x}"):ry.BOOT.index(f"    ldr   r3, =0x{ry.OS_SCHED_START | 1:x}")], "")   # no motion log here

# Called from the a1 handler's fall-through: r5 = the request, r6 = 0, r7 = 0x209CA4 (mode byte at +1), r1 = 0xFF, sp = the
# zeroed reply, the handler's lr already pushed.  r0 is the charging flag when charging, so the sub-type is loaded again.
# Other sub-types run the two displaced instructions and go on to a1 ff.  DEBUG_CMD wants the request in r7; the
# handler's exit restores r4-r7.
CMD = f"""
    ldrb  r0, [r5, #1]
    cmp   r0, #0x{MOTION_ON:x}
    beq   start
    cmp   r0, #0x{MOTION_OFF:x}
    beq   stop
    cmp   r0, #0x10
    blo   other
    cmp   r0, #0x13
    bls   debug
other:
    strb  r6, [r7, #1]
    strb  r6, [r7, #2]
    bx    lr
debug:
    mov   r7, r5
    ldr   r3, =DEBUG_CMD
    bx    r3
start:
    movs  r1, #0x{ry.MOTION_ONLY:x}
    strb  r1, [r7, #1]
    ldr   r1, =0x{START_SAMPLING:x}
    movs  r2, #1
    strb  r2, [r1]
    movs  r0, #0
    bl    0x{READ_TICK:x}
    movs  r0, #0x{MOTION_ON:x}
    b     reply
stop:
    strb  r6, [r7, #1]
reply:
    mov   r1, sp
    movs  r2, #0xa1
    strb  r2, [r1, #0]
    strb  r0, [r1, #1]
    ldr   r3, =0x{REPLY | 1:x}
    bx    r3
"""


def patch(stock: bytes) -> bytes:
    assert hashlib.sha256(stock).hexdigest() == STOCK_SHA256, "not the stock RT09_3.10.22_260420.bin"
    img = bytearray(stock)
    off = lambda addr: addr - BASE + WRAP
    hooks = {}                          # site -> (stock bytes, new bytes), for the report

    def append(code: str) -> int:
        """Append code (word-aligned); returns its address."""
        while len(img) % 4: img.append(0xFF)
        new_addr = BASE + len(img) - WRAP
        img.extend(asm(code, new_addr))
        while len(img) % 4: img.append(0xFF)
        return new_addr

    def put(site: int, expect: bytes, new: bytes) -> None:
        assert img[off(site):off(site) + 4] == expect, f"{site:#x} does not hold the expected code"
        img[off(site):off(site) + 4] = new
        hooks[site] = (expect, new)

    def redirect(site: int, expect: bytes, code: str) -> int:
        """Append code and turn the 4 bytes at site into a call to it; returns the code's address."""
        new_addr = append(code)
        put(site, expect, asm(f"bl 0x{new_addr:x}", site))
        return new_addr

    assert digest(stock) == stock[WRAP + DIGEST:WRAP + DIGEST + 32]     # the routine gives the vendor's own digest
    tag = b"ca%04d" % VERSION
    assert len(tag) == len(STOCK_TAG) and img.count(STOCK_TAG) == 4
    img[:] = img.replace(STOCK_TAG, tag)
    assert img[off(REPLY):off(REPLY) + 4] == REPLY_CODE
    scan = append(r09(ry.TAP_SCAN).replace("SEND_TAP", hex(append(r09(ry.SEND_TAP)))))                    # FW6
    redirect(HOOK, ry.EPILOGUE, r09(FULL_ACCEL).replace("TAP_SCAN", hex(scan)))                           # FW1, FW12, FW11
    debug = hex(append(r09(ry.DEBUG_CMD)) | 1)                                                            # FW16
    redirect(UNKNOWN_SUB, UNKNOWN_CODE, CMD.replace("DEBUG_CMD", debug))                                  # FW4
    redirect(STILL_CALL, asm(f"bl 0x{STILL_CHECK:x}", STILL_CALL), r09(ry.STILL_VETO))                    # FW4
    save = hex(append(r09(ry.SAVE)))
    spin = append(r09(ry.FAULT_HOOK))
    assert img[off(spin):off(spin) + 4] == b"\xfe\xe7" * 2                                                # b . twice
    redirect(SCHED_CALL, asm(f"bl 0x{ry.OS_SCHED_START:x}", SCHED_CALL), r09(BOOT).replace("FAULT_HOOK", hex(spin + 4 | 1)))
    put(WDG_CB_LITERAL, struct.pack("<I", STOCK_WDG_CB | 1), struct.pack("<I", append(r09(ry.RESET_SEEN).replace("SAVE", save)) | 1))
    # the startup's zero-fill runs on over the overlay's place (copied in afterwards) and TAP_STATE .. WEAR; CRASH stays
    assert TAP_STATE == BSS + BSS_STOCK + 200 and CRASH == WEAR + 8 and REC + 60 <= LOG and LOG + 88 <= 0x20EC00
    put(BSS_LEN, struct.pack("<I", BSS_STOCK), struct.pack("<I", CRASH - BSS))
    assert len(img) <= MAX_FILE
    struct.pack_into("<I", img, WRAP + 8, len(img) - WRAP - HDR)        # Realtek header: payload length
    assert struct.unpack_from("<H", img, WRAP + 2)[0] == 0x0981         # left as stock: the firmware clears "not ready" itself
    img[WRAP + DIGEST:WRAP + DIGEST + 32] = digest(img)
    struct.pack_into("<II", img, 4, len(img) - WRAP, len(img) - WRAP)   # wrapper: length, twice
    struct.pack_into("<I", img, 0x0C, sum(img[WRAP:]) & 0xFFFFFFFF)     # wrapper: byte sum of everything after it
    patch.hooks, patch.spin = hooks, spin
    return bytes(img)


if __name__ == "__main__":
    src = Path(sys.argv[1]) if len(sys.argv) > 1 else HERE / "firmware" / "RT09_3.10.22_260420" / "RT09_3.10.22_260420.bin"
    dst = Path(sys.argv[2]) if len(sys.argv) > 2 else HERE / "firmware" / ("RT09_3.10.22_ca%04d.bin" % VERSION)
    stock = src.read_bytes()
    out = patch(stock)
    dst.write_bytes(out)
    print(f"wrote {dst} ({len(out)} bytes, {len(out) - len(stock)} added at {BASE + len(stock) - WRAP:#x}, "
          f"sha256 {hashlib.sha256(out).hexdigest()})")
    for site, (old, new) in sorted(patch.hooks.items()): print(f"  {site:#x}: {old.hex()} -> {new.hex()}")
    print(f"  FAULT_SPIN {patch.spin:#x}; patch RAM {TAP_STATE:#x}..{LOG + 88:#x}; ctrl_flag 0x0981 kept; "
          f"header sha256 {out[WRAP + DIGEST:WRAP + DIGEST + 32].hex()}")
