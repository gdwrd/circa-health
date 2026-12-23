# PROBE: the build that asks a real R09 (NW4)

`emu/firmware/RT09_3.10.22_ca0000.bin`, built by `emu/patch_r09_probe.py`: Colmi's own firmware 3.10.22 plus commands that read the hardware.
138,596 bytes, SHA-256 `efe6876b162b2fcc584a25d2f267606c83ca0c49e650f40419770eb8c6651cbd`. **It has run in the emulator only, on no ring yet.**

- Until a probe command arrives it does what stock does (test: same packets, same sensor traffic, same flash). It has no code that writes flash or the charger chip.
- Stock's updater stays, so any stock or `ca` file goes back on the usual way.
- It is stock, not `ca0005`: no motion log, no wear state, pulse and temperature "improved" as stock does. The number 0 makes the app treat it so
  (`r09Build` = 0: no `A1` command in a sync, temperature under the adjusted metric). What the motion log holds in flash is not touched.

## 1. Install (from the phone)

The app takes the file (`installRefusal` in `RingLab.kt`), by its SHA-256 only: a rebuild with other bytes needs `R09_PROBE_SHA256` changed.

- Onto the ring: over stock and over `ca0001`..`ca0005`.
- Off it again: stock ("Restore R09 stock firmware"), or `ca0005` directly: "Choose update file" with `emu/firmware/RT09_3.10.22_ca0005.bin`, as the app
  shows no built-in button for it on the probe. `ca0001`..`ca0004` are refused. Both ways are proven in the emulator (`emu/test_r09_probe.py`), on no ring yet.

No asset or button: "Choose update file" is already there for an R09. No probe command is sent from the app: the PC does that.

Then: sync first; ring on its charger, above 50 %; Ring lab, Check ring, Choose update file, Install, Check ring. The version must read `RT09_3.10.22_ca0000`.
Afterwards sync once (the clock and the settings), then close the app and turn the phone's Bluetooth off: the ring takes one connection.

## 2. What to run (PC, ring within a metre)

`$ring = "--addr <the R09's address>"` (`python emu/ringprobe.py scan` finds it). Every command but `plan` refuses to send anything to another firmware; run `regs` before a `plan`.
Keep the output out of git if it names the ring; `regs` and the light files do not.

| # | Ring | Command | Settles |
|---|---|---|---|
| 1 | in the hand, off the charger | `python emu/ringprobe.py --addr … regs` | section 3 |
| 2 | **on the finger, hand on the table, warm** | `… light 25 light-rest.csv` | **the sign of the light at a heartbeat**, raw level, proximity on this finger |
| 3 | the same | `… light 25 light-led.csv --codes 20,30,40,60` | light against LED code, at a known gain |
| 4 | the other fingers, a loose fit | as 2 | how far the level moves |
| 5 | on the table, untouched for a minute, link closed; then pick it up | `… regs` before and after | the accelerometer's pin wakes deep sleep |
| 6 | link closed for a minute, then onto the charger, wait 5 s; `regs`; off again, `regs` | | the charger's pin wakes it; its line's level; charger registers under power |
| 7 | any | `… clock 3600` | 32,000 or 32,768 Hz, to about 0.01 % |
| 8 | any | `… plan 5 1:08`, wait 10 s, `… regs` | the watchdog latch after an ordered restart (warm) |
| 9 | off the charger, then on it | `… plan 5 1:0801`, wait a minute, charger, `… regs` | the latch after the power was gone (cold). `08 01` is stock's power-off: only the charger wakes the ring |
| 10 | on the finger | `… light 25 spo2.csv --spo2` | two frames an interrupt (the summary covers green only: read the file) |

Repeat 2 until it says the same three times. Light works only on the finger and off the charger; stock ends it after about 30 s, ringprobe before that.

## 3. Reading the answers

