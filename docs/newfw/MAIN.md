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
| DAY | default | see the others | motion interrupt; 25 Hz while moving | 60 s every key 2 minutes, up to 5 min late to find 10 s of stillness | 39 µA still, 57 moving |
| SLEEP | 17 of 20 min still (`gate_push`) | 5 min in a row not still, or 20 regular steps in a minute | as DAY | a window every 5 min, 75 to 300 s long | 53 to 123 µA |
| WORKOUT | the phone | the phone, 4 h, 15 min still, CHARGER, LOW | 25 Hz always | continuous; a summary each minute | 140 µA |
| LOW | under 3500 mV twice, a minute apart | the charger | motion interrupt; 25 Hz while moving | 60 s every 15 min, only when at rest as for SLEEP | 36 µA |

After a start: DAY, "worn" not known, 1 s advertising for a minute. Epochs: DAY 60 s, SLEEP 30 s, WORKOUT 10 s, LOW and economy 300 s. A new length starts
with the next epoch, so a workout's first 10 s epoch may come up to a minute late.

**Accelerometer at rest.** After 10 s without movement the chip goes from streaming to its own motion interrupt (12.5 Hz, threshold 1 step of 62.5 mg over ±2 g).
From then on epochs are filled from one posture sample every 25 s. When it fires, streaming starts again: the first 40 ms to 1 s of a movement are missed.

**Economy.** Over 36,864 unsent bytes (28,672 to leave): no BEATS frames outside a workout, epochs of 300 s. Pulse, rMSSD and temperature go on in OPTIC.

**STATUS** goes on the tape every 10 minutes (up to a minute late, not to measure the battery under light) and at every change. Still runs are written every 5 minutes.

## 3. Light scheduler

- **Allowance** (key 1, minutes a day): credit runs in evenly, is at most one day's worth, starts at a quarter. A window costs its real length. No credit: no window, counted as dropped.
- **By day** a window is 60 s. With key 1 = 450 and key 2 = 10 the day takes about 96 of the 450 minutes.
- **At night** a window lasts `credit / 96 + 300 s × key 1 / 1440`, 75 to 300 s: what was saved by day is spread over 96 windows, 8 hours.
- **A window ends early** after 5 s without contact, or after 20 s without a clean beat.
- **Contact** is the chip's proximity byte against this ring's own factory limits: off under 30 %, on from 40 % of the way from "air" to "finger". Without a calibration
  "worn" stays unknown and windows run.
- **Off the finger** is only looked for in a window, or by a check after 10 minutes without any movement.
- **LED:** starts at code `40`; over 52,000 of 65,535 a quarter down, under 12,000 a quarter up, once a read. The gain never changes.
- **A sample's length** is measured on our clock over each 50 s and handed to the beat finder.
- A workout's light is not charged to the allowance. Key 1 = 0 stops all light outside a workout, the checks too: "worn" is then unknown or stays as it was.

## 4. Bluetooth

As `PROTOCOL.md`. Download: the app task hands packets to the stack while more than one send credit is left. A lost link clears the read, the stream and the
command waiting. Settings: 12 bytes in FTL at logical `0x100`; `0..0xE3` is the factory's, stock's own are at `0x200` and `0x400`.
"A phone was answered" is told to the start log when a HELLO reply has gone out without an error.

## 5. What each driver writes

Bus: I2C0 at 300 kHz, 7-bit addresses. A transfer that fails: nine clocks by hand, controller set up again at the next one. Three failures in a row and the chip counts as
dead: its HELLO bit goes to 0, main carries on, and looks for it again once an hour.

