"""Runs the ring's algorithms (beats.c, motion.c) on this machine, on made-up signals with known answers and on the files in
recordings/ against float references written here: python -m pytest -q fw/test_algo_c.py.  -s prints the numbers of
docs/newfw/ALGO.md.  Needs numpy and clang or gcc; skipped without them."""
import ctypes as C
import math
import random
import shutil
import subprocess
import sys
from pathlib import Path

import pytest

np = pytest.importorskip("numpy")
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "backend"))
from app.tape import GAP, LOW, OK, _fields  # noqa: E402

CC = shutil.which("clang") or shutil.which("gcc")
REC = HERE.parent / "recordings"
FS = 25.1                                   # the RY02's rate; the period the detector is given matches it
PERIOD = round(65536 / FS)
SAMPLE, LOST, IDLE = 0, 1, 2                # what an entry of a motion stream is
REST, ACTIVE, CHECK_WORN = 1, 2, 4

GLUE = """
#include <string.h>
#include "beats.h"
#include "motion.h"
/* x: 1 << 30 = a lost sample, (1 << 30) + 1 = the LED is changed here. beats: at, interval, pulse, kind each. Frames one after another, their start (4 bytes) and length first. */
int run_beats(const int32_t *x, int n, uint32_t t0, int period, uint32_t *beats, uint8_t *frames, int *framed, tape_optic_t *optic) {
    beats_t b; beat_t t; beats_frame_t f = {0}; int found = 0; uint8_t *out = frames;
    beats_init(&b); beats_start(&b, t0, (uint16_t)period);
    for (int i = 0; i < n; i++) {
        if (x[i] >> 30 == 1) { beats_skip(&b, !(x[i] & 1)); continue; }
        if (!beats_push(&b, x[i], &t)) continue;
        *beats++ = t.at; *beats++ = t.interval; *beats++ = t.pulse; *beats++ = t.kind; found++;
        if (!beats_frame_add(&f, &t, 9)) {
            memcpy(out, &f.start, 4); out[4] = f.n; memcpy(out + 5, f.buf, f.n); out += 5 + f.n;
            f.n = 0; beats_frame_add(&f, &t, 9);
        }
    }
    if (f.n) { memcpy(out, &f.start, 4); out[4] = f.n; memcpy(out + 5, f.buf, f.n); out += 5 + f.n; }
    *framed = (int)(out - frames);
    beats_optic(&b, optic);
    return found;
}
int run_motion(const int16_t *raw, const uint8_t *what, int n, int len, tape_motion_t *out, uint8_t *still, uint8_t *gate) {
    motion_t m; gate_t g = {0}; int epochs = 0;
    motion_init(&m, (uint8_t)len);
    for (int i = 0; i < n; i++, raw += 3) {
        if (!(what[i] == 2 ? motion_idle(&m, raw) : motion_push(&m, what[i] ? 0 : raw))) continue;
        still[epochs] = (uint8_t)motion_take(&m, out);
        gate[epochs++] = gate_push(&g, out++);
    }
    return epochs;
}
int run_still(const tape_motion_t *e, int n, tape_still_t *out) {       /* the runs, as the firmware would write them */
    still_t s = {0}; int runs = 0;
    for (int i = 0; i < n; i++) if (!still_add(&s, e + i)) { still_take(&s, out + runs++); if (!still_add(&s, e + i)) return -1; }
    still_take(&s, out + runs++);
    return runs;
}
"""


@pytest.fixture(scope="module")
def lib(tmp_path_factory: pytest.TempPathFactory) -> C.CDLL:
    if not CC:
        pytest.skip("no host C compiler (clang or gcc) on the PATH: beats.c and motion.c were not run")
    out = tmp_path_factory.mktemp("algo")
    (out / "glue.c").write_text(GLUE)
    names = ("run_beats", "run_motion", "run_still", "motion_log", "motion_sqrt")
    export = [f"-Wl,/EXPORT:{n}" for n in names] if sys.platform == "win32" and "clang" in CC else ["-fPIC"] if sys.platform != "win32" else []
    trap = ["-fsanitize=undefined", "-fsanitize-trap=undefined"] if "clang" in CC else []       # an overflow ends the run
    subprocess.run([CC, "-shared", "-O1", "-std=c99", "-Wall", "-Wextra", "-Werror", *trap, f"-I{HERE}", *export,
                    *(str(HERE / f) for f in ("beats.c", "motion.c", "tape.c")), str(out / "glue.c"), "-o", str(out / "algo.dll")], check=True)
    lib = C.CDLL(str(out / "algo.dll"))
    lib.motion_log.restype, lib.motion_log.argtypes = C.c_uint8, [C.c_uint32]
    lib.motion_sqrt.restype, lib.motion_sqrt.argtypes = C.c_uint32, [C.c_uint32]
    return lib


