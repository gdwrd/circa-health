# Circa UI audit

Source: Kotlin in `app/src/main/java/com/nsheremet/circa/ui/`, read in December 2026 (app 5.10.0). File references are relative to that folder. Example values are realistic, not real data. Texts in "quotes" are wording from the code unless marked *(ex.)*.

Do not design from `docs/screenshots/*.png`: they are old ("Right now" card, Breathe icon in the top bar, two Body segments).

**Size of the job**

| Kind | Count | Items |
|---|---|---|
| Tab views | 8 | Today, Sleep, Activity, Body › Heart / Stress / Mind, Trends › Charts / Insights |
| Pushed screens | 5 | Reports, Week page, Past weeks, Breathe (3 states), Resilience |
| Settings | 12 | Root, Ring, You, My day tiles, Medication, Mind, Notifications, Phone, Reports, Data, Sync log, Ring lab |
| Sheets | 4 | Fill in, Check-in, Heart rate now, PHQ-9 |
| Dialogs | 20 `AlertDialog`s | plus system time/date pickers |
| Cards | about 84 | 47 in tab views, 22 in pushed screens, 15 in sheets; plus about 35 settings groups |

---

## 1. Navigation map

### Tab bar
Five tabs, 56 dp high, 26 dp icon over a 10 sp label, hairline on top, blurred translucent background, content scrolls under it (`App.kt:68`, `App.kt:176`). Selected = filled icon, `tint`, scale 1.1. Haptic tick on change.

| Tab | Icon (Material) | Segments |
|---|---|---|
| Today | Today | none |
| Sleep | Bedtime | none |
| Activity | DirectionsWalk | none |
| Body | MonitorHeart | Heart · Stress · Mind |
| Trends | ShowChart | Charts · Insights |

The tab bar shows only on these five routes. It is hidden on every pushed screen.

### Tree

```
Today ─┬─ Reports (tap the verdict) ─┬─ Last week (Week page)
       │                             └─ Past weeks ─ Week page
       ├─ Fill in sheet ─ Check-in sheet ("More about this day")
       │              └─ Breathe (reply card)
       ├─ Check-in sheet ("Edit day")
       ├─ Sleep tab (Tonight card) · Trends › Insights (experiment row)
       └─ Settings › Ring / You (set-up card)
Sleep ─── Edit night dialog
Activity ─ Add workout · relabel workout dialogs
Body ─┬─ Heart ── Heart rate now sheet
      ├─ Stress ─┬─ Resilience detail
      │          └─ Breathe
      └─ Mind ─── PHQ-9 sheet · Titration PDF (share)
Trends ─┬─ Charts ── Reports ("Read the week")
        └─ Insights ── "Test it yourself" dialog
Settings (gear on every tab) ─ Ring (─ Sync log, Ring lab) · You (─ My day tiles)
        · Medication · Mind · Notifications · Phone · Reports · Data
```

Settings pages, week pages and Resilience are state inside a screen, not routes. System Back still steps up one level.

### Top bar (`LargeTitleScaffold`, `Theme.kt:455`)
A 34 sp left title that collapses, after about 60 px of scroll, into a 44 dp blurred bar with a centred 17 sp title and a hairline. Pull down to refresh.

| Screen | Left | Right |
|---|---|---|
| Today, Activity, Body › Stress, Body › Mind, Trends | large title | gear |
| Sleep | large title | text "Edit" (night with sleep) + gear |
| Body › Heart | "Body" | heart icon "Measure now" + gear |
| Reports | "‹ Today" above title | refresh icon + "Regenerate" / "Writing…" (only with writer on); no gear |
| Week page / Past weeks | "‹ Reports" / "‹ Past weeks" | none |
| Breathe | "‹ Today" | none |
| Resilience | "‹ Body" | none |
| Settings root / page | "‹ {origin tab}" / "‹ Settings" (My day tiles: "‹ You") | none |
| Sync log, Ring lab | "‹ Settings" (they open from Ring) | none |

Line under the title when offline: "Showing data from 5 min ago · server unreachable" or "Server unreachable".

**Wrong back labels:** Breathe says "‹ Today" when opened from Stress (`BreatheScreen.kt:172`). Reports says "‹ Today" when opened from Trends (`ReportScreen.kt:820`). Sync log and Ring lab say "‹ Settings" but return to Ring (`SettingsScreen.kt:1316`, `RingLabScreen.kt:105`, `:335`).

### Shared state
- Sleep, Activity, Heart and Stress share one date; it resets to today at a cold start (`App.kt:130`).
- Reports has its own date. Trends has its own range. Mind has no date.

### Sheets
| Sheet | Opens from | Closes |
|---|---|---|
| Fill in ("My day") | Today: tape card, "Fill in" pill | swipe, back |
| Check-in | Today "Edit day"; Fill in "More about this day"; journal notification | swipe, back (autosaves) |
| Heart rate now | Heart top-bar icon | swipe, back |
| PHQ-9 | Mind "Answer now"; notification (over any screen) | Cancel / Done |

### Notification taps
Handled at `App.kt:112-126`. Titles from the backend and `SyncWorker.kt`.

| Notification | Lands on | Action buttons |
|---|---|---|
| Morning, verdict as title *(ex. "Steady")*, or "Last night · Sleep 82" | Reports | |
| "Last night" when the guess is still pending; "Your scores are in — Guess first, then see them." | Today | |
| "This evening" (wind down) | Reports | |
| "Last week" | Reports | |
| "Your November" | Trends, month card open | |
| Journal reminder | Today + Check-in sheet on that date | |
| "Was this a workout?" | Activity on that date | "Yes, a walk", "Not a workout" |
| Experiment | Trends › Insights | |
| "Two-minute check" | PHQ-9 sheet | |
| "Back in your usual range" | Today | |
| Dose not logged | app as it was | "Taken" |
| "Ring battery 18 %", "Ring charged", "Ring not synced for 3 days" | app as it was (no link) | |

The low-battery and "not synced" notices carry no link. They should land on Settings › Ring.

### Home-screen widgets (outside the main app)
Ring widget (three rings, or Readiness alone; words in calm mode; "Guess first" while pending) and Mark widget (one tap logs a "thing to mark"). Both use the same fixed colour tokens, with `brandTile` as the dark background. Include them in the restyle.

### Without a server
Sleep/Activity/Body/Trends: large title and an empty state (cloud-off icon): "Scores need the backend" / "Set the server URL and token in Settings." Reports: "Reports need the backend". While the app is still checking, the page is blank.

---

## 2. Screen inventory

"Section" = 22 sp title above a white card. Every chart from the shared kit can be scrubbed: press and drag shows a marker with value and time, with a haptic tick.