| Chip | Registers, in order | From |
|---|---|---|
| Accelerometer LIS2DW12 `19`, start | `21`=44, 50 ms, `0F` must be 44 | datasheet |
| stream, 25 Hz ±4 g low power | `20`=00 `2E`=00 `22`=00 `34`=00 `35`=00 `25`=50 `2E`=C0+batch `23`=02 `3F`=20 `20`=30; read `2F`, then 6 bytes a sample from `28` | datasheet |
| watch, 12.5 Hz ±2 g | `20`=00 `2E`=00 `25`=00 `34`=01 `35`=40 `23`=20 `3F`=20 `22`=10 `20`=20; read `37`..`3B` | datasheet |
| Optical VC30F `33`, start | `7B`=A5 `4C`=C8 `4D`..`50`=03 1F 04 05 `52`=27 `55`=BE `40`..`4B`=slots `53`=F2 `54`=04 `56`=3F `51`=A6 `7B`=5A; `42` = LED code | **stock's sequence, replayed**: no register map exists. Changed from it: LED code, green or proximity slots, interrupt spacing |
| read, every 1.2 s | `02`..`04`, `09`..`19` (proximity `0F`, NTC `16`..`19`), `FE` = place, `FF` = 16 bytes a frame of 5 samples | stock |
| stop | `7B`=A5, `7B`=00 | stock |
| Charger MP2662 `07` | `charger.c`; again every hour and on its interrupt | stock's values |
| Battery | ADC, 10 readings, stock's table and constants | stock |
| Pins | P2_6 accelerometer: rising edge, pull-down. P4_0 charger: falling edge, pull-up, never an output (16 s low cuts the battery off) | stock |

The optical chip's interrupt is not used: its queue is read by time.

## 6. Deep sleep

`fw/sleep.c`, all of it: a store callback (saves interrupt enables, priorities, vector table, pin functions; sets four pads so that accelerometer and charger wake the chip), a callback
after waking (puts them back, marks the bus as lost, looks at the accelerometer's level and at the charger pad's wake-up note, because their edges came too early to be seen), and the mode. No check callback: when our task waits,
nothing is in flight. The I2C block is set up again before its next transfer. A line that cannot fall silent does not count as a reason to wake: a dead accelerometer's, or the
charger's when it is low already.

It runs in the emulator's model of deep sleep (the ROM's own power manager, NW9), with both pins, the radio and the timers waking it. A scripted day: **99.7 % asleep**;
about 100,000 wake-ups, of them 36,000 for the radio, 29,000 for the pins, 36,000 for timers, most of these the 2 s of `start_feed()`. The ring's own counters 0 and 1
agree with the emulator's clock. By NF3's 30 µA for each 1 % awake that is about 8 µA; only a ring tells the real figures.

## 7. Size

| | Bytes | Limit |
|---|---|---|
| Flash | 27,880 | 102,400 |
| `.data` + `.bss` | 2,372 | 8,192 |
| App task's stack | 912 used of 3,072, with download, streams and a workout | |
| Free data heap, connected | 25,960 | |
| Free buffer heap, connected | 3,680 | |

The heaps as STATUS reports them in the emulator, which gives the lower stack its share. GCC 12.3.1 from `ufbt`; the pinned 14.2 was not at hand.

**Tape.** A scripted day (13.5 h at a desk, two walks, 8 h night) with the default allowance makes 55 to 62 KB, page ends included, not the 46 to 47 KB of `TAPE.md`: 450 minutes of light
are more than NF4's 120 of 300 s at night, and BEATS are over half of it. So 56 KB hold about a day, and economy mode starts after some 15 hours without a sync.

## 8. Assumed about the ring; the probe build (NW4) must measure it

| Assumed | If wrong |
|---|---|
| Deep sleep keeps RAM and both pins wake it, with the ROM's clock right after | no recording, or a battery empty in a day or two |
| The I2C bus runs with the pads as stock sets them, and 9 clocks free it | sensors "not there" until the next reset |
| Raw light between 12,000 and 52,000 is a good level; code `40` a good start; gain fixed; less light means more blood | few or upside-down beats |
| 5 samples a frame at 25 Hz, 8 frames in its queue, a read every 1.2 s is early enough | holes, beats lost |
| Proximity 30 % / 40 % of the factory span | "off" on a loose finger, or light in a drawer |
| The motion interrupt's threshold: a still hand does not fire it, turning over does | battery, or missed movement |
| MP2662's interrupt line is low or pulses at a change | the charger is noticed up to an hour late; then a poll is needed |
| 3500 mV is about 5 % left, and no reading falls under it twice with a good battery | LOW too early or never |
| The start's cause from the always-on registers `1C0`..`1C6` | only a wrong code on the tape |
| `le_update_conn_param`, `le_set_data_len`, send credits work as the SDK says | slower or stuck downloads |

## 9. Not in v1

- Workouts found by the ring, double tap, SpO2, a clock carried over a reset (the flag and UTC in BOOT are 0).
- A crash loses the epochs not yet written: up to a minute of motion, 5 minutes of a still run, the beats of the running window.
- The optical chip's gain steps. Fast bus (400 kHz).