| Output | Means | Settles |
|---|---|---|
| `chip 19 from 0d  .. .. 44` | third byte: WHO_AM_I, `44` = LIS2DW12 | which chip; our driver looks for `44` |
| `chip 19 from 20`, `2e`, `3c` | registers `20`..`26`, `2E`..`36`, `3C`..`3F` as stock leaves them. Moving: `20`=`32`, `25`=`50`, `2E`=`DF`; at rest `62`, `20`, `DF`, `34`=`41`, `35`=`40`, `3F`=`20` in the emulator | whether the chip keeps what stock writes, as an LIS2DW12 does. `i2c 0x19 0x2f 1` some seconds apart: samples waiting; bit 7 = at the threshold (31) |
| `chip 33 from 00  25 10` | optical chip's identity | the variant all our code assumes |
| `chip 33 from 40`.. stopped | registers with the measurement off | whether a stop resets them (the emulator says all 0, nobody knows) |
| `optical chip 40..57 while measuring` | the setup in use, `42` = LED code | against `90 15 40 95 …` of `MAIN.md` section 5 |
| `chip 07 from 00` | charger. Expected `9f ac 01 90 ae 1a 40 b6 .. ..`, `01` = `a4` while charging; then `0a` | what stock really has there, which `fw/charger.c` copies |
| `(bus busy for N polls after the read)` | stock's read routine had returned and the controller was still sending its stop condition for N reads of its status register, very roughly N × 0.2 µs | N > 0: main and rescue are right to wait for the idle bus, not for the last byte |
| `AON watchdog control` | bits as in `MAIN.md` section 8. `…2` = off | nobody armed it; the period field the ROM leaves |
| `watchdog latch: pc` | `0x12b08` after an ordered restart or an update; `0x8265cc` = stock's start found the latch **empty** and put its own mark there | the selector's "power was gone" rule: step 8 must give `0x12b08`, step 9 `0x8265cc`. Anything else: **the rule is wrong, no rescue on a ring** |
| `battery … mV, … %` | stock's last measurement | LOW's 3500 mV: note it against the percentage as the cell runs down |
| `proximity limits`, and `proximity a..b` of a light run | the factory's air and finger, and this finger now | main's 30 % / 40 % |
| `pad …`, `clocks`, `I2C speed`, `GPIO …` | registers `fw/charger.c`, `sensors.c` and `sleep.c` set | compare with what they write |
| `GPIO levels`, bit 13 (`2000`) | the charger's interrupt line | a second `word 0x40001050 1` some seconds after plugging: low = it stays low, high = it only pulses |
| `woken by the accelerometer's pin N times, by the charger's M` | since the start: how often stock found that this pin had ended deep sleep | grows in step 5 / 6: the pin wakes the chip. Reset by a restart |
| `deep sleep: N wake-ups` | the ROM's count | wake-ups an hour; with the pin counts, that deep sleep really happens |
| `at a heartbeat the light RISES / FALLS` | which way the wave is steep | **RISES: one minus sign before `beats_push` in main, or it finds no pulse.** FALLS: main is right, the emulator's `perfusion` has the wrong sign. "Too small to be sure": plot the file |
| `slot 0 … light a..b, mean` | raw level for LED code and gain | main wants 12,000 to 52,000 at code `40`; mean / (code + 1) equal for all codes = the current follows the code |

**The light file** has lines `ms,hex`. `a1 0c 00 <n> <bytes> <samples a frame> <light slots> <extras> <registers 40..46>` opens a read of the queue, the
`a1 0c <k> <k bytes>` after it are its data: 5 green samples, 2 extras, proximity, all big-endian. `n` skips when the link was too slow. In the first read after
a change of the LED the registers may be newer than the samples. The LED codes and the driver's own level loop: gain (`43`) may move while a code is held; the summary keeps the settings apart.

## 4. The commands

16-byte packets on the usual service, last byte = sum of the others (`plan` adds it). `ff` in byte 2 = refused.

