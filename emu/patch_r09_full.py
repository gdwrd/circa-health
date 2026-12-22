"""Builds the patched Colmi R09 update files from stock RT09_3.10.22_260420: tags RT09_3.10.22_ca0002 .. _ca0005.

ca0002 (no flash write, no optical hook): what ca0001 has (a1 10 memory read, a1 12 AON read) plus, ported from the RY02 set (patch_fw.py, where each is described):

  FW16  crash record: boot counter and HardFault hook (BOOT at main's os_sched_start call), the reset callback (RESET_SEEN
        in SystemInit's literal), a1 11 (the record, 6 packets; a1 11 01 wipes it) and a1 13 (the fault selector).
  FW1   every accelerometer sample while the raw-stream mode byte is not 0, numbered (FW12).  The packet is  a1 14 nn ..
        here, not a1 05: the stock R09 sends an a1 05 packet of its own.
  FW4   motion-only stream: a1 15 on, a1 16 off (the stock R09 has a1 07 / a1 08 commands), each echoed; the "still"
        veto; off by itself when the phone has left (FW11).
  FW6   double tap: a1 09 <count>.

ca0003 = ca0002 plus the RY02's motion log, the first image that writes flash:

  FW8   a record a minute (the batch hook's sums, closed at qc_app's clock step), stored in flash 0x87E000..0x880000 (two
        sectors, 32 pages of 62 records; 0x87D000, the RY02's first sector, is the stock R09's temperature history),
        a1 0d / a1 0e as on the RY02.  Not on the RY02: the first store after a boot reads the whole area (CHECK) and
        writes only if every page is blank or one of ours; otherwise the log stops (state 1 in a1 0e) and nothing is
        written or erased until the phone sends  a1 0e "WIPE"  (a1 0e 57 49 50 45), which erases both sectors.

ca0004 = ca0003 plus the optical patches (docs/FIRMWARE-R09.md section 8), no new flash write:

  FW7a  light copy: a1 0a on, a1 0b off, each echoed; while on, every read of the optical chip's queue goes to the phone
        as  a1 0c 00 <read number> <bytes> <samples a frame> <light slots> <extras>  and then  a1 0c <n> <n bytes>
        packets.  Off by itself at every chip stop and when the phone has left; a read is skipped whole (its number is
        still used) while LIGHT_ROOM packets wait.
  FW15b wear state: a1 0f answers  a1 0f <state> <clock 4 LE>  as on the RY02 (0 unknown, 1 worn, 2 not worn; the clock
        at the last change).
  FW17  not ported: the R09 has no such race (section 8).

ca0005 = ca0004 plus "honest values" (docs/FIRMWARE-R09.md section 10), no new command, RAM or flash write: what is stored
and sent is what was measured.

  pulse  the 5-minute log (command 15) holds the algorithm's value, 1..220: no random 40..49 under 40, no random 95..104
         over 120; nothing found stores nothing.  The 69 replies carry it too, and a 0 stays 0 (no 95..98).
  temp   the half-hour byte (bc 25) and the live byte (69 0b, 69 0c, 73 27) are the sensor's tenths of a degree - 200,
         kept in 1..255: no squeeze, no +1.0.  No reading by second 50 ends the measurement with nothing stored (no random
         36.0 / 36.1); 69 0b sends a reading under 35.0 as it is.

The code up to FAULT_SPIN is the same in all (two routines before it are reassembled in place for ca0003 and ca0004, same
length), so one address decodes the watchdog latch for every R09 build.

The assembly is the RY02 builder's own text: its sources are imported and every
address in them is translated (MOVED, patch RAM by a fixed distance; an address this file does not know stops the
build).  patch_fw.py's sources are f-strings filled in at import, so taking per-ring addresses there would mean
rewriting that file; this way it is not touched.  Ring-specific: CMD (the R09's a1 handler keeps the request in r5,
0 in r6, its state in r7), the packet number in FULL_ACCEL, ca0002's BOOT without the motion log's clear, the log's
area and page count, CHECK and WIPE.

Patch RAM keeps the RY02's layout, moved to the R09's free RAM 0x20E7E4..: TAP_STATE 8, SEQ 4, LIGHT 1 (ca0004),
FAULT_SEL 1, the light copy's read number 1 (ca0004), 1 spare, WEAR 8 (ca0004: state, reads seen, 2 spare, clock) are zero-filled by the startup (.bss length raised); CRASH 76 above the fill;
LOG 88 above it (ca0003; BOOT zeroes it).  Ends at 0x20E8A0, the heap starts at 0x20EC00.

The header's SHA-256 is recomputed and ctrl_flag stays 0x0981, as in patch_r09.py: the vendor's update path.

Usage: python patch_r09_full.py [stock.bin]      writes the images next to the others      (needs: pip install keystone-engine)
"""
import hashlib, re, struct, sys
from pathlib import Path

