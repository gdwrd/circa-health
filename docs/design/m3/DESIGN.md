# Circa on Material 3 Expressive: the design

Status: approved by the user on 2026-12-22 after one round of corrections; the plan to build it is
`docs/PLAN18.md`. Mockups of every tab and of Settings are the HTML files in this folder. Sources: an audit of every screen in `ui/` (app 5.10.0), research on
Material 3 Expressive, on the best health apps and on identity inside dynamic colour, and three separate concept
sketches. This file is the single description of the look; the mockups follow it.

## The character: arc, gap, dot

Every colour comes from the wallpaper, so the app cannot be known by a colour. It is known by one drawing habit,
taken from its own logo (an open ring with a dot at the gap) and from its name (circa: about, approximately; and
circadian: the day):

> A stroke shows what is known. A gap shows what is not known yet. A dot shows a value; on a chart it marks a day,
> and the dot in a ring is today. A notch across the stroke is something you said.

Five rules follow from it.

1. **Colour is yours, form is ours.** Colour roles only; meaning lives in shape, position and words. No red or
   green verdicts. `error` is for faults (sync failed, ring not found), never for a low score.
2. **Approximately, honestly.** An estimate says it is one. A measured value does not need to.
3. **One day, one axis.** Everything that happened in a day stands on one axis from 00 to 24, with now marked on it.
4. **A word before a number.** "Steady", "in your usual", "a little above" come first; the figure is second.
5. **Calm.** Things move once, when new data arrives. Nothing on a page loops, bounces, celebrates or scolds; only the
   background behind the pages moves, slowly.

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
- **Laid flat**: only the tall day line of the Fill in sheet, 24 hours whose notches carry their word and time. On
  Today the day is a chart of three named rows (see "Charts").
- **States**: loading and syncing are the gap travelling once round the ring; empty is a hairline with no dot;
  "learning your normal" is a wide gap that narrows as nights arrive ("9 of 14 nights").
- **Where**: the three scores, the day line in the Fill in sheet, the day strip, the
  ring battery in Settings, the Today icon in the toolbar, the home-screen widgets. Never as decoration: if the
  ring carries no state, it is not drawn.

### 2. The usual band

Every value that has a personal baseline is drawn the same way: a hairline track, a soft swell on it where the
last 14 days usually fall (the stroke thickening: "thick is your usual"), and a dot for today. The figure and unit
stand beside it. In a row the band says "inside" by itself; only outside it do two words stand beside it, "Below usual"
or "Above usual". A change is an arrow and a number ("↑ 2"). A value that has no usual yet shows its name and figure and
nothing else.

