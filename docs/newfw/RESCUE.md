# Selector, rescue, start log: as built (NW7, NW7b)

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
byte 3 clear (or be blank). **After the ROM has installed a slot image, its staged copy still stands there whole, only "obsolete".** Erasing it as
it is can make the ROM install the damaged rest if the power fails (section 5), so main must first store 0 over `0x84E00C`..`0x84E01C`,
then over `0x84E004`, or leave the area alone. An update erases main's records there from the start, as far as the file is long: sync before asking for the rescue.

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

A log is *spoilt* when a free word stands below a used one, or one word has both byte 2 and byte 3 marked: no order of our writes leaves
that, but a cut erase, a zeroed sector or foreign bytes do. The selector opens the window on it and the rescue empties it at the window's end,
"was healthy" kept if a healthy word is left. The byte format is the one of NW7.

**A bit of the sector that stays 0** would make the log spoilt again after every erase. So whoever empties the log (the rescue at the window's end, an install) then looks at it: the
words up to such a bit are used up as "window over", one more goes behind them, and main starts as usual; the log is that much shorter. If the bit is in the
last word, or nothing gets erased at all, no log can be kept and main cannot start: the rescue then **stays** without erasing again, takes updates, and tries once more when it starts over (after
1 h without a write).

## 3. Selector: what it does at every reset

Watchdog on (4 s, reset all), then the first line that holds:

| # | Log and power | Goes to |
|---|---|---|
| 1 | log spoilt | rescue, 60 s window |
| 2 | last word has the rescue mark, also a torn one | **rescue, stays** |
| 3 | log full (1024 words) | rescue, 60 s window |
| 4 | since the last healthy start: 3 *bad* starts | **rescue, stays** |
| 5 | last word says "window over" (byte 3 = `00`) | main |
| 6 | last word has a timeout mark or a torn byte 3; or the power was gone | rescue, 60 s window |
| 7 | anything else | main |

"Main" also needs a whole main: header or SHA-256 wrong, read past the cache: **rescue, stays**. Then the start mark is written and read
back; not there: 60 s window. Main's entry is called and its return goes to the ROM.

A *bad* start has its start mark, is not healthy, and has byte 3 = `FF`. So a start that main's time limit ended is never bad: a silent main opens
the window every time. What else is bad depends on the build:

| Unhealthy start ended by | Next word in the log | Not confirmed | Confirmed |
|---|---|---|---|
| crash, hang (watchdog, warm) | another start, or none yet | bad | bad |
| power loss (cold: the window opened first) | the rescue's | bad | not bad |
| main's time limit (72 h, 15 min) | the rescue's | not bad | not bad |
| main's own reset (REBOOT, or 5 min of dead Bluetooth) | another start | bad | bad |

The last row leaves no mark of its own: the log shows a start followed by the next, as after a crash (main's BOOT frame says "asked for"). **One such reset does no harm:** main starts again at
once, and a start that a phone has confirmed is not counted at all. Only the third bad start in a row, with no confirmed one between, ends in "stays"; for a main whose Bluetooth
dies every time that is the way out, as the rescue advertises.

A crash is told from a power loss by the log alone: after a cold start the rescue's window comes first and leaves its word, after a crash main is
started again at once. A start that is not counted was therefore always followed by a 60 s window. The last start counts as a crash until its window
has closed: two crashes and then a power loss end in "stays". If the watchdog latch never showed a power loss (section 9), power
losses would count as crashes; if it were lost at each reset, every crash would open the window instead of counting.

"Power was gone" = the watchdog's latched lr (AON `0x1C4`/`0x1C6`) is 0, the SDK's own rule. `reset_reason_get()` does not work: the ROM patch's
entry (`0x203832`) sets it to 0 after a "reset all" too.

**First start after stock.** No install from stock erases the log's sector: the ROM erases only as many sectors as the file is long. Blank (as in the ring's
dump): main or the window, as above. Foreign bytes or zeros: practically always spoilt, so the window, then an empty log and main. A few
leftover bytes can pass for starts; three such words would mean "stays", which an update ends.

**Cut while the log is erased.** Holes or zeros: spoilt, so the window, then main; the build may have to be confirmed again.

The window closes 60 s after the start or after the phone's last write. With main missing or bad it ends in "stays".
"Stays" ends only with an update; it survives a power loss.

The rescue starts over (watchdog reset, back to the same state) after **1 h** without a write from a phone, whatever the Bluetooth stack says; it drops a
phone that has written nothing for **3 min**, so that another can connect; it tries to advertise again on every turn of its task (at least every 2 s)
while no phone is there and advertising is off. An app that keeps the link open without a transfer has to write something, such as command `03`, every 3 min.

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

**Main must set the charger itself, first thing in `main()`**, before Bluetooth and before anything that can fail: on a direct start nobody else has.
After its own reset the chip's current limit is 128 mA, for a 14 mAh cell. Call `charger_setup()` of `fw/charger.c`, the rescue's own function: it writes `02` = `01` (16 mA), then
`05` = `1A` (chip watchdog off), the rest, and `01` = `A4` (charging on) last and only after `02` was read back. Repeat it when power appears and now and
then: it writes only what differs. When a read fails it gives seven clocks on SCL and gives up without an error; the next call finds the bus free, or the one after it (section 9). It blocks for some ms; one task only.

Main links `fw/startlog.c` and calls:

| Function | Effect |
|---|---|
| `start_healthy()` | this start counts as good, the build is confirmed |
| `start_go_to_rescue()` | marks and resets; the rescue stays |
| `start_phone_answered()` | the 72 h (15 min if not confirmed) start over |
| `start_feed()` | the only watchdog kick in main, from the app task at least every 2 s; at the time limit it marks and resets instead |

Between that mark and the reset `start_feed()` calls `start_ending()`, an empty weak function; main defines it to write its pending records.

They are **compiled into main**, not called in the rescue area as NF5 4.2 / 4.3 has it. Then only the four bytes of section 2 are
frozen, no addresses and no calling convention, and a fault in one image cannot come from the other. Price: a main can be built that kicks by itself;
gate 2's test counts the kicks in the linked image. Call `start_healthy()` only after a phone was connected and answered.
A main that confirms itself in each start and crashes later is not caught by the three starts, only by the window after a power loss.

## 5. Updates

Service `de5bf728`, as stock: `BC type len16 crc16 payload`, CRC-16 (Modbus) of the payload; one answer per packet, the same frame
with one status byte. Service `6e40fff0` answers only `03` (battery, up to 10 s old: only the app task uses the bus). `180A` has the versions. Advertised name `Circa rescue`, every second.

```
phone                                        rescue
1                                       ->   (answer 0)
2  kind u8, length u32, crc16, sum16    ->   0, or 2: too long
3  part u16 from 1, up to 1024 bytes    ->   part 1: what is it? 2 = refused, nothing erased.  Sector erased, written, read back
...
4                                       ->   crc and sum of the file, then the SHA-256 of what is in flash
5                                       ->   log erased (if that fails: 4, and nothing else is touched), then no answer:
      main file:  copied from staging to 0x830000, last sector first, header sector last; reset
      slot image: "not ready" cleared in one store; reset; the ROM checks the hash again and copies it over 0x826000
```

| Status | Meaning |
|---|---|
| 0 | done |
| 1 | wrong order, part number or length; the transfer starts over at 1 |
| 2 | refused: size (also one that is no multiple of 4), board, version text, image id or header |
| 3 | CRC or sum |
| 4 | the flash did not take it |
| 5 | wrong hash (or, for a main, an entry outside it) |

**Main or slot image** is told by the image's first four bytes. For both the wrapper must say `RT09_V3.1`, the version text must begin with
`RT09_` (so hello is refused) and the lengths must agree. A slot image must also have: chip `0C`, flags `0981` (with or without "not ready"),
**id `0x2793`**, CRC field 0, the ROM's UUID, base `0x826000`, entry inside itself. The rescue sets "not ready" itself in what it
stages, whatever the file says, and never calls the ROM's own check, so the Timer 4/5 vector (`0x200063`) stays whole.
**Every image's length must be a multiple of 4.** After a staged image the ROM looks for the next one right behind it with a half-word read (`0x4C42`): at an odd
address that faults at every power-on, before the copy and before any watchdog: a dead ring. A length of 4n + 2 would install, but nothing makes such files, so it is refused too.

**Before the first erase of a transfer** the rescue stores 0 over the staged UUID (`+0C`..`+1B`), reads it back, then over the id word (`+04`). Otherwise a cut in
the erase could give "not obsolete" back to the image installed last, with "check the hash" clear, and the ROM would copy the damaged rest over the selector. The UUID
goes first because an id half way to 0 can be `0x2790`..`0x2792`, a system image. Id 0 is safe: the ROM keeps its code for a refused image only for the ids
`0x278D`..`0x279A` (`0x4C7A`: at `0x20005D`..`0x20006A`), else it stores nothing.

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
| rescue + selector, SDK glue and 1 KB header included | 13,372 | 40,960 |
| RAM of the rescue (`.data` + `.bss`) | 1,520 | 8,192 |
| test main | 8,552 | 102,400 |
| `rescue.bin`, `first_stub.bin` (rescue and test main) | 41,040, 49,592 | 147,536 |

## 8. Gates (NF5 section 7)

| Gate | State |
|---|---|
| 1 frozen rescue's SHA-256 | **skipped** until the first release; the two files' rescue is compared |
| 2 main's link, header, hash, one kick | pass, on the test main |
| 3 boots, answers, an hour (then starts over), blank and random data | pass |
| 4 itself, stock, back | pass |
| 5 written ranges, calibration | pass |
| 6 faults in main | pass: fault at entry, in the task, in an interrupt; endless loop; assert; return at once; no advertising; heap used up |
| 7 power cuts | pass: every flash operation of a main update and of a second update over an installed image, every start-log mark, 25 places in the ROM copy |
| 8 bad files | pass: 33 kinds, with and without a main |
| 9 a day | **part**: rescue, 24 h (4 h run, 20 h skipped over). Main and the sleep share: skipped, need NW11 and NW13 |
| 10 ROM harness, exact file | pass; the harness stops at the selector's entry, `ringemu.py` goes on from its flash |
| 11 rescue alone | pass |
| selector's table | pass: the compiled selector against a model written from section 3, for every bit-subset of every mark after 0..3 earlier starts of four kinds, warm and cold; full, zeroed, half-erased and random logs |
| 12 second reader of the disassembly | **to do again**: a first reading of the built code led to NW7b, which changed the selector (NW13b and NW13c did not: `0x826400`..`0x826618` is byte for byte the same). `arm-none-eabi-objdump -d --start-address=0x826400 fw/build/rescue.elf`, about 240 lines |

## 9. Not known about the real ring

- A chip that holds SDA low, after a reset in the middle of a transfer: seven clocks on SCL a try free it (`bus_free` in `charger.c`; tested with a model of the chip only). Not the usual nine: in the
  acknowledge of a written byte the first clock ends the acknowledge, the eight bits of `FF` follow, and the ninth clock is the next acknowledge: SDA held again, and `FF` in the charger's next register at every try
  (`06` = `FF` cuts the battery off). Seven clocks never shift in a whole byte, and the next start drops the part: it does not matter whether the chip stores a byte at its eighth bit or at its acknowledge.
  A write is free after one try; a read after two at most, and then the charger is set up at the third, up to 10 s after the start.
  Stock does it differently: half-clocks of 1 ms, SDA toggled too, and only after ten failures.
  One that never lets go: the rescue still advertises and updates, but the charger stays as it is.
- Charger, pad, clock and ADC registers in `charger.c` are what stock writes in the emulator; the emulator accepts more than the chip does.
- One word stored to flash before the OS runs (NW4). If it does not take, main never starts, and the rescue's window opens again and again.
- What a cut erase really leaves in a sector: the tests take bytes that are old or erased, the selector's also zeros and noise.
- That the watchdog latch is 0 after a power loss and kept over a "reset all". If never 0: no window at a cold start. If never kept: one at every reset.
- Time: SHA-256 of 100 KB before main starts is estimated below a second. The watchdog is kicked every 1 KB.
- The rescue does not sleep: the CPU idles, the 32 kHz sleep mode is off. A ring left in "stays" goes flat much sooner than with stock.

## 10. Frozen from the first install on

The rescue can be replaced (section 5), but a main or an app may meet an old one. Fixed: the flash map; section 2's bytes; main's header; the
packets and status codes; the name `Circa rescue`; the services and their layout (write at +2, notify at +4, its switch at +5).
