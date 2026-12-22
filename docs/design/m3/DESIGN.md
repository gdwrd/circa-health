# Circa on Material 3 Expressive: the design

Status: proposal for the user to review (2026-12-22). Mockups of every tab and of Settings are the HTML files in
this folder. Nothing in `app/` has changed. Sources: an audit of every screen in `ui/` (app 5.10.0), research on
Material 3 Expressive, on the best health apps and on identity inside dynamic colour, and three separate concept
sketches. This file is the single description of the look; the mockups follow it.

## The character: arc, gap, dot

Every colour comes from the wallpaper, so the app cannot be known by a colour. It is known by one drawing habit,
taken from its own logo (an open ring with a dot at the gap) and from its name (circa: about, approximately; and
circadian: the day):

> A stroke shows what is known. A gap shows what is not known yet. A dot shows today, or now.

Five rules follow from it.

1. **Colour is yours, form is ours.** Colour roles only; meaning lives in shape, position and words. No red or
   green verdicts. `error` is for faults (sync failed, ring not found), never for a low score.
2. **Approximately, honestly.** An estimate says it is one. A measured value does not need to.
3. **One day, one line.** The day is a stroke from midnight to now that ends in a dot. The score ring is the same
   stroke bent round.
4. **A word before a number.** "Steady", "in your usual", "a little above" come first; the figure is second.
5. **Calm.** Things move once, when new data arrives. Nothing loops, bounces, celebrates or scolds.

## The four signature elements

Everything else is stock Material 3 Expressive.

### 1. The open stroke

One stroke with four parts, in every size:

| Part | Drawn as | Means |
|---|---|---|
| track | 2 dp hairline, `outlineVariant` | the scale, or the hours of the day |
| stroke | thick, round caps, `primary` | what is known: the score reached, time asleep, a walk |
| gap | nothing | what is not known: the hours ahead, ring off, an estimate that is still rough |
| dot | filled circle, `primary`, lands last | today's value, or now |

- **As a ring** (scores): written like the letter C. It starts at 1 o'clock and runs anticlockwise over the top,
  down the left side and along the bottom. The track covers 300°; the 60° at the upper right never fills, so a
  score of 100 still looks like the logo. The stroke ends short of the dot. The distance between the end of the
  stroke and the dot is how sure the app is (the existing confidence: solid, fair, rough = narrow, medium, wide).
  No closed circle appears anywhere in the app.
- **Laid flat** (the day line): the 24 hours from left to right. Night asleep is the thick stroke, the waking day
  a thinner one, time with the ring off is a gap, now is the dot, the hours ahead are an open hairline. A workout
  is a short thick stroke with crisp ends, because its start and end are known.
- **States**: loading and syncing are the gap travelling once round the ring; empty is a hairline with no dot;
  "learning your normal" is a wide gap that narrows as nights arrive ("9 of 14 nights").
- **Where**: the three scores, the day line on Today and in the Fill in sheet, the day strip, the 7-day rows, the
  ring battery in Settings, the Today icon in the toolbar, the home-screen widgets. Never as decoration: if the
  ring carries no state, it is not drawn.

### 2. The usual band

Every value that has a personal baseline is drawn the same way: a hairline track, a soft swell on it where the
last 14 days usually fall (the stroke thickening: "thick is your usual"), and a dot for today. A word reads the
position: "below your usual", "in your usual", "a little above". The figure and unit stand beside it.