import patch_fw as ry
from patch_fw import HDR, WRAP, asm
from patch_r09 import BASE, DIGEST, MAX_FILE, REPLY, REPLY_CODE, STOCK_SHA256, STOCK_TAG, UNKNOWN_CODE, UNKNOWN_SUB, digest

HERE = Path(__file__).parent
VERSIONS = (2, 3, 4, 5)                 # build numbers (tags ca0002..), cumulative: 2 = ca0001 + crash record, full-rate
                                        # samples, motion-only, taps; 3 = 2 + the motion log; 4 = 3 + light copy, wear state;
                                        # 5 = 4 + honest values
SAMPLES, MOTION_ON, MOTION_OFF = 0x14, 0x15, 0x16      # a1 sub-types that differ from the RY02's 05, 07, 08
HOOK = 0x83244E                         # batch read 0x8321D8: its epilogue, the RY02's bytes (ry.EPILOGUE), same frame
RAW_MODE = 0x209CA5                     # the a1 handler's mode byte, [r7, #1]: 1, 4, 6 stock; MOTION_ONLY ours
CHECKSUM, QUEUE_PACKET, CONNECTED = 0x829E98, 0x82DBB0, 0x82CF6A
STILL_CALL, STILL_CHECK = 0x832E76, 0x833402
START_SAMPLING, READ_TICK = 0x20BDC1, 0x832C9E
SCHED_CALL = 0x8269B8                   # main(): bl os_sched_start
WDG_CB_LITERAL, STOCK_WDG_CB = 0x8267C0, 0x826506
BSS_LEN, BSS, BSS_STOCK = 0x826730, 0x20898C, 0x5D90   # startup's .bss length literal; the fill runs to 0x20E71C on stock
FAULT_SPIN = 0x847CEC                   # the fault hook's b ., in every build; ringprobe.py keeps a copy
CLOCK, CLOCK_CALL, CLOCK_STEP = 0x208BE0, 0x82731A, 0x8271B2            # FW8: as the RY02's (docs/FIRMWARE-R09.md)
FLASH_WRITE, FLASH_ERASE, TX_RING = 0x829598, 0x829550, 0x209E46
AREA, PAGES = 0x87E000, 32              # the log's two sectors; believed free, never read on a ring
WIPE_MAGIC = 0x45504957                 # "WIPE", the four bytes after a1 0e
TAP_STATE = 0x20E7E4                    # first free byte above the RAM-code overlay 0x20E71C..0x20E7E4
SHIFT = TAP_STATE - ry.TAP_STATE        # every patch RAM address keeps its RY02 offset
SEQ, FAULT_SEL, WEAR, CRASH, REC, LOG = (a + SHIFT for a in (ry.SEQ, ry.FAULT_SEL, ry.WEAR, ry.CRASH, ry.REC, ry.LOG))
LIGHT = ry.LIGHT + SHIFT                # ca0004: copy on; [LIGHT + 2] = number of the next queue read (FAULT_SEL is LIGHT + 1)
FIFO_READ_CALL, BUS_READ = 0x8378AA, 0x834C76      # the queue read 0x8377AC: its one bl of the chip's bus read (reg, buf, len)
CHIP_STOP_CALL, CHIP_WORK = 0x836CC6, 0x8382AE     # the chip stop 0x836CC2: its first bl (r0 = 2: register 7B = a5)
DETECT_CALL, DETECT = 0x8366D0, 0x836050           # the wear detector's one call: -> 0 no change / 1 not worn / 2 worn
WEAR_READS = 4                          # detector runs of one measurement before its unchanged state counts as seen
TEMP_SET_CALL, TEMP_SET = 0x835398, 0x834B32           # ca0005: the sample handler's bl set_temp(adjusted tenths) -> the byte
TEMP_RAW, TEMP_BYTE = 0x208580, 0x20C0F4                # the driver's reading, tenths of a degree (over 100 here); the stored / sent byte
HONEST = {  # ca0005, in place, 4 bytes each: site -> (stock, ours)
    0x834B96: ("bl 0x8267cc", "b 0x834b72\nnop"),                              # half-hour timer, second 50, no byte: random 36.0 / 36.1 -> stop, nothing stored
    0x82A17E: ("cmp r0, #0x96\nbhs 0x82a192", "cmp r0, #0x96\nb 0x82a192"),    # 69 0b: a byte under 35.0 -> random 36.0..36.9
    0x82A076: ("subs r0, #0x28\ncmp r0, #0xb5", "b 0x82a192\nnop"),            # 69 01: a pulse outside 40..220 -> 0
    0x82A1A4: ("bl 0x8267cc", "b 0x82a1ba\nnop"),                              # 69, every type but 0a / 0b: a value of 0 -> random 95..98
    0x8342E4: ("cmp r4, #0x28\nbge 0x8342f6", "b 0x834318\nnop"),              # HR log, awake: under 40 -> random 40..49; over 120, still -> 95..104
    0x8341F0: ("subs r1, #0x28\ncmp r1, #0xb4", "subs r1, #1\ncmp r1, #0xdb"), # HR log store: 40..220 only -> 1..220
    0x83426E: ("subs r5, #0x28\ncmp r5, #0xb5", "subs r5, #1\ncmp r5, #0xdc"), # command 15: slots outside 40..220 read as 0 -> outside 1..220 (blank flash is ff)
}
MOVED = {ry.RAW_MODE: RAW_MODE, ry.CHECKSUM: CHECKSUM, ry.QUEUE_PACKET: QUEUE_PACKET, ry.CONNECTED: CONNECTED,
         ry.REPLY | 1: REPLY | 1, ry.STILL_CHECK | 1: STILL_CHECK | 1, ry.STOCK_WDG_CB | 1: STOCK_WDG_CB | 1,
         ry.CLOCK: CLOCK, ry.CLOCK_STEP: CLOCK_STEP, ry.FLASH_WRITE: FLASH_WRITE, ry.FLASH_ERASE: FLASH_ERASE,
         ry.TX_RING: TX_RING, ry.AREA: AREA, ry.AREA + 8: AREA + 8}