### 2.1 Today (`TodayScreen.kt`)

| # | Card | Shows when | Content and example | Chart | Actions |
|---|---|---|---|---|---|
| 0 | **Set up Circa** (`:477`) | ring or server missing | Rows "Find your ring", "Connect the server", "About you"; green tick when done | – | rows → Settings Ring / Ring / You |
| 1 | Greeting, no card | always | "Good evening" / "Tuesday 22 December" / status: "Ring off since 14:05" or "Day 9 of 14 · learning your normal" | – | – |
| 2 | **Guess gate** (`:836`) | Guess first on and today not answered | "How recovered do you feel?", dial with "?" until touched, then *72* + "Steady" | 220 dp drag dial | "Lock it in" (dim until set), "Just show me". Only My day is shown below while pending |
| 3 | **Readiness** | after the guess, or guess off | See below | 220 dp ring, 20 dp stroke | tap ring = details; tap verdict = Reports |
| 4 | **Sleep and Activity rings** | scores exist | *82* "Sleep", *67* "Activity" | two 96 dp rings | tap one: grows to 168 dp with details |
| 5 | Footnote, no card | ring has a temperature sensor | "Skin temperature last night 35.4 °C · +0.3 °C from your usual" | – | – |
| 6 | **"Next" slot** | at most two of the list below | see below | – | – |
| 7 | **My day** | always | see below | tape + timeline | see below |

**Readiness card**
- Number 56 sp: *78*. "~78" when confidence is low (ring at 60 % opacity). "—" without data. Label "Readiness". Soft radial wash behind: green / yellow / pink by band.
- Under it, with a written report: verdict at 34 sp in its accent, "Push" / "Steady" / "Easy" / "Rest", a chevron and the first two sentences of the note.
- Without a report, the coach line: "Well recovered. A good day to push." (80+), "Recovered enough. Keep it steady." (60–79), "Take it easy today." (below 60), plus the weakest contributor: "Your heart rate variability is lower than usual."
- With a guess: "You said 70."
- **Calm mode**: a 220 dp open Circa mark that breathes slowly, with a word instead of a number. Tap shows the numbers.

**Score details** (inline expander, same for all three scores)
- "What is Readiness?" + explanation. Scale line: "80 or more is good, 60–79 fair, below 60 low…"
- Confidence icon (3 bars) with "…so this is a solid / fair / rough estimate."
- Contributors: name, 0–100, 4 dp bar; tap a row for an explanation.

| Score | Contributors |
|---|---|
| Readiness | Resting heart rate, HRV balance, Sleep, Sleep balance, Previous day activity, Activity balance, Recovery index |
| Sleep | Total sleep, Efficiency, Restfulness, REM, Deep, Timing, Regularity |
| Activity | Steps, Inactive hours, Calories, Goal days |

- Readiness only: "Your guesses" (sentence plus a 14-morning dumbbell chart, guess dot against score dot; "Guess on 5 mornings…" while learning), and a medication-baseline note for the first 60 days.

**The "Next" slot**, in priority order, two at most

| Card | Shows when | Content | Actions |
|---|---|---|---|
| **Body signals** (`:1487`) | elevated or high only | 3-segment bar + "Elevated"; "Some signs of strain." / "Clear signs of strain."; lines "Resting heart rate +6 bpm above your usual", "HRV 18 % below your usual", "Woke 25 min more than usual", "Skin temperature +0.4 °C…", "You logged alcohol yesterday, which can cause this."; "Based on 14 nights. Not medical advice." | "How this works" expander |
| └ **Last time** (inside it) | an earlier similar event exists | "After alcohol", walk-down dots chart, "Night 2: still above your usual.", "Last time (3 Nov): back to usual after 2 nights.", "Usually 1.5 nights for you.", your note | "Leave a note for next time" / "Edit note" → 280-character dialog |
| **Hold my place** | you fell asleep to audio, not dismissed | playback bar with a marker, title of the episode, "You fell asleep about 23 min in.", "It played on for 41 min." | "Jump there", "Open Spotify" (player name), × |
| **Evening question** | from 18:00, unanswered | "How did today actually go?" | pills Drained / OK / Strong |
| **Tonight** (`:1366`) | from 18:00, plan exists | "Tonight" / "In bed by 22:45" / "7 h 30 min + 20 min catch-up before your 07:00 alarm"; reasons; two what-if rings "Rest 74", "Train 62", "usually 68–80" | tap → Sleep tab |
| Tonight footnote | from 18:00, no plan | "Tonight: bed 22:30–23:15 suits you · 1 h 10 min sleep debt" | – |
| **Experiment row** | experiment running | "Experiment today: no coffee after 14:00" | → Insights |

**My day** (header "My day", "6 moments")
- *Card A, mini tape* (86 dp): row of FELT dots, a BODY row (pulse line, sleep shade, stress, workout bars), row of HAD squares, hour axis, dashed "now" line, hatched future. Below: "Last entry at 14:20" or "Nothing logged yet today", "Add the rest any time.", tinted pill **Fill in**. Tap anywhere opens the sheet.
- *Card B, timeline*: before noon first "Yesterday: alcohol. After it your sleep score is about 8 points lower." Then rows of time, 28 dp icon on a vertical rail, title: "07:12 Woke", "08:10 Dose · Active until about 14:00", "10:30 Coffee", "13:05 Walk 42 min", "14:20 Energy 4" *(ex.)*. "Also today" chips for things with no time. Full-width button **Edit day**.
- Tap an entry → dialog "Coffee · 10:30": Change time / Remove / Cancel.
- Empty: "Nothing yet today." / "Tap Fill in and it shows up here."

### 2.2 Fill in sheet (`DayTape.kt`)

1. Title "My day" + segmented Yesterday / Today (200 dp wide).
2. **Tape card**
   - Lens pill: "Now 14:32", or "≈ 10:30 morning". Tap it for a time picker. "Now ›" returns to now.
   - Tape, 168 dp high, 90 dp per hour, moves under a fixed centre lens (46×140 dp, `tint` outline). Drag or fling; it settles on 30-minute steps. Tap jumps to that point.
   - Three lanes. FELT: coloured circles. BODY: heart line, sleep shading "asleep", "woke 07:12", "stress high", workout bar. HAD: rounded squares. Beads are 26 dp and fan out inside the lens. The future is hatched, "later today".
   - Day-part pills: Morning, Midday, Afternoon, Evening, Late ("Now" as the last one for today).
3. **I felt** card ("right now" / "around 10:30")
   - Energy, 5 dots, "Flat" to "Wired". Mood, 5 dots, "Low" to "Good".
   - Tiles, 3 per row, round and coloured: Overstimulated, Numb, Anxious, Irritable, Focused, Foggy; then up to 3 of the user's own things (flag icon).
