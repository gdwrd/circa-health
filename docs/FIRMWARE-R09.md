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
  `0x840000`..`0x84D000`. Since R09-19: by the RY02's layout the app slot ends at `0x84A000` and the ROM's settings
  storage (FTL) is probably `0x84A000`..`0x84E000`, so that range is not free (section 9.3).
- The staged update file must fit `0x84E000`..`0x872000` (147,456 bytes): the stock image body is 137,580 bytes, so a
  patched image may add at most 9,876 bytes before it reaches the history area. This is the tighter limit.
- The built images (`emu/patch_r09_full.py`) end at `0x847EC8` (`ca0002`, 1,372 bytes added), `0x8483A0` (`ca0003`,
  2,612), `0x848504` (`ca0004`, 2,968) and `0x848524` (`ca0005`, 3,000 of the 9,876): from `ca0003` on the image runs past `0x848000`, into the range
  the second bullet calls unnamed.
- Motion-log area: `0x87D000` is taken (temperature). `0x87E000`..`0x880000` (8 KB, two sectors) is named nowhere in
  the image and reads blank in the emulator. Confidence low until it is read on the ring.

RAM:

- App region `0x207C00`..`0x20EC00`, heap from `0x20EC00`: the same `update_ram_layout(0x7000, 0x7400, 0)` call
  (`0x82669E`). `.bss` is filled from `0x20898C` for `0x5D90` bytes (literal `0x826730`); the overlay `BootOnce` is
  copied to `0x20E71C`..`0x20E7E4` afterwards (table `0x2084B0`, loader `0x8269E4`).
- Free for patches: **`0x20E7E4`..`0x20EC00`, 1052 bytes** (RY02: `0x20DCF8` and up, 3848 bytes). The RY02 patch set
  uses 188 bytes (`0x20DCF8`..`0x20DDB4`). In the emulator the range reads all zero after 20 s.
  **On the ring it does not** (RAM read 2026-12-21, `ca0001` running): 1041 of the 1052 bytes are set and none looks like
  a pointer: power-up noise that nothing has written. Patch RAM is never zero by itself; a patch clears what it uses
  (the builds do: `test_patch_ram_starts_from_the_rings_power_up_noise`).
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
| FW7a light copy (`A1 0A` / `0B` / `0C`) and its stop hook | new design, built in `ca0004` (section 8) | Other chip, other driver, no drain timer, other sample format (below). | read: the call at `0x8378AA` (`fdf7e4f9`); stop: the first call inside the chip-stop function, `0x836CC6` (`01f0f2fa`) | each FIFO read is copied once; the copy ends at every kind of measurement end |
| FW17 batch lock | not needed (section 8) | `BATCH`, `WORK_PTR` and the algorithm it protects are not in the image. The R09's sample handler and every stop a command, a timer or the charger asks for run in one task (`hub`); the direct chip stop writes two flag bytes and one chip register. | none | stop requests at every 25 ms of a sample batch and one inside a FIFO read, under the real kernel |
| FW15b wear state (`A1 0F`) | ports with changes, built in `ca0004` (section 8) | The command part ports (number free). The hook is the wear detector's one call, not the verdict `0x836D1E`: the verdict reads 2 (worn) from the boot on, before any measurement. | hook `0x8366D0` (`fff7befc`, `bl 0x836050`); `CLOCK` `0x208BE0` | a finger-off run (`on_finger = False`): state changes once, with the clock of that minute; back on: changes again |
| FW16 `A1 10` peek | ports as is (addresses only) | Reads memory by range; ROM, RAM and flash ranges are the same (same ROM and SDK; 512 KB flash assumed as on the RY02). | command glue only | reads of ROM, RAM, flash; refusals |
| FW16 `A1 11` crash record, boot / fault / reset hooks | ports as is (addresses only) | `main`'s last call, the watchdog callback literal and its store are matched; the HardFault slot and `pxCurrentTCB` are ROM RAM. `FAULT_SPIN` gets a new address (`ringprobe.py` keeps a copy). | `SCHED_CALL` `0x8269B8` (`ecf703dc`), `WDG_CB_LITERAL` `0x8267C0` (`0x826507`), `STOCK_WDG_CB` `0x826506`, block above the `.bss` fill | boot count, a forced fault, a `WDG_SystemReset` |
| FW16 `A1 12` AON read | ports as is (addresses only) | ROM call only. | `AON_READ` `0x32F94` | read of `0x1C0`.. |
| FW16 `A1 13` fault selector | ports as is (addresses only) | One byte of patch RAM. | free RAM | set, read back |
| FW8 motion log (`A1 0D` / `0E`) | ports with changes | Records (batch hook) and the closer port: the clock step call and the clock word are matched. The flash area cannot stay: `0x87D000` is the temperature history. With `0x87E000`..`0x880000` the log has 32 pages, not 48. Only three numbers change in the port: the area's address (`0x87E000`), the page count 32 in `SCAN` (with its last page, 31) and the page count 32 in `STORE`; `PAGE_INFO`, `LOG_CMD` and the sector arithmetic are the RY02's text. Added, not on the RY02: `CHECK` before the first write after a boot (an area that is neither blank nor ours stops the log: state 1, nothing written or erased) and `A1 0E 57 49 50 45` ("WIPE"), which erases both sectors. | `CLOCK_CALL` `0x82731A` (`fff74aff`), `CLOCK_STEP` `0x8271B2`, `CLOCK` `0x208BE0`, `FLASH_WRITE` `0x829598`, `FLASH_ERASE` `0x829550` | the FW8 tests with the new area; the temperature day at `0x87D000` still stores and reads back |
| version tag and image header | ports with changes | The R09 holds the version as three pieces (`RT09_`, `3.10.22_`, `260420`) in three places plus the wrapper, not as one text three times; the three `260420` pieces are at `0x827EB8`, `0x82D6F4`, `0x82F0E8`. `ctrl_flag` is `0x0981` as on the RY02. | replace `260420` (4 times) with the 6-character tag; `.bss` length literal `0x826730` | version command and device information show the tag; the emulated update installs |