# the same on both rings: ROM functions and ROM RAM, the readable ranges, magics and markers, the mrs encoding in FAULT_HOOK
SAME = {ry.MEMCPY, ry.SEQ_MAX, ry.ROM_END, ry.RAM_LO, ry.RAM_HI, ry.RAM_HI - 32, ry.FLASH_LO, ry.FLASH_HI, ry.AON_READ,
        ry.RESET_REASON_GET, ry.CURRENT_TCB, ry.HARDFAULT_SLOT, ry.OS_SCHED_START | 1, ry.BOOT_MAGIC, ry.REC_MAGIC,
        ry.BAD_FRAME, ry.UNREADABLE, 0xF3EF, 0x8109, ry.CLOCK_VALID}


def r09(src: str) -> str:
    """An RY02 source with every address turned into the R09's."""
    def addr(m: re.Match) -> str:
        v = int(m[0], 16)
        if ry.TAP_STATE <= v < ry.LOG + 88: v += SHIFT
        elif v in MOVED: v = MOVED[v]
        else: assert v < 0x1000 or v in SAME, f"RY02 address {v:#x} has no R09 value"
        return hex(v)
    return re.sub(r"0x[0-9a-fA-F]+", addr, src)


def once(src: str, old: str, new: str) -> str:
    assert src.count(old) == 1, old
    return src.replace(old, new)


