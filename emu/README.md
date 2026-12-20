# Ring firmware lab

Tools for the Colmi RY02 ring's firmware (Realtek RTL8762E, image `RY02_3.00.33_250117`). Plan: `docs/PLAN11.md`.

| File | What it does |
|---|---|
| `ringemu.py` | Runs the stock app image, with parts of the chip's ROM when `firmware/rom_rtl8762.bin` is there (see below); the rest of the ROM is Python stand-ins; sensors, the phone and interrupts are faked. |
| `patch_fw.py` | Builds `firmware/RY02_3.00.33_fullaccel.bin`: stock plus, in this order, FW1 (every accelerometer sample, `A1 05`), FW4 (motion-only stream with no gaps, `A1 07` / `A1 08`) and FW6 (double tap sent as `A1 09 <count>`). |
| `viewer.html` | Replays a recorded run (`--trace trace.js`): spinning ring, chip-to-sensor diagram, event log. |
| `test_ringemu.py` | End-to-end tests: heart rate, the patch, installing the patch over the emulated Bluetooth update, the exception layer and the real kernel. |
| `sweep.py` | Seeded sweep of the light-stream restart scenario under the real kernel (`python sweep.py --runs 300`, `--only SEED`; `--stack real` runs the ring's own Bluetooth upper stack; `--batch-hold LO HI` holds every PPG batch so the measurement stop can land inside it, FW17; `--image` runs an older build). |
| `rombootprobe.py` | Runs the ROM's own reset handler through the Bluetooth lower stack's init to `os_sched_start`; `--hci` then sends the upper stack's HCI init through the ROM's real `hci_if` and lower stack, `--spin` runs its hardware polls with the hardware held busy. |
| `ringprobe.py` | Talks to the real ring from a PC (`bleak`): timed command plans, and on ca0003 or later `peek` / `dump` memory (`A1 10`) and `crash` (`A1 11`, boot counter and crash record); on ca0004 `aon` (`A1 12`) and the watchdog latch in `crash`; on ca0005 also the watchdog experiment's counters (FW16f, never flashed); on ca0006 `fault-select` (`A1 13`) and a HardFault's chosen word in `crash` (FW16g). Any ring (T2a): `scan` (no connect), `info` (name, 2a26/2a27 revisions, every service), `plan` steps `t:v2:hex` (raw bytes to V2 `de5bf72a`) and `plan --out file`. `python ringprobe.py -h`. |
| `firmware/` | The stock image and the built patch. |
| `sdk-ref/` | Reference files from Realtek's RTL8762E SDK (ROM symbol table, register header) and the public web flasher. The emulator needs `8762e/rom_symbol_gcc.axf` and `8762e/rtl876x.h`. |

```bash
pip install -r requirements.txt
python ringemu.py --ms 34000 --quiet-mem --cmd 3000:6901
python ringemu.py --quiet-mem --ms 6000 --image firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --cmd 3000:03 --cmd 4000:v2:bc2501003e8102   # the R09's image
python ringemu.py --quiet-mem --ms 50000 --image firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --skin 36.5 --cmd 3000:3a030201 --cmd 3500:01261220132930 --cmd 48000:v2:bc2501003e8102   # R09: the 13:30 temperature slot
python ringemu.py --quiet-mem --ms 16000 --image firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --ota 3000:firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --cmd 14000:03   # R09: the phone installs the stock image
python patch_fw.py
python -m pytest -q -p no:faulthandler test_ringemu.py
python sweep.py --stack real --runs 20         # restart scenario through the ring's own upper stack
python sweep.py --stack real --hold 500 4000   # plus one interrupts-masked hold by the lower stack per run
python rombootprobe.py --hci --spin
python ringprobe.py crash                      # ring near the PC, phone Bluetooth off; RING_ADDR or --addr picks the ring
```

The Colmi R09's stock image (`RT09_3.10.22_260420`, same chip; research in `R09.md`) runs with `--image` alone: the load
address comes from the image header (`0x826000`; RY02 `0x824000`) and the fake battery reading follows the wrapper's
hardware string (`03` answers 41 %). `--cmd MS:v2:HEX` writes raw bytes to the second service (`de5bf72a`, "big data");
the answers are logged as `BLE V2 notify` and kept in `Emu.notified_v2`. `cmdmap.py`, `sweep.py` and
`rombootprobe.py` are still RY02 only.

**The update path** (`--ota`, `Emu.ota_start`) works on both images. The R09 image stages at `0x84E000` (a constant in
its handler, seen in its flash writes; RY02 `0x84D000`) and takes a file of up to `0x24050` bytes (its own length
check), so the staged image ends at most at `0x872000`, where its history area starts. Guess: the R09's ROM gives
`0x84E000` as the temp bank (the image has the integrity check run at the ROM's address, so Colmi's update needs it;
only an R09 flash dump can confirm). `FLASH_BANKS` is the same guess for both: the R09 image asks only for bank 7. The
fake phone stops at the first packet the ring refuses.

### What an update has to pass

R09 image: read in its handler (`0x82E19A`..`0x82E3FE`) and seen in the emulator. ROM: read in the dump (the RY02
ring's; same mask ROM by UUID). The ROM patch can hook every ROM step below (RAM pointers `0x201818`, `0x201820`,
`0x201824`); it is not run, and the R09's is unknown.

| Step | Checked | By | If it fails |
|---|---|---|---|
| Start packet (type 2) | 9 bytes; kind 1 or 4; file length `0x2800`..`0x24050` | image | `bc 02` error 2 (length 1); nothing erased |
| First data packet | wrapper magic `e5 c3 bd 81`; 9 bytes of the hardware string = `RT09_V3.1`, **only for kind 1** (kind 4: a `RY02_V3.0` wrapper went through) | image | `bc 03` error 2; nothing erased |
| Every data packet | number = last + 1; at most `0x600` bytes | image | `bc 03` error 2 / 1 |
| End (type 4) | bytes written = file length - `0x50` | image | `bc 04` error 1 |
| Type 5 | ROM `check_image_chksum` (`0x8A5C`) on the staged image: SHA-256 of header `0xC`..`0x174`, `0x194`..`0x2F0` and `0x3F0`..payload end against the digest at header `0x174` (CRC16 instead when header `crc16` is not 0) | ROM, **run from the dump** (a Python copy without it) | staged, never marked ready |
| | pass: the image clears "not ready" (`0x0981` -> `0x0901`). No answer; reset after 1 s either way | image | |
| Reset, temp bank | "not ready" clear, "not obsolete" (`0x100`) set, `ic_type 0x0C`, the ROM's UUID at header `0xC`, `image_id` in the image table at `0x802000`, size within that table's entry; integrity check **only if `ctrl_flag` bit 9 is set** (Colmi images: clear) | ROM `0x4C10`, `0x3F162`: read, **modelled** (`rom_boot_copy`: the two flags and `image_id 0x2793` only) | not copied; old firmware stays |
| Reset, start | header of the app in place: `ic_type`, "not ready" clear, `image_id`, UUID; no integrity check | ROM `0x4B60`: read, not run | app not started |

Never checked by the ring: the wrapper's version text, its two lengths and its sum32, and the file CRC16 and sum the
phone sends in the start packet (junk in each installed). `ctrl_flag` is outside the hash. So a changed image with
`0x0981` is staged, fails the check and is dropped at the reset; with `0x0901` it is copied and started with no
integrity check at all (the RY02 ring did exactly this). Unknown for the R09: the ROM's temp bank answer, the image
table (how large an app it accepts), its ROM patch.

Its optical chip (Vcare VC30Fx at I2C `0x33`, `R09-optical.md`) is modelled for heart rate and skin temperature. What it
sees: `--bpm N` the pulse (`ringemu.PULSE_BPM`), `--skin C` the temperature at its NTC (`Emu.skin_c`, default 33.0),
`--off-finger` no finger at its proximity channel (`Emu.on_finger`). The image's own minute tick (the RTC comparator
interrupt) starts the half-hour temperature measurement once the clock is set and `3A 03 02 01` was sent; the byte it
stores is not the NTC reading (33.0 C is stored as 36.6 C; table in `test_r09_temperature_adjustment`). The factory
calibration record (FTL offset 0) and the proximity values are made up: no R09 flash dump exists.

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
4,000 cycles, then time skips to the next event. Also real or modelled at register level in this mode: the ROM's
`.data`/`.bss`/vector table and its `os_init`/`os_timer_init`, the Timer4/5 shared interrupt line and its ROM
dispatcher, the watchdog (4 s without a kick resets with mode 3 and latches pc/lr; on this ring only the app's 2 s
TIM5 message kicks it), and flash erase/program holding interrupts off (`FLASH_ERASE_MS` 45 by default; ticks that
fall due in between pend once). Bluetooth (stack `model`): the stack is replaced by a stand-in task (`bt_model`,
priority 6, as the ROM's `low_stack_task`) fed from a real queue by a pseudo interrupt; the phone's writes, notification enables and "sent" callbacks run
in it, and the stack's messages go into the app's real queues. The ROM boot itself is not run (the app's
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
  events the stack waits for), keeps the stack's ACL packets until a connection event (49 ms, the phone's 48.75 ms)
  sends them (then their buffer and credit go back: event 3, as the stack expects), takes `link_rate` packets a second,
  and moves nothing during `link_stalls` (supervision timeout `sup_ms`, 20 s). Its callbacks into the stack run in the
  stand-in task at priority 6, `low_stack_task`'s real priority. The phone is a GATT client over ATT: it connects,
  discovers the services (Read By Group Type), turns notifications on (service start + 5) and writes commands
  (start + 2). Its HCI command answers are the ROM lower stack's own (`ROM_HCI`, recorded and checked with
  `rombootprobe.py`; LE buffers 251 bytes x 10). Assumptions: the lower stack holds a packet's buffer until it is sent;
  the radio, LL timing, retransmissions and the ROM lower stack's own allocations (26 KB in its ROM default config, less
  on the ring: 528 data-heap bytes free there, 8,776 here) are not modelled.

