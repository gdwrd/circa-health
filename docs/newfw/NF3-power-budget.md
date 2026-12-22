# NF3: power budget for a new R09 firmware

Research, 2026-12-22. No ring was contacted, nothing was flashed.
Marks: **[DS]** datasheet, **[M]** measured by someone, **[our]** our docs or a run of our emulator, **[E]** estimate with the arithmetic shown.
"µA" is current drawn from the cell, averaged over 24 h. 1 µA for a day = 0.024 mAh.

## 1. Findings

1. **Allowance.** The cell is 14 mAh; we plan on 12.6 mAh of it. 7 days = **1.80 mAh/day (75 µA)**, 10 days = 1.26 (52 µA), 14 days = 0.90 (37 µA).
2. **7+ days is reachable, but not with everything on.** All data on all the time (profile C) models at 5.5 days. The same signals with gates (C2) model at 8.4 days, a lean profile (B) at 12.9.
3. **The floor is about 27 µA** (chip asleep, charger chip, regulator, accelerometer, advertising every 2 s). That alone takes 0.65 mAh/day, a third of the 7-day allowance.
4. **Continuous light at night is the biggest item in C**: 31 of 95 µA. The LED current for a real finger is the biggest unknown. The optical chip's datasheet says 80 µA in heart-rate mode; at twice that, C2 falls to 6.2 days.
5. **How we read the sensors matters as much as the light.** Stock wakes the CPU five times a second during a measurement and moves about 110 bytes each time. That models at 84 µA on top of the 80 µA of light. Reading every 1.2 s models at 14 µA.
6. **An open phone connection is the quickest way to lose the ring.** At the 48.75 ms interval our phone chose, an idle link models at 134 µA, more than all of profile C.
7. **The ring's battery percentage is not a fuel gauge.** Its table puts 80 % and 70 % only 19 mV apart. The "2 % an hour" scare on `ca0003` is at least partly that. Log millivolts.

| | A stock-like | B lean | C rich, always on | C2 rich, gated |
|---|---|---|---|---|
| Average | 102 µA | 41 µA | 95 µA | 62 µA |
| Per day | 2.45 mAh | 0.98 mAh | 2.28 mAh | 1.49 mAh |
| **Days, 14 mAh cell** | **5.1** | **12.9** | **5.5** | **8.4** |
| Days, 18 mAh cell (if ours is a large size) | 6.6 | 16.6 | 7.1 | 10.8 |

The model is ±40 % until checked on the ring (section 7). The order of the profiles is safer than the days.

## 2. The cell

| Quantity | Value | Source |
|---|---|---|
| Capacity | 14 mAh, 3.7 V, printed on the cell | [our] `emu/R09-hardware.md` 3.7 (FCC photo) |
| Capacity in a shop listing | 15 mAh (sizes 7-9), 18 mAh (sizes 10-13) | seller's claim, https://supplierdirect.co.nz/products/colmi-r09-smart-ring-health-sleep-tracker-with-body-temperature-monitor-for-android-ios |
| Claimed life | 7-10 days | same page; not a measurement |
| Reported life | about 4 days, against a claim of 5-7 | [M] one owner who logs charges, COLMI model not stated in what was read, https://www.spokenlikeageek.com/2025/01/21/colmi-smart-ring/ |
| Stock 0 % / 100 % | 3150 mV / 4080 mV | [our] `docs/FIRMWARE-SIGNALS.md` |
| Charger's own cut-off | 2.76 V default | [DS] MP2662 p. 20 |
| Stock charge settings | 4.245 V, 16 mA, stop at 1 mA, no watchdog, NTC function off | [our] register writes `04=AE 02=01 03=90 05=1A 06=40` in an emulator run, decoded with the MP2662 register map pp. 26-29 |
| Usable share we plan on | 90 % = 12.6 mAh | [E] about 5 % below a 3.5-3.6 V stop, 5 % ageing |
| Self-discharge | 0.6 µA used (3 %/month) [E]; a seller of very small cells states under 10 %/month = 1.9 µA | https://www.powerstream.com/wp/ultra-light/ ; at 10 % C2 loses 0.1 day |

