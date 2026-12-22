"""Fetches Realtek's RTL8762E SDK 1.4.1 (the parts the build uses, about 7 MB) into fw/sdk/ and checks it.

fw/sdk/ is gitignored and must stay out of git: the SDK has no licence that allows passing it on.  Run: python fw/get_sdk.py
"""
import hashlib, subprocess, sys
from pathlib import Path

URL = "https://github.com/shan-hongzhi/MIOT-RTL8762E-B12G"
COMMIT = "2a0d1bd07f2e660cc3b46e572913e7f43e88de43"
CLONE = Path(__file__).resolve().parent / "sdk"
SDK = CLONE / "vendor/realtek/BEE3_SDK_V1.4.1/sdk"
SYSTEM_C, UPPER = "src/mcu/rtl876x/system_rtl876x.c", "bin/upperstack_img/upperstack_a_0/upperstack_config.h"
LIBS = ("bin/gcc/rom_symbol_gcc.axf", "bin/gcc/gap_utils.a", "bin/gcc/bee3_sdk.a")
SHA256 = "1fff7f8228d7730b04eca80a336e8815549d0aab56fbf5b27b16f117ef7bb7c7"      # of the listing "<path> <sha256>\n" of every file below, sorted


def digest():
    files = [SYSTEM_C, UPPER, *LIBS, *(p.relative_to(SDK).as_posix() for p in (SDK / "inc").rglob("*") if p.is_file())]
    return hashlib.sha256("".join(f"{f} {hashlib.sha256((SDK / f).read_bytes()).hexdigest()}\n" for f in sorted(files)).encode()).hexdigest()


def check():
    if not all((SDK / f).exists() for f in (SYSTEM_C, UPPER, *LIBS)): sys.exit("fw/sdk is missing or incomplete: run python fw/get_sdk.py")
    if digest() != SHA256: sys.exit("fw/sdk is not the pinned SDK (a file was changed): delete it and run python fw/get_sdk.py")


def main():
    if not (CLONE / ".git").exists():
        subprocess.run(["git", "clone", "-q", "--no-checkout", "--depth", "1", "--filter=blob:none", "-c", "core.autocrlf=false", URL, str(CLONE)], check=True)
    # both paths named: without them git would fall back to the repo around fw/sdk
    git = lambda *a: subprocess.run(["git", f"--git-dir={CLONE / '.git'}", f"--work-tree={CLONE}", *a], check=True, cwd=CLONE)
    git("fetch", "-q", "--depth", "1", "origin", COMMIT)
    root = "/" + SDK.relative_to(CLONE).as_posix() + "/"
    (CLONE / ".git/info").mkdir(exist_ok=True)
    (CLONE / ".git/info/sparse-checkout").write_text("".join(root + p + "\n" for p in ("inc/", SYSTEM_C, UPPER, *LIBS)), newline="\n")
    git("config", "core.sparseCheckout", "true")
    git("checkout", "-q", COMMIT)
    check()
    print(f"SDK 1.4.1 at {SDK}, commit {COMMIT[:8]}, hashes match")


if __name__ == "__main__": main()
