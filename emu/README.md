# Ring firmware lab

Tools for the Colmi RY02 ring's firmware (Realtek RTL8762E, image `RY02_3.00.33_250117`). Plan: `docs/PLAN11.md`.

| File | What it does |
|---|---|
| `ringemu.py` | Runs the stock app image, with parts of the chip's ROM when `firmware/rom_rtl8762.bin` is there (see below); the rest of the ROM is Python stand-ins; sensors, the phone and interrupts are faked. |
| `patch_fw.py` | Builds `firmware/RY02_3.00.33_fullaccel.bin`: stock plus, in this order, FW1 (every accelerometer sample, `A1 05`), FW4 (motion-only stream with no gaps, `A1 07` / `A1 08`) and FW6 (double tap sent as `A1 09 <count>`). `python patch_fw.py 10` builds `firmware/RY02_3.00.33_ca0010.bin` instead: the same plus the pulse as measured (MR7). |
| `viewer.html` | Replays a recorded run (`--trace trace.js`): spinning ring, chip-to-sensor diagram, event log. |
| `test_ringemu.py` | End-to-end tests: heart rate, the patch, installing the patch over the emulated Bluetooth update, the exception layer and the real kernel. |
| `test_replay.py` | Replay tests: round trips through our build's streams (no recording needed) and the recordings in `../recordings`, when there. |
| `day.py` | A scripted 24 h day on the power meter, for stock or our `first.bin`: `python day.py --image stock`, `--variant workout`; results in `docs/newfw/POWER.md`. |
| `test_power.py` | The meter's arithmetic, stock against `NF3`, and the battery budget of our firmware (2 h of the day; `RINGEMU_LONG=1`: whole days). |
| `sweep.py` | Seeded sweep of the light-stream restart scenario under the real kernel (`python sweep.py --runs 300`, `--only SEED`; `--stack real` runs the ring's own Bluetooth upper stack; `--batch-hold LO HI` holds every PPG batch so the measurement stop can land inside it, FW17; `--image` runs an older build). |
| `rombootprobe.py` | Runs the ROM's own reset handler through the Bluetooth lower stack's init to `os_sched_start`; `--hci` then sends the upper stack's HCI init through the ROM's real `hci_if` and lower stack, `--spin` runs its hardware polls with the hardware held busy. |
| `ringprobe.py` | Talks to the real ring from a PC (`bleak`): timed command plans, and on ca0003 or later `peek` / `dump` memory (`A1 10`) and `crash` (`A1 11`, boot counter and crash record); on ca0004 `aon` (`A1 12`) and the watchdog latch in `crash`; on ca0005 also the watchdog experiment's counters (FW16f, never flashed); on ca0006 `fault-select` (`A1 13`) and a HardFault's chosen word in `crash` (FW16g); on the R09 probe build `regs`, `i2c`, `word`, `clock`, `light` (`docs/newfw/PROBE.md`). Any ring (T2a): `scan` (no connect), `info` (name, 2a26/2a27 revisions, every service), `plan` steps `t:v2:hex` (raw bytes to V2 `de5bf72a`) and `plan --out file`. `python ringprobe.py -h`. |
| `patch_r09_probe.py` | Builds the R09 probe `RT09_3.10.22_ca0000`: stock plus read-only `A1` commands for registers, chips and raw light (`docs/newfw/PROBE.md`). Tests: `test_r09_probe.py`. |
| `firmware/` | The stock image and the built patch. |
| `sdk-ref/` | Reference files from Realtek's RTL8762E SDK (ROM symbol table, register header) and the public web flasher. The emulator needs `8762e/rom_symbol_gcc.axf` and `8762e/rtl876x.h`. |

```bash
pip install -r requirements.txt
python ringemu.py --ms 34000 --quiet-mem --cmd 3000:6901
python ringemu.py --quiet-mem --ms 6000 --image firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --cmd 3000:03 --cmd 4000:v2:bc2501003e8102   # the R09's image
python ringemu.py --quiet-mem --ms 50000 --image firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --skin 36.5 --cmd 3000:3a030201 --cmd 3500:01261220132930 --cmd 48000:v2:bc2501003e8102   # R09: the 13:30 temperature slot
python ringemu.py --quiet-mem --ms 16000 --image firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --ota 3000:firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --cmd 14000:03   # R09: the phone installs the stock image
python ringemu.py --quiet-mem --ms 8000 --image firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --charging --cmd 3000:03 --cmd 4000:6901   # R09 on the charger: 03 00 01, 69 01 01
python ringemu.py --quiet-mem --ms 6000 --image firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --battery 3900 --cmd 3000:03   # R09: a 3.9 V cell reads 82 %
python ringemu.py --quiet-mem --ms 12000 --image firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --cmd 3000:16020105 --cmd 3500:01261220132930 --cmd 5000:08 --save-flash my_flash.bin   # R09: set, restart in order (that saves), write the flash
python ringemu.py --quiet-mem --ms 6000 --image firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --flash my_flash.bin --cmd 3000:1601   # R09: start from that flash: 16 01 01 05
python cmdmap.py r09                           # the R09's command and flash map (docs/FIRMWARE-R09.md section 7); no argument: the RY02's
python ringemu.py --quiet-mem --ms 34000 --cmd 3000:6901 --light ../recordings/circa-light-<date>-<time>.csv   # a recorded finger instead of the fake pulse
python ringemu.py --quiet-mem --ms 60000 --image firmware/RY02_3.00.33_fullaccel.bin --cmd 3000:a107 --motion ../recordings/circa-motion-walk-<date>-<time>.csv
python patch_fw.py
python -m pytest -q -p no:faulthandler test_ringemu.py
python sweep.py --stack real --runs 20         # restart scenario through the ring's own upper stack
python sweep.py --stack real --hold 500 4000   # plus one interrupts-masked hold by the lower stack per run
python rombootprobe.py --hci --spin
python ringprobe.py crash                      # ring near the PC, phone Bluetooth off; RING_ADDR or --addr picks the ring
```

The Colmi R09's stock image (`RT09_3.10.22_260420`, same chip; research in `R09.md`) runs with `--image` alone: the load
address is the app's slot in the image table (`0x826000`; RY02 `0x824000`) and the fake battery reading follows the wrapper's
hardware string (`03` answers 41 %). `--cmd MS:v2:HEX` writes raw bytes to the second service (`de5bf72a`, "big data");
the answers are logged as `BLE V2 notify` and kept in `Emu.notified_v2`. `cmdmap.py r09` maps its commands and flash;
`sweep.py` and `rombootprobe.py` are still RY02 only. Both kernels answer the phone and measure a real-time heart rate
on it (under the real kernel the first write after connecting got no answer: the stand-in stack ran the write callback
before the app task had handled CONNECTED; for the R09 image `Emu.ble_write` now delivers writes 20 ms after the link.
The RY02 image still has it: its real-kernel tests are timed to the millisecond on the old order).

**The update path** (`--ota`, `Emu.ota_start`) works on both images. The R09 image stages at `0x84E000` (a constant in
its handler, seen in its flash writes; RY02 `0x84D000`) and takes a file of up to `0x24050` bytes (its own length
check), so the staged image ends at most at `0x872000`, where its history area starts. Guess: the R09's ROM gives
`0x84E000` as the temp bank (the image has the integrity check run at the ROM's address, so Colmi's update needs it;
only an R09 flash dump can confirm). `FLASH_BANKS` is the same guess for both: the R09 image asks only for bank 7. The
fake phone stops at the first packet the ring refuses.

### What an update has to pass

R09 image: read in its handler (`0x82E19A`..`0x82E3FE`) and seen in the emulator. ROM: read in the dump (the RY02
ring's; same mask ROM by UUID). The ROM starts the patch after its copy step, so the patch can
hook the check at type 5 (RAM pointers `0x201818`, `0x201820`, `0x201824`) but not the copy.

| Step | Checked | By | If it fails |
|---|---|---|---|
| Start packet (type 2) | 9 bytes; kind 1 or 4; file length `0x2800`..`0x24050` | image | `bc 02` error 2 (length 1); nothing erased |
| First data packet | wrapper magic `e5 c3 bd 81`; 9 bytes of the hardware string = `RT09_V3.1`, **only for kind 1** (kind 4: a `RY02_V3.0` wrapper went through) | image | `bc 03` error 2; nothing erased |
| Every data packet | number = last + 1; at most `0x600` bytes | image | `bc 03` error 2 / 1 |
| End (type 4) | bytes written = file length - `0x50` | image | `bc 04` error 1 |
| Type 5 | ROM `check_image_chksum` (`0x8A5C`) on the staged image: SHA-256 of header `0xC`..`0x174`, `0x194`..`0x2F0` and `0x3F0`..payload end against the digest at header `0x174` (CRC16 instead when header `crc16` is not 0) | ROM, **run from the dump** (a Python copy without it) | staged, never marked ready |
| | pass: the image clears "not ready" (`0x0981` -> `0x0901`). No answer; reset after 1 s either way | image | |
| Reset, temp bank | "not ready" clear, "not obsolete" (`0x100`) set, `ic_type 0x0C`, the ROM's UUID at header `0xC`, `image_id` in the image table at `0x802000`, size within that table's entry; integrity check **only if `ctrl_flag` bit 9 is set** (Colmi images: clear) | ROM `0x4BD4`, **run from the dump** (a Python copy without it); the two flags, the size and the copy are Python (`rom_boot_copy`; app image `0x2793` only, another valid id stops the run) | not copied; old firmware stays |
| Reset, start | header of the app in place: `ic_type`, "not ready" clear, `image_id`, UUID, size; integrity check only with bit 9; first the image table itself, the same way | the same code (`Emu.boot`) | app not started: `ringemu.NotStarted` |

Never checked by the ring: the wrapper's version text, its two lengths and its sum32, and the file CRC16 and sum the
phone sends in the start packet (junk in each installed). `ctrl_flag` is outside the hash. So a changed image with
`0x0981` is staged, fails the check and is dropped at the reset; with `0x0901` it is copied and started with no
integrity check at all (the RY02 ring did exactly this with our builds up to `ca0008`; from `ca0009` the digest is
recomputed and the flag stays `0x0981`, as in the R09 builds). The app is
entered at its header's `exe_base`, and the heap follows the RAM layout its start code sets.

Its optical chip (Vcare VC30Fx at I2C `0x33`, `R09-optical.md`) is modelled register by register (below, "The parts around the CPU"). What it
sees: `--bpm N` the pulse (`ringemu.PULSE_BPM`), `--skin C` the temperature at its NTC (`Emu.skin_c`, default 33.0),
`--off-finger` no finger at its proximity channel (`Emu.on_finger`). The image's own minute tick (the RTC comparator
interrupt) starts the half-hour temperature measurement once the clock is set and `3A 03 02 01` was sent; the byte it
stores is not the NTC reading (33.0 C is stored as 36.6 C; table in `test_r09_temperature_adjustment`). The factory
calibration record (FTL offset 0) and the proximity values are made up: no R09 flash dump exists.

Every stock data path runs on it, with nothing written into the firmware's memory from Python: `test_r09_day_*` is one
worn night (22:30 walk, 23:00 to bed, 07:00 walk, then the charger) read back as the app reads it: heart-rate log `15`,
HRV `39`, stress `37`, SpO2 `BC 2A`, steps `43`, sleep `BC 27`, temperature `BC 25`, battery `03`. What that needed:
- `--walk HZ` (`Emu.walk_hz`): the motion is a walk (gravity along Y, 0.4 g bounce a step). The default spin counts no steps.
- `Emu.still = True` lays the ring down; `Emu.turn(deg)` is 3 s of motion and a new resting angle. The image's sleep
  library takes a ring with no motion for 85 minutes (150 once asleep) for taken off and then logs nothing, and sleep
  starts only with a pulse of 60 or less (`R09-optical.md` section 6).
- `--charging` (`Emu.charging`, with `raise_pin(13)` when it changes after boot) and `--charged` (`Emu.charged`): the
  charger, an MP2662 at I2C `0x07` with the datasheet's register map (reset values, read-only status `08`, register
  reset through `02` bit 7). Status reads power good + charging, or + charge done, which the image needs for 100 %.
