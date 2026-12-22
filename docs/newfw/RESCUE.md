# Selector, rescue, start log: as built (NW7)

Design and reasons: `NF5-update-safety.md`. Code: `fw/selector.c`, `rescue.c`, `update.c`, `charger.c`, `startlog.[ch]`, `image.h`,
`cfg/flash_map.h`. Tests: `emu/test_rescue.py`. **Nothing here has run on a ring.**

## 1. Flash

| Range | Content | Written by |
|---|---|---|
| `0x800000`..`0x826000` | the ring's own system images, config, table | nobody |
| `0x826000`..`0x830000` | ROM image header (1 KB), selector at `0x826400`, rescue | the ROM, from a staged image |
| `0x830000`..`0x849000` | main: 64-byte header and code, at most 100 KB | rescue |
| `0x849000`..`0x84A000` | start log | selector, rescue, main's four functions |
| `0x84A000`..`0x84E000` | FTL: factory calibration (`0`..`0xE4`), settings | the ROM's FTL code only |
| `0x84E000`..`0x872000` | staging: **every** update file; between updates free for main's records | rescue, main |
| `0x872000`..`0x880000` | history | main |

Rules for main, because the ROM looks at `0x84E000` at every reset: the 4 bytes there must have bit 7 of byte 2 set and bit 0 of
byte 3 clear (or be blank). An update erases main's records there from the start, as far as the file is long: sync before asking for the rescue.

## 2. Start log

1024 little-endian words, filled upwards, `FFFFFFFF` = free. A start of main takes the next free word. Bytes, lowest first:

| Byte | `FF` | `00` | anything else (a torn mark) |
|---|---|---|---|
| 0 | not a start | main was started here | counts as a start |
| 1 | - | healthy | not healthy |
| 2 | - | go to rescue and stay | same as `00` |
| 3 | - | rescue's window is over: start main next | main stopped feeding (`0F`): open the window |

Words the rescue writes: `00FFFFFF` (window over), `00FF0000` (the same, first word after a full log was emptied, on a build that had been
healthy). A start is healthy when its low three bytes are `00 00 FF`. A build is *confirmed* when any word is healthy; every install erases the log.

## 3. Selector: what it does at every reset

1. Watchdog on, 4 s, reset all.
2. Last word asks for the rescue, or 3 starts since the last healthy one: **rescue, stays**.
3. Log full: **rescue, 60 s window**. Last word says "window over": go on with 5.
4. Last word has a timeout mark, or the power was gone: **60 s window**. "Power was gone" = the watchdog's latched lr (AON
   `0x1C4`/`0x1C6`) is 0, the SDK's own rule. `reset_reason_get()` does not work: the ROM patch's entry (`0x203832`) sets it to 0 after a
   "reset all" too.
5. Main's header and SHA-256, read past the cache: wrong or missing: **rescue, stays**.
6. Start mark into the log and read back; not there: **60 s window**. Then main's entry is called and its return goes to the ROM.

The window closes 60 s after the start or after the phone's last write. With main missing or bad it ends in "stays".
"Stays" ends only with an update; it survives a power loss.

## 4. Main

Header at `0x830000`, little-endian (`struct main_header`, `fw/image.h`):

| Offset | Size | Field |
|---|---|---|
| `00` | 4 | magic `43 4D 80 00` |
| `04` | 4 | length, header included |
| `08` | 4 | entry (`SystemInit`), inside the image |
| `0C` | 4 | board, `"RT09"` |
| `10` | 16 | version text |
| `20` | 32 | SHA-256 over bytes `00`..`20` and `40`..length |

The magic keeps a staged main invisible to the ROM ("not ready" and "obsolete" flags), also half erased or half written: from any
other header there the ROM takes an image id and stores its verdict at an address computed from it.

Main links `fw/startlog.c` and calls:

| Function | Effect |
|---|---|
| `start_healthy()` | this start counts as good, the build is confirmed |
| `start_go_to_rescue()` | marks and resets; the rescue stays |
| `start_phone_answered()` | the 72 h (15 min if not confirmed) start over |
| `start_feed()` | the only watchdog kick in main, from the app task at least every 2 s; at the time limit it marks and resets instead |

They are **compiled into main**, not called in the rescue area as NF5 4.2 / 4.3 has it. Then only the four bytes of section 2 are
frozen, no addresses and no calling convention, and a fault in one image cannot come from the other. Price: a main can be built that kicks by itself;
gate 2's test counts the kicks in the linked image. Call `start_healthy()` only after a phone was connected and answered.
A main that confirms itself and crashes later is not caught by the three starts, only by the window after a power loss.

## 5. Updates

Service `de5bf728`, as stock: `BC type len16 crc16 payload`, CRC-16 (Modbus) of the payload; one answer per packet, the same frame
with one status byte. Service `6e40fff0` answers only `03` (battery). `180A` has the versions. Advertised name `Circa rescue`, every second.

