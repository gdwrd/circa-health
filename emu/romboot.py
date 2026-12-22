"""Shows a firmware file to the ring's real boot code: runs the mask ROM's own steps from a reset to the app's first
instruction (firmware/rom_rtl8762.bin) on a 512 KB R09 flash image: count and copy a staged update, check and run the
secure boot image, check the app, call its entry.  Stands alone on unicorn: none of ringemu.py's models is in it.
Background and addresses: docs/newfw/NF5-update-safety.md sections 2 and 9.

Runs for real: .data / .bss setup (0x8D52, 0x8D68), then 0x4D40 (config block, count 0x4C2C, header and integrity checks
0x4BD4, copy 0x3F07E, secure boot image) and, if that did not reset, 0x4B60(0x2793) up to the call of the entry (0x4BD0).

Everything below is NOT the ROM.  Each line is a place where this harness can be wrong about the ring:

  Address            Stand-in                                             Why
  0x5A06 log_direct, 0x5AA8 log_buffer, 0x5F06 trace_binary: return 0     log UART
  0x87EE             block-protect lift: returns                          flash status register over SPI, not modelled
  0x9FCE flash_erase one 4 KB sector set to FF                            SPI controller commands
  0xA60C flash read  copies from the flash image                          SPI controller, DMA
  0x5082             decrypts an image's RAM part (ROM patch): "ok"       the key is in no dump; the patch is not run
  0x29C              WDG_SystemReset: ends this boot, the next one starts at the top
  RAM 0x20122C       flash part number 7, as in the ring's RAM dump       flash detection (0x36F8) is SPI
  RAM 0x202CC8, 64 B eFuse copy: all FF                                   eFuse controller; the byte this path uses, 0x202D03,
                                                                          is FF in the ring's RAM dump too
  0x40000000, 0xE0000000  plain memory reading 0                          registers; no interrupts, no watchdog
  Skipped: wake check, strap pin, clock / power / flash set-up before 0x4D40, the ROM patch (0x4B60(0x2792)) between
  0x4D40 and the app, and all of the app itself.

Flash writes are the ROM's own stores to the uncached window 0x18xxxxxx.  A store that would turn a 0 bit into a 1 stops the
run with an error.  A power cut in operation N leaves: an erase with a random half of the sector's bytes erased, a store with
only its low half programmed.  Half-charged cells and wear are not modelled.

  python romboot.py                                  the ring's dump as it is
  python romboot.py --staged NEW.bin                 as after an update: NEW in the temp area, marked ready
  python romboot.py --app NEW.bin                    NEW already in the app slot
  python romboot.py --staged NEW.bin --cut 100 --cut 5000    power fails at flash operation 100, then at 5000 of the next boot
"""
import argparse, ctypes, dataclasses, pathlib, random, struct
from unicorn import Uc, UC_ARCH_ARM, UC_MODE_THUMB, UC_HOOK_CODE, UC_HOOK_MEM_WRITE, UC_PROT_ALL, UC_PROT_READ, UC_PROT_EXEC
from unicorn.arm_const import (UC_CPU_ARM_CORTEX_M0, UC_ARM_REG_PC, UC_ARM_REG_LR, UC_ARM_REG_SP, UC_ARM_REG_R0, UC_ARM_REG_R1,
                               UC_ARM_REG_R2, UC_ARM_REG_R4, UC_ARM_REG_R5, UC_ARM_REG_R6)

FIRMWARE = pathlib.Path(__file__).resolve().parent / "firmware"
ROM_FILE, FLASH_FILE = FIRMWARE / "rom_rtl8762.bin", FIRMWARE / "flash_r09.bin"
FLASH, FLASH_SIZE, UNCACHED = 0x800000, 0x80000, 0x1000000
APP, TEMP, SLOT = 0x826000, 0x84E000, 0x24000       # R09 image table and config block; only place() uses them, the ROM reads its own
WRAPPER, WRAPPER_SIZE = bytes.fromhex("e5c3bd81"), 0x50
APP_ID, RET = 0x2793, 0x23FFF0                      # RET: unused RAM, the harness's return address
CODES = {0x10: "blank", 0x11: "ic_type", 0x12: "image table magic", 0x13: "not ready", 0x14: "image id", 0x15: "chip UUID",
         0x16: "integrity", 0x17: "not loaded", 0x18: "no slot", 0x19: "size"}      # what the ROM stores at 0x4C7A