4. **Reply** card. Shows only at "now" after a hard feeling, energy ≤ 2 or mood ≤ 2. "6 h 40 min of sleep · awake 7 h · dose at 08:10, active until about 14:10 · no walk for 3 h"; "What would help right now?…" or "Last time you wrote: …". Actions: Leave a note, Breathe, Close.
5. **I had** card. Tiles, 4 per row, rounded squares: Coffee, Alcohol, Meal, Dose, Snack, Energy drink, Nicotine, Nap (each can be hidden in Settings).
6. Row "More about this day — Sick, travel, stress, blood pressure, a note" → Check-in.

A tap on a tile logs it at the lens time; a second tap removes it. The user logs in the evening, after the fact, so yesterday and earlier hours are the main case and "now" is the exception.

### 2.3 Check-in sheet (`TodayScreen.kt:1063`)

1. "Check-in" + segmented Yesterday / Today (opens on Yesterday before noon).
2. **Suggestion** (when the evening looked unusual): "Evening heart rate was +9 bpm. Any of these?" with dashed chips and "Neither".
3. **Switches**, each with an ⓘ that explains why: Alcohol? · Caffeine after 2 PM? · Late meal? · Workout? · Felt sick? · Travelled? · Stressful day?
4. **The day took**: Social / Sensory / Masking (dot scales).
5. **Medication?** (if turned on): switch, Dose time, Second dose, Remove, "+ Second dose".
6. **Medication today** (if a dose is logged): Focus, Appetite, Evening crash.
7. **Blood pressure**: SYS / DIA fields. Error: "Enter both numbers, for example 120 / 80."
8. **Note**, 200 characters. Everything autosaves after 1.2 s; there is no Save button.

Alcohol, late meal and dose can be logged here and as tiles in Fill in.

### 2.4 Sleep (`SleepScreen.kt`)

Top: day picker (‹ Today ›, 90 days back).

| # | Card | Content and example | Chart | Condition / actions |
|---|---|---|---|---|
| 1 | **Hero**, indigo gradient, no title | "Time asleep" *7 h 12 min*, "23:18 – 06:52". Tags "Edited by you", "Phone in bed · 14 min", "Ring was off 02:10 – 03:00", "+25 min nap" | 64 dp score ring *82* | "Use the ring's times" after an edit. Empty: "No sleep recorded" |
| 2 | **Body clock** | *1 h 10 min*, a sentence about the shift, "to Athens" *(ex.)* | flight arc | only when shifted ≥ 30 min |
| 3 | **Stages** | lanes Awake / REM / Light / Deep, heart line, "Low 49 bpm · 04:12" | hypnogram, 14 dp pills | touch shows stage and time |
| 4 | **Time in stages** | stacked bar; rows Awake *20 min*, REM *1 h 41 min*, Light *4 h 02 min*, Deep *1 h 09 min* | 12 dp stacked bar | tap a row for an explanation. Footnote: "The ring estimates stages from movement and heart rate. This is an approximation, not a sleep lab." |
| 5 | **Blood oxygen** | "Average 96 % · lowest 91 %", "2 dips below 90 %" | dots with a 90 % line | with data only |
| 6 | **Skin temperature** | *35.4 °C*, difference from usual | line + baseline band | temperature ring only |
| – | label "Your pattern" | grey 17 sp | – | |
| 7 | **Bedtime** | *22:45*, "In bed tonight · up at 07:00", best window | strip 8 PM–2 AM | learning: "Learning your best bedtime · 9/14 nights" |
| 8 | **Regularity** | "Regularity 82 · bed around 23:10, up around 06:55" | 7 rows of night bars over a band | learning: "Learning your rhythm · 3/4 nights…" |
| 9 | **Last 7 nights** | "2 h 10 min behind" or "Caught up" | 7 columns, dashed goal | – |

Dialog "Edit this night": Bed, Wake, Save.

### 2.5 Activity (`ActivityScreen.kt`)

Day picker first.

| # | Card | Content and example | Chart | Condition / actions |
|---|---|---|---|---|
| 1 | **Steps hero**, pink gradient | "Steps" *7,482 steps*, "94% of your 8,000 goal", "3 inactive hours" | 64 dp score ring; hourly columns, stubs when the ring was off | "No steps yet today" |
| 2 | **Distance** tile | *5.3 km* | – | half width |
| 3 | **Calories** tile | *312 kcal* | – | half width |
| 4 | **Cardio load** (small grey title inside) | *42* "of 35–60"; coach "Recovered — room for a bigger day."; "38 min in heart-rate zones" | 8 dp bar with a target band | tap: zones Easy / Light / Moderate / Hard / Max. "Learning your usual load · 3/5 days"; "Below your zones today"; "Set your birth year in Settings…" |
| 5 | **Workouts** | icon, "Walk · 42 min", "avg 102 bpm", "14:10–14:52 · max 141 · load 6 · noticed by your phone" (or "guessed") | expanded: 120 dp heart chart | tap to expand; "What was this?" (relabel); Edit for manual ones; "Add workout" → dialog Walk / Ride / Workout, Start, End |
| 6 | **Movement** (small grey title inside) | Still *9 h 20 min*, Moving *2 h 05 min* | 8 dp strip "00:00" to "24:00" | – |
| 7 | **Steps · 30 days** | Average, Baseline | columns | – |

### 2.6 Body › Heart (`HeartScreen.kt`)

Segmented control, then day picker.

| # | Card | Content and example | Chart | Condition / actions |
|---|---|---|---|---|
| 1 | **Heart rate** | "Latest" *72 bpm*, "Today · 51–128 bpm"; "Settling 22:10 · asleep 23:05"; "Dose 08:10 · active until ~14:10" | 24 h area line with shaded bands; legend Dose / Workout / Breathing / Settling | top-bar heart = measure |
| 2 | **Breathing** | "21:40 · 4 rounds · 1:16", "HR 72 → 64 · stress 48 → 31", before/after faces | 120 dp line | days with a session |
| 3 | **Resting heart rate · 30 days** | "Latest" *54 bpm*, "Baseline 56 bpm" | line + baseline band | – |
| 4 | **Heart rate variability · 30 days** | "Latest" *46 ms*, "Baseline 48 ms" | line + band | – |
| 5 | **Blood pressure · 30 days** | "Latest · Dec 20" *118/76 mmHg*, "From the cuff readings in your journal." | two lines | with readings. No way to add one here |

**Heart rate now sheet**: 160 dp ring sweep, live number, pulse wave, status line, button "Measure now" / "Measuring…" / "Measure again".