def ptr(a: "np.ndarray") -> C.c_void_p:
    return a.ctypes.data_as(C.c_void_p)


def L(v: float) -> int:
    return min(255, round(16 * math.log2(1 + v)))


def test_log_and_root(lib: C.CDLL) -> None:
    for v in range(1 << 16):                                 # a tie within 0.001 may go either way
        assert lib.motion_log(v) == L(v) or abs(16 * math.log2(1 + v) % 1 - 0.5) < 0.001
    assert lib.motion_log(2**32 - 1) == 255
    for v in [*range(2000), 2**32 - 1, *(random.Random(1).randrange(2**32) for _ in range(5000))]:
        assert lib.motion_sqrt(v) == math.isqrt(v)


# ---- beats ----

class Beats:
    def __init__(self, lib: C.CDLL, x: "np.ndarray", t0: int = 0) -> None:
        x = np.ascontiguousarray(x, "<i4")
        beats, frames, framed, optic = np.zeros((len(x), 4), "<u4"), np.zeros(9 * len(x) + 300, "u1"), C.c_int(), np.zeros(14, "u1")
        n = lib.run_beats(ptr(x), len(x), C.c_uint32(t0), PERIOD, ptr(beats), ptr(frames), C.byref(framed), ptr(optic))
        self.at, self.interval, self.pulse, self.kind = beats[:n].astype(np.int64).T
        self.s = self.at / 256
        self.optic = _fields("OPTIC", optic.tobytes())
        self.frames, raw = [], frames.tobytes()[:framed.value]
        while raw:
            self.frames.append(_fields("BEATS", raw[5:5 + raw[4]]) | {"at": int.from_bytes(raw[:4], "little")})
            raw = raw[5 + raw[4]:]

    def share(self, kind: int) -> float:
        return float((self.kind[1:] == kind).mean())


def ppg(rr: "np.ndarray", amp: float = 600, noise: float = 12, seed: int = 0) -> tuple["np.ndarray", "np.ndarray"]:
    """Light that falls when blood arrives, with a second wave, and the true times of the steepest falls."""
    at = 1 + np.cumsum(np.r_[0, rr])
    t = np.arange(int((at[-1] + 1) * FS)) / FS
    y = np.random.default_rng(seed).normal(0, noise, len(t))
    for b in at:
        u = t - b
        y += amp * (0.5 * (1 + np.tanh(u / 0.055)) * np.exp(-np.clip(u, 0, None) / 0.28) + 0.18 * np.exp(-((u - 0.36) / 0.07) ** 2))
    return np.round(60000 - y).astype(np.int64), at


def off(b: Beats, true: "np.ndarray") -> "np.ndarray":
    """ms from each beat to the nearest true one; a fixed delay of the detector taken off."""
    d = b.s[:, None] - true[None]
    d = d[np.arange(len(d)), abs(d).argmin(1)] * 1000
    return d - np.median(d)


def rates(bpm: float, n: int = 60, seed: int = 1, spread: float = 0.03) -> "np.ndarray":
    return 60 / bpm * (1 + np.random.default_rng(seed).normal(0, spread, n))


@pytest.mark.parametrize("bpm", [38, 45, 60, 75, 100, 130, 160, 180])
def test_clean_pulse(lib: C.CDLL, bpm: int) -> None:
    x, true = ppg(rates(bpm))
    b = Beats(lib, x)
    ok = b.kind == OK
    err = off(b, true)[ok]
    print(f"\n{bpm} bpm: {len(b.at)} of {len(true)} beats, clean {ok.sum()}, error sd {err.std():.1f} max {abs(err).max():.1f} ms")
    swing = [np.ptp(x[int(p * FS):int(q * FS)]) for p, q in zip(true, true[1:])]
    assert len(true) - 1 <= len(b.at) <= len(true) and ok.sum() >= 50 and err.std() < 8 and abs(err).max() < 30
    assert not (b.kind[1:] == GAP).any() and abs(b.optic["bpm"] - bpm) <= 2 and b.optic["valid"] >= 80
    assert abs(b.optic["level"] - x.mean()) < 2 and abs(b.optic["pulse"] - L(np.median(swing))) <= 2