Two more matches, used by the tests only (the builder calls neither): the stack's "send data complete" routine that
sends the next waiting packet, `0x82DB7E` (RY02 `0x82A5CE`), right before `QUEUE_PACKET`; and qc_app's stack request,
`7 << 9` = 3,584 bytes at `0x827372` (RY02 `0x825296`). The send ring itself is `TX_RING` `0x209E46` (RY02 `0x209A32`): u16 next to send, u16 next free, 128 slots of 16 bytes.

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
| The wear thresholds on a finger | the detector's rule is read (section 8) but its proximity numbers come from the emulator's chip model (`0x1800` on, `0x0400` off) | `A1 0F` and `A1 0C` on a worn and an unworn ring |
| The chip's frames in the not-worn set-up and in blood-oxygen mode | read from the driver's own FIFO parser (`0x8377AC`), fed by a model written from that parser; no frame from a real chip was seen | a light copy (`A1 0A`) from the ring in each mode |
| Which stock event calls the direct chip stop `0x829A3A(0xFF)` after the boot | its seven callers (`0x829AB6`..`0x829C70`) were not traced; it ran once, 1.3 s after boot, in the timer task | not needed: the stop hook sits inside the chip stop and covers it |
| Flash `0x87E000`..`0x880000` and `0x848000`..`0x84E000` are free | no reference in the app image and blank in the emulator only; the ROM's and the boot patch's flash use is unknown; no R09 flash dump exists | reading both ranges on the ring (needs the peek command, so the first patched image must not write flash) or an SWD dump |
| Whether an RT09 board installs a modified image | `ctrl_flag 0x0981` is the RY02's value; nothing was tried | only a real install; the project rule is that no firmware goes on the R09 until that is decided |
| The flag `0x209CA4` (set by `A1 04`, written at `0x829412`, read at `0x82C946`) | its readers were not traced | read `0x82C900`..`0x82C960`; run motion-only with and without it |
| What `A1 01`, `06`, `07` do inside `0x833708`, `0x833E7A`, `0x833F0E` | not traced | not needed: our patches do not call them |
| Which `ftl_save` block is which | matched by size and order | not needed by any patch |
| Tap thresholds on the R09 | recorded on the RY02 ring only | a labelled tap recording from the R09 |

Settled since (emulator, `emu/test_r09_full.py`):

- "Set the start flag and call `READ_TICK(0)`" starts sampling (`A1 15`, `test_motion_only_stream_has_no_gaps_while_still`),
  except in the first 1.7 s after a boot, when the firmware's own first read tick ends the sampling it started.
- Mode `0x10` is ignored by the stock raw code while its 1 s timer is not running: no stock raw packet in the
  motion-only stream (same test).
- `r0` after the fall-through is not used by the stock tail; the hook reloads the sub-type, so `r0` while charging does
  not matter (`test_reads_work_on_the_charger`, `test_every_other_sub_type_answers_as_stock`).
- The wear verdict's values, which chip-stop call ends which measurement, and the FW17 race: section 8.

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

## 8. Optical patches on the R09 (`ca0004`)

`ca0004` = `ca0003` plus three calls redirected in the optical driver and a gate in front of the `A1` commands. It
writes nothing new to flash and needs no new RAM. Evidence: disassembly of the stock image (addresses below) and
emulator runs with the model kernel unless said otherwise; no byte was sent to a ring.

### Tasks

- The chip's interrupt handler `0x83384C` posts message (3, 0) with `0x82744C`. The task `hub` (entry `0x8273F7`,
  created at `0x827446`, stack `5 << 9` = 2,560 bytes, priority 2) takes it: `0x8273B0` → `0x833C94` → `0x8355C6` →
  `0x835594` → the sample handler `0x83518E`, which reads the FIFO (`0x83644E` → `0x8377AC`), runs the wear detector
  and the pulse library. Every run of `0x83518E` seen was in `hub`, under both kernels.
