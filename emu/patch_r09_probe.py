"""Builds the R09 probe image from stock RT09_3.10.22_260420: tag RT09_3.10.22_ca0000 (docs/newfw/PROBE.md).

Stock plus commands that read the hardware, for the questions our own firmware (fw/) leaves open.  Built on ca0001 (patch_r09.py),
not on the later builds: it writes no flash and changes no value stock stores or sends.  The tag is 0 so that the app and
ringprobe.py take it for a build without wear state, motion log and raw temperature, which it is.

  a1 10, a1 12                    memory and AON reads of ca0001
  a1 17 <chip> <register> <n>     I2C read, n = 1..10, chip 07 19 33 only -> a1 17 <n> <polls lo> <polls hi> <n bytes>
                                  <n> = ff: refused, fe: the bus failed.  polls: how often the controller was still busy after
                                  stock's own read routine had returned (its stop condition; stock does not wait for it)
  a1 18 <address, 4 LE> <n>       1..3 words of the peripheral registers in WORDS -> a1 18 <n> <n words>, <n> = ff: refused
  a1 19 <reads> <code>            the next <reads> reads of the optical chip's queue are copied to the phone, echoed.  code 1..7f:
                                  the green LED's current code (register 42) is held at it meanwhile, then put back.
                                  a1 0c 00 <read number> <bytes> <samples a frame> <light slots> <extras> <registers 40..46>, then
                                  a1 0c <n> <n bytes>.  It starts no light by itself: stock's 69 01 does, and stock ends that after 30 s

Two counters at WAKES (read with a1 10): how often stock's own pad-wake handlers found that the accelerometer's / the charger's
pin had woken the chip from deep sleep.

Patch RAM: 9 bytes from STATE on, the first free ones, cleared by the startup's zero-fill as far as in ca0002 and later.

Usage: python patch_r09_probe.py [stock.bin] [patched.bin]      (needs: pip install keystone-engine)
"""
import hashlib, struct, sys
from pathlib import Path

import patch_r09
from patch_r09 import BASE, HERE, MAX_FILE, REPLY, STOCK_TAG, UNKNOWN_CODE, UNKNOWN_SUB, WRAP, asm, seal
from patch_r09_full import (BSS, BSS_LEN, BSS_STOCK, BUS_READ, CHECKSUM, CHIP_STOP_CALL, CHIP_WORK, CONNECTED, CRASH, FIFO_READ_CALL, QUEUE_PACKET,
                            TAP_STATE, TX_RING)
from patch_fw import LIGHT_ROOM, MEMCPY

TAG = b"ca0000"
STATE = TAP_STATE                       # queue reads left to copy, number of the last one, LED code to hold, the driver's own code; + 8 the code held
WAKES = STATE + 4                       # u16 accelerometer, u16 charger
MUTEX, TAKE, GIVE = 0x208C8C, 0x133F4, 0x1341C          # the I2C bus's: every stock driver takes it for each transfer
I2C_READ, BUS_WRITE = 0x833C2A, 0x834CAE                # (chip, register, buffer, length); the optical driver's (register, buffer, length)
WAKE_SITES = {0x845534: 0x831B04, 0x844E80: 0x82883C}   # literal -> stock's pad-wake handler: accelerometer, charger
# No register here is changed by reading it; left out are the I2C block's data and clear-on-read registers (+10, +40..+68)
WORDS = ((0x40000100, 0x40000134), (0x40000190, 0x40000194), (0x40000210, 0x40000238), (0x40000280, 0x400002A8), (0x4000035C, 0x40000364),
         (0x40001030, 0x40001048), (0x40001050, 0x40001054), (0x40006000, 0x40006004), (0x40015000, 0x40015010), (0x40015014, 0x40015024),
         (0x40015070, 0x40015080))      # RTC, AON watchdog control, clocks, pin functions, clock dividers, GPIO, watchdog, I2C0

