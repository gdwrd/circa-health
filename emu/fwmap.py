"""Firmware map RY02 3.00.33 <-> RT09 3.10.22 (R09-10): where everything emu/patch_fw.py uses lives in the R09 image.
Prints the tables of docs/FIRMWARE-R09.md.  Static: reads the two stock images, runs nothing.

Method: both images are split into functions at every bl target.  A function is normalised (bl targets inside the image
and flash / RAM literal values masked; ROM calls and other constants kept).  Functions whose normalised code is equal and
unique in both images are matched (exact); matches spread to callees by call order, then to the best-scoring function
between two matched neighbours (anchor, difflib ratio >= 0.6).  An address inside a matched function maps through the
instruction alignment.  What that cannot find is in ROWS with the bytes that must be at the R09 address (hand).

Usage: python emu/fwmap.py
"""
import bisect, hashlib, struct
from collections import defaultdict
from difflib import SequenceMatcher
from pathlib import Path

HERE = Path(__file__).parent
WRAP = 0x50
RY_SHA = "3eaad32f25a1734b93b63b86c6a0032c3444b68e7027faf3724bd5148dd4dbcd"
R9_SHA = "5e85bb1a2fc0c4d2f25dd7ef8927bf00b17d15c78b60851f0183fe0aa4d71d2e"


class Img:
    def __init__(self, path, base, sha):
        self.raw, self.base = path.read_bytes(), base
        assert hashlib.sha256(self.raw).hexdigest() == sha, f"not the stock {path.name}"
        self.end = base + len(self.raw) - WRAP

    def b(self, a, n=4): return self.raw[a - self.base + WRAP:a - self.base + WRAP + n]
    def u16(self, a): return struct.unpack("<H", self.b(a, 2))[0]
    def u32(self, a): return struct.unpack("<I", self.b(a, 4))[0]
    def has(self, a): return self.base + 0x400 <= a < self.end

    def bl(self, a):
        """Target of a bl at a, else None."""
        h, l = self.u16(a), self.u16(a + 2)
        if h & 0xF800 != 0xF000 or l & 0xD000 != 0xD000: return None
        s = h >> 10 & 1
        off = s << 24 | (1 - (l >> 13 & 1 ^ s)) << 23 | (1 - (l >> 11 & 1 ^ s)) << 22 | (h & 0x3FF) << 12 | (l & 0x7FF) << 1
        return a + 4 + off - (s << 25)

    def funcs(self):
        """{start: (tokens, bl targets, instruction addresses)} for every bl target in the image."""
        starts = sorted({t for a in range(self.base + 0x400, self.end - 4, 2) if (t := self.bl(a)) is not None and self.has(t)})
        out = {}
        for f, end in zip(starts, starts[1:] + [self.end]):
            toks, bls, addrs, pool, a = [], [], [], set(), f
            while a < end - 1:
                if a in pool:                               # literal pool word: loads only reach forward
                    a += 4; continue
                h, t = self.u16(a), self.bl(a) if a + 4 <= end else None
                addrs.append(a)
                if t is not None:
                    toks.append("bl" if self.has(t) else f"bl{t:x}"); bls.append(t); a += 4; continue
                if h & 0xF800 == 0x4800:                    # ldr rX, [pc, #n]
                    lit = ((a + 4) & ~3) + (h & 0xFF) * 4
                    pool.add(lit)
                    v = self.u32(lit) if lit + 4 <= self.end else 0
                    toks.append(f"ldr{h >> 8 & 7}=" + ("F" if self.has(v & ~1) else "R" if 0x200000 <= v < 0x220000 else f"{v:x}"))
                else:
                    toks.append(f"{h:04x}")
                a += 2
            out[f] = (tuple(toks), bls, addrs)
        return out


