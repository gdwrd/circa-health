"""PC probe for the ring over Bluetooth (bleak).  Debug commands need firmware ca0003 or later (patch_fw.py, FW16a).

  python ringprobe.py scan [10]                    list nearby devices (address, name, RSSI), strongest first; no connect
  python ringprobe.py info                         device name, firmware/hardware revision (2a26/2a27), every service and characteristic
  python ringprobe.py plan 20 0:03 1:a10f          timed plan: each hex command t s after subscribing, every reply logged
  python ringprobe.py plan 20 4:v2:bc2501003e8102  t:v2:hex = raw bytes (no framing) to V2 de5bf72a, written with response
  python ringprobe.py plan 20 0:03 --out run.log   also append every printed line to run.log (date-time and address first)
  python ringprobe.py peek 0x20000c 4              a1 10 reads, hex dump
  python ringprobe.py dump 0x0 0x40a00 rom.bin     same into a file, 12 bytes a request; run it again to resume
  python ringprobe.py dumpall dir                  the app's nine dump ranges (DUMP_RANGES) into dir/<start>.bin and
                                                   dir/info.txt; run it again to resume
                                                   peek, dump and dumpall send a1 10 only to a ring whose firmware
                                                   string is one of our builds (OURS): a1 means other things on stock
  python ringprobe.py crash [--clear]              a1 11: boot counter and crash record (--clear: a1 11 01, then read),
                                                   on ca0005 the watchdog experiment's counters (a 7th packet),
                                                   then on ca0004 the watchdog latch and AON 0x15 (a1 12); from ca0006 a
                                                   latch pc at the fault hook's spin = a HardFault, lr = the selected word
  python ringprobe.py aon 0x1c0 12                 a1 12: 16-bit AON registers 0x1c0, 0x1c2, .. (ca0004 or later)
  python ringprobe.py fault-select 12              a1 13: which word the next HardFault leaves in the latch's lr
                                                   (ca0006); 255 reads it back.  Back to 0 at every restart.

Ring address: --addr, else RING_ADDR, else 31:37:42:30:68:07.  RESP=1 writes with response, V2=1 also logs de5bf729.
"""
import argparse, asyncio, collections, os, re, struct, sys, time

WRITE, NOTIFY = "6e400002-b5a3-f393-e0a9-e50e24dcca9e", "6e400003-b5a3-f393-e0a9-e50e24dcca9e"
V2_WRITE, V2_NOTIFY = "de5bf72a-d711-4e47-af26-65e3012a5dc7", "de5bf729-d711-4e47-af26-65e3012a5dc7"
FW_REV, HW_REV = "00002a26-0000-1000-8000-00805f9b34fb", "00002a27-0000-1000-8000-00805f9b34fb"
# Firmware that answers a1 10 memory reads: our builds only (RingLab.kt DUMP_FIRMWARE).  On stock R09 firmware the a1
# sub-commands mean other things (a1 01 and a1 06 zero the factory calibration), so no a1 10 goes anywhere else.
OURS = re.compile(r"(RY02_3\.00\.33|RT09_3\.10\.22)_ca\d{4}")
# What dumpall reads, (start, length), in the app's order (RingLab.kt DUMP_RANGES; test_ringprobe.py holds them equal).
DUMP_RANGES = ((0x000000, 0x1000), (0x800000, 0x3000), (0x848000, 0x6000), (0x872000, 0xE000), (0x803000, 0x23000),
               (0x200000, 0x16000), (0x826000, 0x22000), (0x84E000, 0x24000), (0x001000, 0x42F4C))
STREAM = {(0xA1, 0x0C): "light", (0xA1, 0x05): "motion"}
REC_MAGIC = 0x48535243
FRAME = {1: ("r0", "r1", "r2", "r3", "r12", "lr", "pc", "xpsr"), 2: ("mode", "reason", "r2", "r3", "r4", "r5", "r6", "r7")}
FAULT_SPIN = 0x83FD28           # patch_fw.FAULT_SPIN (ca0006): the fault hook's b ., latched as pc after a HardFault;
                                # + 2 = its spin for a word of 0 (lr = EXC_RETURN: a latched lr of 0 is lost at boot)