# From the a1 handler's fall-through, as patch_r09.CMD: r5 = the request, r6 = 0, r7 = 0x209CA4, sp = the zeroed reply.
CMD = f"""
    ldrb  r0, [r5, #1]
    cmp   r0, #0x17
    beq   chip
    cmp   r0, #0x18
    beq   words
    cmp   r0, #0x19
    beq   light
    ldr   r3, =CA0001
    bx    r3
light:
    ldr   r1, =0x{STATE:x}
    ldrb  r2, [r5, #3]
    lsls  r2, r2, #25
    lsrs  r2, r2, #25
    strb  r2, [r1, #2]
    mov   r3, sp
    strb  r2, [r3, #3]
    ldrb  r2, [r5, #2]
    strb  r2, [r1]
    strb  r2, [r3, #2]
    b     reply
refuse:
    movs  r2, #0xff
status:
    mov   r1, sp
    strb  r2, [r1, #2]
reply:
    mov   r1, sp
    movs  r2, #0xa1
    strb  r2, [r1]
    ldrb  r2, [r5, #1]
    strb  r2, [r1, #1]
    ldr   r3, =0x{REPLY | 1:x}
    bx    r3
words:
    ldrb  r7, [r5, #6]
    subs  r1, r7, #1
    cmp   r1, #2
    bhi   refuse
    mov   r1, sp
    ldrb  r2, [r5, #2]
    strb  r2, [r1, #12]
    ldrb  r2, [r5, #3]
    strb  r2, [r1, #13]
    ldrb  r2, [r5, #4]
    strb  r2, [r1, #14]
    ldrb  r2, [r5, #5]
    strb  r2, [r1, #15]
    ldr   r4, [sp, #12]
    str   r6, [sp, #12]
    lsls  r2, r4, #30
    bne   refuse
    lsls  r3, r7, #2
    adds  r3, r3, r4
    bcs   refuse
    ldr   r1, =TABLE
range:
    ldr   r2, [r1]
    cmp   r2, #0
    beq   refuse
    cmp   r4, r2
    blo   next
    ldr   r2, [r1, #4]
    cmp   r3, r2
    bls   load
next:
    adds  r1, #8
    b     range
load:
    mov   r1, sp
    strb  r7, [r1, #2]
    adds  r1, #3
word:
    ldr   r2, [r4]
    adds  r4, #4
    movs  r3, #4
byte:
    strb  r2, [r1]
    lsrs  r2, r2, #8
    adds  r1, #1
    subs  r3, #1
    bne   byte
    subs  r7, #1
    bne   word
    b     reply
chip:
    ldrb  r0, [r5, #2]
    cmp   r0, #0x07
    beq   known
    cmp   r0, #0x19
    beq   known
    cmp   r0, #0x33
    bne   refuse
known:
    ldrb  r7, [r5, #4]
    subs  r1, r7, #1
    cmp   r1, #9
    bhi   refuse
    ldr   r4, =0x{MUTEX:x}
    ldr   r0, [r4]
    movs  r1, #100
    bl    0x{TAKE:x}
    cmp   r0, #0
    beq   failed
    ldrb  r0, [r5, #2]
    ldrb  r1, [r5, #3]
    mov   r2, sp
    adds  r2, #5
    mov   r3, r7
    bl    0x{I2C_READ:x}
    mov   r6, r0
    ldr   r1, =0x40015070
    movs  r2, #0
busy:
    ldr   r3, [r1]
    lsls  r3, r3, #26
    bpl   idle
    adds  r2, #1
    lsrs  r3, r2, #16
    beq   busy
idle:
    mov   r1, sp
    strb  r2, [r1, #3]
    lsrs  r2, r2, #8
    strb  r2, [r1, #4]
    ldr   r0, [r4]
    bl    0x{GIVE:x}
    mov   r2, r7
    cmp   r6, #0
    beq   status
failed:
    movs  r2, #0xfe
    b     status
"""

# In the optical driver's task only.  The driver's own LED code goes back; forgotten once the chip has taken it.
LED_BACK = f"""
    push  {{r3, r4, r5, lr}}
    ldr   r4, =0x{STATE:x}
    ldrb  r0, [r4, #3]
    cmp   r0, #0
    beq   none
    mov   r1, sp
    strb  r0, [r1]
    movs  r0, #0x42
    movs  r2, #1
    bl    0x{BUS_WRITE:x}
    cmp   r0, #0
    bne   none
    strb  r0, [r4, #3]
    strb  r0, [r4, #8]
none:
    pop   {{r3, r4, r5, pc}}
"""