FULL_ACCEL = once(ry.FULL_ACCEL, "movs  r0, #5\n", f"movs  r0, #0x{SAMPLES:x}\n")
BOOT = once(ry.BOOT, ry.BOOT[ry.BOOT.index(f"    ldr   r0, =0x{ry.LOG:x}"):ry.BOOT.index(f"    ldr   r3, =0x{ry.OS_SCHED_START | 1:x}")], "")   # ca0002: no motion log

# FW8 on 32 pages.  SCAN and STORE count the RY02's 48.
SCAN = once(once(ry.SCAN, "movs  r0, #47\n", f"movs  r0, #{PAGES - 1}\n"), "cmp   r6, #48\n", f"cmp   r6, #{PAGES}\n")
# STORE's first run after a boot asks CHECK before it scans: state 1 and no write unless the area is blank or ours.
STORE = once(once(ry.STORE, "cmp   r5, #48\n", f"cmp   r5, #{PAGES}\n"), "    mov   r0, sp\n    movs  r1, #0\n    bl    SCAN\n", """
    bl    CHECK
    cmp   r0, #0
    beq   clean
    movs  r0, #1
    strb  r0, [r4, #0xf]
    b     out
clean:
    mov   r0, sp
    movs  r1, #0
    bl    SCAN
""")

# -> r0 = 0 when every page of the area is blank (256 x 0xFF) or one of ours: marker 0x4D, then records with bit 15 clear
# (FW8b never sets it) and nothing but blank after the first blank slot; else 1.  Plain loads, r1-r3 clobbered.
CHECK = f"""
    push  {{r4, lr}}
    ldr   r2, =0x{AREA:x}
    ldr   r4, =0x{AREA + 256 * PAGES:x}
page:
    movs  r1, #0
    ldrb  r0, [r2]
    cmp   r0, #0x4d
    bne   blank
    movs  r1, #8
record:
    ldr   r3, [r2, r1]
    adds  r0, r3, #1
    beq   blank
    lsls  r3, r3, #16
    bmi   bad
    adds  r1, #4
    lsrs  r3, r1, #8
    beq   record
    b     next
blank:
    ldr   r3, [r2, r1]
    adds  r3, #1
    bne   bad
    adds  r1, #4
    lsrs  r3, r1, #8
    beq   blank
next:
    adds  r2, #255
    adds  r2, #1
    cmp   r2, r4
    blo   page
    movs  r0, #0
    pop   {{r4, pc}}
bad:
    movs  r0, #1
    pop   {{r4, pc}}
"""

# LOG_CMD's call before its scan: r0 = sub-type, r5 = the request's bytes 2..5.  a1 0e "WIPE" erases both sectors and
# makes the next store check and scan again; the reply is a1 0e's own, read after the erase.  qc_app's task, as STORE.
WIPE = f"""
    cmp   r0, #0xe
    bne   no
    ldr   r1, =0x{WIPE_MAGIC:x}
    cmp   r5, r1
    bne   no
    push  {{r4, lr}}
    ldr   r4, =0x{AREA:x}
    mov   r0, r4
    bl    0x{FLASH_ERASE:x}
    movs  r0, #1
    lsls  r0, r0, #12
    adds  r0, r0, r4
    bl    0x{FLASH_ERASE:x}
    ldr   r1, =0x{LOG + 0x4e:x}
    movs  r0, #0
    strh  r0, [r1]
    pop   {{r4, pc}}
no:
    bx    lr
"""

# CMD's "debug" target in ca0003 (sub-types 0d..13): a1 0f is not ours and leaves as CMD's "other" does (r7 was the
# handler's state); the RY02's LOG_CMD follows (0d, 0e; 10..13 on to DEBUG_CMD), with WIPE called before its scan.
LOG_GATE = f"""
    cmp   r0, #0xf
    bne   ours
    ldr   r7, =0x{RAW_MODE - 1:x}
    strb  r6, [r7, #1]
    strb  r6, [r7, #2]
    bx    lr
ours:
"""
LOG_CMD = once(ry.LOG_CMD, "    sub   sp, #20\n    mov   r0, sp\n", "    sub   sp, #20\n    bl    WIPE\n    mov   r0, sp\n")

