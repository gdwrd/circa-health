# Circa v26: arc, gap, dot (Material 3 Expressive)

Status: planned 2026-12-22; the design was approved by the user the same day. App only. Each `###` item below is
one ledger item / one session. The work happens on branch `m3-expressive` in its own worktree with its own
ledger; `main` stays releasable for the firmware work that runs beside it.

## Context and decisions

- Asked (user, 2026-12-22): unify the app's design, put every element in its logical place, move to the latest
  Material Design with colour taken from the phone's wallpaper, and give the app a character of its own. Mockups
  of every tab and of Settings were made, corrected once (how logged things are drawn; the usual range on charts)
  and then approved: "Дизайн затверджую, пиши план реалізації."
- **The design is `docs/design/m3/DESIGN.md`.** It is the single description of the look and it is frozen: an item
  that finds a fault in it reports the fault and does not edit the file or the mockups.
- The mockups are the built pages in `docs/design/m3/`: `today`, `fill-in`, `sleep`, `activity`, `body`, `trends`,
  `settings` (each as `<name>.html`, one screen high, and `<name>.full.html`, full length; add `#open` to see every
  segment and expander at once, `?pal=blue|green|circa` for another palette) and `system.html` (every shared
  piece on one page). Their readable sources are `docs/design/m3/src/<name>.html`.
- Research, read only the part an item names: `docs/design/m3/research/audit.md` (every screen of app 5.10.0 with
  `file:line`; the line numbers drift as items land, so find things by name) and
  `docs/design/m3/research/m3e.md` (Material 3 Expressive components; section 8 is the upgrade path).
- Decisions (mine; say so if one is wrong):
  - **A branch and a worktree.** Another session works on the ring firmware in the main checkout and sometimes
    needs an app release. So nothing of this plan is committed to `main` until the user says so.
  - **One item at a time.** One Gradle module and one emulator: two agents editing `app/` at once break each
    other's compile check, and two cannot drive one emulator. No parallel agents in this plan.
  - **Shared pieces first, in place.** `ScoreRing`, `InsetCard`, `Section`, `LargeTitleScaffold`, `Segmented`,
    `TintButton`, `DayPicker`, `TrendCard` and `Chart` keep their names and callers and get a new body. The whole
    app changes look with small diffs; after that each screen is laid out again, one item per screen.
  - **The backend does not change.** A screen draws only what `ui/Api.kt` already fetches. Where the mockup shows
    something the app has no data for, that part is left out and the item's report names it. No new endpoint, no
    invented number, no placeholder text. Texts that come from the backend stay as they are.
  - **The usual range** is the API's own range where it sends one. Where the app has only the daily series, it is
    that series' last 14 values without the two lowest and the two highest, from one pure function. Under 7
    values there is no band and the row says "learning your usual".
  - **Vico stays.** Charts are drawn with it today. The standing band, the hairlines and the notches are Vico
    decorations, the way `DoseWindows` in `ui/Theme.kt` already is one. No chart engine is written.
  - **The blur goes.** The floating toolbar sits on a solid tone, so the `haze` dependency is deleted in ME4.
  - **Icons stay** on `material-icons-extended` (frozen, still working). No move to Material Symbols files.
  - **Fixed hues go**: sleep stages, stress zones, scores, feelings, heart, dose. They become roles, tones and
    positions as DESIGN.md "Colour roles" says. Paper colours of the PDF exports and the launcher icon stay.
  - **`targetSdk` stays 35.** At 37 an upload to a server on the home network needs a new runtime permission.
  - **Version 6.0.0** (versionCode 80, or one above whatever `main` holds by then): every screen changes.
- Not in this plan, so nobody builds it: the Unroll transition (parked until the user has used the build), the
  short navigation bar (only if the floating toolbar proves hard to use), new layouts for Reports, Breathe and
  Ring lab (they take the theme and the shared pieces only), a layout for the unfolded screen, splash screen,
  monochrome icon, Quick Settings tile, Live Updates, a haptics pass, predictive back, any backend work.
- Known faults of the mockups; do not copy them: in the opened "What affects you" rows the average is drawn as a
  vertical stroke that reads as a notch (draw the average as a small dot: a notch is only something the user
  said); "Through the day" in Body is crowded (keep both bands, thin the labels out); the dot of the resting
  heart rate sparkline covers most of its band (a smaller dot at that size).

## Rules for every item

- Order of authority: DESIGN.md, then the mockup page, then the audit. Where two disagree the higher one wins
  and the report says where they disagreed.