# Instead of the queue read's bl BUS_READ, as patch_r09_full.LIGHT_COPY (where the registers and the caller's stack are described),
# with a count of reads, the chip's slot registers in the header packet, and the LED code: a code in register 42 that is not the one
# written here last is the driver's own (its level loop steps it, before this read), kept for LED_BACK; the header then says the held code, which the frame was made with.
COPY = f"""
    push  {{r3, r4, r5, r6, r7, lr}}
    mov   r6, r1
    bl    0x{BUS_READ:x}
    str   r0, [sp]
    cmp   r0, #0
    bne   leave
    ldr   r5, =0x{STATE:x}
    ldrb  r0, [r5]
    cmp   r0, #0
    beq   over
    bl    0x{CONNECTED:x}
    cmp   r0, #0
    bne   on
    strb  r0, [r5]
over:
    bl    LED_BACK
leave:
    b     done
on:
    sub   sp, #16
    movs  r1, #0
    str   r1, [sp, #0]
    str   r1, [sp, #4]
    str   r1, [sp, #8]
    str   r1, [sp, #12]
    ldrb  r0, [r5]
    subs  r0, r0, #1
    strb  r0, [r5]
    ldrb  r0, [r5, #1]
    adds  r0, r0, #1
    strb  r0, [r5, #1]
    mov   r1, sp
    strb  r0, [r1, #3]
    strb  r7, [r1, #4]
    ldrb  r0, [r4, #4]
    strb  r0, [r1, #5]
    add   r2, sp, #40
    ldrb  r0, [r2, #0x14]
    strb  r0, [r1, #6]
    ldrb  r0, [r2, #0x18]
    strb  r0, [r1, #7]
    movs  r0, #0x40
    adds  r1, #8
    movs  r2, #7
    bl    0x{BUS_READ:x}
    ldrb  r0, [r5]
    cmp   r0, #0
    beq   release
    ldrb  r0, [r5, #2]
    cmp   r0, #0
    beq   release
    mov   r1, sp
    ldrb  r2, [r1, #10]
    cmp   r2, #0
    beq   room
    ldrb  r3, [r5, #8]
    cmp   r2, r3
    beq   hold
    strb  r2, [r5, #3]
    cmp   r3, #0
    beq   hold
    strb  r3, [r1, #10]
hold:
    strb  r0, [r5, #8]
    strb  r0, [r1]
    movs  r0, #0x42
    movs  r2, #1
    bl    0x{BUS_WRITE:x}
    b     room
release:
    bl    LED_BACK
room:
    ldr   r1, =0x{TX_RING:x}
    ldrh  r2, [r1]
    ldrh  r1, [r1, #2]
    subs  r1, r1, r2
    lsls  r1, r1, #25
    lsrs  r1, r1, #25
    cmp   r1, #{LIGHT_ROOM}
    bhs   full
    movs  r5, #0
    b     send
loop:
    movs  r0, #0
    str   r0, [sp, #0]
    str   r0, [sp, #4]
    str   r0, [sp, #8]
    str   r0, [sp, #12]
    subs  r2, r7, r5
    cmp   r2, #12
    bls   fits
    movs  r2, #12
fits:
    mov   r1, sp
    strb  r2, [r1, #2]
    adds  r0, r1, #3
    adds  r1, r6, r5
    adds  r5, r5, r2
    bl    0x{MEMCPY:x}
send:
    mov   r1, sp
    movs  r0, #0xa1
    strb  r0, [r1, #0]
    movs  r0, #0xc
    strb  r0, [r1, #1]
    mov   r0, sp
    movs  r1, #15
    bl    0x{CHECKSUM:x}
    mov   r1, sp
    strb  r0, [r1, #15]
    mov   r0, sp
    bl    0x{QUEUE_PACKET:x}
    cmp   r5, r7
    blo   loop
full:
    add   sp, #16
done:
    pop   {{r0, r4, r5, r6, r7, pc}}
"""