| Request | Answer |
|---|---|
| `a1 10 <address, 4> <n ≤ 12>` | `a1 10 n <bytes>`: ROM, RAM, flash (as `ca0001`) |
| `a1 12 <register, 2> <n ≤ 6>` | `a1 12 n <16-bit values>`: always-on registers (as `ca0001`) |
| `a1 17 <chip> <register> <n ≤ 10>` | `a1 17 n <polls, 2> <bytes>`; chip `19`, `33`, `07` only; `fe`: no answer from the chip |
| `a1 18 <address, 4> <n ≤ 3>` | `a1 18 n <32-bit words>`: the registers in `patch_r09_probe.WORDS`, none of which changes by being read |
| `a1 19 <reads> <LED code or 00>` | echoed; then the light packets for so many reads of the queue (200 ms each, 255 at most) |

`a1 19` starts no light: `69 01` (pulse) or `69 03` (blood oxygen) does, `6a 01` / `6a 03` ends it. In a blood oxygen stream
the header's `bytes` is `34` (two frames of 26), if the chip batches as decoded.

The only register the probe ever writes is the optical chip's `42` (LED code), while a code is held: the driver's own value goes back when the reads are used up, at
`a1 19 00`, at the first read after the phone has left; every end of a measurement does it too, and turns the light off. `7F` is the highest, which stock itself uses in its raw mode.

**Side effects of reading.** `i2c 0x19 0x28` takes a sample out of stock's queue; `0x37`..`0x3b` clears the motion interrupt; `i2c 0x33 0x02` and `0x07 0x09` may clear a status.
`regs` leaves out the first two and the third; it reads the charger's `09`, whose faults may read as gone afterwards.

## 5. What this build cannot answer

| Question | Why not | What would |
|---|---|---|
| Does a word stored to flash before the OS runs take | a write, and at the one moment where a mistake stops the ring from starting | the rescue's own first install, with the risk `NF5` names. Known already: the ROM's copy does the same store at every update |
| Watchdog started at the app entry | changes stock's start | as above. Stock's own watchdog word is in `regs` |
| **Period of the always-on watchdog**, whether it counts in deep sleep | only arming it shows it, and it ends in a reset. If that reset does not turn it off, the ring restarts every few minutes for good, too short for an update | a separate decision, on a second ring. Until then main must not arm it |
| Clocks by hand free a stuck I2C line | needs a stuck line | nothing on a sealed ring |
| Frames batched 6 or 7 to an interrupt (`50`), eight in the queue; wear and temperature without green | the driver would have to be set up differently. Partly: `69 03` runs with `50` = `01` | first run of main |
| Our motion threshold (62.5 mg) | stock uses 31 mg. Partly: stock's pin count over a night | first night of main |
| RAM kept in deep sleep **by our code** | stock keeps its RAM, so the chip can; our callbacks are other code | first run of main |
| SDK calls for link parameters, data length, send credits; what a cut erase leaves; the time of the hash; the rescue awake | code stock does not have | the rescue and main |
| Currents: LED charge per sample, CPU, regulator, wake-up cost (`POWER.md`) | need a meter, or days of battery mV in one state each | one night of continuous green is `69 01` sent again every 25 s for 8 hours, with mV before and after; no script for it yet |

## 6. Checked in the emulator

`python -m pytest -q -p no:faulthandler emu/test_r09_probe.py`: stock's R09 tests on the image; silence equals stock, under the modelled and the ROM's own kernel;
each command against the chip models, refusals and a dead bus; every end of a stream leaves the LED to the driver, and the next measurement writes to the chip what stock's does;
both pins counted; installed through stock's update over stock and over `ca0005`, and from the ring's own flash with the ring's own Bluetooth stack; stock put back; a damaged file refused;
`ringprobe.py` against the image, with the light turned both ways.

Not shown by that: that the emulator's chips are the ring's, which is the point of this build. New on a ring are the two counters, in the interrupt that ends deep sleep, and an I2C transfer from
the command task. The `.bss` change, the queue-read hook and the chip-stop hook are those of `ca0002` / `ca0004`, which the ring has started.
