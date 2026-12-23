# PLAN20 — fewer words, clear marks

Written 2026-12-23, after the user installed 6.1.0 on the phone.

## Why

The user's verdict on 6.1.0: the look is good, but the app is overloaded with text and repeats itself, so a page reads like a medical document. Marks on charts lie on each other or on the line (the user's example: the lowest value on the heart rate of the night). The user wants every page gone through: repeats removed, detail hidden until a tap asks for it, charts easy to read. The user also said: do not simplify much. So this plan removes words, not data.

## Done looks like

- On every page each fact is on the surface once. A page shows numbers, shapes and short names; sentences appear after a tap.
- No number, row, chart or section has left the app. What left the surface is one tap away, or was a repeat.
- On no chart does a label touch the line, a bar, another label, an axis number or the edge, with the user's real data.
- Tab switches are not slower than in 6.1.0, and a tap on something that opens answers in the next frame.

## Rules for text (every page)

T1. **One fact, once per page.** A value shown as a number, a ring or a band is not said again in words on the same page.

T2. **A row with a usual band is: name, value, band.** No "In your usual · 53–60" line, no numbers under the band ends. The range is in the row's opened part, or on the page the row leads to.

T3. **Status words only when they are news.** Inside the usual: no words, the band shows it. Outside: two words ("Above usual", "Below usual"). This holds for heroes too ("In your usual" as a headline on Sleep and Mind goes). The exception is the readiness word on Today ("Steady"), which is a name of the day and stays.

T4. **A hero keeps one caption under its band** ("usual 81–95"). It has no sentence.

T5. **Hints on how to use or read something are deleted from the surface.** "Tap or drag to see what was when", "thick is your usual", "Bar: low to high in half an hour", "Dot: a day. Stroke: average of 7 days", "Outlined: without it.". A gesture hint is deleted outright. A legend that is needed to read a chart becomes a direct label on the mark, or moves into the card's opened part.

T6. **Notes on method and limits go behind the tap.** "stages are estimated", "The ring estimates stages from movement and heart rate…", "Under 50 steps with the ring on, 08:00 to 22:00", "Large difference · 6 nights with, 34 without", "asleep, not counted" (the block keeps the word "asleep"). A note stays on the surface only when it changes how far today's number can be trusted (the ring was off, a day is not counted yet), and then it is a few words.

T7. **A chart card has one title line, then the chart.** The title fits one line at the default font size on a 360 dp wide screen (about 32 characters). The second finding ("Heart rate settled by 01:35") and everything else go into the opened part. Every variant the code can produce for a title must fit, not only the one in the picture.

T8. **Filler is deleted.** A sentence with no data and no action goes: "Add the rest any time.", "A steady day, keep to your usual." (its content belongs under "Why this score"). A comparison that explains a number ("Like flying to Athens every Friday.") moves into the opened part.

T9. **A change against the period before is a glyph and a number** ("↑ 2", "↓ 146"), not a sentence ("Up 2 on the week before"). No change shows nothing.

T10. **A block that is on two pages is compact on both.** The Tonight card (Today and Sleep) closes to one line: "Tonight · in bed by c. 22:15"; its reasoning opens on tap. The vitals (Today and Sleep) follow T2. "synced 19:32" stays in the header of Today only; the other tabs show it only when the last sync is more than an hour old.

T11. **TalkBack keeps the full sentence.** When visible words go, the element's content description says what the eye no longer reads ("Resting heart rate 57 beats a minute, in your usual, 53 to 60"). Never cut this.

T12. **Report pages are the place for sentences.** The body of a day or week report is not shortened. In Settings a description under a setting stays only when the name alone does not say what the setting does, and is one line.

## One way to show more

D1. The app already opens things in place with a chevron: the stage rows on Sleep, the Tonight card, "Why this score", the month card on Trends, the effect cards on Insights. That is the one way. There is one shared composable for it in `ui/Parts.kt`; if the existing uses are separate copies, make one from them and use it everywhere, do not write a second. No bottom sheets and no tooltips are added for this.

D2. A card opens by a tap on its title row (the chevron sits there), and the opened part comes directly under that row, before the chart: a tap answers where the finger is. The chart area keeps tap and drag for its readout. A row with a "›" that leads to another page keeps leading there and does not also open.

D3. Closed is the default. The state survives a tab switch (`rememberSaveable`) and is not stored between launches. Opening takes at most 180 ms and is instant when `still(ctx)` is true.

D4. The opened part holds, in this order: the range and status in words, the second finding, how to read the chart, the note on method. It is plain small text, not a second card. It holds only what the closed card does not show: the opened part never repeats the surface. A short figure without a touch of its own (the rings of the month, the line of an effect card, the band of Cardio load, the bar of Movement) belongs to the title row: it stays under its title, a tap on it opens the card, and the words come under it. The first opened line must still be on the screen where the finger tapped; a taller figure goes below the words.

## Rules for marks on charts

The fix lives in the shared kit (`ui/Plot.kt`, and `ui/Charts.kt`, `ui/DayTape.kt` where they draw their own labels), once, for every chart.

C1. **A mark's label is the number only.** "lowest 56" → "56", "147 at 18:00" → "147", "2,800 at 15:00" → "2,800", "56 bpm" → "56". The time and the unit come from the axes and from the touch readout.

C2. **One placement function for every label on a plot.** It tries the places around the mark (below, above; centred, to the left, to the right) and takes the first where the label's box, with a 4 dp margin, covers no part of the line or bars, no label already placed, no axis number, not the "now" line or its label, and stays inside the plot. If no place is free, the mark is drawn without a label. The function is pure and has a unit test with at least: a minimum in a flat, noisy stretch (the user's case), a maximum next to "now", two marks close together, a mark at each edge.