# ca0004.  Instead of the queue read's bl BUS_READ: r0 = 0xFF, r1 = the buffer (0x80 bytes on the caller's stack), r2 = r7 =
# bytes (whole frames), r4 = the driver's device block ([4] = samples a frame), the caller's [sp + 0x14] / [sp + 0x18] =
# light slots / extra channels a frame.  The stock call first, its result returned; the copy only after a good read.
# Runs in the driver's task (hub), as the chip stop below.
LIGHT_COPY = f"""
    push  {{r3, r4, r5, r6, r7, lr}}
    mov   r6, r1
    bl    0x{BUS_READ:x}
    str   r0, [sp]
    cmp   r0, #0
    bne   done
    ldr   r5, =0x{LIGHT:x}
    ldrb  r0, [r5]
    cmp   r0, #0
    beq   done
    bl    0x{CONNECTED:x}
    cmp   r0, #0
    bne   on
    strb  r0, [r5]
    b     done
on:
    ldrb  r0, [r5, #2]
    adds  r1, r0, #1
    strb  r1, [r5, #2]
    ldr   r1, =0x{TX_RING:x}
    ldrh  r2, [r1]
    ldrh  r1, [r1, #2]
    subs  r1, r1, r2
    lsls  r1, r1, #25
    lsrs  r1, r1, #25
    cmp   r1, #{ry.LIGHT_ROOM}
    bhs   done
    sub   sp, #16
    movs  r1, #0
    str   r1, [sp, #0]
    str   r1, [sp, #4]
    str   r1, [sp, #8]
    str   r1, [sp, #12]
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
    bl    0x{ry.MEMCPY:x}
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
    add   sp, #16
done:
    pop   {{r0, r4, r5, r6, r7, pc}}
"""

# ca0004.  Instead of the chip stop's first bl CHIP_WORK (r0 = 2, kept; it takes r0 only): every measurement end goes
# through here, so the copy ends with it, and the next measurement's wear state starts unseen.
LIGHT_STOP = f"""
    ldr   r1, =0x{LIGHT:x}
    movs  r2, #0
    strb  r2, [r1]
    ldr   r1, =0x{WEAR:x}
    strb  r2, [r1, #1]
    ldr   r3, =0x{CHIP_WORK | 1:x}
    bx    r3
"""

# ca0004.  Instead of the one bl DETECT (r0 = the detector's state, [2] = 1 not worn / 2 worn; r1 = the device block).
# The detector answers only a change; its state is kept from the measurement before (worn after a boot).  So: a change
# counts at once, the unchanged state once WEAR_READS runs of this measurement left it standing.  WEAR: state (0 unknown,
# 1 worn, 2 not worn), runs seen, 2 spare, CLOCK at the last change of state.
WEAR_SEEN = f"""
    push  {{r4, lr}}
    mov   r4, r0
    bl    0x{DETECT:x}
    ldr   r2, =0x{WEAR:x}
    movs  r1, r0
    bne   decided
    ldrb  r3, [r2, #1]
    cmp   r3, #{WEAR_READS}
    bhs   seen
    adds  r3, r3, #1
    strb  r3, [r2, #1]
    b     out
seen:
    ldrb  r1, [r4, #2]
decided:
    subs  r3, r1, #1
    cmp   r3, #1
    bhi   out
    movs  r3, #3
    subs  r1, r3, r1
    ldrb  r3, [r2]
    cmp   r3, r1
    beq   out
    strb  r1, [r2]
    ldr   r3, =0x{CLOCK:x}
    ldr   r3, [r3]
    str   r3, [r2, #4]
out:
    pop   {{r4, pc}}
"""

