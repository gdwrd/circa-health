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
| C0 | Chart kit | `ui/Charts.kt`, `ui/Band.kt` | now |
| G1 | Live backgrounds | new `ui/Backdrop.kt`, `ui/Theme.kt`, the host in `ui/App.kt`, Appearance in `ui/SettingsScreen.kt`, `Prefs.kt` (one setting) | P1a |
| C1..C7 | The charts, one item per screen | that screen's file | C0, P1b |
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

### C0 to C7: the charts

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

(The supervisor adds this section when the chart research is in. C0 may start on the kit's obvious parts: axis text no
smaller than 11 sp, a shared tooltip for the touched point, one chart height per kind.)