# Instead of the chip stop's first bl CHIP_WORK (r0 = 2): every end of a measurement ends the copy and the held LED code.
STOP = f"""
    push  {{r4, lr}}
    mov   r4, r0
    ldr   r1, =0x{STATE:x}
    movs  r0, #0
    strb  r0, [r1]
    strb  r0, [r1, #2]
    bl    LED_BACK
    mov   r0, r4
    bl    0x{CHIP_WORK:x}
    pop   {{r4, pc}}
"""

# Instead of a pad-wake handler in stock's table: the handler, and a count when it says that its pin was the one.
WAKE = """
    push  {{r4, lr}}
    bl    0x{handler:x}
    cmp   r0, #0
    beq   other
    ldr   r1, =0x{counter:x}
    ldrh  r2, [r1]
    adds  r2, r2, #1
    strh  r2, [r1]
other:
    pop   {{r4, pc}}
"""


def patch(stock: bytes) -> bytes:
    img = bytearray(patch_r09.patch(stock))
    assert img.count(b"ca0001") == 4 and len(TAG) == len(STOCK_TAG)
    img[:] = img.replace(b"ca0001", TAG)
    off = lambda addr: addr - BASE + WRAP
    hooks = {}                          # site -> (stock bytes, new bytes), for the report and the test

    def append(code: bytes) -> int:
        new_addr = BASE + len(img) - WRAP
        img.extend(code)
        while len(img) % 4: img.append(0xFF)
        return new_addr

    def compile_at_end(src: str) -> int: return append(asm(src, BASE + len(img) - WRAP))

    def put(site: int, new: bytes, expect: bytes) -> None:
        assert stock[off(site):off(site) + 4] == expect, f"{site:#x} does not hold the expected bytes"
        hooks[site] = (expect, new)
        img[off(site):off(site) + 4] = new

    word = lambda v: struct.pack("<I", v)
    call = lambda site, to: asm(f"bl 0x{to:x}", site)
    assert len(img) % 4 == 0
    table = append(struct.pack(f"<{2 * len(WORDS) + 1}I", *(a for r in WORDS for a in r), 0))
    ca0001 = BASE + len(stock) - WRAP                   # patch_r09's own code: a1 10, a1 12 and stock's a1 ff
    put(UNKNOWN_SUB, call(UNKNOWN_SUB, compile_at_end(CMD.replace("=TABLE", f"=0x{table:x}").replace("=CA0001", f"=0x{ca0001 | 1:x}"))), UNKNOWN_CODE)
    led_back = f"0x{compile_at_end(LED_BACK):x}"
    put(FIFO_READ_CALL, call(FIFO_READ_CALL, compile_at_end(COPY.replace("LED_BACK", led_back))), call(FIFO_READ_CALL, BUS_READ))
    put(CHIP_STOP_CALL, call(CHIP_STOP_CALL, compile_at_end(STOP.replace("LED_BACK", led_back))), call(CHIP_STOP_CALL, CHIP_WORK))
    for i, (site, handler) in enumerate(WAKE_SITES.items()):
        put(site, word(compile_at_end(WAKE.format(handler=handler, counter=WAKES + 2 * i)) | 1), word(handler | 1))
    put(BSS_LEN, word(CRASH - BSS), word(BSS_STOCK))        # the startup's zero-fill takes STATE in, ends as ca0002's
    assert len(img) <= MAX_FILE
    patch.hooks = hooks
    return seal(img)


if __name__ == "__main__":
    src = Path(sys.argv[1]) if len(sys.argv) > 1 else HERE / "firmware" / "RT09_3.10.22_260420" / "RT09_3.10.22_260420.bin"
    dst = Path(sys.argv[2]) if len(sys.argv) > 2 else HERE / "firmware" / f"RT09_3.10.22_{TAG.decode()}.bin"
    stock = src.read_bytes()
    out = patch(stock)
    dst.write_bytes(out)
    print(f"wrote {dst} ({len(out)} bytes, {len(out) - len(stock)} added, sha256 {hashlib.sha256(out).hexdigest()})")
    for site, (old, new) in sorted(patch.hooks.items()): print(f"  {site:#x}: {old.hex()} -> {new.hex()}")