- A measurement is asked for with `0x833C60` (on) and `0x833C46` (off), which only post messages (3, 1) / (3, 2); `hub`
  runs them as `0x83563C` / `0x8356F0`. So the handler and every requested stop are the same task, one after the other.
- Stock code queues packets (`QUEUE_PACKET` `0x82DBB0`) from the timer task (the `69` readings, `0x82A1E8`), the
  Bluetooth task (`0x82B172`) and qc_app; never from `hub`. The ring has no lock.

### Which chip stop ends which measurement

The chip stop is `0x836CC2`: `bl 0x8382AE` with 2 (register `7B` = `a5`), then with 0 (`7B` = `00`); its argument is not
used. Four callers:

| Caller | In | Ends |
|---|---|---|
| `0x835726` | request-off `0x8356F0`, the request mask `0x20C010` became 0; task `hub` | `6A 01` (posted from `0x82AF92`); the real-time limit, 30.5 s after `69 01` (posted by `m_heart_rate_timer_id`, `0x82A3BA`); the not-worn stop (same timer, `0x829FEC`); a scheduled measurement, 15 s after its start (timer, `0x834480`); the charger (qc_app, `0x83438A`, mask `0xFFFF`); `A1 04` and `A1 05` (off `0xFFFF`, then on `0x800`) |
| `0x835716` | the same handler, the last bit of `0xA0` cleared while other bits stay: stop, then set up again with `0x834FC4` | a change of mode in a running measurement; not seen in a run |
| `0x83574E` | `0x83574A`, called from qc_app's start (`0x82728C`) | nothing: the boot, at 1 ms |
| `0x8355E0` | `0x8355D4`: clears `0x20C101` and `0x20C014`, stops; called from `0x829A3A(0xFF)` (`0x829A6C`) and, through `0x83575E`, from `0x827480` (shutdown and update paths) and `0x8275FA` | seen once, 1.3 s after boot, in the timer task |

A dropped link ends nothing: the real-time measurement ran on to its 30.5 s limit. On the charger stock stops the
measurement and starts the chip again 0.7 s later by itself.

### Light copy (FW7a)

- Hook: the FIFO read `0x8377AC(dev, &read index, write index)` has one caller and one bus read, `0x8378AA`:
  `bl 0x834C76` (`fdf7e4f9`, register `0xFF`, buffer `sp + 0x2C`, length `r7`) → `bl LIGHT_COPY`. The copy makes the
  stock call, keeps its result for the caller (0, or −1: nothing copied) and then queues packets. The other calls of
  `0x834C76` read registers, not samples. Chips with ID1 `0x30` take another path (`0x837AB0`); ours is `0x10`.
- What a read holds: whole frames only, at most `0x80` bytes. A frame is `spf` samples of each enabled light slot
  (interleaved), then the extra words; `2 × (slots × spf + extras)` bytes, big-endian u16. `spf` = `dev[4]`; slots and
  extras are counted by `0x83773A` into the caller's `[sp + 0x14]` and `[sp + 0x18]`. Seen: heart rate (`69 01`, `0A`,
  `0B`, `08`, scheduled) 16 bytes = 5 × 1 + 3; blood oxygen (`69 03`) 26 = 5 × 2 + 3, read two at a time (52); raw
  (`A1 04`) 26; after a not-worn verdict 6 = 0 + 3. The modes are not traced one by one: the head packet carries the
  shape, so the phone needs no table.
- Packets, per read: a head `A1 0C 00 <read number> <bytes> <spf> <slots> <extras>`, then `A1 0C <n> <n bytes>` with
  `n` = 1..12 (the RY02's packet) until the read is sent; unused bytes 0, byte 15 the checksum. `n` = 0 marks the head:
  the RY02 never sends it. The read number is one byte, 0 at `A1 0A`, +1 for every read while the copy is on.
- The phone: a head opens a read; the packets after it are appended until `bytes` are there. A head arriving early, or
  a number that is not the last + 1 (mod 256), means lost reads: drop the open one and go on. The extras' meaning (two
  channels and the proximity word last, in heart-rate mode) is in `emu/R09-optical.md`.
- Rate: 5 reads a second in heart-rate mode = 15 packets a second (RY02: about 10). Before a read is copied the
  send ring (`TX_RING`, 128 slots) must hold fewer than `LIGHT_ROOM` = 16 waiting packets; otherwise the whole read is
  skipped and its number is still used, so the phone sees the gap and never a half read. A read is at most 12 packets:
  so no more than 27 packets ever wait.
- On / off: `A1 0A` / `A1 0B`, echoed. Off by itself when the phone is gone (`CONNECTED` `0x82CF6A` answers 0 at a read:
  a dropped link does not stop the measurement) and at every chip stop.
