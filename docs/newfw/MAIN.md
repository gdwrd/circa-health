# MAIN: the ring's own firmware, version 1, as built

Main is the image at `0x830000`: it reads the sensors, decides when to use light, keeps the tape and speaks to the app. Contracts it
fills: `PROTOCOL.md` (Bluetooth), `TAPE.md` (records), `RESCUE.md` section 4 (start log, watchdog). Plan and budget: `NF3-power-budget.md`
section 7, `NF4-data-protocol.md` section 3. **It has run in the emulator only. Never on a ring.**

| File | What |
|---|---|
| `fw/ring.c` | app task: motion epochs, light scheduler, states, what goes on the tape, `main()` |
| `fw/link.c` | advertisement, service, commands, download, streams, settings |
| `fw/sensors.c` | I2C, accelerometer, optical chip, interrupt pins; includes `charger.c` (charger, battery), shared with the rescue |
| `fw/sleep.c` | deep sleep (DLPS) |
| `fw/tape.c`, `beats.c`, `motion.c`, `startlog.c` | record log, beat finder, motion features, start log |
| `emu/test_main.py`, `emu/main_emu.py` | the tests and their phone |

## 1. Tasks and time

One task of ours, "app" (priority 1, stack 3072 bytes), beside the stack's. No RTOS timer, no hardware timer.

```
loop:  start_feed()                       the only watchdog kick
       link_run, motion_run, light_run, state_run      each says by when it wants to run again (wake_by)
       wait for the event queue, 2 s at most
```

What ends the wait: a Bluetooth event, a phone's write, the accelerometer's or the charger's pin, the earliest `wake_by`. Every I2C transfer happens in this
task and is waited for, with a bound. Stack callbacks and interrupts only copy, count and wake the task.

The 2 s come from `start_feed()`. They cost one extra wake-up every 2 s, about 2.5 µA by NF3's figures [estimate]; NF3 wanted no tick faster than a minute.

Time is the RTOS's milliseconds since the start. Main knows no calendar.

## 2. States