- `--battery MV` (`Emu.battery_mv`, default 3771 = 41 %): the cell voltage at the battery ADC channel, 3000..4200.
  The percentage is the image's: table `0x844E98` (3150 mV 0 % .. 4080 mV 100 %). On the charger from boot it keeps
  the stored percentage (`0x8289FC`; 0 on blank storage) and counts up about 1.5 % a minute (`0x828A1A`).
  Charging is off after a register reset (`01` bit 3); stock turns it on when power appears.
- Only `0x07`, `0x19` and `0x33` answer on the R09 image's I2C bus; any other address is not acknowledged.
- The accelerometer is an ST LIS2DW12 by its registers (`ringemu.Lis2dw12`; the image takes its `0x44` driver path): samples
  at the rate the firmware set, the 32-deep queue, wake-up and sleep, INT1 on GPIO 22 by itself. So a moving ring (the
  default spin) wakes the image without `raise_pin(22)`, and motion is mixed into the pulse: set `Emu.still` for a pulse at
  rest. Tap, 6D, free-fall, self-test, single conversion and the odd FIFO modes raise `NotModelled`. The RY02 image keeps the
  older LIS3DH-style fake: no dump proves which part that ring has.
- The RTC counter moves by one count on every read (R09 image), or the image's clock jumps 36 hours in the minute tick.

