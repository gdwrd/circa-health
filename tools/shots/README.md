# Screenshot kit

Takes a picture of every screen of the app on the emulator, over synthetic data. All commands are for Git Bash, from
the root of the checkout.

```bash
# 1. The emulator (leave it running)
"$LOCALAPPDATA/Android/Sdk/emulator/emulator.exe" -avd Pixel_9a -no-window -no-snapshot-save >/dev/null 2>&1 &

# 2. The build to look at
./gradlew.bat :app:assembleDebug

# 3. Light and dark, then light at font scale 1.3
python tools/shots/shoot.py captures/before
python tools/shots/shoot.py captures/before --theme light --font 1.3

# Only some screens, another hour of the day, another system palette
python tools/shots/shoot.py captures/ME10 --only today,sleep --at 09:30
python tools/shots/shoot.py captures/ME2 --only today --palette 8F4C38
```

`shoot.py` does the rest itself: it builds a fresh database, starts the backend on port 8577 and stops it at the end,
installs the debug build, **clears the app's data on the emulator**, writes the app's preferences and grants its
permissions. The screens and the taps that lead to them are the table `SCREENS` at the top of `shoot.py`; when a label
moves, change its line there. A screen whose tap finds no target is reported and skipped, and the run ends with a
non-zero exit code. Pictures are `<screen>-<theme>[-font1.3][-<palette>][-<page>].png`; a long screen has one per page.

If the emulator holds a release-signed build, the install fails. Remove it from the emulator only:
`"$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe" -s emulator-5554 uninstall com.nsheremet.circa`.

## Safety

- Every adb command goes through `adb()` in `shoot.py`, which names a serial that starts with `emulator-` or refuses.
- `seed.py` has no option for an address. It makes its requests inside its own process and listens on 127.0.0.1 only.
  It writes only `captures/shots-db/`, which it deletes and rebuilds.
- All data is invented by one seeded generator. The ring address is made up and background sync is off.

## The backend by itself

To click through the app by hand after a run (which leaves the app pointed at this address):

```bash
python tools/shots/seed.py --serve            # about half a minute, then http://127.0.0.1:8577, token "shots"
```

Ctrl+C stops it. `shoot.py` refuses to start while it runs. The app reaches it as `http://10.0.2.2:8577`.

## What stands still

- **Clock.** It is Tuesday 22 December 2026, 19:40 in London, or `--at`. In the backend it stands still. On the emulator
  `cmd alarm set-time <ms>` works without root once automatic time is off; it is set again before every screen and
  runs on from there, so a screen that shows seconds or takes over a minute may differ.
- **Animations** are off (the three system scales are 0). The app then takes its reduce-motion branch: pictures show the
  final state, never a movement.
- **Status bar** is in SystemUI demo mode: fixed time, battery and Wi-Fi, no notifications.
- `breathe-running` counts seconds, and `breathe-finished` shows how long the session took. These two can differ between runs.
- Two full runs on 22 December 2026 gave the same 140 files. Apart from the Breathe screens, only the day tape differed: the
  hatching after "now" on `today` and `fill-in` moves by a pixel or less with the seconds of the clock.

After a run the emulator keeps this clock and status bar. To give them back:

```bash
adb="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
"$adb" -s emulator-5554 shell "am broadcast -a com.android.systemui.demo -e command exit; settings put global auto_time 1; settings put global auto_time_zone 1; for s in window_animation_scale transition_animation_scale animator_duration_scale; do settings put global \$s 1; done"
```

## System palette

These work from the shell on this emulator (API 36). Without `--palette` the kit sets the blue one.

```bash
# blue: android:color/system_accent1_500 becomes #5a77ab
"$adb" -s emulator-5554 shell "settings put secure theme_customization_overlay_packages '{\"android.theme.customization.system_palette\":\"415F91\",\"android.theme.customization.color_source\":\"preset\"}'"
# terracotta: #ad634e (3F6836 gives a green, #57824d)
"$adb" -s emulator-5554 shell "settings put secure theme_customization_overlay_packages '{\"android.theme.customization.system_palette\":\"8F4C38\",\"android.theme.customization.color_source\":\"preset\"}'"
# check, a few seconds later
"$adb" -s emulator-5554 shell cmd overlay lookup android android:color/system_accent1_500
```

## What the data shows

41 days up to today: nights with all four stages (last night with one short waking, one night missing 16 days ago), heart
rate, HRV, stress, blood oxygen, skin temperature, steps, three days of the motion log, the ring off from 13:20 to 13:55
today, an afternoon walk, a workout every third day, coffee, meals, alcohol on six evenings, energy and mood on most days,
medication with one dose step, two blood pressure readings, one questionnaire result, breathing sessions, marks, morning
guesses and a running experiment. Report notes are the backend's own fallback text plus "This note is sample text.";
the model file is an empty file of the right size, so do not press Regenerate or Update me.

Left out: naps, phone screen times, sick days, "Hold my place", rides, and the live heart-rate reading (there is no ring).
Home-screen widgets and system dialogs are not in the kit.

## Windows traps

- An agent's background shell has a time limit and takes the emulator down with it. Start it detached instead:
  `powershell.exe -NoProfile -Command 'Start-Process "$env:LOCALAPPDATA\Android\Sdk\emulator\emulator.exe" -ArgumentList "-avd","Pixel_9a","-no-window","-no-snapshot-save"'`
- Git Bash rewrites arguments such as `/sdcard/...` into Windows paths. For adb commands by hand that name one, put
  `MSYS_NO_PATHCONV=1` in front. The two scripts are not affected.
- `adb shell screencap -p > file` can damage the picture; use `adb exec-out screencap -p > file`.
