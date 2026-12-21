# Firmware map: RY02 3.00.33 ↔ RT09 3.10.22 (R09-10)

Where everything `emu/patch_fw.py` (tag `ca0008`) uses in `RY02_3.00.33_250117.bin` lives in the Colmi R09's stock
`RT09_3.10.22_260420.bin`, and what that means for porting each patch. No patch is written here and nothing was sent
to a ring.

- Regenerate the tables: `python emu/fwmap.py` (asserts both stock sha256 values, every matched row and the bytes
  under every hand row).
- Same chip (RTL8762E, Cortex-M0+), same mask ROM, same `qc_code` tree. ROM functions and ROM RAM keep their addresses:
  `memcpy` `0x3F848`, `os_sched_start` `0x131C2`, `os_sched_suspend` / `resume` `0x131FE` / `0x1321C`,
  `reset_reason_get` `0x12B70`, `btaon_fast_read_safe` `0x32F94`, `pxCurrentTCB` `0x201340`, HardFault slot `0x20000C`,
  `app_cb_wdg_reset` `0x201514`.
- Image: file offset = address − `0x826000` + `0x50` (RY02: − `0x824000`). Header at `0x826000`, code from `0x826400`.
- "emulator" = seen in one of three read-only runs of the stock R09 image in `ringemu.py` (model kernel), made for this
  map: (1) `A1 09`, `A1 00`, `A1 14`, `A1 FF`, `A1 05`, `A1 0F`, `69 01`, 20 s; (2) clock set `01 26 12 20 13 29 30`,
  `A1 04`, `raise_pin(22)` at 6 s, 45 s; (3) `A1 00` and `A1 09`..`A1 FF` (248 commands), then `A1 02`, `03`, `05`,
  `06`, `07 34 12`, `08` one per run. `A1 01` was not sent.

## 1. Summary

- RY02 3.00.33: 859 functions, R09 3.10.22: 1124.
- Matched exactly: 375 functions, 27% of the code.
- Matched with changes: 302 functions, 38% of the code.
- Not matched: 182 functions, 34% of the code.

- Functions are split at `bl` targets; "% of the code" counts 16-bit units of the RY02 image, literal pools included.
- Matched: the startup, the command plumbing (queue, checksum, link test, deferral), the clock, the flash wrappers and
  the whole accelerometer module. Hooks there keep their instruction bytes; only addresses and struct offsets move.
- Changed by hand-readable amounts: the `A1` handler (two more sub-types, other registers) and both dispatchers.
- Not matched: the optical driver, the pulse algorithm and the wear detector. The R09 has another chip (Vcare VC30Fx at
  I2C `0x33`, read on its interrupt) and another algorithm library. Every patch that hooks them needs new hook points.
- Three stock R09 facts collide with our protocol: it already sends an `A1 05` packet, it has `A1 07` and `A1 08`
  commands, and its temperature history sits at flash `0x87D000`, the start of our motion-log area.

## 2. Address map

Verdict: `same code` = the function's normalised code is identical (for a hand row: the same instruction or literal);
`same shape, registers or offsets differ` = the same function with edits; `rewritten`; `not present`.
Match: `exact` / `anchor <similarity>` are the script's; `hand` rows carry the bytes the script asserts.

### Code

