# PLAN17 — our own firmware for the R09, from scratch

User, 2026-12-22: a completely new firmware for the R09 (`RT09`): minimal, only what we need, 7+ days of battery, far more
data (activity recognition, detail during activity and sleep), updated the way we want, developed in the emulator.

Research: `docs/newfw/NF1`..`NF7` (seven Opus 5.6 agents, 2026-12-22). This plan is the synthesis. **Their findings are
claims until a work item reproduces them as a test in the repo**: the scripts behind them were temporary and are not kept.

## 1. Verdict

| Question | Answer | Source |
|---|---|---|
| Can we build it with free tools | Yes. A C image built with GCC booted in the emulator under the real ROM kernel and the ring's own upper stack, advertised, answered, and was installed by stock's updater | NF1 |
| 7+ days | Reachable only with gated light: about 62 µA average, 8.4 days, model ±40 %. Budget 1.80 mAh a day (14 mAh cell, 12.6 usable) | NF3 |
| Rich data | Yes: beat-to-beat intervals, motion features per epoch, raw temperature; the heavy algorithms move to the backend | NF4 |
| Brick-safe | Main firmware: yes. The small rescue part that protects it: no. One install has no way back | NF5 |
| Done by anyone before | No from-scratch firmware is known to boot on a Realtek Colmi ring; six bricked rings on record, none recovered | NF6 |
| Is the emulator ready | No. No deep sleep, the wrong accelerometer, boot checks skipped, silent stand-ins. Every gap has a fix | NF7 |

## 2. Architecture

**Kept from the ring, never written:** ROM, config block, image table, ROM patch, upper stack (`0x800000`..`0x826000`),
and the factory calibration in FTL (`0x0`..`0xE4`).

| Flash | Size | Content |
|---|---|---|
| `0x826000`..`0x830000` | 40 KB | ROM header, **selector**, **rescue** (frozen after its first release) |
| `0x830000`..`0x849000` | 100 KB | **main**, own header with SHA-256 |
| `0x849000`..`0x84A000` | 4 KB | start log (start counter, "healthy", "go to rescue") |
| `0x84A000`..`0x84E000` | 16 KB | FTL |
| `0x84E000`..`0x872000` | 144 KB | main's records (v2); rescue takes it back to stage stock or a new rescue. First sector never looks like an image |
| `0x872000`..`0x880000` | 56 KB | the record tape (v1) |

- **Selector** (at the app entry): start the watchdog, write a start mark, run rescue after three starts without "healthy",
  a bad main hash or a request; else main.
- **Rescue**: the only code that updates. Stock's `BC` protocol on the stock service, so the phone's installer stays.
  Sets up the charger (its reset default is 128 mA into a 14 mAh cell, charging off). No sensors, no deep sleep in v1.
  Refuses images for another board (the ROM does not). 60 s rescue window at every cold start; main is reset into
  rescue when no phone was answered for 72 h (15 min on an unconfirmed build).
- **Main**: no updater. One GATT service of our own. Everything else below.
- **Way back**: stock `RT09_3.10.22` fits and reinstalls through rescue.

**Main, v1 (smallest firmware worth wearing):**

| Part | Choice |
|---|---|
| Accelerometer (LIS2DW12-class, ID `0x44`) | 25 Hz low-power mode 1 (1.5 µA), 32-sample FIFO, one wake a second; 12.5 Hz + wake-up interrupt when still or off the finger. No tap |
| Light (VC30F) | Green only, 25 Hz, batched reads about every 1.2 s. Beats with a quality bit: 120 s of every 300 s asleep, 60 s every 10 min when still by day, continuous in a workout. Wear and temperature read raw |
| Night duty | Adaptive: a daily light allowance; duty moves between 25 % and 100 % with the battery. 1.80 mAh a day is a hard limit |
| States | CHARGER, OFF, DAY, SLEEP, LOW; workout started from the phone |
| Records | Append-only tape of CRC'd frames (BOOT, TIME, STATUS, MOTION, STILL, EVENT, BEATS, OPTIC), uptime-stamped, dated at sync. About 42 KB a day: 1.3 days in 56 KB, 2.5 with economy mode |
| Radio | 2 s advertising (5 s when the phone is away); the ring closes its own connections; hourly sync, about 9 s a day's data |
| Telemetry | Daily counters (wake-ups, awake ms, light seconds, radio events) and battery mV every 10 min, in the first build |
| On the ring | Beat detection, motion features, the measure / do not measure decision. Nothing else: no scores, no stages |

**v2:** auto workout, continuous night light if the measured current allows, night SpO2 windows (trend only), the staging
bank as tape, activity type, breathing rate and sleep stages on the backend. **Not planned:** tap, on-ring staging,
stock-protocol emulation in main, blood pressure.

**Toolchain:** Arm GNU 14.2.Rel1, Realtek SDK 1.4.1 fetched by script into a gitignored folder (never committed: no
licence), the SDK's `system_rtl876x.c` unmodified, our `mkimg.py` in place of Realtek's tools. Source in `fw/`.
Algorithm code is plain integer C, unit-tested on the host. Panko `pk_*` (Apache-2.0) is the candidate for beats and
steps; no GPL, no Vcare blobs, no code copied from the unlicensed `ATC_RTL_BLE_OEPL`.

## 3. Conflicts between the reports, settled