### 2.7 Body › Stress (`StressScreen.kt`)

| # | Card | Content and example | Chart | Condition / actions |
|---|---|---|---|---|
| 1 | **Resilience** | "Solid" (Limited / Adequate / Solid / Strong / Exceptional) + sentence | 5 capsules | tap → detail. Covers 14 days and ignores the date picker |
| – | **Breathe** button | full width, between cards | – | → Breathe |
| 2 | *(no title)* zones | Restored *3 h 30 min*, Relaxed *5 h 10 min*, Engaged *2 h*, Stressed *45 min* | 16 dp stacked bar | "No stress data yet today" |
| 3 | **Through the day** | level 0–100 | 48 columns coloured by zone | – |
| 4–6 | **Load and recovery** tiles | Daytime stress load *1 h 20 min*; Calm and still *55 min* "calm heart rate, little movement"; Mindful minutes *4 min* | – | hidden when all are zero |

**Resilience detail**: level, "Contributors" with bars, note, charts "Daytime stress load · hours" and "Readiness".

### 2.8 Body › Mind (`MindScreen.kt`)

No day picker.

| # | Card | Content and example | Chart | Condition / actions |
|---|---|---|---|---|
| 1 | **Mood** (title inside) | energy and mood 1–5, legend | two lines, dose steps, PHQ-9 dots | with entries |
| 2 | **Questionnaire** | "12 Dec — 7 of 27" rows | – | **tap a row = "Remove this result?"** dialog; "Answer now" |
| 3 | **Medication** | table With / Without / Change: Daytime HR *78 / 71 / +7 bpm*, Resting HR, HRV, Bedtime, Time asleep; table "By dose" | – | learning text; medication on |
| – | Button "Titration summary (PDF)" | – | – | also in Settings › Data |

Empty: "Nothing here yet".

**PHQ-9 sheet**: 92 % height. Cancel, "3 of 9", 3 dp progress bar; the lead-in, the item at 22 sp, four answer rows that move on by themselves; credit line. Result: a **safety card with a helpline link when item 9 is above zero** (must stay first and prominent), "7 of 27", band Minimal / Mild / Moderate / Moderately severe / Severe, "Down 2 from 9 on 28 Nov", "The questionnaire's bands, not a diagnosis."

### 2.9 Trends › Charts (`TrendsScreen.kt`)

1. Segmented Charts / Insights. 2. A second segmented 30 D / 90 D / 1 Y. 3. A scrolling row of 12 chips: Sleep, Readiness, Activity, Resting HR, HRV, Skin temp, Steps, Time asleep, Load, Calm and still, Mindful min, Fitness.

| # | Card | Content and example | Chart | Actions |
|---|---|---|---|---|
| 1 | **Metric chart** (title inside) | "Sleep score", "Average" *81*, "23 Nov – 22 Dec"; "In your journal: Alcohol ×3, …" | 220 dp area line or columns, dashed average, journal dots | scrub. "Not enough data yet" as plain text |
| 2 | **Last 7 days** (title inside) | 7 rings of 28 dp; Sleep *82* ▲2, Readiness *76* ▼1, Activity *70* ▲4; best and worst night; "Steps 52 k · Sleep 7 h 05 min avg" | mini rings | "Read the week" → Reports |
| 3 | **Month** (title inside) | closed: "December", "Sleep 78 · Readiness 74 · Activity 69"; learning: "Learning · 6/10 days". Open: month picker, averages, "Best week 8–14 Dec…", totals, workouts, "What held up:" | – | expand |

### 2.10 Trends › Insights (`InsightsScreen.kt`)

| # | Card | Content and example | Actions |
|---|---|---|---|
| 1 | **Experiment** | running: "Day 5 of 14 · watching deep sleep", "Today: no alcohol", strip of day coins. Finished: large difference | Stop; Run again / Done |
| 2 | **What affects you** | rows such as "Alcohol" with effect pills "Sleep −8", "HRV −12 %" *(ex.)*; "Not enough days yet: …" | expand; "Test it yourself" → dialog |
| 3 | **Things you mark** | hour-of-day line with stacks of dots, pills, sentences; the week before a sick day | – |

With no data the page is blank: no empty state.

### 2.11 Reports (`ReportScreen.kt`)

Day picker. Two columns from 600 dp width.

| # | Card | Content | Chart | Actions |
|---|---|---|---|---|
| 1 | **Today** hero (weekday for past days) | wash in the verdict's colour; verdict 34 sp; a rail of Morning note, event chips, Update notes, Evening note; advice rows with a check icon | readiness, 7 days | filled pill "Update me"; status "Nothing new since 14:10" / "Could not update just now." |
| 2 | **Last night** | note | hypnogram | – |
| 3 | **Yesterday** | note | stress or steps | – |
| 4 | **Tonight** | note; leaves once the evening note exists | bedtime strip | – |
| 5 | **Body signals** | note; "See a doctor if you feel unwell."; moves to second place when raised | strain, 14 days | – |
| 6 | **Last week** | first lines | – | → Week page |
| 7 | **Past weeks** row | – | – | → list → week |

- Writer off: "Turn on written reports" or "Download the model…". It opens the Settings **root**, not Settings › Reports (`ReportScreen.kt:1024-1027`).
- Footer: "Written on this phone by Gemma. Nothing left the device."
- Loading: grey skeleton bars, the only skeletons in the app. Empty: "No report yet" / "It fills in after the next sync."
- **Week page**: Overview, Sleep, Activity, Body, Mind, What went with what. Each is a note with its own canvas graph.

### 2.12 Breathe (`BreatheScreen.kt`)

| State | Content |
|---|---|
| Start | Card: 224 dp teal orb "4 · 7 · 8"; "In through the nose 4 s, hold 7 s, out through the mouth 8 s."; bar In 4 s / Hold 7 s / Out 8 s; "What the evidence says". Card Rounds, − 4 +, 3 to 12, "About 1:16". Card "How do you feel?", five faces. Button "Begin", at or below the fold |
| Running | orb grows and shrinks, phase word, count, pulse wave, round dots, "Round 2 of 4", "68 bpm · started at 74", Stop |
| Finished | 200 dp ring, time, rounds, "74 → 65 bpm", "Lowest 62 · after 58 s", "And now?" faces, Done |

### 2.13 Settings (`SettingsScreen.kt`)

Rows are 52 dp, grouped in white cards, footnote text under the group.