- Stop hook: the first call inside the chip stop, `0x836CC6`: `bl 0x8382AE` (`01f0f2fa`) → `bl LIGHT_STOP`, which
  clears the copy flag and the wear state's read count and goes on to `0x8382AE` with `r0` kept. One hook for all four
  callers, so no measurement end can be missed. A new measurement is copied only after a new `A1 0A`.
- Stack: the copy adds 40 bytes below the FIFO read's frame plus `QUEUE_PACKET`. Real kernel, `hub` (2,560 bytes): the
  lowest free stack in a copied run was 1,520 bytes (heart rate) and 2,028 (blood oxygen), both inside stock code
  (`0x841CA8`, `0x839534`), not in the copy.
- Known limit: `hub` now queues packets too, a fourth task on a ring without a lock (stock already has three). A
  packet queued in the few instructions between another task's copy into a slot and its index store would be lost or
  mixed. Not seen in any run; the phone would see a bad checksum or a missing number.

### Wear state (FW15b)

- The verdict `0x836D1E(info)`, stored at `0x8351AC` into `0x208556`: 2 when the driver is not set up
  (`[0x20C1F8 + 0x14]` = 0) or the mode is raw (`info[9]` 7 or 8); else `0x836674`: 2 when the proximity channel is off,
  else the detector's stored state `[[0x208588 + 0x14] + 3]`: 1 = not worn, 2 = worn. No other value.
- That state starts as 2 and a measurement start (`0x835B2C`..`0x835B92`) keeps the last one. So the verdict reads
  "worn" from the boot on (stored at 301 ms, no measurement), and in the first reads of every measurement it is the
  previous measurement's. It cannot be the hook.
- The detector `0x836050` (one call, `0x8366D0`, after each FIFO read with new data) answers a change only: 1 = now not
  worn (three proximity samples in a row under the low mark; 0.6 s in the model), 2 = now worn, 0 = no change. A ring
  worn since the boot never gets a 2.
- Hook: `0x8366D0`: `bl 0x836050` (`fff7befc`) → `bl WEAR_SEEN`, which makes the stock call, returns its result, and
  takes: a change at once; else, from the fifth detector run of a measurement on, the detector's current state
  (`[state + 2]`). Four runs are 0.8 s, longer than the three samples a not-worn decision needs. The count is cleared
  at every chip stop.
- `A1 0F` answers `A1 0F <state> <t 4 LE>`, the RY02's layout: state 0 unknown (no measurement has looked since the
  boot), 1 worn, 2 not worn; `t` = the clock word `0x208BE0` when the state last changed (it steps once a minute).
- Against the RY02: lost: nothing in the layout. New: "worn" is known 1 s into a measurement, not at its first batch;
  raw modes (`A1 04`) and a set-up without the proximity channel leave the state as it was; between the low and the
  high mark (0.3 and 0.4 of the span) the state stays what the last measurement left.
- `ca0003` and older answer `A1 0F` as stock does (`A1 FF`); `A1 0A` / `0B` too.

### FW17: not needed

- The RY02's fault: the stop (task `hub`) cleared a work pointer while qc_app was inside the pulse batch. On the R09
  the batch (FIFO read, detector, pulse library) runs in `hub` itself, and every stop a command, a timer or the charger
  asks for is a message to `hub`: it runs between two batches, never inside one.
- The stops that are direct calls (`0x8355D4`, `0x83574A`: boot, shutdown, update, and the `0x829A3A(0xFF)` path) can
  run in another task while `hub` is in a batch. They write two flag bytes (`0x20C101`, `0x20C014`) and the chip's
  register `7B`, through the bus helper `0x834CAE`, which takes the bus mutex (`0x208C8C`) as the FIFO read does. No
  pointer is written; the driver's blocks are never freed.
- Run (real kernel, `test_measurement_stop_at_every_point_of_a_sample_batch`): eight measurements, `6A 01` at every 25 ms
  of the 200 ms between two reads, with the copy and without; and the direct stop's writes made in the middle of a FIFO
  read. No fault, no hang, each measurement ends within 30 ms of its request, the phone gets the packets stock sends (compared by type and order: under the real kernel the readings' timing moves).

### RAM and flash

- RAM: nothing new. `LIGHT` (`0x20E7F0`, 1 byte) and `WEAR` (`0x20E7F4`, 8 bytes) keep their RY02 places, inside the
  `.bss` fill since `ca0002`; the read number is the spare byte `0x20E7F2`, the detector-run count the spare byte
  `0x20E7F5`. Patch RAM still ends at `0x20E8A0`.
- Flash: 356 bytes of code after `ca0003`'s; the image ends at `0x848504` (2,968 of 9,876 bytes used). In `CMD` (before
  `FAULT_SPIN`, same length) one compare and one target change, as for `ca0003`: sub-types `0A`..`13` go to the new
  gate, which answers `0A`, `0B`, `0F`, lets `0C` leave as stock and passes the rest to `ca0003`'s code.

