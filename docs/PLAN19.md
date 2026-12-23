# PLAN19: polish for 6.1.0 (fast tabs, readable charts, live backgrounds, glass, bugs)

Written 2026-12-23 by the supervisor thread from the user's order of that night and two research reports.
The user is asleep until about 07:00 UK time; decisions are the supervisor's.

## 1. What the user asked

"Many charts are complex and almost impossible to understand, we must redo them. Look on the internet how others show
similar information. Add a set of 5 dynamic backgrounds that look cool and add depth. Also a blur and glass effect in
the UI and in the background. Check the code for bugs and fix them. Keep polishing the UI. The design as a whole is
great. But it must work very fast: the animation of the tab buttons lagged when I switched between them. After all the
work make a new release; I will install and test it in the morning."

Order of importance when two of them pull against each other: **fast, then readable, then pretty.** A background or a
blur that costs frames is reduced or dropped, and the report says so.

## 2. Items

Each item is one commit. Before every commit: `./gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest`.
Parallel agents work in their own checkouts and never share a file; the file lists below are the ownership.

| Item | What | Files it owns | After |
|---|---|---|---|
| P1a | Tab switch: transition and toolbar | `ui/App.kt` | now |
| Q1 | Bug review (three readers), then fixes by file group | per finding | now |
| P1b | Tab host keeps visited tabs; loading no longer rebuilds a screen | the loading code of the tab screens | P1a |
| C0 | Chart kit, alone | `ui/Charts.kt`, `ui/Band.kt`, the day strip, `docs/design/m3/DESIGN.md` (chart rules) | now |
| G1 | Live backgrounds | new `ui/Backdrop.kt`, `ui/Theme.kt`, the host in `ui/App.kt`, Appearance in `ui/SettingsScreen.kt`, `Prefs.kt` (one setting) | P1a |
| C1, C2, C4, C5, C7 | Wave 1: Today; Sleep; Heart; Stress and Resilience; Trends | `TodayScreen.kt` and `DayTape.kt`; `SleepScreen.kt`; `HeartScreen.kt`; `StressScreen.kt`; `TrendsScreen.kt` | C0, P1b |
| C3, C6, C8, C9 | Wave 2: Activity; Mind; Insights; Reports and the week | `ActivityScreen.kt`; `MindScreen.kt`; `InsightsScreen.kt`; `ReportScreen.kt` and `ReportModel.kt` | wave 1 |
| G2 | Glass | `ui/Parts.kt`, `ui/Theme.kt`, the toolbar in `ui/App.kt`, `gradle/libs.versions.toml`, `docs/design/m3/DESIGN.md` | G1 |
| S1 | Polish sweep | what its list names | C and G |
| P2 | R8 for the release build | `app/build.gradle.kts`, new `app/proguard-rules.pro` | S1 |
| V1 | Verification | none | P2 |
| RL2 | Release 6.1.0 | `app/build.gradle.kts` (version) | V1 |

### P1a and P1b: fast tabs

The causes, with file and line, are in the supervisor's message of 01:35 (research, read from source, not measured).
P1a: causes 1, 2 and 6 there (the 700 ms crossfade, the pill that animates layout, `SharedTransitionLayout` if the
measurement blames it). P1b: causes 3, 4 and 5 (screens rebuilt on every switch, answers landing one by one during the
animation, heavy content in a single list item, the 500 ms chart entry animation).

Done when: the scripted loop of 20 tab changes on the emulator shows fewer janky frames and lower 90th and 95th
percentiles than 6.0.0 (both sets of numbers in the report; animation scales set back to 1 for the measurement);
coming back to a tab keeps its scroll position and chosen day; a hidden tab neither animates nor handles Back;
`TabBarTest` passes.

### Q1: bugs

As in the supervisor's first message of tonight. Findings inside chart drawing go to the chart item of that screen.
Every fix of logic comes with a test that is red before it.

### G1: five live backgrounds

One `Backdrop` sits at the root, behind the navigation host, so it never restarts on a tab change. Pages stop painting
their own opaque `surface` (`LargeTitleScaffold` in `Theme.kt` does today).