# 0x3F162's reasons for not copying; the first three are 0x3EFAC's, which it reports as one
COPY_CODES = {0x147: "size", 0x159: "header verify", 0x167: "payload verify", 0x184: "flags", 0x18D: "image id", 0x195: "no slot"}


@dataclasses.dataclass
class Boot:
    flash: bytes                # after the boot
    entry: int | None = None    # address the ROM would call, None: the app is not started
    refused: str | None = None  # the check that stopped the app
    copied: list = dataclasses.field(default_factory=list)      # image ids the ROM installed from the temp area
    staged: str | None = None   # why the first staged image was left alone, in the last boot that looked
    ops: list = dataclasses.field(default_factory=list)         # ("erase" | "write", address, length), adjoining stores merged
    steps: int = 0              # flash operations: erases + single stores
    resets: int = 0             # resets the ROM asked for
    cuts: int = 0               # power cuts that happened


def body(data):
    """The image inside a Colmi update file (or the image itself)."""
    return bytes(data[WRAPPER_SIZE:] if data[:4] == WRAPPER else data)


def ready(image):
    """The image with "not ready" cleared, as the updater leaves it."""
    return image[:2] + bytes([image[2] & 0x7F]) + image[3:]


def place(flash, app=None, staged=None):
    """A copy of the flash with images written byte for byte (use body / ready first); the rest of their area is blank."""
    flash = bytearray(flash)
    for base, image in ((APP, app), (TEMP, staged)):
        if image is not None:
            if len(image) > SLOT: raise ValueError(f"image of {len(image):#x} bytes, the area holds {SLOT:#x}")
            flash[base - FLASH:base - FLASH + SLOT] = image.ljust(SLOT, b"\xff")
    return bytes(flash)


def boot(flash, cuts=(), rom=None):
    """Power on and follow the ROM until it calls the app or gives up.  cuts: per power-on, the flash operation (from 1)
    in which the power fails; after the last one it stays on."""
    rom = rom or ROM_FILE.read_bytes()
    if len(flash) != FLASH_SIZE: raise ValueError(f"flash image is {len(flash):#x} bytes, not {FLASH_SIZE:#x}")
    out, cuts = Boot(bytes(flash)), list(cuts)
    for _ in range(10 + len(cuts)):
        if _power_on(out, rom, cuts.pop(0) if cuts else None): return out
    raise RuntimeError("the ROM keeps resetting")