### What the Android app must change

- Light: decode the head packet (`n` = 0) and rebuild reads; samples are big-endian u16 in frames, not 3-byte tagged
  values; use the read number for gaps. Send `A1 0A` after each measurement start, not once.
- Wear: nothing in the packet; treat state 0 as "not known yet" for the first second of the first measurement.
- Both only on a ring whose version ends `ca0004` or later; older R09 builds answer `A1 FF`.

## 9. Before the first flash (R09-16)

Written before any ring was touched. Since then (R09-17) the owner's R09 runs `ca0001`, and its flash and memory were
read (`emu/firmware/flash_r09.bin`, `emu/firmware/dump_r09_20261221/`, local files). A claim is an emulator result
unless it says "ring" or names a source; R09-20 marked what the ring has since shown.

### 9.1 The files

All are for a ring that reports `RT09_3.10.22_260420` (hardware `RT09_V3.1`). On 3.10.21 the code and the RAM
addresses differ (`emu/R09.md`): never install a `ca000x` build on a ring that runs 3.10.21.

| File in `emu/firmware/` | Bytes | SHA-256 | Ends at | Adds to the one before | New flash writes |
|---|---|---|---|---|---|
| `RT09_3.10.22_ca0001.bin` | 137,884 | `ff81985dab4bf460d12f04b7862e34dbf0514ba0db66ec111c873f0b04041e63` | `0x847A4C` | stock + `A1 10` memory read, `A1 12` AON read. One 4-byte hook in the `A1` handler; the boot path is stock's | none |
| `RT09_3.10.22_ca0002.bin` | 139,032 | `b96499c81480361e4a8144dff2be07bd3d02614fb23174ae8fdc85eec418923b` | `0x847EC8` | crash record (`A1 11`, `A1 13`), every accelerometer sample (`A1 14`), motion-only stream (`A1 15` / `16`), double tap (`A1 09`). The first build that changes the startup: `.bss` length, the scheduler-start call, the watchdog callback | none |
| `RT09_3.10.22_ca0003.bin` | 140,272 | `e56a53e9ceecdc934332103489d978f8dd81596abd3a13984cdda183d22124ba` | `0x8483A0` | motion log (`A1 0D` / `0E`) | `0x87E000`..`0x880000` |
| `RT09_3.10.22_ca0004.bin` | 140,628 | `bc1106d0fad4656cc2745a01090b547f42054ae88ba7a9b61c64138267c79ce4` | `0x848504` | light copy (`A1 0A` / `0B` / `0C`), wear state (`A1 0F`) | none new |
| `RT09_3.10.22_ca0005.bin` | 140,660 | `d2218bdfe81dcc9a2068615c98e1117070d772223d63f44a6a46c506503374a1` | `0x848524` | honest values: pulse and temperature stored and sent as measured (section 10) | none new |
| `RT09_3.10.22_260420/RT09_3.10.22_260420.bin` | 137,660 | `5e85bb1a2fc0c4d2f25dd7ef8927bf00b17d15c78b60851f0183fe0aa4d71d2e` | `0x84796C` | stock: the way back | |
| `RT09_3.10.21_251107/RT09_3.10.21_251107.bin` | 137,492 | `ac833c69852ccfeae7b4f4ae18b664d26a036f96ecc23e6111f78b88b11c23f2` | | older stock: the way back with a record on a real ring (`emu/R09-hardware.md` 4) | |

Rebuild and compare: `python emu/patch_r09.py`, `python emu/patch_r09_full.py` (both assert the stock sha256).

### 9.2 What the emulator proved

- **The install is the vendor's own path.** The stock image's update handler stages the file at `0x84E000` and checks
  the hardware text, the length and the byte sum; the ROM's own SHA-256 code (run from the ROM dump) accepts the digest
  each build carries, with `ctrl_flag` `0x0981` as in stock; the image marks the staged file ready; the boot step
  copies it. A file with one changed byte is not installed and the old firmware keeps running.
- **Every build leaves a way back.** After each install the new image registers its Bluetooth services and takes
  another update: stock → build → stock; `ca0001` → each later build; each build → stock 3.10.21; `ca0003` → 3.10.21 →
  3.10.22; and after a forced HardFault the ring restarts, answers, holds the crash record and takes an update.
- **Stock behaviour is kept.** The stock R09 tests pass on every build; every other `A1` sub-type answers as stock;
  with a build's new features unused its packets equal the build before; the history and settings sectors are
  byte-equal to a stock run; the watchdog is kicked as in stock.
- **The stock firmware itself** runs a worn night (heart rate, HRV, stress, SpO2, steps, sleep, temperature, battery,
  charger) and answers the phone as the real ring did in the two captures (`emu/testdata/r09/`).
