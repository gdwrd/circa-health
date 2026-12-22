# NF4: what the ring records, how it stores it, how it sends it

Research and design for a firmware written from scratch for the Colmi R09 (2026-12-22). Nothing here is built, and nothing was sent to a ring.

Marks on claims:

| Mark | Meaning |
|---|---|
| **[D: file]** | from our own docs or code |
| **[L: link]** | from a paper or a vendor page. ¹ = seen only as a search summary, the page itself was not opened |
| **[M]** | measured for this report on the files in `recordings/` (one person; motion and light both from the **RY02**, not the R09) |
| **[J]** | my design judgement or arithmetic |

## 0. Findings that shape the plan

1. **The ring should send beats, not heart rate.** An integer-only beat detector found the same clean beats as our float method, 1 to 5 ms apart. Dropping the 6 lowest bits of the signal changed nothing. **[M]** Section 2.2.
2. **Green light may be far cheaper than we assumed.** The VC30F datasheet gives 80 µA typical for heart rate at 25 Hz, LED included, and 500 µA for SpO2. **[D: emu/sdk-ref/r09/vcare]** `FIRMWARE-SIGNALS.md` guessed 300 to 1000 µA. If 80 µA holds on a finger, green light all night costs 0.64 mAh, 4.6 % of the 14 mAh cell. This must be measured on our ring before the plan relies on it.
3. **SpO2 is the expensive one, and it is weak.** All night costs about 4 mAh, 29 % of the cell. Published ring error is 3.2 to 3.6 % SpO2, as large as the 3 % dips a breathing-disturbance count looks for. Use short windows and show a trend only.
4. **Flash, not radio, limits the detail.** 56 KB is free without touching any layout. The smallest useful recording is about 40 KB a day, so 56 KB holds 1.3 days. The update staging bank would add 140 KB.
5. **Store a byte tape, not tables.** A log with positions that only grow makes resume, acknowledgement and "send again" one command. The backend keeps the raw bytes, so a better algorithm can recompute old nights.
6. **Heart rate during hard hand motion will stay poor.** The best learned model on a public ring dataset is off by 16 to 18 bpm in motion. New firmware does not fix that.
7. **The backend cannot hold recomputed values today.** `samples.put` keeps the larger value on a repeat **[D: backend/app/samples.py]**, so a corrected, lower number is ignored. Derived values need their own write path.

Verdict on the design principle: **it holds, with three exceptions** that must run on the ring: beat detection, epoch motion features, and the choice of when to measure. Raw signals are too big to store (section 1.3).

## 1. Signals

### 1.1 What paid rings derive, and the raw input

Feature list from **[D: PAID-RINGS.md]**; the input column merges it with **[D: FIRMWARE-SIGNALS.md]**.

| They show | Who | Raw input |
|---|---|---|
| Sleep stages | Oura, Whoop, Ultrahuman, RingConn | motion per 30 s, beat intervals, temperature, clock time |
| Night HRV, lowest pulse, readiness | all four | beat intervals with a validity flag |
| Breathing rate | Oura, Whoop | beat intervals over 2 minutes or more, optionally beat amplitude |
| Temperature deviation, illness warning, cycle phase | Oura, Whoop, Ultrahuman, RingConn | unaltered skin temperature every 1 to 5 min in sleep |
| SpO2, breathing disturbances | Oura, Whoop, Ultrahuman, RingConn (every 2 s) | red and IR, steady and pulsing parts |
| Daytime stress, resilience | Oura, Whoop, Ultrahuman | beat intervals in still windows, motion |
| Steps, activity type, auto workout | all | accelerometer features, pulse |
| Strain, zones, VO2 max trend | Whoop, Oura, Ultrahuman | pulse every few seconds in a workout; phone GPS |
| Naps, chronotype, sleep need | Oura, Whoop, Ultrahuman | same inputs, longer history |
| Irregular pulse (regulated) | Ultrahuman add-on, Whoop MG | beat intervals with strict quality |
| Vascular age, blood pressure trend | Oura, Whoop, RingConn | fine pulse shape: **not possible at 25 Hz**, not planned |

### 1.2 What our ring should produce

"Bytes a day" is payload, without framing. Section 4.4 has the totals.

| Signal | Rest / day | Sleep | Workout | Bytes a day | The backend gets |
|---|---|---|---|---|---|
| **Beat intervals + quality bit** (green, 25 Hz) | 60 s every 10 min, only while still | v1: 120 s of every 300 s; v2: continuous | continuous | 1 byte a beat: v1 night about 10.6 KB, day about 4.8 KB; workout 7.8 KB an hour at 130 bpm | pulse, rMSSD, SDNN, breathing rate, stages, stress, uneven-pulse note |
| **Optical summary** (steady level, pulse size, LED setting, proximity, valid share) | per window | per window (v2: each minute) | each minute | 14 bytes each, 2.7 KB in v1 | perfusion trend, wear check, grey-out of bad data |
| **Skin temperature**, raw NTC ratio | per optical window | per window, so every 5 min | each minute | inside the summary | night deviation; the formula stays on the backend |
| **Motion epoch** (16 bytes) | v1 60 s, v2 30 s | 30 s | 10 s | v1 11.5 KB | sleep / wake, activity type, steps, cadence, posture, energy |
| **Still run** ("nothing moved for n epochs") | per 5 min | per 5 min | none | 0.6 KB | cheap stillness, posture |
| **SpO2 ratio segments** (red, IR) | none | v2: 30 s every 5 min | none | 3 KB | night average, trend |
| **Double tap** | event | off | event | under 50 | marks |
| **Wear, charger, battery mV, state changes, reset cause** | on change; battery every 15 min | same | same | 1.1 KB | wear time, discharge curve, fault finding |
| **Raw windows** (light + motion) | on request | on request | live to the phone | 0 by default | algorithm work, replay in the emulator |