| Name | RY02 | R09 | RY02 bytes | R09 bytes | Verdict | Match | Confidence | Note |
|---|---|---|---|---|---|---|---|---|
| first-level command dispatcher | `0x8286da` | `0x82b616` | `70b50446` | `10b50446` | rewritten | hand | high | emu/R09-optical.md section 4; compare chain on the command byte |
| default reply | `0x827f66` | `0x82a98e` | `1fb50021` | `1fb50021` | same code | exact | high |  |
| deferral to qc_app | `0x828070` | `0x82ab6c` | `10b5fe4c` | `10b54a4c` | same shape, registers or offsets differ | anchor 0.93 | high |  |
| second-level dispatcher | `0x829120` | `0x82c300` | `1fb52d4c` | `10b5de4c` | rewritten | hand | high | qc_app's loop calls it first, as RY 0x825258 |
| its call of the A1 handler | `0x829226` | `0x82c40c` | `fcf75cfd` | `fbf728fe` | rewritten | hand + emulator | high | the handler's only caller |
| A1 handler | `0x825ce2` | `0x828060` | `f0b585b0` | `f0b589b0` | same shape, registers or offsets differ | hand | high | frame 0x24 (RY 0x14); request in r5 (RY r7), 0 in r6 (RY r5), r7 = 0x209CA4 (RY r6 = mode byte); charging -> a1 ff |
| UNKNOWN_SUB: a1 fall-through | `0x825d14` | `0x8280a2` | `3570a120` | `7e70be70` | same shape, registers or offsets differ | hand + emulator | high | strb r6,[r7,#1] ; strb r6,[r7,#2]; r0 = sub-type, or the charging flag when charging; r1 = 0xFF |
| REPLY: a1 reply tail | `0x825d20` | `0x8280ae` | `0f216846` | `0f216846` | same shape, registers or offsets differ | hand + emulator | high | checksums and queues the 16 bytes at sp, then b 0x827F86 (add sp,#0x24 ; pop {r4-r7,pc}) |
| QUEUE_PACKET | `0x82a600` | `0x82dbb0` | `70b50546` | `70b50546` | same code | exact + emulator | high |  |
| CONNECTED | `0x829b5e` | `0x82cf6a` | `1848407c` | `3048407c` | same code | exact | high |  |
| CHECKSUM | `0x827714` | `0x829e98` | `10b50023` | `10b50023` | same code | exact | high |  |
| sensor request on | `0x82f50a` | `0x833c60` | `1cb50321` | `1cb50321` | same shape, registers or offsets differ | anchor 0.61 | medium | posts message 0x195 (RY 0x17C); same bits 0x800 / 0x40 |
| sensor request off | `0x82f4f0` | `0x833c46` | `1cb50321` | `1cb50321` | same shape, registers or offsets differ | anchor 0.92 | high | posts message 0x18D (RY 0x174) |
| once-a-second raw packets | `0x825b24` | `0x827da6` | `f0b587b0` | `f0b589b0` | same shape, registers or offsets differ | hand + emulator | high | the a1 handler's 1 s timer callback literal; also sends a stock a1 05 packet (0x827EFC) |
| accelerometer batch read | `0x82dbbc` | `0x8321d8` | `f0b5534e` | `f0b5534e` | same shape, registers or offsets differ | anchor 0.97 + emulator | high | 297 instructions, 9 differ (struct offsets) |
| HOOK: its epilogue | `0x82de32` | `0x83244e` | `73b0f0bd` | `73b0f0bd` | same shape, registers or offsets differ | anchor 0.97 + emulator | high | same frame: r4 = bytes, samples at sp+0x11 |
| READ_TICK | `0x82e63c` | `0x832c9e` | `1cb50020` | `1cb50020` | same shape, registers or offsets differ | anchor 0.83 | high | posts message 0x7D2 (RY 0x7A5) |
| per-tick handler | `0x82e3f4` | `0x832a10` | `f8b5eb4c` | `f8b5e44c` | same shape, registers or offsets differ | anchor 0.43 | low | start read by hand: same order of tests, state offsets -2 |
| g-sensor poll (qc_app) | `0x82e656` | `0x832cb8` | `f0b5524f` | `f0b53a4f` | same shape, registers or offsets differ | anchor 0.65 + emulator | medium |  |
| still decision, first half | `0x8389ec` | `0x843914` | `03488078` | `03488078` | same code | exact | high |  |
| STILL_CALL | `0x82e80a` | `0x832e76` | `00f011f9` | `00f0c4fa` | same shape, registers or offsets differ | anchor 0.65 + emulator | medium | bl STILL_CHECK |
| STILL_CHECK | `0x82ea30` | `0x833402` | `10b5fbf7` | `10b5f9f7` | same shape, registers or offsets differ | anchor 0.88 | high | 4 callers on the R09 (RY 2); the patch redirects the one call |
| sampling start | `0x82d926` | `0x831f42` | `f8b5f848` | `f8b5f848` | same code | exact | high |  |
| tap-wait setup (CLICK_CFG write 0x82E292) | `0x82e292` | `0x8328ae` | `fff759f9` | `fff759f9` | same shape, registers or offsets differ | anchor 0.99 | high |  |
| accelerometer write helper (I2C 0x19) | `0x82d548` | `0x831b64` | `73b5ef4d` | `73b5ef4d` | same code | exact | high |  |
| accelerometer read helper | `0x82d57a` | `0x831b96` | `38b50546` | `38b50546` | same code | exact | high |  |
| write helper, chip at I2C 0x1F | `0x82d5da` | `0x831bf6` | `73b5ca4d` | `73b5ca4d` | same code | exact | high |  |
| motion interrupt handler | `0x82e884` | `0x832f08` | `2d4810b5` | `b64810b5` | same shape, registers or offsets differ | anchor 0.88 + emulator | high | raise_pin(22) reaches it: GPIO 22 as on the RY02 |
| minute handler | `0x82576e` | `0x82792e` | `70b50120` | `70b50120` | same code | exact + emulator | high |  |
| CLOCK_STEP | `0x82512c` | `0x8271b2` | `feb56149` | `feb500f0` | same shape, registers or offsets differ | anchor 0.86 | high | also starts the half-hour temperature (0x834BBA) |
| CLOCK_CALL in qc_app's loop | `0x82526c` | `0x82731a` | `fff75eff` | `fff74aff` | same code | hand + emulator | high | bl CLOCK_STEP, its only caller; the loop 0x8272F6 has the same order of calls |
| LIGHT_READ: optical read helper | `0x830238` | `0x834c76` | `f7b5e24d` | `f8b5ec4d` | rewritten | hand | high | (reg, buf, len) for I2C 0x33; returns 0 / -1 (RY 0 / 1), two epilogues, len is gone at the exit |
| LIGHT_HOOK / DRAIN_READS: queue read | `0x830268` | `0x8378aa` | `2046febd` | `fdf7e4f9` | rewritten | hand + emulator | high | the one read of FIFO register 0xFF: bl helper, r1 = sp+0x2C, r2 = r7 = bytes (whole frames) |
| 320 ms drain | `0x8302c0` | none | `f7b5b6b0` |  | not present | hand | high | the R09 reads on the chip's interrupt (handler 0x83384C -> message -> 0x83518E) |
| STOP_HOOK: measurement end | `0x830564` | `0x835726` | `18480830` | `01f0ccfa` | rewritten | hand + emulator | medium | request-off handler 0x8356F0, mask now 0: movs r0,#0 ; bl chip stop 0x836CC2 (3 more callers) |
| wear detector | `0x831f74` | `0x836050` | `f1b582b0` | `f0b50446` | rewritten | hand | medium | emu/R09-optical.md section 3; its one caller |
| WEAR_HOOK: verdict store | `0x832004` | `0x8351a8` | `687003e0` | `01f0b9fd` | rewritten | hand + emulator | medium | bl 0x836D1E ; strb r0,[r5,#0xa]: 2 = worn, on every chip interrupt |
| wear getter | `0x830cac` | `0x835556` | `1e48c078` | `af48c078` | same code | exact | high | 1 = worn; reads 0x20C013 (RY 0x20BC87) |
| BATCH_CALL (FW17) | `0x830922` | none | `0bf0c1f9` |  | not present | hand | high | 0x830898, 0x83BCA8, 0x839DC4, 0x83BA20, 0x83BB00 have no match: other pulse algorithm |
| startup: .data, overlay table, .bss | `0x824448` | `0x826450` | `10b5b14a` | `10b5b14a` | same shape, registers or offsets differ | anchor 0.77 + emulator | medium |  |
| BSS_LEN literal | `0x824728` | `0x826730` | `dc550000` | `905d0000` | same code | hand | high | 0x5D90 (RY 0x55DC), loaded at 0x826466 only |
| RAM-code overlay loader | `0x8249d8` | `0x8269e4` | `10b50328` | `10b50328` | same code | exact | high |  |
| SCHED_CALL: main's bl os_sched_start | `0x8249ac` | `0x8269b8` | `eef709dc` | `ecf703dc` | same shape, registers or offsets differ | anchor 0.69 + emulator | high | bl 0x131C2, read by hand |
| WDG_CB_LITERAL | `0x8247b8` | `0x8267c0` | `ff448200` | `07658200` | same code | hand | high | 0x826507, stored to 0x201514 at 0x826692 |
| STOCK_WDG_CB | `0x8244fe` | `0x826506` | `974a1268` | `974a1268` | same code | exact | high |  |
| SystemInit's load of that literal | `0x82468a` | `0x826692` | `4b480860` | `4b480860` | same shape, registers or offsets differ | anchor 0.93 | high |  |
| update_ram_layout(0x7000, 0x7400, 0) call | `0x824696` | `0x82669e` | `e0f7efd9` | `def7ebd9` | same shape, registers or offsets differ | anchor 0.93 | high | same arguments: heap from 0x20EC00 |
| print_reset_reason | `0x82450a` | `0x826512` | `f0b5ff20` | `f0b5ff20` | same shape, registers or offsets differ | anchor 0.93 | high |  |
| its bl reset_reason_get | `0x824592` | `0x82659a` | `eef7edda` | `ecf7e9da` | same shape, registers or offsets differ | anchor 0.93 | high |  |
| FLASH_WRITE(buf, addr, len) | `0x827054` | `0x829598` | `f8b50f46` | `f8b50e46` | same shape, registers or offsets differ | anchor 0.59 | medium | read by hand: same arguments, mutex 0x208C88 |
| FLASH_ERASE(addr) | `0x827014` | `0x829550` | `70b52a4c` | `70b52e4c` | same shape, registers or offsets differ | anchor 0.93 | high |  |
| os_sched_suspend call the stock app makes | `0x833452` | `0x8387a6` | `dff7d4de` | `daf72add` | same code | exact | high |  |
| os_sched_resume call | `0x8334ac` | `0x838800` | `dff7b6de` | `daf70cdd` | same code | exact | high |  |

### RAM and flash

| Name | RY02 | R09 | Match | Confidence | Shown by | Note |
|---|---|---|---|---|---|---|
| RAW_MODE byte | `0x2098b0` | `0x209ca5` | hand + emulator | high | `9c4fff21203f` at `0x828074` | r7 = 0x209CC4 - 0x20; +0 = 1 in a1 04, +1 = mode (sub-type 1 / 4 / 6), +2 = 1 in a1 07; a1 04 left 01 04 |
| motion state block | `0x20ba38` | `0x20bdbc` | hand | high | `534e52483036` at `0x8321da` | 0x20BD8C + 0x30; RY fields +2..+8 are R09 +0..+6 |
| START_SAMPLING flag | `0x20ba3f` | `0x20bdc1` | hand | high | `60790028` at `0x832a5e` | per-tick handler: ldrb r0,[r4,#5] (RY #7) |
| back-to-tap-wait flag | `0x20ba40` | `0x20bdc2` | hand | high | `a0790028` at `0x832a82` | ldrb r0,[r4,#6] (RY #8) |
| sampling-active flag | `0x20ba3b` | `0x20bdbd` | hand | high | `30817078` at `0x832440` | batch read: ldrb r0,[r6,#1] (RY #3) |
| sample ring write index | `0x20ba44` | `0x20bdc4` | hand | high | `3081` at `0x832440` | strh r0,[r6,#8] (RY #0xc) |
| sample ring buffer, 492 bytes | `0x20ba48` | `0x20bdc8` | hand | high | `0c35` at `0x8321e6` | adds r5,#0xc (RY #0x10) |
| g-sensor read timer handle | `0x20ba28` | `0x20bd9c` | hand | high | `d6481030` at `0x832a48` | 0x20BD8C + 0x10 (RY + 8) |
| link state byte (2 = connected) | `0x2099ed` | `0x209e01` | hand | high | `f09d2000` at `0x82d02c` | CONNECTED: literal + 0x11, as RY |
| TX_RING | `0x209a32` | `0x209e46` | hand | high | `449e2000` at `0x82dd8c` | QUEUE_PACKET: literal + 2, as RY; 128 slots, no room check |
| CLOCK | `0x2087b0` | `0x208be0` | hand + emulator | high | `dc8b2000` at `0x827a8c` | minute handler: literal + 4, as RY; read 13:30 of the set day after one minute |
| wear flag (RY: off-finger 0x20BC87, wear byte 0x20847D) | `0x20bc87` | `0x20c013` | hand | high | `10c02000` at `0x835814` | 1 = not worn; the driver's verdict is info[0xa] = 0x208556 (2 = worn) |
| WORK_PTR (FW17) | `0x20850c` | none | hand | high |  | no such algorithm on the R09 |
| flash mutex | `0x2088a4` | `0x208c88` | hand | high | `888c2000` at `0x82960c` |  |
| optical I2C mutex | `0x2088a8` | `0x208c8c` | hand | high | `8c8c2000` at `0x83502c` |  |
| .bss start | `0x208654` | `0x20898c` | hand | high | `8c892000` at `0x826734` |  |
| RAM-code overlay table | `0x2083d8` | `0x2084b0` | hand | high | `b0842000` at `0x82672c` |  |
| app_cb_wdg_reset (ROM RAM) | `0x201514` | `0x201514` | hand | high | `14152000` at `0x8267c4` | same ROM |
| update staging area | `0x84d000` | `0x84e000` | hand | medium | `00e08400` at `0x82e46c` | the only reference, next to the same strings as RY 0x82AE4C |
| FW8c AREA 0x87D000..0x880000 | `0x87d000` | `0x87e000` | hand | low | `00d0870000100000` at `0x8455b0` | 0x87D000 (4 KB) is the R09's temperature history; 0x87E000..0x880000 is named nowhere in the image |

Not in the table because nothing differs: every ROM address and ROM RAM address (list at the top).

### Flash history areas and `ftl_save`

History descriptors (address, size, flags), RY02 table at `0x83E22C`.., R09 at `0x845500`.. (read from the images):

| Area | RY02 | R09 |
|---|---|---|
| `0x872000`, 8 KB (erased at first boot; one literal each) | yes | yes |
| `0x874000`, `0x2000` | yes | yes |
| `0x876000` | `0x1000` | `0x800` |
| `0x876800`, `0x800` | no | **new** |
| `0x877000`, `0x1000` | yes | yes |
| `0x878000`, `0x2000` (heart-rate log) | yes | yes |
| `0x87A000` | named nowhere | named nowhere |
| `0x87B000`, `0x87C000`, `0x1000` each | yes | yes |
| `0x87D000`, `0x1000` | named nowhere (FW8c's area starts here) | **temperature history** (`emu/R09-optical.md`) |
| `0x87E000`..`0x880000` | named nowhere (FW8c) | named nowhere |

`ftl_save` (ROM `0x7B32`), read at the six call sites of each image:

| Block | RY02 | R09 |
|---|---|---|
| calibration / factory block | offset `0x0`, 232 bytes | offset `0x0`, `0xE4` = 228 bytes (RAM `0x208998`; sites `0x8296C6`, `0x82970C`) |
| clock block | offset `0x400`, 100 bytes | offset `0x200`, 100 bytes (RAM `0x208BDC`; `0x829746`, `0x829764`) |
| settings | offset `0x600`, 164 bytes | offset `0x400`, `0x160` = 352 bytes (RAM `0x208A7C`; `0x829658`, `0x8296AC`) |

Which RY02 block is which was taken from sizes and order, not traced. Our patches do not call `ftl_save`.

## 3. The R09's `A1` handler (`0x828060`)

Entry: zeroes a 16-byte reply at `sp`, then asks `0x828CEE()` (charging). `r5` = request, `r6` = 0,
`r7` = `0x209CA4` (state: `+0` flag set by `A1 04`, `+1` mode byte, `+2` flag set by `A1 07`, `+3`), `r4` = `0x2089D8`,
`r1` = `0xFF`. Sensor request bits as on the RY02: `0x800` for `04` / `05`, `0x40` for the others.

| Sub-type | What it does (disassembly) | Emulator |
|---|---|---|
| any, while charging | clears mode and the `07` flag, answers `A1 FF` | not run |
| `01` | factory calibration start: saves the calibration spans to a RAM copy, **zeroes them**, all sensor requests off, request `0x40` on, mode = 1, starts the 1 s timer (callback `0x827DA6`) | not sent |
| `02` | puts the spans back if they are 0, request `0x40` off, mode = 0, timer stopped; no reply | no reply |
| `03` | one set of raw packets | `A1 01`, `A1 02`, `A1 03`, `A1 05` |
| `04` | all requests off, request `0x800` on, mode = 4, flag `0x209CA4` = 1, timer | the four packets every second; state `01 04 00 00` |
| `05` | request `0x800` off, mode = 0, flag = 0, timer stopped; no reply | no reply |
| `06` | **zeroes the spans** as `01` does, all requests off, request `0x40` on, mode = 6, timer | the four packets every second |
| `07 <lo> <hi>` | **new on the R09.** If mode is 0: request `0x40` on and the timer. Flag `0x209CA6` = 1; saves the two u16 at `0x208A0E` / `0x208A10`, sets the first to the parameter and the second to 0, calls `0x833F0E` | the four packets every second |
| `08` | **new on the R09.** Request `0x40` off, flag `0x209CA6` = 0, timer stopped, restores the two u16; answers `A1 08 <u16 at 0x208A10, high byte first> <u16 at 0x208A0E>` and one set of raw packets | `A1 08 00 00 00 00`, then the set |
| `00`, `09`..`FF` | fall-through `0x8280A2`: clears mode and the `07` flag, answers `A1 FF` through the tail `0x8280AE` | all 248 sent: `a1 ff 00 … a0` each, no reset |

Packets the stock R09 sends with `A1`: `01`, `02`, `03`, **`05`** (new: `A1 05 <u16 high byte first> … <flag at byte 10>`,
built at `0x827EDA`..`0x827F16`, every second in every raw mode), `08`, `FF`.

So for our commands:

- Free on the R09, as a command and as a packet type: `00`, `09`..`FE`. Our `09`, `0A`, `0B`, `0C`, `0D`, `0E`, `0F`,
  `10`..`13` keep their numbers.
- Taken: packet `A1 05` (FW1's samples) and commands / echoes `A1 07`, `A1 08` (FW4). They need new numbers on the R09,
  for example from `14`; the app must then read the firmware name to know which set applies.
- Do not send `A1 01` or `A1 06` to a real R09: both zero the factory calibration spans and only `A1 02` puts them back
  (from RAM, lost at a reset).

Main dispatcher, from `emu/R09-optical.md` section 4 (not derived again here): the R09 has handlers for
`25 26 27 28 51 52 60 72 7A 7B 7C BF C4 C7` that the RY02 has not; `05` is dropped on the R09 (default reply on the
RY02); the RY02 has no command byte the R09 lacks. No other command byte is needed by our patches: all of them enter
through `A1`.

## 4. Space

| | RY02 | R09 |
|---|---|---|
| image ends | `0x83f884` | `0x84796c` |
| .data | `0x207c00..0x2083d8` | `0x207c00..0x2084b0` |
| overlay table | `0x2083d8..0x208654` | `0x2084b0..0x20898c` |
| .bss | `0x208654..0x20dc30` | `0x20898c..0x20e71c` |
| RAM-code overlay | `0x20dc30..0x20dcf8` | `0x20e71c..0x20e7e4` |
| free RAM below the heap | `0x20dcf8..0x20ec00 (3848 bytes)` | `0x20e7e4..0x20ec00 (1052 bytes)` |
| room to the update staging area | `55164` bytes | `26260` bytes |

Flash:

- The R09 image ends at `0x84796C`. The next address the image names is the update staging area `0x84E000` (one
  literal, `0x82E46C`; the RY02's is `0x84D000`). Room for appended code: 26,260 bytes. The RY02 patch set is far
  smaller than that.
- How sure: medium. The bound is one literal in the app. `0x848000`..`0x84E000` is named nowhere in the image, but what
  the ROM and the boot patch keep in flash is not known (no R09 flash dump), exactly as for the RY02's
  `0x840000`..`0x84D000`.
- The staged update file must fit `0x84E000`..`0x872000` (147,456 bytes): the stock image body is 137,580 bytes, so a
  patched image may add at most 9,876 bytes before it reaches the history area. This is the tighter limit.
- Motion-log area: `0x87D000` is taken (temperature). `0x87E000`..`0x880000` (8 KB, two sectors) is named nowhere in
  the image and reads blank in the emulator. Confidence low until it is read on the ring.

RAM:

- App region `0x207C00`..`0x20EC00`, heap from `0x20EC00`: the same `update_ram_layout(0x7000, 0x7400, 0)` call
  (`0x82669E`). `.bss` is filled from `0x20898C` for `0x5D90` bytes (literal `0x826730`); the overlay `BootOnce` is
  copied to `0x20E71C`..`0x20E7E4` afterwards (table `0x2084B0`, loader `0x8269E4`).
- Free for patches: **`0x20E7E4`..`0x20EC00`, 1052 bytes** (RY02: `0x20DCF8` and up, 3848 bytes). The RY02 patch set
  uses 188 bytes (`0x20DCF8`..`0x20DDB4`). The range read all zero after 20 s in the emulator.
- Same layout rule as on the RY02: patch RAM that must start at 0 goes right after `0x20E7E4` and the `.bss` length
  literal is raised to cover it (the overlay is copied over its own part later); the crash block and the log block sit
  above the fill.

## 5. Per patch

Common to every command patch (`MOTION_CMD`, `DEBUG_CMD`, `LOG_CMD`): the hook is the fall-through `0x8280A2`
(`7e70be70`), the tail is `0x8280AE`. Changes: the request is in `r5` (RY02 `r7`), zero in `r6` (RY02 `r5`), the mode
byte is `[r7, #1]` (RY02 `[r6]`); the displaced code is two stores (`strb r6,[r7,#1]` ; `strb r6,[r7,#2]`) and the
"other" path must return with `r1` = `0xFF` untouched; `r0` is the sub-type only when not charging (reload it from
`[r5, #1]`). `r4`..`r7` are still restored by the handler's exit (`0x827F86`).

| Patch | Verdict | Why | R09 hooks and addresses | Check in the emulator |
|---|---|---|---|---|
| FW1 full-rate accelerometer (`A1 05` packets) | ports with changes | The batch read is the same function with the same frame and the same epilogue bytes; the code is unchanged. But `A1 05` is a stock R09 packet. | hook `0x83244E` (`73b0f0bd`), mode byte `0x209CA5`, `CONNECTED` `0x82CF6A`, `CHECKSUM` `0x829E98`, `QUEUE_PACKET` `0x82DBB0`; new packet number | `A1 04` + motion: every sample arrives, the stock `A1 05` packet still arrives unchanged |
| FW12 sample numbering | ports as is (addresses only) | Lives inside FW1's code; one RAM word. | `SEQ` in the free RAM | numbers run without gaps |
| FW4 motion-only (`A1 07` / `08`), still veto, FW11 auto-off | ports with changes | The motion code matches (start flag, read tick, still decision), with the state fields 2 bytes lower. `A1 07` and `A1 08` are stock R09 commands: new numbers. The R09 keeps a second flag (`0x209CA4`, set by `A1 04`, read at `0x82C946`) whose meaning is not known. | `START_SAMPLING` `0x20BDC1`, `READ_TICK` `0x832C9E`, `STILL_CALL` `0x832E76` (`00f0c4fa`), `STILL_CHECK` `0x833402`, mode byte `0x209CA5` | mode `0x10` streams with no gaps and no stock raw packets; the stock 1 s code ignores mode `0x10`; stream ends when the link drops |
| FW6 double tap (`A1 09`) | ports as is (addresses only) | Works on the samples in the batch hook; `09` is free. The thresholds were recorded on the RY02 ring: they need a recording from the R09 on a finger. | inside FW1's hook; 8 state bytes in free RAM | the `taps.csv` test against the R09 image |
| FW7a light copy (`A1 0A` / `0B` / `0C`) and its stop hook | needs a new design | Other chip, other driver, no drain timer, other sample format (below). | read: the call at `0x8378AA`; stop: `0x835726` or the chip-stop function `0x836CC2` | each FIFO read is copied once; the copy ends at every kind of measurement end |
| FW17 batch lock | needs a new design (probably not needed) | `BATCH`, `WORK_PTR` and the algorithm it protects are not in the image. Whether the R09's algorithm has a race of its own is not known. | none | a stop in the middle of a sample batch, under the real kernel |
| FW15b wear state (`A1 0F`) | ports with changes | The command part ports (number free). The hook moves to the R09 driver's verdict, which has another encoding and is produced per interrupt, not per batch. | hook `0x8351A8` (`bl 0x836D1E`, returns 2 = worn) or the store after it `0x8351AC` (`a8722846`); `CLOCK` `0x208BE0` | a finger-off run (`on_finger = False`): state changes once, with the clock of that minute |
| FW16 `A1 10` peek | ports as is (addresses only) | Reads memory by range; ROM, RAM and flash ranges are the same (same ROM and SDK; 512 KB flash assumed as on the RY02). | command glue only | reads of ROM, RAM, flash; refusals |
| FW16 `A1 11` crash record, boot / fault / reset hooks | ports as is (addresses only) | `main`'s last call, the watchdog callback literal and its store are matched; the HardFault slot and `pxCurrentTCB` are ROM RAM. `FAULT_SPIN` gets a new address (`ringprobe.py` keeps a copy). | `SCHED_CALL` `0x8269B8` (`ecf703dc`), `WDG_CB_LITERAL` `0x8267C0` (`0x826507`), `STOCK_WDG_CB` `0x826506`, block above the `.bss` fill | boot count, a forced fault, a `WDG_SystemReset` |
| FW16 `A1 12` AON read | ports as is (addresses only) | ROM call only. | `AON_READ` `0x32F94` | read of `0x1C0`.. |
| FW16 `A1 13` fault selector | ports as is (addresses only) | One byte of patch RAM. | free RAM | set, read back |
| FW8 motion log (`A1 0D` / `0E`) | ports with changes | Records (batch hook) and the closer port: the clock step call and the clock word are matched. The flash area cannot stay: `0x87D000` is the temperature history. With `0x87E000`..`0x880000` the log has 32 pages, not 48: page count, wrap and sector arithmetic in `STORE`, `SCAN`, `PAGE_INFO`, `LOG_CMD` change. | `CLOCK_CALL` `0x82731A` (`fff74aff`), `CLOCK_STEP` `0x8271B2`, `CLOCK` `0x208BE0`, `FLASH_WRITE` `0x829598`, `FLASH_ERASE` `0x829550` | the FW8 tests with the new area; the temperature day at `0x87D000` still stores and reads back |
| version tag and image header | ports with changes | The R09 holds the version as three pieces (`RT09_`, `3.10.22_`, `260420`) in three places (`0x827EAC`, `0x82D6E8`, `0x82F0DC`) plus the wrapper, not as one text three times. `ctrl_flag` is `0x0981` as on the RY02. | replace `260420` (4 times) with the 6-character tag; `.bss` length literal `0x826730` | version command and device information show the tag; the emulated update installs |

FW8 with 32 pages: a wrap is 32 × 62 = 1984 minutes; the area holds 992 to 1984 minutes, so the phone must sync at
least every 16.5 hours (RY02: 33).

### What differs in the R09's optical driver (FW7a, FW15b, FW17)

| | RY02 | R09 |
|---|---|---|
| Chip | I2C `0x44`, ID `0x27` | Vcare VC30Fx, I2C `0x33`, ID `0x25` / `0x10` |
| When samples are read | 320 ms drain timer (`0x8302C0`), three reads of register `0x41` | on the chip's interrupt (GPIO 29): handler `0x83384C` posts a message, `0x83518E` handles it; one read of register `0xFF` at `0x8378AA` after writing the read index to `0xFE` |
| Read helper | `0x830238(reg, buf, len)`, one exit, result in `r4`, `len` in `r6` at the exit | `0x834C76(reg, buf, len)`, returns 0 / −1, two exits, `len` overwritten by the result: hook the call site, not the exit |
| Sample format | 3 bytes, bits 21..22 channel tag, bits 0..20 reading; up to 4 a read | big-endian u16; in heart-rate and temperature mode a 16-byte frame = 5 pulse samples, 2 extra channels, 1 proximity sample; whole frames only (`emu/R09-optical.md`) |
| A batch is complete | after the drain's reads, about 8 samples per channel a tick | after each FIFO read: one frame every 200 ms (5 pulse samples, 25 a second); the frame layout of the other modes is not traced |
| Packet | `A1 0C nn <nn bytes, 3 a sample>` | 12 payload bytes hold 6 u16, not a frame: the packet layout and the app's decoder change |
| Measurement end | drain timer off at `0x830564` | no timer; the request-off handler `0x8356F0` calls the chip stop `0x836CC2` at `0x835726` when the last request bit clears; `0x836CC2` has three more callers (`0x8355E0`, `0x835716`, `0x83574E`) |
| Wear verdict | detector `0x831F74` stores 0 / 1 at `0x832004` once per batch | driver `0x836D1E` returns it on every interrupt, stored at `info[0xa]` = `0x208556` (`0x8351AC`); 2 = worn. The firmware turns it into the flag `0x20C013` (1 = not worn) at several places (`0x835296`, `0x8352BC`, `0x8353DA`, `0x8353FA`, `0x835504`), which is why the single driver result is the hook |
| Pulse algorithm | `0x839DC4`, work pointer `0x20850C` cleared by the stop | another library (`VC_HRV…`, `0x8382F0` and below); no matching pointer found |

## 6. Not established

| What | Why it is a guess | What settles it |
|---|---|---|
| First-level dispatcher `0x82B616` and the command-byte differences | taken from `emu/R09-optical.md`, not derived again | not needed by any patch |
| The wear verdict's values other than 2, and whether it reads "worn" for the first second of a measurement as the RY02 does | only `2 = worn` was read; the thresholds are not traced | an emulator run with `on_finger = False`, logging `0x208556` |
| Which chip-stop call ends which measurement | `0x835726` ran once in run 1; the other three callers were not traced | break on all four across `69 01`, `6A 01`, a scheduled measurement, a not-worn stop |
| A race like FW17's on the R09 | which task runs the sample handler and which the stop was not traced | `RINGEMU_KERNEL=real`, stop requests at every point of a sample batch |
| Flash `0x87E000`..`0x880000` and `0x848000`..`0x84E000` are free | no reference in the app image and blank in the emulator only; the ROM's and the boot patch's flash use is unknown; no R09 flash dump exists | reading both ranges on the ring (needs the peek command, so the first patched image must not write flash) or an SWD dump |
| Whether an RT09 board installs a modified image | `ctrl_flag 0x0981` is the RY02's value; nothing was tried | only a real install; the project rule is that no firmware goes on the R09 until that is decided |
| The flag `0x209CA4` (set by `A1 04`, written at `0x829412`, read at `0x82C946`) | its readers were not traced | read `0x82C900`..`0x82C960`; run motion-only with and without it |
| That mode `0x10` is ignored by the stock raw code | only the `== 4` test at `0x827E44` was read; `0x827F1A`..`0x828060` was not | emulator: set `0x209CA5` = `0x10` and watch for stock packets or timer starts |
| "Set the start flag and call `READ_TICK(0)`" starts sampling on the R09 | the per-tick handler is matched at similarity 0.43; only its first 60 instructions were compared by hand | the ported `A1 07` test |
| `r0` at the fall-through while charging | `0x828CEE` was not read; a value of 7..19 would be taken for a sub-type | reload the sub-type in the hook (then it does not matter) |
| What `A1 01`, `06`, `07` do inside `0x833708`, `0x833E7A`, `0x833F0E` | not traced | not needed: our patches do not call them |
| Which `ftl_save` block is which | matched by size and order | not needed by any patch |
| Tap thresholds on the R09 | recorded on the RY02 ring only | a labelled tap recording from the R09 |

## 7. Command map (stock RT09 3.10.22)

Made by `python emu/cmdmap.py r09`, in the emulator only, as the RY02 map in `docs/FIRMWARE.md` was: the dispatcher
`0x82B616` run alone for every first byte, then every byte sent to the booted image from a snapshot (3 s each), a
Bluetooth update with the stock image, and a worn night (06:00, logging settings on, an hour's walk, in bed from 07:00
with pulse 55 and a turn every 20 minutes; the emulator raises the minute tick itself). Nothing here was sent to a ring.

### 7.1 Command bytes (81 rows; 175 other bytes take the default path)

| Byte | Dispatcher path | Reply (first packet) | Emulator note |
|---|---|---|---|
| 01 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | `2f 14 00 00 00 00 00 00 00 00 00 00 00 00 00 43` (+1 more) |  |
| 02 | 0x82b322 | `02 00 00 00 00 00 00 00 00 00 00 00 00 00 00 02` |  |
| 03 | 0x82a950 | `03 29 00 00 00 00 00 00 00 00 00 00 00 00 00 2c` |  |
| 04 | 0x82b268 | `04 00 00 00 00 00 00 00 00 00 00 00 00 00 00 04` |  |
| 05 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | no reply |  |
| 08 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | no reply | chip reset |
| 0A | 0x82a6bc | `0a 02 00 00 00 00 00 00 00 00 00 00 00 00 00 0c` |  |
| 0C | 0x82adfe | no reply |  |
| 0D | 0x8346ae | `0d 00 00 00 00 00 00 00 00 00 00 00 00 00 00 0d` |  |
| 0E | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | no reply |  |
| 10 | 0x82a6a4 | `10 00 00 00 00 00 00 00 00 00 00 00 00 00 00 10` |  |
| 14 | inline | no reply |  |
| 15 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | `15 ff 00 00 00 00 00 00 00 00 00 00 00 00 00 14` |  |
| 16 | 0x82aedc | `16 00 00 00 00 00 00 00 00 00 00 00 00 00 00 16` |  |
| 18 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | `18 00 00 00 00 00 00 00 00 00 00 00 00 00 00 18` |  |
| 19 | 0x82b2d0 | `19 00 00 00 00 00 00 00 00 00 00 00 00 00 00 19` |  |
| 21 | 0x82acf8 | `21 00 00 00 00 00 00 00 00 00 00 00 00 00 00 21` |  |
| 25 | 0x82ace8 | `25 00 00 00 00 00 00 00 00 00 00 00 00 00 00 25` |  |
| 26 | 0x82acbc | `26 00 00 00 00 00 00 00 00 00 00 00 00 00 00 26` |  |
| 27 | 0x82b508 | `27 00 00 00 00 00 00 00 00 00 00 00 00 00 00 27` |  |
| 28 | 0x82b4cc | `28 00 00 00 00 00 00 00 00 00 00 00 00 00 00 28` |  |
| 2B | 0x82a750 | `2b 00 00 00 00 00 00 00 00 00 00 00 00 00 00 2b` |  |
| 2C | 0x82ae84 | `2c 00 00 00 00 00 00 00 00 00 00 00 00 00 00 2c` |  |
| 36 | 0x82ae32 | `36 00 00 00 00 00 00 00 00 00 00 00 00 00 00 36` |  |
| 37 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | `37 ff 00 00 00 00 00 00 00 00 00 00 00 00 00 36` |  |
| 38 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | `38 00 00 00 00 00 00 00 00 00 00 00 00 00 00 38` |  |
| 39 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | `39 ff 00 00 00 00 00 00 00 00 00 00 00 00 00 38` |  |
| 3A | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | no reply |  |
| 3B | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | `3b 00 00 00 00 00 00 00 00 00 00 00 00 00 00 3b` |  |
| 3C | 0x82b35a | `3c 00 ac 27 00 00 00 00 00 00 00 00 00 00 00 0f` |  |
| 43 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | `43 ff 00 00 00 00 00 00 00 00 00 00 00 00 00 42` |  |
| 48 | 0x82ac26 | `48 00 00 00 00 00 00 00 00 00 00 00 00 00 00 48` |  |
| 50 | 0x829b38 | no reply |  |
| 51 | 0x82b5d4 | `51 00 00 00 00 00 00 00 00 00 00 00 00 00 00 51` |  |
| 52 | 0x82b57c | `52 00 00 00 00 00 00 00 00 00 00 00 00 00 00 52` |  |
| 60 | 0x82ab9a | `60 00 00 00 00 00 00 00 00 00 00 00 00 00 00 60` |  |
| 61 | 0x82abe4 | `61 ff ff 00 00 00 00 00 00 00 00 00 00 00 00 5f` |  |
| 69 | 0x82b0a8 | `69 00 00 00 00 00 00 00 00 00 00 00 00 00 00 69` (+5 more) |  |
| 6A | 0x82af5a | no reply |  |
| 72 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | no reply |  |
| 77 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | `77 00 00 00 00 00 00 00 00 00 00 00 00 00 00 77` |  |
| 7A | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | no reply |  |
| 7B | 0x82b3a4 | `7b 00 00 00 00 00 00 00 00 00 00 00 00 00 00 7b` |  |
| 7C | 0x82b51c | no reply |  |
| 81 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | no reply |  |
| 90 | 0x827ae8 | `90 00 00 00 00 00 00 00 00 00 00 00 00 00 00 90` |  |
| 91 | 0x827b04 | `91 00 00 00 00 00 00 00 00 00 00 00 00 00 00 91` |  |
| 92 | 0x827b2a | no reply |  |
| 93 | 0x827c56 | `93 00 00 00 00 00 00 00 00 00 00 00 00 00 00 93` (+1 more) |  |
| 94 | 0x827b44 | `94 00 00 00 00 00 00 00 00 00 00 00 00 00 00 94` |  |
| 95 | 0x827b6a | `95 00 00 00 00 00 00 00 00 00 00 00 00 00 00 95` |  |
| 96 | 0x827b92 | `96 00 00 00 00 00 00 00 00 00 00 00 00 00 00 96` |  |
| 97 | 0x827bba | no reply |  |
| 98 | 0x827bd8 | `98 00 00 00 00 00 00 00 00 00 00 00 00 00 00 98` |  |
| 99 | 0x827bdc | no reply |  |
| 9A | 0x827bde | `9a 00 00 00 00 00 00 00 00 00 00 00 00 00 00 9a` |  |
| 9B | 0x827be2 | `9b 77 00 00 00 00 00 00 00 00 00 00 00 00 00 12` |  |
| 9C | 0x827c10 | `9c 00 00 00 00 00 00 00 00 00 00 00 00 00 00 9c` |  |
| 9E | 0x827cd4 | `9e 52 54 30 39 5f 56 33 2e 31 00 00 00 00 00 f4` |  |
| 9F | 0x827b2c | no reply |  |
| A0 | 0x827d26 | `a0 0e 23 21 29 0e bb 14 00 32 00 00 00 00 00 2a` |  |
| A1 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | `a1 ff 00 00 00 00 00 00 00 00 00 00 00 00 00 a0` |  |
| B0 | inline | no reply |  |
| BF | 0x82a776 | `bf 00 00 00 00 00 00 00 00 00 00 00 00 00 00 bf` |  |
| C0 | 0x82a7d4 | `c0 00 38 20 00 ff 4e 00 00 d7 d6 00 00 01 01 14` (+1 more) |  |
| C1 | inline | no reply |  |
| C2 | inline | no reply |  |
| C3 | inline | no reply |  |
| C4 | 0x8305e8 | no reply |  |
| C5 | inline | no reply |  |
| C6 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | `c6 00 00 00 00 00 00 00 00 00 00 00 00 00 00 c6` |  |
| C7 | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | no reply |  |
| C8 | inline | no reply |  |
| C9 | inline | no reply |  |
| CC | inline | no reply |  |
| CD | 0x82aae6 | `cd 00 00 00 00 00 00 00 00 00 00 00 00 00 00 cd` |  |
| CE | 0x82a9b2 | `ce 00 00 00 00 00 00 00 00 00 00 00 00 00 00 ce` |  |
| F0 | inline | no reply |  |
| F1 | inline | no reply |  |
| FE | 0x843df4 | no reply |  |
| FF | deferred to qc_app (`0x82AB6C`), second level `0x82C300` | no reply |  |
| the other 175 | default (`0x82A98E`) | `<byte with bit 7 set> ee 00 .. <checksum>`, checked for each | |

### 7.2 Reading the command table

- **New against the RY02 map** (`docs/FIRMWARE.md`): the R09 accepts `05`, `27`, `28`, `51`, `52`, `60`, `7B` and `7C`,
  which the RY02 sends to the default reply. `25`, `26` and `BF` answer here and were silent on the RY02. `61`
  answers `61 ff ff`. Every byte the RY02 accepts the R09 accepts too. None of the eight new ones was traced further.
- **"inline" with no reply.** `14`, `B0`, `C1`, `C2`, `C9`, `CC`, `F0`, `F1` are compared and dropped (they reach the
  dispatcher's `pop` at `0x82B71C`). `C5 <n>` and `C8 <n>` each store one flag byte (`0x82B97E`, `0x82B970`: one value
  for `n` = 1, another otherwise; which byte and who reads it was not traced). `C3 <a> <b>` calls `0x82CF56` when
  `b` = 1 and `0x82F212(4, 0)` / `0x82F212(0, 0)` for `a` = 1 / 2 (`0x82B946`; not traced).
- **Second level** (`0x82C300`, qc_app's task): the handler addresses are in `emu/R09-optical.md` section 4.
- **`A1`**: no sub-type table here; section 3 has every sub-type, and `cmdmap.py r09` sends none but `A1 00`.
- Replies are those of an image with empty history and default settings, each command with zero parameters.

**Never send to a ring**

| Command | What it does | Seen |
|---|---|---|
| `FE <minutes>` | `0x843DF4`, in the sleep library: builds a made-up sleep session of that length (at most 900 minutes, stages from the random source), then erases the sector `0x876000` and writes it back with that session: the ring's stored sleep is replaced | emulator: erase and write of `0x876000`, no reply |
| `FF 66 66`, `FF 66 66 66` | `0x82BE9C`: with bytes 1 and 2 = `66` calls `0x827656` (the reset path at `0x82C3EA` calls it too); with byte 3 = `66` also zeroes the 100-byte clock block's RAM copy at `0x208BDC`. By its form the Colmi factory reset | disassembly only; `FF 00` sent: no reply, no flash write |
| `A1 01`, `A1 06` | zero the factory calibration spans (section 3) | section 3 |
| `C5 01`, `C8 01`, `C3 ..` | a flag byte each, effect not traced (above) | `C5`, `C5 01`, `C5 02` sent in the emulator: no reply, no flash write, no reset in 3 s |
| `08` | saves both settings blocks (`ftl_save` `0x200` and `0x400`) and resets the chip, as on the RY02 | emulator: chip reset. The one entry here that is safe, but it drops the link |

### 7.3 Flash regions (4 KB sectors, `0x800000`..`0x880000`)

| Start | End | Size | User (operation and phase, emulator) |
|---|---|---|---|
| `0x800000` | `0x801000` | 4 KB | read: boot, update, cmd 08; from 0x83c55c |
| `0x801000` | `0x802000` | 4 KB | read: boot, update, cmd 08; from 0x83db38 0x83db3a 0x83db3c 0x83db44 0x840786 0x840788 0x840790 0x8407e2 0x8407e4 0x8407ec 0x840804 0x840806 |
| `0x802000` | `0x826000` | 144 KB | unknown (not written in the 9 simulated hours) |
| `0x826000` | `0x848000` | 136 KB | stock app image (code) |
| `0x848000` | `0x84e000` | 24 KB | unknown (not written in the 9 simulated hours) |
| `0x84e000` | `0x84f000` | 4 KB | erase: update; from 0x82956c; read: update; from 0x2b2 0x2c0 0x2ca 0x8a60 0x3ef40 0x3ef62; write: update; from 0x8295ba |
| `0x84f000` | `0x86f000` | 128 KB | erase: update; from 0x82956c; read: update; from 0x2b2; write: update; from 0x8295ba |
| `0x86f000` | `0x870000` | 4 KB | erase: update; from 0x82956c; read: update; from 0x2b2 0x2c0 0x2ca; write: update; from 0x8295ba |
| `0x870000` | `0x872000` | 8 KB | update staging bank (end is a guess); not touched |
| `0x872000` | `0x874000` | 8 KB | erase: boot; from 0x82956c; read: boot, update, cmd 08; from 0x8295e4 |
| `0x874000` | `0x875000` | 4 KB | read: boot, day, update, cmd 01 08 43; from 0x82978a 0x8297c6 0x8297e2 0x829888 0x8298e2 0x8298f4; write: day; from 0x8295ba |
| `0x875000` | `0x876000` | 4 KB | read: boot, day, update, cmd 01 08 43; from 0x82978a 0x829888 0x8298f4 0x83165c |
| `0x876000` | `0x877000` | 4 KB | erase: cmd FE; from 0x82956c; read: boot, update, cmd 01 08 FE; from 0x2b2 0x3f7b6 0x82978a 0x8297c6 0x8297e2 0x829888 0x8298f4 0x8316e4; write: cmd FE; from 0x8295ba |
| `0x877000` | `0x878000` | 4 KB | read: boot, day, update, cmd 08; from 0x82978a 0x8297c6 0x8297e2 0x8298aa 0x8298e2 0x8298f4; write: day; from 0x8295ba |
| `0x878000` | `0x879000` | 4 KB | read: boot, day, update, cmd 08 15; from 0x82978a 0x8297c6 0x8297e2 0x829888 0x8298aa 0x8298e2 0x8298f4; write: day; from 0x8295ba |
| `0x879000` | `0x87a000` | 4 KB | read: boot, day, update, cmd 08 15; from 0x82978a 0x829888 0x8298aa 0x8298f4 |
| `0x87a000` | `0x87b000` | 4 KB | unknown (not written in the 9 simulated hours) |
| `0x87b000` | `0x87c000` | 4 KB | read: boot, day, update, cmd 08 37; from 0x82978a 0x8297c6 0x8297e2 0x829888 0x8298aa 0x8298e2 0x8298f4; write: day; from 0x8295ba |
| `0x87c000` | `0x87d000` | 4 KB | read: boot, day, update, cmd 08 39; from 0x82978a 0x8297c6 0x8297e2 0x829888 0x8298aa 0x8298e2 0x8298f4; write: day; from 0x8295ba |
| `0x87d000` | `0x87e000` | 4 KB | read: boot, day, update, cmd 08; from 0x82978a 0x8297c6 0x8297e2 0x8298aa 0x8298e2 0x8298f4; write: day; from 0x8295ba |
| `0x87e000` | `0x880000` | 8 KB | unknown (not written in the 9 simulated hours) |

Reading the flash table:

- History areas written during the worn night, by the one write routine `0x8295BA` (erase routine `0x82956C`):
  `0x874000` activity, `0x877000`, `0x878000` heart-rate log, `0x87B000` stress, `0x87C000` HRV, `0x87D000` temperature;
  names from the readers (`43`, `15`, `37`, `39`) and from section 2. `0x876000` (sleep) was written only by `FE`: the
  night's session was answered from RAM (`0x843F08`) and no stored record was seen written.
- The update staged `0x84E000`..`0x870000` (the stock image's own length); `0x872000`..`0x874000` is erased at the
  first boot. `0x870000`..`0x872000` is the emulator's guess at the bank's end.
- Outside the app image the emulator's flash starts blank and `0x801000` holds the emulator's made-up config block:
  "unknown" and "apparently free" are statements about the emulator (`emu/README.md`, "R09: where the emulator is not
  the ring", lists the reads that settle them).

### 7.4 `ftl_save` calls

| Offset | Bytes | Caller (return address) | Phases |
|---|---|---|---|
| `0x200` | 100 | `0x82974a` | boot, update, cmd 08 9C |
| `0x400` | 352 | `0x82965c` | boot, day, update, cmd 08 9C |

### 7.5 Never read, written or erased, and blank (apparently free)

- `0x802000`..`0x826000`: 144 KB
- `0x848000`..`0x84e000`: 24 KB
- `0x87a000`..`0x87b000`: 4 KB
- `0x87e000`..`0x880000`: 8 KB

The worn night: 9.0 h, 173 flash writes, 299 bytes, 0 erases; update with the stock image completed: True; day phase notes: none.
