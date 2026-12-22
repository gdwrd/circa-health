"""Takes a picture of every screen of the app on the emulator, over synthetic data. See README.md.

    python tools/shots/shoot.py captures/before [--only today,sleep] [--theme light|dark|both] [--font 1.3]
                                                [--palette 3F6836] [--at 09:30]
"""
import argparse
import datetime as dt
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path
from xml.sax.saxutils import escape
from zoneinfo import ZoneInfo

# name: (link, taps, how). link = the app's own notification link the screen starts from, "" for a plain start.
# A tap names a text or a content description exactly; the last match on the screen is tapped, and the page is
# scrolled down to find it. A number is a wait in seconds. how: "scroll" = one picture per page until the end,
# "still" = one picture once nothing moves, "moving" = one picture at once (the screen never stands still).
SCREENS = {
    "today": ("", [], "scroll"),
    "fill-in": ("", ["Fill in"], "scroll"),
    "check-in": ("journal", ["Yesterday"], "scroll"),  # the same sheet from the reminder, on the other day
    "sleep": ("", ["Sleep"], "scroll"),
    "activity": ("", ["Activity"], "scroll"),
    "body-heart": ("", ["Body"], "scroll"),
    "heart-now": ("", ["Body", "Measure now"], "still"),
    "body-stress": ("", ["Body", "Stress"], "scroll"),
    "resilience": ("", ["Body", "Stress", "Exceptional"], "scroll"),  # the level the synthetic data gives
    "body-mind": ("", ["Body", "Mind"], "scroll"),
    "questionnaire": ("phq", [], "scroll"),
    "trends-charts": ("trends", [], "scroll"),
    "trends-insights": ("insights", [], "scroll"),
    "reports": ("reports", [], "scroll"),
    "week": ("reports", ["Last week"], "scroll"),
    "past-weeks": ("reports", ["Past weeks"], "scroll"),
    "settings": ("", ["Settings"], "scroll"),
    "settings-ring": ("", ["Settings", "Ring"], "scroll"),
    "settings-you": ("", ["Settings", "You"], "scroll"),
    "settings-tiles": ("", ["Settings", "Today and logging"], "scroll"),
    "settings-medication": ("", ["Settings", "Medication and mind"], "scroll"),
    "settings-appearance": ("", ["Settings", "Appearance"], "scroll"),
    "settings-about": ("", ["Settings", "About"], "scroll"),
    "settings-notifications": ("", ["Settings", "Notifications"], "scroll"),
    "settings-phone": ("", ["Settings", "Phone sensors"], "scroll"),
    "settings-reports": ("", ["Settings", "Reports"], "scroll"),
    "settings-data": ("", ["Settings", "Server and data"], "scroll"),
    "sync-log": ("", ["Settings", "About", "Sync log"], "scroll"),
    "ring-lab": ("", ["Settings", "About", "Ring lab"], "scroll"),
    # last: a session leaves a line in the sync log
    "breathe": ("", ["Body", "Stress", "Breathe"], "scroll"),
    "breathe-running": ("", ["Body", "Stress", "Breathe", "Begin"], "moving"),
    "breathe-finished": ("", ["Body", "Stress", "Breathe", "Begin", 21, "Stop"], "still"),
}

APP = "com.nsheremet.circa"
APK = Path(__file__).resolve().parents[2] / "app/build/outputs/apk/debug/app-debug.apk"
SEED = Path(__file__).with_name("seed.py")
DATA = Path(__file__).resolve().parents[2] / "captures" / "shots-db"  # seed.py writes it
API = "http://127.0.0.1:8577"
DAY = "2026-12-22"
BLUE = "415F91"  # always set one: the emulator's own wallpaper colours are not the same after every reset
RING = "02:00:00:00:00:01"  # invented, locally administered
ADB = shutil.which("adb") or str(Path(os.environ.get("LOCALAPPDATA", "")) / "Android/Sdk/platform-tools/adb.exe")
serial = ""