It appears under every score, in every vitals row, in the contributors of a score ("why this score"), as the band
behind every chart line, and as the week view in Trends (one row per metric, seven dots on that metric's band).

### 3. Shapes are what you told it

The Material shape library is used for one job: **things that come from you are shapes; things the ring measured
are strokes.** That separates the diary from the sensor without colour.

| Family | Material shape | Used for |
|---|---|---|
| Drink | `Cookie9Sided` | coffee, energy drink, alcohol |
| Food | `Cookie4Sided` | meal, snack |
| Dose | `Pill` | medication dose, nicotine |
| Rest | `Oval` | nap |
| Feeling | `Flower` | energy, mood and the six feelings |
| Your own mark | `Gem` | the user's "things to mark" |

Shapes carry a plain Material Symbols icon and sit in `secondaryContainer` (feelings in `tertiaryContainer`).
In Settings, the leading icon of a row uses the shape of its subject (logging rows a cookie, medication a pill,
mind a flower, the ring an open ring) and a plain circle otherwise. No other use of expressive shapes: cards,
buttons and sheets keep the ordinary corner scale.

### 4. The circa number

- An estimate carries a small "c." before it, in `onSurfaceVariant`: "c. 78", "c. 7 h 10", "in bed by c. 22:45".
  A measured, counted or hand-entered value is bare: "54 bpm", "6,340 steps". When the user edits a night, its
  "c." goes away.
- Estimates are rounded to what is known: scores whole, estimated durations to 5 minutes, no decimals.
- Beside a baselined figure: its usual range, "usual 70–84".
- Hero figures use one numeral style: display size, weight 600, rounded terminals, tabular figures.
- Voice: say what was measured, then what is usual, then stop. British spelling, sentence case, no exclamation
  marks. Never "great", "poor", "bad", "fail", "streak", "goal reached". Admit not knowing: "The ring was off
  16:05–16:40. That part of the day is blank, not zero."

## Motion

- **Settle** (the one signature motion): when new data arrives the stroke draws along its track on the spatial
  spring, and the dot lands last with one small overshoot. Once per new value, not on every visit. Digits never
  count up.
- **Unroll** (the one custom transition): opening My day from the Today ring straightens the arc into the day
  line; going back curls it up.
- Everything else uses the theme's motion scheme: standard for lists and pages, the press shape-morph on buttons.
- Reduce motion and calm mode: the final state is drawn at once.

## Material 3 Expressive, as used

| Need | Component |
|---|---|
| Navigation between the five tabs | floating toolbar, bottom centre; five icons, the selected one a `primary` pill with its label; content scrolls under it. The Today icon is the open ring |
| Title | large flexible top app bar with a subtitle (the date and "synced 19:32"); it collapses on scroll. Actions are round tonal icon buttons. Back is an arrow button, never a text label |
| Heart · Stress · Mind, Charts · Insights, 30 D · 90 D · 1 Y, System · Light · Dark | connected button group; one size everywhere |
| Lists (vitals, workouts, settings) | grouped list: rows in one group 2 dp apart, outer corners 24 dp, inner corners 4 dp, `surfaceContainer`; leading 40 dp shape or circle, trailing value, chevron or switch (with icon in the thumb) |
| Cards | 28 dp corners, no stroke, no shadow; separated by container tone. Page `surface`, cards `surfaceContainer`, the one emphasised card of a screen `primaryContainer` or `secondaryContainer` |
| Section header | title-small in `primary`, 20 dp from the edge, above its group |
| Main action of a screen | one filled button (`primary`); others tonal or text |
| Filters and tags | filter and assist chips, one height (32 dp) |
| Sheets | bottom sheet on `surfaceContainerLow`, cards inside one step higher |
| Breathing exercise | the only place a shape moves continuously, and the only wavy progress |
| Loading | the open ring's travelling gap. The stock loading indicator is not used |

Type: Google Sans Flex (Roboto Flex as fallback). Screen titles and hero figures use the emphasized styles; body
text is the Material default. Dark theme uses the dynamic dark surfaces; "Pure black" is a switch in Appearance.

Two knowing departures from Material's own guidance:

- Main navigation is a floating toolbar, as in the apps the user chose as reference. Material puts main
  navigation in a labelled navigation bar (`ShortNavigationBar`) and keeps the floating toolbar for the actions
  of a page. If four unlabelled icons prove hard to learn, the short navigation bar with the same icons is the
  fallback.
- Sleep stages, heart rate and stress zones give up their fixed hues. Harmonising a fixed red with a green
  wallpaper gives a muddy orange, so the choice is between hues that ignore the wallpaper and no hues at all;
  this design takes the second and carries the category by position, tone and label.

## Colour roles

| Thing | Role |
|---|---|
| page / card / raised card / track fill | `surface` / `surfaceContainer` / `surfaceContainerHigh` / `surfaceContainerHighest` |
| text / secondary text | `onSurface` / `onSurfaceVariant` |
| measured series, strokes, dots, main button | `primary` |
| usual band, diary shapes, selected chip | `secondaryContainer` with `onSecondaryContainer` |
| second series, workouts, feelings, REM | `tertiary`, `tertiaryContainer` |
| hairlines, tracks, gaps drawn as dotted line | `outlineVariant` (`outline` when it must be seen) |
| faults only | `error`, `errorContainer` |

Categories that used to have a fixed hue become steps of one role plus a position: sleep stages are four lanes
(awake on top, deep at the bottom) in `outline`, `tertiary`, a mid tone of `primary` and `primary`; stress zones
are four tones of `primary` from light (restored) to dark (stressed). Every category also has its label.

## One layout for every tab

The same thing is in the same place on every tab:

1. Top app bar: title, subtitle, actions (Settings on every tab; one more that belongs to the tab).
2. **Day strip** on the day-scoped tabs (Sleep, Activity, Body): the last seven days as small open rings of that
   tab's score, the chosen day in a pill, today with its dot. It replaces the "‹ Today ›" picker and is the one
   shared date.
3. **Hero**: the answer to the tab's question as a word, a figure and its usual band. One hero per screen.
4. **The day**: what happened, on the shared 24-hour axis (00, 06, 12, 18, 24), with the dot at now.
5. **Details**: grouped rows, each a value on its usual band.
6. **Your pattern**: the longer view as compact rows (value, change, sparkline) that open the metric in Trends.
7. Foot line: where the numbers came from ("Ring R09 · synced 19:32 · 14 of 14 nights in your baseline").

| Tab | Question | Order of content |
|---|---|---|
| **Today** | How am I, and what now? | Readiness ring with word, sentence and usual band; "why" expands in place; "Read today's report". Sleep and Activity as two small rings. Next (two cards at most: raised body signals, tonight, experiment). **My day**: one card with the day line, the last entries and the one "Fill in" button; from 18:00 it moves up under the scores and offers what the ring saw ("13:10, heart rate up for 24 min. A walk?"). Vitals as a grouped list on usual bands |
| **Sleep** | How was last night? | Day strip. Hero: time asleep first, then the score ring. The night: stages and heart rate on one clock, then time in stages (merged into one card). Night vitals: blood oxygen, skin temperature, resting heart rate, HRV. Your pattern: tonight (today only), regularity, last 7 nights |
| **Activity** | How much did I move? | Day strip. Hero: steps with the hourly columns against the usual-by-this-hour band, and the score ring. Distance, calories, inactive hours. Workouts with "Add workout". Cardio load on its target band. Movement. Last 30 days row |
| **Body** | What are my signals doing? | Heart · Stress · Mind. Heart: heart rate through the day with "Measure now", breathing sessions, blood pressure with "Add reading", last 30 days (resting heart rate, HRV). Stress: the day's zones with the day chart, load and recovery, Breathe, last 14 days (resilience). Mind: mood, questionnaire, medication, titration PDF |
| **Trends** | What is changing, what have I learned? | Charts · Insights. Charts: last 7 days as small multiples with "Read the week", the month, then the chart explorer (metric chips in four groups, range inside the card). Insights: running experiment, what affects you (a dot and a range per factor, with its day counts and a strength word; a count instead of a result below the minimum), things you mark |
| **Settings** | | Ring card (battery as an open ring, last sync, "Sync now"). Groups: Ring · You · Today and logging · Medication and mind · Reports · Notifications · Phone sensors · Appearance (new: theme, colour from wallpaper or Circa's own, pure black, calm mode) · Server and data · About (version, developer tools) |

Changes of place that fix known faults: Fill in and Check-in become one sheet with one button; Reports gets a
visible entry on Today; Stages and Time in stages merge; blood pressure can be added where it is read; the 30-day
cards on Heart and Activity shrink to rows that open Trends; the server settings leave the Ring page. No data is
removed.

## The day used in every mockup

Tuesday 22 December 2026, 19:40, ring synced 19:32, baseline 14 of 14 nights.

- Readiness c. 78, "Steady", usual 70–84, confidence solid. Sentence: "About your usual. Sleep a little short,
  heart calm."
- Sleep score c. 82; asleep c. 7 h 10, 23:18–06:52; awake c. 20 min, REM c. 1 h 40, light c. 4 h 20, deep c. 1 h 10;
  lowest heart rate 49 bpm at 04:12; blood oxygen average 96 %, lowest 91 %; skin temperature +0.1 °C.
- Activity score c. 64; 6,340 steps (step goal 8,000); c. 4.6 km; c. 290 kcal; 3 inactive hours; cardio load 42,
  target 35–60; a walk 13:10–13:34, 24 min, average 102 bpm, noticed by the phone.
- Resting heart rate 54 bpm (usual 52–57); HRV 62 ms (usual 46–58, a little above); blood oxygen 97 % (usual
  96–98); stress c. low; latest heart rate 72 bpm, today 49–128.
- Logged: coffee 08:40, dose 09:00 (active until c. 15:00), lunch 12:30. Ring off 16:05–16:40.
- Tonight: in bed by c. 22:45, alarm 07:00.
