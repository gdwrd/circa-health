# POWER: how long a charge lasts, from the emulator's power meter (NW11)

**Modelled, not measured.** The emulator counts what the firmware does; the currents are datasheet figures and assumptions (`emu/README.md`, "The power
meter"). Order and ratios are safer than the days. The goal: 7 days on 12.6 of the cell's 14 mAh = at most **75 µA** on average.

Firmware measured: `fw/` as it is after the two changes below (340 minutes of light, fuller tape pages, advertising every 5 s; where a table says so, at `2b9579c`), built with GCC 12.3.1 (not the pinned 14.2.1); stock `RT09_3.10.22_260420` with the app's settings.
Again: `python emu/day.py --image stock`, `python emu/day.py --image fw/build/first.bin` (23 to 36 minutes each).

## The reference day

24 h: 13.5 h at a desk, walks of 30 and 15 minutes, 1 h off the finger, 7.5 h of sleep, a sync every hour. Those parts add up to 22.75 h:
the 1.25 h left is spent sitting still in the evening.

| | Stock | Our main |
|---|---|---|
| **Average** | **57 µA** | **51 µA** (62 at `2b9579c`) |
| **Days** | **9.2** | **10.3** (8.5) |
| Coefficients off independently | 48 to 76 µA, 6.9 to 10.8 days | 41 to 70 µA, 7.5 to 12.7 days |
| All coefficients at one end | 33 to 113 µA | 28 to 101 µA |
| Light on, of 24 h | 1.8 h | 5.6 h |

Our main makes 7 days with the coefficients as they are, with 24 µA to spare, and over the likely range too; only with every coefficient at its bad end it does not.

| µA while | Stock | Our main |
|---|---|---|
| Desk | 64 | 42 |
| Walk | 77 to 83 | 40 |
| Off the finger | 32 | 20 |
| Sitting still, evening | 49 | 73 |
| Sleep | 47 | 68 |

Consumers, µA on average over the day:

| | Stock | Our main |
|---|---|---|
| Green light | 3.9 | **13.6** |
| CPU running | **13.8** | 10.5 |
| Charger chip | 6.5 | 6.5 |
| Optical chip without its LEDs | 1.5 | 3.9 |
| Advertising, radio only | **9.8** | 1.9 |
| Chip asleep | 3.9 | 3.9 |
| Regulator | 3.0 | 3.0 |
| Proximity light | 0.7 | 2.1 |
| I2C pull-ups | 1.9 | 1.9 |
| CPU waiting, wake-ups | 3.3 | 1.6 |
| Accelerometer | 5.1 | 1.2 |
| Red and infrared light | 3.1 | 0 (our main does not use it) |
| Self-discharge, flash, link | about 0.7 | 1.0 |

Our main spends on light what it saves everywhere else. Its light follows key 1 (340 minutes a day): the day gave 348, so whatever the
evening does not use, the night does.

## Other days

Our main at `2b9579c`, with 62 µA for the reference day; not run again.

| | Stock | Our main |
|---|---|---|
| No phone for 24 h | 56.9 µA, 9.2 days | 58.1 µA, 9.0 days |
| A workout hour (for an hour at the desk) | 57.8 µA, 9.1 days | 66.2 µA, 7.9 days |
| In a drawer | 30.6 µA, 17 days | 20.6 µA, 25 days |
| Left in the rescue | - | **about 520 µA, 1 day** |
| A phone that never lets go | 176 µA, 3.0 days | **452 µA, 1.2 days** |
| Charged for an hour at lunch | not run | 63.7 µA, 8.2 days (`b379f82`) |

- **Rescue:** it never sleeps (`RESCUE.md`). 96 % of the figure is the assumed 0.5 mA of a waiting CPU: 0.3 to 1.9 days.
- **Phone that never lets go:** the ring hangs up after 20 s without traffic; this phone connects again at once, at 15 ms, the interval our app
  asks for. Stock's phone uses 48.75 ms, so the two columns do not compare. The app must not reconnect without a reason.

## What the meter found

**The LED fault, repaired in `2b9579c`.** At `b379f82` the ring turned its LED up while it was off the finger (code `40` to `7F`) and left it there. The
same day cost **76.7 µA, 6.8 days**: over the goal. The repair is worth 14.7 µA. `emu/test_power.py` would fail on the old firmware.

**Built since:**

| | Reference day |
|---|---|
| before | 62.0 µA, 8.5 days |
| the tape made to fit a day; of it 340 minutes of light instead of 450 do nearly all | 54.9 µA, 9.6 days |
| advertising every 5 s between syncs | 50.9 µA, 10.3 days. The price, a phone that takes longer to find the ring: `MAIN.md` section 4 |

**Cheap savings, not built:**

| | Saves | How it was sized |
|---|---|---|
| 1. Let the CPU sleep (`wfi`) during I2C transfers instead of polling | **about 6.5 µA** | 190 of the 251 µAh of running CPU are spent waiting for the bus, 7.9 µA; waiting costs a sixth. The interrupts take a little of it back. Depends on the assumed 3 mA and 0.5 mA |
| 2. Proximity light once a second instead of 5 times | **about 1.7 µA** | four fifths of 2.1 µA. Whether the chip can do it beside the green light is not known |

**Why 1 is not built:** the transfers take 0.1 to 4 ms and the tick is 10 ms, so only an interrupt can end the wait, and `ringemu.py` does not let one through: it stops at any I2C interrupt mask other than 0,
and takes a `wfi` in a task for running CPU. A missed interrupt, the danger of this change, would not show, nor would the saving. First the emulator has to model both.

Not cheap, but the strongest lever: **key 1**. A minute of light costs about 1.4 µAh, so 100 minutes less a day saves 6 µA and loses that much of the night's beats.

## Against NF3

NF3 said 62 µA for "rich, gated" and 102 for stock. Compared with our main at `2b9579c`.

- **Ours, 62: the same number, by chance.** NF3's figure has a workout hour (7.3) and blood oxygen (1.8), which the reference day has not; like for like NF3 says 53, and we are
  9 above it. More light at night (315 minutes, not 240) and the I2C waiting go up, the accelerometer takes 4 less.
- **Stock, 57 instead of 102.** The housekeeping tick does not wake a sleeping chip (NF3: 8.1); 24 syncs, not 288 (NF3: 20.0, and at 6 mC a sync, far more than
  a sync takes here); less charge for light and blood oxygen (9.1 with proximity and front end, not 23.6); the accelerometer is an LIS2DW12.
- **The still hour agrees** once the timer ticks and the old accelerometer figure are taken out of NF3: 31.7 against 30.6 µA. An idle link agrees within 20 %.
- **Charger chip:** 6.5 or 14.5 µA depends on the board over-temperature bit (register `07` bit 7), not on "NTC". The watchdog runs on battery only with `05` bit 7 set, so
  a reset chip takes 14.5 µA, not 22.5.
- The night NF3 found at about 175 µA on `ca0003` is still unexplained.

## What a ring has to measure first

By how far the answer for our main (at `2b9579c`) moves, µA, when one coefficient goes to the ends of its band:

| | Down / up | How |
|---|---|---|
| 1. Green LED charge per sample, and the code real fingers need | -8.8 / +17.6 | continuous light against none, same voltage range (NF3 7, test c) |
| 2. CPU current while running | -5.9 / +11.9 | a build that stays awake for a counted time |
| 3. Regulator and everything always on | -2.5 / +7.0 | everything off, advertising at 5 s, for a day |
| 4. Optical chip without its LEDs | -3.1 / +3.1 | with 1, at the lowest LED code |
| 5. Cost of a wake-up | -1.0 / +3.9 | advertising at 1 s against 5 s |
| 6. Proximity LED | -1.4 / +2.8 | with 1 |

Until 1 is known, "7 days" stands on a datasheet's typical 80 µA. The LED code here follows the emulator's made-up skin (level 26,000 at code `40`): darker skin or a loose fit
raises it, and code `7F` costs twice as much.