| Name | Layers, by colour role | Motion | Drawn with |
|---|---|---|---|
| None | solid `surface` | none, no timer | - |
| Horizon | vertical gradient `surface` to `primaryContainer`, one wide glow in `tertiaryContainer` | the glow stands where the sun is in the day: left and low in the morning, high at noon, right and low in the evening, under the edge at night; updated once a minute | Canvas |
| **Drift** (default) | three large soft blobs: `primaryContainer`, `tertiaryContainer`, `secondaryContainer` | each on its own slow loop of 40 to 70 s over about 8 % of the width | Canvas radial gradients, each drawn once and moved as a layer |
| Tide | three wave shapes in the lower third: `primaryContainer`, `secondaryContainer`, `surfaceContainerHigh` | sideways at 4, 7 and 11 dp/s | Canvas paths built once, wider than the screen |
| Contours | two sets of map-like lines in `outlineVariant` at 40 % over a faint `primaryContainer` tint | the sets slide at 2 and 5 dp/s, which gives depth | paths built once |
| Aurora | two or three flowing ribbons, `primary` and `tertiary` at 15 to 20 % over `surface` | slow folding, 20 to 30 s | AGSL `RuntimeShader` at quarter size scaled up; on API 31 and 32 it draws Drift |

Rules for all of them:
- Colour only from the scheme's roles, so the wallpaper still decides. Behind content a role colour is mixed into
  `surface` at no more than 35 % (25 % in pure black), or text on cards loses contrast.
- A layer is drawn once and then only moved with `graphicsLayer { translationX = ... }`; the time is read inside that
  block or in the draw phase, never in composition.
- At most 30 ticks a second (`Modifier.preferredFrameRate(30f)` where it exists, and a timed loop, not
  `rememberInfiniteTransition`).
- It stands still when the activity is not resumed, in battery saver, when the system's animations are off, and after
  30 s without a touch. A touch starts it again.
- Settings, Appearance gets a "Background" row of six small still previews drawn by the same code; the choice is one
  string in `Prefs` (`backdrop`, default `drift`) and applies at once.
- A test composes every background in light, dark and pure black, and checks that "None" starts no ticker.

Done when: the six choices work and switch at once on the emulator in light and dark; the tab loop measured with Drift
and with Aurora is no worse than with None by more than a tenth at the 90th percentile, or the report names what was
reduced; pictures of Today under each background, light and dark.

### G2: glass

Real blur in one place only; everything else gets the look of glass without paying for blur.

| Surface | How | Without blur (API 31, or blur off) |
|---|---|---|
| Floating toolbar | Haze `hazeBlur`, radius about 20 dp, tint `surfaceContainerHighest` at about 75 %. `hazeSource` goes on the scrolling content, never on the backdrop | the tint at about 95 % |
| Cards and grouped rows | `surfaceContainer` at 70 to 80 % with a 1 dp edge line (`outlineVariant`), no blur. With background "None" they stay solid as today | same |
| Top bar | transparent, no blur | same |
| Dialogs | `DialogProperties(blurBehindRadius = 10.dp)` where this Compose version has it | the normal dim |
| Sheets | `FLAG_BLUR_BEHIND` on the sheet's own window (it is a `DialogWindowProvider`), radius under 150 px | the normal dim |

- Dependency: `dev.chrisbanes.haze:haze` and `haze-blur` **2.2.0** (2.3.0 demands compile SDK 37.1; we have 37). If
  2.2.0 does not build or the Robolectric tests fail on it, try the newest 1.x that builds (the app used 1.1.1 until
  ME3); if none does within 30 minutes, ship the tint without blur and say so.
- Never blurred: cards, rows, charts, text, the whole background, anything that animates. No progressive blur.
- `docs/design/m3/DESIGN.md` changes with it: "nothing loops", "no stroke, no shadow on cards" and "cards are solid
  container tones" are replaced by the rules above; the reason is the user's order of 2026-12-23.

Done when: pictures of Today, Sleep, the Fill in sheet and one dialog in light and dark under Drift; secondary text on
a card keeps at least 4.5:1 against the strongest background (computed, in the report); the tab loop is no worse than
G1's by more than a tenth at the 90th percentile, or the blur is reduced.

### C0 to C9: the charts

Section 3 holds the rules and the redesign of every chart.

### S1: polish sweep

- At font scale 2 the word "Readiness" runs over its ring.
- The start window follows the system theme, so it flashes when the app is forced to the other theme.
- The widgets follow the system's dark theme, not the app's setting.
- The supervisor's notes from the pictures of C and G.
- Leftovers that C, G and Q1 hand over.

### P2: R8 for the release build

`isMinifyEnabled` is `false` today, so the release runs unoptimised code (and the APK is 122 MB). Turn it on with the
least risk: `proguard-android-optimize.txt` plus `app/proguard-rules.pro` holding `-dontobfuscate` and
`-keep class com.nsheremet.circa.** { *; }`; no resource shrinking. Rules for libraries only where the build asks.

It ships only if all of this holds, otherwise it is left off and the report says why:
- the release build succeeds and its certificate starts `3c236b22`;
- a debuggable build with the same R8 rules (one line: the debug type takes `isMinifyEnabled` from a Gradle property
  `r8check`) opens every screen of `tools/shots` on the emulator and saves a Fill in entry, a blood pressure reading
  and a walk answer;