- **On the ring's own flash (R09-20).** Started from the dump, under the model kernel and under the ROM's kernel with
  the ring's own upper stack: `ca0001` starts without a reset and gives the ring's version texts (`93`, and
  characteristics 2A26 / 2A27 through the ring's stack), the ring's `16 01` answer, its three stored days (`BC 25`),
  and memory reads (`A1 10`) of ROM, flash and RAM return the bytes read from the ring. From there the emulated
  update installs stock, `ca0001`, `ca0002`, `ca0003`, `ca0004` and `ca0005`: each restarts once and answers, the app copy ends
  with flag `0x0901` and the staged copy with `0x0801`, as on the ring, with blank flash behind both. Re-installing
  `ca0001` gives the ring's flash back byte for byte, but for the 4 KB block `0x84C000` where the image saves its
  settings. `ca0002`..`ca0005` start from the ring's free-RAM bytes as from zeros. Nothing found speaks against
  installing `ca0002`, `ca0003` or `ca0004`.
- Numbers at this point: `emu/test_ringemu.py` 102 passed, 1 skipped; `emu/test_r09_patch.py` + `emu/test_r09_full.py`
  199 passed with the ring's dump files in place, 183 passed and 16 skipped without them. With `ca0005`: 255 passed with the dump files in place.

### 9.3 What is a model, not the ring

| What | In the emulator | Why it matters for a flash |
|---|---|---|
| The boot step that copies the staged image | still a Python model with the conditions read in the ROM (`Emu.rom_boot_copy`). Seen on the ring: its result. The ring's flash after the real install of `ca0001` equals the emulated install's (app flag `0x0901`, staged copy `0x0801`). The ROM patch is in the dump but its RAM part is encrypted and does not run here | it is the step that replaces the running firmware; power loss inside it is unknown |
| That a real RT09 takes an image we changed | **seen on the ring**: it took `ca0001` from the phone (R09-17) and runs it | a wrong digest costs nothing: the old firmware stays |
| The Bluetooth stack | default: a stand-in; "advertises" means "registered its services". With `RINGEMU_STACK=real` the ring's own upper stack runs from the dump (seven services, the version texts, a whole update); the lower stack (radio, link layer) and the phone stay stand-ins | on the ring the pass condition is: it advertises, connects, answers, and takes another update |
| Flash outside the app image | **seen on the ring** (the dump); the layout guess was right in every value (below). Without the dump: blank, with a made-up config block | where the settings live decides what must never be overwritten |
| Factory calibration, proximity and wear thresholds | with the dump: the ring's own record, loaded by the ROM's FTL code (228 bytes equal to the ring's RAM). The chip's proximity values are still invented | no patch depends on them; `A1 0F` and the optical values will differ on the ring |
| Battery voltage | the ring has an ADC calibration table (flag `0x209CD4` = 1) and the emulator's ADC value does not fit it: from the dump `03` answers the percentage stored in flash (88; the ring itself answered 81, and its RAM held 86 when read), and `Emu.battery_mv` is not followed | no patch reads the battery |
| Free RAM `0x20E7E4`..`0x20EC00` | zero. **On the ring: noise** (section 4). The builds were run from the ring's bytes | the crash record's magic check and the cleared patch RAM (`ca0002` and later) |
| The heap | not compared. On the ring at the time of the read: 264 bytes of the data heap free, 104 at its lowest | no build allocates; a later patch must not |
| The optical chip's frames in blood-oxygen and not-worn mode | written from the driver's parser | what the light copy (`ca0004`) carries in those modes |
| RAM kept across a reset | as on the RY02 ring | the crash record (`ca0002`) |
| Flash writes | instant; no power loss inside a page | the motion log (`ca0003`) |
| The send ring under four writers | no collision seen | `ca0004`'s light copy queues from a fourth task on a ring without a lock (section 8) |

**Flash layout, corrected.** Sections 4 and 7.5 call `0x848000`..`0x84E000` unnamed and apparently free. That is true
of the app image only. The ROM's settings storage (FTL: the two settings blocks and the **factory calibration**
record) is placed by the config block, not by the app. On the RY02's dump it is the 16 KB between the end of the app
slot and the update temp area. The R09's temp area is `0x84E000` and its update handler takes at most `0x24000`
bytes, so the R09's app slot is `0x826000`..`0x84A000` and its FTL is `0x84A000`..`0x84E000` (`LAYOUT_RT09` in `emu/ringemu.py`). **The
ring's config block and image table say the same** (R09-20; value by value in `emu/R09.md`). No build reaches the
FTL: `ca0005` ends at `0x848524` and the builders refuse a file over `0x24050` bytes. A later patch must not grow
past `0x84A000`. On the ring `0x847A4C`..`0x84A000` (behind `ca0001`) and `0x87E000`..`0x880000` (the motion log's
area) are blank.

### 9.4 What a failed install costs

| Outcome | Cost |
|---|---|
| The ring refuses the file in transfer, or the ROM's check fails | nothing: the old firmware keeps running |
| The image is installed and boots but does not advertise or cannot take an update | the ring. The board is potted in epoxy, no pad map exists, and no public tool programs this chip over its UART (`emu/R09-hardware.md` 4) |
| Power is lost during the boot-time copy | unknown |
| Settings | back to defaults after each flash in the public report (periodic temperature measurement went off): set them again |
| History kept on the ring | not known whether it survives: sync first |

### 9.5 The order

Each step only after the one before passed. The flash is R09-17, the owner's act. Ring lab refuses any ring whose
firmware does not start `RY02` (R09-8), so R09-17 begins with an app item that opens it for a ring on `RT09_3.10.22`
with these files. The app's installer (`flashFirmware` in `RingLab.kt`) is the one that has flashed the RY02; it
already compares the file's hardware text with the ring's and wants 30 % battery or the charger.

0. Optional, on the RY02 first: install `RY02_3.00.33_ca0009` (R09-18), the RY02 build made the R09's way (`0x0981`
   kept, digest recomputed). Same mask ROM: if the RY02 takes it, the ROM accepts a digest we compute. If it does not,
   the RY02 keeps `ca0008` and the R09 is not flashed until that is understood. It needs an app release that bundles
   `ca0009` (not built yet). Ring lab shows "sent" either way: read the version with "Check ring".