| Conflict | Decision |
|---|---|
| NF4 wants the 144 KB staging area as tape; NF5 needs it for updates | v1 tape fits in 56 KB. v2 may use the staging area: the app syncs before an update, rescue erases it. An emergency rescue loses unsynced records |
| Night light: 4.6 % of the cell (NF4) against "costs 1.7 days" (NF3), both from the datasheet's 80 µA | Nobody measured it. v1 ships the windowed night; the adaptive allowance decides more. Measure first (NW4) |
| Accelerometer: our docs and the emulator say LIS3DH-style; the ring's RAM dump says ID `0x44` | The dump wins. Fix the emulator and the docs (NW2, NW7) |
| Low-speed clock: 32,000 or 32,768 Hz | Unknown. Measure on the ring (NW4); until then timestamps are corrected at every sync |

## 4. Work, in order

Each item is one session. "Ring" = needs the user to install a build from the phone or wear the ring.

**Phase A — make the claims real (no ring needed)**

| # | Item | Done when |
|---|---|---|
| NW1 | Emulator, part 1 (`NF7` items 1..4, `NF1` section 6 fixes): tickless idle, stop on unmodelled ROM calls and registers, the ROM's own boot checks and `exe_base`, ROM patch from the RAM dump by default, watchdog off until started, RAM layout from the image | both existing suites pass; a simulated day runs in minutes |
| NW2 | Emulator: accelerometer as on the ring (ID `0x44`, modes, FIFO threshold, wake-up interrupt, 14-bit scale) | stock takes the `0x44` driver path; R09 tests pass |
| NW3 | `fw/` skeleton: `get_sdk.py`, `build.py`, `mkimg.py`, hello, `emu/test_fw.py` | hello boots (real kernel, real stack), stock's updater installs it, `mkimg` rebuilds stock byte for byte. **Hello never goes on a ring** |

**Phase B — ask the ring (one more patched stock build; stock's updater stays, so a failure costs nothing)**

| # | Item | Done when |
|---|---|---|
| NW4 | Probe build `ca00xx` + `ringprobe` reads: accelerometer registers `00`..`3F` and FIFO threshold; optical batching (`0x50`) and the no-green modes; one word stored to flash at the app entry; watchdog started at entry; always-on watchdog; clock rate between two syncs; battery mV every 10 min; one night of continuous green. Ring | each answer written into `docs/newfw/` |
| NW5 | Recordings from the R09 for development: light and motion on one clock (walk, desk, typing, a night), beats against a chest strap (MR9). Ring | files in `recordings/`, replay loads them |

**Phase C — rescue first, alone**

| # | Item | Done when |
|---|---|---|
| NW6 | ROM boot harness in `emu/` (reset to app entry, power cuts in the copy), RAM noise at reset, update round-trip suite | `NF5` gate rows 7, 8, 10 exist as tests |
| NW7 | Selector + rescue in `fw/`; docs corrected (accelerometer, ROM patch, flash algorithm) | gates 1..12 of `NF5` section 7 pass |
| NW8 | App: Ring lab accepts rescue and main files, reconnects after "go to rescue" | `RingLabTest` passes |

**Phase D — the emulator can judge main**

| # | Item | Done when |
|---|---|---|
| NW9 | DLPS through the ROM's power manager, RTC comparators, GPIO and pad wake-up | a build that never sleeps fails a test |
| NW10 | I2C timing and faults, optical chip's rate / batch / LED registers, Bluetooth controller (advertising events, real connection parameters, link loss) | each fault has a failing test firmware |
| NW11 | Power meter and the scripted 24 h day | stock within a factor of 1.5 of the 58 h measured on our ring |

**Phase E — main v1 and the other two ends**

| # | Item | Done when |
|---|---|---|
| NW12 | Tape format: C encoder, Python decoder, shared test vectors, power-cut test | vectors pass on both sides |
| NW13 | Drivers: charger, battery, accelerometer, light; state machine; counters | 24 h day in the emulator: no reset, budget met on the meter |
| NW14 | Beat detector and motion features, host-tested on NW5's recordings | error against the chest strap stated |
| NW15 | Protocol: hello, time, status, config, tape read / ack, workout, live stream, reboot, go to rescue | fake phone syncs a day |
| NW16 | Backend: tape store and decoder; pulse, rMSSD, temperature, steps, sleep period from it. `samples.put` keeps the larger value: fix for recomputed data; keep two rings apart | backend suite |
| NW17 | App: speak the new service when it is there, stock protocol otherwise | compile + tests |

**Phase F — the ring (user's hands, `NF5` steps 13..21)**

| # | Item |
|---|---|
| NW18 | Rescue alone, on the charger, above 50 %. **The one step with no way back.** Then stock back, rescue again, a main that hangs on purpose, a main with Bluetooth off |
| NW19 | Real main; update to itself, to stock, forward; run the cell flat once; 48 h on the desk; then wear |
| NW20 | Power tests a..c of `NF3` section 7; correct the model; fix the night duty |

## 5. Decisions for the owner

1. **A second R09 for NW18.** Two reports say it removes most of the remaining risk. Without it one bad rescue ends the only ring.
2. **Update security.** Rescue takes any well-formed file from any phone in range, as stock does. A signature closes that and adds a way to lock ourselves out. Plan: none.
3. **SDK files already tracked in `emu/sdk-ref/8762e/`** in a public repo: keep or move out of git.
4. **Sleep without the backend.** Plan: v1 shows only the sleep period when the phone is offline.

## 6. Risks that stay

- Rescue fails on the real ring in a way the emulator cannot show (radio start, encrypted patch part, real boot code).
- The power model's two largest terms (light on a finger, CPU awake current) are unmeasured.
- The optical register meanings are inferred from the driver and a sibling chip.
- No R09 recording exists yet, so no algorithm has seen this ring's signal.
- A finger ring reads pulse badly while gripping or cycling; no firmware fixes that.