R09_FAULT_SPIN = 0x847CEC       # patch_r09_full.FAULT_SPIN: the same hook in the R09 images (ca0002 and later)
SELECTORS = ("stacked pc", "stacked lr", "stacked r0", "stacked r1", "stacked r2", "stacked r3", "stacked r12",
             "stacked xPSR", "frame address (sp at the fault)", "EXC_RETURN", "task (pxCurrentTCB)", "word at stacked pc - 4",
             "word at stacked pc (the faulting instruction)", "r4", "r5", "r6", "r7", "r8", "r9", "r10", "r11")


def pkt(payload: bytes) -> bytes:
    b = payload.ljust(15, b"\0")
    return b + bytes([sum(b) & 0xFF])


def parse_steps(steps: list) -> list:
    """["t:hex" | "t:v2:hex"] -> [(t, v2, bytes)] in time order."""
    return sorted((float(t), h[:3] == "v2:", bytes.fromhex(h[3:] if h[:3] == "v2:" else h))
                  for t, _, h in (a.partition(":") for a in steps))


def peek_request(addr: int, n: int) -> bytes:
    return pkt(bytes([0xA1, 0x10]) + struct.pack("<IB", addr, n))


def decode(data: bytes) -> str:
    """a1 11 joined in seq order as text: 72 bytes (seq 0..5), 84 from ca0005 (seq 6: the watchdog experiment)."""
    lines = decode_record(data).split("\n")
    if len(data) >= 84:
        late, standin, longest, run = struct.unpack_from("<2I2H", data, 72)
        lines.append(f"watchdog experiment: late 0x19 ticks {late}  stand-in kicks {standin}  longest gap between app kicks "
                     f"{longest} ticks (~{2 * longest} s)  current run {run}")
    return "\n".join(lines)


def decode_record(data: bytes) -> str:
    boots, stock_hf, reason = struct.unpack_from("<3I", data)
    w = struct.unpack_from("<15I", data, 12)
    lines = [f"boots {boots}  stock HardFault handler {stock_hf:#010x}  reset_reason_get() {reason:#x}"]
    if w[0] != REC_MAGIC:
        return "\n".join(lines + ["no record"])
    check = 0
    for v in w[:14]: check ^= v
    kind = {1: "HardFault", 2: "WDG_SystemReset"}.get(w[1], f"kind {w[1]}")
    lines.append(f"record: {kind}  in boot {w[2]}  task (pxCurrentTCB) {w[3]:#010x}  check {'ok' if check == w[14] else 'BAD'}")
    lines.append("  " + "  ".join(f"{n} {v:#010x}" for n, v in zip(FRAME.get(w[1], [f"w{i}" for i in range(8)]), w[4:12])))
    lines.append(f"  sp {w[12]:#010x}  lr on entry {w[13]:#010x}" + ("  (frame not in RAM: zeros)" if w[1] == 1 and not any(w[4:12]) else ""))
    return "\n".join(lines)


def decode_aon(v: dict) -> str:
    """AON registers 0x14 and 0x1C0..0x1D6 (16-bit values by register) as text."""
    word = lambda lo: v[lo + 2] << 16 | v[lo]
    lines = [f"AON 0x15 (reset-reason byte, re-armed to 1 at boot) {v[0x14] >> 8:#04x}"]
    for name, b in (("watchdog latch", 0x1C0), ("AON watchdog latch", 0x1CC)):
        lines.append(f"{name}: pc {word(b) << 1:#010x}  lr {word(b + 4):#010x}  psr {word(b + 8):#010x}")
    if word(0x1C0) << 1 & ~2 in (FAULT_SPIN, R09_FAULT_SPIN):
        lr = word(0x1C4)
        lines.append(f"HardFault, word <selector name unknown after reset> = {lr:#010x}" if not word(0x1C0) << 1 & 2 else
                     f"HardFault, word <selector name unknown after reset> = 0x00000000  (second spin; lr = EXC_RETURN {lr:#010x})")
        lines.append("  the selector was lost at the reset: it is the one last set with fault-select (0 = stacked pc if"
                     " none since that boot)" + ("; 0xbadf0000 = the frame was not in RAM" if lr == 0xBADF0000 else "")
                     + ("; 0xdead.... = selector 11/12 and the stacked pc not readable (its low 16 bits)" if lr >> 16 == 0xDEAD else ""))
    return "\n".join(lines)