- The optical chip needs 3.0-3.6 V [DS VC30F p. 4], and green LEDs of this kind drop up to 3.2 V at 20 mA [DS VC31B guide, LED table]. **Stop light measurements near 3.5 V** and keep the last few percent for the clock, the radio and an update.
- 4.245 V is above the usual 4.20 V. Going to 4.20 V would cost roughly 5 % of capacity [E] and wear the cell less. The cell's rating is not known; decide deliberately.
- The RTL8762E and the optical chip both stop at 3.6 V, so a regulator sits between them and the cell. It has not been identified; 3 µA is assumed [E]. With a linear regulator, datasheet µA at 3 V are cell µA one for one.

**Charger chip (MP2662), on battery** [DS p. 7]: 6.5 µA typical, 7.5 max with the NTC function off; 14.5 µA with it on; 22.5 µA with the watchdog too; 0.35 µA max in shipping mode. The power-up default has the NTC function on. Stock turns it and the watchdog off. **The new firmware must repeat those writes after every charger reset**, or it loses 8-16 µA (up to 1.7 days in C2).

## 3. The chip

RTL8762EMF datasheet Rev 0.91 (the nearest public one to our ESF), tables 26 and 27, p. 46, at 3 V:
https://mt-system.ru/upload/iblock/166/fgtq9qp6kdwfaxnqw6uwab4btu5szasg.pdf

| State | Current | |
|---|---|---|
| Power down, wake by pin only | 1.9 µA | [DS] |
| DLPS: RAM kept, 32 kHz RC on, wake by pin or timer | 3.9 µA | [DS] |
| Receive | 5.3 mA | [DS] |
| Transmit at -20 / 0 / +4 / +7.5 dBm | 4.1 / 5.9 / 6.8 / 13.1 mA | [DS] |
| Advertising every 1 s, 23 bytes, 0 dBm, average | 16.5 µA | [DS] |
| CPU at 40 MHz, radio off | not published; 3 mA used | [E]; 6 mA in the sensitivity table |
| CPU at lower clocks | not published | with sleep between jobs, finishing fast is normally cheaper |
| Wake-up time from DLPS | not published | the charge below includes it |

**One advertising event** [E from DS]: (16.5 - 3.9) µA × 1 s = **12.6 µC**. The radio part is 3 × (39 bytes × 8 µs × 5.9 mA + 0.2 ms × 5.3 mA) = 8.7 µC. So one wake-up, radio start included, costs about **3.9 µC**, equal to the chip sleeping for one second. This is the price of every timer tick.

| Advertising interval (31 bytes, 0 dBm) | Added current | mAh/day |
|---|---|---|
| 0.5 s | 27 µA | 0.66 |
| 1 s (stock) | 13.7 µA | 0.33 |
| 2 s | 6.9 µA | 0.16 |
| 5 s | 2.7 µA | 0.07 |

Phones that scan actively also pull a scan response each time. That is not included.

**One connection event** [E]: wake 3.9 µC + receive window + 80 µs transmit + about 0.3 ms of ramps and gaps at 5 mA. The receive window grows with the time since the last event, because the chip sleeps on an RC oscillator (550 ppm assumed for both sides).

| Interval, latency | Per event | Average | mAh/day |
|---|---|---|---|
| 7.5 ms, 0 | 6.4 µC | 854 µA | 20.5 |
| 48.75 ms, 0 (what our phone chose, [our]) | 6.5 µC | 134 µA | 3.2 |
| 100 ms, 0 | 6.7 µC | 67 µA | 1.6 |
| 1 s, 0 | 9.3 µC | 9.3 µA | 0.22 |
| 100 ms, 9 (1 s effective) | 9.3 µC | 9.3 µA | 0.22 |
| 1 s, 3 | 18 µC | 4.5 µA | 0.11 |