def test_summary_and_frames_say_what_the_beats_say(lib: C.CDLL) -> None:
    x, true = ppg(rates(66, 150))
    x[1500:1800] = x[1500]                                   # 12 s without a pulse: a gap in a frame
    b = Beats(lib, x, t0=0x8000)                             # the window starts half a second into a second
    assert abs(Beats(lib, x).at + 128 - b.at).max() == 0
    clean = np.where(b.kind == OK, b.interval, 0)
    pairs = np.array([clean[i] - clean[i - 1] for i in range(1, len(clean)) if clean[i] and clean[i - 1]]) / 256 * 1000
    assert b.optic["bpm"] == round(60 * 256 * (clean > 0).sum() / clean.sum())
    assert abs(b.optic["valid"] - 100 * clean.sum() / 256 / (len(x) / FS)) <= 1
    assert abs(b.optic["rmssd"] / 4 - np.sqrt((pairs ** 2).mean())) < 0.5
    got = []
    for f in b.frames:
        assert f["detector"] == 1 and f["led"] == 9 and abs(f["pulse"] - b.optic["pulse"]) <= 2
        steps = [v for v, _ in f["beats"]]
        assert sum(steps) <= 60 * 256 and f["start"] == f["at"] % 256 and f["beats"][0][1] != GAP
        got += [(f["at"] + sum(steps[:i + 1]), k) for i, (_, k) in enumerate(f["beats"])]
    assert len(b.frames) >= 3 and GAP in b.kind[1:]
    assert [g for g in got if g[1] != GAP] == [(t, k) for t, k in zip(b.at, b.kind) if k != GAP][1:]     # every interval, at its time, by the backend's decoder


def test_rate_change(lib: C.CDLL) -> None:
    x, true = ppg(np.r_[np.full(30, 1.0), np.linspace(1, 0.5, 20), np.full(40, 0.5)])
    b = Beats(lib, x)
    assert (b.kind == OK).sum() > 80 and abs(off(b, true)).max() < 30
    x, true = ppg(np.r_[np.full(30, 1.0), np.full(40, 0.6)])                      # at once: a few intervals to believe it
    b = Beats(lib, x)
    assert b.share(OK) > 0.85 and abs(off(b, true)).max() < 30


@pytest.mark.parametrize("wander, clean", [(600, 0.8), (1200, 0.35)])
def test_baseline_wander(lib: C.CDLL, wander: float, clean: float) -> None:
    x, true = ppg(rates(62))
    t = np.arange(len(x)) / FS
    b = Beats(lib, x + (wander * np.sin(2 * np.pi * 0.25 * t) + 4000 * np.sin(2 * np.pi * 0.02 * t)).astype(int))
    ok = b.kind == OK
    print(f"\nbreathing {wander / 600:.0f} times the pulse: clean {b.share(OK):.2f}")
    assert b.share(OK) > clean and abs(off(b, true)[ok]).max() < 30


@pytest.mark.parametrize("seed", range(8))
@pytest.mark.parametrize("kind", ["walk", "swing", "knock"])
def test_artefact_gives_no_clean_beats(lib: C.CDLL, kind: str, seed: int) -> None:
    rng = np.random.default_rng(seed)
    x, true = ppg(rates(62, seed=seed), seed=seed)
    t = np.arange(len(x)) / FS
    hit = (t > 20) & (t < 27)
    if kind == "walk":
        x[hit] += np.cumsum(rng.normal(0, 700, hit.sum())).astype(int)
    elif kind == "swing":                                    # as regular as a pulse, and five times larger
        x[hit] += (3000 * np.sin(2 * np.pi * 1.7 * t[hit])).astype(int)
    else:
        x[hit] += (rng.normal(0, 8000, hit.sum()) * (rng.random(hit.sum()) < 0.2)).astype(int)
    b = Beats(lib, x)
    ok = b.kind == OK
    assert abs(off(b, true)[ok]).max() < 45                  # no clean beat where there is none
    assert ok[(b.s < 20) | (b.s > 32)].mean() > 0.8          # and back within 5 s