def adb(*args: str) -> bytes:
    """The only way to a device: every command names one, and it is an emulator or nothing is sent."""
    global serial
    if not serial:
        out = subprocess.run([ADB, "devices"], capture_output=True, text=True, check=True).stdout
        serial = next((ln.split("\t")[0] for ln in out.splitlines() if ln.startswith("emulator-") and ln.endswith("\tdevice")), "")
    if not serial.startswith("emulator-"):
        raise SystemExit("No running emulator in `adb devices`; the kit talks to nothing else.")
    r = subprocess.run([ADB, "-s", serial, *args], capture_output=True, timeout=300)
    if r.returncode and re.search(rb"device offline|device '.*' not found", r.stderr):  # another program restarted the adb server: nothing was sent
        subprocess.run([ADB, "-s", serial, "wait-for-device"], timeout=60)
        r = subprocess.run([ADB, "-s", serial, *args], capture_output=True, timeout=300)
    if r.returncode:
        raise RuntimeError(f"adb {' '.join(args)[:120]}: {(r.stderr or r.stdout).decode(errors='replace').strip()[:300]}")
    return r.stdout


def shell(command: str) -> str:
    return adb("shell", command).decode(errors="replace")


def put(name: str, data: bytes | str) -> None:
    """Writes a file of the app's own folder; a debug build lets run-as do that."""
    tmp = DATA / "push.tmp"
    tmp.write_bytes(data.encode() if isinstance(data, str) else data)
    adb("push", str(tmp), "/data/local/tmp/shots.tmp")
    shell(f"chmod 644 /data/local/tmp/shots.tmp && run-as {APP} mkdir -p {name.rsplit('/', 1)[0]} && "
          f"run-as {APP} cp /data/local/tmp/shots.tmp {name} && rm /data/local/tmp/shots.tmp")


def get(path: str) -> dict:
    req = urllib.request.Request(API + path, headers={"Authorization": "Bearer shots"})
    with urllib.request.urlopen(req, timeout=20) as r:
        return json.load(r)


def set_clock(now: int) -> None:
    shell(f"cmd alarm set-time {now * 1000}")


def prepare_device(now: int, at: str, palette: str) -> None:
    """Fixed clock and zone, no animations (the app then runs its reduce-motion branch), a fixed status bar."""
    colours = json.dumps({"android.theme.customization.system_palette": palette, "android.theme.customization.color_source": "preset"})
    shell("settings put global auto_time 0; settings put global auto_time_zone 0; cmd alarm set-timezone Europe/London; "
          "settings put system time_12_24 24; settings put system accelerometer_rotation 0; svc power stayon true; "
          "for s in window_animation_scale transition_animation_scale animator_duration_scale; do settings put global $s 0; done; "
          "input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; "
          f"settings put secure theme_customization_overlay_packages '{colours}'")
    set_clock(now)
    demo = "am broadcast -a com.android.systemui.demo -e command"
    shell(f"settings put global sysui_demo_allowed 1; {demo} enter; {demo} clock -e hhmm {at.replace(':', '')}; "
          f"{demo} battery -e level 80 -e plugged false; {demo} network -e wifi show -e level 4 -e fully true; "
          f"{demo} notifications -e visible false")