- no rule had to silence a warning about a class that the app really uses.
The ring sync, the on-device model and the report generation cannot be exercised on the emulator; the keep rule for
our own package is what protects them. Say that in the release notes' "to test" line.

### V1: verification

One full picture set, light and dark, at the end; the tab-loop numbers for 6.0.0 and for the final build in one table;
the six backgrounds; the unit tests. No font-scale set and no second palette this time.

### RL2: release

`versionName` 6.1.0, `versionCode` 81. Merge into `main`, push, tag `v6.1.0`, build the signed APK from the tag's
commit, `apksigner verify --print-certs` starting `3c236b22`, `gh release create v6.1.0` with `circa-v6.1.0.apk` and
notes in the style of v6.0.0. Ordered by the user's message in section 1.

## 3. Charts

From the research report of 2026-12-23 (all 45 pictures of the app and the chart code read; "[U]" marks what the
researcher could not check). The supervisor's decisions in 3.1 win over the report's text below them.

### 3.1 Decisions of the supervisor

1. **The usual range on a time chart:** a sentence and the lying range line above the plot, and a `tertiary` mark only
   on the days outside the range. The upright band at the edge of a chart is retired everywhere. The wording is
   "outside your usual", never an alarm.
2. **"My day" on Today:** three named rows on one day axis. Heart, with only its highest and lowest point labelled. Day,
   with worded blocks "Asleep", "Walk", "Workout", and "ring off" as an empty stretch with a dashed edge. A thin "now"
   line. The bracket and the thick-thin line go; the dose window moves into its list row. The report's four cells of
   icons are **not** accepted: the user rejected icons of food and pills in the first mockup and approved the notch as
   the mark of "you said this". The third row is named "You logged", has the count at its right end, and holds one
   notch per entry at its time and nothing else. Dragging or tapping over it puts the entries near that time into the
   readout line in words ("18:00 Energy 3 · 18:01 Mood 3"), and a tap scrolls the list below to that entry.
3. **Accepted as written:** the Trends explorer, the tag comparison (one "Compare with" chip at a time, the sentence
   with and without, the mark on the day it can affect), the rows in place of every sparkline, the heart-rate capsules,
   the stress lanes, the two mood panels with the dose strip, "What affects you" with its two dots.
4. **"c."** stays on headline figures and leaves axes, captions and drag readouts.
5. **`docs/design/m3/DESIGN.md`** is updated by C0: a dot no longer means only "today" (it also marks a day; the ringed
   dot is today); `tertiary` on a chart means "outside your usual" or "your own entry"; the upright band is gone; the
   rules of this section are named there as the chart rules.
6. **Defects found by the research** go to Q1 and are checked like the others: the night heart-rate dot says "lowest"
   although `low_index` returns the first value within 5 % of the minimum; oxygen dips are drawn last and not at their
   time; a tag logged on day D is drawn on day D although `insights.py` compares it with the night dated D+1; the week
   report gives HRV's usual as 41 to 45 while the tabs give 38 to 49; Movement shows five short marks beside
   "4 h 20 moving".

**The kit (C0)** holds the shared defaults of 3.4 as composables: the pale tone, axis and label text sizes (never under
`labelSmall`), gridlines, the day axis, columns, the drag guide with the readout in a fixed line above the plot, the
range-line row that replaces a sparkline, lanes of worded blocks (one grammar for sleep stages, stress and the Day row),
capsules, dots with a weekly average line, and the empty sentence. The day strip gets the score inside each ring.

**Every chart item:** each redrawn chart is rendered through Robolectric to `captures/c<n>/<chart>-light.png` and
`-dark.png`, and the agent looks at both. One test per chart covers its empty state and its screen-reader sentence. The
emulator is for V1 only. If the night runs short, wave 2 shrinks to the first chart of each screen; wave 1 is not cut.

### 3.2 The research report

#### Verdict

The charts ask too much for four reasons:
- One picture answers several questions at once.
- Marks have no names beside them.
- The usual range has to be carried across from a small upright shape.
- The same data appears two or three times in one card.

##### The usual range on a time chart
| Option | Verdict |
|---|---|
| Filled horizontal band | Rejected by the owner. It is what Tufte does and what Google shows per sleep stage, so our choice is taste, not evidence. |
| Upright band at the edge (now) | The reader must project it back over 30 days. In Trends its hairlines at 71 and 92 run beside the gridlines at 70 and 90. |
| Two labelled reference lines | Better, but still two extra lines that look like the rejected band without its fill. |
| **Sentence + lying range line above the chart, and a mark only on days outside the range** | **Chosen.** It keeps the form the owner likes, and the plot shows directly which days were unusual. |