RY = Img(HERE / "firmware" / "RY02_3.00.33_250117.bin", 0x824000, RY_SHA)
R9 = Img(HERE / "firmware" / "RT09_3.10.22_260420" / "RT09_3.10.22_260420.bin", 0x826000, R9_SHA)
A, B = RY.funcs(), R9.funcs()
SA, SB = sorted(A), sorted(B)
blocks = lambda f, g: SequenceMatcher(None, A[f][0], B[g][0], autojunk=False).get_matching_blocks()
ratio = lambda f, g: SequenceMatcher(None, A[f][0], B[g][0], autojunk=False).ratio()


def match():
    """{RY function: R09 function}."""
    ha, hb = defaultdict(list), defaultdict(list)
    for f in SA: ha[A[f][0]].append(f)
    for g in SB: hb[B[g][0]].append(g)
    m = {fs[0]: hb[t][0] for t, fs in ha.items() if len(fs) == 1 and len(hb.get(t, ())) == 1}
    used = set(m.values())
    added = True
    while added:
        added = False
        for f, g in list(m.items()):                        # callees, by position in the aligned code
            ka = {i: k for k, i in enumerate(i for i, t in enumerate(A[f][0]) if t.startswith("bl"))}
            kb = {i: k for k, i in enumerate(i for i, t in enumerate(B[g][0]) if t.startswith("bl"))}
            for x, y, n in blocks(f, g):
                for d in range(n):
                    if A[f][0][x + d] == "bl":
                        p, q = A[f][1][ka[x + d]], B[g][1][kb[y + d]]
                        if p in A and q in B and p not in m and q not in used:
                            m[p] = q; used.add(q); added = True
        mk = sorted(m)
        for f in SA:                                        # the most similar function between two matched neighbours
            if f in m or len(A[f][0]) < 6: continue
            i = bisect.bisect(mk, f)
            lo, hi = m[mk[i - 1]] if i else SB[0], m[mk[i]] if i < len(mk) else SB[-1] + 1
            best = max(((ratio(f, g), g) for g in SB[bisect.bisect_left(SB, lo):bisect.bisect_left(SB, hi)] if g not in used), default=(0, 0))
            if best[0] >= 0.6:
                m[f] = best[1]; used.add(best[1]); added = True
    return m


M = match()


def to_r09(a):
    """RY code address -> (R09 address or None, how)."""
    f = SA[bisect.bisect(SA, a) - 1]
    if f not in M or a not in A[f][2]: return None, "no match"
    g, i = M[f], A[f][2].index(a)
    how = "exact" if A[f][0] == B[g][0] else f"anchor {ratio(f, g):.2f}"
    return next((B[g][2][y + i - x] for x, y, n in blocks(f, g) if x <= i < x + n), None), how