### R09: where the emulator is not the ring

**Starting from a flash dump.** `python ringprobe.py dump 0x800000 0x80000 firmware/flash_r09.bin` (on a ring with
our image; resumable; the file stays out of git) reads the whole flash. When that file is there, every `Emu` on an R09
image starts from it (`--flash FILE` / `Emu(flash=...)` names another file; it must be exactly 512 KB): everything
outside the app slot is the ring's, the app slot is the image under test, the layout comes from the dump's config
block (`0x801400`) over the ROM's defaults. With the ROM dump the ROM's own FTL code runs on the dump's FTL area, so
the image loads the ring's settings, battery block and factory calibration. **Without the ROM (`RINGEMU_NO_ROM`) the
dump's FTL area is ignored**: settings start empty, the factory record is the made-up one, and the image then
re-initialises its history areas. `--save-flash FILE` / `Emu.save_flash(path)` writes such a file from any R09 run
(the settings through the ROM's `ftl_save`; none without the ROM). The image writes its settings to flash only at an
orderly restart or power-off (`08`, `08 01`, an update: `0x827582`; seen only with the clock set, without it just
the battery block), so save after one. `RINGEMU_STACK=real` with an
R09 dump takes the upper stack from the dump (found by its image id `0x279A`); the ring's own runs (seven services,
the version texts, a whole update; R09-20). `Emu.mtu` (default 23) is the
phone's ATT MTU: set 247 to read a dump with several stored days over `BC 25`, as the phone that made it did. What
the ring's dump showed against the guesses: `R09.md`, "The ring's flash"; the tests on it are the `on_the_ring` ones
in `test_r09_full.py` (they need `firmware/dump_r09_20261221/` too). Under the real kernel a file written by `--save-flash` restarts once at boot: the image
adds a Bluetooth address item (config offset `0x33`, "Ready to update MAC!") that the made-up config block lacks; a
ring's own block has it. `test_ringemu.py` ignores `firmware/flash_r09.bin` (its tests need blank storage).

Closed by `R09-hardware.md` (datasheet or board facts, no longer guesses): the charger's registers (MP2662), the parts
on the I2C bus (no `0x1F`, no `0x20`, no touch part), the cell (one Li-ion cell, 3.0..4.2 V).

