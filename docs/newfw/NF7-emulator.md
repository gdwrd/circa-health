# NF7: the emulator as development rig and power meter

Scope: what `emu/ringemu.py` gets right only because the stock image behaves a certain way, what a from-scratch C firmware needs from it, how to meter power, and how to test.

Marks: **[V]** verified here, by reading the line named or by a run of 2026-12-22 on copies in a temp folder; **[S]** named source; **[G]** guess or inference. A mark on a table heading covers the table. `:N` means `emu/ringemu.py:N`. "Ring RAM dump" = `emu/firmware/dump_r09_20261221/00200000.bin` (local, untracked, read off our R09 on ca0001).

**Note of 2026-12-22 (NW9, deep sleep built).** What it found against the text below, which is otherwise left as written:
- Question 1: yes. The ROM's power manager runs with the patch and a Python-backed Bluetooth unit.
- Question 7 and the RTC row of 2.3: there is no conflict. Stock's clock (`0x8279EE`, `0x827A2C`) divides by 32,000 when the OTP flag `0x2001EC` is set, by 32,768 when not; the ring's RAM dump has it set. The emulator had left it 0. `LOW_HZ` is now 32,000. The sleep and wake totals do not prove the rate: the ROM computes them with a fixed 31.25 µs a tick. Only a ring can tell the oscillator's.
- 3.1, "watchdog disabled" on entry: on the patched path nothing disables it; it is lost with its block, and set up again at the wake-up (`0xE254`).
- The ring's 8 wake-ups a second and 6.9 % awake were with our build being read over Bluetooth. Stock alone, still and not connected, wakes once a second here, for advertising only: 0.3 % awake.
- 2.2 and ranks 3, 4, 6 of section 3: DLPS, the RTC's comparators, pads and clock gates are modelled now (`emu/README.md`).

**Note of 2026-12-22 (NW10, I2C, optical chip and link built).** Against the text below and NF2:
- 3.3, 3.4 and ranks 6, 7, 11 of section 3 and 9: I2C time, queues, faults and bus recovery, connection parameters, latency, pieces, link loss and a silent phone are modelled now (`emu/README.md`, "The parts around the CPU"). Pairing, `3E`, `22`, `3D` and the lower stack's buffers are not.
- 3.3, "16-entry FIFO": 16 to receive, 24 to send (the SDK's header).
- The ring's 8 wake-ups a second need no unknown cause. The link in the ring's RAM dump had 45 ms and latency 4: 4.4 a second idle, 7.4 while read without a pause. The 45 ms lie in the 25..50 ms, latency 4, 5 s that stock asks for when a phone comes back; 16 s later it asks for 100..125 ms. On the first link after a start it asks for nothing in the emulator (why was not traced).
- NF2 1, "polls with 10 ms OS delays": no. Before each transfer stock polls the status with 10 **µs** busy waits, at most 5 ms (`0x83945E`..); it never turns the controller off between transfers, so it cuts none.
- Stock's write returns when its bytes are queued, not sent. A refused short write is noticed only by the next transfer, which then fails in its place.
- NF2 2.2, result bytes 4 and 5: the level of slot 0 and 1 that stock's LED loop compares with the window in `51` (`0x8374C6`). With them the loop settles from both sides.
- Stock's blood oxygen stays 96..99 whether the light is fed 80 % or 97 %, and 99 without any pulse. The model's red and infrared slots are inferred, so this is a caution, not proof.

## 1. Findings

1. **Deep sleep does not exist in the emulator.** All `platform_pm_*` and `btmac_pm_*` calls return 0 and do nothing; the idle task only skips time (`:1064`). A firmware that never sleeps, or never wakes, passes. **[V]**
2. **The accelerometer model is the wrong part.** The ring's own ID byte is `0x44` (RAM `0x20BD8C` in the dump) **[V]**; the model answers 0 for `WHO_AM_I` (`0x0F`), so stock takes its other driver path (`20=37`). With the ID set to `0x44`, stock writes a different register set (`25=50`, `2E=DF`, `20=32`, ...) **[V, run]**. NF2 section 3 identifies an LIS2DW12-type part **[S]**. Statements in our docs built on the LIS3DH path are about code the ring does not run.
3. **The ROM patch can run today; the README's blocker is gone.** The ring RAM dump holds the decrypted patch RAM at `0x203800`. It equals the RY02's partial read over all 7,200 bytes that one has. With it loaded, the patch entry returned and set 111 hook pointers, all 111 equal to the ring's; stock then booted and answered `03` and `69 01` on both Bluetooth stacks, with no reset. **[V]** One precondition: 16 bytes at `0x202CE8` (loaded by the ROM's boot) must be filled from the dump, or the patch resets the chip (`0x807BC2`).
4. **24 hours in 80 seconds is reachable** with a change of about 10 lines (section 4). Now it runs at 5 to 6 x real time (24 h = about 5 h). **[V]**
5. **122 of 373 named ROM functions silently return 0** in the most real mode (`:1142`). Stock calls 14 of them, so nobody noticed; a new firmware will call others. **[V]**
6. **Driver mistakes are invisible.** With the I2C controller, its clock and the pads never configured, all three devices still answer; a powered-down accelerometer still delivers 25 samples a second; a pin interrupt disabled in the GPIO block still reaches the NVIC. **[V, run]**
7. **The step that can brick a ring is modelled more kindly than it is.** After an update the emulator checks two flags and the image id (`:441`) and jumps to `app_base + 0x400` (`:458`). The ROM also checks `ic_type` and the ROM UUID and jumps to `exe_base` from the header (`0x4BCA`). The ROM's own check (`0x8A82`) runs from our dump and refuses a wrong `ic_type`, a wrong UUID, a "not ready" flag and a wrong id. **[V, run]** The board is potted, so a refused image may be final **[S: `docs/FIRMWARE-R09.md` 9.4]**.
8. **Heap room is overstated by about 8 KB.** Free data heap: 8,424 bytes emulated (stock, real stack, 36 s), 264 bytes on the ring. Totals are equal (29,688). The missing part is mostly the ROM lower stack, which does not run here **[V for the numbers; G for the reason]**.