def prepare_app(now: int) -> None:
    """An empty app that knows the synthetic backend and an invented ring, with every permission given."""
    shell(f"pm clear {APP}")
    for p in ("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "POST_NOTIFICATIONS", "ACTIVITY_RECOGNITION"):
        shell(f"pm grant {APP} android.permission.{p}")
    shell(f"dumpsys deviceidle whitelist +{APP}")
    strings = {"vm_url": "http://10.0.2.2:8577", "api_token": "shots", "ring_address": RING, "report_name": "Alex",
               "rings": f"{RING}\tDemo ring\tRY02_3.00.33", "mark_names": "Headache\nRacing heart\n"}
    # Background sync is off: it would look for the ring and write to the log while pictures are taken.
    numbers = {"int": {"sync_interval_min": 0, "battery_pct": 78, "step_goal": 8000}, "float": {"sleep_need_h": 7.5},
               "boolean": {"goals_pushed": "true", "asked_battery": "true", "report_writer": "true"},
               "long": {"last_sync_ms": (now - 480) * 1000}}
    put("shared_prefs/circa.xml", "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n"
        + "".join(f'<string name="{k}">{escape(v, {chr(10): "&#10;", chr(9): "&#9;"})}</string>\n' for k, v in strings.items())
        + "".join(f'<{t} name="{k}" value="{v}" />\n' for t, kv in numbers.items() for k, v in kv.items()) + "</map>\n")
    put("databases/samples.db", (DATA / "phone.db").read_bytes())
    put("files/sync_log.txt", "".join(f"22 Dec {h:02d}:{m:02d}:0{i}  {line}\n" for h, m in ((7, 32), (13, 2), (19, 32)) for i, line in enumerate(
        ("Sync started", "Ring: read 288 HR, 48 HRV, 24 activity, 48 stress, 24 SpO2, 1 sleep sessions, battery 78%", "Pushed 433 samples", "Background sync is off; nothing scheduled")))
        if now % 86400 >= 70320 else "")
    # Notes as ReportWriter.kt stores them: the backend's own fallback text plus a sentence, so the app takes them as written.
    notes, weeks = {}, {}

    def note(card: dict, at: int) -> dict:
        return {"hash": "", "text": card["fallback"] + " This note is sample text.", "at": at, "advice": card["advice"], "verdict": card.get("verdict"),
                "facts": card["facts"], "fallback": card["fallback"], "quiet": False}

    midnight = now - now % 86400
    for card in get("/report")["cards"]:
        notes[f"{DAY}/{card['kind']}"] = note(card, midnight + 27120)
    if now > midnight + 50400:
        notes[f"{DAY}/update-{midnight + 50400}"] = {"at": midnight + 50400, "text": "You have been on your feet more than usual since this morning. This note is sample text.",
                                                     "advice": ["Take a short walk before the evening"], "evening": False}
    for start in ("2026-12-14", "2026-12-07", "2026-11-30", "2026-11-23"):
        for card in get(f"/report/week?start={start}")["cards"]:
            weeks[f"{start}/{card['kind']}"] = note(card, midnight - 86400 + 27120)
    put("files/reports.json", json.dumps(notes))
    put("files/weeks.json", json.dumps(weeks))
    # The writer counts as ready when its model file is there: an empty file of the right size (sparse, no download).
    # Every card has its note, so nothing ever loads it.
    folder = f"/sdcard/Android/data/{APP}/files"
    shell(f"mkdir -p {folder} && truncate -s 2588147712 {folder}/model.litertlm")


def picture() -> bytes:
    return adb("exec-out", "screencap", "-p")


def settled() -> bytes:
    """The screen once two pictures 0.7 s apart are the same."""
    old = picture()
    for _ in range(20):
        time.sleep(0.7)
        new = picture()
        if new == old:
            return new
        old = new
    raise RuntimeError("the screen never stood still")


def drag_up() -> None:
    """A page down. The finger rests before it lifts, so there is no fling and the list stops at the same pixel."""
    moves = " ".join(f"input motionevent MOVE 540 {y};" for y in (1700, 1400, 1100, 800, 700, 700))
    shell(f"input motionevent DOWN 540 1900; {moves} sleep 0.2; input motionevent MOVE 540 700; input motionevent UP 540 700")
    time.sleep(1.5)  # the stretch at the end of a list has to spring back, or the next drag starts from a wrong place


def find(label: str) -> tuple[int, int] | None:
    try:
        xml = adb("exec-out", "uiautomator", "dump", "/dev/tty").decode(errors="replace")
        root = ET.fromstring(xml[xml.index("<?xml"):xml.rindex(">") + 1])
    except (ValueError, ET.ParseError):  # "could not get idle state": the caller asks again
        return None
    hit = None
    for n in root.iter("node"):
        if label in (n.get("text"), n.get("content-desc")):
            x0, y0, x1, y1 = map(int, re.findall(r"\d+", n.get("bounds", "")))
            if x1 > x0 and y1 > y0:
                hit = (x0 + x1) // 2, (y0 + y1) // 2
    return hit


def tap(label: str) -> None:
    for attempt in range(14):
        if at := find(label):
            shell(f"input tap {at[0]} {at[1]}")
            return
        if attempt < 3:  # still loading
            time.sleep(1)
        else:
            drag_up()
    raise RuntimeError(f'"{label}" is not on the screen')


def shoot(name: str, folder: Path, suffix: str, now: int) -> None:
    link, taps, how = SCREENS[name]
    shell(f"am force-stop {APP}")
    set_clock(now)
    shell(f"am start -W -n {APP}/.MainActivity" + (f" --es open {link} --es date {DAY}" if link else ""))
    time.sleep(2)
    for step in taps:
        if isinstance(step, str):
            tap(step)
            time.sleep(0.8)
        else:
            time.sleep(step)
    if how != "moving":
        time.sleep(1.5)  # the requests of the screen just opened
    if how != "scroll":
        (folder / f"{name}-{suffix}.png").write_bytes(picture() if how == "moving" else settled())
        return
    page = settled()
    for i in range(1, 16):
        (folder / f"{name}-{suffix}-{i}.png").write_bytes(page)
        drag_up()
        last, page = page, settled()
        if page == last:
            return
    raise RuntimeError("the page did not end after 15 pictures")


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("folder", type=Path)
    p.add_argument("--only", default=",".join(SCREENS), help="screen names, comma separated: " + ", ".join(SCREENS))
    p.add_argument("--theme", choices=("light", "dark", "both"), default="both")
    p.add_argument("--font", type=float, default=1.0)
    p.add_argument("--palette", default=BLUE, help="seed colour of the system palette, RRGGBB (%(default)s)")
    p.add_argument("--at", default="19:40", metavar="HH:MM", help="the hour of 22 December 2026")
    a = p.parse_args()
    names = a.only.split(",")
    if unknown := [n for n in names if n not in SCREENS]:
        p.error(f"no such screen: {', '.join(unknown)}")
    if not re.fullmatch(r"[0-9A-Fa-f]{6}", a.palette):
        p.error("--palette takes RRGGBB")
    now = int(dt.datetime.combine(dt.date.fromisoformat(DAY), dt.time.fromisoformat(a.at), ZoneInfo("Europe/London")).timestamp())
    shell("true")  # refuses here, before anything starts, when there is no emulator
    a.folder.mkdir(parents=True, exist_ok=True)

    try:
        urllib.request.urlopen(API + "/health", timeout=2)
        raise SystemExit(f"{API} already answers: stop that backend, a run starts its own from a fresh database.")
    except OSError:
        pass
    failed = []
    server = subprocess.Popen([sys.executable, str(SEED), "--serve", "--at", a.at])
    try:
        for _ in range(180):  # building the database takes about half a minute
            try:
                urllib.request.urlopen(API + "/health", timeout=2)
                break
            except OSError:
                if server.poll() is not None:
                    raise SystemExit("seed.py failed")
                time.sleep(1)
        prepare_device(now, a.at, a.palette)
        adb("install", "-r", str(APK))
        shell(f"settings put system font_scale {a.font}")
        for theme in ("light", "dark") if a.theme == "both" else (a.theme,):
            shell(f"cmd uimode night {'yes' if theme == 'dark' else 'no'}")
            prepare_app(now)
            suffix = theme + (f"-font{a.font}" if a.font != 1 else "") + (f"-{a.palette}" if a.palette != BLUE else "")
            for name in names:
                for old in a.folder.glob(f"{name}-{suffix}*.png"):  # a page less than last time leaves no stale picture
                    if re.fullmatch(re.escape(f"{name}-{suffix}") + r"(-\d+)?\.png", old.name):
                        old.unlink()
                try:
                    shoot(name, a.folder, suffix, now)
                    print(f"{name}-{suffix}", flush=True)
                except (RuntimeError, subprocess.TimeoutExpired) as e:
                    failed.append(f"{name}-{suffix}")
                    print(f"FAILED {name}-{suffix}: {e}", file=sys.stderr, flush=True)
    finally:
        server.kill()
        server.wait()
        shell("settings put system font_scale 1.0; cmd uimode night no")
    if failed:
        sys.exit(f"{len(failed)} failed: {', '.join(failed)}")


if __name__ == "__main__":
    main()