1. The R09: battery above 50 %, synced in the app, version reads `RT09_3.10.22_260420`.
2. Install `ca0001`. Pass: the ring advertises, the version reads `RT09_3.10.22_ca0001`, the app syncs. Set the
   settings again. Fail with the old version still there: nothing lost; stop and look at the update's replies.
3. Read from the PC (Windows; the phone's Bluetooth off; `RING_ADDR` set to the R09's address), small reads first:

   | | Command (`python emu/ringprobe.py …`) | Expect | Settles |
   |---|---|---|---|
   | a | `info` | firmware `RT09_3.10.22_ca0001` | the image runs |
   | b | `peek 0x801400 64` | starts `e2 be 21 87`, the config block's signature | the memory read works on flash |
   | c | `dump 0x801000 0x1000 r09_config.bin`, `dump 0x802000 0x400 r09_table.bin` | | the flash layout: app slot, FTL, temp area |
   | d | `dump 0x848000 0x6000 r09_gap.bin` | `0x848000`..`0x84A000` all `FF`; `0x84A000`..`0x84E000` not blank if it is the FTL | whether `ca0003` and `ca0004` land inside the app slot on blank flash |
   | e | `dump 0x87E000 0x2000 r09_logarea.bin` | all `FF` | the motion log's area is free |
   | f | `dump 0x208998 228 r09_calibration.bin` | not all zero | the factory calibration as loaded: keep the file, it is the only copy outside the ring |
   | g | `peek 0x209CD4 48` off and on the charger; `peek 0x20BD8C 1` | | battery block and ADC calibration flag; accelerometer id |
   | h | `dump 0x0 0x1000 r09_rom0.bin` | equal to the first 4 KB of `emu/firmware/rom_rtl8762.bin` | the RY02's ROM dump is this ring's ROM |
   | i | `dump 0x800000 0x80000 emu/firmware/flash_r09.bin` | 512 KB, about 44,000 reads, well over an hour; run it again to resume | everything the emulator starts from |

4. With `emu/firmware/flash_r09.bin` in place every R09 run of `ringemu.py` starts from the ring's own flash
   (`emu/README.md`, "Starting from a flash dump"). Compare it with the ring (`16 01`, `03`, `BC 25`), correct
   `LAYOUT_RT09` from read c, run `ca0002`..`ca0004` from the dump. **Done (R09-20)**: 9.2's last point; the tests are
   the `on_the_ring` ones at the end of `emu/test_r09_full.py` (skipped without the local files).
5. `ca0002`. Pass: as step 2, and `python emu/ringprobe.py crash` answers with a boot count. This is the first build
   whose startup differs from stock: do not install it before step 4.
6. `ca0003`, only if read d showed blank flash up to `0x84A000` and read e was all `FF`. (If the log's area is not
   blank the build stops its log and writes nothing until `A1 0E 57 49 50 45`; decide then.)
7. `ca0004`.

At every step the way back is the stock 3.10.22 file, or 3.10.21, through the same update.

### 9.6 Never send, and what has no backup

- Section 7.2's table. On any build, stock included: `A1 01` and `A1 06` zero the factory calibration, `FE <minutes>`
  overwrites the stored sleep, `FF 66 66` is the factory reset. `ringprobe.py` sends none of them by itself.
- Until read f is saved the factory calibration has no copy anywhere.

### 9.7 Decided for the owner (say so to undo)

- `ca0003` never erases or writes a log area that is neither blank nor its own; it waits for `A1 0E "WIPE"`.
- The R09's numbers for three RY02 commands differ, because stock R09 uses the RY02's: samples `A1 14` (RY02 `05`),
  motion-only on / off `A1 15` / `16` (RY02 `07` / `08`).
