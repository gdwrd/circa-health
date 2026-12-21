# What paid rings and bands do that Circa does not (research, 2026-12-21)

Status: research only. Nothing here is planned or in the ledger. No code was changed.

**How to read this file**

- Web facts were collected on 2026-12-21 from web searches. Most claims come from the search engine's summary of
  the linked page, not from a full read of the page. Treat every vendor detail as "as reported", and open the link
  before building on it.
- Source marks: **[V]** vendor page or press release (marketing), **[I]** peer-reviewed or independent study,
  **[R]** regulator document, **[P]** press or review site (secondary).
- "Not public" means the search found no published method. No method in this file is invented; where a design idea
  is ours, it is marked **(ours)**.
- "Circa has it?" uses only the project docs (`NEXTSTEPS.md` Facts and Direction, `docs/PLAN8.md`, `docs/PLAN14.md`,
  `docs/IDEAS.md`, `docs/FIRMWARE*.md`, `emu/R09-*.md`). "Unknown" means those docs do not say.
- Needs: **(a)** data the stock firmware already stores, **(b)** more data from the ring (signal and rate named),
  **(c)** the phone alone, **(d)** impossible on this hardware (missing sensor named).
- We make no medical claims. Our numbers are approximations against personal baselines. Regulated features of other
  products are listed so we know where the line is, not as things to copy.

**What our hardware gives (checked against the docs)**

| | RY02 ("R02") | R09 (RT09) |
|---|---|---|
| Optical | heart sensor at I2C `0x44` | Vcare VC30F: green for pulse, red + infrared for SpO2, 25 Hz, 128-byte FIFO |
| Motion | 3-axis accelerometer (LIS3DH-style), about 25 Hz when sampling | the same |
| Temperature | none | NTC through the optical chip |
| Vibration motor, ECG electrodes, skin conductance | none | none found (one 3 mm part on the board is not identified) |
| Battery | not known | 14 mAh |
| Stock data | pulse every 5 min (one 15 s measurement), HRV and stress every 30 min, SpO2 hourly (low / high), steps, sleep sessions with stages | the same, plus a temperature byte every 30 min |
| Our patches | full-rate motion stream, 1-minute motion log in flash, copy of raw optical frames while a measurement runs and the phone is connected, wear state, double tap | motion stream (`ca0002`), 1-minute motion log in its own flash area `0x87E000`..`0x880000` (`ca0003`; 16.5 to 33 h kept), light copy and wear state (`ca0004`): built and run in the emulator, not on the ring yet |

Three limits shape everything below:

1. **The optical chip is off between measurements.** A stock measurement lasts about 15 s (30.5 s for a live one).
   Beat-to-beat data "all night" does not exist today; it needs longer or more frequent measurements, and each one
   costs battery (14 mAh on the R09).
2. **The light copy needs the phone.** Raw frames leave the ring only while the phone is connected. Anything that
   must work with the phone away has to be computed on the ring and stored as a few bytes.
3. **The R09's stored temperature is not the sensor's reading.** The stock firmware squeezes everything under
   36.0 °C into 34.5..36.9 °C, adds 1.0 °C above that, and stores a random 36.0 / 36.1 °C when the chip gives nothing
   (`emu/R09-optical.md` § 2). Temperature deviation, the base of half the paid features, needs the raw value.

## 1. Summary: the 15 best candidates

Ranked by value for one wearer times feasibility on our hardware. The ranking is a judgment **(ours)**.