| Page | Top to bottom |
|---|---|
| **Root** | Ring card: 76 dp battery ring *64%*, name, "Synced 14:05" → Ring. Group: Ring "Every 15 min", You "8,000 steps". Group: Medication "08:00" / Off, Mind "2 things". Group: Notifications "12 on", Phone "2 on", Reports On / Off, Data (grey "Needs the server"). App mark, "Circa 5.10.0" |
| **Ring** | Last sync, Sync now, Sync every (5 / 15 / 30 / 60 min / Off, " · 30 min while charging") · **Rings** list · Automatic stress readings · **Setup**: Address, Scan for ring, server URL, Token, Android battery · **Developer**: Sync log, Ring lab, Clear cached data, Send all history |
| **You** | Birth year, Step goal, Sleep need · wake time weekdays / weekends · Calm mode · Guess first · **Workouts**: "Low-step sessions are" · My day tiles → |
| **My day tiles** | 8 switches: Coffee, Alcohol, Meal, Dose, Snack, Energy drink, Nicotine, Nap |
| **Medication** | I take medication · Name, Started on, Usual time, Active window · **Dose steps**: pill "30 mg" + date, delete; "Add dose step" |
| **Mind** | **Things to mark**: Thing 1–3 · **Questionnaire** switch |
| **Notifications** | *Morning*: Morning sleep, Journal check-in, Body signals, Back to normal, Experiment, Your week, Your month, Dose not logged. *Day*: Time to move, Workout check, No meal since dose, Ring battery. *Evening*: Wind down, Still up, Ring still off at bedtime |
| **Phone** | Phone as sleep sensor (+ Usage access) · Hold my place (+ Notification access) · Notice rides and walks · **Driving**: Car, facts about right now |
| **Reports** | Write reports · Your name · Written by (This phone / OpenRouter / Anthropic / OpenAI) · model download rows, or key + Model · Test |
| **Data** | Share report, Export CSV · Titration PDF |
| **Sync log** | Refresh, Sync now, Clear log; monospace lines |

**Ring lab** (`RingLabScreen.kt`): for the developer. Groups Raw motion (label pills walk / run / ride / desk / other, record), Light, Record beats, Firmware (ring and hardware version, battery, choose a file, install with progress, go to rescue), Memory dump, recordings list. Groups depend on the ring's firmware; otherwise an "unsupported" text. Dialogs: Install, Go to rescue, Delete recordings. During an install, Back is blocked.

---

## 3. Design tokens in use

### Colours (`Theme.kt:145-275`)

**Neutral and interactive**

| Token | Light | Dark | Use |
|---|---|---|---|
| background | F2F2F7 | 000000 | page, sheets |
| card | FFFFFF | 1C1C1E | cards, dialogs, holes in dots, ink on tint |
| label | 000000 | FFFFFF | text |
| secondaryLabel | 8E8E93 | 8E8E93 | captions, axes, off icons |
| separator | 4A3C3C43 | 99545458 | hairlines, chart grid |
| tint | 007AFF | 0A84FF | links, buttons, selected tab, now line |
| tabBar | E6F9F9F9 | E6161618 | tab bar, collapsed top bar |
| cardStroke | 0A000000 | 0FFFFFFF | 1 dp card outline |
| emptySegment | 298E8E93 | 598E8E93 | unfilled bars and capsules |
| brandTile | 0B0B10 | 0B0B10 | app mark, dark widget background |

**Scores and body**

| Token | Light | Dark | Use |
|---|---|---|---|
| sleep, stageDeep | 5E5CE6 | same | Sleep score, deep sleep, "Rest" |
| readiness, zoneRestored | 30D158 | same | Readiness, restored, "Steady", switch on |
| activity | FF375F | same | Activity, steps, "Push", **and error text** |
| sleepLight / readinessLight / activityLight / heartLight | 8E8CFF / 7CF2A2 / FF7A9A / FF6B8A | same | gradient ends |
| heart | FF2D55 | same | heart rate, dose and workout bands |
| hrv, stageRem, zoneRelaxed | 64D2FF | same | HRV, REM, relaxed |
| stageCore ("Light") | 0A84FF | same | light sleep |
| stageAwake, zoneStressed, signalHigh | FF9F0A | same | awake, stressed, high strain |
| zoneEngaged, signalElevated | FFD60A | same | engaged, elevated, skin temperature line |
| signalCalm | 30D158 | same | calm strain |
| breathe / breatheLight | 00C7BE / 5CE1DA | 63E6E2 / B0F5F2 | Breathe, "Easy" |
| pill | 30B0C7 | 40C8E0 | dose |
| mind | AF52DE | BF5AF2 | PHQ-9 |
| goodText / badText | 1F7A35 / C93400 | 30D158 / FF9F0A | change up / change down, destructive |

**Feelings**

| Token | Light | Dark |
|---|---|---|
| energy | FF9500 | FF9F0A |
| mood | 34C759 | 30D158 |
| overstimulated | 5856D6 | 5E5CE6 |
| numb | A2845E | AC8E68 |
| anxious | AF52DE | BF5AF2 |
| irritable | FF3B30 | FF453A |
| focused | 32ADE6 | 64D2FF |
| foggy | 8A94A6 | 98A2B3 |

**Washes**

| Token | Light | Dark | Use |
|---|---|---|---|
| moodGood / Fair / Low | green / yellow / pink 10 % | same | Readiness card |
| pushWash, steadyWash | pink, green 12 % | 18 % | Reports hero |
| easyWash | 1F00C7BE | 2E63E6E2 | Reports hero |
| restWash | indigo 12 % | 22 % | Reports hero |
| nightTop → nightBottom | indigo 12 % → clear | indigo 12 % → 1F000000 | Sleep hero |
| sleepBand | indigo 12 % | 30 % | regularity band |

**One colour, several meanings:** pink = activity, "Push", low band, errors. Orange = awake, stressed, high, energy, dark-mode destructive. Cyan = REM, HRV, relaxed, focused. Green = Readiness, restored, mood, "up", switches. Indigo = Sleep, deep, overstimulated. Purple = PHQ-9 and anxious.

### Type

| Token | Font | Size / line | Weight | Use |
|---|---|---|---|---|
| display | Nunito | 56/60, −1 | ExtraBold | Readiness number |
| largeTitle | Nunito | 34/41, +0.4 | Bold | screen title, card numbers, verdict |
| title | Nunito | 22/28 | Bold | section titles, tile values |
| headline | platform sans | 17/22 | SemiBold | row titles, buttons |
| body | platform sans | 17/22 | Regular | text |
| note | platform sans | 17/25 | Regular | report notes |
| subhead | platform sans | 15/20 | Regular | captions |
| footnote | platform sans | 13/18 | Regular | footers, axes |
| tab | platform sans | 10/12 | Medium | tab labels |

Bundled: Nunito Bold and ExtraBold only.

