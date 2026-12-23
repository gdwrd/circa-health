# Circa — agent rules

Colmi R02 ring → Android app (`app/`, package `com.nsheremet.circa`, applicationId `com.nsheremet.circa`) → backend (`/api/v1/import/prometheus`, samples stored in `circa.db`).
The Python backend (`backend/`) serves that import path, stores the samples and computes Sleep / Readiness / Activity scores.
The plans are `docs/PLAN.md` … `docs/PLAN17.md` (app and backend: `PLAN10.md`; ring firmware: `PLAN11.md`; on-phone reports: `PLAN12.md`; day timeline: `PLAN13.md`; mental health: `PLAN14.md`; weekly report, tiles, phone walks: `PLAN15.md`; app layout: `PLAN16.md`; R09 firmware from scratch: `PLAN17.md`, research `docs/newfw/`; Material 3 Expressive look: `PLAN18.md`, design `docs/design/m3/DESIGN.md`, in the app since 6.0.0; polish for 6.1.0: `PLAN19.md`; fewer words, clear marks: `PLAN20.md`); the task ledger is `NEXTSTEPS.md`.
Ring firmware work lives in `emu/` (emulator `ringemu.py`, patch builder `patch_fw.py`; see `emu/README.md`). Check: `python -m pytest -q -p no:faulthandler emu/test_ringemu.py`. A firmware patch goes on a ring only after it passes there, installed through the emulated update.

## Token Economy & Workflow
- Ponytail applies: smallest complete change, code first, minimal prose. No abstractions, options or "for later" code.
- One ledger item per session. After it lands, update `NEXTSTEPS.md` (summary line, next item promoted) so the user can `/clear`.
- Read only the files the ledger item names plus `## Facts that still hold`. Do not grep the repo to "get context".
- Never open: `app/build/**`, `.gradle/**`, `*.apk`, `*.jks`, `keystore.properties` (secrets; read by Gradle only), `infra/.env`,
  `*.bin` and `emu/sdk-ref/**` (firmware and SDK binaries: inspect with a Python one-off).
  Inspect an APK with `apksigner verify --print-certs`, never by unzipping it.
- Secrets (`API_TOKEN`, keystore passwords) live in gitignored files only; never print or commit them.

## Kotlin / Android Rules
- Kotlin 2.3.21 (built into AGP, pinned in the top-level build file), AGP 9.1.1, Gradle 9.3.1, compileSdk 37, minSdk 31, targetSdk 35, JVM 17, Compose BOM 2026.12.00 (material3 1.5.0). Versions go in `gradle/libs.versions.toml`, never inline.
- Check a change: `.\gradlew.bat :app:compileDebugKotlin` (PowerShell; `./gradlew.bat` from Git Bash). The compile is the main check. The only app tests are Robolectric UI tests in `app/src/test` (`.\gradlew.bat :app:testDebugUnitTest`, JVM, no device); run them when `ui/Theme.kt` or `ui/App.kt` changes.
- Release build (only when the ledger item is a release): `.\gradlew.bat assembleRelease` → `app/build/outputs/apk/release/app-release.apk`, then
  `& "$env:LOCALAPPDATA\Android\Sdk\build-tools\35.0.0\apksigner.bat" verify --print-certs app\build\outputs\apk\release\app-release.apk`.
  Cert SHA-256 must start `3c236b22` (same keystore as v1.0.0 or Android refuses the upgrade).
- Metric emission pattern: `metrics += Metric(name, labels, value, timestampMs)` in `SyncWorker.buildMetrics`; the `last*Ms` watermark in `Prefs` decides what is new (sleep has none: every session the ring holds is re-sent each sync). Follow it.
- The UI is Jetpack Compose + Material 3 Expressive as `docs/design/m3/DESIGN.md` describes: colour only from `MaterialTheme.colorScheme` roles and the derived tokens in `ui/Theme.kt` (no inline colours, no fixed hue for a category); the open stroke, the usual band, the notch and day line and the circa number are shared composables, never redrawn in a screen; keep `ColmiProtocol`, `ColmiConnection`, `SyncWorker`, `MetricsPusher`, `Prefs` unchanged except what the ledger item names.

## Python Rules (backend/)
- Python 3.12 in Docker, 3.13 locally. FastAPI, sqlite3 stdlib, httpx. No ORM, no pydantic models beyond what FastAPI needs, no extra packages without a ledger item saying so.
- Type hints on every function signature. `scoring.py` is pure functions (no I/O) so it is unit-testable.
- Check: `python -m compileall -q backend/app` then `python -m pytest backend/tests -q` (install once: `pip install -r backend/requirements.txt`).
- Test only what changed: `python -m pytest backend/tests/test_<area>.py -q`. The full backend suite is small; run it. Never run Android instrumented tests (none exist).
- Scores are approximations against personal 14-day baselines. Never label them "Oura scores" in code, UI or docs.

## Infra
- Compose file: `infra/docker-compose.yml`; `.env` next to it (gitignored), `infra/.env.example` is the template.
- Check: `docker compose -f infra/docker-compose.yml config -q` (export `API_TOKEN=x` first). Local stack: `docker compose -f infra/docker-compose.yml up -d --build`; backend `:8429` only. Backup = copy `circa.db` (`docker cp circa-backend:/data/circa.db .`).
- Homelab deploy: `scp` changed dirs to `d0p3@192.168.0.104:~/ring-health/`, then `ssh d0p3@192.168.0.104 "cd ~/ring-health/infra && docker compose up -d --build"`. Never `docker compose down -v` (deletes 10 y of ring data).
- Never regenerate committed data or re-import history as a check.

# Finishing work
Do not stop while you still owe work the user asked for. Be persistent. Status notes are fine. If the next step does not need an answer, keep going. For errors, timeouts or failing tools, diagnose first, then retry or use another tool. For a hard blocker (do-not-touch file, safety guardrail), leave it, say what you found, and find another safe way. Stop only when you need user input or the blocker is deliberate. This does not skip confirmation on risky or destructive actions.
