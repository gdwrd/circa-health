# NF5: update, recovery and never bricking the ring

Research of 2026-12-22 for the from-scratch R09 firmware. Nothing was sent to a ring, nothing in the repo was changed.

Marks: **[D]** read in the ROM dump's disassembly here (address given); **[R]** run here: the ROM's own code in unicorn on a
copy of the ring's flash dump (section 9); **[E]** seen in `ringemu.py`; **[S: …]** a named source; **[G]** guess.

## 1. Answer

1. **Yes, it can be made brick-safe against a bad *main* firmware, not against a bad *rescue* part.** The ROM has no rescue
   loader we can use as is, but it calls the app's entry point as a plain function before anything else of the app runs
   ([D] `0x4108` -> `0x4B60`). A 76-byte selector there can start either "main" or a fixed "rescue" program. Shown under the
   ROM's boot code: a main that hangs is started three times, then rescue comes up and stays [R].
2. **The ROM's copy step is power-fail safe.** 250 power cuts in the copy (all early steps, all late steps, samples between),
   each followed by a second cut in the retry: 250 of 250 ended with the right image installed. Another 60 cuts while stock
   replaced the new firmware: 60 of 60 [R]. This settles the "power loss: unknown" rows in `docs/FIRMWARE-R09.md` 9.3 / 9.4,
   as far as the ROM code goes (the flash chip's analogue behaviour at the cut is not modelled).
3. **There is no radio fallback in the ROM.** With no valid app the ring does not advertise. The only ROM download mode is a
   UART behind a strap pin, on pads nobody has mapped inside the epoxy.
4. **Stock can always be put back** from the new firmware: stage it, mark it, reset; the ROM does the rest [R].
5. **Updates to main need no ROM copy at all.** Rescue writes main's area directly. An interrupted update leaves rescue
   running and advertising.
6. Residual risk: one event, the first install of a rescue that is itself wrong, plus rare hardware cases (section 8).

## 2. What the ROM does at a reset

`T` = update temp area `0x84E000`, `A` = app slot `0x826000`, table = OTA header at `0x802000`.

| # | Step | Where | Note |
|---|---|---|---|
| 1 | Wake from deep sleep? Jump back into RAM code | [D] `0x4EFE`, AON register 0 bit 1 | the app entry is **not** run on a wake |
| 2 | ROM `.data` / `.bss` set up | [D] `0x4F2E` | so every ROM patch hook pointer is 0 from here to step 7 |
| 3 | Strap pin: AON `0xE6` bit 13 polled for up to 100 ms | [D] `0x37BA` | low: flash images are skipped, ROM comes up as an HCI-over-UART controller |
| 4 | Count images in `T`: walk from `T`'s first byte, each must pass the test below, up to 10 back to back | [D] `0x4C2C`, `0x4C10` | first miss ends the walk |
| 5 | **Copy** them (last to first), then reset | [D] `0x4940` -> `0x498E` -> `0x3F07E` | needs OTP byte `0x20039B` bit 3: set in the ROM default and on the ring (`8B`) |
| 6 | Load and run the "secure boot" image (id `0x2791`, `0x80D000`), check the others | [D] `0x4992`..`0x4A6C`, `0x5362` | |
| 7 | Load and enter the ROM patch (`0x2792`) | [D] `0x4ED0` | |
| 8 | **Call the app's entry** (`exe_base` \| 1) as a function; it registers `app_main` and returns | [D] `0x4104`..`0x4108`, `0x4BD0` | before `os_init`; stack is the ROM's |
| 9 | Watchdog on, only if OTP `0x20037A` bit 4 is set | [D] `0x4124`..`0x412A` | ROM default `CF`: **bit clear = no watchdog**. The app's `SystemInit` makes it `DF` |
| 10 | FTL init, upper stack, lower stack, `app_main`, scheduler | [D] `0x550C`..`0x5636` | |

Consequence of 8 and 9: **a fault in the first lines of an app hangs forever with no watchdog** (the HardFault handler spins at
`0x4782`; OTP `0x2003C2` = `28` on the ring, reset bit clear). New code must start the watchdog itself, first thing.

### 2.1 Copy, start, refuse

| Condition | Copy from `T` | Start of the app |
|---|---|---|
| `ic_type` `0x0C`, chip UUID, image id equal to the expected one | required [R] | required [R] |
| `ctrl_flag` bit 7 "not ready" clear | required [R] | required [D] `0x8A94` |
| `ctrl_flag` bit 8 "not obsolete" set | required [D] `0x4C14` | not looked at |
| Header + payload <= the table's size for that id | required; one word over is refused **before** any erase, exactly `0x24000` is taken [R] | required [D] `0x49E2` |
| SHA-256 (or CRC16) | only if `ctrl_flag` bit 9 is set. Bit clear: an image with a flipped bit was installed and started. Bit set: refused, old app kept [R] | same: bit 9 set and one damaged byte = **not started** [R] |
| `image_base` / `exe_base` agree with the slot | **not checked.** The RY02's image staged here was copied and jumped to `0x824402`, inside the upper stack: dead ring [R] | not checked |
| Version, signature | not checked | not checked |

The copy itself, `0x3EFAC` [D][R]: erase all target sectors (header first), write 12 header bytes with "not ready" set, verify,
write the rest, verify, clear "not ready" on the target (`0x3F1B4`), clear "not obsolete" on the staged copy (`0x3F1BA`), reset
`(3, 0x0D)`. For ca0005: 35 erases, 35,147 writes. At 249 of the 250 cut points the app slot alone would not start: the
**staged copy is the only good image during the copy**, and the ROM, not the app, retries. No write tried to turn a 0 into a 1.

- The ROM patch **cannot** hook the copy: it runs after it, and `0x201818`..`0x201828` read 0 on the running ring too. The
  "patch may hook this" caveats in `emu/README.md` can go.
- If the flash refuses to erase or write, the ROM logs it and boots on with whatever is there. It tries again at the next reset [D].
- The copy accepts **any** image id from `0x2790` to `0x279A`: a staged secure-boot image and an upper stack were each written to
  their slots [R]. Powerful, and the reason an updater must allow only `0x2793`.

### 2.2 No valid app

| Case | Result |
|---|---|
| App slot blank, `T` blank | nothing is started [R]. The config block sets `stack_en` = 1 (item `0x178`), so the ROM does not even open its HCI UART by itself [D]. No upper stack (the app registers it), no advertising |
| Strap pin low at reset | HCI over UART: `0x3F0E` clears `stack_en` [D]. This is Realtek's download mode; default UART pads `P3_0` / `P3_1` [S: datasheet, via `emu/R09-hardware.md` 3.1] |
| Software request for the same mode | exists: `set_hci_mode_flag` `0x8A1C`, AON 2 bit 7 [D]. Useless on a sealed ring and a trap: never call it |
| DFU over Bluetooth in the ROM | **none.** Realtek's "normal OTA" is `dfu_main()` **linked into the app** and entered from it [S: `emu/sdk-ref/8762e/system_rtl876x.c:412`] |
| OTA header, or upper stack, lost | header blank: nothing starts [R] |
| Secure boot image or ROM patch blank | the app is still started [R]; without the patch the radio may misbehave [G] |

**Which pin is the strap?** `P0_3` (LOG_UART TX, internal pull-up): "Pull-down to bypass executing program code in flash" [S: RTL8762E
datasheet, pin table, in `emu/sdk-ref/r09/realtek/`]. Where `P0_3`, `P3_0` and `P3_1` come out on this ring is unknown.
Reachable through the charging contacts? Nothing says so, and the contacts feed the charger chip's input. **[G]: no.**

### 2.3 Places a loader could live

| Place | Runs before the app | Overwritten by an app update | Verdict |
|---|---|---|---|
| **Secure boot slot** `0x80D000`, 4 KB (528 bytes used, plain code, run from RAM `0x214000` at every boot, no integrity bit) | yes [D][R] | no | A real first stage. But 3 KB cannot hold a Bluetooth updater, it can only choose; it runs after the copy; the vendor's code in it sets up factory-data pointers. Changing it adds a second thing that can kill the ring. **Not needed** |
| App data slots `0x2794`..`0x2799` | no | no | six empty table entries; using them means rewriting the table at `0x802000`, whose loss is fatal. No |
| ROM patch slot | yes | no | RAM part encrypted, key unreadable. No |
| Dual bank ("bank switch") | - | - | Supported by the ROM ([D] `0x8B7A`: temp size 0, or equal bank sizes) and **not used** by this ring (`0x48000` / 0, temp `0x24000`). Even in that mode the ROM falls back only on a bad header or checksum, not on a crash ([D] `0x4DAE`..`0x4E12`), and it needs config and table rewritten. No |
| **Head of the app slot** | yes, it *is* the app | only by a staged `0x2793` image | **chosen**, section 4 |

Flash size is settled: the ROM's flash record in the RAM dump (`0x201258`) holds id `5E 32 13` and size `0x80000`: 512 KB.

Realtek's documents: the SDK site needs a login and the mirror of the RTL8762C OTA manual refused the fetch, so neither was read.
Search extracts agree with the code above: without bank switching the OTA_TMP region is the backup and must hold the largest
image ([RTL8762C OTA User Manual](https://usermanual.wiki/Document/RTL8762C20OTA20User20Manual20EN.901559031/html), extract only).

## 3. Options for the update path

Flash and RAM figures are estimates [G] unless marked; NF1 / NF6 should replace them from a real link.

| | (i) Colmi's `BC` protocol | (ii) Realtek DFU service | (iii) Selector + rescue |
|---|---|---|---|
| What | service `de5bf728`, packets 1..5, stage, check, mark, reset | SDK `dfu_service.c` + `dfu_flash` | (i)'s protocol inside a fixed part that updates never touch |
| Flash | 3..5 KB on top of the BLE code | 6..10 KB; `dfu_flash` source is not in our SDK copy | about 20..30 KB (own GATT set-up, `BC`, charger init), 40 KB reserved |
| RAM | 1 KB packet buffer + state | page buffer (size not in our SDK copy) | none while main runs: only one of the two is ever started |
| Phone side | works today (`RingLab.kt` `flashFirmware`; the web flasher) but for the version rules in `installRefusal` | new phone code | as (i) |
| Emulator | whole path runs today (`--ota`, real upper stack) | the fake phone cannot speak it | as (i), plus the ROM harness of section 9 |
| Bad main | **dead ring** | **dead ring** | recovers |

The protocol is not the safety problem; where it lives is. Take (iii) with (i) inside. (ii) brings nothing.

## 4. The design

### 4.1 Flash

| Range | Size | Content | Written by |
|---|---|---|---|
| `0x800000`..`0x826000` | 152 KB | reserved, config block, table, patch, secure boot, upper stack | **nobody, ever** |
| `0x826000`..`0x830000` | 40 KB | ROM header (1 KB), selector, rescue | only the ROM, from a staged `0x2793` image |
| `0x830000`..`0x849000` | 100 KB | main, linked there, with its own header: magic, length, SHA-256, version, board | rescue only |
| `0x849000`..`0x84A000` | 4 KB | start log: one word per start, plus "healthy" and "go to rescue" marks | selector, rescue; main only through a rescue function |
| `0x84A000`..`0x84E000` | 16 KB | FTL (factory calibration, settings) | ROM FTL code; main must not call `ftl_save` below offset `0xE4` |
| `0x84E000`..`0x872000` | 144 KB | free for main's records; rescue takes it back to stage stock or a new rescue | both |
| `0x872000`..`0x880000` | 56 KB | history | main |

**Rule for the temp area:** its first 12 bytes must never look like a ready image. `FF…` and a text magic were both ignored by
the ROM [R]. Rescue erases the first sector before it stages anything.

Block protection can guard the lower half in hardware: the ROM has `flash_set_block_protect_locked` `0x8916`, and for this chip type
the ROM's own level 6 means the lower 256 KB ([D] `0x8756`). That covers system images, config and rescue. The ring runs with
level 0 (OTP `0x20034D` = `06`). The ROM lifts protection before its copy ([D] `0x3F090` -> `0x87EE`). **Optional, untested; not in
the first build**: if lifting it failed, the ROM copy could no longer replace anything.

### 4.2 Selector (runs at the app entry, in this order)

1. Start the watchdog (4 s, reset all). Registers only, no OS needed.
2. Write a start mark. The primitive is a word store to the uncached address `0x018xxxxx`, as the ROM's copy does [D] `0xA88A`.
3. Go to rescue if any holds: "go to rescue" mark; three starts without a "healthy" mark; main's header or SHA-256 wrong; the start
   log is full or unreadable.
4. Else call main's entry and return its result to the ROM. Main then starts exactly as if the ROM had called it.

The counter is in flash because app RAM does not survive a reset on this chip (`docs/FIRMWARE.md`: "loses power at every reset"),
and a flash mark also survives a flat cell. AON registers survive only in part. Wear: rescue erases the log once per about 1,000 starts.

"Healthy" is set only after a **phone** has connected, been answered, and then confirmed with one command. A build that boots but
never advertises is therefore never healthy.

### 4.3 What starts the ring again when main goes wrong

| Main's fault | Who resets | Then |
|---|---|---|
| Crash or hang, watchdog on | watchdog, 4 s | 3 starts, rescue |
| Crash before main's own set-up | the selector's watchdog | same |
| Runs well but Bluetooth is dead | **kick rule**: the only code that may kick the watchdog is a small function in the rescue area; it refuses 72 h (15 min on an unconfirmed build) after the last answered phone link | reset, rescue advertises 60 s, main again |
| Sleeps for good, or kicks forever by itself | the always-on watchdog (`0x40000190`: can count in deep sleep, 18-bit period, about 2..10 min [S: `rtl876x.h:915`]). Stock does not use it; armed by the selector. Untested on the ring [G] | same |
| All of these fail | the cell runs flat, then the charger gives a cold start | **every cold start gives a 60 s rescue window before main** |

The charger chip has a third, independent watchdog: if the host stops writing to it, it cuts battery **and** input from the system
for 2 or 4 s [S: MP2662 datasheet p. 20, REG05 b7..5]. That is a true power cycle. Stock has it off (`05` = `1A`). It costs about 8 µA
(NF3) and resets the charge settings, so at most use it during the trial of a new build. Not in the first design.

**No magic gesture.** The ring has no button, and "put it on the charger" is the only input. It is needed only as: charger on after a
flat cell = cold start = rescue window. Detecting plug-in while main runs would again rely on main.

### 4.4 Rescue

- Same service, same `BC` packets, same device information as today, version text `RT09_NF_rescue_<n>`. Always connectable, no
  bonding, 1 s advertising.
- Two kinds of file, told apart by the header, never by the phone's word:
  - **main**: written straight to `0x830000`, header sector last, SHA-256 checked, then reset. No ROM copy, no temp area.
  - **`0x2793` image** (stock, or a new selector + rescue + main): staged at `0x84E000`, ROM `check_image_chksum`, "not ready"
    cleared, reset.
- Refuses: other image ids, `image_base` other than `0x826000`, `exe_base` outside the slot, wrapper hardware other than
  `RT09_V3.1` (always, unlike stock, which skips it for kind 4), staged images over `0x24000`.
- **Must set up the charger.** After its own reset the MP2662 has charging **disabled** (REG01 b3 = 1) and a 128 mA default current for a
  14 mAh cell. Rescue writes `02` = `01`, then `05` = `1A`, then enables charging as stock does (NF2 section 4), each with a timeout, and
  advertises whatever the I2C bus does.
- Touches nothing else: no sensors, no history, no FTL writes of its own.
- Uses only the ring's own patch and upper stack, which no update of ours replaces.

Main contains **no updater**. On "update", main writes the "go to rescue" mark and resets. So the code that updates the ring is
always the same proven bytes.

### 4.5 What this can and cannot save

| Saves | Does not save |
|---|---|
| Any crash, hang, endless restart or silent radio in main | a bug in selector or rescue |
| An interrupted or corrupt main update, at any point | main erasing or overwriting `0x800000`..`0x830000` (rule and gate 5; block protection later) |
| Main too big, or for the wrong board | FTL damage bad enough to stop the ROM's own FTL start (not seen, section 6) |
| A flat cell | a dead cell, charger chip or radio |
| A wish to go back to stock | the factory calibration, if main overwrites it and no copy was kept |

**Security:** rescue takes any well-formed file from any phone in range, as stock does today. A signature check would close this and add
one more way to lock ourselves out. Left out; owner's decision.

## 5. The way back to stock

| Question | Answer |
|---|---|
| Size | stock body `0x2196C` bytes; app slot and temp area `0x24000` each. Fits with 9,876 bytes to spare |
| Who decides | our updater. The wrapper, hardware string, version and sum are not known to the ROM; it needs a clean `0x2793` header with "not ready" cleared |
| From new firmware to stock | done under the ROM from a slot filled to `0x24000`: stock installed, started, equal byte for byte; also after 60 random power cuts [R] |
| The tail of our image | sectors above stock's end keep old bytes; harmless, stock does not use them (`docs/FIRMWARE-R09.md` 7.3) |

**Keep untouched so stock works afterwards:**

| Area | Why |
|---|---|
| `0x801000` config block | Bluetooth address **and the flash layout**. With it blank, stock restarted 71 times in 7 s under the real kernel [E] |
| `0x802000`..`0x826000` | table, patch, secure boot, upper stack |
| FTL logical `0x0`..`0xE4` | factory calibration (`docs/FIRMWARE-R09.md` section 3); the dump of our ring is the only other copy |
| FTL `0x200`, `0x400` | stock's clock and settings; may be lost, stock takes defaults |
| `0x872000`..`0x880000` | not needed: with random bytes there stock still boots and answers [E]. Wipe it before going back, or stock may report nonsense days [G] |

## 6. Failure modes

"Harness" = the ROM harness of section 9. "To write" = no such test exists yet.

| Failure | Mitigation | Proof |
|---|---|---|
| Link or power lost while staging | "not ready" stays set until the ROM's check has passed | ROM ignores `0x0981` [R]; `test_damaged_image_is_not_installed` |
| Power lost between check and reset | either flag state is safe | [R] both states |
| Power lost in the ROM copy | ROM retries from the staged copy; do not touch `T` until the new image has run | [R] 250 double cuts + 60 |
| Staged copy decays between check and copy | set bit 9 on staged files? **No**: it would also stop a rescue with one bad byte from starting. The window is one second | accepted |
| Power lost while rescue writes main | main's header goes last; bad hash = rescue | to write: cuts at every sector |
| Cell too low | the ROM copy: draw is low and the cut is safe. Policy: below 30 % only on the charger (today's phone rule); rescue updating main: no limit needed. For the **first install: on the charger, above 50 %** | policy |
| Image too large | ROM refuses before erasing; stock's handler refuses a file over `0x24050`, smallest `0x2800` | [R]; [E] both limits run here |
| Wrong board | rescue checks `image_base`, `exe_base`, hardware text. **The ROM does not** | [R] RY02 image kills an R09 |
| Boots, never advertises | not confirmed, kick rule | to write: main with advertising removed |
| Crashes after hours | watchdog + unhealthy starts. A confirmed build that later crashes three times: count starts since the last answered link, not since install | to write |
| Drains the cell flat | MP2662 holds the system rail with an empty cell once powered [S: datasheet p. 15 ff., power path]; cold start, rescue window first; rescue enables charging | charger model exists; **an empty cell is not modelled**. Ring test: stock already does this in use [G] |
| Main leaves the I2C bus stuck or a sensor on | rescue advertises first, then tries the charger with a timeout | to write: bus held low |
| Main uses the charger's ship mode | only the charger wakes it: a cold start | datasheet p. 21 |
| Watchdog left off | selector starts it; the gate greps the image for other writes to `0x40006000` and `0x40000190` | to write |
| FTL blank, zeroed, random, half damaged | the ROM's own FTL code re-formats and goes on: stock booted and answered in all five cases, model and real kernel, no reset [E]. Calibration then falls to defaults | done here; repeat with rescue |
| Start log damaged | anything unexpected = rescue | to write |
| Rescue itself fails | nothing | gates 1..4; keep it small and frozen |

## 7. Release gate

Run in order. A failure stops the release. "K/S/ROM" = needs the real kernel / the ring's real upper stack / the ROM dump.

**Emulator, every build**

| # | Check | Needs |
|---|---|---|
| 1 | The first 40 KB equal the frozen rescue's SHA-256 (after the first release) | - |
| 2 | Main: link range, header, hash, size; no imports from the rescue area but the published function table | - |
| 3 | Boots from `flash_r09.bin`: seven or fewer services, advertising on, connects, answers, no crash or reset in one hour; again from blank and from random history, FTL and app RAM | K, S |
| 4 | Update to itself, then to stock, then back to it, through the BLE stack | K, S |
| 5 | Every flash erase / write of the whole run is inside the allowed ranges; nothing in `0x800000`..`0x830000`, FTL `0x0`..`0xE4` unchanged | K |
| 6 | Faults put into main: HardFault at entry, in a task, in an interrupt; endless loop with interrupts off; assert; advertising off; heap used up. Each must end in rescue, connected, taking an update | K, S, ROM |
| 7 | Power cut in every sector of a main update, and in the ROM copy | ROM |
| 8 | Damaged, short, over-long, wrong-board and wrong-id files refused, old state kept | - |
| 9 | 24 h simulated wear: no reset, kick gap under 2.5 s, heap floor stable, sleep share as planned (NF3) | K |

**Extra for the first build and for any change to selector or rescue**

| # | Check |
|---|---|
| 10 | The ROM harness boots the exact file: copy, selector, main; main missing; main hung |
| 11 | Rescue alone passes 3, 4, 7 and 8 with main erased |
| 12 | A second person or agent reads the selector's disassembly against section 2 |

**On the ring, in this order**

| # | Step | Pass |
|---|---|---|
| 13 | Before: ring runs a build with memory read; compare config block, table, FTL and calibration with the saved dump; sync history | equal |
| 14 | On the charger, above 50 %: install **rescue only** (no main) through today's updater | rescue advertises, version reads, battery and charging right |
| 15 | From rescue: install stock. Read back the flash if stock is a `ca` build | stock works, settings and temperature sane |
| 16 | Rescue again; leave it 24 h, off and on the charger; reconnect several times | still there |
| 17 | From rescue: a test main that only blinks its log, then one that **hangs on purpose** | rescue is back after three starts |
| 18 | Test main whose Bluetooth is off | rescue is back after 15 min |
| 19 | Real main; update to itself twice; back to stock; forward again | all pass |
| 20 | Let the cell run flat once with rescue, once with main; put on the charger | rescue window each time |
| 21 | 48 h on the desk | then wear it |

Step 14 is the only step with no way back. Everything after it has one.

### 7.1 Emulator gaps that make a gate untrustworthy today

| Gap | Affects | To do |
|---|---|---|
| The boot copy in `ringemu.py` is a Python model; ROM code from reset to the app's entry does not run there | 6, 7, 10 | bring section 9's harness into `emu/` as a test |
| `ringemu.py` expects the vendor's start (`SystemInit`, `app_pre_main`, `app_main`) and keeps **app RAM across a reset**; the ring loses it | 3, 6 | call the entry as the ROM does; fill app RAM with noise at every reset |
| Watchdog is modelled as on from boot; on the chip it is off until someone starts it | 6 | model off, on by register |
| Always-on watchdog not modelled | 6 | add, then confirm on the ring |
| Radio and lower stack are Python: "advertises" means the stack asked for it | 3, 4 | only steps 14 and 16 prove it |
| ROM patch does not run (encrypted): it replaces heap, timer, queue and reset functions | 3, 9 | read `0x203800`, `0x3C00` bytes off the ring (`emu/README.md`), run it |
| Deep sleep, wake-up and real current not modelled | 9, 20 | ring only |
| Flash: no half-programmed bits, no wear, no time in the model kernel | 7 | the harness leaves half-erased sectors; weak bits stay open |
| Empty cell and charger power path not modelled | 20 | ring only |

## 8. Residual risk

| Risk | Size | Why accepted |
|---|---|---|
| Rescue fails on the real ring in a way the emulator cannot show (radio start, patch, deep sleep) | the main one, once | step 14; smallest possible image; no deep sleep in rescue v1 (costs battery, removes a failure) |
| A stray pointer in main erases rescue | low | flash code only in one module; gate 5; block protection once proven |
| Power dies again and again exactly in the copy | very low | each try restarts cleanly |
| Two rare things at once, for example a flash cell failing under rescue | very low | stock has the same exposure |

Not claimed: "cannot brick". No scheme here survives a wrong rescue on a ring that cannot be opened. A second, sacrificial R09 for
steps 14..18 would remove most of that risk for the price of one ring.

## 9. How it was checked

- **ROM harness** (temporary script, about 90 lines, not in the repo). Unicorn Cortex-M0; ROM dump at 0; the ring's flash dump mapped at
  `0x800000` and `0x1800000`; ROM `.data` from the dump; layout from the config block; OTP `0x20039B` from the RAM dump. Runs ROM
  `0x4D40` (step 4..6), then `0x4B60(0x2793)` (step 8).
  Stand-ins: logging, lock / unlock, the block-protect lift `0x87EE`, patch decryption (returns "ok"), sector erase `0x9FCE`, flash read
  `0xA60C`. Writes go through the ROM's own code and are checked for 0 -> 1. A cut during an erase leaves about half the sector's bytes
  erased. **Assumed: eFuse reads all ones** at `0x202CE8`; the RAM dump shows that for the bytes the secure boot test uses.
- **Unhacked dump:** boots, starts `0x826400`, writes nothing.
- **Selector:** a `0x24000`-byte image with a 76-byte selector was accepted by the stock updater in `ringemu.py` (file `0x24050`), then
  copied and started by the harness. After six starts the slot differed from the file in three counter words and the ready flag only.
  Its targets were stubs, not real firmware; it has no watchdog start and no hash check yet.
- **FTL and history tests:** `ringemu.py --flash` with altered dumps, stock image, both kernels, 7 s.
- Repo tests rerun: `emu/test_r09_full.py -k "test_update_on_the_ring_flash_installs_restarts_and_answers or flash_is_laid_out"`:
  13 passed. The other cited tests were read, not rerun.

## Open questions

| Question | What settles it |
|---|---|
| Does the ROM-style word store to `0x018xxxxx` work from the app's entry on the chip | the ROM does it a moment earlier in the same boot; a `ca` build that writes one counter word there at entry, on the ring |
| Does the watchdog run when started that early, and in deep sleep | same `ca` build: hang on purpose at entry **only** after a write-once "tried" word, so it hangs once |
| Always-on watchdog: works, and survives a watchdog reset | same build, armed, not fed, read the latch (`A1 12`, AON `0x1CC`..) |
| How big is a minimal rescue | NF1 / NF6: link one |
| Does the encrypted patch change anything rescue uses | dump `0x203800` from the ring |
| Can main live in 100 KB | NF6's size plan. If not: rescue to 32 KB, or main's tables in the temp area |
| Does the ring start with an empty cell on the charger, and how soon | let the current ring run flat once, on stock or a `ca` build |
| Is any pad of the ring on `P0_3`, `P3_0`, `P3_1` | an opened (sacrificial) ring |
| Block protection on this flash chip | read the status register, then set and clear level 6 from a `ca` build, on the ring, late in the project |
| Time of the ROM copy on the ring | log uptime around an update; guess 2..6 s |

## Recommendation

**Build selector + frozen rescue + separate main (section 4), with Colmi's `BC` protocol as the only update protocol, and no updater in
main.** Do not touch the config block, the table, the secure boot slot or the patch. Do not use dual bank.

**First install:**

1. Move the ROM harness into `emu/` and close the first three gaps of 7.1. Before that no gate result counts.
2. Use one more `ca` patch build on the running stock-based firmware to settle the first three open questions. It keeps stock's
   updater, so those experiments cost nothing if they fail cleanly.
3. Write rescue first and alone, before any sensor code. Pass gates 1..12.
4. Buy a second R09 for steps 14..18 if the owner agrees: this is the one place money removes risk.
5. Install rescue with today's updater from the phone (owner's act), on the charger. Prove stock comes back, then freeze rescue: from then
   on its bytes never change without the whole list again.
6. Only then main, as a file rescue writes.

The app needs three small changes: accept the new files in `installRefusal`, skip the "same base version" rule for them, and after
"go to rescue" reconnect to the same address and expect the rescue version text.