### Shape and space
- Radii: card 14 dp, small 10 dp (`Theme.kt:315-316`). Loose radii in use: 2, 6, 7, 8, 8.5, 16, and full pills. Sheets have 14 dp top corners.
- Space: xs 4, s 8, m 12, l 16, xl 20. Page side padding 16; 20 between cards; 16 inside cards.
- Cards: flat, 1 dp stroke, no elevation.

### Shared components

| Component | Look |
|---|---|
| `InsetCard` | card fill, 14 dp radius, 1 dp stroke |
| `Section` | 22 sp title above a card |
| `LargeTitleScaffold` | see section 1 |
| `ScoreRing` | 12 % track, sweep gradient, round cap, glow from 120 dp; spring fill |
| `CountUp` | number counts up in 600 ms |
| `Value` | 34 sp number + grey 17 sp unit |
| `TrendCard` | Section + "Latest", value, "Baseline 58 bpm", line with a 22 dp baseline band |
| `Chart` | 180 dp default, 2.5 dp line or 9 dp columns, grid hairlines, left axis |
| `DayPicker` | 44 dp chevrons around "Today" / "Yesterday" / "Tue 5 Nov" |
| `Segmented` (`TrendsScreen.kt:427`) | 32 dp, grey track, raised white thumb |
| `TintButton` | full width, 12 % tint fill, 10 dp radius, 17 sp |
| `ExpandChevron` | 20 dp, turns 90° |
| `EmptyState` | 56 dp tile, 28 dp icon, title, one line |
| `SettingsGroup` + rows (`SettingsScreen.kt:1288-1486`) | 52 dp rows: value, field, chevron, switch, button |
| `TimePickDialog` (`TodayScreen.kt:1422`) | M3 clock dial, recoloured |
| `iosSwitchColors` (`TodayScreen.kt:1305`) | green track, white knob |

Icons: Material Icons Rounded; outlined only for unselected tabs. Some symbols are text: "ⓘ", "›", "‹", "✓", "▲▼", "−", "+".

### Modes
- **Calm mode** (Settings › You): Today and the widget only. Readiness turns into the breathing mark with Ready / Steady / Take it easy. Small rings become pills "Sleep · Fair" (Solid / Fair / Light; Active / Moderate / Light). The guess dial shows words. Thresholds 85 and 70, while score bands use 80 and 60. Sleep, Activity, Trends and Reports still show numbers.
- **Reduce motion** (system animator scale 0): rings, counts and chevrons snap, no fades or page transitions; the orb fades instead of growing; the pulse wave steps; skeletons stay still. Missed: month chevron (`TrendsScreen.kt:340`).
- **Dark**: follows the system. **Clock**: follows 12/24 h, with the exceptions in section 4.

---

## 4. Inconsistencies

### Cards and titles
| Problem | Where |
|---|---|
| **Card titles come in six styles**: 22 sp above the card (`Section`); 17 sp inside; 13 sp grey inside; 15 sp coloured inside; hand-built 22 sp copies of `Section`; none | above: `SleepScreen.kt:239`; 17 sp: `TrendsScreen.kt:196,253,344`, `MindScreen.kt:219`; 13 sp: `ActivityScreen.kt:364,416`; coloured: `TodayScreen.kt:1366`; copies: `TodayScreen.kt:600`, `StressScreen.kt:158`, `InsightsScreen.kt:109,163`; none: `StressScreen.kt:128`, Readiness, hero cards |
| Group label "Your pattern" is smaller than the titles beneath it | `SleepScreen.kt:278` |
| Tile component written twice | `ActivityScreen.kt:343`, `StressScreen.kt:159-170` |
| Big number + unit rebuilt with a literal 17 sp | `Theme.kt:612` against `ActivityScreen.kt:156`, `SleepScreen.kt:208`, `HeartScreen.kt:398`, `TrendsScreen.kt:201` |

### Buttons, chips, selectors
| Problem | Where |
|---|---|
| Seven button looks: tinted full width, settings row, plain text, filled pill, tinted pill, hand-built copy, dialog row | `TintButton`; "Just show me" `TodayScreen.kt`; "Update me" `ReportScreen.kt:996`; "Fill in" `DayTape.kt:389`; Measure `HeartScreen.kt:307` |
| Small touch target: "Stop" experiment | `InsightsScreen.kt:327` |
| Pill padding in nine sizes | 12×6 `TodayScreen.kt:1026`; 14×9 `:422,1055`, `InsightsScreen.kt:275`; 10×4 `InsightsScreen.kt:221,495`; 10×3 `SettingsScreen.kt:637`; 8×2 `MindScreen.kt:396`; 14×7 `TrendsScreen.kt:181`; 16×12 `TodayScreen.kt:703`; 30 dp high `DayTape.kt:596`; 9 `RingLabScreen.kt:351` |
| Tinted fills at 10, 12, 14, 16, 18 and 35 % | across files |
| Single choice made in four ways: segmented, chip row, dialog list with "✓", pills | dialog lists `SettingsScreen.kt:828-952`, `ActivityScreen.kt:226,294`, `CloudModelRows.kt:119` |
| Date controls: day picker, month picker, segmented Yesterday/Today, system date picker | `Theme.kt:586`, `TrendsScreen.kt:413`, `DayTape.kt:421`, `SettingsScreen.kt:983` |

### Icons, chevrons, radii
| Problem | Where |
|---|---|
| Icon tiles of 24, 26, 28, 30, 52 and 56 dp with radii 6, 7, 8, 16 or circle | `ReportScreen.kt:293,441,741`, `TodayScreen.kt:634,1716`, `SettingsScreen.kt:1294`, `Theme.kt:556` |
| Chevron as an icon or as the text "›" | text: `SettingsScreen.kt:1437`, `PhqSheet.kt:202`, `CloudModelRows.kt:71` |
| Expander chevron made three times; one has no animation, one ignores reduce motion | `ActivityScreen.kt:531`, `TrendsScreen.kt:340` |
| Radius literals next to the tokens | sheets `TodayScreen.kt:1070`, `DayTape.kt:414`, `HeartScreen.kt:251`, `PhqSheet.kt:133`; fields `PhqSheet.kt:142`, `CloudModelRows.kt:137`, `SettingsScreen.kt:445` |
| Contributor bar: 2 dp radius in one place, full round in the other | `TodayScreen.kt:1875`, `StressScreen.kt:326` |
| Three kinds of capsule row | `TodayScreen.kt:1492`, `StressScreen.kt:258`, `BreatheScreen.kt:344` |