## 2. Inventory

### 2.1 ROM functions, by mode **[V: counted in a run on the R09 image]**

| Mode | Named ROM entries | Real ROM code | Python stand-in | Returns 0, does nothing |
|---|---|---|---|---|
| No ROM dump | all | none | about 100 `rom_*` methods | the rest |
| kernel `model`, stack `model` | 366 | 37 (`ROM_REAL`, `:55`) | 55 | 274 |
| kernel `real`, stack `model` | 366 | 211 (adds FreeRTOS and osif, `:68`) | 33 | 122 |
| kernel `real`, stack `real` | 373 | 214 (adds the upper stack's gate) | 37 | 122 |

With a flash dump, the ROM's FTL functions also run (`:141`, `:321`).

| Stand-in group (real / real) | Behaviour | Where |
|---|---|---|
| Flash read, write, erase | Python; erase 45 ms, page 0.7 ms, interrupts off; assumed figures | `:94`, `:1371`-`:1397` |
| Bank, header and image-id queries | constants or a search, not the ROM's table walk | `:1401`-`:1418` |
| `check_header_valid` | image id only | `:1418` |
| AON read / write | a dictionary; unknown registers read 0 | `:1459`-`:1466` |
| `WDG_Config`, `WDG_Enable`, `WDG_Restart` | only the mode is kept; timeout fixed at 4 s | `:101`, `:1469`, `:1399` |
| Log calls, `platform_random` | text shown; random = constant `0x1234 % n` | `:1475` |
| `platform_delay_ms/us` | time passes, CPU counted busy | `:1263` |
| `hci_if_*` | Python controller | `:1506`-`:1550` |

The silent 122 that matter for a new firmware: `platform_pm_*` (10), `btmac_pm_*` (8), `power_manager_*`, `platform_rtc_get_counter`, `WDG_Disable`, `WDG_ClockEnable`, `flash_erase`, `flash_write`, `flash_auto_write`, `flash_ioctl`, `ftl_ioctl`, block protection (4), `flash_try_high_speed`, all AES (20+), `btaon_fast_read` / `btaon_fast_update*`, `Pinmux_Deinit_rom`, `LOGUARTDriverInit`, `dfu_reset`.

Stock R09 calls these 14 directly: `hw_aes_init`, `hw_aes_decrypt_16byte`, `flash_set_block_protect_locked`, `flash_sw_protect_unlock_by_addr_locked`, `check_hci_mode_flag`, `power_manager_suspend_all`, `power_manager_resume_all`, `platform_pm_set_power_mode`, `platform_pm_register_callback_func`, `btmac_pm_set_power_mode`, `WDG_ClockEnable`, `WDG_Disable`, `setlocale`, `exit`.

### 2.2 Peripheral blocks

Dispatch is at `:610`: I2C, SPI, ADC, GPIO, TIM2..5, plus the RTC port at `:589`. Every other address in `0x40000000`..`0x400FFFFF` is plain memory: a write is kept, a read returns it. **[V]**

| Block | State | What is missing |
|---|---|---|
| Clock gates, `SYSBLKCTRL` `0x40000200` | absent (memory) | an ungated peripheral works |
| AON registers | dictionary | wake enables, wake status, DLPS bit (register 0 bit 1) have no effect |
| Pads, pinmux `0x40000280` | absent (memory) | wrong function, pull or direction works; no pad wake-up |
| GPIO `0x40001000` | half (`:862`) | status and end-of-interrupt only. No input level register, edge / level type, polarity or debounce. `raise_pin` pends the NVIC line even with the enable bit 0 (`:857`) |
| I2C0/1 | half (`:653`) | see 3.3 |
| SPI0/1 | half (`:819`) | instant; no device on the R09 |
| ADC | half (`:838`) | "done" always set; every channel reads the battery; no interrupt |
| RTC `0x40000100` | half (`:620`) | comparator 0 only. Comparators 1..3, tick and overflow interrupts absent. RY02 image: no interrupt at all |
| Second RTC view `0x40000140`..`0x58` (power manager wake-up times, counter at `0x40000158`) | absent | the ROM's sleep code uses it |
| Timers | half (`:870`) | TIM2..5 only, periodic only, at least 1 ms, no current value. TIM0/1/6/7 and the enhanced timers never fire |
| Watchdog `0x40006000` | absent as registers | the software side runs from a RAM flag and a constant (`:1046`). The app's timeout, mode and disable are ignored. The AON watchdog `0x40000190` is absent |
| Flash controller `SPIC0`, cache | absent | no cost for running from flash; no suspend |
| UART0/1, GDMA, AES, TRNG, LPC, PWM, KeyScan, QDEC, CAP_TOUCH | absent (memory) | status polls read 0 or hang |
| NVIC, SysTick, SCB | modelled (`:931`-`:1026`), real kernel only | `SCR` (deep-sleep bit) is ignored |
| Memory map | **RAM is mapped to `0x23FFFF`** (`:212`) | the chip ends at `0x216000`: an overrun passes. The flash alias `0x01800000` is not mapped, so a direct read faults |

A plus: an unaligned 32-bit load faults, as on an M0+ **[V, run]**.

### 2.3 Shaped to the stock image **[V]**

| Assumption | Where |
|---|---|
| The wrapper string `RT09` switches the whole R09 model on | `:166` |
| Entry at `app_base + 0x400`; the header's `exe_base` is not read | `:458` |
| App RAM starts at `0x207C00`; heap split `0x7000` / `0x7400` written before boot | `:43`, `:382` |
| Made-up factory record at FTL offset 0 (without a dump) | `:253` |
| Pins: accelerometer 22, optical 29, charger 13 (raised by hand) | `:121`, `:750` |
| Battery ADC = the inverse of stock's own conversion | `:843` |
| Each RTC read is one count after the last (stock's clock needs it) | `:605` |
| Optical chip oscillator tuned so that stock's clock check passes against a 32,768 Hz RTC | `:814` |
| RTC at 32,768 Hz. The ring's ROM config says 32,000 (`0x2003C8` in the dump), and the ring's sleep and wake totals add up to its counter at 32,000 (5,692.8 s against 5,689.7 s; 32,768 gives 5,556 s) | `:601` |
| Stand-in stack: only "add service" and "send" are understood; queue messages copied from stock's | `:1476`-`:1492`, `:1659` |
| Phone writes to service start + 2, notifications at start + 5 | `:1642`, `:1676` |
| `03`-style commands: 15 bytes plus checksum, service `6e40fff0` | `:469` |
| First write 20 ms after the link | `:1668` |
| Idle task found through ROM RAM `0x201340` (not by task name: safe for a new image) | `:1083` |
| App RAM survives every reset | `:407`; `README.md:254` says the ring's does not |

### 2.4 Sensor and charger models

| Part | Modelled | Not modelled |
|---|---|---|
| Optical chip | start / stop (`7B`), one 16-byte frame every 200 ms, proximity, NTC, status `04` (`:792`-`:817`) | everything in `40`..`57`: sample period, samples per frame, frames per interrupt, LED current, gain, second and third light slot, saturation, ambient light, overload status, auto-gain, proximity-only mode, the oscillator trim. FIFO overrun is silent |
| Accelerometer | LIS3DH-like: 25 Hz, FIFO count, data, click, always on (`:707`) | the ring's part (finding 2). Rate and power mode ignored; no overrun bit; no FIFO-threshold interrupt; no wake-up, inactivity or 6D interrupt; self-test, temperature; scale fixed at 8 mg a step |
| Charger | register map, power good, charging, done (`:696`) | its I2C watchdog (40 s), a voltage that rises on charge, faults, the interrupt on plug-in, cutting the battery off |
| Battery | an input voltage | discharge curve, sag under load, brown-out |

## 3. What must change, ranked

Rank = how surely a bug passes here and fails on the ring.

| # | Gap | Bug that would pass | Result on the ring |
|---|---|---|---|
| 1 | Boot checks and entry point | wrong header field, image too large, entry not at `+0x400` | ring does not start; no way back |
| 2 | Update receiver in the new image | works once here, but not from a bad state | locked out of further updates |
| 3 | DLPS | never enters; never wakes; state lost | flat in hours, or dead until the charger |
| 4 | Pad wake-up and GPIO | wrong polarity, level left active | endless wake-ups or missed interrupts |
| 5 | Accelerometer identity | whole driver written to the wrong map | no motion data |
| 6 | I2C fidelity | missing clock, pad, enable; no timeout | bus dead or task stuck |
| 7 | Watchdog | feeding too slowly for the configured time | restart loop |
| 8 | ROM patch, heap | allocation that fits here and not there | assert, 4 s hang, restart |
| 9 | Silent zero returns | a call believed to work | anything |
| 10 | Bluetooth controller | connection parameters, pairing, long packets | high drain, pairing fails |
| 11 | RAM and reset reasons | reliance on kept RAM | bad state after a reset |
| 12 | Flash time and wear | an erase during a sensor deadline; one sector worn | lost samples; dead sector in months |

### 3.1 DLPS: what the ROM does, and the model it needs

Read in the ROM dump **[V]**:

| Step | ROM | Content |
|---|---|---|
| Idle hook | `0xD5EE` | asks every registered unit (platform, Bluetooth) with interrupts off; plain `wfi` at `0xD5EA` if no sleep |
| Check | `0xDCAC` | refuses with a code: 1 mode, 2 wake-up limit reached, 3 a ROM check function, 4 log not idle, 5 an app callback said no (its address is kept), 6 an interrupt came in, 7 too little time, 8 a flag |
| Time available | `0xDAEC` | the next OS timer minus the on and off delays; one tick or less is refused |
| Store | `0xDD88` | scheduler suspended, SysTick stopped and its rest saved, app "store" callbacks |
| Enter | `0xE15C` | app "enter" callbacks, **watchdog disabled**, AON register 0 bit 1 set, `wfi`, then an endless loop: code after it never runs |
| Wake | `0x4EFE` → `0x4EE6` → pointer `0x2000F8` (`0xD22D` on the ring) | **through the reset vector**, before any RAM clear; peripherals are at reset values |
| Restore | `0xE254`, `0xDE5C`, `0xDDB4` | AON bit cleared, watchdog set up again, app "exit" callbacks, tick count moved on by the RTC time slept, statistics |

- The ROM patch replaces parts of this: the check (`0x204A7D`), the platform enter and exit (`0x2006E8`..`0x200714`) and the Bluetooth pair (`0x204A29`, `0x20494B`) **[V: hook pointers in the dump]**. So DLPS must be tested with the patch running.
- The ring does this with stock-based firmware: the dump shows mode 2, both units registered, 46,024 wake-ups in about 5,690 s **[V]**. Awake 391 s of that, 6.9 %, if the 32-bit sleep counter wrapped once **[G: the awake counter could have wrapped instead]**. It was being read over Bluetooth all that time.
- `platform_pm_get_statistics` and `_error_code` give the same numbers on a ring, so the model can be checked against a ring later.

**Model:** run the ROM's power manager and the patch as they are, and model only the hardware edge at `wfi` (`0xE1EA`) with the AON bit set:

1. Wake at the earliest of: the RTC comparators in `0x40000140`.., an enabled wake pad at its active level, the controller's next radio event.
2. Move time there. Add the exit delay.
3. Fill every peripheral block with reset values, stop TIMx, clear the NVIC. Keep retained RAM and AON.
4. Set the wake reason and start at `0x4EFE`.

The Bluetooth unit's check needs the ROM lower stack, which does not run; register a Python-backed unit that allows sleep until the next advertising or connection event. **[G]** that this is enough.

Two cheap guards at sleep entry catch most faults: log the refusal reason, and fail the run if an I2C transfer is open or an enabled wake pad is already active.

### 3.2 ROM patch: risk of testing without it

It replaces `pvPortMalloc`, `os_timer_create`, `os_msg_queue_create`, `WDG_SystemReset`, `flash_ioctl`, `flash_erase`, the reset-reason source and most of DLPS **[V / S: `docs/FIRMWARE.md` "ROM patch RAM"]**. In the one comparison made, 36 s of stock, patched and unpatched runs gave the same heap figures and the same phone packets **[V]**. So the everyday risk is small; the risk sits in resets, flash and sleep. With finding 3, use the patch always.

Limit: the dumped copy is from a running chip, so its variables are not fresh. The code before `0x207400` is what ran.

### 3.3 I2C and GPIO

- `:653` handles only target, data, status, and "nothing at this address". It ignores the enable bit, bus speed, FIFO depth, clock gate and pads, and answers at once, so a transfer takes no time. A 192-byte accelerometer read takes about 5.9 ms at 300 kHz (arithmetic).
- Add: gate, pad function and enable must be right, or the transfer aborts; each byte costs 9 clocks of the programmed speed; 16-entry FIFO **[G: depth]**.
- Add a fault switch: the next transfer gets no acknowledge, SCL is stretched for N ms, or SDA is stuck until 9 clock pulses.
- GPIO: hold a level per pin; derive status from type, polarity, enable and mask; the same level feeds the wake-up logic.

### 3.4 Bluetooth controller

| Behaviour | Now **[V]** | Needed |
|---|---|---|
| Advertising | enable is acknowledged; no events, no timeout, interval unused | events at the programmed interval (for power); the phone finds the ring only while it advertises |
| Connection interval | fixed 48.75 ms (`:86`) | the phone's choice, latency and timeout |
| Parameter update | the command "succeeds" and reports 48.75 ms again (`:1540`) | takes effect, or is refused |
| Request over L2CAP signalling | dropped: only channel 4 is read (`:1605`) | accept and refuse cases |
| Pairing (channel 6) | dropped, never completes | at least "refused"; a real exchange only if the design bonds |
| Long packets | no fragments (`:1602`); data length answered, not applied | needed for bulk sync |
| MTU | the phone may ask (`:1559`); 247 works | also a ring-initiated request |
| Disconnects | timeout `08`, local `16`, remote `13` | add `3E` (failed to establish), `22`, `3D`; reconnect in the middle of a sync |
| Memory | lower stack's buffers absent | take 8 KB from the data heap at boot, so free heap matches the ring |

### 3.5 Flash, reset, watchdog

- Count erases per sector and fail above a budget. Time is assumed; the part number is unknown.
- Power loss during an erase or write is not modelled. Add: stop the run inside an erase and boot again from that flash.
- On reset, fill app RAM with noise. `test_r09_full.py:1148` already does this once; make it the default for power-on and for mode 3.
- Watchdog: decode the control word at `0x40006000` (or let the ROM's `WDG_*` run, they only touch this register) and use its real period.

## 4. Speed

All **[V]**, on this PC, stock R09 image with the ring's flash dump, real kernel. "Changed" = the scratch copy below.

| Case | Now | Changed |
|---|---|---|
| Idle, stand-in stack | 5-6 x real time (300 s in 63 s) | an hour in 3.7 s |
| `69 01`, 60 s | 11.2 s | 0.37 s |
| **24 h, clock set, stock's schedule, not connected** | about 5 h (from the rate) | **80 s** |
| 5 min, ring's own stack, not connected | not measured | 0.43 s (24 h: about 2 min) |
| 5 min, ring's own stack, connected at 48.75 ms | not measured | 3.2 s (24 h: about 15 min) |
| 5 min, back-to-back `69 01` | not measured | 2.6 s (24 h: about 13 min) |

Why it is slow: after each 100 Hz tick the idle task runs 4,000 cycles (`:1063`), and each pass stops in Python three times (`flash_get_flash_exist`, `LogUartDMAIdleHook`, `platform_rtc_get_counter`: 98,000 stops each a minute).

The change:

1. Idle budget 300 cycles instead of 4,000: 7 x faster by itself.
2. When idle, step the tick count over ticks in which no task wakes: `xTickCount` `0x20134C`, `xNextTaskUnblockTime` `0x201368`, up to the next hardware event.

Check: 120 s ticked against tickless with a measurement in it: same 10 phone packets, same tick count, app RAM equal in every byte.

Once DLPS is modelled, the ROM moves the tick itself, and step 2 only covers awake idle.

**A 24 h scenario is feasible: about 2 min unconnected, plus the time connected.** A sensor model that raises an event for every sample costs more: `Emu.wear` (25 events a second) made a 2 h run take 237 s against 9 s without; use FIFO interrupts instead.

## 5. Power meter

Smallest form: one class `Meter` (about 80 lines), one table of currents, one print at the end. It reads events the emulator already has; the firmware needs no change.

| Subsystem | Counted from | Hook | Current or charge |
|---|---|---|---|
| CPU active | executed cycles + I2C bytes x 9 / bus speed + busy waits + flash time | `on_block` `:991`, `busy` `:1263` | 3 mA **[S: NF3, an estimate]** |
| Idle, no DLPS | skipped time while no sleep was entered | `:1065` | the same 3 mA until measured, so a missing DLPS stands out |
| DLPS | skipped time after a real entry | 3.1 | 3.9 µA **[S: Realtek RTL8762EMF datasheet 0.91, table 26]** |
| Advertising | events x charge | controller | 16.5 µA average at 1 s, 23 bytes, 0 dBm **[S: same, table 27]** |
| Connection | events x charge + bytes | `conn_event` `:1571` | 6.5 µC at 48.75 ms **[S: NF3]**; RX 5.3 mA, TX 5.9 mA at 0 dBm **[S: datasheet]** |
| Optical chip | on-time by mode, scaled by LED code and sample rate | writes to `42`+4n, `4D`, `4F`, `7B` | HR 80 µA, SpO2 500 µA, 1 Hz off-finger 10 µA, sleep 0.4 µA **[S: VC30F datasheet p. 4; units lost in the PDF text, read by magnitude]** |
| Accelerometer | time by rate and mode | writes to `20`, `25` | 25 Hz low-power 3: 4.5 µA; low-power 1: 1.5 µA **[S: NF2 3.3]** |
| Flash | erases x 45 ms, pages x 0.7 ms | `:1380`-`:1397` | about 10 mA **[G]** |
| Fixed | always | | charger 6.5, regulator 3, self-discharge 0.6 µA **[S: NF3]** |

- LED charge: pulse width is not known, so use datasheet average x (LED code / stock's code) x (rate / 25 Hz) as a relative figure. **[G]**
- Output: mAh a day, days on 14 mAh, share per subsystem, wake-ups an hour, longest awake stretch, DLPS refusals by reason, erases per sector.
- One-minute buckets to CSV show what a night or workout costs.

A prototype of the counters on stock **[V]**:

| Stock schedule, settings on | CPU executing | I2C traffic at 300 kHz | Light on |
|---|---|---|---|
| Lying still, 2 h | 0.007 % | 0.016 % | 1.4 % |
| Walking motion with click interrupts, 2 h | 0.228 % | 0.637 % | 2.6 % |
| Lying still, first 20 min only | 0.023 % | 0.090 % | 7.9 % |

Bus waiting is two to four times the computing, and today it costs nothing in the emulator. A short run overstates the light: meter whole days. These runs use the wrong accelerometer path (finding 2), so they are not a budget.

**Accuracy.** Good for comparing two builds and finding "forgot to switch off". Not a promise of days: CPU current is unpublished, one cycle per instruction is optimistic, wake-up overhead is unknown. Calibrate with one number, a ring's battery voltage over 48 h on a known build.

**Scripted day**

| Time | Input | Phone |
|---|---|---|
| 00:00-07:00 | still, a turn every 20 min, pulse 50-60 | away |
| 07:00-09:00 | worn, small motion | sync at 07:05 |
| 09:00-12:00 | desk recording | sync every hour |
| 12:00-12:30 | walk recording | connected |
| 12:30-18:00 | desk, phone out of range for 2 h | two reconnects |
| 18:00-18:45 | workout, pulse 150 | connected, live values |
| 18:45-22:00 | desk, 10 min off the finger | sync every hour |
| 22:00-23:00 | on the charger | sync |
| 23:00-24:00 | still | away |

## 6. Scenario inputs

What exists **[V: listed and counted, contents not copied]**:

| Place | Kind | Files | Size | Length |
|---|---|---|---|---|
| `recordings/` (untracked) | RY02 light queue, `n,arrival_ms,value` | 11 | 460 KB, 18,466 values | 4-94 s each |
| | RY02 motion at the desk | 5 | 2.2 MB, 56,039 samples | 39-938 s |
| | RY02 motion, walk | 3 | 512 KB, 13,404 samples | 42, 187, 305 s |
| | motion, other or unlabelled | 12 | 2.5 MB, 65,154 samples | 4 files empty; the longest 950 s |
| `emu/testdata/taps.csv` (tracked) | motion with double taps | 1 | 41 KB | 50 s |
| `emu/testdata/r09/` (tracked) | phone-protocol captures from our R09 | 5 | 2-36 KB | |

**There is no R09 light or motion recording, no night, no run, no cycling, no typing, and nothing with light and motion on one clock.** No reference pulse either. The RY02's light cannot stand in: other chip, other format.

Needed, in this order:

| # | Recording | Length | Why |
|---|---|---|---|
| 1 | HR-mode light + 25 Hz motion, one clock, still, with a chest strap or pulse oximeter | 10 min, 3 LED levels | beat detection, LED current choice |
| 2 | The same: desk, typing | 30 min | motion rejection |
| 3 | The same: walk, run, cycle, with a chest strap | 10 min each | the hard cases |
| 4 | A full night, motion + light windows | 7-8 h | sleep, HRV, battery |
| 5 | Red and infrared, still | 5 min | SpO2 |
| 6 | Off the finger, loose, on a table, on the charger | 2 min each | wear detection |

What our builds can record now **[S: `docs/FIRMWARE-R09.md` sections 5, 8]**:

| Stream | Command | Rate |
|---|---|---|
| Every accelerometer sample | `A1 14` with raw mode, or `A1 15` / `16` motion only | 25 Hz |
| Optical queue, whole reads with a number | `A1 0A` / `0B` / `0C`, during a measurement | 25 Hz per slot, 15 packets/s |
| Motion log in flash | `A1 0D` | one record a minute |

- Light and motion can probably run together, but this was not tried; the link carries both (15 + about 25 packets a second) **[G]**.
- A light measurement ends after 30.5 s, so a long recording has a gap at every restart; the app must send `A1 0A` again each time.
- The app does not yet save R09 light as a file the emulator reads; `load_light` (`:1734`) takes the RY02's format only. A new loader and `vc30_frame` fed from it are small.
- A night by Bluetooth streaming would drain the cell. Record it with the new firmware, in flash.
- Arrival time is not sample time. Use the read number and the sample counter as the clock.

## 7. Tests for a C firmware

| Layer | How | Speed |
|---|---|---|
| Algorithms (filters, beats, steps, sleep features, record packing, CRC) | pure C, no SDK headers, built for the PC as a DLL and called from `pytest` with `ctypes`, fed by recordings; the same source goes in the image | milliseconds |
| Same code on the target | the function in the image called through `Emu.call` (`:537`) with the same input; output must be equal | seconds; also gives cycles |
| Drivers | whole image, sensor models, fault switches | seconds |
| Whole image | phone-side API only | minutes |
| Ring | read-only probe: statistics, refusal reason, battery | days |

No Arm GCC is on this PC's path; `clang` 15 is **[V]**.

**Existing tests against a new image** **[V: read]**

| Group | Reuse |
|---|---|
| Exception layer (`test_ringemu.py:19`), ROM lower stack answers (`:1255`, `:1270`), ROM integrity check (`:1646`), charger registers (`:1679`), bus addresses (`:1708`) | tests of the emulator; keep as they are |
| Damaged or changed image not installed (`:831`, `:1630`), update round trip (`test_r09_full.py:380`, `:393`, `:408`) | the flow is reusable; build names and version replies change. The most valuable set |
| Boot to idle (`:1357`), watchdog after a long mask (`:61`), RAM noise at boot (`test_r09_full.py:1148`), phone leaves in the middle of a stream | the idea is reusable; the checks are rewritten |
| `r09_day` (`:1443`) | the scenario is reusable (`walk_hz`, `turn`, `still`, `charging`); all reads are stock's protocol |
| Everything with `A1`, `69`, `15`, `37`, `39`, `43`, `BC` | stock protocol: only if the new firmware speaks it |
| 65 / 54 / 19 / 1 distinct stock addresses in `test_ringemu` / `r09_full` / `r09_patch` / `replay` | not reusable |

Used as they are by any image that keeps the services: `command`, `ble_write`, `notified`, `ota_start`, `ble_disconnect`, `charging`, `battery_mv`, `still`, `turn`, `walk_hz`, `skin_c`, `on_finger`, `mtu`, `save_flash`, `resets`.

**Acceptance: a day in the life.** Section 5's day, real kernel, ring's own stack, ROM patch, DLPS. Pass when:

- no reset, fault, lockup or watchdog; every task keeps at least 20 % of its stack free
- every sensor sample is stored or its loss is counted; no gap in the records after the last sync
- pulse within 3 beats of the input while still; steps within 5 % of the walk fed
- asleep more than 99 % of the night; no refusal reason lasting over a minute
- the meter is at or under the budget for each subsystem
- free data heap at least 2 KB with the lower stack's share taken

**Update round trip**

| Case | Extra check |
|---|---|
| stock → new → stock → new | settings, factory record (FTL offset 0) and stock history unharmed after the way back |
| new → new, larger and smaller | no tail of the old image runs |
| new → new with the link lost at 0, 50, 99 % | the old image still runs and takes the next update |
| new → wrong ring, bad hash, bad header, too large | refused before the restart |
| every boot failure the image can detect | still advertises and takes an update |
| battery under the limit | refuses to start |

Update code sits in the app, not in the ROM **[S: `emu/README.md` "What an update has to pass"]**. A new image without a working receiver cannot be replaced. Test the receiver first, in every state.

## 8. Open questions

1. Does the ROM's power manager run with the patch, given a Python-backed Bluetooth unit? Not tried. If not, a behavioural DLPS model costs about the same but tests less.
2. What the ROM's boot leaves at `0x202CE8` and from where (efuse or config block). Copied from the dump for now.
3. Which RAM is kept in DLPS and which after each kind of reset, buffer RAM at `0x280000` included.
4. CPU current at 40 MHz, wake-up time and its charge: not published in the files here.
5. The flash part: erase time, endurance, whether code can run while it is written.
6. LED pulse width per setting; the FIFO's behaviour when full.
7. Whether RTC users should see 32,000 or 32,768 Hz. The ROM's config says 32,000; stock's clock divides by 32,768 (`emu/R09-optical.md` "Clock"). If both hold, stock's clock runs 2.3 % slow between syncs, which would show.
8. Does the ROM lower stack take all of the missing 8 KB, or do later app allocations take part of it?

## 9. Recommendation

**Before the first from-scratch image goes on a ring, in this order**

| # | What | Why | Size | Verify |
|---|---|---|---|---|
| 1 | Tickless idle and the short idle budget | everything after it is tested in minutes | S | 120 s equal in packets and RAM; both suites unchanged |
| 2 | Fail loudly: a "returns 0" ROM call, an unmodelled register block, RAM past `0x216000` stop the run, with an allow-list for stock | ends silent passes | S | stock runs with its list of 14 |
| 3 | The ROM's own boot checks and `exe_base` | rank 1, a brick | S-M | wrong UUID, type, size, flag each refused; stock and `ca0005` still install |
| 4 | Run the ROM patch from the RAM dump by default; take 8 KB for the lower stack | resets, flash, sleep and heap as on the ring | S | 111 hooks equal; free heap near the ring's |
| 5 | Accelerometer as on the ring: ID `0x44`, rates, modes, FIFO threshold, wake-up and still interrupts, 0.488 mg steps | the driver is written against it | M | stock takes the `0x44` path; `A1 14` values match the dump's FIFO scale |
| 6 | GPIO levels, types, enables; pad function and clock gates checked | ranks 4 and 6 | M | stock passes; each missing step fails a small test |
| 7 | I2C time, enable, speed, and the fault switch | hangs and energy | S-M | 192 bytes take 5.9 ms at 300 kHz; a stuck bus is recovered |
| 8 | **DLPS** through the ROM's power manager; RTC comparators 0..3 and the power-manager view | 99 % of the ring's life | L | stock sleeps with a refusal log; wake-ups a second near the ring's 8 while connected; a build with a never-true check callback fails |
| 9 | Watchdog from its register; RAM noise at reset; reset reasons through the patch | restart loops | S | a 1 s setting resets at 1 s |
| 10 | Power meter with the scripted day | the 7-day goal | M | stock within a factor of 1.5 of the 58 h measured on our ring (NF3 section 5) |
| 11 | Controller: advertising events, real connection parameters, latency, link loss in a sync; the phone's service prefix as an input | sync and radio power | M | the interval asked for is the interval run |
| 12 | Update round-trip suite (section 7) | the only way back | M | all rows |

Items 1 to 4 are about a day of agent work together **[G]** and make the rest cheaper. Development can start after item 4; the first install waits for 1 to 12.

**Can wait**

| What | Size | When |
|---|---|---|
| Optical chip's `40`..`57` (rate, batch size, LED current, gain, saturation) | M | before the light driver leaves stock's settings; until then assert that the writes equal stock's |
| R09 light recordings: app export, loader, replay | M | with the first algorithm work |
| Power loss in a flash write; wear count | S | before storage is final |
| Pairing | M | only if the design bonds |
| Battery curve and sag; charger watchdog; voltage while charging | S | with the battery percentage |
| Cycle-exact timing, flash cache | M | if the meter misses the ring by more than the CPU share explains |
| ROM lower stack and radio | L | not planned: the boundary at `hci_if` is good enough |

**First check on a real ring** (read-only): battery voltage over 48 h and `platform_pm_get_statistics`, both also printed by the meter. If they disagree by more than a factor of 1.5, fix the meter before the budget.