- `ca0004`'s light copy queues packets from the `hub` task on a send ring without a lock (section 8).
- The research downloads (`emu/sdk-ref/r09/`, 23 MB) are not in git; their URLs and hashes are in
  `emu/R09-hardware.md` 9.

### 9.8 Not done

- The app side for the R09 builds: the Ring lab gate, the three command numbers above, the light decoder for `A1 0C`
  with a head packet, the motion log sync on an R09.
- The ported tests under the real kernel (only the stock image and `ca0004`'s stop sweep ran there).
- Eight stock command bytes new against the RY02 (`05`, `27`, `28`, `51`, `52`, `60`, `7B`, `7C`) are not traced.
- The blood-oxygen, HRV and stress values of the stock image are not verified (the fake light has no red / infrared
  difference).

## 10. Honest values (`ca0005`)

`ca0005` = `ca0004` plus one redirected call and seven 4-byte edits in place. Where stock invents a pulse or a
temperature, `ca0005` stores and sends what was measured, or 0. New code: 32 bytes (`0x848504`..`0x848524`). No RAM,
no new command, no new flash write. Code room left in the app slot: 6,876 bytes (to `0x84A000`); RAM left: 864 bytes
(`0x20E8A0`..`0x20EC00`), as after `ca0004`.

| Site | Stock | `ca0005` |
|---|---|---|
| `0x835398`, the call of `set_temp` (`0x834B32`) behind the adjustment `0x835368` | stores the adjusted reading minus 200: squeezed toward 36.0 below 36.0, +1.0 from 36.0, never under 34.5; 0 outside 20.1..44.9 | calls the new code: byte `0x20C0F4` = the driver's reading (`0x208580`, tenths of a degree) minus 200, kept in 1..255. The adjustment still runs and still decides whether a reading exists (over 10.0, temperature bit set); only its result is dropped |
| `0x834B96`, half-hour timer `0x834B50`, second 50 with no reading | stores a random 36.0 or 36.1 | goes to the timer's own stop (`0x834B72`): nothing stored, no `73 27` |
| `0x82A17E`, live `69 0B` | a byte under 35.0 is sent as a random 36.0..36.9 | the byte is sent |
| `0x82A076`, live `69 01` | a pulse outside 40..220 becomes 0 | the pulse is sent |
| `0x82A1A4`, every live `69` type but `0A` and `0B` | a value of 0 is sent as a random 95..98 | 0 is sent |
| `0x8342E4`, scheduled measurement `0x83428C`, awake | under 40: a random 40..49 is stored; over 120 with a still hand: a random 95..104 | the algorithm's value goes to the log |
| `0x8341F0`, heart-rate log writer `0x8341EC` | stores 40..220 | stores 1..220: 0 is not stored |
| `0x83426E`, heart-rate log reader `0x83422A` (command `15`) | shows 40..220 | shows 1..220 |

Byte formats are stock's: pulse in beats, temperature in tenths of a degree minus 200. The app's decoding holds; the
values change (33.0 on the skin: `A6` on stock, `82` here; 37.2: `B6` and `AC`).

**The vendor's algorithms read what they read on stock.** Checked in the image and in the emulator:

- The pulse getter `0x83556C` and the algorithm's state are not touched: the sleep library (`0x84417C`, `0x8442F6`,
  `0x8444DC`) and the activity code (`0x830866`) get the same value.
- The heart-rate log: its descriptor (`0x845560`) is named once (`0x8344A0`) and used by the writer and the reader
  above only, and the reader's one caller is command `15` (`0x82C02C`).
- The temperature byte `0x20C0F4`: a read hook over a run with a live and a half-hour measurement saw two readers,
  the getter `0x834B4C` (its six callers all build packets) and the half-hour store. The raw reading `0x208580` is
  read by the adjustment and by the new code.

**Left as stock, still invented or altered:**

- `69 06`: the value is the pulse plus a random -1..+1 (`0x82A426`, `0x82A4B6`, `0x82A4EE`, `0x82A598`).
- Live HRV and stress (`69 08`, `69 0A`, bytes 4 and 5 of `69 0C`): replaced by a random 30..49 when out of range.
- `69 0C` bytes 9 and 10: a blood-pressure pair `0x83460E` computes from the pulse and a random number (about
  90..140 and 60..90). No sensor is behind it.
- In sleep the scheduled measurement stores a value under 70 and measures once more otherwise: stock's rule, no random.
- A stored temperature byte `FF` (45.5 and over) reads back as 0: the history reader `0x834AE0` does that.

**Emulator limits.** The vendor's algorithm gives no pulse under 43 on the model's light, at any model rate, so the
tests for 35 and for 0 set the getter's return value (both images). Pulse 130 with a still hand, and every
temperature case, come from the model through the driver. The random generator is the image's own (state in RAM):
with fewer calls the later random bytes (the `69 0C` pair) differ from stock's in the same run.