- **The mockup's numbers and sentences are invented** (DESIGN.md "The day used in every mockup"). Nothing from
  them is typed into the app. The mockups are HTML; the app is native Compose: no WebView, no ported CSS.
- Colour comes from `MaterialTheme.colorScheme` roles and the few derived tokens in `ui/Theme.kt`. No
  `Color(0x…)` outside `ui/Theme.kt`, no fixed hue for a category, no red or green verdict. `error` and
  `errorContainer` are for faults only (sync failed, ring not found), never for a low score.
- The four signature drawings (open stroke, usual band, notch and day line, circa number) exist once, as shared
  composables. A screen never draws its own ring, band, notch or day line.
- Material 3 Expressive components are used as they ship. Material's shape library is not used for categories.
- A composable that moves or changes look keeps its behaviour, its calm-mode branch, its reduce-motion branch,
  its error handling and its validation. Nothing the old screen offered is lost: where the mockup has no place
  for it, it stays under the nearest matching section and the report names it. No data is deleted.
- Every custom drawing has a text equivalent (`semantics { contentDescription = … }`: the word and the figure).
  Touch targets are at least 48 dp. Screens stay usable at font scale 1.3.
- New non-trivial logic (geometry, the word for a position on the band, notch placement) is a pure function with
  one small JVM test. A screen's Robolectric test is updated to assert the same behaviour in the new layout; a
  test is never deleted or loosened to make it pass.
- Every item from ME1 on also owns `tools/shots/`, only for the navigation lines its own change breaks.
- Pictures (user, 2026-12-22: "a pile of screenshots is not needed to change a design"): an item takes only the
  screens it changes, with `--only`, in light and dark, in one run. No run at font scale 1.3 and no full kit until
  ME20, which does both once. ME2, ME3 and ME4 change every screen at once and take
  `today,sleep,activity,body-heart,trends-charts,settings`. This outranks "all screens" in an item's text.
- An item is done when its checks pass and its pictures look right, not when every edge is polished. Anything beyond
  the item's core that would take more than about twenty minutes is reported as left out, not done.
- Smallest diff: no reformatting, no renames beyond the item, no fixes to code the item does not name.
- Scores do not change; never "Oura". `ColmiProtocol`, `ColmiConnection`, `SyncWorker`, `MetricsPusher` and
  `Prefs` stay unchanged except where an item names them. `ui/RingLabScreen.kt` belongs to the firmware work: only
  a compile fix forced by a shared rename may touch it. `backend/`, `emu/`, `fw/`, `infra/` are not touched.
- **Standard check** (every item, plus what the item adds):
  1. `./gradlew.bat :app:compileDebugKotlin`
  2. `./gradlew.bat :app:testDebugUnitTest` (215 tests in 29 classes at the start; the count never falls without
     a reason given in the report)
  3. Pictures with the kit of ME0: every screen the item changed, in light and in dark, saved
     under `captures/<item>/` (gitignored) beside a render of the mockup page. The agent opens each picture and
     reads it before calling the item done.
- **Emulator only.** Every `adb` call names the emulator (`-s emulator-5554`, or the serial the kit prints).
  Nothing is installed on, uninstalled from or sent to a phone. The app on the emulator talks to the synthetic
  backend on host port 8577: never the homelab, never the real `circa.db`, never a re-import.
- No push, no tag, no release, no merge into `main`. The last item stops for the user.
- Before an item starts, when `git log m3-expressive..main -- app gradle` shows commits: `git merge --no-edit
  main`. A conflict that is not trivial stops the work for the supervisor.

## What exists (do not rebuild)

- Navigation: `ui/App.kt` (`TabItem`, `TabBar`; routes `today`, `sleep`, `activity`, `body`, `trends`, `reports`,
  `breathe`, `settings`; the tab bar already hides on pushed screens).
- Shared pieces in `ui/Theme.kt` (776 lines): `AppColors`, `AppType`, `AppShape`, `AppSpace`, `AppTheme`,
  `LocalReduceMotion`, `LocalBottomBar`, `Hairline`, `InsetCard`, `ScoreRing`, `LargeTitleScaffold`, `CountUp`,
  `EmptyState`, `NoBackendTab`, `DayPicker`, `Section`, `Value`, `TintButton`, `ExpandChevron`, `Trend`,
  `TrendCard`, `Chart`, `DoseWindows`. `Segmented` is in `ui/TrendsScreen.kt`. Chart helpers are in
  `ui/Charts.kt` (`rememberScrubMarker`, `startAxis`, `bottomAxis`, `chartLine`, `dashedLine`, `ScrubChartHost`).