# ca0004: CMD's "debug" target for sub-types 0a..13, entered as LOG_GATE (r0 = sub-type, r7 = r5 = the request, r6 = 0,
# sp = the zeroed reply).  0a / 0b / 0f are answered here, 0c leaves as CMD's "other" does, the rest goes to ca0003's code.
OPT_CMD = f"""
    cmp   r0, #0xa
    beq   light
    cmp   r0, #0xb
    beq   light
    cmp   r0, #0xf
    beq   wear
    cmp   r0, #0xc
    beq   other
    ldr   r3, =LOG_CMD
    bx    r3
other:
    ldr   r7, =0x{RAW_MODE - 1:x}
    strb  r6, [r7, #1]
    strb  r6, [r7, #2]
    bx    lr
wear:
    ldr   r1, =0x{WEAR:x}
    mov   r3, sp
    ldrb  r2, [r1]
    strb  r2, [r3, #2]
    ldr   r2, [r1, #4]
    strb  r2, [r3, #3]
    lsrs  r2, r2, #8
    strb  r2, [r3, #4]
    lsrs  r2, r2, #8
    strb  r2, [r3, #5]
    lsrs  r2, r2, #8
    strb  r2, [r3, #6]
    b     reply
light:
    ldr   r1, =0x{LIGHT:x}
    movs  r2, #0xb
    subs  r2, r2, r0
    strb  r2, [r1]
    strb  r6, [r1, #2]
reply:
    mov   r1, sp
    movs  r2, #0xa1
    strb  r2, [r1, #0]
    strb  r0, [r1, #1]
    ldr   r3, =0x{REPLY | 1:x}
    bx    r3
"""

# ca0005.  Instead of the sample handler's bl TEMP_SET (r0 = the reading after stock's squeeze / +1.0, not used here;
# TEMP_SET takes r0 only and clobbers r0-r2).  Stock reaches the call only with a reading over 10.0 C.
HONEST_TEMP = f"""
    ldr   r1, =0x{TEMP_RAW:x}
    ldr   r0, [r1]
    subs  r0, #200
    cmp   r0, #1
    bge   low
    movs  r0, #1
low:
    cmp   r0, #255
    ble   high
    movs  r0, #255
high:
    ldr   r1, =0x{TEMP_BYTE:x}
    strb  r0, [r1]
    bx    lr
"""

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


