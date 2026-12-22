"""Our own firmware (fw/): the hello image built from source, on the ring's ROM, ROM patch and Bluetooth upper stack.

Run: python fw/get_sdk.py, then python -m pytest -q -p no:faulthandler emu/test_fw.py.  Nothing here touches a ring.
"""
import contextlib, io, re, struct, sys

import pytest

import ringemu, romboot

sys.path.insert(0, str(ringemu.HERE.parent / "fw"))
import build, get_sdk, mkimg

SERVICE, APP, TEMP = "c0de0001", 0x826000, ringemu.OTA_TMP_RT09


def needs(path, what): return pytest.mark.skipif(not path.exists(), reason=f"needs {what}: {path.relative_to(ringemu.HERE.parent).as_posix()}")


needs_rom = pytest.mark.skipif(not (ringemu.ROM_FILE and ringemu.ROM_FILE.exists()), reason="needs the ROM dump emu/firmware/rom_rtl8762.bin and RINGEMU_NO_ROM unset")
needs_flash = needs(ringemu.FLASH_R09, "the ring's flash dump")
needs_patch = needs(ringemu.PATCH_RAM, "the ring's RAM dump (ROM patch)")
needs_stock = needs(mkimg.STOCK, "Colmi's update file")


@pytest.fixture(scope="module")
def hello():
    if not get_sdk.SDK.exists(): pytest.skip("needs the SDK: python fw/get_sdk.py")
    if not build.compiler(): pytest.skip("needs arm-none-eabi-gcc (docs/newfw/NF1-toolchain.md section 5)")
    return build.build()


def emu(image):
    """The image on the ROM's kernel and the upper stack of the ring's dump; .hci collects the commands to the controller."""
    e = ringemu.Emu(quiet_mem=True, trace=True, image=image, kernel="real", stack="real", flash=ringemu.FLASH_R09)
    e.hci_sent, write = [], e.rom_hci_if_write
    def keep():
        p = bytes(e.uc.mem_read(e.arg(0), e.arg(1)))
        if p[0] == 1: e.hci_sent.append((e.now, struct.unpack_from("<H", p, 1)[0], p[4:]))
        return write()
    e.rom_hci_if_write = keep
    return e


def at(e, ms, fire): e.hw[f"at{ms}"] = {"at": ms, "interval": None, "fire": fire}
def ask(e, ms, data): at(e, ms, lambda: e.ble_write(data, SERVICE))


def run(e, ms, boot=True):
    with contextlib.redirect_stdout(io.StringIO()):     # NotModelled and NotStarted come through as exceptions
        if boot: e.boot()
        e.run(ms)
    assert e.sched_started


def advertising(e): return [t for t, op, p in e.hci_sent if (op, p) == (0x200A, b"\x01")]


@needs_stock
def test_mkimg_rebuilds_the_stock_file(): assert mkimg.rebuilds_stock()


def test_a_rebuild_gives_the_same_bytes(hello):
    first = hello.read_bytes()
    for f in build.OUT.iterdir(): f.unlink()
    assert build.build().read_bytes() == first


@needs_rom
@needs_flash
@needs_patch
def test_hello_advertises_answers_and_runs_ten_minutes(hello):
    e = emu(hello)
    ask(e, 3000, b"\x01echo")
    ask(e, 4000, b"\x02")
    ask(e, 598_000, b"\x02")
    with contextlib.redirect_stdout(io.StringIO()): e.boot()
    flash = e.uc.mem_read(0x800000, 0x80000)
    run(e, 600_000, boot=False)
    assert advertising(e) and advertising(e)[0] < 1000
    assert any(op == 0x2008 and b"fw-demo" in p for _, op, p in e.hci_sent)
    assert [s["uuid"][:8] for s in e.services if len(s["uuid"]) == 32] == [SERVICE]
    echo, first, last = e.notified
    assert echo == b"\x01\x00\x01echo"
    (data, buf, up), (data_end, buf_end, up_end) = (struct.unpack("<x3I", a) for a in (first, last))
    assert 20_000 < data < 49 * 1024 and 1_000 < buf < 14_440 and (data_end, buf_end) == (data, buf)      # nothing leaks
    assert abs(up - 4000) < 300 and abs(up_end - 598_000) < 300
    assert e.resets == 0 and e.uc.mem_read(0x800000, 0x80000) == flash


