# ALGO: what the ring computes itself

`fw/beats.c` and `fw/motion.c` (NW14): integer C, not yet part of a firmware build. What to compute: `NF4-data-protocol.md` 2 and 3; the bytes: `TAPE.md`.
Tests and every number below: `python -m pytest -q -s fw/test_algo_c.py`.

**Read the results as indicative only.** The recordings come from one person's RY02 ring: another optical chip, daytime, short clips,
no ECG, 8 mg motion steps. No R09 recording exists. Thresholds were chosen on the same files they are reported on.

## Cost

GCC 12.3, `-Os`, Cortex-M0+. Cycles are counted with the M0+ instruction table over a run in unicorn, not measured on a ring.

| | Code | State | Stack | Cycles |
|---|---|---|---|---|
| Beats | 1727 B | 188 B, plus 268 B for the frame being filled | 120 B | 175 a sample, 2,000 to 2,500 a beat: 6,500 a second |
| Motion, still run, gate | 3800 B | 552 + 16 + 24 B | 224 B | 1,230 a sample walking, 650 at rest: 31,000 a second at most; an idle second 2,300; an epoch 15,000 |

Together about 0.1 % of a 40 MHz CPU, 1 ms a second. Motion costs about four times the 300 operations a sample NF4 guessed.

## Beats

1. **Slope.** Fall of the light over three samples, smoothed over three. The light must *fall* when blood arrives; negate the sample otherwise.
2. **Candidate.** The steepest slope within 6 samples (240 ms), above 40 % of the recent top, which decays by 1/64 a sample (half in
   1.8 s). A second wave stays below that; a pulse four times weaker is found again after 2 s.
3. **Place.** A parabola through three slopes. Matching with the average shape instead was tried: the interval error grew on every recording, up to twice, so it is out.
4. **Shape.** 11 slopes compared with the wearer's average upstroke (learned by 1/8 a beat, kept between windows). Correlation under 0.6:
   no beat. Under 0.9: low quality. The 0.9 is that of `PulseBeats.kt`.
5. **Size.** A swing over 2.5 times the usual is low quality. Without this a hand swinging at 1.7 Hz passed as a clean pulse after 4 s.
6. **Interval.** Clean = both beats good, 0.3 to 2 s, within 25 % of the median of the last 5. Under 3 known intervals: low. So only the
   first window after a reset loses its first three.
7. **Gap.** Over 1.75 medians or 2 s, or a break in between. Break: a step in one sample over 1/16 of the level or over the recent top
   slope (knock, LED change), or `beats_skip`.

The sample period is an input: an error of the ring's clock is an error of every interval.

**OPTIC:** bpm from the clean intervals; valid = clean time / window time; pulse = L(mean swing of clean beats); rMSSD over clean neighbours only.

| Made-up pulse, 61 beats, noise 2 % of the pulse | Result |
|---|---|
| 38 to 180 bpm | every beat but the first; clean 53 to 56; error sd 2.2 to 3.2 ms, worst 9; at 130 bpm 6.1 and 22 ms (second wave under the next upstroke) |
| 60 → 120 bpm in 20 beats; 60 → 100 at once | over 80 of 90 clean; over 85 % clean |
| Breathing wave 1 / 2 / 3 times the pulse | clean 92 % / 57 % / nearly none, never a false one |
| 7 s of random drift, swinging or knocks, 24 runs | no clean beat over 45 ms from a true one; good again within 5 s |
| LED level × 1.5, then × 0.4 | one gap each, at most 12 of 60 intervals not clean |
| Noise only; flat light; no light | at most 5 % valid; nothing; nothing |

**Recordings**, against a float method that looks both ways (FFT band-pass 0.5 to 8 Hz, 8 times finer, steepest falls). 328 intervals
in 10 files: 53 % clean, 47 % low or gap. Interval error of the clean ones: sd **7.4 ms**, median 3.8, 95 % under 15.9.
11 clean intervals have no counterpart; the ones looked at are regular beats beside an artefact that the reference dropped.

| File | Clean / low / gap | Interval error sd | rMSSD ring / reference |
|---|---|---|---|
| 1113-2313 | 81 / 19 / 0 % | 4.2 ms | 25.8 / 25.6 |
| 1113-2315 | 72 / 28 / 0 | 6.7 | 24.6 / 27.7 |
| 1115-0039 | 68 / 25 / 7 | 9.4 | 27.0 / 30.1 |
| 1113-2240 | 65 / 26 / 9 | 9.7 | 15.9 / 25.4 |
| 1115-0038 | 63 / 27 / 10 | 3.0 | 31.5 / 32.7 |
| 1113-2243 | 61 / 25 / 14 | 7.5 | 24.1 / 29.1 |
| 1113-2047 | 44 / 44 / 12 | 5.0 | 38.2 / 30.9 |
| 1114-1010; 1113-2044, -1852-2 (movement) | 14; 0; 0 % clean | 8.1; –; – | 12.4 / 16.3; –; – |