def patch(stock: bytes, version: int) -> bytes:
    assert version in VERSIONS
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
    tag = b"ca%04d" % version
    assert len(tag) == len(STOCK_TAG) and img.count(STOCK_TAG) == 4
    img[:] = img.replace(STOCK_TAG, tag)
    assert img[off(REPLY):off(REPLY) + 4] == REPLY_CODE
    scan = append(r09(ry.TAP_SCAN).replace("SEND_TAP", hex(append(r09(ry.SEND_TAP)))))                    # FW6
    accel = redirect(HOOK, ry.EPILOGUE, r09(FULL_ACCEL).replace("TAP_SCAN", hex(scan)))                         # FW1, FW12, FW11
    debug = hex(append(r09(ry.DEBUG_CMD)) | 1)                                                            # FW16
    cmd = redirect(UNKNOWN_SUB, UNKNOWN_CODE, CMD.replace("DEBUG_CMD", debug))                                # FW4
    redirect(STILL_CALL, asm(f"bl 0x{STILL_CHECK:x}", STILL_CALL), r09(ry.STILL_VETO))                    # FW4
    save = hex(append(r09(ry.SAVE)))
    spin = append(r09(ry.FAULT_HOOK))
    assert spin == FAULT_SPIN and img[off(spin):off(spin) + 4] == b"\xfe\xe7" * 2                         # b . twice
    boot = BOOT if version == 2 else ry.BOOT            # after FAULT_SPIN: its length is free
    redirect(SCHED_CALL, asm(f"bl 0x{ry.OS_SCHED_START:x}", SCHED_CALL), r09(boot).replace("FAULT_HOOK", hex(spin + 4 | 1)))
    put(WDG_CB_LITERAL, struct.pack("<I", STOCK_WDG_CB | 1), struct.pack("<I", append(r09(ry.RESET_SEEN).replace("SAVE", save)) | 1))
    if version >= 3:                                    # FW8, appended last and wired as patch_fw.py does
        def retarget(addr: int, old: str, new: str) -> None:
            """Code before FAULT_SPIN assembled again in place with another call target: the same length."""
            code = asm(new, addr)
            assert img[off(addr):off(addr) + len(code)] == asm(old, addr) and len(asm(old, addr)) == len(code)
            img[off(addr):off(addr) + len(code)] = code
        isqrt = hex(append(ry.ISQRT))
        log_scan = hex(append(r09(ry.LOG_SCAN).replace("ISQRT", isqrt)))
        scans = hex(append(ry.SCANS.replace("TAP_SCAN", hex(scan)).replace("LOG_SCAN", log_scan)))
        retarget(accel, r09(FULL_ACCEL).replace("TAP_SCAN", hex(scan)), r09(FULL_ACCEL).replace("TAP_SCAN", scans))
        page_info = hex(append(r09(ry.PAGE_INFO)))
        scan_log = hex(append(SCAN.replace("PAGE_INFO", page_info)))
        store = hex(append(r09(STORE).replace("CHECK", hex(append(CHECK))).replace("SCAN", scan_log)))
        redirect(CLOCK_CALL, asm(f"bl 0x{CLOCK_STEP:x}", CLOCK_CALL), r09(ry.CLOSER).replace("ISQRT", isqrt).replace("STORE", store))
        log_cmd = append(LOG_GATE + r09(LOG_CMD).replace("WIPE", hex(append(WIPE))).replace("DEBUG_CMD", debug)
                         .replace("SCAN", scan_log).replace("PAGE_INFO", page_info))
        cmd3 = once(CMD, "cmp   r0, #0x10\n    blo   other", "cmp   r0, #0xd\n    blo   other").replace("DEBUG_CMD", hex(log_cmd | 1))
        retarget(cmd, CMD.replace("DEBUG_CMD", debug), cmd3)
    if version >= 4:                                    # FW7a, FW15b: three calls and the command gate, appended last
        redirect(FIFO_READ_CALL, asm(f"bl 0x{BUS_READ:x}", FIFO_READ_CALL), LIGHT_COPY)
        redirect(CHIP_STOP_CALL, asm(f"bl 0x{CHIP_WORK:x}", CHIP_STOP_CALL), LIGHT_STOP)
        redirect(DETECT_CALL, asm(f"bl 0x{DETECT:x}", DETECT_CALL), WEAR_SEEN)
        opt = append(OPT_CMD.replace("LOG_CMD", hex(log_cmd | 1)))
        retarget(cmd, cmd3, once(CMD, "cmp   r0, #0x10\n    blo   other", "cmp   r0, #0xa\n    blo   other").replace("DEBUG_CMD", hex(opt | 1)))
    if version >= 5:                                    # honest values: one call and seven edits in place
        redirect(TEMP_SET_CALL, asm(f"bl 0x{TEMP_SET:x}", TEMP_SET_CALL), HONEST_TEMP)
        for site, (old, new) in HONEST.items(): put(site, asm(old, site), asm(new, site))
    # the startup's zero-fill runs on over the overlay's place (copied in afterwards) and TAP_STATE .. WEAR; CRASH stays
    assert TAP_STATE == BSS + BSS_STOCK + 200 and CRASH == WEAR + 8 and REC + 60 <= LOG and LOG + 88 <= 0x20EC00
    assert FAULT_SEL == LIGHT + 1 and WEAR == LIGHT + 4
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
    stock = src.read_bytes()
    for version in VERSIONS:
        dst = HERE / "firmware" / ("RT09_3.10.22_ca%04d.bin" % version)
        out = patch(stock, version)
        dst.write_bytes(out)
        print(f"wrote {dst} ({len(out)} bytes, {len(out) - len(stock)} added at {BASE + len(stock) - WRAP:#x}, "
              f"sha256 {hashlib.sha256(out).hexdigest()})")
        for site, (old, new) in sorted(patch.hooks.items()): print(f"  {site:#x}: {old.hex()} -> {new.hex()}")
        print(f"  FAULT_SPIN {patch.spin:#x}; patch RAM {TAP_STATE:#x}..{LOG + 88:#x}; ctrl_flag 0x0981 kept; "
              f"header sha256 {out[WRAP + DIGEST:WRAP + DIGEST + 32].hex()}")