def test_led_steps(lib: C.CDLL) -> None:
    x, true = ppg(rates(62))
    for told in (False, True):
        y = np.where(np.arange(len(x)) >= 750, x * 1.5, x)
        y = np.where(np.arange(len(x)) >= 1100, y * 0.4, y).astype(np.int64)
        if told:
            y = np.insert(y, [750, 1100], (1 << 30) + 1)
        b = Beats(lib, y)
        assert (b.kind == GAP).sum() == 2 and b.share(OK) > 0.8 and abs(off(b, true)[b.kind == OK]).max() < 30
        assert (b.kind != OK).sum() <= 12


def test_lost_samples_keep_the_time(lib: C.CDLL) -> None:
    x, true = ppg(rates(62))
    x[700:720] = 1 << 30
    b = Beats(lib, x)
    assert (b.kind == GAP).sum() == 1 and abs(off(b, true)[b.kind == OK]).max() < 30
    x[:] = 1 << 30
    x[:len(x) // 2] = ppg(rates(62))[0][:len(x) // 2]        # the second half lost: half of the window can be valid
    assert 35 <= Beats(lib, x).optic["valid"] <= 50


def test_nothing_to_find(lib: C.CDLL) -> None:
    rng = np.random.default_rng(0)
    for x in (np.full(1500, 60000), np.zeros(1500), rng.integers(-80, -60, 1500), np.full(1500, 65535)):
        assert not len(Beats(lib, x).at)
    for seed in range(20):                                   # noise: peaks, but none clean beyond chance
        b = Beats(lib, np.random.default_rng(seed).normal(60000, 30, 1500))
        assert b.optic["valid"] <= 5


def test_any_input_is_survived(lib: C.CDLL) -> None:
    rng = np.random.default_rng(3)
    for size in (10, 3000, 1 << 16, 1 << 20):                # the build traps overflows
        Beats(lib, rng.integers(-size, size, 4000))
        Beats(lib, np.where(rng.random(4000) < 0.5, size, 0))
        Beats(lib, 60000 + np.cumsum(rng.integers(-size // 50 - 1, size // 50 + 2, 4000)).clip(-59999, 1 << 20))


def light(path: Path) -> "np.ndarray":
    """The pulse channel of an app recording: emu/README.md, Replay."""
    v = np.loadtxt(path, delimiter=",", skiprows=1, dtype=np.int64, ndmin=2)[:, 2]
    x = (v & 0x1FFFFF)[v >> 21 == 1]
    return np.where(x >= 1 << 20, x - (1 << 21), x)


def reference(x: "np.ndarray") -> "np.ndarray":
    """Beat times by floats, looking both ways: band-pass 0.5 to 8 Hz by FFT, 8 times finer, the steepest falls that top 40 % of the
    steepest within 2 s. Stretches between level jumps on their own."""
    cut = [0, *(np.flatnonzero(abs(np.diff(x)) > abs(x[1:]) / 16) + 1), len(x)]
    out = []
    for a, b in zip(cut, cut[1:]):
        if b - a < 100:
            continue
        y, n, up = x[a:b] - x[a:b].mean(), b - a, 8
        f = np.arange(n + 1) * FS / (2 * n)
        gate = np.clip((f - 0.4) / 0.2, 0, 1) * np.clip((9 - f) / 2, 0, 1)
        d = -np.fft.irfft(np.fft.rfft(np.r_[y, y[::-1]]) * gate * 2j * np.pi * f, 2 * n * up)[:n * up] * up
        top = np.array([d[max(0, i - 2 * 25 * up):i + 2 * 25 * up].max() for i in range(0, len(d), 20)]).repeat(20)[:len(d)]
        peaks = [i for i in range(1, len(d) - 1) if d[i - 1] < d[i] >= d[i + 1] and d[i] > 0.4 * top[i]
                 and d[i] >= d[max(0, i - 6 * up):i + 6 * up].max()]
        out += [(a + i / up) / FS for i in peaks]
    return np.array(out)


def recordings(kind: str) -> list[Path]:
    return sorted(REC.glob(f"circa-{kind}-*.csv"))


def test_recorded_light(lib: C.CDLL) -> None:
    """RY02 recordings: another optical chip than the R09's, and no ECG. This compares two methods; it does not say that either is right."""
    files = [f for f in recordings("light") if len(light(f)) > 300]
    if not files:
        pytest.skip("no light recordings in recordings/")
    errors, beats, clean, alone = [], 0, 0, 0
    print()
    for path in files:
        x = light(path)
        b, ref = Beats(lib, x), reference(x)
        d = b.s[:, None] - ref[None]
        near = abs(d).argmin(1)
        far = abs(d[np.arange(len(d)), near]) > 0.06
        ok = np.flatnonzero(b.kind == OK)
        both = [i for i in ok if not far[i] and not far[i - 1] and near[i] == near[i - 1] + 1]
        err = [(b.interval[i] / 256 - ref[near[i]] + ref[near[i - 1]]) * 1000 for i in both]
        mine, theirs = b.interval[both] / 0.256, np.diff(ref)[near[both] - 1] * 1000
        follow = [k for k in range(1, len(both)) if both[k] == both[k - 1] + 1]
        rmssd = [math.sqrt(np.mean([(v[k] - v[k - 1]) ** 2 for k in follow])) if follow else 0 for v in (mine, theirs)]
        print(f"{path.stem[12:]:16} {len(x) / FS:3.0f} s, reference {len(ref):2}, found {len(b.at):2}, clean {b.share(OK):.2f} low {b.share(LOW):.2f} "
              f"gap {b.share(GAP):.2f}, interval error sd {np.std(err) if err else 0:4.1f} ms, rMSSD {rmssd[0]:.1f} / {rmssd[1]:.1f}, "
              f"valid {b.optic['valid']} %, clean without a partner {len(ok) - len(both)}")
        errors += err
        beats, clean, alone = beats + len(b.at) - 1, clean + len(ok), alone + len(ok) - len(both)
    print(f"all: {clean} clean of {beats}, interval error sd {np.std(errors):.1f} ms, median size {np.median(np.abs(errors)):.1f}, "
          f"95 % under {np.percentile(np.abs(errors), 95):.1f}; {alone} clean ones the reference does not have")
    assert np.std(errors) < 12 and abs(np.mean(errors)) < 2 and alone < 0.12 * clean


# ---- motion ----

def motion(lib: C.CDLL, mg: "np.ndarray", length: int = 2, what: "np.ndarray | None" = None) -> tuple[list[dict], list[int], list[int]]:
    """Epochs as the backend decodes them, whether each was all still, and the gate's answer after each."""
    raw = np.ascontiguousarray(np.clip(np.round(np.asarray(mg) * 8.192), -32768, 32767), "<i2")
    what = np.zeros(len(raw), "u1") if what is None else np.ascontiguousarray(what, "u1")
    out, still, gate = np.zeros((len(raw) + 1, 16), "u1"), np.zeros(len(raw) + 1, "u1"), np.zeros(len(raw) + 1, "u1")
    n = lib.run_motion(ptr(raw), ptr(what), len(raw), length, ptr(out), ptr(still), ptr(gate))
    return [_fields("MOTION", e.tobytes())["epochs"][0] for e in out[:n]], still[:n].tolist(), gate[:n].tolist()


def runs(lib: C.CDLL, mg: "np.ndarray") -> list[dict]:
    raw = np.ascontiguousarray(np.round(np.asarray(mg) * 8.192), "<i2")
    out, still, gate = np.zeros((len(raw), 16), "u1"), np.zeros(len(raw), "u1"), np.zeros(len(raw), "u1")
    n = lib.run_motion(ptr(raw), ptr(np.zeros(len(raw), "u1")), len(raw), 2, ptr(out), ptr(still), ptr(gate))
    kept, end = np.ascontiguousarray(out[:n][still[:n] == 1]), np.zeros((n + 1, 4), "u1")
    return [_fields("STILL", r.tobytes()) for r in end[:lib.run_still(ptr(kept), len(kept), ptr(end))]]


def rest(seconds: float, down: tuple = (0, 0, 1000), noise: float = 4, seed: int = 0) -> "np.ndarray":
    return np.array(down) + np.random.default_rng(seed).normal(0, noise, (int(seconds * 25), 3))


def walking(seconds: float, hz: float, swing: float = 200) -> "np.ndarray":
    t = np.arange(int(seconds * 25)) / 25
    x = rest(seconds, (-900, 200, 300), 15)
    x[:, 0] -= swing * np.sin(2 * np.pi * hz * t) + swing / 3 * np.sin(4 * np.pi * hz * t)
    x[:, 1] += swing * np.sin(np.pi * hz * t)                # the arm, at half the rate
    return x


def expected(x: "np.ndarray", blocks: int = 125) -> dict:
    """The plain fields by float, as docs/MOTION.md defines them."""
    a, step, mean = np.sqrt((x ** 2).sum(1)), abs(np.diff(x, axis=0)).sum(1), x.mean(0)
    part = x.reshape(-1, blocks, 3).mean(1)
    turn = np.degrees(np.arccos(np.clip(part @ mean / np.linalg.norm(part, axis=1) / np.linalg.norm(mean), -1, 1))).max()
    var = x.var(0)
    return {"spread": L(a.std()), "jerk": L(step.mean()), "jump": L(step.max()), "still_s": int((a.reshape(-1, 25).std(1) < 50).sum()),
            "turn": turn, "x": mean[0] / 16, "y": mean[1] / 16, "z": mean[2] / 16, "share_x": 15 * var[0] / var.sum(), "share_y": 15 * var[1] / var.sum()}


def same(e: dict, x: "np.ndarray", blocks: int = 125) -> None:
    for name, want in expected(x, blocks).items():
        near = {"turn": 1.6, "spread": 2, "jerk": 2, "jump": 2, "still_s": 1}.get(name, 1)
        assert abs(e[name] - want) <= near, (name, e[name], want)


@pytest.mark.parametrize("axis, sign", [(a, s) for a in range(3) for s in (1, -1)])
def test_still_hand_on_each_axis(lib: C.CDLL, axis: int, sign: int) -> None:
    down = [0, 0, 0]
    down[axis] = sign * 1000
    e, still, gate = motion(lib, rest(120, tuple(down)))
    assert still == [1, 1] and gate == [0, 0]
    for q in e:
        assert [q["x"], q["y"], q["z"]] == [round(v / 16 - 0.01) for v in down] or abs(np.array([q["x"], q["y"], q["z"]]) * 16 - down).max() <= 16
        assert (q["still_s"], q["turn"], q["loose"], q["regular"], q["gap"], q["rhythm"], q["missing"], q["len"]) == (60, 0, 0, 0, 0, 0, 0, 2)
        assert q["energy"] <= L(4) and q["spread"] <= L(6)


@pytest.mark.parametrize("hz", [1.4, 1.8, 2.0, 2.5])
def test_walk_counts_and_cadence(lib: C.CDLL, hz: float) -> None:
    for swing in (100, 200, 500):
        x = walking(180, hz, swing)
        e, still, _ = motion(lib, x)
        for name in ("loose", "regular"):
            assert abs(sum(q[name] for q in e) - 180 * hz) <= 6, (name, swing)
        for i, q in enumerate(e):
            assert abs(q["gap"] / 8 - 25 / hz) < 0.3 and q["rhythm"] >= 12 and q["still_s"] == 0
            same(q, x[i * 1500:(i + 1) * 1500])
        assert still == [0, 0, 0]


def test_epoch_lengths_and_ends(lib: C.CDLL) -> None:
    x = np.r_[walking(300, 1.8), rest(300)]
    total = []
    for length, seconds in enumerate((10, 30, 60, 300)):
        e, *_ = motion(lib, x, length)
        assert len(e) == 600 // seconds and all(q["len"] == length for q in e)
        total.append(sum(q["loose"] for q in e))
        for i, q in enumerate(e):
            if seconds < 300 and i * seconds != 300:         # that one begins with the step from the walk to rest
                same(q, x[i * seconds * 25:(i + 1) * seconds * 25])
    assert max(total[:3]) - min(total[:3]) <= 1              # the end of an epoch costs no steps
    assert e[0]["loose"] == 255 and e[1]["still_s"] == 255        # one byte is too small for 300 s: ALGO.md


def test_slow_turn_is_seen_and_not_called_still(lib: C.CDLL) -> None:
    a = np.radians(np.linspace(0, 90, 1500))
    x = 1000 * np.c_[np.sin(a), 0 * a, np.cos(a)] + rest(60, (0, 0, 0))
    e, still, _ = motion(lib, x)
    assert e[0]["still_s"] == 60 and abs(e[0]["turn"] - 41) <= 2 and still == [0] and e[0]["loose"] == 0
    back = np.r_[rest(20), rest(40, (0, 0, -1000))]          # over in one move
    assert motion(lib, back, 2)[0][0]["turn"] >= 85


def test_typing_is_no_walk(lib: C.CDLL) -> None:
    rng = np.random.default_rng(5)
    x = rest(300, (100, -200, 950), 10)
    for at in rng.integers(0, len(x) - 3, 900):              # three strokes a second, at any moment
        x[at:at + 2] += rng.normal(0, 60, 3)
    e, still, gate = motion(lib, x)
    assert sum(q["regular"] for q in e) <= 6 and all(q["still_s"] >= 21 and q["rhythm"] <= 4 for q in e) and not any(gate)
    tremor = rest(60) + 40 * np.sin(2 * np.pi * 9 * np.arange(1500) / 25)[:, None]
    q = motion(lib, tremor)[0][0]
    assert q["loose"] == 0 and q["count"] > L(60 * 25) and q["energy"] < L(6)      # the fast band has it, the slow one does not


def test_lost_and_idle_samples(lib: C.CDLL) -> None:
    x, what = walking(60, 1.8), np.zeros(1500, "u1")
    what[500:875] = LOST
    q = motion(lib, x, 2, what)[0][0]
    assert q["missing"] == 4 and abs(q["gap"] / 8 - 25 / 1.8) < 0.5 and abs(q["jerk"] - expected(x)["jerk"]) <= 2
    e, still, _ = motion(lib, x, 2, np.full(1500, LOST, "u1"))
    assert e[0]["missing"] == 15 and e[0]["spread"] == 0 and still == [0]
    # 20 s idle, 25 s of walking, 15 s idle: as if the FIFO had run all the time
    full = np.r_[rest(20, noise=0), walking(25, 1.8), rest(15, noise=0)]
    short = np.r_[full[:20], full[500:1125], full[1125:1140]]
    e, still, _ = motion(lib, short, 2, np.r_[np.full(20, IDLE), np.zeros(625), np.full(15, IDLE)])
    want = motion(lib, full)[0][0]
    assert still == [0] and e[0]["still_s"] == want["still_s"] == 35 and e[0]["missing"] == 0
    assert all(abs(e[0][k] - want[k]) <= 1 for k in ("x", "y", "z", "spread", "jerk", "turn", "loose", "regular", "energy", "share_x", "share_y"))
    e, still, _ = motion(lib, rest(60, noise=0)[:60], 2, np.full(60, IDLE, "u1"))
    assert still == [1] and e[0]["still_s"] == 60 and e[0]["jump"] == 0


def test_still_runs(lib: C.CDLL) -> None:
    x = np.r_[rest(300), rest(60, (0, 90, 1000)), rest(120, (1000, 0, 0))]        # the last is another posture
    r = runs(lib, x)
    assert [q["units"] for q in r] == [10, 2, 4] and abs(r[0]["z"] - 62) <= 1 and abs(r[2]["x"] - 62) <= 1


def test_any_motion_is_survived(lib: C.CDLL) -> None:
    rng = np.random.default_rng(4)
    for length in range(4):
        motion(lib, rng.choice([-4000, 4000], (7500, 3)), length)
        motion(lib, 4000 * np.sign(np.sin(np.arange(7500) * 2 * np.pi * 1.5 / 25))[:, None] * np.ones(3), length)
        motion(lib, np.where(np.arange(7500)[:, None] // 9 % 2, 4000, 0) * np.ones(3), length)


def test_gate(lib: C.CDLL) -> None:
    calm, busy, walk = rest(60), np.r_[rest(30), rest(30, noise=150)], walking(60, 1.8, 400)
    gate = lambda *parts: motion(lib, np.concatenate(parts))[2]
    g = gate(*[calm] * 12, busy, *[calm] * 14)
    assert [i for i, f in enumerate(g) if f & REST] == list(range(17, 27))       # 17 still minutes of the last 20
    assert [i for i, f in enumerate(g) if f & CHECK_WORN] == [9, 23]             # after each 10 without any movement
    g = gate(*[calm] * 20, *[busy] * 4, calm, *[busy] * 5, *[calm] * 3)
    assert g[19] & REST and g[28] & REST and not g[29] & REST and not any(f & REST for f in g[29:])     # four busy minutes do not end it, five do
    g = gate(*[calm] * 20, walk, *[calm] * 3)
    assert g[19] & REST and not g[20] & REST                                     # a walk ends it at once
    g = gate(*[walk] * 3, calm, *[walk] * 3, *[calm] * 7)
    assert [bool(f & ACTIVE) for f in g] == [False] * 4 + [True] * 7 + [False] * 3    # 4 of 5 in, 5 of 6 out
    x = np.concatenate([calm] * 20 + [walk] * 5)
    for length in (0, 1):                                    # the same minute answers from shorter epochs
        part = motion(lib, x, length)[2]
        n = 60 // (10, 30)[length]
        assert [f & (REST | ACTIVE) for f in part[n - 1::n]] == [f & (REST | ACTIVE) for f in gate(x)]


def load_motion(path: Path) -> "np.ndarray":
    rows = path.read_text().splitlines()[2:]
    return np.array([[float(v) for v in r.split(",")[2:5]] for r in rows]).reshape(-1, 3)


# rough true steps of the walks: docs/newfw/NF4-data-protocol.md 2.4
TRUE_STEPS = {"walk-20261113-1412": 63, "walk-20261115-1113": 316, "walk-20261116-1034": 558}


def test_recorded_motion(lib: C.CDLL) -> None:
    """RY02 recordings, 8 mg steps. Plain fields against floats, steps against the label and the rough counts, cadence against an
    autocorrelation of |a|."""
    files = {f.stem[13:]: x for f in recordings("motion") if len(x := load_motion(f)) >= 900}
    if not files:
        pytest.skip("no motion recordings in recordings/")
    print()
    off_lag, rhythmic = [], 0
    for name, x in files.items():
        ten, _, _ = motion(lib, x, 0)
        minutes, _, gate = motion(lib, x, 2)
        loose, regular, long = sum(q["loose"] for q in ten), sum(q["regular"] for q in ten), len(x) / 1506
        true = TRUE_STEPS.get(name)
        print(f"{name:20} {long:4.1f} min: loose {loose:4}, regular {regular:3}" + (f", true about {true}: {100 * loose / true - 100:+.0f} %" if true else "")
              + f"; rest {sum(f & REST for f in gate)}, active {sum(bool(f & ACTIVE) for f in gate)} of {len(gate)} min")
        for i, q in enumerate(minutes):
            y = x[i * 1500:(i + 1) * 1500]
            same(q, y)
            a = np.sqrt((y ** 2).sum(1))
            a -= a.mean()
            r = np.array([(a[:-k] * a[k:]).sum() for k in range(7, 38)]) / (a * a).sum()
            peaks = [k for k in range(1, 30) if r[k - 1] <= r[k] >= r[k + 1]]
            if name.startswith("walk") and peaks and (top := max(r[k] for k in peaks)) >= 0.4:
                rhythmic += 1
                off_lag.append(q["gap"] / 8 - 7 - next(k for k in peaks if r[k] >= 0.8 * top))
        if name.startswith("walk"):
            assert true is None or 0.65 * true < loose < 1.15 * true
        if name.startswith(("desk", "ride")):
            assert regular < 3 * long and not any(f & REST for f in gate)
        if name.startswith("desk"):
            assert loose < 10 * long + 10 and not any(f & ACTIVE for f in gate)
        if name.startswith("ride") and len(gate) > 10:
            assert sum(bool(f & ACTIVE) for f in gate) > 0.6 * len(gate)
    if rhythmic:
        print(f"cadence in {rhythmic} rhythmic walking minutes: off by {', '.join(f'{v:+.1f}' for v in off_lag)} samples")
        assert max(map(abs, off_lag)) < 1
