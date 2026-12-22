# Our own firmware for the R09

Plan: `docs/PLAN17.md`; how the build and the image format were found: `docs/newfw/NF1-toolchain.md`.

So far one image, *hello*: it boots, feeds the watchdog, advertises as `fw-demo` and answers two commands (top of `main.c`).
It is a test vehicle for the emulator.

**Hello must never be installed on a ring: it has no updater and there is no way back.**

```
python fw/get_sdk.py                                          # once; needs git
python fw/build.py                                            # fw/build/hello.bin and hello.map
python -m pytest -q -p no:faulthandler emu/test_fw.py         # runs it in the emulator; needs the ROM and ring dumps
```

- `get_sdk.py` fetches Realtek's RTL8762E SDK 1.4.1 (headers, ROM symbols, two libraries, `system_rtl876x.c`, about 10 MB) at a
  pinned commit of a public mirror into `fw/sdk/` and checks its hash. It is not in git because it has no licence that lets us
  pass it on; `fw/sdk/` and `fw/build/` are gitignored and must stay so.
- Compiler: Arm GNU Toolchain 14.2.Rel1 is the pin (link and hash in NF1 section 5), used when `arm-none-eabi-gcc` is on the
  PATH; otherwise the GCC that Flipper's `ufbt` installs. The build prints which one it used. The same compiler gives the same bytes.
- `mkimg.py` makes the update file; run by itself it checks that it can rebuild Colmi's own file byte for byte.
