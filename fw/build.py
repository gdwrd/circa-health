"""Builds the update files in fw/build: python fw/build.py.  main.bin (the firmware), rescue.bin (selector and rescue), first.bin (both, to
install over stock); for the tests main_stub.bin (a small main), first_stub.bin and hello.bin; a .map each.  Needs fw/sdk (get_sdk.py) and a GCC.

Pinned compiler: Arm GNU Toolchain 14.2.Rel1, used when arm-none-eabi-gcc is on the PATH; else the GCC of Flipper's ufbt.
"""
import shutil, subprocess, sys
from pathlib import Path

import get_sdk, mkimg
from get_sdk import SDK

HERE = Path(__file__).resolve().parent
OUT = HERE / "build"
PIN = "14.2.1"
VERSION = b"HELLO_0.01"         # text in the update file's wrapper; nothing on the ring checks it
CPU = ["-mcpu=cortex-m0plus", "-mthumb", "-mfloat-abi=soft"]
INC = [f"-I{HERE / 'cfg'}", f"-I{(SDK / get_sdk.UPPER).parent}"] + [f"-I{SDK / 'inc' / d}" for d in (
    "app", "bluetooth/gap", "bluetooth/gap/gap_lib", "bluetooth/profile", "bluetooth/profile/server", "os", "peripheral", "platform")]
C = ["-Os", "-std=gnu99", "-ffunction-sections", "-fdata-sections", "-specs=nano.specs", "-DSUPPORT_ALONE_UPPERSTACK_IMG"]


def compiler():
    """Path of arm-none-eabi-gcc, or None."""
    return shutil.which("arm-none-eabi-gcc") or shutil.which("arm-none-eabi-gcc", path=str(Path.home() / ".ufbt/toolchain/x86_64-windows/bin"))


def build():
    get_sdk.check()
    gcc = compiler() or sys.exit("no arm-none-eabi-gcc on the PATH or in ~/.ufbt: install Arm GNU Toolchain 14.2.Rel1 (docs/newfw/NF1-toolchain.md section 5)")
    version = subprocess.run([gcc, "-dumpfullversion"], check=True, capture_output=True, text=True).stdout.strip()
    print(f"compiler: GCC {version}, {gcc}" + ("" if version == PIN else f" (not the pinned {PIN})"))
    OUT.mkdir(exist_ok=True)
    run = lambda *a: subprocess.run([gcc, *CPU, *map(str, a)], check=True)
    tool = lambda name, *a: subprocess.run([Path(gcc).with_name(Path(gcc).name.replace("gcc", name)), *map(str, a)], check=True, capture_output=True, text=True).stdout

    def link(name, define, *sources):
        """fw/build/<name>.elf, .map and .raw; returns the raw image."""
        c, at = [*C, *define, *INC], lambda f: OUT / f"{name}{f}"
        run("-E", "-P", "-x", "c", *define, *INC, HERE / "app.ld.in", "-o", at(".ld"))
        for s in sources: run(*c, "-Wall", "-Werror", "-c", HERE / f"{s}.c", "-o", at(f"_{s}.o"))
        run(*c, "-w", "-fpermissive", "-c", SDK / get_sdk.SYSTEM_C, "-o", at("_system.o"))       # GCC 14 refuses one line of it otherwise
        run("-c", HERE / "startup.s", "-o", at("_startup.o"))
        run("-specs=nano.specs", "-nostartfiles", f"-T{at('.ld')}", f"-Wl,--gc-sections,--orphan-handling=error,--fatal-warnings,--no-warn-rwx-segments,-Map={at('.map')}",
            *(at(f"_{s}.o") for s in ("startup", "system", *sources)), *(SDK / l for l in get_sdk.LIBS), "-lc", "-lnosys", "-o", at(".elf"))
        tool("objcopy", "-O", "binary", "-S", "--remove-section=App.trace", at(".elf"), at(".raw"))
        size = {f[0]: int(f[1]) for f in map(str.split, tool("size", "-A", at(".elf")).splitlines()) if len(f) == 3 and f[1].isdigit()}
        print(f"{name}: flash {size['.header'] + size['.text'] + size['.data']} (header {size['.header']}, code {size['.text']}, "
              f"data {size['.data']}), RAM {size['.data'] + size['.bss']}")
        return at(".raw").read_bytes()

    def write(name, image):
        (OUT / name).write_bytes(image)
        print(f"{name}: {len(image)} bytes")
        return image

    write("hello.bin", mkimg.make(link("hello", [], "main"), VERSION))
    rescue = link("rescue", ["-DRESCUE"], "selector", "rescue", "update", "charger")
    stub = write("main_stub.bin", mkimg.make_main(link("main_stub", ["-DMAIN"], "main", "startlog"), b"RT09_NF_stub_1"))
    main = write("main.bin", mkimg.make_main(link("main", ["-DMAIN"], "ring", "link", "sensors", "sleep", "tape", "beats", "motion", "startlog"), b"RT09_NF_main_1"))
    entry = mkimg.BASE + mkimg.HDR
    rescue = rescue.ljust(mkimg.RESCUE, b"\xff")
    write("rescue.bin", mkimg.make(rescue, b"RT09_NF_rescue_1", entry))
    write("first.bin", mkimg.make(rescue + main[mkimg.WRAP:], b"RT09_NF_first_1", entry))    # both, for a ring that still has stock
    write("first_stub.bin", mkimg.make(rescue + stub[mkimg.WRAP:], b"RT09_NF_first_1", entry))   # the same with the stub: for emu/test_rescue.py only
    return OUT / "hello.bin"


if __name__ == "__main__": build()