| State | Enter | Leave | Accelerometer | Light | Current while in it [estimate, NF3's figures] |
|---|---|---|---|---|---|
| CHARGER | charger says power | power gone for 5 s | off | off | - |
| OFF | 3 low proximity readings in a row | 3 high ones | motion interrupt when a check is due, off between checks | a check (3 readings, 1.2 s) when something moved: at most one a minute, after 9 of them one every 10 min | 30 µA |
| DAY | default | see the others | motion interrupt; 25 Hz while moving | 60 s every key 2 minutes, up to 5 min late to find 10 s of stillness, and never while the hand steps | 39 µA still, 57 moving |
| SLEEP | 17 of 20 min still (`gate_push`) | 5 min in a row not still, or 20 regular steps in a minute | as DAY | a window every 5 min, 75 to 300 s long | 53 to 123 µA |
| WORKOUT | the phone | the phone, 4 h, 15 min still, CHARGER, LOW | 25 Hz always | continuous; a summary each minute | 140 µA |
| LOW | under 3500 mV twice, a minute apart | the charger | motion interrupt; 25 Hz while moving | 60 s every 15 min, only when at rest as for SLEEP. **Under 3300 mV none**, and advertising every 5 s | 36 µA |

Under 3300 mV LOW goes on with motion and the radio only, until the charger chip cuts the cell off at 2.76 V.

After a start: DAY, "worn" not known, 1 s advertising for a minute. Epochs: DAY 60 s, SLEEP 30 s, WORKOUT 10 s, LOW and economy 300 s. A new length starts
with the next epoch, so a workout's first 10 s epoch may come up to a minute late.

**Accelerometer at rest.** After 10 s without movement the chip goes from streaming to its own motion interrupt (12.5 Hz, threshold 1 step of 62.5 mg over ±2 g).
From then on epochs are filled from one posture sample every 25 s. When it fires, streaming starts again: the first 40 ms to 1 s of a movement are missed.

**Economy.** Over 47,872 unsent bytes (28,672 to leave): no BEATS frames outside a workout, epochs of 300 s. Pulse, rMSSD and temperature go on in OPTIC.
After a reset nobody knows what the phone has: unsent counts from the start of the boot until its first LOG_ACK.

**STATUS** goes on the tape at every change and after 30 minutes without one. The battery is still read every 10 minutes (up to a minute late, not to measure it under light), so LOW comes no later.

**Frames.** Still runs are written every 5 minutes, 60 s epochs five to a frame, others a minute's together. A BEATS or MOTION frame is also closed when the tape's page has no room for
more: the page is full instead of ending empty, and nothing in the format changes. A dying accelerometer closes the frame too, as epochs in one follow each other.

## 3. Light scheduler

- **Allowance** (key 1, minutes a day): credit runs in evenly, is at most one day's worth, starts at a quarter. A window costs its real length. No credit: no window, counted as dropped.
- **By day** a window is 60 s. With key 1 = 340 (the default) and key 2 = 10 the day takes about 80 of the 340 minutes at a desk.
- **At night** a window lasts `credit / 96 + 300 s × key 1 / 1440`, 75 to 300 s: what was saved by day is spread over 96 windows, 8 hours.
- **A window ends early** after 5 s without contact, or after 20 s without a clean beat.
- **Contact** is the chip's proximity byte against this ring's own factory limits: off under 30 %, on from 40 % of the way from "air" to "finger". Without a calibration
  "worn" stays unknown and windows run.
- **Off the finger** is only looked for in a window, or by a check after 10 minutes without any movement.
- **LED:** starts at code `40`; over 52,000 of 65,535 a quarter down, under 12,000 a quarter up, once a read, only with contact. The gain never changes.
  Without that condition the search for the finger drove it to the top, and it stayed there on the finger: twice the current for good.
- **A walking hand** (six step peaks in a row, the last under a second ago), outside a workout: no window begins, and a running one drops these samples. The light follows
  the hand, and steps passed as clean beats. A workout measures all the same.
- **A sample's length** is measured on our clock over each 50 s and handed to the beat finder.
- A workout's light is not charged to the allowance. Key 1 = 0 stops all light outside a workout, the checks too: "worn" is then unknown or stays as it was.

**What comes back of the emulator's pulse** (NW13c; a made-up wave without noise, 25 Hz, so this shows the arithmetic, not the accuracy on a finger):

| Fed | Recorded |
|---|---|
| 55 / 75 / 110 bpm at rest | 55.1 / 74.9 / 109.7, 88 to 98 % clean |
| rMSSD at rest, true value in the window | 29 windows each: 13 % too much at 55 bpm, 4 % at 75, 5 % too little at 110; 2.6 to 3.4 ms with none fed. Tested to 20 % + 4 ms |
| a breathing wave of 0.2 of the pulse, no variability | rMSSD 14 ms at 55 bpm, 5 at 75, 3 at 110 |
| walking, no workout, artefact of 0.1 or 0.2 of the light a g (before: 70.8 for 75, rMSSD 103 ms for 0) | no light, no pulse; after it stops 55.1 and 74.9, no false rMSSD |
| **walking in a workout**, artefact 0.05 / 0.1 / 0.2 / 0.4, 55 to 150 bpm, 1.6 to 2.3 steps a second | within 2 / 6 / 9 / 19 bpm after the backend's step filter; **on the tape itself up to 86 bpm off and marked clean**. rMSSD false, up to 116 ms |
| finger off, also in light of 60,000 counts | no beat, "not worn", LED stays at `40` |
| ambient light of 30,000 / 40,000 / 60,000 counts | 74.9 for 75; LED down to 48 / 27 / 7: at 60,000 the level cannot come under 52,000 and the pulse is left with a tenth of its light |
| three times or eight times the light, a quarter of it | 74.9 for 75; LED 36 / 12 / 127 |

## 4. Bluetooth

As `PROTOCOL.md`. Download: the app task hands packets to the stack while more than one send credit is left. A lost link clears the read, the stream and the
command waiting. Settings: 12 bytes in FTL at logical `0x100`; `0..0xE3` is the factory's, stock's own are at `0x200` and `0x400`.
The stack's state is asked for at every turn of the loop, not learnt from its events: a lost event costs at most 2 s.
**Advertising** is every 5 s (key 3's default; 1 s in the first minute after a start or the charger). Nothing needs it faster: no test, and the ring already did the same 2 h after the last sync.
The price is the time a phone takes to find the ring: 2.5 s on average and 5 s at most if it listens all the time, not 1 and 2 s. One that listens half the time, as Android is assumed to while it
connects, misses every second event: 7.5 s on average [estimate]. The app gives up after 30 s, six events: about one connection in 64 would fail then (one in 16 with its
former 20 s), and waits for the next sync. To measure on a phone; `CONFIG_SET` key 3 = 2000 brings the old rate back.
**A dead stack:** neither advertising nor a link in use for 5 minutes (a link that does not end when asked is not in use): main writes what is pending to the
tape and resets, as after REBOOT. For the start log see `RESCUE.md` section 3. The same flush now comes before the reset of the 72 h limit.
**Link parameters** (100 to 125 ms, latency 3, 6 s) are asked for once a link, with the first stream, whatever the phone answers. A download goes on over a change by the
phone, over 27-byte packets and after a supervision timeout; any notification of it may be lost (tests).
"A phone was answered" is told to the start log when a HELLO reply has gone out without an error.

## 5. What each driver writes

Bus: I2C0 at 300 kHz, 7-bit addresses. A transfer is over when the queue is empty and the bus is idle, reads too: whoever turned the controller off earlier could cut off
the last byte. A transfer that fails: the controller is turned off and on, so that nothing of it waits for the bus; seven clocks by hand (why not nine: `RESCUE.md` section 9); controller set up again at the next one.
The longest wait seen is 551 polls (457 in the rescue), the limit 5,000.

- **Three failures, at least a second apart**, and the chip counts as dead: its HELLO bit goes to 0 and main carries on. It is looked for after 1 and 2 minutes, then once an hour.
  So a glitch of the bus of up to 2 s disables nothing.
- **Light:** a stop that was not heard is sent again a second later; also when main gives the chip up, and before it looks for it. Until then the LED may be on.
- **Accelerometer:** a change to streaming that fails is tried again a second later. Every 25 s of watching, register `20` is read with the posture; if it is not what was set, or
  streaming brings no sample for half a second, the chip has reset itself and is set up again.
- **Charger:** while it does not answer, or has power but neither charges nor is full, it is set up again every minute.

| Chip | Registers, in order | From |
|---|---|---|
| Accelerometer LIS2DW12 `19`, start | `21`=44, 50 ms, `0F` must be 44 | datasheet |
| stream, 25 Hz ±4 g low power | `20`=00 `2E`=00 `22`=00 `34`=00 `35`=00 `25`=50 `2E`=C0+batch `23`=02 `3F`=20 `20`=30; read `2F`, then 6 bytes a sample from `28` | datasheet |
| watch, 12.5 Hz ±2 g | `20`=00 `2E`=00 `25`=00 `34`=01 `35`=40 `23`=20 `3F`=20 `22`=10 `20`=20; read `37`..`3B` | datasheet |
| Optical VC30F `33`, start | `7B`=A5 `4C`=C8 `4D`..`50`=03 1F 04 05 `52`=27 `55`=BE `40`..`4B`=slots `53`=F2 `54`=04 `56`=3F `51`=A6 `7B`=5A; `42` = LED code | **stock's sequence, replayed**: no register map exists. Changed from it: LED code, green or proximity slots, interrupt spacing |
| read, every 1.2 s | `02`..`04`, `09`..`19` (proximity `0F`, NTC `16`..`19`), `FE` = place, `FF` = 16 bytes a frame of 5 samples | stock |
| stop | `7B`=A5, `7B`=00 | stock |
| Charger MP2662 `07` | `charger.c`; again every hour, on its interrupt, and every minute in trouble | stock's values |
| Battery | ADC, 10 readings, stock's table and constants | stock |
| Pins | P2_6 accelerometer: rising edge, pull-down. P4_0 charger: falling edge, pull-up, never an output (16 s low cuts the battery off) | stock |

The optical chip's interrupt is not used: its queue is read by time.

## 6. Deep sleep

`fw/sleep.c`, all of it: a store callback (saves interrupt enables, priorities, vector table, pin functions; sets four pads so that accelerometer and charger wake the chip), a callback
after waking (puts them back, marks the bus as lost, looks at the accelerometer's level and at the charger pad's wake-up note, because their edges came too early to be seen), and the mode. No check callback: when our task waits,
nothing is in flight. That was not so after a failed transfer with SDA held low: its start still waited in the controller, and deep sleep cut it off (found with NW10's bus, mended in `bus_free`).
A callback that refuses while the bus is busy would keep the chip awake for as long as a chip holds SDA. The I2C block is set up again before its next transfer. A line that cannot fall silent does not count as a reason to wake: a dead accelerometer's, or the
charger's when it is low already.

It runs in the emulator's model of deep sleep (the ROM's own power manager, NW9), with both pins, the radio and the timers waking it. A scripted day: **99.4 % asleep**, 0.4 % running,
0.2 % awake but waiting; about 101,000 wake-ups, of them 36,000 for the radio, 29,000 for the pins, 36,000 for timers, most of these the 2 s of `start_feed()`. The ring's own counters 0 and 1
agree with the emulator's clock. By NF3's 30 µA for each 1 % awake that is 12 to 18 µA; only a ring tells the real figures.

## 7. Size

| | Bytes | Limit |
|---|---|---|
| Flash | 28,764 | 102,400 |
| `.data` + `.bss` | 2,396 | 8,192 |
| App task's stack | 912 used of 3,072, with download, streams and a workout | |
| Free data heap, connected | 25,960 | |
| Free buffer heap, connected | 3,680 | |

The heaps as STATUS reports them in the emulator, which gives the lower stack its share. GCC 12.3.1 from `ufbt`; the pinned 14.2 was not at hand.

**Tape.** The reference day (`emu/day.py`, a sync every hour) makes **47,927 bytes**, page ends included; 49,152 (12 sectors) can always be read, up to 53,248
right before a new sector is opened. So a day fits, with 1,225 bytes to spare. Before: 62,936.

| Bytes of the day | Before | Now | By |
|---|---|---|---|
| BEATS | 31,511 | 24,859 | default of key 1 from 450 to 340 minutes: the night's windows are shorter (226 minutes, not 315), not fewer |
| MOTION | 18,355 | 15,013 | five 60 s epochs a frame |
| page ends | 5,856 | 2,212 | frames cut at the page's end |
| OPTIC | 3,534 | 3,534 | |
| STATUS | 1,885 | 650 | every 30 minutes, not 10 |
| STILL, TIME, EVENT, BOOT, sector headers | 1,795 | 1,659 | |

The backend finds the same number of rMSSD windows in it (185), the same steps and the same sleep. The first three changes alone gave an estimated 55.5 KB; the allowance came last. A denser beat code was tried on
paper: 4 KB less for the emulator's clean pulse, 1 to 2 KB for a noisy one, not worth a new format.

**Economy mode starts when the day is full.** It comes at 47,872 unsent bytes. The reference day has 47,927 with the TIME frames of its 24 syncs, about 450 bytes that a day without a phone does not
write: such a day stays in full detail. Economy records take 403 bytes an hour asleep, 425 at a desk, 273 walking (measured). So the 1,280 bytes up to 49,152 hold **3 h** before unsent data is overwritten,
and up to 5,376 bytes, 12 h, depending on where in a sector the unsent data begins. Starting at 49,152 would leave 0 to 9 h.
Full detail comes back under 28,672: 19 KB, 8 h of a night in full detail, are free again then, so the ring does not go to and fro.

**A phone that syncs once a day** gets full detail too: the app acknowledges in the same sync, once the backend holds the bytes (`PROTOCOL.md` section 6), so unsent starts again near 0 (from reading
the code, not run on a ring). Before, the acknowledgement came one sync late and about every second day had no beats. What remains: after a sync whose post fails or takes over 10 s, so that the ring hangs up,
that day counts as unsent until the next sync, and economy mode begins soon after. Nothing is lost that was not sent.

## 8. Assumed about the ring; the probe build (NW4) must measure it

| Assumed | If wrong |
|---|---|
| Deep sleep keeps RAM and both pins wake it, with the ROM's clock right after | no recording, or a battery empty in a day or two |
| The I2C bus runs with the pads as stock sets them, and 7 clocks, at most twice, free it | sensors "not there" until the next reset |
| Raw light between 12,000 and 52,000 is a good level; code `40` a good start; gain fixed | few beats |
| **Less light means more blood.** `ringemu.py`'s light rises at a beat; `main_emu.py` turns it round | in the emulator **no pulse at all at 55 bpm**, rMSSD 40 % too low at 75. Then one minus sign before `beats_push`. Look at this first in a raw stream |
| 5 samples a frame at 25 Hz, 8 frames in its queue, a read every 1.2 s is early enough | holes, beats lost |
| Proximity 30 % / 40 % of the factory span | "off" on a loose finger, or light in a drawer |
| The motion interrupt's threshold: a still hand does not fire it, turning over does | battery, or missed movement |
| MP2662's interrupt line is low or pulses at a change | the charger is noticed up to an hour late; then a poll is needed |
| 3500 mV is about 5 % left, and no reading falls under it twice with a good battery | LOW too early or never |
| The start's cause from the always-on registers `1C0`..`1C6` | only a wrong code on the tape |
| `le_update_conn_param`, `le_set_data_len`, send credits work as the SDK says | slower or stuck downloads |

**Must do after the probe build: a watchdog for deep sleep.** The usual one (`0x40006000`) is lost with its block in deep sleep and the ROM sets it up again only at the
wake-up: a ring that never wakes stays dead until the cell is empty. The always-on watchdog can count there; nobody arms it yet, because its period is not measured and one
that is too short would reset a healthy ring. What the SDK's header says and the emulator models (`AON_WDG`, `0x40000190`):

| Register | Bits |
|---|---|
| `+0` control | 1:0 = `10` off, anything else on · 2 = counts in deep sleep · 3 = reset level, 1 the whole chip, 0 all but part of the always-on registers and the RTC · 4 = leaving deep sleep reloads it · 25:8 = period in counts, of 1/450 to 1/2300 s each: 114 to 582 s at most |
| `+4` | write 1: reload |
| `+8` | write 1: `+0` may be written |

It latches pc, lr and psr in always-on `1CC`..`1D6`. To measure on the ring: the length of a count, whether it runs in deep sleep, what is left on after its reset (the selector's "power was
gone" looks at `1C4`/`1C6`). Then `start_feed()` reloads it next to its kick, and `cause()` reads its latch too.

## 9. Not in v1

- Workouts found by the ring, double tap, SpO2, a clock carried over a reset (the flag and UTC in BOOT are 0).
- A crash loses the epochs not yet written: up to 5 minutes of motion or of a still run, and the beats of the last minute.
- The CPU does not sleep during an I2C transfer (`POWER.md`): a wait that ends by interrupt cannot be tested yet.
- The optical chip's gain steps. Fast bus (400 kHz).
