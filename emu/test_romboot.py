"""The ring's real boot code (mask ROM, run by romboot.py) against firmware files: what it installs, starts and refuses, and
what a power cut in the copy leaves.  Reproduces the [R] results of docs/newfw/NF5-update-safety.md.  Nothing here touches a
ring.  250 double, 30 single and 10 five-fold power cuts; the file runs in about 1.5 minutes; skips what needs dumps that are not in git.

Run: python -m pytest -q -p no:faulthandler test_romboot.py
"""
import random, struct

import pytest

import romboot as rb

STOCK, CA5, RY02 = (rb.FIRMWARE / n for n in ("RT09_3.10.22_260420/RT09_3.10.22_260420.bin", "RT09_3.10.22_ca0005.bin", "RY02_3.00.33_250117.bin"))
RAM_DUMP = rb.FIRMWARE / "dump_r09_20261221" / "00200000.bin"
pytestmark = pytest.mark.skipif(not (rb.ROM_FILE.exists() and rb.FLASH_FILE.exists() and STOCK.exists()),
                                reason="needs firmware/rom_rtl8762.bin, flash_r09.bin and the stock image")
ENTRY, CTRL, SIZE, HDR = 0x826400, 2, 8, 0x400      # stock's entry; header offsets; header length


@pytest.fixture(scope="module")
def flash(): return rb.FLASH_FILE.read_bytes()      # its app slot holds an earlier build of ours, not stock


@pytest.fixture(scope="module")
def stock(): return rb.ready(rb.body(STOCK.read_bytes()))


def put(image, off, data): return image[:off] + data + image[off + len(data):]
def flag9(image): return put(image, CTRL, struct.pack("<H", struct.unpack_from("<H", image, CTRL)[0] | 0x200))
def slot(flash, n=rb.SLOT): return flash[rb.APP - rb.FLASH:][:n]
def spoil(image): return put(image, 0x5000, bytes([image[0x5000] ^ 1]))


def refused(flash, image, why):
    """The staged image is left alone for this reason, nothing is erased or written, the old app starts."""
    before = rb.place(flash, staged=image)
    b = rb.boot(before)
    assert (b.staged, b.copied, b.ops, b.resets, b.entry) == (why, [], [], 0, ENTRY) and b.flash == before


def test_untouched_dump_starts_the_app_and_writes_nothing(flash):
    b = rb.boot(flash)
    assert (b.entry, b.steps, b.ops, b.resets) == (ENTRY, 0, [], 0) and b.flash == flash


def test_staged_stock_is_copied_and_started_and_the_slot_equals_the_file(flash, stock):
    before = rb.place(flash, staged=stock)
    assert slot(before, len(stock)) != stock
    b = rb.boot(before)
    assert (b.copied, b.entry, b.resets) == ([rb.APP_ID], ENTRY, 1) and slot(b.flash, len(stock)) == stock
    sectors = (len(stock) + 0xFFF) // 0x1000
    assert b.ops == [("erase", rb.APP + i * 0x1000, 0x1000) for i in range(sectors)] + [
        ("write", rb.APP, len(stock)), ("write", rb.APP + CTRL, 2), ("write", rb.TEMP + CTRL, 2)]     # header "not ready" first, flags last
    end, tmp = rb.APP - rb.FLASH + sectors * 0x1000, rb.TEMP - rb.FLASH                      # the rest of the chip is as before
    want = before[:rb.APP - rb.FLASH] + stock.ljust(sectors * 0x1000, b"\xff") + before[end:]
    assert b.flash == put(want, tmp + CTRL, struct.pack("<H", struct.unpack_from("<H", stock, CTRL)[0] & ~0x100))
    again = rb.boot(b.flash)
    assert (again.staged, again.ops, again.entry) == ("obsolete", [], ENTRY)