### Charts
| Problem | Where |
|---|---|
| Straight-segment lines on most cards, smoothed on Resilience and report graphs | `Charts.kt:128`, `StressScreen.kt:361` |
| Heights 120, 140, 160, 180, 200, 220; column widths 4, 8, 9, 12, 18 | several |
| Stacked bar 12 dp flat against 16 dp gradient | `SleepScreen.kt:250`, `StressScreen.kt:134` |
| Steps axis "8,000" or "8k"; totals "52 k" | `Theme.kt:749`; `TrendsScreen.kt:490`, `ReportScreen.kt:642`; `TrendsScreen.kt:302` |
| Date axis "d MMM" or "MMM d" | "MMM d": `HeartScreen.kt:389`, `StressScreen.kt:366`, `MindScreen.kt:195`; elsewhere "d MMM" |
| 24 h labels that ignore the 12 h setting | `ActivityScreen.kt:382`, `DayTape.kt:375,705`, `InsightsScreen.kt:254`; the reverse, "2 PM", at `TodayScreen.kt:1001` |
| Baseline drawn as a band, a dashed line or text | `TrendCard`, Trends chart, Steps · 30 days |
| Legends written four times | `HeartScreen.kt:221,403`, `MindScreen.kt:222`, `SleepScreen.kt:628` |

### Numbers and text
| Problem | Where |
|---|---|
| "94%" or "96 %" | no space: `ActivityScreen.kt:160`, `SettingsScreen.kt:391`; space: `SleepScreen.kt:651`, `InsightsScreen.kt:445` |
| Missing value "—" or "–" | "–": `TrendsScreen.kt:262,319`, widget; "—": Today, Heart, `StressScreen.kt:164` |
| Four text sizes outside the scale in the tape: 8.5, 9.5, 10.5, 11.5 sp, too small to read easily | `DayTape.kt:325,350,375,601,699` |
| "Mark doses on the Heart screen": old text | `SettingsScreen.kt:607`, `TodayScreen.kt:1013` |
| Score words use 85/70 and score bands 80/60 | `TodayScreen.kt:928` |

### Colour and state
| Problem | Where |
|---|---|
| **Errors are written in Activity pink**; destructive actions in orange or pink; some errors in grey | pink: `TodayScreen.kt:1242`, `SettingsScreen.kt:1408`, `CloudModelRows.kt:91,129`, `ReportModel.kt:146`, `RingLabScreen.kt:547,560`; grey: `SleepScreen.kt:350`, `BreatheScreen.kt:259` |
| Workout icon is heart red on Activity and activity pink on Today; on the heart chart dose and workout share one colour | `ActivityScreen.kt:523`, `TodayScreen.kt:589` |
| **Dialogs in the wrong palette**: no container colour, so M3's default lilac shows | `SettingsScreen.kt:828,1003`, `RingLabScreen.kt:525,551,564` |
| `Color.White` on a chip | `TrendsScreen.kt:178` |
| Four loading/empty styles: `EmptyState`, plain text, blank, skeleton | plain: `TrendsScreen.kt:191`, `SettingsScreen.kt:1333`; blank: Insights and all tabs while loading; skeleton: Reports |
| Report event chips know only the old four feelings; the six new ones get a generic icon | `ReportScreen.kt:421` |
| No confirmation: Clear cached data, Send all history, delete dose step, delete model (the last is not even coloured as destructive). Removing a questionnaire does ask | `SettingsScreen.kt:520,525,641`, `ReportModel.kt:128`; asks: `MindScreen.kt:160` |
| Grey captions are low contrast: about 3.3:1 on white, 2.9:1 on the page (4.5:1 needed) | `secondaryLabel` everywhere |

---

## 5. Placement problems

Ranked by how much each fix helps.

| Rank | Problem | Proposed move |
|---|---|---|
| 1 | **Logging has three doors and duplicates.** "Fill in", "Edit day" and "More about this day" open two sheets; alcohol, meal and dose are in both | One sheet, one button. Check-in becomes the lower half of Fill in ("The whole day"): sick, travelled, stressful, social/sensory/masking, medication effects, blood pressure, note. Drop the switches a tile already covers; keep the suggestion chips at the top. Open on the day being filled in, not on "now" |
| 2 | **Reports is hidden.** It opens only from the verdict word on Today and a link in Trends | A clear "Read today's report" row in the Readiness card, and a Reports icon in Today's top bar |
| 3 | **Settings groups by how it was built.** Server under Ring; wake times, calm mode and tiles under You; tiles on one page and "things to mark" on another | Regroup, see below |
| 4 | **My day is two cards and sits last.** Tape and timeline show the same entries; in the evening it is the main task | One card: tape on top, timeline below (last 3 entries, expandable), one button. From 18:00 move it to just below the scores |
| 5 | **Trends hides its summaries.** Two segmented controls and 12 chips, then the week and month under the chart | Last 7 days first, then month, then the chart explorer. Range moves into the chart card; metrics grouped Sleep / Recovery / Activity / Mind |
| 6 | **Stress opens with a 14-day card under a day picker**, with a button wedged between cards | Day's zones first, merged with Through the day; tiles; then Breathe; Resilience last under "Last 14 days" |
| 7 | **Bedtime tonight appears in three places**, including on past nights in Sleep | Tonight on Today (evening) and in Reports. Sleep shows it only when the picker is on today |
| 8 | Stages and Time in stages are two cards about one thing | Merge: hypnogram, then the bar and four rows |
| 9 | Skin temperature is a loose line on Today | Remove; Sleep has the card, and Body signals reports a real change |
| 10 | Blood pressure can be read on Heart but entered only deep in Check-in | "Add reading" on the Heart card; show the card even when empty |
| 11 | The 30-day cards on Heart and Activity repeat Trends | Shrink to one compact row each (value, change, sparkline) that opens the metric in Trends |
| 12 | The week exists twice: Last 7 days in Trends, Last week in Reports | Keep both, name them apart ("Last 7 days" rolling, "Week report" Mon–Sun), link from the card |
| 13 | Titration PDF is in Body › Mind and Settings › Data | Keep it in Mind |
| 14 | Breathe is reachable only from Stress and the reply card | Also a shortcut on Today; correct back label |
| 15 | Tapping a questionnaire row offers only to remove it | Tap opens the result with its band; remove moves to a menu, confirmation kept |
| 16 | "Turn on written reports" opens the Settings root | Open Settings › Reports |
| 17 | Denied notification permission is only a footer | Banner with "Open Android settings" at the top of Notifications |
| 18 | "Begin" on Breathe is at or below the fold | Fixed button at the bottom; the evidence text goes to the end |

### Proposed order per tab