class Ring:
    """One connection; every notification goes to self.rx (a1 05 / a1 0c streams are only counted)."""

    def __init__(self, addr: str):
        self.addr, self.client, self.rx, self.t0 = addr, None, asyncio.Queue(), time.monotonic()
        self.gone, self.counts, self.samples, self.last = asyncio.Event(), collections.Counter(), collections.Counter(), {}
        self.echo = False                   # plan mode: print packets as they arrive instead of queueing them

    def now(self) -> float:
        return time.monotonic() - self.t0

    def on(self, _, d) -> None:
        d = bytes(d)
        k = STREAM.get((d[0], d[1]))
        if not k: return print(f"{self.now():7.2f} <- {d.hex()}") if self.echo else self.rx.put_nowait(d)
        sec = int(self.now())
        self.counts[(k, sec)] += 1
        self.last[k] = self.now()
        if k == "light": self.samples[sec] += d[2] // 3

    async def connect(self, v2: bool = False, strict: bool = True) -> None:
        from bleak import BleakClient, BleakScanner
        dev = await BleakScanner.find_device_by_address(self.addr, timeout=20)
        if not dev: raise ConnectionError("ring not found in scan")
        self.gone.clear()
        self.client = BleakClient(dev, disconnected_callback=lambda c: (print(f"{self.now():7.2f} DISCONNECTED"), self.gone.set()))
        await self.client.connect()
        try: await self.client.start_notify(NOTIFY, self.on)
        except Exception as e:
            if strict: raise
            print(f"V1 notify {NOTIFY}: {type(e).__name__} {e}")
        if v2 or os.environ.get("V2"):
            await self.client.start_notify(V2_NOTIFY, lambda _, d: print(f"{self.now():7.2f} <-V2 {bytes(d).hex()}"))
        self.t0 = time.monotonic()

    async def close(self) -> None:
        if self.client: await self.client.disconnect()

    async def send(self, data: bytes) -> None:
        await self.client.write_gatt_char(WRITE, data, response=bool(os.environ.get("RESP")))

    async def ask(self, data: bytes, sub: int, count: int = 1, timeout: float = 4, least: int = 0) -> list:
        """Send data, return the next count a1 <sub> packets (other packets are printed and skipped); at least `least`
        of them is enough once the timeout runs out."""
        while not self.rx.empty(): self.rx.get_nowait()
        await self.send(data)
        got, end = [], time.monotonic() + timeout
        while len(got) < count:
            try: d = await asyncio.wait_for(self.rx.get(), max(0.01, end - time.monotonic()))
            except asyncio.TimeoutError:
                if least and len(got) >= least: break
                raise
            if d[:2] == bytes([0xA1, sub]) and sum(d[:15]) & 0xFF == d[15]: got.append(d)
            else: print(f"  (other packet {d.hex()})")
        return got

    async def text(self, uuid: str) -> str | None:
        """A Device Information string, trimmed as the app does; None when unreadable."""
        try: return (await self.client.read_gatt_char(uuid)).decode("ascii", "replace").strip("".join(map(chr, range(33)))) or None
        except Exception as e: return print(f"read {uuid[4:8]}: {type(e).__name__} {e}")

    timeout, pause = 4, 1               # peek: seconds to wait for a reply; read: seconds before the next try

    async def peek(self, addr: int, n: int) -> bytes | None:
        """n bytes at addr, or None when no a1 10 reply of length n came in time.  The reply carries no address: one of
        another length is a late answer to an earlier try (read asks each try a different length) and is skipped."""
        while not self.rx.empty(): self.rx.get_nowait()
        await self.send(peek_request(addr, n))
        end = time.monotonic() + self.timeout
        while (left := end - time.monotonic()) > 0:
            try: d = await asyncio.wait_for(self.rx.get(), left)
            except asyncio.TimeoutError: break
            if len(d) < 16 or d[:2] != b"\xa1\x10" or sum(d[:15]) & 0xFF != d[15] or d[2] not in (n, 0xFF): continue
            if d[2] == 0xFF: raise ValueError(f"ring refused {n} bytes at {addr:#x} (not a readable range)")
            return d[3:3 + n]
        return None

    async def aon(self, reg: int, count: int) -> dict | None:
        """{register: 16-bit value} via a1 12, 6 a request; None if the firmware does not answer a1 12 (before ca0004)."""
        out = {}
        for r in range(reg, reg + 2 * count, 12):
            n = min(6, (reg + 2 * count - r) // 2)
            try: d = (await self.ask(pkt(bytes([0xA1, 0x12]) + struct.pack("<HB", r, n)), 0x12))[0]
            except asyncio.TimeoutError: return None
            if d[2] == 0xFF: raise ValueError(f"ring refused {n} AON registers at {r:#x}")
            out.update(zip(range(r, r + 2 * n, 2), struct.unpack_from(f"<{n}H", d, 3)))
        return out


async def gate(ring: Ring) -> str:
    """The ring's firmware string when it is one of our builds; else exit 1, before any a1 byte is written."""
    fw = await ring.text(FW_REV)
    if not fw or not OURS.fullmatch(fw):
        raise SystemExit(f"a1 10 needs our firmware (RY02_3.00.33_ca<nnnn> or RT09_3.10.22_ca<nnnn>); the ring reports {fw or 'nothing'}. Nothing was sent.")
    return fw


async def read(ring: Ring, addr: int, length: int, sink, done: int = 0, retries: list | None = None, show: bool = True) -> None:
    """Read [addr + done, addr + length) in 12-byte requests into sink; reconnects and retries on errors.  A chunk is
    asked up to 5 times, each try one byte shorter (12, 11, .. 8; a short tail gets fewer), as the app's readMemory:
    a late reply to an earlier try then has the wrong length and cannot pass for this one's.  Every failed try's
    address goes into retries."""
    await gate(ring)
    while done < length:
        first, data = min(12, length - done), None
        for n in range(first, max(0, first - 5), -1):
            try:
                if ring.gone.is_set(): await ring.connect()
                data = await ring.peek(addr + done, n)
            except ValueError: raise
            except Exception as e: print(f"  {addr + done:#x}: {type(e).__name__} {e}")
            if data is not None: break
            print(f"  {addr + done:#x}: no answer to a {n}-byte request")
            if retries is not None: retries.append(addr + done)
            await asyncio.sleep(ring.pause)
        if data is None: raise IOError(f"no answer for {addr + done:#x} after {min(5, first)} tries")
        sink(data)
        done += len(data)
        if show and (done % 0x300 < 12 or done == length): print(f"  {done}/{length} bytes ({100 * done // length}%)", flush=True)


async def dumpall(ring: Ring, out: str) -> None:
    """DUMP_RANGES into out/<start>.bin, each file resumed at its size, and out/info.txt (no Bluetooth address)."""
    stamp = lambda: time.strftime("%Y-%m-%d %H:%M:%S")
    lines = [f"firmware {await gate(ring)}", f"hardware {await ring.text(HW_REV)}", f"started {stamp()}"]
    os.makedirs(out, exist_ok=True)
    size = lambda addr: os.path.getsize(p) if os.path.exists(p := os.path.join(out, f"{addr:08X}.bin")) else 0
    total, had, t0, last, ending = sum(n for _, n in DUMP_RANGES), sum(size(a) for a, _ in DUMP_RANGES), time.monotonic(), [time.monotonic()], "complete"
    try:
        for part, (addr, n) in enumerate(DUMP_RANGES, 1):
            retries: list = []
            if size(addr) > n: raise IOError(f"{addr:08X}.bin is longer than its range ({size(addr)} > {n}): not this dump's file")
            try:
                with open(os.path.join(out, f"{addr:08X}.bin"), "ab") as f:
                    def sink(b: bytes) -> None:
                        f.write(b); f.flush()
                        if time.monotonic() - last[0] >= 30:
                            last[0], done = time.monotonic(), sum(size(a) for a, _ in DUMP_RANGES)
                            print(f"  part {part} of {len(DUMP_RANGES)}, {done} of {total} bytes, about "
                                  f"{(total - done) * (last[0] - t0) / (done - had) / 60:.0f} min left", flush=True)
                    if size(addr) < n: await read(ring, addr, n, sink, size(addr), retries, show=False)
            finally:
                lines.append(f"range {addr:#010x}  asked {n}  read {size(addr)}  retries {' '.join(f'{a:#010x}' for a in retries) or 'none'}")
    except BaseException as e:
        ending = f"{type(e).__name__} {e}".strip()
        raise
    finally:
        lines.append(f"ended {stamp()}: {ending}")
        print("\n".join(lines))
        with open(os.path.join(out, "info.txt"), "a", encoding="utf-8") as f: f.write("\n".join(lines) + "\n\n")


async def plan(ring: Ring, dur: float, steps: list) -> None:
    ring.echo = True
    for t, v2, b in parse_steps(steps):
        try: await asyncio.wait_for(ring.gone.wait(), max(0, t - ring.now()))
        except asyncio.TimeoutError: pass
        if ring.gone.is_set(): break
        print(f"{ring.now():7.2f} {'->V2' if v2 else '->'} {b.hex()}")
        try:
            await (ring.client.write_gatt_char(V2_WRITE, b, response=True) if v2 else ring.send(pkt(b)))
            print(f"{ring.now():7.2f}    written")
        except Exception as e: print(f"{ring.now():7.2f} WRITE FAILED {e}"); break
    try: await asyncio.wait_for(ring.gone.wait(), max(0, dur - ring.now()))
    except asyncio.TimeoutError: pass
    for k in ("light", "motion"):
        secs = sorted(s for (kk, s) in ring.counts if kk == k)
        if secs:
            print(f"{k}: {sum(ring.counts[(k, s)] for s in secs)} packets, first {secs[0]} s, last {ring.last[k]:.2f} s"
                  + (f", {sum(ring.samples.values())} samples" if k == "light" else ""))
            print("  per 5 s:", [sum(ring.counts[(k, s)] for s in range(a, a + 5)) for a in range(secs[0], secs[-1] + 1, 5)])
    print(f"{ring.now():7.2f} end, link {'LOST' if ring.gone.is_set() else 'up'}")


async def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--addr", dest="ring", default=os.environ.get("RING_ADDR", "31:37:42:30:68:07"))
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("scan"); p.add_argument("seconds", type=float, nargs="?", default=10)
    sub.add_parser("info")
    p = sub.add_parser("plan"); p.add_argument("seconds", type=float); p.add_argument("steps", nargs="*", metavar="t:hex|t:v2:hex")
    p.add_argument("--out", metavar="file", help="also append every printed line to this file")
    p = sub.add_parser("peek"); p.add_argument("addr", type=lambda s: int(s, 0)); p.add_argument("len", type=lambda s: int(s, 0))
    p = sub.add_parser("dump"); p.add_argument("addr", type=lambda s: int(s, 0)); p.add_argument("len", type=lambda s: int(s, 0)); p.add_argument("file")
    p = sub.add_parser("dumpall", help="the app's nine dump ranges into dir/<start>.bin, resumable"); p.add_argument("dir")
    p = sub.add_parser("crash"); p.add_argument("--clear", action="store_true")
    p = sub.add_parser("aon"); p.add_argument("reg", type=lambda s: int(s, 0)); p.add_argument("count", type=lambda s: int(s, 0))
    p = sub.add_parser("fault-select"); p.add_argument("n", type=lambda s: int(s, 0), choices=range(256), metavar="n")
    a = ap.parse_args()
    if a.cmd == "scan":
        from bleak import BleakScanner
        found = sorted((await BleakScanner.discover(timeout=a.seconds, return_adv=True)).values(), key=lambda x: -x[1].rssi)
        for d, adv in found: print(f"{d.address}  {d.name or adv.local_name or '?':<24} {adv.rssi:4d} dBm")
        return print(f"{len(found)} devices")
    steps = parse_steps(a.steps) if a.cmd == "plan" else []     # bad hex fails here, before connecting
    if a.cmd == "plan" and a.out:
        out, real = open(a.out, "a", encoding="utf-8", buffering=1), sys.stdout
        # tee: the notification callbacks print too, so swap stdout rather than each print
        sys.stdout = type("Tee", (), {"write": lambda _, s: (real.write(s), out.write(s)), "flush": lambda _: (real.flush(), out.flush())})()
        print(f"{time.strftime('%Y-%m-%d %H:%M:%S')} ring {a.ring}")
    ring = Ring(a.ring)
    await ring.connect(v2=any(v2 for _, v2, _ in steps), strict=a.cmd != "info")
    print(f"connected {time.strftime('%H:%M:%S')}")
    try:
        if a.cmd == "plan": await plan(ring, a.seconds, a.steps)
        elif a.cmd == "info":
            c = ring.client
            print(f"name {c.name}")
            for label, u in (("firmware revision", "00002a26-0000-1000-8000-00805f9b34fb"), ("hardware revision", "00002a27-0000-1000-8000-00805f9b34fb")):
                if not c.services.get_characteristic(u): print(f"{label} absent"); continue
                try: print(f"{label} {(await c.read_gatt_char(u)).decode(errors='replace')}")
                except Exception as e: print(f"{label} {type(e).__name__} {e}")
            for s in c.services:
                print(f"service {s.uuid}  {s.description}")
                for ch in s.characteristics: print(f"  {ch.uuid}  {','.join(ch.properties)}")
        elif a.cmd == "peek":
            data = bytearray()
            await read(ring, a.addr, a.len, data.extend)
            for i in range(0, len(data), 16): print(f"{a.addr + i:08x}  {data[i:i + 16].hex(' ')}")
        elif a.cmd == "dump":
            done = os.path.getsize(a.file) if os.path.exists(a.file) else 0
            if done: print(f"resuming at {done} bytes")
            with open(a.file, "ab") as f:
                await read(ring, a.addr, a.len, lambda b: (f.write(b), f.flush()), done)
        elif a.cmd == "dumpall": await dumpall(ring, a.dir)
        elif a.cmd == "aon":
            v = await ring.aon(a.reg, a.count)
            print("a1 12 not supported (firmware before ca0004)" if v is None else "\n".join(f"{r:#05x}  {x:#06x}" for r, x in v.items()))
        elif a.cmd == "fault-select":
            n = (await ring.ask(pkt(bytes([0xA1, 0x13, a.n])), 0x13))[0][2]
            print(f"fault selector {n}: {SELECTORS[n] if n < len(SELECTORS) else 'unknown = stacked pc'}"
                  " (lost at the next restart: note it, crash cannot tell)")
        else:
            got = sorted(await ring.ask(pkt(bytes([0xA1, 0x11, 1 if a.clear else 0])), 0x11, 7, least=6), key=lambda d: d[2])
            assert [d[2] for d in got] == list(range(len(got))), [d[2] for d in got]     # 6 packets before ca0005, 7 from it
            print(decode(b"".join(d[3:15] for d in got)))
            v = await ring.aon(0x1C0, 12)
            print("a1 12 not supported (firmware before ca0004): no watchdog latch" if v is None else
                  decode_aon(v | (await ring.aon(0x14, 1))))
    finally:
        await ring.close()


if __name__ == "__main__":
    asyncio.run(main())