@pytest.mark.skipif(not CA5.exists(), reason="needs ca0005")
def test_copy_of_ca0005_takes_the_35147_writes_nf5_counted(flash):
    b = rb.boot(rb.place(flash, staged=rb.ready(rb.body(CA5.read_bytes()))))
    assert sum(k == "erase" for k, _, _ in b.ops) == 35 and b.steps == 35 + 35147 and b.entry == ENTRY


def test_not_ready_or_obsolete_staged_image_is_ignored(flash, stock):
    refused(flash, rb.body(STOCK.read_bytes()), "not ready")            # the file as shipped: 0x0981
    refused(flash, put(stock, CTRL, b"\x01\x08"), "obsolete")
    refused(flash, b"", "not ready")                                    # blank temp area


def test_wrong_chip_uuid_or_image_id_is_refused_without_erasing(flash, stock):
    refused(flash, put(stock, 0, b"\x0b"), "ic_type")
    for i in range(16): refused(flash, put(stock, 0xC + i, bytes([stock[0xC + i] ^ 1])), "chip UUID")
    for image_id in (0x279B, 0x278F, 0x0000): refused(flash, put(stock, 4, struct.pack("<H", image_id)), "image id")
    refused(flash, put(stock, 4, struct.pack("<H", 0x2794)), "size")    # a known id whose table entry has size 0


def test_size_limit_is_the_slot_exactly_and_is_checked_before_erasing(flash, stock):
    full = put(stock.ljust(rb.SLOT, b"\x5a"), SIZE, struct.pack("<I", rb.SLOT - HDR))
    b = rb.boot(rb.place(flash, staged=full))
    assert b.copied and b.entry == ENTRY and slot(b.flash) == full
    refused(flash, put(full, SIZE, struct.pack("<I", rb.SLOT - HDR + 4)), "size")


def test_staged_integrity_is_checked_only_when_flag_bit_9_asks(flash, stock):
    bad = spoil(stock)
    b = rb.boot(rb.place(flash, staged=bad))                            # bit clear: a damaged image is installed and started
    assert b.copied and b.entry == ENTRY and slot(b.flash, len(bad)) == bad
    refused(flash, flag9(bad), "integrity")
    b = rb.boot(rb.place(flash, staged=flag9(stock)))                   # bit set, image whole: installed
    assert b.copied and b.entry == ENTRY


def test_app_in_the_slot_is_refused_by_the_same_checks(flash, stock):
    why = lambda image: (lambda b: (b.entry, b.refused, b.ops))(rb.boot(rb.place(flash, app=image)))
    for ok in (stock, spoil(stock), flag9(stock)): assert why(ok) == (ENTRY, None, [])
    for bad, reason in ((flag9(spoil(stock)), "integrity"), (rb.body(STOCK.read_bytes()), "not ready"), (b"", "ic_type"),
                        (put(stock, 4, b"\x92\x27"), "image id"), (put(stock, 0xC, b"\0"), "chip UUID"),
                        (put(stock, SIZE, struct.pack("<I", rb.SLOT)), "size")):
        assert why(bad) == (None, reason, [])


@pytest.mark.skipif(not RY02.exists(), reason="needs the RY02 image")
def test_DANGER_rom_installs_an_RY02_image_on_the_R09_and_jumps_outside_the_app_slot_so_our_updater_must_check_the_board(flash):
    image = rb.ready(rb.body(RY02.read_bytes()))
    b = rb.boot(rb.place(flash, staged=image))
    assert b.copied == [rb.APP_ID] and slot(b.flash, len(image)) == image       # the working app is gone
    assert b.entry == 0x824400                                                  # linked for 0x824000: in the R09's upper stack
    assert struct.unpack_from("<II", flash, 0x2000 + 0x190 + 0x50) == (0x80E000, 0x18000)     # id 0x279A in the image table