Still modelled in both: flash and FTL contents (Python, no timing in `model`), AON registers, logging, DLPS (the
power-manager hooks run; nothing sleeps), sensors.

**The ROM patch image** (`0x803000`, v1.0.191) is not run. Its RAM part (13,584 bytes, loaded to `0x203800` by the
ROM's AES engine, ROM `0x5082`) is encrypted in flash; the key comes from an efuse page that reads as erased on a
running ring, so the dump cannot be decrypted. That part holds the patch's entry and the replacements of
`pvPortMalloc`, `os_timer_create`, `os_msg_queue_create`, `WDG_SystemReset`, `SystemCall`, `flash_ioctl` and
`flash_erase` (docs/FIRMWARE.md "ROM patch image"). To run them: read the decrypted copy off a running ring,
`python ringprobe.py dump 0x203800 0x3c00 firmware/patch_ram.bin` (`A1 10`, about 3 min); with that file present and
`stack=real` the emulator loads it and calls its entry as the ROM does (unverified until then;
`test_rom_patch_hooks_are_installed` skips without it).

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

The app's RAM keeps its bytes across a reset here; on the ring RAM loses power for a moment at every reset.

Sources: stock firmware and the web flasher from github.com/atc1441/ATC_RF03_Ring, SDK files from
github.com/atc1441/ATC_RTL_BLE_OEPL. They belong to their owners and are here for personal use.