| # | What | Signal it needs | Built in |
|---|---|---|---|
| 1 | **Raw skin temperature at night** (R09): the unclamped sensor value, so "deviation from your baseline" is real | NTC numerator / denominator (result bytes 13..16), one value every 1 to 5 min while asleep | firmware (R09) + backend |
| 2 | **Real night HRV and lowest resting pulse**: RMSSD from pulse intervals in quiet windows, as Oura, Whoop, Garmin and Polar do | beat-to-beat intervals from green light at 25 Hz, a 2 to 5 min window every 10 to 15 min of sleep | firmware (longer night measurement, intervals computed on the ring or copied) + backend |
| 3 | **Breathing rate in sleep** | the same interval windows as #2 (the pulse speeds up on each breath in) | backend, after #2 |
| 4 | **Morning "vitals out of range" check and a stronger early warning**: 2 or more of night pulse, HRV, breathing rate, temperature, sleep length outside the personal range | #1 to #3 plus stock sleep | backend + app (Body signals exists; it gains inputs) |
| 5 | **Our own sleep / wake and stage estimate**, to check or replace the stock stages and to find short wake-ups | 1-minute motion log at night, pulse every 1 to 5 min, later the #2 intervals and #1 temperature | firmware (motion log on the R09; denser night pulse) + backend |
| 6 | **Nap detection** | motion log + daytime pulse; stock sleep sessions if the ring already reports day sleep (unknown) | backend |
| 7 | **Sleep need, bedtime guidance**: tonight's suggested bedtime from debt and body clock | stock sleep sessions only | backend + app |
| 8 | **Chronotype and "best sleep window"** from 30 to 90 days of sleep midpoints | stock sleep sessions (temperature low point later, from #1) | backend + app |
| 9 | **Breathing disturbances at night** (a count of oxygen dips, shown as a trend, no diagnosis) | red + infrared at night, one SpO2 value every 1 to 3 s in windows; today the ring keeps one low / high pair an hour | firmware (night SpO2 windows, R09) + backend |
| 10 | **Smart wake window**: the phone alarm rings early when the wearer is already stirring | live motion stream in the 30 min before the alarm (exists), phone alarm | app (+ existing motion stream); no motor, so no silent alarm |
| 11 | **Daytime stress and recovery timeline** (minutes "stressed / restored" through the day) | quiet-window pulse intervals in the day (as #2), motion log to drop moving minutes | firmware + backend (stock stress and pulse-wave readings exist) |
| 12 | **Automatic workout detection with a denser pulse** and a TRIMP-style load | motion log to detect, then pulse every minute for the workout | firmware (motion-triggered pulse) + backend (cardio load exists) |
| 13 | **Fitness estimate** (VO2 max-style number as a trend): from a timed walk with phone GPS and pulse, or from resting / maximum pulse | live pulse during a walk, phone distance | app + backend (phone does most) |
| 14 | **Cycle phase from temperature** (only if the wearer menstruates) | #1 raw night temperature, one nightly value | backend + app, after #1 |
| 15 | **Irregular pulse flag** in the quiet windows (a note "your pulse was uneven in N windows", never a diagnosis) | #2 intervals, 25+ beats a window | backend, after #2; read section 5 first |

Not in the 15 on purpose: blood pressure, ECG, glucose, lab panels, AI coach (Circa already writes notes).

## 2. All features by area

Paid: **sub** = needs the subscription, **add-on** = separate paid add-on, **free** = included with the device.

### Sleep

| Feature | Who has it | Paid | Inputs | Circa has it? | Needs |
|---|---|---|---|---|---|
| Sleep stages and sleep score | all | Oura sub; Whoop sub; others free | motion, pulse / HRV, temperature, time of night | yes (the ring's own stages, our score) | (a); better with (b) pulse intervals, motion log |
| Sleep debt | Oura (Sleep Debt), Whoop (Sleep Need), Ultrahuman | Oura, Whoop sub; Ultrahuman free | sleep totals, personal need, 14 days | yes | (a) |
| Sleep need for tonight, bedtime guidance | Whoop Sleep Planner, Samsung Bedtime Guidance (watch), Garmin sleep coach | Whoop sub; others free | sleep history, day strain, naps; Samsung: body clock + sleep pressure over 3 days | partly (wind-down, tonight card); no computed bedtime | (a) |
| Nap detection | Oura, Whoop, Garmin Cirqa | sub / free | motion, pulse, temperature; 15 min to 3 h and one sleep stage (Oura) | unknown (not in the docs read) | (a) if the ring reports day sleep, else (b) motion log + pulse |
| Smart alarm (wake in light sleep) | Ultrahuman (phone sound), Circular Ring 2 (vibration), Fitbit Smart Wake, Whoop haptic alarm, RingConn Gen 3 (motor, alarm promised) | free / Whoop sub | live sleep state in a wake window | no | (b) live motion (+ pulse) before the alarm, (c) phone alarm; (d) silent alarm: no motor |
| Sleep apnea screening / breathing disturbances | Samsung Ring + Watch (cleared), Apple Watch (cleared), RingConn (wellness), Oura Ring 5 night breathing (wellness), Garmin breathing variations | free; Oura sub | SpO2 through the night (Samsung, RingConn, Oura); wrist accelerometer (Apple) | partly: hourly SpO2 and its minimum | (b) SpO2 every 1 to 3 s in night windows; regulated when it names apnea |
| Breathing rate in sleep | Oura, Whoop, Polar, Garmin, Samsung, Apple | sub / free | pulse intervals all night | no | (b) pulse intervals |
| Snoring | Samsung, some phones | free | phone microphone | no | (c) |
| Two people in one bed | none found | | | parked idea (`docs/IDEAS.md`) | (a) |

### Recovery and readiness

| Feature | Who has it | Paid | Inputs | Circa has it? | Needs |
|---|---|---|---|---|---|
| Readiness / Recovery score | Oura, Whoop, Fitbit, Garmin Training Readiness, Polar Nightly Recharge, Samsung Energy Score, Amazfit | Oura, Whoop, Fitbit sub | night HRV, resting pulse, sleep, breathing rate, temperature, recent load | yes (approximation, 14-day baseline) | (a); better with (b) |
| Night HRV against a baseline | Garmin HRV Status, Oura, Whoop, Polar ANS charge | sub / free | pulse intervals all night or in the first 4 h (Polar) | partly: the ring's own HRV number every 30 to 60 min | (b) pulse intervals |
| Body energy through the day | Garmin Body Battery, Amazfit BioCharge, Samsung Energy Score | free | all-day HRV-based stress and rest, sleep, activity | no | (b) day and night interval windows |
| Resilience (2-week balance of stress and recovery) | Oura | sub | daytime stress, daytime rest, night recovery over 14 days | yes | (a) |
| Confidence in a score, calm mode, what-if | none found elsewhere | | | yes (PLAN8) | |

### Heart

| Feature | Who has it | Paid | Inputs | Circa has it? | Needs |
|---|---|---|---|---|---|
| Resting pulse, live pulse | all | free / sub | green light | yes | (a) |
| Irregular rhythm from the optical sensor | Ultrahuman AFib (FibriCheck), Apple, Samsung, Fitbit | Ultrahuman add-on; others free | pulse intervals, 1 min or more, at rest | no | (b) pulse intervals; regulated |
| ECG, heart screener | Whoop MG, Circular Ring 2, Dreame ECG ring, watches | Whoop top tier; Circular free | electrodes touched with the other hand | no | (d) ECG electrodes |
| Cardiovascular / vascular age | Oura, Ultrahuman Cardio Age (from VO2 max), Whoop Age | Oura, Whoop sub | pulse wave shape (Oura); fitness and habits (others) | no ("PWV omitted" in the ledger) | (b) raw pulse wave, likely at well over 25 Hz; method not public |
| Blood pressure signals / hypertension alert | Apple (cleared), Oura Ring 5 (wellness, clearance sought), Whoop MG (needs a cuff; FDA warning), RingConn Gen 3 (trend), Samsung (cuff), Circular (promised) | varies | pulse wave over 30 days; some need a cuff | no (manual `bp` journal entries only) | (b) + not public + regulated; number: (d) cuff |
| Vascular load at night | Samsung (watch, Labs), RingConn Gen 3 | free | night pulse wave | no | (b), not public |

### Breathing, temperature and illness

| Feature | Who has it | Paid | Inputs | Circa has it? | Needs |
|---|---|---|---|---|---|
| Night SpO2 average and regularity | Oura, Whoop, RingConn, Samsung, Ultrahuman | sub / free | red + infrared in sleep | yes (hourly) | (a) |
| Temperature deviation from baseline | Oura, Whoop, Ultrahuman, Samsung, RingConn, Garmin, Apple | sub / free | skin temperature every minute at night | partly: R09 half-hour values, altered by the stock firmware | (b) raw NTC, every 1 to 5 min at night |
| Illness early warning | Oura Symptom Radar / Health Radar, Whoop Health Monitor, Apple Vitals, Garmin | sub / free | 30 days of temperature, breathing rate, resting pulse, HRV, inactivity | yes (Body signals, early warning); fewer inputs | (a) today; (b) for the missing inputs |
| Overnight vitals vs. typical range | Apple Vitals, Whoop Health Monitor | free / sub | 5 night metrics, 7-night baseline, alert at 2 outliers | partly (Body signals) | (a) + (b) |

### Women's health

| Feature | Who has it | Paid | Inputs | Circa has it? | Needs |
|---|---|---|---|---|---|
| Period prediction, cycle phases | Oura Cycle Insights, Whoop, Ultrahuman, Samsung (Natural Cycles), Evie, Apple | sub / free; Ultrahuman Pro add-on | nightly temperature, logged periods, pulse, HRV | no | (b) raw night temperature (R09) |
| Fertile window, ovulation | Oura, Ultrahuman Cycle & Ovulation Pro, Natural Cycles | sub / add-on | nightly temperature | no | (b); contraception use is regulated (Natural Cycles is cleared, the rings are not) |
| Pregnancy insights, perimenopause report | Oura | sub | temperature, pulse, HRV, breathing rate, sleep | no | (b) |
| Hormone symptom predictions, hormone blood panels | Whoop | sub + paid labs | cycle history, lab blood test | no | labs: (d) |

### Stress and mind

| Feature | Who has it | Paid | Inputs | Circa has it? | Needs |
|---|---|---|---|---|---|
| Daytime stress timeline | Oura, Whoop Stress Monitor (0 to 3), Garmin, Samsung, Ultrahuman | Oura, Whoop sub | pulse, HRV, motion, temperature through the day | partly (stock stress every 30 min, pulse-wave readings on demand) | (b) day interval windows |
| Long-term stress | Oura Cumulative Stress | sub | sleep continuity, heart stress response, micro-motions in sleep, temperature regulation, activity | no | (a) partly; (b) |
| Stress from skin conductance | Fitbit Body Response, Amazfit Helio Ring | free | skin conductance + pulse + temperature | no | (d) skin conductance sensor |
| Guided breathing with live feedback | Whoop, Oura, Garmin | sub / free | live pulse | yes (Breathe) | |
| Mood log, questionnaire, medication log | Evie (mood), Oura tags; no ring has dose titration | free / sub | taps | yes (PLAN14, well beyond the rings) | (c) |

### Activity and training

| Feature | Who has it | Paid | Inputs | Circa has it? | Needs |
|---|---|---|---|---|---|
| Steps, calories, activity score | all | sub / free | accelerometer | yes | (a) |
| Automatic workout detection | Oura, Whoop, Samsung, Garmin, Fitbit | sub / free | motion pattern + pulse | partly (rides from the motion log, walks from the phone, pulse-zone workouts) | (b) motion log (RY02 has it; R09: built as `ca0003`, not on the ring yet) |
| Strain / cardio load and a target | Whoop Strain (0 to 21), Fitbit Cardio Load, Garmin | Whoop sub; Fitbit target by coach is sub | pulse every second to minute in activity | partly (cardio load; pulse every 5 min is too sparse) | (b) pulse every minute while moving |
| Live workout pulse, zones | Oura, Whoop, all bands | sub / free | continuous green light | partly (live pulse, 30.5 s limit per start) | (b) longer live measurement |
| VO2 max / cardio capacity | Oura (walking test), Whoop, Ultrahuman, Garmin, Fitbit | sub / free | walk or run pace (phone GPS) + pulse; or resting pulse | no | (b) + (c) |
| Strength training log | Whoop Strength Trainer | sub | manual log, motion | no | (c) |
| Inactivity nudge | all | | steps | yes | (a) |

### Body clock and light

| Feature | Who has it | Paid | Inputs | Circa has it? | Needs |
|---|---|---|---|---|---|
| Chronotype, ideal sleep window | Oura (Body Clock), Ultrahuman (circadian phase), Garmin (sleep alignment) | Oura sub; others free | 30 to 90 days of sleep timing, activity, temperature | partly (weekday / weekend jet lag, PLAN8) | (a) |
| Caffeine window, light and vitamin D timing | Ultrahuman | free / add-on | sleep timing; phone location and UV for vitamin D | partly (dose and meal nudges) | (a) + (c) |
| Light exposure | Apple Watch, some Garmin | free | light sensor | no | (d) on the ring; (c) phone light sensor is weak |

### Metabolism and food

| Feature | Who has it | Paid | Inputs | Circa has it? | Needs |
|---|---|---|---|---|---|
| Glucose | Oura + Dexcom Stelo, Ultrahuman M1, Circular (promised, optical) | sensor sold separately | a glucose sensor in the skin | no | (d) glucose sensor |
| Meal photo logging | Oura Meals, Dexcom, Whoop | sub | phone camera + an AI model | partly ("I just had" tiles) | (c) |
| GLP-1 medication tracking | Oura (Ring 5 launch), Ultrahuman | sub / add-on | manual log + trends | partly (medication log with dose steps) | (c) |
| Antioxidant index, AGEs | Samsung watch | free | special LEDs | no | (d) |

### Ageing and long-term scores

| Feature | Who has it | Paid | Inputs | Circa has it? | Needs |
|---|---|---|---|---|---|
| "Body age", pace of ageing | Whoop Healthspan (Whoop Age), Ultrahuman | Whoop mid tier and up | 6 months of sleep, steps, zones, strength, VO2 max, resting pulse, lean mass | no | (a) mostly; lean mass needs a scale |
| Blood test panels | Oura Health Panels, Whoop Advanced Labs, Ultrahuman Blood Vision | paid per test | a lab | no | (d) |

### Experiments, tags, reports, AI

| Feature | Who has it | Paid | Inputs | Circa has it? | Needs |
|---|---|---|---|---|---|
| Tags / journal with effect on scores | Oura tags, Whoop Journal | sub | taps | yes (journal, with / without maths, auto journal) | |
| Self-experiments | Oura Labs (vendor-chosen trials) | sub | | yes (PLAN8 experiments) | |
| AI adviser chat | Oura Advisor, Whoop Coach, Ultrahuman Jade, Google Health Coach, Samsung | sub (Google: premium) | all the data + a cloud model | partly by choice: written notes on the phone or from a cloud model, no chat | (c) |
| Weekly / monthly report, export | all | sub / free | | yes (weekly report, PDF, CSV) | |
| Doctor's report | Oura, Whoop | sub | | partly (titration summary, one-page PDF) | |

### Alarms, gestures, hardware extras

| Feature | Who has it | Paid | Inputs | Circa has it? | Needs |
|---|---|---|---|---|---|
| Vibration alerts | RingConn Gen 3, Circular Ring 2, Dreame, Whoop | free | motor | no | (d) motor |
| Gestures (pinch, tap) | Samsung (double pinch), Dreame, cheap rings | free | accelerometer | yes (double tap, our patch) | |
| Find my ring | Samsung, Oura | free | Bluetooth, LED blink | unknown | (c) + a command to light the LED |
| Voice notes | Pebble Index 01 | free | microphone | no | (d) microphone |
| Payments, door access | Dreame NFC ring | | NFC | no | (d) |

## 3. Notes per feature

### 3.1 The products, as of December 2026

- **Oura.** Ring 5 was announced at the end of May 2026 and shipped in June: smaller, stronger LEDs, 399 USD; the
  membership stays 5.99 USD a month or 69.99 a year and gates almost everything. New with it: **Health Radar**
  (the successor of Symptom Radar) with "blood pressure signals" in sleep and a 30-day night breathing report; no
  numbers, no diagnosis, not cleared; live activity tracking; GLP-1 tracking. Oura said in October 2025 it would
  seek FDA clearance for a blood pressure feature; no decision was found.
  [P gsmarena](https://www.gsmarena.com/oura_ring_5_announced_with_slim_design_updated_sensors_and_blood_pressure_monitoring_-news-73036.php),
  [P Yahoo](https://tech.yahoo.com/wearables/articles/oura-ring-5-health-radar-021500641.html),
  [P Gizmodo](https://gizmodo.com/oura-ring-5-is-its-slimmest-and-most-accurate-smart-ring-yet-2000764256),
  [P Tom's Guide](https://www.tomsguide.com/wellness/smart-rings/oura-is-testing-a-new-hypertension-detection-feature-to-rival-the-apple-watch),
  [P membership](https://smartringhq.com/review/oura-ring-4-review/).
  October 2025: Cumulative Stress, Health Panels (blood tests), a redesigned app.
  [V press release](https://www.businesswire.com/news/home/20251020302425/en),
  [P TechCrunch](https://techcrunch.com/2025/10/20/oura-launches-redesigned-app-and-cumulative-stress-feature).
- **Whoop 5.0 / MG.** Three tiers: One, Peak (adds Healthspan and the stress monitor), Life (MG hardware: ECG,
  irregular rhythm notices, blood pressure insights). Prices reported differ (about 199 / 239 / 359 USD a year).
  2026 was software: hormonal symptom predictions, a women's blood panel, Advanced Labs without a band, steps in
  the developer API. [V tiers](https://www.whoop.com/us/en/membership/),
  [V launch](https://secure.businesswire.com/news/home/20250508546933/en/WHOOP-Unveils-WHOOP-5.0-and-WHOOP-MG-Powerful-New-Devices-with-Breakthrough-Health-and-Longevity-Features),
  [V 2026 changes](https://www.whoop.com/us/en/thelocker/2026-whats-new/),
  [P women's health](https://mhealthspot.com/2026/03/whoop-adds-female-specific-blood-tests-and-hormone-tracking/).
- **Ultrahuman.** Ring Air and, since 2026, Ring Pro (new optical array, 6-axis motion, dual-core chip for models
  on the ring, up to 15 days). No subscription for the core; **PowerPlugs** are add-ons, some paid: AFib detection
  (FibriCheck, about 4.90 a month, not confirmed for the US), Cycle & Ovulation Pro (about 3 to 4 a month), Cardio
  Adaptability (2.90 a month); others listed: caffeine window, respiratory health, GLP-1, migraine insights,
  vitamin D. [V PowerPlugs](https://www.ultrahuman.com/us/powerplugs/),
  [P AFib](https://www.wareable.com/health-and-wellbeing/ultrahuman-ring-afib),
  [P Ring Pro](https://techcrunch.com/2026/02/27/ultrahuman-unveils-new-smart-ring-as-it-awaits-u-s-clearance-after-oura-dispute),
  [P prices](https://www.lordofthesmartrings.com/ultrahuman-powerplugs-what-is-it-are-we-gonna-pay-subscription/).
- **RingConn.** Gen 3 (mid-2026, about 349 USD, no subscription): vibration motor, SpO2 every two seconds for an
  automatic three-night sleep apnea assessment, overnight vascular load, blood pressure "insights" (a risk trend,
  reported as not active at launch). Gen 2 Air has no apnea feature. No independent validation of RingConn's apnea
  feature was found. [V product](https://ringconn.com/products/ringconn-gen-3),
  [P TechRadar](https://www.techradar.com/uk/health-fitness/ringconn-gen-3-review),
  [P Wareable](https://www.wareable.com/wearable-tech/ringconn-gen-3-smart-ring-announcement-haptic-blood-pressure-features-release-date-price).
- **Samsung Galaxy Ring.** No fee. Energy Score, wellness tips, sleep stages, night temperature, breathing rate.
  The upgraded sleep apnea feature reached the ring after an FDA clearance in July 2026 (two nights within ten
  days, adults not yet diagnosed). Bedtime Guidance, Vascular Load and the Antioxidant Index were announced for the
  Watch8; ring support was not confirmed. No Ring 2 launch found.
  [V features](https://www.samsung.com/ae/support/mobile-devices/what-are-the-features-of-your-galaxy-ring),
  [V apnea on the ring](https://news.samsung.com/us/samsung-upgraded-sleep-apnea-feature-now-available-u-s-galaxy-ring-regulatory-approvals-korea/),
  [V watch features](https://news.samsung.com/global/new-features-on-one-ui-8-watch-help-users-build-healthier-habits).
- **Circular Ring 2.** ECG with a cleared AFib check (hold a finger on the ring for 30 s), vibration wake-up in
  light sleep, no subscription at launch; blood pressure and glucose "trends" were promised for later and a paid
  tier was planned. Nothing from 2026 confirms they shipped.
  [P TechCrunch](https://techcrunch.com/2025/01/05/circular-unveils-its-next-gen-ring-2-with-ecg-functionality-and-afib-detection-at-ces-2025),
  [P Tom's Guide](https://www.tomsguide.com/wellness/smart-rings/i-wore-the-circular-ring-2-for-three-weeks-and-wanted-to-love-it-but-one-big-thing-held-it-back),
  [P TechRadar](https://www.techradar.com/health-fitness/circulars-new-smart-ring-is-getting-blood-pressure-and-blood-glucose-monitoring-before-the-apple-watch).
- **Amazfit Helio Ring.** Has a skin conductance sensor for stress; readiness; the Zepp Aura subscription was made
  free for ring owners. Helio Ring 2 confirmed for the second half of 2026, details unknown.
  [V product](https://us.amazfit.com/products/amazfit-helio-ring),
  [P subscriptions free](https://www.androidcentral.com/wearables/amazfit-helio-ring-gets-permanent-price-drop-and-free-subscriptions),
  [P Ring 2](https://the5krunner.com/2026/06/09/amazfit-helio-ring-2-confirmed/).
- **Evie Ring (Movano).** Mood and period symptom logging tied to vitals. One source says orders were paused in
  April 2026; not verified. [P review](https://www.wareable.com/wearable-tech/movano-evie-ring-review).
- **Polar.** No ring found. Polar Loop (September 2025): a screenless band, no subscription, Nightly Recharge.
  [V launch](https://polar.com/en/media-room/polar-launches-polar-loop-first-screen-free-subscription-free-wearable).
- **New in 2026.** Garmin Cirqa Smart Band (July, 199.99 USD, no subscription: sleep coach, sleep alignment, naps,
  HRV, breathing variations with pulse oximetry on) [P](https://the5krunner.com/specs/garmin/cirqa/); Google
  Fitbit Air (May, about 99 USD band, the Gemini health coach needs Google Health Premium)
  [V](https://store.google.com/magazine/google-fitbit-air),
  [P](https://thenextweb.com/news/google-fitbit-air-screenless-whoop-health-coach); Dreame rings (health +
  vibration, ECG, NFC) [P](https://www.tomsguide.com/wellness/smart-rings/i-just-tried-the-dreame-smart-ring-and-it-beats-oura-in-3-key-ways);
  Pebble Index 01 (a voice-note ring, no health)
  [P](https://techcrunch.com/2025/12/09/pebbles-founder-introduces-a-75-ai-smart-ring-for-recording-brief-notes-with-a-press-of-a-button);
  a ring by Happy Health reported as cleared for cuffless blood pressure estimates in September 2026 (single
  secondary source, not verified).

### 3.2 Sleep stages

- **Oura.** A machine-learning model over features from the accelerometer, finger temperature, heart rate, HRV and
  a time-of-night ("circadian") term, in 30-second epochs. Accuracy for 4 stages: 57% with motion only, 79% with
  all inputs; sleep / wake 94% → 96%. The paper is by Oura employees [I/V](https://mdpi.com/1424-8220/21/13/4302);
  an independent home study exists [I](https://pmc.ncbi.nlm.nih.gov/articles/PMC9015046);
  [V blog](https://ouraring.com/blog/da/new-sleep-staging-algorithm/).
- **Open implementations.** Walch et al. 2019: Apple Watch motion + heart rate against a sleep lab; sleep / wake
  90% of epochs, wake / NREM / REM about 72%; code and data are public
  [I](https://pmc.ncbi.nlm.nih.gov/articles/PMC6930135),
  [code](https://github.com/ojwalch/sleep_classifiers),
  [data](https://physionet.org/content/sleep-accel/1.0.0/). SleepPPG-Net: a deep network on the raw pulse wave,
  kappa 0.75 on its own test set, lower on outside data; whether its code is public was not confirmed
  [I](https://arxiv.org/abs/2202.05735v4).
- **For Circa.** The Walch feature set (motion counts, heart rate, a clock term) is the one our data can feed:
  the 1-minute motion log plus a pulse value every 1 to 5 min. The stock stages come from the ring's sleep library
  (`emu/R09-optical.md` § 6) and need a resting pulse under its baseline to start a session, so a second opinion
  from our own data is useful. What accuracy a 1-minute motion record and a 5-minute pulse reach is not known.

### 3.3 Night HRV, resting pulse, readiness

- **Method (public in outline).** HRV is the RMSSD of the intervals between pulse beats, taken in sleep because
  movement ruins the optical signal. Validations against ECG: Oura's night pulse and RMSSD are accurate in 5-minute
  windows and per night [I](https://www.jmir.org/2022/1/e27487/); accuracy depends on dropping windows with too
  many rejected beats (keep windows with 80% valid intervals or more) [I](https://mdpi.com/1424-8220/24/23/7475);
  across brands Oura agreed best, Whoop acceptably, Garmin and Polar less
  [I](https://pmc.ncbi.nlm.nih.gov/articles/PMC12367097).
- **Scores.** Whoop Recovery (0 to 100): mostly HRV, read together with resting pulse, plus sleep and breathing
  rate, against the wearer's own baseline; weights not public
  [V](https://whoop.com/thelocker/how-does-whoop-recovery-work-101). Garmin HRV Status: the 7-day average of
  overnight HRV against a personal range learned over 3 weeks; labels balanced / unbalanced / low / poor; limits
  not public [V](https://www8.garmin.com/manuals/webhelp/GUID-607F08F6-33FC-40BF-9727-84E54043D82D/EN-US/GUID-9282196F-D969-404D-B678-F48A13D8D0CB.html).
  Polar Nightly Recharge: pulse, HRV and breathing rate from about the first 4 hours of sleep against the last 28
  days, on a −10..+10 scale, plus a sleep part
  [V](https://support.polar.com/e_manuals/polar-loop/polar-loop-user-manual-english/nightly-recharge.htm). Fitbit
  readiness: night HRV and resting pulse plus 7 nights of sleep; behind Premium
  [V](https://support.google.com/fitbit/answer/14236710). Garmin Body Battery: Firstbeat's all-day stress and
  recovery from HRV; drains with stress and activity, charges with rest and sleep; formula not public
  [V](https://www.garmin.com/en-SG/blog/body-battery/). Garmin Training Readiness inputs: not found.
- **Open tools.** NeuroKit2 (Python) finds pulse peaks and computes RMSSD and the rest
  [code](https://pypi.python.org/pypi/neurokit2). It is a package the backend does not have; the maths (peak
  times → intervals → drop outliers → RMSSD) is small enough to write as pure functions.
- **For Circa.** Today the ring's own HRV number arrives every 30 to 60 min and its method is unknown. The R09
  feeds the pulse library 25 samples a second (`emu/R09-optical.md` § 1), so beat times have a 40 ms grid;
  interpolating the peak improves that, but whether 25 Hz gives a usable RMSSD is **not verified** and is the first
  thing to test with a light-copy recording against a chest strap. Polar's "first 4 hours" and the 5-minute windows
  in the studies show that sampled windows are enough; all-night continuous light is not required.

### 3.4 Breathing rate

- **Oura:** from the small rise and fall of the pulse rate with each breath (respiratory sinus arrhythmia) in the
  night's optical data; one average per night; its own test against ECG gave an error of 0.71 breaths a minute in
  43 young adults [V](https://ouraring.com/blog/how-accurate-is-ouras-respiratory-rate/),
  [V help](https://support.ouraring.com/hc/en-us/articles/360025443174).
- **Open:** the RRest toolbox (MATLAB) holds over 100 published algorithms: extract a breathing signal from the
  pulse wave (baseline, amplitude or pulse-interval changes), estimate the rate, optionally fuse. They do better on
  ECG than on the optical signal. [code](https://github.com/peterhcharlton/RRest/wiki),
  [I](https://pmc.ncbi.nlm.nih.gov/articles/PMC5390977).
- **For Circa:** falls out of the #2 interval windows; a 2-minute window holds 20 to 40 breaths. No extra signal.

### 3.5 Breathing disturbances and sleep apnea screening

- **Samsung (regulated).** Version 1 looked for repeated relative drops in blood oxygen in sleep, from the
  multi-channel optical sensor, over two nights; De Novo granted February 2024. Version 2 (cleared July 2026) adds
  motion and reports an estimated number of breathing events; details not found.
  [R](https://www.accessdata.fda.gov/cdrh_docs/reviews/DEN230041.pdf),
  [V](https://news.samsung.com/us/samsung-upgraded-sleep-apnea-feature-now-available-u-s-galaxy-ring-regulatory-approvals-korea/).
- **Apple (regulated).** Uses the **accelerometer**, not oxygen: small wrist movements tied to interrupted
  breathing give a nightly "breathing disturbances" value; a notice goes out when at least half of the nights in a
  30-day window are elevated, with at least 10 nights of data. Sensitivity 66%, specificity 96% in Apple's test.
  [V white paper](https://apple.com/health/pdf/sleep-apnea/Sleep_Apnea_Notifications_on_Apple_Watch_September_2024.pdf).
- **Oura.** Breathing regularity from SpO2 drops, tuned to avoid false alarms; the index formula is not public
  [V](https://support.ouraring.com/hc/en-us/articles/7328398760851),
  [V](https://ouraring.com/blog/development-of-the-blood-oxygen-sensing-spo2-feature/).
- **Open method.** The oxygen desaturation index: count drops of 3% or more per hour of sleep. A 2025 study of
  wrist and arm optical sensors used SpO2 averaged over 3 s and refreshed every second
  [I](https://arxiv.org/pdf/2507.08399); an open Python toolbox for oximetry measures ("pobm", PhysioZoo) exists
  [I](https://link.springer.com/10.1038/s41746-020-00373-5) (licence and repository not checked).
- **For Circa.** One low / high pair an hour cannot count events. A count needs a value every 1 to 3 s in windows
  of the night, which means the red and infrared LEDs on for minutes: the largest battery cost in this file, and the
  R09's SpO2 path is the least understood part of its firmware ("frame layouts were not traced"). Apple's
  accelerometer route is attractive (motion costs less than light) but its model is not public and a finger is not
  a wrist. Show a trend at most; never the word "apnea" as a finding.

### 3.6 Temperature, illness warning, vitals

- **Oura Symptom Radar** (now Health Radar): a model over the last 30 days of skin temperature, breathing rate,
  resting pulse, HRV and inactive time, plus age; needs 7 nights in the last 14; three levels; flags the night
  values that left the baseline. It grew from the TemPredict study (63,000 participants). Oura says it shows that
  something shifted, not why. [V](https://ouraring.com/blog/symptom-radar/),
  [V](https://ouraring.com/blog/inside-the-ring-symptom-radar/). The model is not public.
- **Apple Vitals:** five night metrics (pulse, breathing rate, wrist temperature, blood oxygen, sleep duration; HRV
  replaces duration on the newest watches), a typical range after 7 nights, a notice when at least two are outside
  it [V](https://support.apple.com/120142). This rule is fully public and simple.
- **For Circa.** Body signals and the early warning exist. The gap is the inputs: breathing rate is missing and the
  R09 temperature is altered by the stock firmware (see the three limits above). The Apple rule is the cheap,
  honest version; the raw temperature is the valuable input.

### 3.7 Women's health

- **Method (public in outline).** Night skin temperature is about 0.2 to 0.4 °C higher after ovulation. A small
  study with a ring (22 women) found ovulation within −3..+2 days in 83% of cycles
  [I](https://pubmed.ncbi.nlm.nih.gov/31783840/); a larger one (1,155 cycles) from Oura's own users reports
  reliable estimates [I/V](https://jmir.org/2025/1/e60667). Oura's Fertile Window uses two algorithms (prediction
  from past cycles, detection from biometrics); not public; Oura says not to use it as contraception
  [V](https://support.ouraring.com/hc/en-us/articles/30561106990227/), [V](https://ouraring.com/womens-health).
  Natural Cycles is the cleared product and reads a wearable's temperature
  [P](https://www.engadget.com/natural-cycles-fda-wearable-clearance-232422042.html).
- **For Circa.** A 0.2 °C shift is far below what the stock R09 byte can carry after its clamping. With the raw
  value it becomes a backend feature. Phase display only; no fertility or contraception wording.

### 3.8 Stress and mind

- **Oura Daytime Stress:** pulse, HRV, motion and temperature through waking hours; Resilience: daytime stress,
  daytime rest and night recovery averaged over 14 days, five levels; formulas not public
  [V](https://support.ouraring.com/hc/articles/25358829055251),
  [V white paper](https://ouraring.com/blog/wp-content/uploads/2024/02/Oura_Innovating_Health_White_Paper_v3.pdf).
  Cumulative Stress: five factors (sleep continuity, heart stress response, sleep micro-motions, temperature
  regulation, activity impact) [V](https://www.businesswire.com/news/home/20251020302425/en).
- **Whoop Stress Monitor:** 0 to 3 from pulse and HRV in the moment against the baseline
  [V](https://developer.whoop.com/docs/whoop-101).
- **Fitbit Body Response:** continuous skin conductance with pulse, HRV and skin temperature; a notice asks the
  wearer to log a mood [V](https://blog.google/products/fitbit/how-we-trained-fitbits-body-response-feature-to-detect-stress/).
- **For Circa.** The ask-for-a-mood-at-the-moment idea already exists here (Right now, marks). What is missing is a
  continuous signal: day interval windows while the motion log says "still".

### 3.9 Activity and training

- **Whoop Strain:** 0 to 21, from time in heart rate zones through the day; the exact curve is not public
  [V](https://developer.whoop.com/docs/whoop-101). **Sleep Need:** baseline + the day's strain + carried debt −
  naps [V](https://www.whoop.com/us/en/thelocker/how-much-sleep-do-i-need).
- **Fitbit Cardio Load:** a modified TRIMP (Banister) from minute-level pulse and movement, with age, sex and
  resting pulse; the target is the 4-week average, or set by the paid coach. Google published the method
  [I/V](https://research.google/pubs/cardio-load-in-exercise-and-everyday-life-a-modified-trimp-metric-for-continuously-sensing-consumer-wearables/),
  [V](https://support.google.com/fitbit/answer/15402655).
- **VO2 max.** Oura: a walking test (reported as six minutes) with pulse and distance
  [V](https://ouraring.com/blog/heart-health-at-oura/). Whoop: background estimate from strain, zones and
  recovery, three models (passive, GPS, calibrated), claimed within 3.3 to 3.7 ml/kg/min of a lab
  [V](https://www.whoop.com/us/en/thelocker/how-accurate-is-whoop-vo2-max/). Public formula: Uth et al., VO2 max
  ≈ 15.3 × maximum pulse / resting pulse (well-trained men; weaker with an age-estimated maximum)
  [summary](https://www.wikipedia.org/wiki/VO2max). Firstbeat's method was not found.
- **For Circa.** The ledger already records why load is 0 on most days: pulse every 5 min, zones above what a walk
  reaches, and a pulse that reads low on handlebars. A motion-triggered denser pulse fixes the first; the others
  stay.

### 3.10 Body clock

- **Oura:** chronotype from up to 90 days of sleep timing, activity and temperature (at least 30 long sleeps);
  Body Clock compares last night's midpoint with the ideal window; Sleep Debt compares 14 days of sleep (naps
  counted) with a personal need, needs 5 days of data, low under 2 h, high above 5 h
  [V](https://support.ouraring.com/hc/en-us/articles/14594974129555),
  [V](https://support.ouraring.com/hc/articles/46233324892691),
  [V](https://ouraring.com/blog/what-is-your-chronotype/).
- **Samsung Bedtime Guidance:** the two-process model of sleep (body clock + sleep pressure) over three days
  [V](https://news.samsung.com/global/new-features-on-one-ui-8-watch-help-users-build-healthier-habits). The
  model itself is textbook science; Samsung's parameters are not public.
- **Ultrahuman:** circadian phase with caffeine, workout and sleep windows from sleep timing; method not public
  [V](https://www.ultrahuman.com/us/how-it-works/).

### 3.11 Heart: rhythm, blood pressure, vascular age

- **Irregular rhythm.** Optical methods look at how uneven the pulse intervals are (windows of 25 beats do better
  than 10), sometimes with pulse shape [I review](https://arxiv.org/pdf/2310.14155),
  [I](https://pmc.ncbi.nlm.nih.gov/articles/PMC9221814). FibriCheck (Ultrahuman's add-on) is a CE class IIa medical
  algorithm with sensitivity and specificity around 96 to 97% per measurement
  [I](https://mhealth.jmir.org/2019/3/e12284/PDF). Whoop MG and Circular use ECG electrodes.
- **Blood pressure.** Apple: a model on 30 days of optical data, no number shown, cleared September 2025
  [V](https://www.apple.com/sg/health/pdf/Hypertension_Notifications_Validation_Paper_September_2025.pdf). Whoop:
  morning estimate from night pulse, HRV and blood flow after a cuff calibration; the FDA sent a warning letter in
  July 2025 and a follow-up in June 2026
  [R](https://www.fda.gov/inspections-compliance-enforcement-and-criminal-investigations/warning-letters/whoop-inc-709755-07142025).
  Oura and RingConn: "signals" and trends, methods not public.
- **Cardiovascular age.** Oura: age-related features of the pulse wave that carry an estimate of pulse wave
  velocity, after 14 days; mapping not public [V](https://ouraring.com/blog/heart-health-at-oura/). Research
  indices exist (ratios of the waves in the second derivative of the pulse wave)
  [I review](https://pmc.ncbi.nlm.nih.gov/articles/PMC8917928). Whether a 25 Hz signal can carry them was not
  checked; it is unlikely **(ours)**.

### 3.12 Alarms and gestures

- Smart alarms all work the same way: a wake window; ring early if the wearer is in light sleep, else at the end
  of the window. Fitbit starts looking 30 min before
  [P](https://www.androidcentral.com/wearables/why-dont-more-smartwatches-use-this-smart-rings-seemingly-obvious-trick),
  [P Ultrahuman](https://gadgetsandwearables.com/2025/01/01/ultrahuman-ring-air-smart-alarm-2/). Whoop's haptic
  alarm can also wake at "sleep need met" [V](https://www.whoop.com/thelocker/new-whoop-4-0-feature-sleep-coach-with-haptic-alerts).
  An Oura smart alarm was reported in March 2026 with conflicting sources; not verified.
- For Circa the phone is the alarm. The ring cannot give stages live, but the motion stream can say "moving now".

### 3.13 AI advisers, food, labs

- Oura Advisor reads meal photos (Meals) and shows Dexcom Stelo glucose in context
  [V](https://www.businesswire.com/news/home/20250506997981/en). Whoop Coach, Ultrahuman Jade and Google's Health
  Coach are chat assistants over the wearer's data; Google's needs the premium plan
  [P](https://thenextweb.com/news/google-fitbit-air-screenless-whoop-health-coach).
- Whoop Healthspan: "Whoop Age" from six months of sleep, steps, zones, strength, VO2 max, resting pulse and lean
  mass, as adherence to public health guidelines; pace of ageing −1x..3x from the last 30 days
  [V](https://www.whoop.com/us/en/thelocker/healthspan/).

## 4. Raw signal → features it unlocks

| Raw signal (what the firmware must give) | Rate and time | Unlocks | Cost / open question |
|---|---|---|---|
| **Raw NTC temperature** (R09: numerator and denominator, or the unclamped tenths of a degree) | every 1 to 5 min in sleep; at least the half-hour slot unaltered | temperature deviation, illness warning inputs, cycle phase, chronotype (night low point), sleep stage feature | needs the optical chip on for the reading (10 s today); calibration words still unknown |
| **Beat-to-beat intervals, quiet windows at night** (peak times from green light) | 25 Hz source; 2 to 5 min every 10 to 15 min of sleep, or the first 4 h | real HRV (RMSSD), lowest resting pulse, breathing rate, readiness inputs, sleep stages, irregular pulse flag | battery; is 25 Hz precise enough (test first); on-ring peak detection so the phone need not be near |
| **The same windows in the day**, only while still | 1 to 2 min every 15 to 30 min | daytime stress and recovery timeline, body-energy curve | battery; motion log must gate it |
| **1-minute motion log** (runs on the RY02; built for the R09 as `ca0003`, not on the ring yet) | every minute, all day | sleep / wake check, wake-ups, naps, workout and ride detection, "still" gate for the windows above | R09: 8 KB of flash, so 16.5 to 33 h kept: the phone must sync at least every 16 h |
| **Full-rate motion stream** (exists) | about 25 Hz, phone connected | smart wake window, gesture work, breathing movement in sleep (Apple's route, method not public) | phone must be connected |
| **Pulse every minute while moving** (motion-triggered) | 1 per min for the length of a workout | cardio load that is not 0, workout summary, zones, fitness estimate from a walk | battery; pulse is unreliable on handlebars (ledger) |
| **SpO2 in night windows** (red + infrared) | one value every 1 to 3 s, several windows a night | breathing disturbance trend | highest battery cost; R09 SpO2 frames not traced |
| **Raw pulse wave at a high rate** | 100 Hz or more (not available: the chip is run at 25 Hz) | pulse-wave shape: vascular age, blood pressure signals | chip configuration not understood; methods not public; regulated |
| Stock sleep sessions only | already there | sleep need, bedtime guidance, chronotype, debt, Apple-style outlier rule | none |
| Phone only | | meal photos, GPS distance for a walk test, alarm, snoring | none on the ring |

## 5. What not to copy, and why

- **Anything that names a condition.** Sleep apnea detection (Samsung, Apple), AFib and irregular rhythm notices
  (Apple, Samsung, FibriCheck, Whoop MG, Circular), hypertension alerts (Apple) are cleared medical features with
  clinical studies behind them. Whoop's blood pressure estimate drew an FDA warning letter even as "wellness". If
  Circa ever shows an oxygen-dip count or an uneven-pulse count, it is a trend with plain wording, no name of a
  disease, no "detected", and off by default.
- **Blood pressure numbers.** Need a cuff (to measure or to calibrate). Not on this hardware.
- **ECG.** Needs electrodes. Not on this hardware.
- **Glucose.** Needs a sensor in the skin. Optical glucose "trends" promised by ring makers are unproven.
- **Skin-conductance stress** (Fitbit, Amazfit). No such sensor.
- **Vibration alerts and silent alarms.** No motor found on the board.
- **Fertility and contraception claims.** Temperature can show a phase; only a cleared product may tell someone
  when not to conceive.
- **Lab panels, coaching by people, telehealth links.** These are services sold on top of a ring. They make sense
  for a company with a subscription, not for one person's app.
- **"Body age" and "pace of ageing".** A score of adherence to guidelines presented as an age. It invites exactly
  the score anxiety PLAN8 set out to avoid, and the formulas are not public.
- **A chat adviser.** The ledger's choice is written notes with fixed sentences for sensitive topics (the v12 trial
  showed a model hardens meanings). Keep it.
- **Pulse-wave "vascular age" on a 25 Hz signal.** The published indices need the fine shape of each beat; ours
  would be a made-up number.
- **Copying a vendor's score name or scale.** Our scores are approximations against a personal baseline and keep
  their own names.

## 6. Not covered, not verified

- Pages were not opened one by one; vendor claims are as summarised by the search engine on 2026-12-21.
- Not found: Garmin Training Readiness inputs, Firstbeat's VO2 max method, Oura's automatic activity detection
  method, Samsung's sleep apnea v2 method, RingConn's and Oura's blood pressure methods, Luna Ring, any Polar ring,
  a Galaxy Ring 2.
- Single-source or conflicting: Oura smart alarm (March 2026), Evie sales pause, the cleared cuffless ring of
  September 2026, Whoop and Ultrahuman prices, the six-minute length of Oura's walking test.
- Circa's own state for nap detection and find-my-ring is "unknown": the docs read for this file do not say.
- The central technical question, whether the R09's 25 Hz green signal gives a usable RMSSD, has no answer yet.
