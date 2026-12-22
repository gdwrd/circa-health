"""Builds fw/build/hello.bin (the update file) and hello.map: python fw/build.py.  Needs fw/sdk (get_sdk.py) and a GCC.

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
    run("-E", "-P", "-x", "c", *INC, HERE / "app.ld.in", "-o", OUT / "app.ld")
    run(*C, *INC, "-Wall", "-Werror", "-c", HERE / "main.c", "-o", OUT / "main.o")
    run(*C, *INC, "-w", "-fpermissive", "-c", SDK / get_sdk.SYSTEM_C, "-o", OUT / "system.o")       # GCC 14 refuses one line of it otherwise
    run("-c", HERE / "startup.s", "-o", OUT / "startup.o")
    run("-specs=nano.specs", "-nostartfiles", f"-T{OUT / 'app.ld'}", f"-Wl,--gc-sections,--orphan-handling=error,--fatal-warnings,--no-warn-rwx-segments,-Map={OUT / 'hello.map'}",
        *(OUT / o for o in ("startup.o", "system.o", "main.o")), *(SDK / l for l in get_sdk.LIBS), "-lc", "-lnosys", "-o", OUT / "hello.elf")
    tool = lambda name, *a: subprocess.run([Path(gcc).with_name(Path(gcc).name.replace("gcc", name)), *map(str, a)], check=True, capture_output=True, text=True).stdout
    tool("objcopy", "-O", "binary", "-S", "--remove-section=App.trace", OUT / "hello.elf", OUT / "hello.raw")
    image = mkimg.make((OUT / "hello.raw").read_bytes(), VERSION)
    (OUT / "hello.bin").write_bytes(image)
    size = {f[0]: int(f[1]) for f in map(str.split, tool("size", "-A", OUT / "hello.elf").splitlines()) if len(f) == 3 and f[1].isdigit()}
    print(f"hello.bin: {len(image)} bytes; flash {size['.header'] + size['.text'] + size['.data']} (header {size['.header']}, code {size['.text']}, "
          f"data {size['.data']}), RAM {size['.data'] + size['.bss']}")
    return OUT / "hello.bin"


if __name__ == "__main__": build()