@needs_rom
@needs_flash
@needs_patch
def test_hello_advertises_again_when_the_phone_leaves(hello):
    e = emu(hello)
    ask(e, 3000, b"\x01")
    at(e, 5000, e.ble_disconnect)
    ask(e, 8000, b"\x01again")
    run(e, 10_000)
    assert any(5000 <= t < 6000 for t in advertising(e)) and e.notified == [b"\x01\x00\x01", b"\x01\x00\x01again"] and e.resets == 0


@needs_rom
@needs_flash
@needs_patch
def test_the_watchdog_resets_a_stuck_hello(hello):
    # Interrupts off for 5 s: past the 4 s hello sets.  Its app task then no longer feeds the watchdog.
    e = emu(hello)
    at(e, 10_000, lambda: e.busy(5000))
    ask(e, 20_000, b"\x01")
    run(e, 22_000)
    assert e.resets == 1 and any(ev["text"].startswith("WATCHDOG") for ev in e.trace) and e.notified == [b"\x01\x00\x01"]


def update(image):
    """The phone sends `image` to a ring on Colmi's 3.10.22, 200 bytes a write."""
    e = emu(mkimg.STOCK)
    e.mtu = 247
    e.ota_start(3000, image)
    return e


@needs_rom
@needs_flash
@needs_patch
@needs_stock
def test_the_stock_updater_installs_hello_and_it_boots(hello):
    image = hello.read_bytes()
    e = update(image)
    ask(e, 20_000, b"\x01new")
    run(e, 22_000)
    body = romboot.ready(romboot.body(image))
    assert e.resets == 1 and e.ota["state"] == 5 and e.uc.mem_read(APP, len(body)) == body
    assert e.notified == [b"\x01\x00\x01new"]


@needs_rom
@needs_flash
@needs_patch
@needs_stock
def test_the_stock_updater_refuses_hello_with_one_changed_byte(hello):
    image = bytearray(hello.read_bytes())
    image[0x1000] ^= 1
    struct.pack_into("<I", image, 0x0C, sum(image[mkimg.WRAP:]))        # the wrapper's sum fits again: only the SHA-256 can tell
    e = update(bytes(image))
    stock = romboot.ready(romboot.body(mkimg.STOCK.read_bytes()))
    # The ROM notes the failed check (0x16) at 0x200063, inside the RAM vector table (Timer4/5): stock's next TIM5 interrupt
    # faults and the watchdog restarts stock.  Colmi's and the ROM's doing, not hello's.
    e.command(20_000, b"\x03")
    run(e, 22_000)
    assert e.uc.mem_read(TEMP + mkimg.HDR, 0x1000) == image[mkimg.WRAP + mkimg.HDR:][:0x1000]       # it did arrive
    assert e.uc.mem_read(TEMP + 2, 1)[0] & 0x80                                                     # and was never marked ready
    assert e.uc.mem_read(APP, len(stock)) == stock and [n[0] for n in e.notified] == [3]


@needs_rom
@needs_flash
def test_the_roms_boot_code_copies_and_starts_hello(hello):
    body = romboot.ready(romboot.body(hello.read_bytes()))
    entry = int(re.search(r"^ +0x0*([0-9a-f]+) +SystemInit$", hello.with_suffix(".map").read_text(), re.M)[1], 16)
    b = romboot.boot(romboot.place(ringemu.FLASH_R09.read_bytes(), staged=body))
    assert (b.copied, b.entry, b.resets) == ([romboot.APP_ID], entry, 1) and b.flash[APP - 0x800000:][:len(body)] == body