### 1.3 Why not raw all day

Bits per sample after delta and Rice coding, 50-sample blocks **[M]**:

| Signal | Bits per sample | At 25 Hz |
|---|---|---|
| Motion, one axis, 8 mg steps | desk 4.5 to 4.9; walk 5.6 to 6.8; ride 7.0 to 8.1 | desk 1.2 MB a day; ride 250 KB an hour |
| Motion, one axis, 32 mg steps | desk 2.8 to 3.0; ride 5.1 to 6.1 | about 0.8 MB a day |
| Light, pulse channel (RY02, 21-bit) | 9.4 to 12.5; with 2 low bits dropped 7.6 to 10.4 | 2.5 to 3 MB a day |

Even the calm case is 6 times the largest log we could have. Raw data therefore goes **live to a connected phone**, or into short windows the phone asks for. A 30 s window of both signals is about 2.5 KB.

### 1.4 Cost on the chip

The RTL8762E is a 40 MHz M0+ with a single-cycle multiply and no divide or float **[D: emu/sdk-ref/r09/realtek, FIRMWARE.md]**. Estimates are **[J]**.

| Task | Work | RAM |
|---|---|---|
| Beat detector | under 200 integer operations a sample; 5,000 a second, about 0.03 % of the CPU | 64 samples × 2 buffers, about 0.5 KB |
| Motion epoch sums, square root, jerk | about 300 a sample; 7,500 a second | about 100 bytes |
| Band filter 3 to 11 Hz for counts | one fixed-point section set, about 60 a sample | 40 bytes |
| Rhythm (autocorrelation, lags 8 to 36) | 22,000 multiply-adds per 30 s, about 3 ms | 1.5 KB; run only on moving epochs |
| Log writer | one 256-byte page image, one pending minute | about 0.6 KB |

The arithmetic is not the power problem: **wake-ups are**. The optical FIFO is 128 bytes and stock wakes 5 times a second for a 16-byte frame **[D: emu/R09-optical.md]**. Eight frames fit, so one wake every 1 to 1.6 s should be possible if the chip's interrupt setting allows it. That is NF3's question.

## 2. How good each signal can be

### 2.1 Beat intervals at 25 Hz