```
phone                                        rescue
1                                       ->   (answer 0)
2  kind u8, length u32, crc16, sum16    ->   0, or 2: too long
3  part u16 from 1, up to 1024 bytes    ->   part 1: what is it? 2 = refused, nothing erased.  Sector erased, written, read back
...
4                                       ->   crc and sum of the file, then the SHA-256 of what is in flash
5                                       ->   no answer: log erased, then
      main file:  copied from staging to 0x830000, last sector first, header sector last; reset
      slot image: "not ready" cleared in one store; reset; the ROM checks the hash again and copies it over 0x826000
```

| Status | Meaning |
|---|---|
| 0 | done |
| 1 | wrong order, part number or length; the transfer starts over at 1 |
| 2 | refused: size, board, version text, image id or header |
| 3 | CRC or sum |
| 4 | the flash did not take it |
| 5 | wrong hash (or, for a main, an entry outside it) |

**Main or slot image** is told by the image's first four bytes. For both the wrapper must say `RT09_V3.1`, the version text must begin with
`RT09_` (so hello is refused) and the lengths must agree. A slot image must also have: chip `0C`, flags `0981` (with or without "not ready"),
**id `0x2793`**, CRC field 0, the ROM's UUID, base `0x826000`, entry inside itself. The rescue sets "not ready" itself in what it
stages, whatever the file says, and never calls the ROM's own check, so the Timer 4/5 vector (`0x200063`) stays whole.
What protects the rescue from a bad slot image: these checks, the hash, and the ROM's second check. **Not** caught: a well-formed image for this
board that does not work. Install only stock or a tested rescue that way.

- Stock to ours: `first.bin` (rescue and main in one slot image) or `rescue.bin` with main afterwards, through Colmi's updater.
- Ours to ours: `start_go_to_rescue()` or the window, then the main file.
- Ours to stock: the same, then Colmi's file. Stock ignores the rest of the log and the staging area.

Slot images carry no "check at every start" flag (`0x200`): the slot's tail is main, which changes later.

A power cut while a file arrives leaves the installed main as it was. A cut while main is copied leaves the rescue; the file has to be sent again. A cut
while the ROM copies makes the ROM start over.

## 6. Differences from NF5 / PLAN17

| NF5 | Built | Why |
|---|---|---|
| main is written directly to its place | staged first, like a slot image | one path, and a bad file leaves the old main (gate 8). Costs main's records in the staging area |
| the kick, "healthy" and "go to rescue" live in the rescue | compiled into main | section 4 |
| start mark first, then the decision | decision first | the mark is one of main's starts; a rescue start leaves none |
| always-on watchdog armed by the selector | not armed | never seen working on the ring (NW4); a wrong period would reset the rescue itself. Main can arm it later |
| cold start through the reset reason | through the watchdog latch | section 3 |

## 7. Sizes (GCC 12.3.1)

| | Bytes | Budget |
|---|---|---|
| rescue + selector, SDK glue and 1 KB header included | 12,560 | 40,960 |
| RAM of the rescue (`.data` + `.bss`) | 1,520 | 8,192 |
| test main | 8,548 | 102,400 |
| `rescue.bin`, `first.bin` | 41,040, 49,588 | 147,536 |

## 8. Gates (NF5 section 7)

| Gate | State |
|---|---|
| 1 frozen rescue's SHA-256 | **skipped** until the first release; the two files' rescue is compared |
| 2 main's link, header, hash, one kick | pass, on the test main |
| 3 boots, answers, an hour, blank and random data | pass |
| 4 itself, stock, back | pass |
| 5 written ranges, calibration | pass |
| 6 faults in main | pass: fault at entry, in the task, in an interrupt; endless loop; assert; return at once; no advertising; heap used up |
| 7 power cuts | pass: every flash operation of a main update, every start-log mark, 25 places in the ROM copy |
| 8 bad files | pass: 27 kinds, with and without a main |
| 9 a day | **part**: rescue, 24 h (4 h run, 20 h skipped over). Main and the sleep share: skipped, need NW11 and NW13 |
| 10 ROM harness, exact file | pass; the harness stops at the selector's entry, `ringemu.py` goes on from its flash |
| 11 rescue alone | pass |
| 12 second reader of the disassembly | **skipped**: not a test. `arm-none-eabi-objdump -d --start-address=0x826400 fw/build/rescue.elf`, about 200 instructions |

## 9. Not known about the real ring

- Charger, pad, clock and ADC registers in `charger.c` are what stock writes in the emulator; the emulator accepts more than the chip does.
- One word stored to flash before the OS runs (NW4). If it does not take, main never starts, and the rescue's window opens again and again.
- That the watchdog latch is 0 after a power loss and kept over a "reset all". If never 0: no window at a cold start. If never kept: one at every reset.
- Time: SHA-256 of 100 KB before main starts is estimated below a second. The watchdog is kicked every 1 KB.
- The rescue does not sleep: the CPU idles, the 32 kHz sleep mode is off. A ring left in "stays" goes flat much sooner than with stock.

## 10. Frozen from the first install on

The rescue can be replaced (section 5), but a main or an app may meet an old one. Fixed: the flash map; section 2's bytes; main's header; the
packets and status codes; the name `Circa rescue`; the services and their layout (write at +2, notify at +4, its switch at +5).
