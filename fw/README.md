# Our own firmware for the R09

Plan: `docs/PLAN17.md`; how the build and the image format were found: `docs/newfw/NF1-toolchain.md`.

| File in `fw/build` | What |
|---|---|
| `main.bin` | the firmware itself: `docs/newfw/MAIN.md` |
| `rescue.bin` | selector and rescue: the updater, `docs/newfw/RESCUE.md` |
| `main_stub.bin` | a main that only answers and misbehaves on demand, to test the rescue with |
| `first.bin` | rescue and main in one file, for a ring that has stock |
| `first_stub.bin` | rescue and the stub, for `emu/test_rescue.py` |
| `hello.bin` | boots, advertises as `fw-demo`, answers two commands (top of `main.c`); for the emulator |

**Hello must never be installed on a ring: it has no updater and there is no way back.** The rescue and main have only run in the emulator.

```
python fw/get_sdk.py                                                       # once; needs git
python fw/build.py                                                         # the files above, and a .map each
python -m pytest -q -p no:faulthandler emu/test_fw.py emu/test_rescue.py   # in the emulator; needs the ROM and ring dumps; 7 minutes
python -m pytest -q -p no:faulthandler emu/test_main.py                    # the same for main; half an hour, 15 minutes without the day: -k "not a_day"
```

- `get_sdk.py` fetches Realtek's RTL8762E SDK 1.4.1 (headers, ROM symbols, two libraries, `system_rtl876x.c`, about 10 MB) at a
  pinned commit of a public mirror into `fw/sdk/` and checks its hash. It is not in git because it has no licence that lets us
  pass it on; `fw/sdk/` and `fw/build/` are gitignored and must stay so.
- Compiler: Arm GNU Toolchain 14.2.Rel1 is the pin (link and hash in NF1 section 5), used when `arm-none-eabi-gcc` is on the
  PATH; otherwise the GCC that Flipper's `ufbt` installs. The build prints which one it used. The same compiler gives the same bytes.
- `mkimg.py` makes the update files; run by itself it checks that it can rebuild Colmi's own file byte for byte.