def test_DANGER_rom_overwrites_its_system_images_from_the_temp_area_so_our_updater_must_allow_only_0x2793(flash):
    for image_id, base in ((0x2790, 0x802000), (0x2791, 0x80D000), (0x2792, 0x803000), (0x279A, 0x80E000)):
        at = base - rb.FLASH
        image = rb.ready(flash[at:at + HDR + struct.unpack_from("<I", flash, at + SIZE)[0]])
        b = rb.boot(rb.place(flash, staged=image))
        assert b.copied == [image_id] and ("erase", base, 0x1000) in b.ops and b.flash[at:at + len(image)] == image


def test_lost_system_images_only_a_blank_image_table_stops_the_app(flash):
    blank = lambda a, b: flash[:a - rb.FLASH] + b"\xff" * (b - a) + flash[b - rb.FLASH:]
    b = rb.boot(blank(0x802000, 0x803000))
    assert (b.entry, b.refused) == (None, "image table: ic_type")
    for a, e in ((0x803000, 0x80D000), (0x80D000, 0x80E000), (0x80E000, 0x826000)):     # patch, secure boot, upper stack:
        assert rb.boot(blank(a, e)).entry == ENTRY                                      # the ROM still calls the app


def test_power_cut_in_the_copy_with_a_second_cut_in_the_retry_always_ends_with_the_new_image(flash, stock):
    """250 cases: every erase and the first header words, the last 20 operations, the rest at random; the second cut at random."""
    before = rb.place(flash, staged=stock)
    n, rng = rb.boot(before).steps, random.Random(5)
    points = [*range(1, 61), *range(n - 19, n + 1), *rng.sample(range(61, n - 19), 170)]
    cuts = 0
    for first in points:
        b = rb.boot(before, [first, rng.randrange(1, n + 1)])
        cuts += b.cuts
        assert b.entry == ENTRY and slot(b.flash, len(stock)) == stock, first
    assert cuts >= 2 * len(points) - 5          # a retry may find nothing left to do (first cut in the very last store)


def test_single_power_cut_back_to_an_older_image_and_five_cuts_in_a_row(flash, stock):
    old = rb.ready(rb.body(CA5.read_bytes())) if CA5.exists() else spoil(stock)
    before = rb.place(flash, app=old, staged=stock)
    n, rng = rb.boot(before).steps, random.Random(6)
    for cuts in [[rng.randrange(1, n + 1)] for _ in range(30)] + [[rng.randrange(1, n) for _ in range(5)] for _ in range(10)]:
        b = rb.boot(before, cuts)
        assert b.cuts == len(cuts) and b.entry == ENTRY and slot(b.flash, len(stock)) == stock, cuts


def test_during_the_copy_the_staged_image_is_the_only_good_one(flash, stock, monkeypatch):
    """A cut anywhere in the copy, then the temp area lost too: no app, unless only the flag stores
    were left (operations n-1 and n).  So nobody may touch it before the new app has run."""
    before = rb.place(flash, staged=stock)
    n = rb.boot(before).steps
    real, seen = rb._power_on, []
    monkeypatch.setattr(rb, "_power_on", lambda out, rom, cut: real(out, rom, cut) or seen.append(out.flash) or True)     # one power-on only
    for cut in (1, 2, 20, 35, 36, 100, n // 2, n - 2, n - 1, n): rb.boot(before, [cut])
    monkeypatch.undo()
    assert [rb.boot(rb.place(f, staged=b"")).entry for f in seen] == [None] * 8 + [ENTRY] * 2


@pytest.mark.skipif(not RAM_DUMP.exists(), reason="needs the ring's RAM dump")
def test_values_the_harness_assumes_are_the_rings():
    """OTP 0x20039B bit 3 allows the copy: set in the ROM's defaults, which the harness loads, and on the ring."""
    ram = RAM_DUMP.read_bytes()
    rom = rb.ROM_FILE.read_bytes()
    assert ram[0x20122C - 0x200000] == 7 and ram[0x202D03 - 0x200000] == 0xFF
    assert ram[0x20039B - 0x200000] & rom[0x42E6C + 0x20039B - 0x2000E8] & 8                # .data as 0x8D52 loads it
    assert not any(ram[0x1818:0x182C])                                                      # no patch hook on the copy