Each file starts as after a reset, so its first three intervals count as low.

## Motion epoch

`|a|` is the integer root of x² + y² + z² in mg, from the chip's left-justified registers (12 and 14 bits alike). Fields TAPE.md leaves open:

| Field | As built |
|---|---|
| jerk, jump | mean and largest of \|dx\| + \|dy\| + \|dz\| between neighbouring samples |
| still seconds | seconds whose spread of \|a\| is under 50 mg (`MOTION.md`); at least 13 samples |
| count | per second the largest \|a\| after a 3 to 11 Hz band-pass (4th order), summed over the epoch, mg |
| energy | **root mean square** in mg of \|a\| after 0.5 to 3 Hz (2nd order); the square would not fit L |
| turn | largest angle between the epoch's mean and the mean of any 5 s (25 s in a 300 s epoch) |
| rhythm | autocorrelation of the 0.5 to 3 Hz band at 8 to 36 samples: the first peak within 80 % of the highest, × 15 |
| loose steps | peaks of that band over 40 mg and half the recent top, 8 to 25 samples apart, 6 in a row; then all count |
| regular steps | also each gap within 2 samples of the median of the last 5 (3 let twice as many bicycle steps through) |
| gap | mean gap of the loose steps |

**Still run:** epochs with every second still, turn at most 5° and the same posture within 64 mg. **Idle second:** when the motion
interrupt has not fired, one sample stands for 25 and the FIFO is not read.

**Made-up signals:** a walk at 1.4 to 2.5 steps a second, three strengths, 3 minutes: both counts within 6 of the truth (252 to 450), gap within 0.3 sample.
Still hand on six sides: no steps, turn 0. A 90° turn in 60 s: 41°, not a still run. Typing, 3 strokes a second for 5 minutes: at most 6 regular steps.
Spread, jerk, jump, turn, shares and means equal the float values within 1 or 2 code steps, on all recordings too.

| Recording | Loose | Regular | Rough truth |
|---|---|---|---|
| walk 1412 / 1113 / 1034 | 60 / 275 / 419 | 0 / 191 / 7 | 63 / 316 / 558: −5, −13, −25 % |
| 5 desk files, 37 min | 255 | 6 | 0 |
| ride 1115 / 1816 / 1714, 35 min | 243 / 1003 / 1046 | 0 / 34 / 12 | 0 |

Loose finds far more of the still-handed walk than NF4's trial (419 against 163) and pays with 65 false steps a minute on a bicycle. The
backend must drop loose steps in epochs with high jerk and low rhythm. In the two walking minutes with a clear rhythm the gap is off by 0.0 and 0.4 sample.

## Gate: the state machine's questions

One bit a minute, rules of NF4 3.1. **Rest:** 17 of the last 20 minutes with 54 or more still seconds; ends after 5 other minutes in a row, or
20 regular steps in one. **Active:** 4 of 5 minutes with at most 3 still seconds and jerk over 400 mg or rhythm of 8 or more; ends when 5 of 6 have over 20 still
seconds. **Check worn:** after every 10 minutes with all seconds still and no jump over 100 mg. This only asks for a proximity reading: a sleeping
hand looks the same. For "start light now", `motion_t.still_run` counts still seconds up to this one.

On the recordings: no desk minute is rest or active; the two long rides are active in 11 and 12 of 15 minutes. **No recording of a night exists**, so rest is tested on made-up minutes only.

## Where the tape does not fit

- `still_s`, `loose` and `regular` are one byte: a 300 s epoch stops at 255. The gate reads 255 still seconds as 300.
- `count` in L stops at 255 (a sum of 62,400 mg): 5 of 33 ride minutes reach it, and any 300 s epoch over 208 mg a second. The mean a second would fit.
- A BEATS frame cannot begin with a gap: it begins at the beat after it. No time is lost, as the frame carries its own time.
- `level` stops at 65,535. The R09's samples are 16 bits; the RY02's are not.

## Weak spots

- Light and hand moving at the same rate, with a swing under 2.5 times the pulse, pass as clean beats. The backend should compare OPTIC's jerk.
- Neighbouring beats that really differ by over 25 % (extra beats) are marked low. That is right for rMSSD and useless for a rhythm check.
- Above 180 bpm the 240 ms rule and the shape cost most beats: at 200 bpm a third to two thirds were clean.
- The RY02's zero-g offsets (up to 130 mg) bend `turn` by some degrees and |a| with posture. The R09's are not known.
- 100 mg for "no movement" is a guess until the R09's noise is measured.

## Sources

Written fresh; no code was taken. Panko's `pk_beats.c` and `pk_steps.c` (Apache-2.0) were read: `pk_beats.c` uses the same idea (steepest fall, three-sample
smoothing, parabola) without a quality mark, and the integer root is the textbook one, also found there. Filters: Butterworth, from `scipy.signal.butter`.