C3. **A mark is visible on its own line.** A ring: filled with the card's surface, stroked in the line's colour, wider than the line. The label is in `onSurface`. Colours come from `MaterialTheme.colorScheme` and the tokens in `ui/Theme.kt` only.

C4. **Labels under strips** ("Asleep", "ring off", "Walk", "Workout", "breathing"): when two would touch, the shorter block loses its label; the touch readout still names it.

C5. Check every chart with the real data for today, for yesterday and for a day with little data.

## Worked examples (what I saw in the pictures of 6.1.0)

These calibrate the rules. They are not the whole list: each agent lists every string of its page.

- **Today.** Hero: the sentence under "Steady" goes under "Why this score"; "You said 86", the band and "usual 81–95" stay. My day: the hint line goes; "Ring off 40 min" in the header goes because the strip already labels the gap (its length is in the readout); "Add the rest any time." goes. Tonight card: one line when closed. Vitals: "thick is your usual" goes; rows follow T2.
- **Today, the Body signals card.** Closed, it is the level bar, the level word and the title. The reasons and "Based on N nights. Not medical advice." open on tap; the card already has the chevron. "N of 14 nights" under the readiness number stays: it says how far the number can be trusted (T6).
- **A row that has no usual yet.** "Learning your usual" stood under each of four stage rows. Such a row shows its name and value only; the words are in its opened part.
- **Sleep.** Hero: "In your usual" goes while the night is inside the usual. The night: "stages are estimated" goes, the paragraph under the stages moves into the card's opened part; the title is one line; "Heart rate settled by …" moves in; the mark says "56". Stage rows: name, value, band; "Below usual" only when outside; the range in the opened part that the row already has. Night vitals: T2. Body clock: the title and the line with its two labels stay; "The middle of your sleep" and the Athens line move in.
- **Activity.** Inactive hours are in the chart's legend and in a row: keep the row with its number, the legend only names the glyph. The row's definition moves in.
- **Heart.** "Bar: low to high in half an hour" moves in. Marks: numbers only. "Resting … In your usual · 53–60" follows T2 and T4.
- **Stress.** "9 h 30 min of the 13 h read while awake" repeats the chart's right column: it goes. "Usually 0–30 min by the end of the day" moves in.
- **Mind.** "Last 7 days: mood 3.5, energy 2.9" repeats the hero: it goes; "The 7 before…" and the legend sentence move in.
- **Trends, charts.** A row is name, value, band, and "↑ 2". Under the month rings: "↓ 3", with the month named once.
- **Trends, insights.** Experiment card: the title, the row of days with its dates, and one line ("Day 9 of 14 · sleep score"); "Filled: …", "Outlined: …", "8 of 8 days counted · ends 27 Dec" move in. Effect card, closed: the name, the main effect, the with/without line; the confidence line and "Also: …" open on tap (the card already has a chevron).

## Items

Each item is one commit on `m3-expressive`. Checks for each: `./gradlew.bat :app:compileDebugKotlin`, `./gradlew.bat :app:testDebugUnitTest` (the UI tests find elements by text: update the ones whose strings change), and pictures of the changed pages only, with the user's real data, before and after. Each agent's report has a table: every string its page showed, and its fate (stays, deleted as a repeat of X, deleted as filler, moved into the opened part of Y, shortened to Z).

- **R1** (running). The user's data on one emulator and one walk into `captures/v2/before/`.
- **X1. Shared parts.** The compact band row (T2, T3, T11), the one opening part (D1–D4), the label placement and the ring mark (C1–C4) with its test. Files: `ui/Parts.kt`, `ui/Band.kt`, `ui/Plot.kt`, `ui/Charts.kt`, `ui/DayTape.kt`. One agent, first, because the pages build on it. Its effect is visible on every page at once.
- **X2. Today** (`ui/TodayScreen.kt`).
- **X3. Sleep** (`ui/SleepScreen.kt`).
- **X4. Activity and Body** (`ui/ActivityScreen.kt`, `ui/HeartScreen.kt`, `ui/StressScreen.kt`, `ui/MindScreen.kt`, `ui/BodyScreen.kt`).
- **X5. Trends** (`ui/TrendsScreen.kt`, `ui/InsightsScreen.kt`).
- **X6. The rest** (`ui/SettingsScreen.kt`, `ui/ReportScreen.kt` outside the report body, `ui/BreatheScreen.kt`, `ui/PhqSheet.kt`, `ui/RingLabScreen.kt`, the Fill in sheet).
  X2–X6 run in parallel after X1, one agent each, in separate checkouts; their files do not overlap. An agent that needs a change in a shared file asks for it instead of editing it.
- **X7. One pass over the whole.** One review of the full diff for bugs, and the fixes. The walk again into `captures/v2/after/`. Speed: the tab switch measure of last night on the emulator with the PC's graphics chip, 6.1.0 against this; pass is "not slower". A tap that opens a part starts moving in the next frame. Width 320 dp and the largest font size on the changed pages: no clipped and no overlapping text; "Skin temperature" must not break inside the word.

Protected files stay as they are: `ColmiProtocol`, `ColmiConnection`, `SyncWorker`, `MetricsPusher`, `Prefs`, `backend/`, `infra/`.

## Not in this plan

- No release, no push. The user asks for those.
- No new settings, no stored "opened" state, no onboarding for gestures.
- No change to what the backend computes or to the texts of reports.