EMU = "emulator"    # the R09 address was executed (or the RAM value seen) in a read-only run of the stock R09 image, see the doc
SAME, SHAPE, NEW, GONE = "same code", "same shape, registers or offsets differ", "rewritten", "not present"
# (name, RY address, R09 address, verdict, how, confidence, R09 bytes to check as (address, hex), note).
# verdict None = matched by this script (the R09 address is then asserted, not trusted).  Otherwise found by hand: the
# bytes are what the note relies on.  R09 address None = no counterpart.
ROWS = [
    ("first-level command dispatcher", 0x8286DA, 0x82B616, NEW, "hand", "high", (0x82B616, "10b50446"), "emu/R09-optical.md section 4; compare chain on the command byte"),
    ("default reply", 0x827F66, 0x82A98E, None, "", "", None, ""),
    ("deferral to qc_app", 0x828070, 0x82AB6C, None, "", "", None, ""),
    ("second-level dispatcher", 0x829120, 0x82C300, NEW, "hand", "high", (0x827306, "04f0fbff"), "qc_app's loop calls it first, as RY 0x825258"),
    ("its call of the A1 handler", 0x829226, 0x82C40C, NEW, "hand + " + EMU, "high", (0x82C40C, "fbf728fe"), "the handler's only caller"),
    ("A1 handler", 0x825CE2, 0x828060, SHAPE, "hand", "high", (0x828060, "f0b589b0"), "frame 0x24 (RY 0x14); request in r5 (RY r7), 0 in r6 (RY r5), r7 = 0x209CA4 (RY r6 = mode byte); charging -> a1 ff"),
    ("UNKNOWN_SUB: a1 fall-through", 0x825D14, 0x8280A2, SHAPE, "hand + " + EMU, "high", (0x8280A2, "7e70be70"), "strb r6,[r7,#1] ; strb r6,[r7,#2]; r0 = sub-type, or the charging flag when charging; r1 = 0xFF"),
    ("REPLY: a1 reply tail", 0x825D20, 0x8280AE, SHAPE, "hand + " + EMU, "high", (0x8280AE, "0f216846"), "checksums and queues the 16 bytes at sp, then b 0x827F86 (add sp,#0x24 ; pop {r4-r7,pc})"),
    ("QUEUE_PACKET", 0x82A600, 0x82DBB0, None, EMU, "", None, ""),
    ("CONNECTED", 0x829B5E, 0x82CF6A, None, "", "", None, ""),
    ("CHECKSUM", 0x827714, 0x829E98, None, "", "", None, ""),
    ("sensor request on", 0x82F50A, 0x833C60, None, "", "", None, "posts message 0x195 (RY 0x17C); same bits 0x800 / 0x40"),
    ("sensor request off", 0x82F4F0, 0x833C46, None, "", "", None, "posts message 0x18D (RY 0x174)"),
    ("once-a-second raw packets", 0x825B24, 0x827DA6, SHAPE, "hand + " + EMU, "high", (0x8282F8, "a77d8200"), "the a1 handler's 1 s timer callback literal; also sends a stock a1 05 packet (0x827EFC)"),
    ("accelerometer batch read", 0x82DBBC, 0x8321D8, None, EMU, "", None, "297 instructions, 9 differ (struct offsets)"),
    ("HOOK: its epilogue", 0x82DE32, 0x83244E, None, EMU, "", None, "same frame: r4 = bytes, samples at sp+0x11"),
    ("READ_TICK", 0x82E63C, 0x832C9E, None, "", "", None, "posts message 0x7D2 (RY 0x7A5)"),
    ("per-tick handler", 0x82E3F4, 0x832A10, None, "", "low", None, "start read by hand: same order of tests, state offsets -2"),
    ("g-sensor poll (qc_app)", 0x82E656, 0x832CB8, None, EMU, "", None, ""),
    ("still decision, first half", 0x8389EC, 0x843914, None, "", "", None, ""),
    ("STILL_CALL", 0x82E80A, 0x832E76, None, EMU, "", None, "bl STILL_CHECK"),
    ("STILL_CHECK", 0x82EA30, 0x833402, None, "", "", None, "4 callers on the R09 (RY 2); the patch redirects the one call"),
    ("sampling start", 0x82D926, 0x831F42, None, "", "", None, ""),
    ("tap-wait setup (CLICK_CFG write 0x82E292)", 0x82E292, 0x8328AE, None, "", "", None, ""),
    ("accelerometer write helper (I2C 0x19)", 0x82D548, 0x831B64, None, "", "", None, ""),
    ("accelerometer read helper", 0x82D57A, 0x831B96, None, "", "", None, ""),
    ("write helper, chip at I2C 0x1F", 0x82D5DA, 0x831BF6, None, "", "", None, ""),
    ("motion interrupt handler", 0x82E884, 0x832F08, None, EMU, "", None, "raise_pin(22) reaches it: GPIO 22 as on the RY02"),
    ("minute handler", 0x82576E, 0x82792E, None, EMU, "", None, ""),
    ("CLOCK_STEP", 0x82512C, 0x8271B2, None, "", "", None, "also starts the half-hour temperature (0x834BBA)"),
    ("CLOCK_CALL in qc_app's loop", 0x82526C, 0x82731A, SAME, "hand + " + EMU, "high", (0x82731A, "fff74aff"), "bl CLOCK_STEP, its only caller; the loop 0x8272F6 has the same order of calls"),
    ("LIGHT_READ: optical read helper", 0x830238, 0x834C76, NEW, "hand", "high", (0x834C92, "3320fef7"), "(reg, buf, len) for I2C 0x33; returns 0 / -1 (RY 0 / 1), two epilogues, len is gone at the exit"),
    ("LIGHT_HOOK / DRAIN_READS: queue read", 0x830268, 0x8378AA, NEW, "hand + " + EMU, "high", (0x8378A8, "ff20fdf7e4f9"), "the one read of FIFO register 0xFF: bl helper, r1 = sp+0x2C, r2 = r7 = bytes (whole frames)"),
    ("320 ms drain", 0x8302C0, None, GONE, "hand", "high", None, "the R09 reads on the chip's interrupt (handler 0x83384C -> message -> 0x83518E)"),
    ("STOP_HOOK: measurement end", 0x830564, 0x835726, NEW, "hand + " + EMU, "medium", (0x835724, "002001f0ccfa"), "request-off handler 0x8356F0, mask now 0: movs r0,#0 ; bl chip stop 0x836CC2 (3 more callers)"),
    ("wear detector", 0x831F74, 0x836050, NEW, "hand", "medium", (0x8366D0, "fff7befc"), "emu/R09-optical.md section 3; its one caller"),
    ("WEAR_HOOK: verdict store", 0x832004, 0x8351A8, NEW, "hand + " + EMU, "medium", (0x8351A8, "01f0b9fda872"), "bl 0x836D1E ; strb r0,[r5,#0xa]: 2 = worn, on every chip interrupt"),
    ("wear getter", 0x830CAC, 0x835556, None, "", "", None, "1 = worn; reads 0x20C013 (RY 0x20BC87)"),
    ("BATCH_CALL (FW17)", 0x830922, None, GONE, "hand", "high", None, "0x830898, 0x83BCA8, 0x839DC4, 0x83BA20, 0x83BB00 have no match: other pulse algorithm"),
    ("startup: .data, overlay table, .bss", 0x824448, 0x826450, None, EMU, "", None, ""),
    ("BSS_LEN literal", 0x824728, 0x826730, SAME, "hand", "high", (0x826730, "905d0000"), "0x5D90 (RY 0x55DC), loaded at 0x826466 only"),
    ("RAM-code overlay loader", 0x8249D8, 0x8269E4, None, "", "", None, ""),
    ("SCHED_CALL: main's bl os_sched_start", 0x8249AC, 0x8269B8, None, EMU, "high", None, "bl 0x131C2, read by hand"),
    ("WDG_CB_LITERAL", 0x8247B8, 0x8267C0, SAME, "hand", "high", (0x8267C0, "07658200"), "0x826507, stored to 0x201514 at 0x826692"),
    ("STOCK_WDG_CB", 0x8244FE, 0x826506, None, "", "", None, ""),
    ("SystemInit's load of that literal", 0x82468A, 0x826692, None, "", "", None, ""),
    ("update_ram_layout(0x7000, 0x7400, 0) call", 0x824696, 0x82669E, None, "", "", None, "same arguments: heap from 0x20EC00"),
    ("print_reset_reason", 0x82450A, 0x826512, None, "", "", None, ""),
    ("its bl reset_reason_get", 0x824592, 0x82659A, None, "", "", None, ""),
    ("FLASH_WRITE(buf, addr, len)", 0x827054, 0x829598, None, "", "medium", None, "read by hand: same arguments, mutex 0x208C88"),
    ("FLASH_ERASE(addr)", 0x827014, 0x829550, None, "", "", None, ""),
    ("os_sched_suspend call the stock app makes", 0x833452, 0x8387A6, None, "", "", None, ""),
    ("os_sched_resume call", 0x8334AC, 0x838800, None, "", "", None, ""),
]
# RAM and flash: (name, RY address, R09 address, how, confidence, R09 bytes that show it, note)
DATA = [
    ("RAW_MODE byte", 0x2098B0, 0x209CA5, "hand + " + EMU, "high", (0x828074, "9c4fff21203f"), "r7 = 0x209CC4 - 0x20; +0 = 1 in a1 04, +1 = mode (sub-type 1 / 4 / 6), +2 = 1 in a1 07; a1 04 left 01 04"),
    ("motion state block", 0x20BA38, 0x20BDBC, "hand", "high", (0x8321DA, "534e52483036"), "0x20BD8C + 0x30; RY fields +2..+8 are R09 +0..+6"),
    ("START_SAMPLING flag", 0x20BA3F, 0x20BDC1, "hand", "high", (0x832A5E, "60790028"), "per-tick handler: ldrb r0,[r4,#5] (RY #7)"),
    ("back-to-tap-wait flag", 0x20BA40, 0x20BDC2, "hand", "high", (0x832A82, "a0790028"), "ldrb r0,[r4,#6] (RY #8)"),
    ("sampling-active flag", 0x20BA3B, 0x20BDBD, "hand", "high", (0x832440, "30817078"), "batch read: ldrb r0,[r6,#1] (RY #3)"),
    ("sample ring write index", 0x20BA44, 0x20BDC4, "hand", "high", (0x832440, "3081"), "strh r0,[r6,#8] (RY #0xc)"),
    ("sample ring buffer, 492 bytes", 0x20BA48, 0x20BDC8, "hand", "high", (0x8321E6, "0c35"), "adds r5,#0xc (RY #0x10)"),
    ("g-sensor read timer handle", 0x20BA28, 0x20BD9C, "hand", "high", (0x832A48, "d6481030"), "0x20BD8C + 0x10 (RY + 8)"),
    ("link state byte (2 = connected)", 0x2099ED, 0x209E01, "hand", "high", (0x82D02C, "f09d2000"), "CONNECTED: literal + 0x11, as RY"),
    ("TX_RING", 0x209A32, 0x209E46, "hand", "high", (0x82DD8C, "449e2000"), "QUEUE_PACKET: literal + 2, as RY; 128 slots, no room check"),
    ("CLOCK", 0x2087B0, 0x208BE0, "hand + " + EMU, "high", (0x827A8C, "dc8b2000"), "minute handler: literal + 4, as RY; read 13:30 of the set day after one minute"),
    ("wear flag (RY: off-finger 0x20BC87, wear byte 0x20847D)", 0x20BC87, 0x20C013, "hand", "high", (0x835814, "10c02000"), "1 = not worn; the driver's verdict is info[0xa] = 0x208556 (2 = worn)"),
    ("WORK_PTR (FW17)", 0x20850C, None, "hand", "high", None, "no such algorithm on the R09"),
    ("flash mutex", 0x2088A4, 0x208C88, "hand", "high", (0x82960C, "888c2000"), ""),
    ("optical I2C mutex", 0x2088A8, 0x208C8C, "hand", "high", (0x83502C, "8c8c2000"), ""),
    (".bss start", 0x208654, 0x20898C, "hand", "high", (0x826734, "8c892000"), ""),
    ("RAM-code overlay table", 0x2083D8, 0x2084B0, "hand", "high", (0x82672C, "b0842000"), ""),
    ("app_cb_wdg_reset (ROM RAM)", 0x201514, 0x201514, "hand", "high", (0x8267C4, "14152000"), "same ROM"),
    ("update staging area", 0x84D000, 0x84E000, "hand", "medium", (0x82E46C, "00e08400"), "the only reference, next to the same strings as RY 0x82AE4C"),
    ("FW8c AREA 0x87D000..0x880000", 0x87D000, 0x87E000, "hand", "low", (0x8455B0, "00d0870000100000"), "0x87D000 (4 KB) is the R09's temperature history; 0x87E000..0x880000 is named nowhere in the image"),
]