def _power_on(out, rom, cut):
    """One run from reset; True when it ended at the app's entry or with no app."""
    uc = Uc(UC_ARCH_ARM, UC_MODE_THUMB)
    uc.ctl_set_cpu_model(UC_CPU_ARM_CORTEX_M0)
    for base, size in ((0, 0x100000), (0x200000, 0x40000), (0x40000000, 0x100000), (0xE0000000, 0x100000)): uc.mem_map(base, size)
    uc.mem_write(0, rom)
    buf = (ctypes.c_ubyte * FLASH_SIZE).from_buffer_copy(out.flash)       # one memory behind both windows
    uc.mem_map_ptr(FLASH, FLASH_SIZE, UC_PROT_READ | UC_PROT_EXEC, ctypes.addressof(buf))
    uc.mem_map_ptr(FLASH + UNCACHED, FLASH_SIZE, UC_PROT_ALL, ctypes.addressof(buf))
    reg = uc.reg_read
    end, bad, torn, steps, counting, copy_code = None, [], None, 0, False, 0

    def stop(why):
        nonlocal end
        end = why
        uc.emu_stop()

    def op(kind, addr, size):
        """Counts a flash operation; True when the power fails in it."""
        nonlocal steps
        steps += 1
        last = out.ops[-1] if out.ops else (None, 0, 0)
        if kind == last[0] == "write" and last[1] + last[2] == addr: out.ops[-1] = (kind, last[1], last[2] + size)
        else: out.ops.append((kind, addr, size))
        return steps == cut

    def store(uc, _access, addr, size, value, _):
        nonlocal torn
        if end: return bad.append(f"store to {addr:#x} after the end")
        off, new = addr - FLASH - UNCACHED, value & (1 << 8 * size) - 1
        old = int.from_bytes(buf[off:off + size], "little")
        if new & ~old: bad.append(f"store of {new:#x} over {old:#x} at {addr:#x}: 0 -> 1")
        if op("write", addr - UNCACHED, size):
            torn = off, (old & (new | -1 << 4 * size) & (1 << 8 * size) - 1).to_bytes(size, "little")
            stop("cut")
    uc.hook_add(UC_HOOK_MEM_WRITE, store, begin=FLASH + UNCACHED, end=FLASH + UNCACHED + FLASH_SIZE - 1)

    def erase():
        off = (reg(UC_ARM_REG_R1) & ~UNCACHED) - FLASH & ~0xFFF
        if reg(UC_ARM_REG_R0) != 2 or not 0 <= off < FLASH_SIZE: raise RuntimeError(f"erase kind {reg(UC_ARM_REG_R0)} at {off + FLASH:#x}")
        half = op("erase", FLASH + off, 0x1000)
        gone = random.Random(cut).sample(range(0x1000), 0x800) if half else range(0x1000)
        for i in gone: buf[off + i] = 0xFF
        if half: stop("cut")
        return 1

    def read():
        off, n = (reg(UC_ARM_REG_R0) & ~UNCACHED) - FLASH, reg(UC_ARM_REG_R1)
        if not 0 <= off <= FLASH_SIZE - n: raise RuntimeError(f"flash read outside the chip: {off + FLASH:#x}")
        uc.mem_write(reg(UC_ARM_REG_R2), bytes(buf[off:off + n]))
        return 1

    def reset():
        out.resets += 1
        stop("reset")

    zero, one = (lambda: 0), (lambda: 1)
    for addr, fn in {0x5A06: zero, 0x5AA8: zero, 0x5F06: zero, 0x87EE: zero, 0x9FCE: erase, 0xA60C: read, 0x5082: one, 0x29C: reset}.items():
        def standin(uc, _addr, _size, fn):
            r = fn()
            if not end:
                uc.reg_write(UC_ARM_REG_R0, r)
                uc.reg_write(UC_ARM_REG_PC, reg(UC_ARM_REG_LR))
        uc.hook_add(UC_HOOK_CODE, standin, fn, begin=addr, end=addr)

    # The rest only watches.  Count step: r5 = images accepted so far, so r5 == 0 is the first (usually only) staged image.
    def watch(uc, addr, _size, _):
        nonlocal counting, copy_code
        first = reg(UC_ARM_REG_R5) == 0
        if addr == 0x4C10: counting = first; out.staged = "obsolete" if first else out.staged       # bit 8 is looked at first,
        elif addr == 0x4C18 and counting: out.staged = "not ready"                                  # then bit 7,
        elif addr == 0x4C1C and counting: out.staged = None                                         # then the header, by 0x4C7A
        elif addr == 0x4C7A and counting: out.staged = CODES.get(reg(UC_ARM_REG_R1), hex(reg(UC_ARM_REG_R1)))
        elif addr == 0x4BF2: counting = False
        elif addr == 0x3F1A2: copy_code = reg(UC_ARM_REG_R0)          # the copy's own result, 0 = done
        elif addr == 0x3F1C0:                               # the copy of one image is over: r6 = done, r4 = code, r5 = staged image
            if reg(UC_ARM_REG_R6): out.copied.append(struct.unpack("<H", uc.mem_read(reg(UC_ARM_REG_R5) + 4, 2))[0])
            else:
                code = copy_code or reg(UC_ARM_REG_R4)
                out.staged = COPY_CODES.get(code, hex(code))
            copy_code = 0
        elif addr == 0x4BD0 and reg(UC_ARM_REG_R4) == APP_ID:
            out.entry = reg(UC_ARM_REG_R0) & ~1
            stop("entry")
    for addr in (0x4C10, 0x4C18, 0x4C1C, 0x4C7A, 0x4BF2, 0x3F1A2, 0x3F1C0, 0x4BD0): uc.hook_add(UC_HOOK_CODE, watch, begin=addr, end=addr)

    def call(fn, arg=0):
        uc.reg_write(UC_ARM_REG_SP, struct.unpack("<I", rom[:4])[0])
        uc.reg_write(UC_ARM_REG_R0, arg)
        uc.reg_write(UC_ARM_REG_LR, RET | 1)
        uc.emu_start(fn | 1, RET, timeout=120_000_000)
        if not end and reg(UC_ARM_REG_PC) != RET: raise RuntimeError(f"the ROM hangs at {reg(UC_ARM_REG_PC):#x}")

    for init in (0x8D52, 0x8D68): call(init)
    uc.mem_write(0x20122C, b"\x07")
    uc.mem_write(0x202CC8, b"\xff" * 64)
    call(0x4D40)
    if not end: call(0x4B60, APP_ID)
    if torn: buf[torn[0]:torn[0] + len(torn[1])] = torn[1]
    out.flash = bytes(buf)
    out.steps += steps
    if bad: raise RuntimeError("; ".join(bad[:3]))
    if end == "cut": out.cuts += 1
    if end is None:                                         # 0x4B60 came back without calling: its reason is where 0x4C7A put it
        table, app = uc.mem_read(0x200060, 1)[0], uc.mem_read(0x200063, 1)[0]
        out.refused = f"image table: {CODES.get(table, hex(table))}" if table else CODES.get(app, hex(app))
    return end in (None, "entry")