- Every screen reads colour through `AppTheme.colors`; only `AppTheme` sets Material roles. So one mapping inside
  `AppColors` recolours the app (audit section 6).
- Screens: `TodayScreen.kt` (1880 lines), `DayTape.kt` (766: the day tape and the Fill in sheet), `SleepScreen.kt`
  (726), `ActivityScreen.kt` (568), `BodyScreen.kt` (20), `HeartScreen.kt` (424), `StressScreen.kt` (384),
  `MindScreen.kt` (416), `PhqSheet.kt` (227), `TrendsScreen.kt` (497), `InsightsScreen.kt` (538),
  `SettingsScreen.kt` (1645), `CloudModelRows.kt` (170), `ReportScreen.kt` (1051), `ReportModel.kt` (157),
  `BreatheScreen.kt` (379), `PulseWave.kt` (185), `RingLabScreen.kt` (576). Widgets: `widget/RingWidget.kt`,
  `widget/MarkWidget.kt`.
- Tests in `app/src/test/java/com/nsheremet/circa/ui/`: `BodyHowTest`, `BreatheButtonTest`, `BreatheWaveTest`,
  `DayTapeTest`, `HeartWaveTest`, `ProgressTextTest`, `PulseWaveTest`, `RingLabScreenTest`, `SettingsGearTest`.
- Build today: AGP 8.13.2, Gradle 8.13, Kotlin 2.3.21, `compileSdk` 35, Compose BOM 2024.12.01, Vico 2.0.0,
  haze 1.1.1, glance 1.1.1, Robolectric 4.14.1. SDK platform 37 is installed. `ANDROID_HOME` is set, so a
  checkout needs no `local.properties`. A release build is signed only when `keystore.properties` is present.

## Items

### ME0 Screenshot kit and the pictures of today's app
`tools/shots/` (new): `seed.py` fills a temporary database through the backend's own import path with a synthetic
fortnight that gives every card something to show (nights with stages, heart rate, HRV, stress, blood oxygen,
skin temperature, steps, a workout, logged things, mood, one questionnaire result); `shoot.py <folder>` takes
every screen in one run (five tabs with each segment, Reports, Breathe, Settings root and each of its pages, the
four sheets), in light and dark, and with `--font 1.3`; `README.md` gives the commands to start the backend on
port 8577, start the emulator `Pixel_9a`, install the debug build, point it at the backend, and switch the
system palette between two wallpapers' colours (whatever works on this emulator, written down). Then run it on
the unchanged app into `captures/before/`. Not part of it: any change under `app/`.
**Check:** `shoot.py` run twice gives the same set of files; the agent reads the pictures; no real data used.

### ME1 Toolchain for material3 1.5.0
Files: `gradle/libs.versions.toml`, `gradle/wrapper/*`, `gradlew`, `gradlew.bat`, `build.gradle.kts`,
`settings.gradle.kts`, `gradle.properties`, `app/build.gradle.kts`; a source file only where a new version makes
the compile fail (each named in the report). Target, to be confirmed against the published metadata before
anything is changed (`m3e.md` section 8 is the starting point, not proof): Compose BOM 2026.12.00 (material3
1.5.0), AGP 9.1.x, Gradle 9.3.1, `compileSdk` 37, `targetSdk` 35 as now, Kotlin 2.3.21 pinned (AGP 9 has Kotlin
built in: the `kotlin.android` plugin goes). Vico, haze, glance, Robolectric, koog, ktor and litertlm each keep
their version when the app compiles, the tests pass and the screens look as before; one is raised only when it
breaks, with the reason in the report. Not part of it: any visible change, any new component, the app's version.
**Check:** the compile, the unit tests and `assembleDebug`; one run of the kit with
`--only today,sleep,activity,body-heart,trends-charts,settings --theme light`, to see by eye that the app starts and
looks as before (no comparison with `captures/before/`); plus `./gradlew.bat :app:assembleRelease` and `apksigner verify --print-certs` (certificate SHA-256 starts
`3c236b22`). This item may build a release as a check; nothing is published. When the checks pass, ME2 follows at once.