| View | Order |
|---|---|
| **Today** (morning, day) | greeting + status → set-up (if needed) → guess, or Readiness with verdict and report link → Sleep and Activity → next slot → My day |
| **Today** (from 18:00) | greeting → Readiness → Sleep and Activity → My day → evening question → Tonight → other next items. Raised Body signals stay directly under Readiness at any hour |
| **Sleep** | day picker → hero → stages (merged) → night vitals (blood oxygen, skin temperature) → body clock (if shifted) → *Your pattern*: tonight (today only), regularity, last 7 nights |
| **Activity** | day picker → steps hero with hourly chart → distance and calories → workouts → cardio load → movement → 30-day row |
| **Body › Heart** | day picker → heart rate + Measure → breathing sessions → blood pressure with Add → *Last 30 days*: resting heart rate, HRV |
| **Body › Stress** | day picker → zones with the day chart → load and recovery → Breathe → *Last 14 days*: Resilience |
| **Body › Mind** | mood → questionnaire → medication → titration PDF |
| **Trends › Charts** | last 7 days → month → chart explorer |
| **Trends › Insights** | running experiment → what affects you → things you mark; add an empty state |
| **Reports** | verdict and notes → raised body signals → last night → yesterday → tonight → week reports |

### Proposed Settings

| Page | Contents | From |
|---|---|---|
| Header card | ring battery, name, last sync, "Sync now" | Root |
| **Ring** | sync interval, rings, scan, address, stress readings, Android battery | Ring |
| **You** | birth year, step goal, sleep need, wake times, low-step sessions | You |
| **Today and logging** | calm mode, guess first, My day tiles, things to mark | You, Mind |
| **Medication and mind** | medication, dose steps, questionnaire | Medication, Mind |
| **Reports** | as now | Reports |
| **Notifications** | as now, plus permission banner | Notifications |
| **Phone sensors** | sleep sensor, hold my place, rides and walks, car | Phone |
| **Server and data** | URL, token, share report, CSV, clear cache, send all history (both with confirmation) | Ring, Data |
| **About** | version; Developer: sync log, ring lab | Ring |

---

## 6. What a move to M3 dynamic colour touches

### Today's use of Material roles
Only `Theme.kt:354-358` sets roles: `primary`, `background`, `surface`, `onBackground`, `onSurface`. No screen reads `MaterialTheme.colorScheme`; all use `AppTheme.colors`. So one mapping inside `AppColors` recolours most of the app. Roles nobody set leak the M3 baseline palette in five dialogs (section 4).

### Mapping for neutral tokens

| Token | M3 role |
|---|---|
| background | `surface` (or `surfaceContainerLow`) |
| card | `surfaceContainer` / `surfaceContainerHigh`; `surfaceBright` for light |
| label / secondaryLabel | `onSurface` / `onSurfaceVariant` (also fixes contrast) |
| separator, cardStroke | `outlineVariant`; the stroke can go |
| tint | `primary` |
| 12 % tint fill, selected chip, tab indicator | `secondaryContainer` + `onSecondaryContainer` |
| filled button | `primary` + `onPrimary` |
| emptySegment, tracks | `surfaceContainerHighest` |
| tabBar | `surfaceContainer`, no blur |
| switches | `primary` instead of green |
| error text, destructive | `error`, `errorContainer` (**new**; replaces pink) |

### Colours that carry meaning: keep the hue
Shift them slightly towards the wallpaper (harmonise) at most. Each needs a light and dark tone, a container tone and an "on" tone; today most have one value for both themes.

| Group | Hues that must stay recognisable | Watch for |
|---|---|---|
| Sleep stages | orange awake, cyan REM, blue light, indigo deep | must differ from each other, also after harmonising; keep the lane labels |
| Heart | red | separate it from Activity pink and from `error`: three reds today |
| Scores | indigo Sleep, green Readiness, pink Activity | – |
| Score bands and strain | green / yellow / orange | yellow on a light surface is hard to see; always add a word |
| Stress zones | green / cyan / yellow / orange | – |
| Verdicts | pink Push, green Steady, teal Easy, indigo Rest | pink also means "low" on Readiness: a "Push" day looks like a warning |
| Feelings | eight colours | always with an icon and a label |
| Dose, Breathe, PHQ-9 | teal-blue, teal, purple | Breathe and dose are close |
| Up / down | green / orange | keep the ▲▼ |

A wallpaper can make `primary` land on any of these (a green primary looks like Readiness). Buttons and links should therefore differ from data by shape and place, not only by hue.

### Code that assumes a white card on a grey page

| Assumption | Where |
|---|---|
| "White on colour" is worked out from page brightness; needs real `on…` roles | `TodayScreen.kt:1042,1307,1426`, `DayTape.kt:559,748`, `TrendsScreen.kt:429`, `SettingsScreen.kt:1463`, `ReportScreen.kt:370` |
| Card colour used as text or icon colour on a selected tile | `TodayScreen.kt:1687,1719` |
| Holes and outlines painted in the card colour; break if the card has a gradient or another container | `Theme.kt:444`, `TodayScreen.kt:828,905`, `SleepScreen.kt:431,544,623`, `DayTape.kt:364,368,743`, `Charts.kt:66,73`, `ReportScreen.kt:645` |
| Tape edges fade to the card colour | `DayTape.kt:758-759` |
| Washes of 10–12 % tuned for white; muddy on a tinted surface | hero cards, Readiness, Reports |
| Ring track is 12 % of its own colour | `ScoreRing`; use a container tone |
| Glow behind large rings | `ScoreRing`; reads poorly on tinted surfaces, consider dropping |
| Sheets use the page colour with cards inside | all four sheets; with M3, sheet = `surfaceContainerLow`, cards one step higher |
| Pure black dark page | dynamic dark surfaces are tinted dark grey; decide whether to keep black |
| No elevation, only a 1 dp stroke | cards must separate by container tone |
| Fixed colours by design | PDF exports (`SettingsScreen.kt:1032-1034`) stay on paper colours; `brandTile` and the launcher icon stay |

### M3 Expressive replacements

| Now | Expressive component |
|---|---|
| Large title that collapses to a centred bar | large flexible top app bar; arrow icon instead of "‹ Today" text (ends the wrong-label problem) |
| Tab bar | short navigation bar with a pill indicator |
| Segmented control | connected button group |
| Pills and chips | filter / assist chips, one size |
| `TintButton`, "Update me", "Fill in" | tonal and filled buttons; "Fill in" could be an extended FAB on Today |
| Settings groups | segmented list items with M3 switches |
| Choice dialogs with "✓" | radio lists or menus |
| Blank loading pages | loading indicator or skeletons everywhere |
| Springs and count-ups | expressive motion scheme; keep the reduce-motion branches |