Cross-check [M], other chips: TI measured 3.62 mA × 2.43 ms = 8.8 µC per event and 9.7 µA at 1 s (https://www.ti.com/lit/pdf/swra478, p. 23). Silicon Labs measured 228 µA at 30 ms and 25 µA at 950 ms (https://docs.silabs.com/bluetooth/9.1.0/bluetooth-fundamentals-system-performance/current-consumption).

**Bulk data is cheap; open time is not** [E]. A 244-byte packet on 1M: 2.1 ms × 5.9 mA + the acknowledgement = about 15 µC; on 2M, about 9 µC. A full day of raw 25 Hz motion at 3 bytes a sample (6.5 MB) would be 27,000 packets = 0.11 mAh. So transfer in a burst at a short interval, then **the ring disconnects itself**.

TX power: going from 0 to +4 dBm adds 3 × 0.38 ms × 0.9 mA = 1 µC per advertisement (0.5 µA at 2 s). +7.5 dBm adds 8 µC. Use 0 or +4, never +7.5.

### 3.1 Entering DLPS from the app

From `dlps.h`, `rtl876x_io_dlps.c`, `board.h` and `main.c` in https://github.com/atc1441/ATC_RTL_BLE_OEPL (commit `6b3b782c`, 8762ESL tree):

1. `lps_mode_set(PLATFORM_DLPS_PFM)` = `btmac_pm_set_power_mode(BTMAC_DEEP_SLEEP)` + `platform_pm_set_power_mode(2)`. Stock makes the same two calls [our, `docs/FIRMWARE.md`]. From then on the idle task sleeps by itself when the OS, the radio and every check callback agree.
2. `dlps_check_cb_reg(fn)`: return false to stay awake, for example during an I2C transfer.
3. `DLPS_IORegister()` plus `DLPS_IORegUserDlpsEnterCb` / `ExitCb`: saves peripheral registers. Set `USE_GPIO_DLPS`, `USE_I2C0_DLPS`, `USE_ADC_DLPS` in `board.h` for what is used.
4. In the enter callback put pads in `PAD_SW_MODE` with a defined pull; restore `PAD_PINMUX_MODE` in the exit callback.
5. `System_WakeUpPinEnable(pin, polarity, debounce)` for the accelerometer, optical and charger interrupt pads. The wake-up is by **level**.

What keeps such a device awake, or makes it leak:

| Mistake | Effect |
|---|---|
| A timer tick every 1-2 s "for housekeeping" | 5.3 µA per tick a second |
| `power_manager_suspend_all` without the matching resume; a check callback that never returns true | awake for good: about 3 mA, a flat cell in 4 h |
| A wake-up pad already at its active level when going to sleep (interrupt not cleared) | endless wake-ups |
| I2C pads left in pinmux mode, or pulled low against the bus pull-ups | 3.3 V / 4.7 kΩ = 0.7 mA per line held low |
| ADC block left on, log UART active, SWD pads floating | not published; the SDK's own enter code handles each, so keep it |
| PWM or hardware timers | their clock stops in DLPS: use the RTC or OS timers |
| Pending log text, advertising or link state not idle | refused; `platform_pm_get_error_code()` and `btmac_pm_get_error_code()` name the reason |

`platform_pm_get_statistics()` returns the wake-up count and the last sleep and wake clocks. That lets us measure duty cycle on the ring itself (section 7).

## 4. The sensors

| Part | State | Current | Source |
|---|---|---|---|
| VC30F | heart rate, 25 Hz, LED included | 80 µA typical | [DS] VC30F v1.0.3 p. 4 |
| | SpO2, 25 Hz, LEDs included | 500 µA typical | same |
| | not worn, 1 Hz check | about 10 µA | same |
| | sleep | about 0.4 µA | same |
| | LED drive range | 1.25-160 mA | same |
| VC31B (older sibling) | 25 Hz, LED included, **unworn** | 25 µA | [DS] VC31B guide p. 1 |
| Bangle.js 2 watch (VC31 / VC31B) | whole extra cost of heart rate, CPU included | 700 µA | [M] https://www.espruino.com/Bangle.js2 |
| Research ring, 22 mAh | LEDs 179, readout 157, radio 201, accelerometer 21, total 594 µA; 4 channels at 100 Hz, streaming | [M] | https://pmc.ncbi.nlm.nih.gov/articles/PMC12567997/ table 3 |
| LIS2DH12 | low-power 1 / 10 / 25 / 50 Hz | 2 / 3 / 4 / 6 µA | [DS] table 12, https://cdn.sparkfun.com/assets/a/e/e/3/9/lis2dh12_datasheet.pdf |
| | normal (10-bit) 1 / 10 / 25 / 50 Hz | 2 / 4 / 6 / 11 µA | same |
| SC7A20H (likely clone) | 25 Hz: low-power 3.4, normal 5.6; 100 Hz: 10, 18.8 µA; power-down 0.5 µA | [DS] v1.1, text order of a garbled PDF table | https://www.unikeyic.com/media/datasheet/202511/59f66cd3197e2534279e18eca6a9f806.pdf |
| I2C pull-ups | while a line is low | 0.7 mA (4.7 kΩ at 3.3 V; value on the board not known) | [E] |

**Is 80 µA believable?** [E] One green pulse of 40 mA for 70 µs, 25 times a second, is 40 mA × 70 µs × 25 = 70 µA. The research ring used 70 µs pulses and only 2 mA of green, because its photodiodes were better placed. LED current adapts to skin and fit, so a real finger may need less or several times more. **This is the number to measure first.**

**Reading costs** [E, 400 kHz bus, 22.5 µs a byte, 3.7 mA]:

| Job | Charge | Average while running |
|---|---|---|
| Accelerometer, 25 Hz, stock normal mode, FIFO read every 1.2 s, plus features | 21 µC per read | 17.6 µA |
| Light, read every 1.2 s (96 of the 128 FIFO bytes) plus beat detection | 17 µC per read | 14 µA |
| Light, the stock way: every 200 ms, about 110 bytes, 300 kHz | 17 µC per read | 84 µA |

- Continuous accelerometer features cost three times the accelerometer itself. The bus is the reason. Low-power 8-bit mode does not shorten the read (six bytes a sample either way).
- Stock runs the bus at 300 kHz ([our], emulator: `IC_FS_SCL_HCNT/LCNT` = 52 / 69, matched to the SDK formula). The accelerometer allows 400 kHz and the optical chip 1 MHz.
- Whether the optical chip can hold its interrupt for more than 5 samples is not known from its datasheet. If not, read on a timer.

## 5. What stock does today

| Item | Value | Source |
|---|---|---|
| Advertising | every **1000 ms**, connectable, 3 channels, 31 + 31 bytes; the same after a disconnect | [our] emulator with the ring's own Bluetooth stack |
| Connection parameters | none requested in a 26 s emulated link; the phone keeps its choice (48.75 ms seen) | [our] same run; `docs/FIRMWARE-SIGNALS.md` |
| Sleep | uses DLPS, also between I2C transfers during a measurement | [our] `docs/FIRMWARE.md` |
| Light, worn | HR 15 s every 5 min, 52-61 s on the half hours, SpO2 66 s an hour: 2.2 h/day | [our] `docs/FIRMWARE-SIGNALS.md` 2.1 |
| Light, unworn | HR still starts 288 times a day for 4-14 s | same |
| Accelerometer | 25 Hz always on (`0x20=0x37`); FIFO read 1.5 times a second while moving, 4-6 times a minute when still | same |
| Housekeeping | a second tick, a 2 s watchdog tick, battery 10 ADC reads a minute | [our] `docs/FIRMWARE.md`, `emu/R09-optical.md` |

**Real drain seen on our R09** (local ledger; percent only, so rough):

| Period | Percent | If percent = charge | Through a generic Li-ion curve |
|---|---|---|---|
| 58 h from a full charge: stock, then `ca0001`; HR on, HRV / stress / SpO2 off; one night worn, one day by the PC | 100 → 80 | 48 µA | **58-95 µA** (the higher figure counts the charge above 4080 mV, which stock shows as 100 %) |
| 7.1 h on `ca0003`, everything on, sync every 5 min | 80 → 66 | 277 µA | **about 175 µA** |

- Stock table: 100 % 4080, 90 % 3986, 80 % 3877, 70 % 3858, 60 % 3823, 50 % 3798, 40 % 3765, 30 % 3731, 20 % 3701, 10 % 3581, 0 % 3150 mV ([our], read from the image at `0x844E98`). On a generic LiPo rest-voltage table 80 → 70 % is about 4 % of the charge, and 90 → 80 % about 15 %. That generic table is from memory; no source was found that confirms all its points.
- The model gives 87 µA for "HR only, sync every 5 min" and 102 µA with everything on. The first fits the 58 h. **The second does not explain 175 µA**. Candidates: a higher LED current on this finger, failed connection attempts that night, the motion log's extra wake-ups, or the coarse percentage. One night in millivolts would settle it.

## 6. The budget

Assumptions per profile:

| | A stock-like | B lean | C rich, always on | C2 rich, gated |
|---|---|---|---|---|
| Advertising | 1 s | 2 s | 2 s | 2 s |
| Accelerometer data read | 16 h/day | 5 h (moving only) | 24 h | 8 h (moving, plus turns in bed) |
| Heart rate by day | 2.2 h/day of light in all | 30 s every 15 min | 30 s every 5 min | 30 s every 10 min |
| Night (8 h) | the same schedule | 60 s every 5 min | continuous | half the time (2.5 of every 5 min) |
| Workout, 1 h, LED at double | no | no | continuous | continuous |
| SpO2 | 66 s an hour | none | 12 min a night | 5 min a night |
| Syncs of about 15 s | 288 | 24 | 24 | 24 |

A sync is taken as 6 mC (15 s at 0.4 mA) [E].

Average current, µA:

| Subsystem | A | B | C | C2 |
|---|---|---|---|---|
| Chip asleep 3.9, charger 6.5, regulator 3, self-discharge 0.6, optical chip asleep 0.4 | 14.4 | 14.4 | 14.4 | 14.4 |
| Advertising | 13.7 | 6.9 | 6.9 | 6.9 |
| Accelerometer chip | 5.6 | 5.6 | 5.6 | 5.6 |
| Accelerometer reading and features | 16.5 | 3.7 | 17.6 | 5.9 |
| Light, day | 8.0 | 2.1 | 5.9 | 2.9 |
| Light, night | 4.0 | 6.3 | 31.4 | 15.7 |
| Light, workout | 0 | 0 | 7.3 | 7.3 |
| SpO2 | 11.6 | 0 | 4.4 | 1.8 |
| Sync | 20.0 | 1.7 | 1.7 | 1.7 |
| Timer ticks | 8.1 | 0.1 | 0.1 | 0.1 |
| **Total** | **102** | **41** | **95** | **62** |

**Which fits:** 7 days: B and C2. 10 days: B. 14 days: none; B needs 5 s advertising to get there (14.4 days).

Temperature comes free with any heart-rate reading, as the optical chip reports both in one frame [our].

### 6.1 Sensitivity

Change in µA and the resulting days:

| Knob | B (12.9 d) | C (5.5 d) | C2 (8.4 d) |
|---|---|---|---|
| Light current × 2 | +7, 11.0 d | +38, 3.9 d | +23, **6.2 d** |
| Light current × 4 | +21, 8.5 d | +115, 2.5 d | +68, 4.0 d |
| Light current × 0.5 | -4, 14.1 d | -19, 6.9 d | -11, 10.3 d |
| CPU 6 mA instead of 3 | +3, 11.9 d | +16, 4.7 d | +6, 7.7 d |
| Both light × 2 and CPU 6 mA | +11, 10.3 d | +55, 3.5 d | +29, 5.8 d |
| Night light continuous | +25, 8.0 d | 0 | +16, 6.7 d |
| Night light a quarter of the time | +2, 12.4 d | -24, 7.3 d | -8, 9.7 d |
| Day light 30 s every minute | +27, 7.7 d | +24, 4.4 d | +27, 5.9 d |
| Optical FIFO read every 200 ms, as stock | +5, 11.5 d | +25, 4.4 d | +13, 6.9 d |
| Accelerometer features 24 h at 25 Hz | +14, 9.6 d | 0 | +12, 7.1 d |
| The same at 50 Hz | +35, 6.9 d | +21, 4.5 d | +33, 5.5 d |
| SpO2 one hour a night | +22, 8.4 d | +17, 4.7 d | +20, 6.4 d |
| Workout 1 h, light at double | +7, 11.0 d | in | in |
| Advertising 1 s / 5 s | +7 / -4 | +7 / -4 | +7 / -4 (7.6 / 9.0 d) |
| Sync every 5 min | +18, 8.9 d | +18, 4.6 d | +18, 6.5 d |
| Phone link held open, 48.75 ms | +134, 3.0 d | +134, 2.3 d | +134, 2.7 d |
| A 1 s timer tick | +5, 11.4 d | +5, 5.2 d | +5, 7.8 d |
| Charger left at its power-up defaults | +16, 9.3 d | +16, 4.7 d | +16, 6.7 d |
| CPU awake 1 % too long | +30, 7.4 d | +30, 4.2 d | +30, 5.7 d |

## 7. Policy, and how to check it

| Rule | Expected saving |
|---|---|
| Ring ends the connection when the transfer is done, or after 10 s idle; asks for latency if it must stay | up to 134 µA |
| Read the optical FIFO every 1.2 s, not every 200 ms | 25 µA in C, 13 in C2 |
| Sync in hourly bursts, not every 5 min (app change) | 18 µA |
| Night light half the time, in 2.5 min windows, placed by stillness; more only when the battery allows | 16 µA against continuous |
| Accelerometer asleep on its own motion interrupt; stream only while moving | 12 µA against 24 h |
| Write the charger's NTC and watchdog bits off at boot, check them hourly | 8-16 µA |
| Advertise at 2 s; 5 s after 30 min with no connection or at night; 1 s for one minute after leaving the charger | 7 µA for 1 → 2 s, 4 more at 5 s |
| No periodic tick faster than one a minute; the watchdog is fed on wake-ups and paused in DLPS | 5-8 µA |
| Day heart rate only after 10 s of stillness; stop as soon as the value is good (often 10-15 s, not 30) | 1-3 µA, and better data |
| Off the finger: stop all light, one check a minute only if the ring has moved | whole ring at about 23 µA, 3 weeks on a shelf |
| On the charger: no light, no motion stream; sync and housekeeping there | nothing from the budget, faster charge |
| Workout light at the end of a hard limit (say 90 min), then drop to 30 s a minute | caps a 7 µA/h item |

**Make the night adaptive.** The firmware knows its own voltage and its own light seconds. Give it a daily light allowance (about 0.6 mAh in C2) and let the night duty move between 25 % and 100 %. Then a wrong LED figure costs data density, not days. This is what turns the 7 days from a hope into a rule.

**Measuring without opening the ring:**

1. **Count, on the ring.** Keep daily counters: wake-ups, awake milliseconds, light seconds per mode with the LED setting, FIFO reads, advertising and connection events, connected seconds. Send them with the sync. Every model term then has a measured count; only the current per count stays unknown. `platform_pm_get_statistics()` gives the sleep part.
2. **Voltage slope.** Store battery mV each 10 min, averaged over 10+ reads, taken at least 1 s after any light or radio activity. Middle-range slope is about 1-4 mV per percent of charge [E], so aim for runs that use at least 25 % (two days at 75 µA). Ignore the first 12 h after charging, while the voltage relaxes.
3. **A/B at the same voltage.** Compare two settings over the same voltage window, for example 4.00 → 3.85 V. The curve cancels out and the ratio of times is the ratio of currents. Three pairs give the whole model: (a) everything off, advertising 5 s against 1 s; (b) the same, with the accelerometer streaming; (c) continuous light at 25 Hz.
4. **Charge put back.** At 16 mA constant current, log the time from "charging" to "done" (MP2662 register `0x08` bits 4..3) and the voltage every 30 s. Time × 16 mA plus the tail estimates the mAh used since the last full charge. Absolute error is maybe 10-15 % [E] (current tolerance, the ring's own load); repeated runs compare better.
5. **Now, on the existing builds:** one worn night with the battery in mV is worth more than any further reading. `docs/FIRMWARE-SIGNALS.md` lists it as B7.

## 8. Open questions

| Question | What settles it |
|---|---|
| Light current on this user's finger | test (c) above; or the LED setting read from the optical chip once its register map is known |
| CPU current at 40 MHz, wake-up time from DLPS | awake counter + test (a); Realtek's Bee3 power notes were not found in public |
| Can the optical chip interrupt every 30 samples, and does its clock check need every interrupt | the optical research (register map); otherwise a timer |
| Regulator part and its idle current | test (a); the board photo does not resolve it |
| Which accelerometer it is (LIS2DH12 or SC7A20) | read register `0x0F`; the current differs little |
| Cell size in our ring (14 or 18 mAh) | ring size; charge put back |
| Why `ca0003` drained faster than the model | one night in mV with connection counts |
| Is the 32 kHz RC good enough for 1 s sleeps in a link | connection drops at latency 9 on the ring |

## 9. Recommendation

1. Build **C2** as the default and treat 1.80 mAh/day as a hard limit the firmware enforces through the night light duty. B is the automatic fallback below about 20 %.
2. Decide these three first, as the rest depends on them: gated light with an adaptive night; batch reading of both FIFOs at 1.2 s; the ring closes its own connections, with hourly sync in the app.
3. Ship the counters and mV logging in the **first** build, before any algorithm. Run tests (a) to (c), correct the constants in the appendix, and only then fix the night duty.
4. Do not promise continuous beat-to-beat data all night plus 7 days until the light current is measured. At the datasheet's 80 µA, C2 with a continuous night is 6.7 days; at half that current it fits.

## Sources used and not found

Local PDFs in `emu/sdk-ref/r09/` (URLs in `emu/R09-hardware.md` section 9): RTL8762EMF Rev 0.91, VC30F v1.0.3, VC31B guide, MP2662 Rev 1.01. Web pages as linked above.
Not found: a Realtek power application note for the Bee3 family, a VC30F register map or current-against-LED table, any per-day measurement of an R09 by others, an R09 teardown.

## Appendix: the model

`python budget.py` prints the tables above. The `assert` checks the advertising formula against the datasheet's 16.5 µA.

```python
"""Ring power budget. Currents in uA, charge in uC (= mA x ms), time in s. 1 uA for a day = 0.024 mAh."""
from copy import deepcopy

CELL_MAH, USABLE = 14.0, 0.90        # cell marking; share left after the low-voltage stop and some ageing

HW = dict(dlps=3.9, charger=6.5, accel=5.6, ldo=3.0, selfdis=0.6,   # always-on uA
          rx=5.3, tx=5.9, cpu=3.0, i2c=3.7,                         # mA; cpu is an estimate, i2c = cpu + pull-ups
          wake=3.9, byte_ms=0.0225,                                 # uC a wake-up; ms a byte at 400 kHz
          hr=80.0, spo2=500.0, off=0.4)                             # VC30F uA incl. LED

def adv_uC(h, payload=31):           # 3 channels: preamble 1 + access 4 + header 2 + address 6 + CRC 3 = 16 bytes
    return h["wake"] + 3 * ((16 + payload) * 0.008 * h["tx"] + 0.2 * h["rx"])

def conn_uC(h, interval, latency=0, ppm=550):    # empty packets; window widening for the RC sleep clock
    eff = interval * (1 + latency)
    listen = ppm * 1e-6 * eff * 1000 + 0.016 + 0.08
    return h["wake"] + listen * h["rx"] + 0.08 * h["tx"] + 0.3 * 5.0, eff

def day(p, h=HW):
    wake, b = h["wake"], p.get("byte_ms", h["byte_ms"]) * h["i2c"]
    D = 86400
    ua = {}
    ua["chip, charger, regulator, self-discharge"] = h["dlps"] + h["charger"] + h["ldo"] + h["selfdis"] + h["off"]
    ua["advertising"] = adv_uC(h) / p["adv_s"]
    ua["accelerometer chip"] = h["accel"]
    ua["accelerometer reading + features"] = p["acc_h"] * 3600 / D * (
        wake / p["acc_batch_s"] + (p["acc_hz"] * 6 + 5 / p["acc_batch_s"]) * b + p["acc_hz"] * 0.02 * h["cpu"])
    ppg_mcu = (wake + (16 * p["ppg_batch_s"] / 0.2 + p["ppg_over"]) * b) / p["ppg_batch_s"] + 1.0 * h["cpu"]
    for name in ("hr_day", "hr_night", "workout"):
        s, gain = p[name]
        ua["PPG " + name] = s / D * (h["hr"] * gain + ppg_mcu)
    ua["PPG SpO2"] = p["spo2_s"] / D * (h["spo2"] + ppg_mcu * 1.6)
    ua["sync"] = p["syncs"] * p["sync_uC"] / D
    ua["housekeeping wake-ups"] = p["ticks"] * (wake + 0.5 * h["cpu"])
    return ua

def total(p, h=HW): return sum(day(p, h).values())
def days(ua): return CELL_MAH * USABLE * 1000 / 24 / ua

STOCK = dict(adv_s=1.0, acc_h=16, acc_hz=25, acc_batch_s=0.67, ppg_batch_s=0.2, ppg_over=95,
             hr_day=(4208, 1), hr_night=(2104, 1), workout=(0, 1), spo2_s=1584, syncs=288, sync_uC=6000, ticks=1.5, byte_ms=0.030)   # stock: 300 kHz bus
LEAN = dict(adv_s=2.0, acc_h=5, acc_hz=25, acc_batch_s=1.2, ppg_batch_s=1.2, ppg_over=20,
            hr_day=(16 * 4 * 30, 1), hr_night=(8 * 12 * 60, 1), workout=(0, 1), spo2_s=0, syncs=24, sync_uC=6000, ticks=1 / 60)
RICH = dict(adv_s=2.0, acc_h=24, acc_hz=25, acc_batch_s=1.2, ppg_batch_s=1.2, ppg_over=20,
            hr_day=(15 * 12 * 30, 1), hr_night=(8 * 3600, 1), workout=(3600, 2), spo2_s=720, syncs=24, sync_uC=6000, ticks=1 / 60)
GATED = {**RICH, "acc_h": 8, "hr_day": (15 * 6 * 30, 1), "hr_night": (8 * 1800, 1), "spo2_s": 300}

if __name__ == "__main__":
    P = {"A stock-like": STOCK, "B lean": LEAN, "C rich": RICH, "C2 rich, gated": GATED}
    t = {k: day(p) for k, p in P.items()}
    for row in t["C rich"]: print("| %s | %s |" % (row, " | ".join("%.1f" % t[k][row] for k in P)))
    print("uA ", {k: round(total(p), 1) for k, p in P.items()})
    print("mAh", {k: round(total(p) * .024, 2) for k, p in P.items()})
    print("days", {k: round(days(total(p)), 1) for k, p in P.items()})
    for d in (7, 10, 14): print(d, "days:", round(CELL_MAH * USABLE / d, 2), "mAh/day", round(CELL_MAH * USABLE * 1000 / 24 / d, 1), "uA")
    print("adv uC", round(adv_uC(HW), 1), "adv 23 B", round(adv_uC(HW, 23), 1), "-> 1 s total", round(adv_uC(HW, 23) + 3.9, 1))
    assert abs(adv_uC(HW, 23) + 3.9 - 16.5) < 1.5            # the datasheet's own advertising figure
    for i, l in ((.0075, 0), (.030, 0), (.04875, 0), (.1, 0), (.5, 0), (1, 0), (.1, 9), (.5, 3), (1, 3)):
        q, e = conn_uC(HW, i, l); print("conn", i, l, "%.1f uC %.1f uA %.2f mAh/day" % (q, q / e, q / e * .024))
    base = {k: total(p) for k, p in P.items()}
    def s(name, hw=None, **kw):
        print("| %s | %s |" % (name, " | ".join("%+.1f uA, %.1f d" % (total({**P[k], **kw}, {**HW, **(hw or {})}) - base[k],
              days(total({**P[k], **kw}, {**HW, **(hw or {})}))) for k in ("B lean", "C rich", "C2 rich, gated"))))
    s("LED/PPG 2x", dict(hr=160.)); s("LED/PPG 4x", dict(hr=320.)); s("LED/PPG 0.5x", dict(hr=40.))
    s("PPG read 200 ms", ppg_batch_s=.2, ppg_over=95); s("adv 0.5", adv_s=.5); s("adv 1", adv_s=1.); s("adv 5", adv_s=5.)
    s("sync 5min", syncs=288); s("sync 4/day", syncs=4); s("tick 1s", ticks=1.); s("cpu 6 mA", dict(cpu=6., i2c=6.7))
    s("charger default", dict(charger=22.5)); s("acc 24h", acc_h=24); s("acc 50Hz 24 h", dict(accel=9.), acc_h=24, acc_hz=50, acc_batch_s=.6)
    s("night full", hr_night=(28800, 1)); s("night 1/4", hr_night=(7200, 1)); s("workout 1h", workout=(3600, 2)); s("workout none", workout=(0, 2))
    s("spo2 0", spo2_s=0); s("spo2 1 h", spo2_s=3600); s("link held 48.75 ms", dict(ldo=3 + conn_uC(HW, .04875)[0] / .04875))
    s("CPU awake 1 %", dict(ldo=33.))
    s("pess", dict(hr=160.,cpu=6.,i2c=6.7)); s("bus 1 MHz", dict(byte_ms=.009)); s("hr day 1/min", hr_day=(15*60*30,1)); s("hr day 0", hr_day=(0,1)); s("LIS2DH12 normal", dict(accel=6.)); s("self 10%/mo", dict(selfdis=1.9))
```