- A simulation puts the interval error at 1.4 ms at 23 Hz with a 24 dB signal, against 1.3 ms at 50 Hz. The curve is flat above 15 Hz once peaks are interpolated, and signal-to-noise matters more than sampling rate. **[L: [arXiv 2202.13651](https://ar5iv.labs.arxiv.org/html/2202.13651)]**
- Reviews quote 20 to 25 Hz as the floor for rMSSD, with interpolation. **[L¹: [PMC8877143](https://pmc.ncbi.nlm.nih.gov/articles/PMC8877143)]**
- Oura samples its PPG at 125 Hz and its accelerometer at 50 Hz. **[L: [Altini 2021](https://pmc.ncbi.nlm.nih.gov/articles/PMC8271886)]**

So keep 25 Hz and spend any spare current on LED brightness, not on rate. **[J]**

### 2.2 A detector that fits the ring

Published options:

- Elgendi's two moving averages: integer-friendly. **[L¹: [PMC3805543](https://pmc.ncbi.nlm.nih.gov/articles/PMC3805543)]**
- MSPTD and qppg: the best of 16 open detectors. F1 at rest is 95 for both. Cycling is 87 / 91 and walking 72 / 77, on **wrists**. **[L: [Charlton 2022](https://iopscience.iop.org/article/10.1088/1361-6579/ac826d)]**

What I tried **[M]**: subtract a 1 s mean, smooth over 3 samples, take the steepest rise, fit a parabola in 1/16 sample. Integers only. Compared with a Python copy of `PulseBeats.kt` (template matching, float) on the light recordings:

| Recording | Reference rMSSD | Integer detector rMSSD | Spread between the two, per beat |
|---|---|---|---|
| 20261113-2313 (14 s) | 29.3 ms | 29.7 | 1.2 ms |
| 20261113-2315 (26 s) | 23.7 | 24.6 | 3.1 |
| 20261115-0038 (30 s) | 28.9 | 30.1 | 2.1 |
| 20261113-2243 (30 s) | 18.4 | 19.9 | 5.2 |
| 20261115-0039 (30 s) | 26.2 | 32.9 | 2.8 |
| 20261113-2240 (42 s) | 22.1 | 40.0 | 3.5 |

- The last two rows show why **the quality bit is essential**. Beat times agree, but the integer version kept beats the reference rejects.
- Six of the 13 stretches of 10 s or longer reached 70 % valid intervals. The other seven are mostly motion or a poor fit. Single windows will often fail, even with the wearer sitting.
- Limits: another optical chip, daytime, short clips, one person, no ECG. This shows the cheap method loses little against our own method, not that either is right. MR9 with a chest strap still decides.

### 2.3 Can it be done, signal by signal

| Goal | Verdict | Evidence |
|---|---|---|
| Night pulse and rMSSD | **good** if the R09's light is as clean as we hope | Oura matches ECG at night per 5 min and per night **[L¹: [Cao 2022](https://www.jmir.org/2022/1/e27487/)]**. The bias is 2.5 to 3.8 ms when a 5-minute window has 80 % valid beats, and that rule drops about a third of windows **[L: [Liang 2024](https://pmc.ncbi.nlm.nih.gov/articles/PMC11644394/)]** |
| SDNN, LF/HF | weak per 5 min; do not show LF/HF | **[L¹: Cao 2022]** |
| Breathing rate at night | **fair**: a night average, not a live number | Whoop: bias 1.8 %, precision 6.7 % in sleep **[L¹: [PMC8443549](https://pmc.ncbi.nlm.nih.gov/articles/PMC8443549)]**. Ring dataset: off by 3.0 breaths a minute over mixed scenarios **[L: [arXiv 2505.04172](https://arxiv.org/html/2505.04172v2)]** |
| Sleep / wake | **good for total sleep, weak for wake** | Walch: 93 % of sleep epochs, only 60 % of wake epochs **[L: [Walch 2019](https://pmc.ncbi.nlm.nih.gov/articles/PMC6930135)]** |
| Sleep stages | **approximate** | wake / NREM / REM 72 %, κ 0.28 (Walch). Oura's 79 % for 4 stages took 440 lab nights and 125 Hz light; motion alone gave 57 % **[L: Altini 2021]** |
| Steps | **fair**; undercounts with a still hand | section 2.4 |
| Still, walk, ride, vehicle | **fair** | wrist, 30 s windows, 126 features, random forest + HMM: sleep 97 %, sitting / standing 89, vehicle 74, walking 71, cycling 71 **[L: [Willetts 2018](https://pmc.ncbi.nlm.nih.gov/articles/PMC5962537)]**. Our own ride / walk margin is nil per minute **[D: MOTION.md]**, so smoothing over time is required. I found no public ring dataset covering this set of activities |
| Typing / desk | **good** as "still hand with bursts" | 33 of 34 desk minutes by one rule **[D: MOTION.md]** |
| Pulse while walking | **poor to fair** | wrist F1 72 to 77 |
| Pulse on handlebars, lifting, gripping | **bad; label it, do not repair it** | ring in motion: 21 bpm off for peak finding, 16 to 18 for the best learned model **[L: arXiv 2505.04172]**. Our ride read 53 to 95 bpm **[D: NEXTSTEPS.md facts]**. I found no study of grip on a ring |
| SpO2 | **night average only** | ring error 3.2 to 3.6 % **[L: arXiv 2505.04172]** |
| Skin temperature | **good as a deviation** | the NTC is raw once stock's squeeze is gone **[D: R09-optical.md 2]**. LED self-heating is not measured |
| Blood pressure, vascular age, ECG, silent alarm | **no** | no hardware, or the pulse shape needs a higher rate **[D: PAID-RINGS.md 5]** |

### 2.4 Steps at 25 Hz

A small integer counter (1 s mean removed, 3-sample smoothing, adaptive peak) in two forms **[M]**. "Loose" takes 6 peaks in a row at 1 to 3 Hz. "Regular" also needs each gap within 3 samples of the running median. Stock counts and rough true counts are from **[D: NEXTSTEPS.md, MR4]**. That ledger does not name the walk behind each figure, so the match below is by size.

| Recording | Loose | Regular | Stock | Rough truth |
|---|---|---|---|---|
| 4 desk sessions (36 min) | 33 | **0** | 0 | 0 |
| ride 1816 / ride 1714 / ride 1115 | 226 / 250 / 6 | **20 / 13 / 0** | 144 and 717 on two of them | 0 |
| walk 1412 (0.7 min) | 44 | 24 | 60 | 63 |
| walk 1113 (3 min) | 226 | 198 | 294 | 316 |
| walk 1034 (5 min, hand not swinging) | 163 | 6 | 354 | 558 |

No single rule wins: the regular form ignores a bicycle but misses a still-handed walk. So the ring stores **both counts and the rhythm**, and the backend decides with the minutes around it. For wrists, a machine-learned open model reaches 12.5 % error in free living. **[L¹: [OxWalk / stepcount](https://pmc.ncbi.nlm.nih.gov/articles/PMC11771982)]**

## 3. The ring's own state machine

The state only picks **how densely to record**. It is never shown as truth: the backend decides sleep and workouts from the data. A wrong state costs battery or detail, not a wrong night. That is why simple rules are enough. **[J]**

### 3.1 States

Inputs: the accelerometer's own motion interrupt, 1 s still windows (spread of |a| under 50 mg, the rule in `MOTION.md`), the proximity value at each optical start, the charger, the clock if known.

| State | Enter | Leave | Accelerometer | Light |
|---|---|---|---|---|
| **CHARGER** | charger power good | power gone for 5 s | off | off |
| **OFF** (not worn) | 3 low proximity readings in a row | motion, then proximity high for 1 s | motion interrupt only | 1 s check on motion; at most one a minute, then one every 10 min |
| **DAY** | default | rules below | motion interrupt; 25 Hz FIFO while moving | 60 s every 10 min, delayed up to 5 min to catch stillness |
| **SLEEP** | worn and 17 of the last 20 min still | 5 minutes in a row not still, or 20 regular steps in a minute | motion interrupt; 25 Hz FIFO while moving | v1 120 s of 300 s; v2 continuous |
| **WORKOUT** (auto) | 4 of the last 5 min with 3 or fewer still seconds, and jerk above 400 mg a sample or a steady rhythm | 5 of 6 min with more than 20 still seconds | 25 Hz FIFO | continuous |
| **WORKOUT** (phone) | command | command, 4 h limit, or 15 min still | same | continuous |
| **LOW** | battery under 3.5 V | charger | motion interrupt, 5 min epochs | one window every 15 min at night, none by day |

The entry numbers are first guesses, to be fitted by replaying recordings and then nights. The jerk value sits above every desk minute (372) and below every ride minute (695) in `MOTION.md`; a slow walk can fall below it, which is acceptable because normal epochs still record it.

### 3.2 Rules that save power or data

- **Not worn is only suspected when it is cheap to check.** Ten minutes with no motion interrupt at all, then one 1 s proximity check. The datasheet's 10 µA unworn check at 1 Hz would cost 1.7 % a day if left on.
- **A still epoch costs no FIFO reads.** If the motion interrupt has not fired, the ring reads one sample for posture and extends the still run.
- **An optical window ends early** after 5 s without a contact reading. It ends at 20 s if no beat passes quality.
- **No gate on "time was set".** Stock records nothing until the phone sets the clock **[D: R09-optical.md 2]**. Ours records from the first second.
- **Hysteresis everywhere:** entry needs minutes, exit needs minutes, and a state lasts at least 2 min, except CHARGER and OFF.
- Keep the accelerometer at ±4 g. 2 to 5 % of ride samples exceed 2 g, and only a few dozen reach 4 g. **[M]**

### 3.3 Ring or phone

| Must be on the ring | The phone may command |
|---|---|
| wear, charger, low battery | workout start / stop with a type label |
| sleep and auto workout density | "going to bed" hint: enter SLEEP at once |
| beat finding, quality bit, epochs | dense night (continuous light, or SpO2 for one night) |
| storage and economy mode | window lengths and thresholds (config), live streams, raw windows |

## 4. Storage

### 4.1 Space

The flash layout was read from the ring's own image table **[D: emu/R09.md, FIRMWARE-R09.md 9.3]**.

| Region | Size | For the log |
|---|---|---|
| `0x872000..0x880000` | **56 KB, 14 sectors** | yes, all of it once stock's history is dropped; includes `0x87A000` and our motion log at `0x87E000` |
| `0x84E000..0x872000` update staging | 144 KB | **v2**: 140 KB (35 sectors), leaving the first sector alone so the ROM can never see a half-valid image header there. An update overwrites it, so the app syncs first and the log gives the bank up. Needs NF5's agreement |
| `0x84A000..0x84E000` settings storage | 16 KB | **never**: it holds the factory calibration |
| rest of the app slot | what our image does not use | no: leave it for code |

Going back to stock loses unsynced data, and stock erases or rewrites these areas.

### 4.2 The tape

A log-structured ring buffer of 4 KB sectors. **Position** is a u32 that only grows: `sector number × 4096 + offset`. The physical sector is `sector number mod 14`. 4 GB of tape never wraps in practice.

**Sector header, 16 bytes**

| Bytes | Field |
|---|---|
| 0..1 | magic `C1 7A` |
| 2 | format version, 1 |
| 3 | region map: 0 = 14 sectors, 1 = 49 sectors |
| 4..7 | sector number, u32 LE |
| 8..9 | boot number, u16 |
| 10..13 | uptime at sector start, u32 seconds |
| 14..15 | CRC-16 of bytes 0..13 |

**Frame**

| Bytes | Field |
|---|---|
| 0 | type. `FF` = never written; `00` = skip to the next 256-byte page |
| 1 | payload length n, 0..250 |
| 2..3 | time: seconds since the sector's start, u16. Taken at the end of the epoch or the first beat |
| 4..3+n | payload |
| 4+n | CRC-8 over bytes 0..3+n |

Frames never cross a 256-byte page. On a damaged frame the reader jumps to the next page and goes on. If a sector stays open longer than 65,000 s, the ring starts a new one. Page-end losses are about 4 %.

### 4.3 Frame types

| Type | Name | Payload |
|---|---|---|
| `01` | BOOT | reset cause u8, firmware build u16, battery mV u16, flags u8 (bit 0: clock carried over), last-known UTC u32 or 0 |
| `02` | TIME | UTC seconds u32, UTC milliseconds u16, offset from UTC in minutes i16, uptime seconds u32, uptime milliseconds u16 |
| `03` | STATUS | state u8, reason u8, battery mV u16, percent u8, charger bits u8, unsent KB u8, dropped windows u8 |
| `10` | MOTION | 1 to 6 epochs of 16 bytes (below); the frame's state flag gives the epoch length |
| `11` | STILL | number of 30 s units u8, mean x, y, z i8 (16 mg steps) |
| `12` | EVENT | code u8, value u8..u32: double tap, workout start / stop with type, off, on |
| `20` | BEATS | sub-second start u8 (1/256 s), detector version u8, first interval u16 (1/256 s), pulse size u8, LED setting u8, then one byte a beat. A frame holds at most 60 s, so a 120 s window is two frames |
| `21` | OPTIC | 14 bytes (below) |
| `22` | SPO2 (v2) | red and IR steady level u16 × 2, LED settings u8 × 2, temperature ratio u16, reserved u16, then 3 bytes per 4 s: ratio × 4096 u16, quality u8 |
| `30` | RAW (on request) | signal kind u8, rate u8, block number u16, Rice-coded samples |

An unknown type is skipped by its length, so old readers survive new firmware.

**Motion epoch, 16 bytes.** `L(v)` is a log code: `round(16 × log2(1 + v))`, one step is 4.4 %, fits u8 up to 65,000.

| Byte | Field | Feeds |
|---|---|---|
| 0, 1, 2 | mean x, y, z, i8, 16 mg steps | posture; offsets removed on the backend |
| 3 | L(spread of \|a\|, mg) | intensity, energy |
| 4 | L(jerk, mg a sample) | the ride rule in `MOTION.md` |
| 5 | L(activity count: sum of 1 s peaks after a 3 to 11 Hz band) | published sleep / wake models |
| 6 | still seconds | desk rule, sleep |
| 7 | largest turn against the epoch mean, degrees (0..180) | turning in bed, GGIR-style posture rule |
| 8 | loose step peaks | steps |
| 9 | regular steps | steps |
| 10 | step gap, 1/8 sample | cadence |
| 11 | rhythm strength (4 bits), missing samples in 1/16 (4 bits) | walk against ride |
| 12 | L(energy 0.5 to 3 Hz) | walk against vibration (vehicle, road) |
| 13 | share of variance on x and on y (4 + 4 bits) | swing direction, grip |
| 14 | L(largest 1-sample jump) | knocks |
| 15 | taps (2 bits), state (3), epoch length code (3) | |

The count follows te Lindert's published recipe (3 to 11 Hz, 1 s peaks, summed per 15 s) **[L: [PMC3624832](https://pmc.ncbi.nlm.nih.gov/articles/PMC3624832)]**. That recipe was fitted at 50 Hz on one axis of a wrist, so the scale has to be refitted. Oura uses the same band plus arm angle and amplitude deviation, per 5 s then 30 s. **[L: Altini 2021]**

**Beat byte.** Low 7 bits: change against the previous interval + 63, in 1/256 s (3.9 ms), range ±246 ms. Bit 7 set: low quality. Low 7 bits = 127: an absolute u16 interval follows; with bit 7 set as well, that u16 is a gap. Example: intervals 1000 ms and 1031 ms are `00 01` then `47`.

On the usable recordings this step changed rMSSD by 0.7 ms at most. It took 1.00 to 1.15 bytes a beat on clean clips and up to 1.5 on clips with artefacts. Rice coding took 5.1 bits a beat on clean clips and up to 9.2 on bad ones, so it is a v2 saving of about a third, not more. **[M]**

**OPTIC, 14 bytes.** pulse bpm u8; valid share % u8; end reason u8; steady level u16; L(pulse size) u8; LED and gain u8; NTC numerator / denominator × 16384 u16; proximity u8; L(jerk in the window) u8; rMSSD u16 in 1/4 ms; reserved u8. The logarithm for °C stays off the ring.

### 4.4 Bytes a day and days kept

8 h sleep at 55 bpm, 60 % of waking minutes with movement, 15 % of night epochs with movement. Frame overhead included. **[J]**

| | v1 | v2 (30 s day epochs, continuous night, one 60 min workout) | Economy |
|---|---|---|---|
| Motion and still runs | 16.4 KB | 33.1 KB | 6.0 KB (5 min epochs) |
| Beats | 18.2 KB | 46.5 KB (Rice at 5.5 bits; includes amplitudes, 13.4) | 1.2 KB (rMSSD per 5 min only) |
| Optical summary and temperature | 3.6 KB | 12.1 KB | 1.8 KB |
| SpO2 | none | 3.5 KB | none |
| Status | 1.8 KB | 1.8 KB | 0.3 KB |
| **Total with sector and page losses** | **41.8 KB** | **101 KB** | **9.8 KB** |
| Days in 56 KB | **1.3** | 0.5 | 5.4 |
| Days in 196 KB (with the staging bank) | 4.7 | 1.9 | 20 |

(KB = 1000 bytes; one sector is always kept erased.) v2 density therefore **needs** the staging bank.

**When it fills up.**

1. The phone acknowledges a position. When unsent data passes 36 KB, the ring switches to economy recording.
2. That gives about 2.5 days without a phone before anything is lost: 0.9 day in full detail, then about 1.6 days of economy.
3. After that the oldest sector is erased. The reader sees the gap, because positions jump.
4. Recording returns to full once unsent data is under half of the space.

An acknowledgement never erases anything. Data stays readable until it is overwritten, so a second phone or a repeat sync works.

**Wear.** 41.8 KB a day is 10 sector erases over 14 sectors, 0.7 per sector a day. SPI flash parts are commonly rated for 100,000 cycles **[L¹: [Infineon S25FL-L](https://www.infineon.com/assets/row/public/documents/10/49/infineon-s25fl128l-s25fl256l-128-mb-16-mb-256-mb-32-mb-fl-l-flash-spi-multi-i-o-3-datasheet-en.pdf)]**; that is centuries. The rating of the R09's embedded flash is not known, but even 1,000 cycles would last almost 4 years.

**Erase pauses.** Code runs from the same flash, so a sector erase stops the CPU for tens of milliseconds. The ring erases the next sector ahead of time, between radio events and right after a FIFO read.

### 4.5 Reset, dead battery

- Finished epochs and beats are written **once a minute**, as an append of 20 to 130 bytes in an already erased page. Pages are never rewritten.
- **Reset (crash, watchdog):** the pending minute sits in RAM that start-up does not clear, with a magic and CRC, and is written at the next boot. Our crash record already relies on this for the RY02 **[D: FIRMWARE-R09.md 9.3]**; on an R09 it is not yet seen.
- **Power loss:** at most the last minute of beats and motion is lost, and up to 5 min of a still run, which the backend can only see as a gap.
- **Low battery:** at the cut-off voltage the ring writes what it holds, adds a STATUS frame and stops.
- **Boot:** read 14 sector headers, take the highest valid number, walk its frames to the first `FF`. A torn frame ends that page and writing resumes at the next page. The scan reads under 5 KB.

### 4.6 Clock

- Everything on the tape is in **ring time**: boot number and uptime. Real time comes only from TIME frames, one at every connection.
- The backend converts between two TIME frames by straight-line interpolation. This also removes drift. The R09 has only an internal 32 kHz RC oscillator **[D: R09-hardware.md]**, so drift is expected; its size is not known.
- **Time never set:** recording works anyway. The first later TIME frame in the same boot dates everything before it.
- **After a reset** the RTC may keep running. If so, BOOT carries the old clock with a flag, and the next TIME frame corrects it.
- **After a dead battery** a boot that never met a phone can only be placed between its neighbours. Its data is kept and marked "time unknown", not guessed.
- UTC on the ring, always. Stock stores local time, which breaks at every clock change.

## 5. Protocol

### 5.1 Services: new ones for data

**Decision [J]: one new service of our own; drop the 16-byte stock service; keep the second stock service only if NF5 wants it for updates.**

| Option | For | Against |
|---|---|---|
| Speak stock on both services | today's app works at once | 16-byte packets, a day-slot history model, no positions: it cannot carry this data. We would write the stock emulation and then throw it away |
| New messages on stock UUIDs | no change in the scan or connect code | an old app or the vendor's app would send stock commands into our parser; the app could not tell which language a ring speaks before asking |
| **New service** | presence of the service = the language; no overlap | about 30 lines in `ColmiConnection.kt` and a prefix in the emulator's `ble_write`, which already takes a service prefix |

The update path is the reason to keep `de5bf728`: today's installer in `RingLab.kt` speaks it, for our image and for the way back to stock.

| | UUID | Properties |
|---|---|---|
| Service | `e10f0001-2f98-4c2c-8b5e-d3235d6e4846` | |
| Control | `e10f0002-…` | write with response, notify |
| Data | `e10f0003-…` | notify |
| Device Information | `2A26`, `2A27` | version `CIRCA_<n>`, hardware `RT09_V3.1` as today |

- Every command and reply fits 20 bytes, so control works before a larger packet size is agreed.
- **Known risk:** Android may keep an old list of services for an address after a firmware change. The app must refresh it after an install, or the ring must send Service Changed. To test on the phone.
- **Not solved here:** stock has no pairing check that we know of. Our service would let anyone in radio range read health data or reboot the ring. See open question 6.

### 5.2 Control messages

Request: `op u8, tag u8, arguments`. Reply: `op | 80, tag, status u8, data`. Status: 0 ok, 1 unknown command, 2 bad argument, 3 busy, 4 not possible now (charger, not worn, low battery). Little-endian. The phone sends one request at a time.

| Op | Name | Arguments → reply data |
|---|---|---|
| `01` | HELLO | protocol version u8 → protocol u8, build u16, capability bits u32, boot number u16, largest payload u8 |
| `02` | TIME_SET | UTC s u32, ms u16, offset i16 → uptime s u32, ms u16; writes a TIME frame |
| `03` | STATUS | → state, battery mV u16, percent, charger bits, worn, uptime u32 |
| `04` / `05` | CONFIG_GET / SET | key u8 (, value u32) → value u32. SET checks the range and stores it |
| `10` | LOG_INFO | → oldest u32, head u32, acknowledged u32 |
| `11` | LOG_READ | from u32, most bytes u32 → start u32 (moved up if that part is gone), end u32; bytes follow on Data |
| `12` | LOG_ACK | position u32 |
| `13` | LOG_STOP | ends a running read |
| `20` | WORKOUT | 0 stop / 1 start, type u8 |
| `21` | HINT | 1 going to bed, 2 awake |
| `22` | DENSE_NIGHT | 0 off, 1 light continuous, 2 SpO2 for one night |
| `30` | STREAM | mask u8 (1 light, 2 motion, 4 beats, 8 pulse), seconds u16 (0 stops; at most 3600) |
| `31` | RAW_SNAP | mask u8, seconds u8 (at most 60): into the log |
| `40` | BLINK | seconds u8 (at most 30): green LED, find my ring |
| `41` | REBOOT | `52 42` as a guard |
| `42` | UPDATE_ENTER | reserved for NF5: flush the log, release the staging bank, hand over |
| `43` | LOG_WIPE | `57 49 50 45` as a guard |

Capability bits tell the app what exists (SpO2, dense night, streams, staging-bank log), so the app never compares version numbers.

**Unasked notifications on Control:** `F0 state`, `F1 battery / charger`, `F2 tap`, `F3 workout detected or ended`.

### 5.3 Log download

```
phone                                ring
HELLO, TIME_SET          ->
LOG_READ(from = P, 65536) ->
                         <- reply: start S, end E
                         <- Data: 01 | position u32 | up to 239 raw log bytes     (repeated)
                         <- Control: F8 | end position u32
store on disk, then LOG_ACK(E) ->
```

- The bytes are the flash contents, unparsed. The ring needs no code per data type.
- If a position does not follow the last one, the phone sends LOG_READ again from the gap. A dropped link resumes the same way.
- LOG_ACK goes out only after the phone has the bytes on disk. A lost acknowledgement costs a repeat, nothing else.
- No extra checksum: frames and sector headers carry their own.

### 5.4 Live streams

Data packet: `02 | kind u8 | sequence u16 | sample time u32 (1/256 s) | samples`.

| Kind | Content | Rate |
|---|---|---|
| light | u16 per channel, uncompressed | 50 bytes/s a channel at 25 Hz |
| motion | 3 × 10 bits packed in u32 | 100 bytes/s at 25 Hz |
| beats | interval u16, quality u8 | about 1 packet a second |
| pulse | bpm, valid share, contact | every 2 s |

One notification a second carries light and motion together. Measure and Breathe use light + beats, a workout screen uses pulse + beats, and Ring lab uses light + motion. The ring **keeps logging during a stream**, so a lost link costs only the raw view. A stream ends with its timer or the link: a stock measurement kept running after a dropped link **[D: FIRMWARE-R09.md 8]**.

### 5.5 Speed

| Case | Rate | v1 day, 41.8 KB | v2 day, 101 KB |
|---|---|---|---|
| Today's memory read, 12 bytes a round trip | 45 bytes/s **[D: FIRMWARE-SIGNALS.md C2]** | 15 min | 37 min |
| MTU 247, one notification per 48.75 ms (the interval the phone chose, **[D: FIRMWARE-SIGNALS.md]**) | 4.9 KB/s | **9 s** | 21 s |
| MTU 247, two per 15 ms after `requestHighPriority()` | about 32 KB/s | 1.3 s | 3 s |
| Theory, 1M radio | 92 KB/s **[L¹: [Nordic](https://docs.nordicsemi.com/bundle/sds_s140/page/SDS/s1xx/ble_data_throughput/ble_data_throughput.html)]** | | |

Plan for 5 KB/s; everything above that is a bonus. A sync every 15 min in v1 moves about 440 bytes, two packets: connecting costs far more than the data. The ring must pace itself on the stack's free buffers; stock's queue has no room check **[D: FIRMWARE-R09.md]**.

## 6. Phone and backend

### 6.1 Who computes what

"Size" is a rough count of new lines with tests. **[J]**

| Metric today | Source on stock | New source | Size |
|---|---|---|---|
| (new) tape decoder and clock fit | | bytes → typed rows, TIME interpolation | 200 |
| `biometric_hr_bpm` | HR log | median of valid beats per window; 1 min in sleep and workouts | 60 |
| `biometric_hrv_rmssd` | ring's own number | valid pairs per window, 80 % rule | with the above |
| `biometric_steps` | step library | loose / regular counts + rhythm + neighbours | 80 |
| `biometric_calories`, `_distance_meters` | steps × about 8 | energy from intensity and pulse; or drop distance and use the phone | 50 |
| `biometric_sleep_*` | vendor library | sleep period, sleep / wake, then stages | **300 to 400, the largest item** |
| `biometric_stress` | ring's own number | pulse and rMSSD in still windows against the personal baseline | 80 |
| `biometric_spo2_pct`, `_min_pct` | hourly pair | v2: ratio → %, with a calibration curve we do not have yet | 80 |
| `biometric_skin_temp_raw_c` | one byte per half hour | NTC formula; the existing `temp_clean` keeps working | 30 |
| `motion_*` | our motion log | from motion epochs; `motion_label` and `motion_rides` keep their inputs | 40 |
| `ring_worn`, `_battery_pct`, `_charging` | commands | STATUS, EVENT | 20 |
| (new) breathing rate | | from night beats | 80 |
| (new) activity type, auto workout | | rules first, then a small model | 200 |

Total: roughly 1,300 lines in the backend and 600 in the app. The numbers will not match the vendor's, so the **14-day baselines must restart or run side by side** when a metric changes its source.

**Sleep, in order.** (1) Sleep period from posture change, as in GGIR's z-angle method **[L¹: [van Hees 2018](https://www.nature.com/articles/s41598-018-31266-z)]**, and stillness. (2) Sleep / wake from counts with Walch's 10-minute window. (3) Stages as "approximate", from pulse, its spread and clock time. The Walch data and code are public ([data](https://physionet.org/content/sleep-accel/1.0.0/), [code](https://github.com/ojwalch/sleep_classifiers)), so coefficients can be fitted offline and shipped as a table, with no new backend package.

### 6.2 Changes that are easy to miss

- **Store the tape itself:** a table `ring_log(ring, position, bytes)` and one route `POST /api/v1/import/ringlog`. v1 is about 15 MB a year. Decoded beats as `samples` rows would be 5 to 15 million rows a year.
- **Derived values need a replacing write.** The "larger value wins" rule sits in `samples.put` and in the app's `SampleStore.add`.
- **Two rings at once would mix.** Labels are dropped on import, so a second ring writes into the same series. New results go under other names (`cfw_…`) until the switch.
- **The app must work without a backend** **[D: NEXTSTEPS.md, Direction]**. It needs its own small decoder: pulse, rMSSD, steps, temperature, wear, battery. Sleep without a backend is open question 4.
- The app identifies the ring by an opaque id chosen on the phone. No Bluetooth address goes to the backend.

### 6.3 Migration

1. **Decoder first.** Python encoder and decoder of the tape, with test vectors that the firmware and the Kotlin code also use.
2. **Emulator.** The new image runs on replayed recordings, and a fake phone speaks the new service.
3. **App speaks both.** After connecting, the app looks for the `e10f0001` service. Found: new sync path. Not found: today's code, unchanged. One `if` in `SyncWorker.syncRing`.
4. **Side by side.** The R09 with the new firmware and the RY02 with `ca0010` on two fingers for 10 to 14 nights. Compare sleep start and end, pulse and steps. The RY02 is a comparison, not truth.
5. **Switch per metric**, each when it is at least as believable. The old series stays in the database (data deletion rule).
6. Stock support stays, for the RY02 and for a ring that went back.

## 7. Open questions

1. **Is 80 µA true on our ring?** It is a "typical" figure in a sales document. Measure one night of continuous green light before choosing between 120 s windows and a full night. (NF on power, NF3)
2. **Is the R09's green signal good enough for rMSSD?** MR9 with a chest strap, ideally asleep as well. If not, v1 still stands, but HRV becomes a trend.
3. **Can the optical chip collect 1 s or more before it wakes the CPU**, and can the NTC be read with the LEDs off? (NF3)
4. **Must sleep work without a backend?** If yes, the sleep code is needed in Kotlin too. My suggestion: no in v1; show the period only.
5. **May the log use the staging bank?** Not needed for v1; needed for v2 density. (NF5)
6. **Pairing.** Should reading the log and rebooting need a bonded phone? "Just works" pairing accepted only on the charger would fit, but it adds a way to lock oneself out.
7. **Does the RTC survive a reset on the R09**, and how far does the RC clock drift in a day?
8. **SpO2 curve.** Stock's calibration is inside its library. Without a reference oximeter, only relative values are honest.
9. **Is 60 % moving minutes right for this wearer?** The daily volume depends on it. The motion log already in the backend can answer this.

## 8. Recommendation

**v1: the smallest firmware worth wearing**

- Beats with a quality bit: 120 s of every 300 s asleep, 60 s every 10 min when still by day, continuous in a workout.
- Temperature ratio and optical summary in every window.
- 16-byte motion epochs (60 s by day, 30 s asleep, 10 s in a workout) and still runs.
- States CHARGER, OFF, DAY, SLEEP, LOW, and a workout started **from the phone**.
- The tape in 56 KB with economy mode; TIME, BOOT and STATUS frames.
- Protocol: HELLO, TIME_SET, STATUS, CONFIG, LOG_INFO / READ / ACK / STOP, WORKOUT, STREAM, REBOOT, the update hook. BLINK if the LED is trivial to drive.
- Backend: tape store, decoder, pulse, rMSSD, temperature, steps, sleep period and sleep / wake.

At the datasheet's figures the light costs about 0.41 mAh a day in v1 (night 0.27, day 0.14), 3 % of the cell. That leaves room for 7 days if the radio and the CPU cooperate, which this report does not prove.

It beats stock from day one in five ways: real beats at night, unaltered temperature 6 times as often, per-minute motion instead of hourly steps, nothing invented, and algorithms that improve without a new flash.

**v2:** auto workout, continuous night light, beat amplitudes, night SpO2 windows, 30 s day epochs, Rice coding, the staging bank as log space, double tap, raw windows on request. Backend: breathing rate, stages, activity type, stress.

**v3, only with evidence from v2:** a motion-cancelling pulse for workouts, a one-night SpO2 mode, a smart wake signal, an uneven-pulse note.

**Do first, before any firmware code:** open questions 1 and 2, and the tape encoder / decoder with shared test vectors.

**Not planned:** blood pressure, vascular age, sleep apnea findings, a stock-protocol emulation, on-ring sleep staging, on-ring scores.

## 9. What was not checked

- Links marked ¹ were read only as search summaries.
- The Charlton, ring-dataset and simulation figures came through a page-reading tool, not from the PDFs by hand.
- The detector and step tests were throwaway scripts, not kept in the repository. The step rules were not tuned, and nothing was tested on R09 light.
- The state machine has not been run on any recording.
- No current was measured. The accelerometer's and the CPU's share of the battery is not estimated here.