def main():
    p = argparse.ArgumentParser(description="Show a firmware file to the RTL8762E mask ROM's boot code, on an R09 flash image.")
    p.add_argument("--flash", type=pathlib.Path, default=FLASH_FILE, help="512 KB flash image (default: the ring's dump)")
    p.add_argument("--app", type=pathlib.Path, help="put this image or Colmi update file in the app slot")
    p.add_argument("--staged", type=pathlib.Path, help="put this one in the temp area, as an updater does")
    p.add_argument("--as-is", action="store_true", help='keep the files\' "not ready" flag (default: cleared, as after a passed update)')
    p.add_argument("--cut", type=int, action="append", default=[], metavar="N", help="power fails in flash operation N; repeat for the next power-on")
    p.add_argument("--save", type=pathlib.Path, help="write the resulting flash image here")
    a = p.parse_args()
    load = lambda f: f and (body if a.as_is else lambda d: ready(body(d)))(f.read_bytes())
    b = boot(place(a.flash.read_bytes(), load(a.app), load(a.staged)), a.cut)
    print("staged image:", "copied, id " + ", ".join(map(hex, b.copied)) if b.copied else f"left alone ({b.staged})")
    print("app:", f"started at {b.entry:#x}" if b.entry else f"NOT STARTED ({b.refused})")
    if b.entry and not APP <= b.entry < APP + SLOT: print(f"WARNING: that is outside the app slot {APP:#x}..{APP + SLOT:#x}: a dead ring")
    print(f"flash: {b.steps} operations, {b.resets} resets by the ROM, {b.cuts} power cuts")
    for kind, addr, size in b.ops: print(f"  {kind} {addr:#x} {size:#x}")
    if a.save: a.save.write_bytes(b.flash)
    return 0 if b.entry and APP <= b.entry < APP + SLOT else 1


if __name__ == "__main__":
    raise SystemExit(main())