By its definition the range drops the two lowest and two highest of the last 14 values. So up to 4 of the last 14 days always fall outside it. Say "outside your usual", never anything alarming.

##### The three inventions
- **"c."** is readable after one explanation. Keep it on headline figures and drop it from axes, captions and drag labels.
- **Open rings** read well with the number inside. The seven tiny rings in the day strip cannot be compared.
- **The notch day line cannot be read without explanation.** Eleven identical strokes don't say what they are. Line thickness, the `tertiary` blocks and the bracket have no key, and the pulse has no number. The tall version in Fill in works because each notch carries a word and time.
- **The notch rows under Trends can be read but not used.** You see when, but not whether it mattered. They also mislead: a tag logged on day D affects the night dated D+1 (`insights.py` compares it that way), but the notch stands on day D.
- **Fix:** use icons and words on the overview, keep notches in lists and in Fill in, and compare one tag at a time.

### 3.3 Rules

1. Each chart answers one question, and further detail waits for a tap ([Apple, Charting data](https://developer.apple.com/design/human-interface-guidelines/charting-data.md)).
2. The main message stands above the chart in words ([Apple, Charts](https://developer.apple.com/design/human-interface-guidelines/charts.md)).
3. Values are compared by position or length, never by tone, area or angle ([NN/g](https://www.nngroup.com/articles/dashboards-preattentive/); [Heer and Bostock](https://homes.cs.washington.edu/~jheer/files/2010-MTurk-CHI.pdf) found position clearly beats length).
4. Marks are named directly instead of in a colour key ([Datawrapper, text](https://www.datawrapper.de/blog/text-in-data-visualizations)).
5. A phone chart has three to six labelled gridlines at round numbers; ours use three ([ONS](https://service-manual.ons.gov.uk/data-visualisation/guidance/axes-and-gridlines)).
6. Columns start at zero, while lines may use a cropped axis ([Carbon](https://carbondesignsystem.com/data-visualization/axes-and-labels/)).
7. Colour never carries a meaning alone; a word, position or shape repeats it ([Apple, Charts](https://developer.apple.com/design/human-interface-guidelines/charts.md)).
8. Strong colour goes to one thing and the rest is pale ([Material 2](https://m2.material.io/design/communication/data-visualization.html); [U], read only as a search summary).
9. Missing time is shown and named, never drawn as zero ([Datawrapper, missing data](https://www.datawrapper.de/academy/missing-data-in-line-charts)).
10. A plot that must be read for values is at least 80 dp high, because error rose at 40 px and stopped falling after 80 px ([Heer and Bostock](https://homes.cs.washington.edu/~jheer/files/2010-MTurk-CHI.pdf); px to dp is my assumption).
11. The whole plot is the touch target, and dragging reads out values ([Apple, Charts](https://developer.apple.com/design/human-interface-guidelines/charts.md)).
12. Lines are not smoothed into values that were never measured ([Datawrapper, line charts](https://www.datawrapper.de/academy/what-to-consider-when-creating-line-charts)).

### 3.4 Every chart

**Shared defaults, unless a row says otherwise**
- **Pale** means `primary` mixed half with `surfaceContainer`.
- **Text:** axis text is `labelSmall` in `onSurfaceVariant`; direct labels are `labelMedium` in `onSurface`.
- **Gridlines** are 0.5 dp in `outlineVariant`.
- **Day axis** is 00, 06, 12, 18, 24.
- **Columns** have a flat base and 3 dp top corners. The chosen day is `primary`, the others pale.
- **Drag** shows a 1 dp `outline` guide and a readout in a fixed line above the plot. A tap does the same.
- **Range line** is the existing lying `UsualBand`.
- **Empty** is one sentence in place of the plot, with no axes.
- **SR** is the screen-reader sentence.

##### Today
| Chart | Question | Hard to read now | Redesign | Similar |
|---|---|---|---|---|
| Score rings | How am I? | "You said 86" is a second, unnamed dot on the ring. | Keep the ring, word and range line. Remove the second dot; the sentence already says it. Empty: hairline ring, "Learning, 9 of 14 nights". SR: "Readiness about 91, in your usual, 81 to 95." | None checked |
| **My day** | What happened, and when? | See the verdict above. | Three rows on one day axis, named in a 52 dp left gutter. **Heart** (56 dp): 1.5 dp `primary` line, only the highest and lowest points labelled ("147", "56"). **Day** (20 dp): blocks with words, "Asleep" pale, "Walk" and "Workout" `tertiary`, "ring off" as an empty stretch with a dashed `outline` edge. A word that does not fit goes under its block. **Logged**: four cells under 00–06, 06–12, 12–18 and 18–24, each with up to five 18 dp icons in time order, then "+2". Now is a thin `primary` vertical line labelled "now". Remove the notches, bracket and thick-thin line; the dose window moves to its list row, "active until c. 16:05". Tapping a cell opens the list at that part of the day. Empty: "Nothing logged yet". SR: "Asleep until 06:21, walk 15:10, workout 17:45, ring off 13:15 to 13:55, 11 things logged." | [Oura stress](https://support.ouraring.com/hc/en-us/articles/21205822135315): tap a tag to highlight it on the graph |
| Vitals rows | Is anything unusual? | Good. "Thick is your usual" is the only key. | Keep. Print the two limits under the line's ends on the first row only. Remove the heart-rate sparkline; "Today 56–147" says it. SR: as today. | [Apple Vitals](https://digitaltrends.com/mobile/apple-watch-vitals-one-of-the-best-apps-ive-used-in-years): typical-range box, outliers in another colour |
| What-if rings (Tonight, open) | Rest or train? | A ring inside an arc. | Two rows, "Rest" and "Train", each a range line from lo to hi with a dot at the median, on one shared scale. Empty: hidden. SR: "After rest, readiness is usually 84 to 92." | None checked |
| Your guess against the ring | Do I judge myself well? | Hollow dots, filled dots and connectors, with no axis. | One dot per morning for guess minus score, around a zero line labelled "same as the ring", with "you felt better" above and "you felt worse" below. Sentence: "Usually within 6 points." Empty: "Appears after your first guess". SR: that sentence. | None checked |
| Nights after an event | Am I back to normal? | Descending dots suggest measured values. | Replace with a sentence, "Raised for 2 nights, usually 3", and one cell per night: filled `primary` = raised, outlined = usual. SR: the sentence. | None checked |
| Fell-asleep tape | Where did I drop off? | Fine. | Keep, with the time written at the mark. SR: as today. | None checked |

##### Sleep
| Chart | Question | Hard to read now | Redesign | Similar |
|---|---|---|---|---|
| Day strip (all tabs) | Which day, and how was it? | Seven near-identical rings. | Put the score inside each ring (32 dp, `labelSmall`), weekday below. No data: "–". SR: "Friday, sleep 71." | None checked |
| **Stages** | How did the night run? | Separate pills do not read as one night, and rounded ends blur the times. | Keep the four lanes and tones. Blocks 14 dp high with 2 dp corners, neighbours joined by 1 dp vertical `outline` connectors. The axis starts and ends with the real times, "23:33" and "06:21", with 02 and 04 between. Drag: "02:10, REM, 24 min". Empty: "No stages were measured for this night". SR: "Asleep 23:33 to 06:21, awake once, most deep sleep before 02:00." | [Oura Sleep Graphs](https://support.ouraring.com/hc/en-us/articles/4403155260307) |
| Night heart rate | When did my heart settle? | No scale. The dot says 58 at 01:35 while the line later goes lower: `low_index` returns the first value within 5 % of the minimum, but the reader is told "lowest". | Own 80 dp plot under the stages, same time axis, two gridlines. Label the true minimum "lowest 56" and add "settled by 01:35" as text. Empty: hidden. SR: "Heart rate settled by 01:35, lowest 56." | [Google](https://support.google.com/googlehealth/answer/14237938?hl=en): lowest and highest indicated |
| Time in stages | Was each stage normal for me? | A stacked bar, percentages and minutes all repeat each other. | Remove the stacked bar and percentages. Each row: tone square, name, minutes, range line. Compute the range from the nights Sleep already loads; under 7 nights write "Learning your usual". SR: "Deep about 1 h 5, in your usual." | [Google sleep stages](https://support.google.com/googlehealth/answer/14236712?hl=en): typical range per stage |
| Oxygen dots | Were there dips? | Dips are drawn last, not at their time, which implies a wrong time. | Remove. "1 of 7 hourly readings was under 90 %." | None checked |
| Night skin temperature | Was I warmer than usual? | One usual value drawn as an upright band. | Line with one dashed `outline` line labelled "your usual 34.7". Sentence: "0.1 °C below your usual". Empty: "Too few readings". SR: that sentence. | [Oura](https://support.ouraring.com/hc/en-us/articles/360055983614) shows change from baseline [U] |
| Body clock | Do weekends shift me? | A flight arc, a legend and a headline without a subject. | Headline "1 h later at weekends". One hour line with two dots labelled "Weekdays 03:00" and "Weekends 04:02", joined by a solid `tertiary` stroke. Remove the arc and legend; keep the Athens sentence. Empty: hidden, as now. SR: the headline. | None checked |
| Tonight | When should I go to bed? | Thick means "best window" here but "usual" elsewhere. The advice, 22:15, lies outside the thick part. | Keep the headline. One hour line with a `primary` dot labelled "tonight 22:15" and a thin bracket labelled "this week 23:30–00:40". The best window becomes one sentence under the chevron. Empty: "Learning, 9 of 14 nights". SR: "In bed by about 22:15, earlier than every night this week." | None checked |
| **Regularity** | Do I keep the same hours? | The grey bar looks like an eighth night, and only two times are given. | Keep the seven bars. Remove the grey bar. Two thin dashed vertical lines run through all rows, labelled at the top "usually 23:52" and "06:57". Print start and end times on the chosen night only. Drag down the rows: "Sat 00:15–07:50". Empty: "Needs 4 of the last 7 nights". SR: "Bed within 40 minutes of 23:52 on six of seven nights." | [Oura](https://support.ouraring.com/hc/en-us/articles/4403155260307): bed-to-wake bars; [Samsung](https://www.androidauthority.com/galaxy-watch-sleep-tracking-3223742/): seven days against targets |
| Last 7 nights | Did I sleep enough? | Values float far above the bars, and the need line has no label. | Value 4 dp above each column. Dashed line labelled "need 7:30" at the right end. Remove the caption. Missing night: "–". SR: "Two of seven nights reached your need; 3 h 20 behind." Compute the count. | [WHOOP](https://www.whoop.com/thelocker/monthly-performance-assessment): need and duration on one graph [U] |

##### Activity
| Chart | Question | Hard to read now | Redesign | Similar |
|---|---|---|---|---|
| Steps by hour | When did I move? | One tall hour flattens the rest, and three axis figures are read for one number. | Keep zero-based columns and label only the peak: "2,797 at 15:00". Gridlines at 0 and one round value. Hours counted as inactive get a small hollow `outline` square on the baseline, so "3 inactive hours" can be seen. Ring-off hours: a dashed baseline. Future: nothing. Empty: "No steps yet". SR: "Most steps at 15:00, 2,797; 3 inactive hours." | [Google](https://support.google.com/product-documentation/answer/17081467): hourly activity charts [U] |
| Cardio load | Is today's effort right? | Good. | Keep; print 6 and 8 under the ends of the thick part. SR: "Load 7, in your target of 6 to 8." | [Fitbit](https://support.google.com/fitbit/answer/15402655?hl=en): target range |
| Zones (open) | How hard was it? | Fine. | Bars all `primary`, no tone steps, zero rows as text. SR: "Zone 2, 25 minutes." | [Garmin](https://www8.garmin.com/manuals/webhelp/venu/EN-US/GUID-82FEB36C-9730-40C7-86C3-CA979BBBA3E2.html): bars per zone |
| Movement | Did I sit all day? | The strip shows five short marks beside "4 h 20 moving", so picture and number disagree. | Remove the timeline. One bar split in two, "Still 8 h 25" pale and "Moving 4 h 20" `primary`, labelled inside or above. Empty: hidden. SR: both durations. | None checked |
| Workout heart rate (open) | How hard was this session? | Upright band and axis for a short line. | 96 dp line, peak labelled, dashed "average 111". Empty: "The ring recorded no heart rate". SR: "Average 111, highest 114." | None checked |

##### Body
| Chart | Question | Hard to read now | Redesign | Similar |
|---|---|---|---|---|
| **Heart rate through the day** | When did my heart work? | Three nearly equal pale fills, two vertical lines, a legend and jagged noise. | 48 half-hour capsules from lowest to highest, 4 dp wide, at least 4 dp high; pale while asleep, `primary` while awake. Gridlines 50, 100, 150. Label the highest "147 at 18:05" and the lowest. Under the plot one named lane carries "Asleep", "Walk", "Workout", and a second thin lane carries "Dose active". Breathing gets its icon at its time. Remove all fills and the legend. Drag: "15:00–15:30, 68–114 bpm, Walk". A gap says "ring off". Empty: "No readings yet". SR: "Lowest 56 at 05:40, highest 147 at 18:05 during a workout." | [Oura](https://support.ouraring.com/hc/en-us/articles/4410656562579): 30-minute divisions, five-minute ranges, sleep and activity marked |
| Blood pressure | Is it steady? | Two readings a week apart become two confident lines. | One vertical bar per reading from diastolic to systolic, 6 dp wide, both figures at its ends on the latest reading. Dates at true distance. Under three readings: a list, no chart. Empty: "Add your first reading". SR: "122 over 78 on 22 December, 128 over 82 a week before." | Apple shows readings as a range [U] |
| Breathing session (open) | Did it calm me? | Fine, but small. | Label the first and last value, "76 → 68". SR: that. | None checked |
| **30-day rows** (heart, HRV, steps) | Am I in my usual? | A 64 × 24 dp zigzag with an upright band in it cannot be read. | Remove the sparkline and upright band. Show value, range line and a word, as in Vitals; tap opens Trends. SR: as Vitals. | [Apple Vitals](https://support.apple.com/120142): days as High, Typical or Low |
| **Stress through the day** | When was I stressed, and for how long? | Totals bar, four-cell legend and columns repeat one another. 0–100 has no unit. Pale night columns sit beside "Restored 0 min", because only waking time is counted. | One chart in the stage grammar: four 28 dp lanes, Stressed on top, then Engaged, Relaxed, Restored. Each half hour is a block in its lane; Stressed `primary`, the rest pale. Lane totals stand at the right, "30 min". Night is one `outlineVariant` block labelled "asleep, not counted". Remove the totals bar, legend and 0–100 axis. Drag: "14:30, Stressed, 78 of 100". Empty: "Not enough still time to read stress". SR: "Stressed for 30 minutes at 14:30, relaxed 9 h 30." | [Oura](https://support.ouraring.com/hc/en-us/articles/21205822135315): four zones, day totals; [Garmin](https://www8.garmin.com/manuals-apac/webhelp/forerunner965/EN-SG/GUID-DC1CDE44-C3A4-459E-B10D-B711D9DF8B26-7186.html): separate bars for unreadable time |
| Daytime stress load | More than usual? | A range line without a dot looks broken. | Today: no line, just "usually 0–30 min by the end of the day". Past days: line with dot. SR: that text. | None checked |
| Resilience level | How resilient am I? | Five equal bars, unnamed. | Name the two ends, "limited" and "exceptional". SR: "Exceptional, level 5 of 5." | None checked |
| Resilience detail | Why this level? | Progress bars with no meaning at full, a smoothed line, a 0–100 axis for values of 80–95. | Two Trends-style charts over 14 days: stressed minutes as columns, readiness as dots with its average line. Remove the progress bars. Empty: "Needs 5 of 14 days". SR: both averages. | None checked |
| **Mood and energy** | Is it changing, and did the dose matter? | Two crossing lines broken by gaps, tall dose strokes and a questionnaire line, all in one plot. | Two stacked panels, 72 dp each, one shared date axis. **Mood**: 5 = "good", 1 = "low". **Energy**: 5 = "wired", 1 = "flat". One dot per logged day, no joining line, plus a 2 dp horizontal stroke at each week's average (three days or more). Mood `tertiary`, energy `primary`. One dose strip under both: segments with the words "no dose", "10 mg", "20 mg". Take the questionnaire out; its card below has it. Drag: "6 Dec, mood 4, energy 3, 10 mg". Empty: "Log mood in Fill in". SR: "Mood averaged 3.5 this week, 3.6 the week before; 20 mg since 14 December." | [Apple State of Mind](https://www.macrumors.com/guide/ios-17-health/): mood compared with factors over time |
| Questionnaire scale | What does 7 of 27 mean? | Good. | Name the reader's own band on the line, "Mild". SR: as today. | None checked |

##### Trends and Insights
| Chart | Question | Hard to read now | Redesign | Similar |
|---|---|---|---|---|
| Last 7 days | Was this week normal? | Seven tiny sparklines with upright bands. | Same row as Vitals, the dot being the week's average, plus "up 2 on last week" where known. Remove the "Against the week before" line. SR: "Sleep averaged 86, in your usual, up 2." | None checked |
| Month rings | Better than last month? | The changes sit in a sentence away from the rings. | Keep the rings; write "down 3" under each. SR: "Sleep 86, down 3 on November." | None checked |
| **Explore, line metrics** | Is it going up or down, and which days stood out? | Daily zigzag, band, hairlines beside gridlines, seven notch rows, and the summary at the very bottom. | Order: metric chips in one scrolling row, range buttons, **summary** ("Average 87, latest 92, in your usual"), range line, plot, compare. **30 D**: pale 5 dp dots for days; a 2.5 dp `primary` line for the 7-day average (needs 4 values); days outside the usual as 7 dp `tertiary` dots; today as the ringed `primary` dot with its value. Label only the highest and lowest day. **90 D**: 13 weekly averages; **1 Y**: 12 monthly averages, as line with points. Key in words: "Line: 7-day average. ● outside your usual". No band, no hairlines. Drag: "13 Dec, 71, below your usual". Empty: "Not enough data yet". SR: "Sleep score, 30 days, average 87, steady, 4 days outside your usual." | [Garmin](https://www8.garmin.com/manuals/webhelp/marqathlete/EN-US/GUID-9282196F-D969-404D-B678-F48A13D8D0CB.html): 7-day average against a baseline |
| Explore, column metrics | How much, day by day? | Same upright band. | Pale columns, today `primary`; a `tertiary` dot above columns outside the usual. 90 D and 1 Y as averages. SR: average and range. | None checked |
| **Tag rows** | Did it go with a change? | Seven rows, no answer, and "Workout 30 days" cannot be compared with anything. | "Compare with" chips, one at a time, none chosen at first. The choice draws one row of 6 dp `tertiary` dots under the plot, on the day it could affect (next day for sleep, readiness, HRV and resting heart rate). Sentence: "After alcohol, 5 days: c. 74. Other days: c. 89." Offer a chip only with 3 days with and 3 without. SR: the sentence. | [Oura tags](https://ouraring.com/blog/custom-smart-tags/): pick a metric, highlight a tag [U] |
| **What affects you** | What changes my nights, and by how much? | "less 0 more" floats outside the card. The dot shows spread, not minutes. 3 days against 37 is called "Strong". | Title in words, "REM sleep 27 min shorter". Under it one line with two dots on the metric's own scale: hollow `outline` "without 1 h 50", filled `primary` "with 1 h 23". The backend already sends both. Below: "6 nights with, 34 without". Replace "Strong" with "Large" or "Moderate", and with "Early, few days" under 5 on either side. Remove the zero line and header. No effect: "No clear difference so far". SR: "After alcohol, REM sleep 1 h 23 instead of 1 h 50." | [Daylio](https://daylio.net/faq/?p=5703): with and without, plus a confidence level; [WHOOP](https://whoop.com/thelocker/a-new-way-to-see-insights-on-which-behaviors-affect-your-recovery): needs 5 yes and 5 no [U] |
| Experiment plan | What do I do today? | Dashes on two lanes need decoding. | One row of 14 cells with the date under the first, today and last. Filled = coffee, outlined = no coffee; future days pale; today ringed; uncounted days crossed. Words beside the row: "Filled: coffee after 14:00". SR: as today. | None checked |
| Things you mark | When does it happen? | Marks at one time stack into a dashed line. | Dots stacked over four named parts of the day: night, morning, afternoon, evening. SR: "All 5 in the afternoon." | None checked |
| Signals before feeling sick | How early did it show? | Rising steps look like measured values. | Remove; the sentence already says it. | None checked |

##### Reports, week and small pieces
| Chart | Question | Hard to read now | Redesign | Similar |
|---|---|---|---|---|
| Today: readiness | How was the week? | A smoothed flat line on 0–100. | Range line with the week's average and the sentence; no plot. | None checked |
| Night, Tonight, Yesterday | As on their tabs | The stress copy loses its zones. | Reuse the redesigned stages, bedtime line and stress lanes. | As above |
| Week: sleep | Enough, and regular? | Bedtime dots and columns share one plot with three scales. | Use the Last 7 nights chart, then Regularity as a separate strip. | As above |
| Week: steps | Which days moved? | "8k" hides differences, and seven workout dots say nothing. | Labels "7.7k". Workouts as text, "9 workouts". Zero-based, best day `primary`. SR: "Most on Friday, 7,737." | None checked |
| Week: resting heart rate, HRV | Any odd day? | Some labels sit on the line. | Dots joined by a pale line, label the highest and lowest only, outside days `tertiary`, range line above. SR: average and odd days. | [Garmin](https://www8.garmin.com/manuals/webhelp/marqathlete/EN-US/GUID-9282196F-D969-404D-B678-F48A13D8D0CB.html) |
| Week: stressed | Which days? | Bars that are only 0 or 30. | With two or fewer distinct values, a sentence: "30 min on Monday, Friday and Sunday". Otherwise columns. | None checked |
| Week: mind | How did I feel? | Overlapping dots and dotted lines. | The two-panel mood chart with seven days. | As above |
| Body signals (14 days) | Is something off? | Same small chart; not in the screenshots, read in code only. | Explore's 30 D style. | None checked |
| Pulse wave | Is it reading? | It is feedback, not a chart. | Keep, no axes. SR: "Measuring". | None checked |

### 3.5 Redo first

1. **My day on Today.** It is seen several times a day and is the least readable.
2. **Trends explorer with its tag rows.** It holds the upright band, the noise and the notch rows together, and the comparison finally gives an answer.
3. **All sparkline rows.** One shared row removes the unreadable mini charts from Trends, Heart and Activity. It is probably the smallest change.
4. **Heart rate through the day.** The capsules and named lanes can also feed My day.
5. **Stress through the day.** Three pictures become one, in the same form as sleep stages.

Next: mood and energy, then what affects you, then the stages.