### ME2 Theme: roles, colour from the wallpaper, type, shape
Files: `ui/Theme.kt`, `Prefs.kt` (three new keys: theme System / Light / Dark, colour from the wallpaper or
Circa's own, pure black), `app/src/main/res/font/`, `res/values/themes.xml`, `MainActivity.kt` only if the system
bars need it; screen files only for the one-line sites listed below. `AppTheme` becomes
`MaterialExpressiveTheme` with `dynamicLightColorScheme` / `dynamicDarkColorScheme`; Circa's own scheme is the
`circa` palette of `docs/design/m3/kit.css`. Every `AppColors` token is mapped to a role (audit section 6
"Mapping for neutral tokens"; DESIGN.md "Colour roles" for the categories), so every screen recolours with its
own code untouched; a token keeps its name until the sweep. A new token for faults (`error`) replaces Activity
pink at the error sites of audit section 4 "Colour and state", first row. `AppType` maps onto the Material type
scale with the emphasized styles in Google Sans Flex (SIL OFL 1.1; the licence text goes to
`docs/licenses/`); if the font cannot be had with tabular figures and the `ROND` axis, Roboto Flex, and the
report says which. `AppShape` takes the corner scale of DESIGN.md. Places that worked out "white on colour"
from the page's brightness (audit section 6, "Code that assumes a white card on a grey page") are fixed only
where the pictures show them broken.
**Check:** standard, all screens, under two system palettes and Circa's own; `Theme.kt` is the only file with
`Color(0x`; one JVM test that the three theme settings choose the scheme they name.

### ME3 Shared pieces, new body in place
Files: `ui/Theme.kt`, `ui/TrendsScreen.kt` (`Segmented` moves to `Theme.kt`), `ui/TodayScreen.kt`
(`iosSwitchColors` goes, `TimePickDialog` takes the theme), `ui/SettingsScreen.kt` (`SettingsGroup` and its
rows), tests that click these pieces. DESIGN.md "Material 3 Expressive, as used": `InsetCard` (28 dp, no stroke,
separated by container tone), `Section` (title-small in `primary` above its group), `LargeTitleScaffold` (large
flexible top app bar with a subtitle for the date and "synced HH:mm", back as an arrow button, actions as round
tonal buttons; pull to refresh and the "Showing data from …" line kept), `Segmented` (connected button group),
`TintButton` (tonal; one filled button for a screen's main action), one chip (32 dp), switches with the icon in
the thumb, the grouped list (rows 2 dp apart, outer corners 24 dp, inner 4 dp, a real chevron icon), one
`ExpandChevron`, `EmptyState`. Names and callers stay.
**Check:** standard, all screens against `system.html`.

### ME4 Navigation: the floating toolbar
Files: `ui/App.kt`, `ui/Theme.kt` (`LocalBottomBar`), `gradle/libs.versions.toml` and `app/build.gradle.kts` (haze
removed), `tools/shots/` (new taps), tests that change tab. `TabBar` becomes the floating toolbar of DESIGN.md:
five icons, the selected one a `primary` pill with its label, content scrolls under it, hidden on pushed screens
as now; the Today icon is the open ring. Each icon carries its tab's name for TalkBack.
**Check:** standard, all five tabs; one JVM test that each of the five tabs is reached by its name.

### ME5 The open stroke and the circa number
Files: `ui/Theme.kt` (or a new `ui/Stroke.kt` if that keeps `Theme.kt` readable), callers only to compile.
`ScoreRing` is drawn as DESIGN.md "1. The open stroke" says: from 1 o'clock anticlockwise, a 300° track, never a
closed circle, the stroke ending short of the dot by the confidence the app already has, the dot landing last.
States: loading (the gap travels round once), empty (a hairline, no dot), learning (a wide gap and "9 of 14
nights"). Settle once per new value, never on a revisit; reduce motion and calm mode draw the final state. The
glow and the gradient go. `CountUp` goes (digits never count up). One helper writes the circa number (DESIGN.md
"4. The circa number"): "c." in `onSurfaceVariant` before an estimate, nothing before a measured value.
**Check:** standard, Today, Sleep, Activity; a JVM test of the geometry (scores 0, 50, 100; each confidence).

### ME6 The usual band, in rows and on charts
Files: `ui/Theme.kt` (`TrendCard`, `Chart`, a new `UsualBand` row), `ui/Charts.kt`, callers only to compile.
DESIGN.md "2. The usual band": the row (hairline, swell, dot, the word first); on a chart nothing is filled
behind the line and the band stands upright at the right edge with its two limits, the last point on it; a
month or longer adds two faint hairlines across the plot; a 64 dp sparkline keeps a small band. The range comes
from the decision above. One pure function gives the word ("below your usual", "in your usual", "a little
above", "above your usual").
**Check:** standard, every screen with a chart; JVM tests of the word and of the range.

### ME7 The day line and the notch
Files: `ui/DayTape.kt` (the drawing and the list under it, not the sheet's inputs), `DayTapeTest`. DESIGN.md
"3. The notch is what you told it" and the flat form of "1. The open stroke": night asleep thick, the waking
day thinner, ring off a gap, now the dot, the hours ahead an open hairline, a workout a short stroke with crisp
ends; a logged thing a 2 dp notch with no icon on the line, 4 dp the smallest step, a lasting thing a thin
bracket that ends in dots when its end is an estimate; under the line the entries in time order, each led by a
notch and a plain icon; the tall line carries word and time.
**Check:** standard, Today and the sheet; a JVM test that entries one minute apart do not overlap.

### ME8 One Fill in sheet
Files: `ui/DayTape.kt`, `ui/TodayScreen.kt` (`CheckInSheet` and the buttons that open the sheets), their tests.
Mockup `fill-in`; audit sections 2.2, 2.3 and section 5 rank 1. "Fill in", "Edit day" and "More about this day"
become one button and one sheet: the tall day line, "I had" as filter chips with a leading icon (a thing
logged today is selected and shows its time), energy and mood as five-stop sliders whose handle is the notch,
feelings as filter chips, then "The whole day" with every field Check-in had. It opens on the day being filled
in. Every entry goes to the same `Api` call with the same content as before. The report lists each old field
and where it is now.
**Check:** standard, the sheet at each of its lengths.

### ME9 The day strip
Files: `ui/Theme.kt` (`DayPicker`), `ui/SleepScreen.kt`, `ui/ActivityScreen.kt`, `ui/HeartScreen.kt`,
`ui/StressScreen.kt`, `ui/BodyScreen.kt` (callers only). DESIGN.md "One layout for every tab", step 2: seven
days as small open rings of the tab's score, the chosen day in a pill, today with its dot; it scrolls back so
any earlier day is still reached; the one date shared by Sleep, Activity and Body stays shared. Scores come
from the trends call `Api` already has.
**Check:** standard, the three tabs; an earlier day is picked and all three tabs show it.

### ME10 Today
Files: `ui/TodayScreen.kt`. Mockup `today`; DESIGN.md table, row Today; audit section 2.1 and section 5 ranks 2,
4, 9, 14. Readiness as the hero (ring, word, sentence, usual band; "why" opens in place with the contributors
on usual bands; a visible "Read today's report"), Sleep and Activity as two small rings, Next with two cards at
most, My day as one card (day line, last entries, the one Fill in button) that moves up under the scores from
18:00 and offers what the ring saw, vitals as a grouped list on usual bands, the foot line. Guess first, calm
mode, the first-run card and "hold my place" keep working.
**Check:** standard, Today in the morning state and after 18:00, calm mode on and off.

### ME11 Sleep
Files: `ui/SleepScreen.kt`. Mockup `sleep`; audit section 2.4 and section 5 ranks 7, 8. Day strip, hero (time
asleep first, then the ring), the night (stages as four lanes and heart rate on one clock, merged with time in
stages), night vitals, Your pattern (tonight only when the day is today, regularity with the band under the
bars, the last 7 nights). Editing a night keeps working; an edited night loses its "c.".
**Check:** standard, a night with data, a night without, an edited night.

### ME12 Activity
Files: `ui/ActivityScreen.kt`. Mockup `activity`; audit section 2.5 and section 5 rank 11. Hero (steps with the
hourly columns against the pale usual-by-this-hour columns, the ring), distance, calories, inactive hours,
workouts with "Add workout", cardio load on its target band, movement, the 30-day row that opens Trends.
**Check:** standard, a day with a workout and a day without.

### ME13 Body: Heart and Stress
Files: `ui/BodyScreen.kt`, `ui/HeartScreen.kt`, `ui/StressScreen.kt`, `BodyHowTest`, `HeartWaveTest`. Mockup `body`;
audit sections 2.6, 2.7 and section 5 ranks 6, 10, 11. Heart: heart rate through the day with two standing
bands and "Measure now", breathing sessions, blood pressure with "Add reading" (the card shows even when
empty), the last 30 days as rows. Stress: the day's zones as four tones of `primary` with the day chart, load
and recovery, Breathe, the last 14 days.
**Check:** standard, both segments, the Heart rate now sheet.

### ME14 Body: Mind
Files: `ui/MindScreen.kt`, `ui/PhqSheet.kt`. Mockup `body`, segment Mind; audit section 2.8 and section 5 ranks
13, 15. Mood chart with the dose steps as tall notches with their strength and the questionnaire as a notch
row; a questionnaire row opens its result, removing it moves to a menu and still asks first; medication; the
titration PDF. The PDF's own colours stay.
**Check:** standard, the segment, the questionnaire sheet from first question to result.

### ME15 Trends: Charts
Files: `ui/TrendsScreen.kt`. Mockup `trends`; audit section 2.9 and section 5 ranks 5, 12. The last 7 days as
small multiples (seven dots on each metric's band) with "Read the week", the month, then the chart explorer
(metric chips in four groups, the range inside the card, the standing band, a named notch row for each logged
thing).
**Check:** standard, each range, one metric from each group.

### ME16 Trends: Insights
Files: `ui/InsightsScreen.kt`. Mockup `trends`, segment Insights; audit section 2.10. The running experiment,
what affects you (a dot and a range for each factor with its day counts and a strength word; a count in place
of a result below the minimum), things you mark, and an empty state.
**Check:** standard, the segment with data and empty.

### ME17 Settings and Appearance
Files: `ui/SettingsScreen.kt`, `ui/CloudModelRows.kt`. Mockup `settings`; audit section 2.13 and section 5 ranks
3, 16, 17 with "Proposed Settings". The ring card (battery as an open ring, last sync, "Sync now"), then ten
groups: Ring, You, Today and logging, Medication and mind, Reports, Notifications, Phone sensors, Appearance,
Server and data, About (version, sync log, Ring lab). Appearance is new: theme, colour from the wallpaper or
Circa's own, pure black (the three keys of ME2), and calm mode, which moves here. Every setting that exists
today is still there; the report lists each old row and where it is now.
**Check:** standard, the root and every page; each Appearance choice changes the app at once.

### ME18 Reports and Breathe take the new pieces
Files: `ui/ReportScreen.kt`, `ui/ReportModel.kt`, `ui/BreatheScreen.kt`, `ui/PulseWave.kt`, their tests. No new
layout: roles in place of fixed hues, the shared pieces, the circa number, one loading look. Breathe keeps its
moving shape and gets the wavy progress, the only one in the app.
**Check:** standard, Reports (today, a week, past weeks) and the three states of Breathe.

### ME19 Widgets
Files: `widget/RingWidget.kt`, `widget/MarkWidget.kt`. Colours from `GlanceTheme`; the ring is the open stroke;
calm mode as now.
**Check:** standard; both widgets placed on the emulator's home screen, light and dark.

### ME20 Sweep
Files: whatever the greps name. Delete what nothing uses (old `AppColors` tokens, Nunito, leftovers of haze and
`CountUp`, composables without a caller). Prove by grep: no `Color(0x` outside `ui/Theme.kt`, no chevron or tick
typed as text, no "Oura". Take each screen's empty, learning, loading and no-server state and fix what is blank
or broken (loading is the travelling gap). Read every custom drawing with TalkBack's text on the emulator.
**Check:** standard with the full set of pictures into `captures/after/`, each compared with `captures/before/`
for anything lost.

### RL1 Version 6.0.0 and a local release build (orchestrator inline)
`app/build.gradle.kts`: versionName 6.0.0, versionCode one above the higher of this branch and `main`.
`./gradlew.bat :app:assembleRelease`, then `apksigner verify --print-certs` (starts `3c236b22`). Update
`CLAUDE.md` where it names the build versions. STOP: merging into `main`, installing on the phone, the push, the
tag and the GitHub release wait for the user's word.

## Verification at the end

- The standard check passes on the branch head, and `captures/after/` holds every screen in light and dark. Two
  short runs stand for the rest (supervisor, 2026-12-22): font scale 1.3, light, over
  `today,sleep,activity,body-heart,trends-charts,settings`; a second, green palette, light, over
  `today,settings-appearance`. They are read for clipped or overlapping text only.
- The four drawings are each defined once (grep for a second ring, band, notch or day line finds none).
- Every row of the two "old field / old setting, where it is now" lists (ME8, ME17) is present in the build.
- Not checked by this plan, for the user: the look and the feel on the real phone, the folded and unfolded
  screen, a wallpaper of the user's own, and a real ring sync on the new build.