It appears under every score, in every vitals row, in the contributors of a score ("why this score"), as the week
view in Trends (one row per metric, the dot being the week's average) and in place of every small sparkline. A row
prints no limits: the range ("Your usual · 52–57"), or "Learning your usual", stands in the part that opens under the
row or on the page the row leads to. TalkBack hears the range from the row itself.

**The band always lies, and never stands on a chart.** Above a chart over time stands one title line and, where the
chart has a latest value, its row with the lying band; the words wait behind a tap on the title. In
the plot only the days outside the range carry a mark, a larger dot in `tertiary`. The words are "outside your usual",
never an alarm: by its definition the range leaves out up to 4 of the last 14 days. Nothing is filled behind a line.

### 3. The notch is what you told it

**What the ring measured lies along the line; what you said stands across it.** A logged thing (coffee, a meal,
a dose, a nap, a feeling, your own mark) is a notch: a short vertical stroke, 2 dp wide, that cuts the day line at
its time. That separates the diary from the sensor without colour and without a set of pictures.

- **On the day line** there are no icons. Two entries close together are two notches side by side (the smallest
  step is 4 dp, so nothing can overlap). On Today they are the row "You logged", with the count at its right end and
  nothing else in it; a drag names the entries near a time. How long a dose is active is said in its list row
  ("active until c. 15:00").
- **What it was** is said by a word and a plain Material Symbols icon, with no container, in the list under the
  line, in time order. On the tall line of the Fill in sheet the notches carry their word and time.
- **In a list** (an entry, a My day tile in Settings, a factor in "What affects you") the row is led by the same
  notch and the plain icon.
- **On a chart over days** one logged thing at a time is compared: a row of `tertiary` dots under the plot, on the day
  it could affect, and a sentence with and without it. The doses under the mood chart are a strip of blocks with
  words ("no dose", "10 mg").
- **Entering**: "I had" is a set of filter chips with a leading icon (a chip logged today is selected and shows its
  time); energy and mood are sliders with five stops, whose handle is the notch; feelings are filter chips.

Material's expressive shapes are not used for categories. Leading icons in lists sit in plain circles; cards,
buttons and sheets keep the ordinary corner scale.

### 4. The circa number

- An estimate carries a small "c." before it, in `onSurfaceVariant`: "c. 78", "c. 7 h 10", "in bed by c. 22:45".
  A measured, counted or hand-entered value is bare: "54 bpm", "6,340 steps". When the user edits a night, its
  "c." goes away.
- Estimates are rounded to what is known: scores whole, estimated durations to 5 minutes, no decimals.
- Beside a hero figure with a baseline: its usual range, "usual 70–84". In a row the band alone says it.
- Hero figures use one numeral style: display size, weight 600, rounded terminals, tabular figures.
- Voice: say what was measured, then what is usual, then stop. British spelling, sentence case, no exclamation
  marks. Never "great", "poor", "bad", "fail", "streak", "goal reached". Admit not knowing: "The ring was off
  16:05–16:40. That part of the day is blank, not zero."

## Charts

Set by the user's order of 2026-12-23: many charts were too complex to understand. The plan and the reason for each rule
are in `docs/PLAN19.md`, section 3; the shared pieces are in `ui/Plot.kt`.

1. A chart answers one question. More detail waits for a tap.
2. The answer stands above the chart in words.
3. Values are compared by position or length, never by tone, area or angle.
4. Marks are named where they stand. There is no colour key; a key, where one is needed, is a sentence.
5. Three or four gridlines at round numbers, each with its label.
6. Columns start at zero. A line may use a cropped axis.
7. Colour never carries a meaning alone; a word, a position or a shape says it too.
8. `primary` goes to the one thing to look at. The rest is pale: `primary` mixed half with `surfaceContainer`.
9. Missing time is shown and named ("ring off", "–", a dashed edge), never drawn as zero. A line breaks there.
10. A plot that is read for values is at least 80 dp high.
11. The whole plot is the touch target. A tap or a sideways drag shows a guide and the reading in a fixed line above.
    That line is always there, so nothing moves when a value appears. Without words of its own at rest it is the only space
    between the title, or the last opened line, and the plot: 4 dp, the line, 4 dp. At a large font it keeps two lines.
12. No line is smoothed through values that were not measured.
13. A mark's label is its number alone. What the number is stands in the title or the opened
    part of the card; the time is read with a tap.
14. A label touches nothing: no line, bar, mark, other label, axis word, line at now, and not the edge. One function
    (`place` in `ui/Plot.kt`) finds its place: above a highest and under a lowest value, moved sideways if it must, then the
    other side, then beside it. Gridlines and dashed reference lines do not push a label away: they stop for it. With no
    place at all the label is left out, and the tap still reads the value. The name of a reference line stands beside the plot,
    level with its line, and moves up where it would reach the words of the x axis.
15. A word under a strip stands under its own block. When two would touch, the shorter block loses its word.

- **`tertiary` on a chart** means "outside your usual" or "your own entry", which includes walks, workouts and mood.
  REM keeps its tone.
- **The dot** marks a day; the dot in a ring is today.
- **The ring mark** names a point on a line that has no dots of its own, such as the lowest heart rate of the night: a small
  ring in `primary`, filled with `surfaceContainer` so that the line does not run through it.
- **Lanes** are one form for sleep stages, stress and the day: blocks on named rows, with their word in or under them.
- **Text** is `labelSmall` in `onSurfaceVariant` on the axes and `labelMedium` in `onSurface` by the data, never smaller.
- **"c."** stays on headline figures and is left out of axes, captions and readings.
- A chart is drawn at once and does not move. For TalkBack it is one element with one sentence.
- A chart without data is one sentence, with no axes.

## Background and glass

Set by the user's order of 2026-12-23: live backgrounds, and blur and glass in the interface. These rules replace "nothing
loops", "no stroke on cards" and "cards are solid container tones". Where fast and pretty pull against each other, fast wins.

- **The background** (`ui/Backdrop.kt`) is one of Horizon, Drift, Tide, Contours, Aurora or None, chosen in Appearance. It
  stands still 30 s after the last touch, in battery saver, with the system's animations off and behind other apps.
- **Real blur is in two places in the app's own window**: the floating toolbar blurs the page under it, and the title bar
  blurs the page's list once that has scrolled under it. Both are one material (`barGlass` in `ui/Theme.kt`): a 20 dp blur
  under `surfaceContainerHighest` at 75 %. They never blur the background, so a still page costs them nothing. In battery
  saver, with animations off or before Android 12L (API 32) it is the same tone at 95 % without blur.
- **The title bar is clear** while nothing lies under it: at the top of the list, with the large title. The list runs under
  the bar up to the top of the screen, so no card is cut by a straight line. "Showing data from ..." belongs to the bar.
- **Cards and grouped rows** have the look of glass without blur: `surfaceContainer` at 70 % with a 1 dp `outlineVariant`
  edge inside it, both plain draws without a layer. Text on them keeps at least 4.5:1 at the strongest spot of every
  background (`BackdropTest` computes it); if a new background breaks that, the fill gets denser, the text keeps its colour.
- **Solid stay** the coloured cards (`primaryContainer`, `secondaryContainer`), selected states, dialogs and sheets.
- **Behind a dialog** the system blurs the page (10 dp) where the phone can do it, and always dims it. A sheet only dims it.
- **Nothing is painted in the card's colour to hide a line.** The dot of a usual band or of a rail cuts its line with a gap.
  The one exception is the inside of the ring mark on a chart, which is too small for the difference to show.
- **Never blurred**: cards, rows, charts, text, the background, anything that animates.
- With None every surface is solid and has no edge.

## Motion

- **Settle** (the one signature motion): when new data arrives the stroke draws along its track on the spatial
  spring, and the dot lands last with one small overshoot. Once per new value, not on every visit. Digits never
  count up.
- Everything else uses the theme's motion scheme: standard for lists and pages, the press shape-morph on buttons.
- Reduce motion and calm mode: the final state is drawn at once.

## Material 3 Expressive, as used

| Need | Component |
|---|---|
| Navigation between the five tabs | floating toolbar, bottom centre; five icons, the selected one a `primary` pill with its label; content scrolls under it, blurred. The Today icon is the open ring |
| Title | large flexible top app bar with a subtitle (the date and "synced 19:32"); it collapses on scroll. Actions are round tonal icon buttons. Back is an arrow button, never a text label |
| Heart · Stress · Mind, Charts · Insights, 30 D · 90 D · 1 Y, System · Light · Dark | connected button group; one size everywhere |
| Lists (vitals, workouts, settings) | grouped list: rows in one group 2 dp apart, outer corners 24 dp, inner corners 4 dp, `surfaceContainer` as glass; leading 40 dp circle with an icon (a diary row: a notch and a plain icon), trailing value, chevron or switch (with icon in the thumb) |
| Cards | 28 dp corners, no shadow; glass with a 1 dp edge (see "Background and glass"). Page `surface`, cards `surfaceContainer`, the one emphasised card of a screen `primaryContainer` or `secondaryContainer` |
| Section header | title-small in `primary`, 20 dp from the edge, above its group |
| More detail in a card or a group | one opening part (`Opening` in `ui/Parts.kt`): the whole title row is tapped, a chevron at its end, 180 ms. The part opens directly under the title row, where the finger is, and the chart, which stays on the surface, moves down. The part holds only what the closed card does not show |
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
| selected chip, tonal button | `secondaryContainer` with `onSecondaryContainer` |
| usual band, notches, reference lines, the drag guide | `outline` and `onSurface` |
| everything on a chart but the one thing to look at | pale: `primary` mixed half with `surfaceContainer` |
| outside your usual, workouts, mood, feelings, REM | `tertiary`, `tertiaryContainer` |
| hairlines, tracks, gaps drawn as dotted line | `outlineVariant` (`outline` when it must be seen) |
| faults only | `error`, `errorContainer` |

Categories that used to have a fixed hue become steps of one role plus a position: sleep stages are four lanes
(awake on top, deep at the bottom) in `outline`, `tertiary`, a mid tone of `primary` and `primary`; stress zones
are four lanes (stressed on top) in which only stressed is `primary` and the rest are pale. Every category also has its
label.

## One layout for every tab

The same thing is in the same place on every tab:

1. Top app bar: title, subtitle, actions (Settings on every tab; one more that belongs to the tab).
2. **Day strip** on the day-scoped tabs (Sleep, Activity, Body): the last seven days as small open rings with that
   tab's score inside ("–" without one), the chosen day in a pill, today with its dot. It replaces the "‹ Today ›" picker and is the one
   shared date.
3. **Hero**: the answer to the tab's question as a word, a figure and its usual band. One hero per screen.
4. **The day**: what happened, on the shared 24-hour axis (00, 06, 12, 18, 24), with a line at now.
5. **Details**: grouped rows, each a value on its usual band.
6. **Your pattern**: the longer view as compact rows (value, usual band, change in words) that open the metric in Trends.
7. No foot line. The time of the last sync stands in the subtitle: always on Today, on the other tabs only when it is more
   than an hour old. How far the baseline is filled ("9 of 14 nights") stands in the readiness ring until it is full.

| Tab | Question | Order of content |
|---|---|---|
| **Today** | How am I, and what now? | Readiness ring with word, sentence and usual band; "why" expands in place; "Read today's report". Sleep and Activity as two small rings. Next (two cards at most: raised body signals, tonight, experiment). **My day**: one card with the day in three rows (heart, day, you logged), the last entries and the one "Fill in" button; from 18:00 it moves up under the scores and offers what the ring saw ("13:10, heart rate up for 24 min. A walk?"). Vitals as a grouped list on usual bands |
| **Sleep** | How was last night? | Day strip. Hero: time asleep first, then the score ring. The night: stages and heart rate on one clock, then time in stages (merged into one card). Night vitals: blood oxygen, skin temperature, resting heart rate, HRV. Your pattern: tonight (today only), regularity, last 7 nights |
| **Activity** | How much did I move? | Day strip. Hero: steps with the hourly columns against the usual-by-this-hour band, and the score ring. Distance, calories, inactive hours. Workouts with "Add workout". Cardio load on its target band. Movement. Last 30 days row |
| **Body** | What are my signals doing? | Heart · Stress · Mind. Heart: heart rate through the day with "Measure now", breathing sessions, blood pressure with "Add reading", last 30 days (resting heart rate, HRV). Stress: the day's zones with the day chart, load and recovery, Breathe, last 14 days (resilience). Mind: mood, questionnaire, medication, titration PDF |
| **Trends** | What is changing, what have I learned? | Charts · Insights. Charts: last 7 days as rows on usual bands with "Read the week", the month, then the chart explorer (metric chips in four groups, range inside the card). Insights: running experiment, what affects you (a dot and a range per factor, with its day counts and a strength word; a count instead of a result below the minimum), things you mark |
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