Everything below is made up or assumed. "With the dump" means: closed when `firmware/flash_r09.bin` is there. "Read" is the `A1 10 <address> <length>` memory read of our own image (12 bytes
a read, `ringprobe.py dump`), on the first ring that runs one: this table is the dump plan. Nothing here is sent now.

| What | In the emulator | Read that settles it |
|---|---|---|
| Factory calibration record | made up: byte 0 = 4, proximity span 4..24, the other spans 50 / 50 / 20 (`Emu.__init__`). With the dump (and the ROM): the ring's own record | the whole-flash read; or RAM `0x208998`, 228 bytes (the loaded record; spans at `0x2089DA`..`0x2089EC`) |
| Proximity on and off the finger, wear thresholds | `VC30_PROX`: 24 on, 4 off, chosen to fit that span; the rule (below lo + 0.3 × span not worn, above lo + 0.4 × span worn) is the image's | the record above; then the driver block RAM `0x20854C`, 64 bytes (verdict at `0x208556`; the block's length is a guess) during `69 01`, on and off the finger |
| Settings and clock blocks | empty storage: the image's defaults (`16 01` → `16 01 02 1e 05`; the ring answered `16 01 01 05 05`). With the dump (and the ROM): the ring's own | the whole-flash read; or RAM `0x208A7C`, 352 bytes; RAM `0x208BDC`, 100 bytes |
| Battery | `Emu.battery_mv` is an input (default 3771 mV = the ring's 41 %); the image's conversion runs without ADC calibration (its flag `0x209CD4` is 0 here. The ring has one, flag 1: from the dump the image takes the calibrated path, the emulator's ADC value does not fit it, and `03` answers the percentage stored in flash whatever `Emu.battery_mv` says), no discharge curve, and the voltage does not rise on the charger. The charger chip's status is `Emu.charging` / `Emu.charged`; its I2C watchdog is not timed | RAM `0x209CD4`, 48 bytes (calibration flag first, voltage at `0x209CDE`, charging bit at `0x209CDC`, charger block `0x209CEC`), on and off the charger. The ADC and the charger chip's registers: cannot be read |
| Flash outside the app | blank, but a made-up config block at `0x801400` (Bluetooth address, and the layout guess below); FTL blocks live in a Python dict, not in flash. With the dump: the ring's | whole flash `0x800000`..`0x880000` (512 KB, about 44,000 reads) |
| Image table, bank sizes, the update's temp area, the FTL area | settled: the ring's config block names the values guessed by analogy with the RY02's (`LAYOUT_RT09`: FTL `0x84A000`..`0x84E000`, temp area `0x84E000` from the image, end `0x872000`); bank questions get the RY02's `FLASH_BANKS`. With the dump: the dump's config block over the ROM's defaults; the update's boot copy is Python, its checks are the ROM's | flash `0x801000`, `0x1000` bytes (the config block) and `0x802000`, `0x400` bytes first; they name the rest |
| ROM patch and upper stack versions | the RY02's dump (`firmware/flash_ring.bin`), used only with `RINGEMU_STACK=real`: not to be trusted for the R09 (its ROM patch is byte-equal, its upper stack is not). With the dump: the R09's own upper stack (runs); the ROM patch runs under the real kernel (below) | flash `0x802000`..`0x826000` (144 KB), part of the whole-flash read; the patch's RAM part `0x203800` as for the RY02 |
| ROM | the RY02's dump (`rom_rtl8762.bin`); settled: the R09's ROM read back equal over all `0x43F4C` bytes | ROM `0x0`, `0x43F4C` bytes; a hash of a few 4 KB pieces is enough to start |
| History areas as a ring writes them | written by the image in the emulator; the stored sleep record at `0x876800` was never seen written. With the dump (and the ROM): the ring's own | flash `0x872000`..`0x880000` (56 KB) after a worn night, with the same reads over Bluetooth (`15`, `43`, `BC 27`); part of the whole-flash read |
| Accelerometer part | an ST LIS2DW12 (`docs/newfw/NF2-hardware-drivers.md` section 3), from its datasheet; the order of its filters, their start and the wake-up while asleep are read out of the application note, not measured | the id byte RAM `0x20BD8C`, 1 byte: `44`; a queue's first batch after a wake-up |
| Log UART (`P0_3`) | not captured: the image's log calls are shown at the ROM's `log_buffer` / `log_direct` instead | nothing to read |
| Sleep library state | defaults: pulse baseline 58 at `0x20CDE2` | RAM `0x20CDB0`, 96 bytes, after a night |
| Pulse light signal | a clean synthetic wave, no noise, no red / infrared difference: heart rate follows `--bpm`; HRV, stress and SpO2 entries appear but their values mean nothing | cannot be read: needs a raw recording from the ring (`A1 04`) |
| Motion | spin, walk and turn are invented shapes without noise; the image mixes motion into the pulse (a fed 55 logs as 77..83 while walking) | cannot be read: needs an accelerometer recording from an R09 |
| Skin temperature | the NTC value is an input (`--skin`); the image's own adjustment is real | nothing to read |
| Random numbers | `rom_platform_random` is the constant `0x1234 % n`, so the image's fallback values (36.0 C, pulse 40..49, SpO2 95..98) never vary | cannot be read |
| Timing | `model` kernel: no time passes while code runs, RTC one count a read; `real` kernel: one cycle an instruction; flash erase 45 ms; writes arrive 20 ms after the link | cannot be read |

### Replay

A Ring lab recording can stand in for a fake sensor signal (`test_replay.py`). Without one nothing changes.

| Option | Python | File | What the chip model does with it |
|---|---|---|---|
| `--light CSV` | `Emu.light = ringemu.load_light(path)` | `n,arrival_ms,value` (RY02 only) | Each value is one 3-byte entry of the optical chip's queue (I2C `0x44` register `0x41`), as the firmware's light copy sent it (FW7a): bits 0..20 the reading, bits 21..22 the channel, 0 and 1 in turn (channel 1 is the pulse channel; the firmware reads it as signed). The queue hands them out in file order, 50 entries a second (25 pairs; the recordings' own rate, and the firmware counts 40 ms a pair), and an entry leaves the queue when it is read, as on the ring: one live measurement (`69 01`, 30.5 s) reads about 1,530 entries; the ring sent 1,514. |
| `--motion CSV` | `Emu.recording = ringemu.load_motion(path)` | `# label=` line, then `n,arrival_ms,x_mg,y_mg,z_mg` with or without `seq` | Each row is one accelerometer sample in mg (8 mg steps, as the chip model has them), read at the chip's 25 a second (`ACCEL_HZ`). Samples the `seq` column shows as lost are filled with the sample before the gap, so time is kept. Same model code for the R09 image, so its motion replays too (no R09 recording exists yet; its light does not replay). |

`arrival_ms` is not used: it is when the phone got the packet. A recording that ends starts again from its first row.

Limits:
- **Light.** Only the queue is replayed. The level registers the firmware also reads (`0x02`..`0x0D`, `0xBC`..`0xCA`: its start-up
  adjustment in the first 0.5 s and one read on every drain) are not in a recording and stay the fake level. The values are fed
  whatever the emulated firmware sets (LED current, gain: it writes them in that first 0.5 s and not again here; whether
  the ring's firmware changed them while it recorded cannot be told, and several recordings hold level jumps). Both
  channels are in the file, which light each is (channel 0 reads far lower: ambient?) is not known. The file has no sample
  counter: entries the light copy dropped (a full send ring) or that never arrived do not show unless an odd number is
  gone (two entries of one channel in a row). A recording of several measurements holds each one's start (an extra
  entry, eight pairs near zero) and nothing of the pauses between. The first drain after a start gets a full queue (32 entries,
  not the ring's 16). A recording shorter than the run loops, with a step where it joins.
- **Motion.** R09: a recording runs in real time from when it was set, read or not, and makes the motion interrupt itself.
  RY02: the sample index moves on with each sample the firmware reads, so a firmware that stops sampling (stock
  tap-wait) pauses the recording; with our motion stream (`A1 07`) it runs in real time. The motion interrupt is not
  made from the recording (raise it: `--pin MS:22`). Lost samples are a held value, not what the finger did.
- **The fake pulse is not in this format** (no channel bits, 7 entries a drain, a calibrated step). Its own light copy
  replays byte for byte, but the firmware reads a pulse of 68 where it read 74 from the fake itself.

What is real and what is not: the firmware code is real and unmodified unless you pass `--image`. Two kernels, chosen
with `RINGEMU_KERNEL` (or `Emu(kernel=...)`):

**`model`** (default; the only one without the ROM): tasks, queues, semaphores, timers and delays are Python stand-ins,
round robin, no priorities, no preemption, no time passing while code runs. Unchanged from FW16d part 1, so a
regression can be bisected against it.

**`real`** (needs `firmware/rom_rtl8762.bin`): the ROM's FreeRTOS and osif layer run (`0xE884..0x115D2`,
`0x12C30..0x14000`, plus the port's ISR mask pair): `xTaskCreate`, queues, semaphores, mutexes, the timer task and its
fixed pool, `vTaskDelay`, the scheduler, PendSV switching, the SysTick tick, the idle task and its power-manager hook.
The app's tasks (`app`, `qc_app`, `hub`) run under it at their real priorities. Underneath is a Cortex-M0+ exception
layer in `ringemu.py` (unicorn has none): exception entry and return with stacking and 8-byte alignment, EXC_RETURN,
MSP/PSP, PRIMASK, SVCall, PendSV, SysTick (from the 32 kHz reference, as the ROM programs it: 100 Hz), an NVIC with
enable / pending / 2-bit priorities, ICSR, AIRCR reset and VTOR. Exceptions are taken at translation-block boundaries
(`cps`, `msr` and `isb` end a block, so a pend or unmask takes effect right after them). Time comes from executed
instructions at 40 MHz (one cycle per 16-bit instruction: a shortcut, the M0+ needs a little more); the idle task gets
one whole pass of its loop, then time skips to the next event; ticks that wake no task are counted, not run (an idle
hour takes about 3 s). The watchdog runs from its register in both kernels (below). Also real or modelled at register level in this mode: the ROM's
`.data`/`.bss`/vector table and its `os_init`/`os_timer_init`, the Timer4/5 shared interrupt line and its ROM
dispatcher, and flash erase/program holding interrupts off (`FLASH_ERASE_MS` 45 by default; ticks that
fall due in between pend once). Bluetooth (stack `model`): the stack is replaced by a stand-in task (`bt_model`,
priority 6, as the ROM's `low_stack_task`) fed from a real queue by a pseudo interrupt; the phone's writes, notification enables and "sent" callbacks run
in it, and the stack's messages go into the app's real queues. Of the ROM boot only the image checks and the patch are run (the app's
`SystemInit`, `app_pre_main`, `app_main` start on the ROM's stack as the ROM would hand over).

**Bluetooth stack**, chosen with `RINGEMU_STACK` (or `Emu(stack=...)`):

- `model` (default): `SystemCall_Stack` is a Python stand-in; the phone's writes, notification enables and "sent"
  callbacks run in a stand-in task (`bt_model`).
- `real` (needs the real kernel and `firmware/flash_ring.bin`): the ring's upper stack image (`0x80E000`, v1.0.67) is
  copied from the dump with the OTA image table (`0x802000`; nothing else: no logs, no FTL) and runs as on the ring:
  the ROM calls its entry through `upperstack_entry` before `app_main`; `UpperStackTask` (priority 5, 3 KB, from the
  ROM config), its pools, queues, semaphore, its 10 notification credits and its 8 ACL credits are real, and the app
  reaches it through the real `SystemCall_Stack`. **The boundary is the ROM's `hci_if` API** (open `0x177A4`, write
  `0x17804`, rx release `0x178CC`/`0x178FA`, close `0x177CC`): below it, `low_stack_task` (ROM, priority 6), the link
  layer and the radio are a Python controller. It answers HCI commands (Command Complete / Status and the completion
  events the stack waits for), keeps the stack's ACL packets until a connection event
  sends them (then their buffer and credit go back: event 3, as the stack expects), takes `link_rate` packets a second,
  and moves nothing during `link_stalls` (link parameters, latency and timeout: "The parts around the CPU"). Its callbacks into the stack run in the
  stand-in task at priority 6, `low_stack_task`'s real priority. The phone is a GATT client over ATT: it connects,
  discovers the services (Read By Group Type), turns notifications on (service start + 5) and writes commands
  (start + 2). Its HCI command answers are the ROM lower stack's own (`ROM_HCI`, recorded and checked with
  `rombootprobe.py`; LE buffers 251 bytes x 10). Assumptions: the lower stack holds a packet's buffer until it is sent;
  retransmissions are not modelled.

In both, the heap the closed code holds on a ring is taken before the app starts (`LOWER_HEAP`, with the stand-in stack
also `UPPER_HEAP`), so free heap is near the ring's: 264 data-heap bytes on the R09 (the ring's RAM dump: 264), 616 on
the RY02 (its ring: 528). The `model` kernel does not do this.

Still modelled in both: flash and FTL contents (Python, no timing in `model`), AON registers, logging, sensors.

**Deep sleep (DLPS)**, real kernel only. The ROM's own power manager runs, with the patch's hooks and the firmware's own
callbacks: the idle hook, the check callbacks, store, enter, the reset vector's way back, exit, the tick count moved on.
Python has the two ends: `Emu.dlps_enter` / `dlps_exit` are the hardware at the last `wfi`, and `rom_bt_pm_check` answers for
the Bluetooth unit (it lets the chip sleep until the next advertising or connection event). The `model` kernel never sleeps and
looks at no pad: test sleep with `kernel="real"`.
- Lost: the CPU, NVIC and SysTick, and `DLPS_LOST` (clock gates and pin functions, GPIO, timers, watchdog, I2C, SPI, UART, ADC, the
  flash controller): what the SDK's `io_dlps.c` and the ROM's exit put back. Kept: RAM, pads, AON registers, both RTCs.
- Wakes: the power manager's RTC comparators (RTOS timers and the radio), the app's RTC comparators with their wake bit, an enabled
  pad, a radio event. `Emu.wakes` counts them by kind; the AON watchdog runs on or stops as its bits say.
- `Emu.time_account()`: microseconds active, idle and in deep sleep (they sum to the time since `boot`), and the time each block's
  clock was on. The currents: "The power meter" below.
- After two equal wake-ups for the radio alone the next are counted, not run (two run again every 10 minutes). A test that looks inside them
  sets `Emu.naps = False`.
- A still, unconnected stock R09 wakes 60 times a minute, all for advertising (1,005 ms), about 3 ms each: 99.7 % asleep.

**Clock gates and pads** (`GATES`, `Pad_Config`). A register of I2C, SPI, UART, GPIO, TIM, ADC or WDG whose clock is off raises `NotModelled` with
the block's name, in both kernels (the RTC has no gate in the SDK). Real kernel: a GPIO line needs a powered pad in pinmux mode with the GPIO function, else a pulse
on it is lost and reading a pin set to interrupt raises. A wake-up pad that floats, uses the debounce or sits in pinmux mode raises
when the chip goes to sleep.

**RTC**: prescaler, counter, comparators 0..3, tick and overflow, interrupts and wake-up, at `LOW_HZ` = 32,000. That is what stock
uses everywhere on the ring: its clock divides by 32,768 only if the OTP flag `0x2001EC` is 0, and the ring's RAM dump has 1.

**Only a ring can confirm**: the oscillator's true rate; which blocks lose their registers (taken from what is restored, not measured);
that the accelerometer's level gives an edge when its pad is connected again; that stock's minute interrupt, which has no wake
bit, waits for the next wake-up; what a wake-up costs (the 32 kHz settling and flash wake-up take no time here).

### The power meter (NW11)

Only the R09 under the real kernel: elsewhere code takes no time or never sleeps, and the meter raises. The emulator counts times and events as they
happen (`Emu.use`); currents are applied when you ask, so one run can be read with other coefficients (`ringemu.charge`).

- `Emu.power_mark()` starts an interval. `Emu.power()` gives `hours`, `uAh` per consumer, `uA` on average and `days` of 12.6 mAh, each as (value, low, high).
- Low and high put **every** coefficient at that end of its band at once. `day.likely` takes them as independent (root of the sum of squares); `day.swings`
  lists what each one alone moves.
- On the charger the same load is counted, though the cell does not carry it; `day.py` leaves those parts out of the average.

The coefficients are one table, `ringemu.POWER`, with the full source of each. DS = datasheet.

| Coefficient | Value (low to high) | Rests on |
|---|---|---|
| Deep sleep, RAM kept | 3.9 µA (3 to 6) | DS RTL8762E |
| CPU running | 3 mA (1.5 to 6) | **assumed**, not published |
| CPU waiting (`wfi`) | 0.5 mA (0.25 to 1.5) | **assumed** |
| A wake-up, beside its running time | 0.8 µC (0 to 3.9) | derived: what the DS average for 1 s advertising (16.5 µA) leaves after the time the ROM is awake here |
| Radio sends / receives | 5.9 (4.1 to 6.8) / 5.3 (4.8 to 6) mA | DS |
| Radio between two packets; listening after an advertising packet; clock error | 5 mA; 200 µs; 550 ppm | **assumed**, NF3 3 |
| Accelerometer, per mode and rate | 2.5 µA at 12.5 Hz (ours at 25 Hz: 1.5 to 8.5 by mode); × 0.8 to × 2 | DS LIS2DW12 (AN5038) |
| Optical chip off / on, without LEDs | 0.4 (0.2 to 2) / 15 (5 to 25) µA | DS / **assumed** |
| LED current | (code + 1) × 1.25 mA | guess, NF2 2.2 |
| Light per sample, green / red and infrared | 27.7 / 117 µs (× 0.5 to × 2) | derived: stock's settings then take the DS's typical 80 and 500 µA |
| Charger chip: over-temperature function off / on / watchdog too | 6.5 / 14.5 / 22.5 µA | DS MP2662 |
| Regulator | 3 µA (0.5 to 10) | **assumed**, part unknown |
| Self-discharge | 0.6 µA (0.3 to 1.9) | **assumed** |
| I2C pull-ups while the bus works | 0.7 mA (0.3 to 1.5) | **assumed**, one 4.7 kOhm line low |
| ADC reading | 0.1 µC (0.02 to 1) | **assumed** |
| Flash program and erase | 8 mA (3 to 20); 40 µs a word | **assumed** |

Packet lengths and gaps are the Bluetooth standard's at 1 Mbit/s (an empty packet 80 µs, 150 µs between packets), not coefficients.

Not in it: retransmissions, current that depends on voltage or cold, the regulator's efficiency.

### The parts around the CPU (NW10)

**I2C** (`Emu.i2c`): the controller as a Synopsys DW_apb_i2c master (names and queue depths 24 / 16: the SDK's `rtl876x_i2c.h`). Real kernel: 9 clocks
a byte, start, repeated start and stop at the speed the registers set; queue levels, status, raw interrupt and abort bits change when the bus gets
there. The `model` kernel's transfers take no time; faults work in both. Waits for the bus are skipped, not run; `Emu.i2c_polls` is the longest,
in polls the chip would have needed: compare it with the firmware's limit.
- Controller turned off, chip reset or deep sleep in the middle: queue and the byte on the wire are lost, noted in `Emu.i2c_cuts` (empty = none).
- Faults: `Emu.absent.add(0x33)`; `Emu.i2c_nack(address, times, reg, byte)`; `Emu.i2c_stretch[address] = us`; `Emu.sda_low = 9` (SDA held until so many
  SCL pulses by hand on the pad, which stock's recovery gives). A read cut by a reset can leave SDA low by itself.
- `NotModelled`: bytes for a controller that is off, another address or setting while it works, its interrupts and DMA, a pad that is not set up for it.

**Optical chip** (`vc30_*`): sample period, samples a frame, frames an interrupt, slots, extras, LED code, gain, window and status as NF2 2.2
decodes them. A stop clears the setting. Other registers and values raise. Light = steady level x LED current x gain, with: `PULSE_BPM`, `rmssd_ms` (beat times
in `Emu.beats`), `breath` and `breath_rpm`, `perfusion`, `artefact` (share per g of the fake motion), `ambient`, `spo2`, `on_finger`; clipped at 0 and 65535. The
defaults are a clean pulse; variability, breath and artefact are 0 until set.

**Link** (`stack="real"`): `phone_link` (interval, latency, timeout; default 48.75 ms, 0, 20 s; `LINK_RT09`: the one in the ring's dump). The ring is at every
(latency + 1)th event, and at the next one while it has something to send. Its wish for other parameters, L2CAP or HCI, is in `param_wishes`; `phone_params`
answers: None yes, False no, or the phone's own three; `link_change()` is the phone's own change. `phone_len = 27`: no data length extension, long packets in
pieces. `lose` / `lost`, `leave_after` (gone in the middle of a write), `link_up(discover=False)` (says nothing). A phone connects only while the ring advertises.
With the stand-in stack a connected R09 only wakes at `LINK_RT09`'s idle rate.
- Wake-ups: the dump's 8.1 a second fit its own link (45 ms, latency 4) while it was read: 4.4 a second idle, 7.4 with a request always waiting, which gives
  3.7 requests a second as measured then. The 20 a second seen before came from latency 0.

| Assumed | Why | What settles it |
|---|---|---|
| The byte on the wire is lost when the controller is turned off | the SDK does not say; from memory the block finishes it but forbids an early restart. The worse case | a build that turns it off early and reads the register back |
| With SDA low the block waits without an error | nothing in the SDK | hold SDA, read `IC_STATUS` and the abort source |
| Light in proportion to LED code + 1 and gain; steady level 26000; pulse 3 % | made up; only stock's window is known | raw stream at two LED codes on a finger |
| Status bit 0 comes with the frame's interrupt; level bytes 4, 5 = top 8 bits of the last sample | stock compares them with the window (`0x8374C6`) | result block from the ring next to its samples |
| A stop clears `40`..`57` | stock rewrites all of them after one (`0x83740C`), and otherwise its heart rate fails after each SpO2 | read `40` after `7B = 00` |
| Up to 6 packets an event each way, the parameter change 6 events later | usual for phones; 6 is the standard's least | a sniffer |

Not modelled: status bits for ambient light, overload and extra data; the oscillator's trim; what the extra channels carry; retransmissions, encryption, pairing.

**The ROM patch image** (`0x803000`, v1.0.191, the same on both rings) runs under the real kernel when
`firmware/dump_r09_20261221/` is there (`Emu.rom_patch`); without it the ROM runs unpatched. Its RAM part (13,584 bytes at
`0x203800`) is encrypted in flash (the ROM's AES engine, `0x5082`; the key's efuse page reads as erased on a running
ring), so it is taken from the RAM dump: its variables start as they were on the running ring. Its entry sets the ring's
104 hook pointers. The `model` kernel does not run it.

**What has no model stops the run** (`ringemu.NotModelled`, with the address or symbol and the caller): a ROM function
without a stand-in, a register block without a model, RAM past the chip's end. What the stock images use all the same is
listed with its reason in `RETURNS_0` and `IO_MEMORY` in `ringemu.py`; add an entry there only when 0 or plain memory is
right for it.

The real ROM boot (`rombootprobe.py`): the reset handler runs through RAM init, `os_init`, the log UART (its text is
captured: "Bee3 ROM version: Jun  4 2021 16:47:30"), the vector table, the timer pool, 32 kHz calibration, the Bluetooth
MAC / radio bring-up and the lower stack's whole init (`low_stack_task`, its 8 queues, pools, buffers) up to
`os_sched_start`, with nine register models, each read off the loop that polls it (listed in the file). Past that it has
no exception layer: `--hci` calls `low_stack_task`'s dispatcher by hand, so the ROM's HCI layer answers real commands,
but nothing over the air happens (no BTMAC interrupt, no bzdma rings: the boundary, docs/FIRMWARE.md "Lower stack").
Flash images are not loaded there: the ROM patch and the app do not run.

The ROM: `firmware/rom_rtl8762.bin` (`0x0..0x43F4C`, dumped from the ring) is Realtek's code and stays untracked.
Without it, or with `RINGEMU_NO_ROM=1`, every ROM function is a stand-in and the ROM tests skip. With it, in both
kernels, these run from the dump: the heap (`os_mem_*`, `pvPortMalloc`, `vPortFree`, both heaps), libc helpers,
`update_ram_layout`, `WDG_SystemReset` with the app's callback, the reset-reason steps, `reset_reason_get`, an
update's integrity check (`check_image_chksum`, software SHA-256; about 5 s of host time per update),
`vAssertHandler` (asserts spin with interrupts off) and the HardFault handler `0x101`/`0x45BA`. In `model` the ROM's
`.data` is replaced by presets, one of them now known wrong: `0x2003C2` = 2 (a HardFault resets); the ring and the
ROM default say `0x28` (it spins until the watchdog); `real` uses the ROM default.

The ROM range (`0..0x100000`) is read-only in every mode: a store there faults as on the ring (FW17: the measurement-stop
fault is a store through a pointer of 0; before, such stores went through silently).

**Watchdogs and resets** (both kernels). The watchdog is off after a reset and runs from its word `0x40006000` (divider,
counter limit, mode, kick; `Emu.wdg_reg`). The ROM starts it after the app's entry if that set bit 4 of `0x20037A`: the
stock images do, and get the ROM's own setting, 4.095 s, reset all. Only the app's 2 s TIM5 message kicks it. A firmware that
does not set the bit has no watchdog until it turns its clock on and starts one: a hang is then for good. Deep sleep stops it, and the ROM starts it afresh at
each wake-up. The always-on watchdog `0x40000190` is
modelled too (nothing of Colmi's uses it); its clock is only known as 450 Hz..2.3 kHz, the fast end is taken. A reset fills
the app's RAM and the buffer RAM with noise, the same in every run; the reset reason, the latch and (but for mode 3) the
AON registers stay.

Sources: stock firmware and the web flasher from github.com/atc1441/ATC_RF03_Ring, SDK files from
github.com/atc1441/ATC_RTL_BLE_OEPL. They belong to their owners and are here for personal use.