def a1_subtypes(im, a, end):
    """Sub-types in the handler's cmp r0, #n ; beq chain between a and end."""
    return [im.u16(x) & 0xFF for x in range(a, end, 2) if im.u16(x) & 0xFF00 == 0x2800 and im.u16(x + 2) & 0xFF00 == 0xD000]


def main():
    tot = sum(len(v[0]) for v in A.values())
    ex = [f for f in M if A[f][0] == B[M[f]][0]]
    part = lambda fs: f"{len(fs)} functions, {100 * sum(len(A[f][0]) for f in fs) // tot}% of the code"
    print(f"RY02 3.00.33: {len(A)} functions, R09 3.10.22: {len(B)}")
    print(f"matched exactly: {part(ex)}")
    print(f"matched with changes: {part([f for f in M if f not in ex])}")
    print(f"not matched: {part([f for f in SA if f not in M])}")

    print("\n| Name | RY02 | R09 | RY02 bytes | R09 bytes | Verdict | Match | Confidence | Note |\n|---|---|---|---|---|---|---|---|---|")
    for name, ry, r9, verdict, how, conf, check, note in ROWS:
        if verdict is None:
            got, auto = to_r09(ry)
            assert got == r9, f"{name}: {ry:#x} maps to {got and hex(got)}, the table says {r9:#x}"
            verdict = SAME if auto == "exact" else SHAPE
            conf = conf or ("high" if auto == "exact" or float(auto.split()[1]) >= 0.8 else "medium")
            how = auto + (" + " + how if how else "")
        if check: assert R9.b(check[0], len(check[1]) // 2).hex() == check[1], f"{name}: {check[0]:#x} does not hold {check[1]}"
        print(f"| {name} | `{ry:#x}` | {f'`{r9:#x}`' if r9 else 'none'} | `{RY.b(ry).hex()}` | {f'`{R9.b(r9).hex()}`' if r9 else ''} | {verdict} | {how} | {conf} | {note} |")

    print("\n| Name | RY02 | R09 | Match | Confidence | Shown by | Note |\n|---|---|---|---|---|---|---|")
    for name, ry, r9, how, conf, check, note in DATA:
        if check: assert R9.b(check[0], len(check[1]) // 2).hex() == check[1], f"{name}: {check[0]:#x} does not hold {check[1]}"
        print(f"| {name} | `{ry:#x}` | {f'`{r9:#x}`' if r9 else 'none'} | {how} | {conf} | {f'`{check[1]}` at `{check[0]:#x}`' if check else ''} | {note} |")

    print("\nA1 sub-types with a branch: RY02", " ".join(f"{n:02X}" for n in a1_subtypes(RY, 0x825CF8, 0x825D14)),
          "| R09", " ".join(f"{n:02X}" for n in a1_subtypes(R9, 0x828082, 0x8280A2)))

    print("\n| | RY02 | R09 |\n|---|---|---|")
    for name, im, copy in (("RY02", RY, 0x824448), ("R09", R9, 0x826450)):
        lit = lambda i: im.u32(copy + 0x2C8 + 4 * i)       # the startup's six literals: .data len, src, dst, table len, src, dst
        bss_len, bss = im.u32(copy + 0x2C8 + 24), im.u32(copy + 0x2C8 + 28)
        over = max(max(e[3] + e[6], e[4] + e[7], e[5] + e[8]) for e in (struct.unpack("<9I", im.b(lit(4) + 0x24 * k, 0x24)) for k in range(3)))
        im.space = [f"{im.end:#x}", f"{lit(2):#x}..{lit(2) + lit(0):#x}", f"{lit(5):#x}..{lit(5) + lit(3):#x}", f"{bss:#x}..{bss + bss_len:#x}",
                    f"{bss + bss_len:#x}..{over:#x}", f"{over:#x}..0x20ec00 ({0x20EC00 - over} bytes)"]
    for i, label in enumerate(("image ends", ".data", "overlay table", ".bss", "RAM-code overlay", "free RAM below the heap")):
        print(f"| {label} | `{RY.space[i]}` | `{R9.space[i]}` |")
    assert R9.space[5].startswith("0x20e7e4") and RY.space[5].startswith("0x20dcf8")
    print(f"| room to the update staging area | `{0x84D000 - RY.end}` bytes | `{0x84E000 - R9.end}` bytes |")
    print("\nok: both stock sha256 values, every matched row and every hand row's bytes")


if __name__ == "__main__":
    main()
