# NF1: toolchain, SDK and image format

Marks: **[V]** verified here (how is stated), **[S]** from a named source, **[G]** guess. Date 2026-12-22. Nothing touched a ring.

## 1. Answer

**It works, in the emulator.** A 10,240-byte update file, written in C and built with a free GCC against Realtek's own
SDK, was run two ways:

| Run | Result |
|---|---|
| `--image` style boot, real ROM kernel, the **R09's own upper stack** (from `flash_r09.bin`) | **[V]** boots; at 15 ms the stack sends LE Set Advertising Parameters / Data / Enable; the phone connects; writes `f0` and `03` are each answered with 16 bytes; no reset, no fault in 7 s |
| Stock 3.10.22 running, phone installs the file over the emulated Colmi update (model kernel) | **[V]** every packet accepted, ROM integrity check passes, installed, new firmware answers `f0`. The same file with one flipped byte: not installed, stock stays |

Not shown by this: anything below `hci_if` (radio, ROM lower stack), the ROM patch, sleep (DLPS), the real boot code, a real ring.

Three facts make it simple:

1. **The stock R09 app was itself built with a public SDK.** Its header says SDK `1.4.1`, commit `1201a39e`; the
   `version.h` of the mirrored BEE3 SDK V1.4.1 says the same. **[V: header word at `0x60`/`0x64` of the stock image]**
2. **No Bluetooth host code to link.** `gap_utils.a` is a set of small wrappers that call ROM `SystemCall_Stack` with a
   number. The stack stays in flash as its own image.
3. **A GCC is already on this machine** (section 5). Nothing needs to be installed.

## 2. SDKs

| Source | What | Use |
|---|---|---|
| [shan-hongzhi/MIOT-RTL8762E-B12G](https://github.com/shan-hongzhi/MIOT-RTL8762E-B12G), `vendor/realtek/BEE3_SDK_V1.4.1/sdk`, commit `2a0d1bd07f2e660cc3b46e572913e7f43e88de43` | **Complete RTL8762E SDK 1.4.1**, 148 MB: headers, GCC libs (`bin/gcc`), Keil libs, GCC makefiles and `app.ld` for the BLE samples, `silent_ota` and many I/O samples, all peripheral driver sources, DLPS samples (ADC, LPC, QDEC), three upper stack images, 17 English manuals (OTA, Deep Low Power State, Memory, Flash, Bluetooth stack), `prepend_header`, a Keil flash algorithm `Bee3_SPI_FLASH.FLM` **[V: cloned, listed]** | **Build against this one** |
| [atc1441/ATC_RTL_BLE_OEPL](https://github.com/atc1441/ATC_RTL_BLE_OEPL), `ATC_RTL_BLE_OEPL_8762ESL`, commit `6b3b782c` | A working GCC firmware for this chip family plus a cut-down SDK. Newer files than 1.4.1 (`gap_utils.a` 70,170 B, 427 ROM symbols against 339). CI builds with GCC 10.3-2021.10 **[V: read]**. Origin of our `emu/sdk-ref/8762e` | Example code: battery, own OTA (`src/ota.c`), DLPS callbacks; its `app.ld` |
| [rtkconnectivity/rtl8752h_sdk](https://github.com/rtkconnectivity/rtl8752h_sdk) v1.3.0 | Realtek's **official** public SDK for the sibling chip, GCC supported **[V: tree]** | Reference. Its ROM symbols are another chip's: do not link `libROM.a` |
| [Sour-Cucumber/RTL8762-Mesh_Transparent](https://github.com/Sour-Cucumber/RTL8762-Mesh_Transparent) `flash/` | Bee3 system images | **[V: byte compare]** its ROM patch `1.0.191.27_2423699` equals the R09's, header and payload. Its RAM part is encrypted too |
| [once-human/bsw051-open-firmware](https://github.com/once-human/bsw051-open-firmware), [fob-os](https://github.com/once-human/fob-os) | From-scratch GCC firmware on RTL8762D, installed over BLE **[S]** | Nearest precedent; other ROM |
| [wuwbobo2021/rtl8762c-sdk-gcc](https://github.com/wuwbobo2021/rtl8762c-sdk-gcc) | RTL8762C (Bee2) SDK **[S]** | Not needed |
| realmcu.com | Current SDK behind a registration **[S: search results]** | Not needed |

`atc1441/ATC_RF03_Ring` is the BlueX R02 ring: no Realtek SDK. **[V: listed]**

**Licence.** The 8762E SDK files say "All rights reserved"; the mirror has no licence for them. The official 8752H SDK
allows redistribution on Realtek chips but forbids reverse engineering of its binaries. Our repo is public: keep the SDK
out of it, fetch it by script at a pinned commit with checksums. (`emu/sdk-ref/8762e/`, already tracked, holds SDK files
including `gap_utils.a` and `system_rtl876x.c`; a decision for the user, not changed here.)

SHA-256 of the files the build links or compiles:

| File under `sdk/` | SHA-256 |
|---|---|
| `bin/gcc/gap_utils.a` | `754452cea0151eabe29f3975cc308b9cd2e403537e3270b82d0e73316bb8fe4b` |
| `bin/gcc/bee3_sdk.a` | `768ed4bf5b0b2edcd380290da80f0a14edfe60cee16457eb3f12906b78143b0f` |
| `bin/gcc/rom_symbol_gcc.axf` | `c258d144f4f24c09f96d46663733ac5c8c42f9379e87e8c3f1440b903d63b15b` |
| `src/mcu/rtl876x/system_rtl876x.c` | `5a441c5f634117535029e2421e3e7299488ee52c22b4a7d7514e8252c74bf058` |

## 3. Image format

Wrapper (0x50) + Realtek header (0x400) + payload. All fields little-endian. The update steps and what checks what are
in `emu/README.md`, "What an update has to pass"; only additions here.

| Offset | Field | Value for the R09 |
|---|---|---|
| wrapper `0x00` | magic | `e5 c3 bd 81` |
| `0x04`, `0x08` | image length, twice | file size - `0x50` |
| `0x0C` | byte sum of everything after the wrapper | |
| `0x10` / `0x30` | version text / hardware string | hardware must be `RT09_V3.1` |
| header `0x00` | `ic_type`, `secure_version` | `0x0C`, 0 |
| `0x02` | `ctrl_flag` | `0x0981`: xip, `not_ready`, `not_obsolete`, bit 11 |
| `0x04` | `image_id` | `0x2793` (AppPatch) |
| `0x06` | `crc16` | 0, so SHA-256 is used |
| `0x08` | `payload_len` | file size - `0x450` |
| `0x0C` | ROM UUID, 16 bytes | `f94c6b7e…ef5b` |
| `0x1C` | `exe_base` | **the entry point** (see below) |
| `0x20`, `0x24` | `load_base`, `load_len` | unused for an in-place image; GCC build: 0, 0 |
| `0x28` | `image_base` | `0x826000` |
| `0x60` | version, commit, 8-byte name | free text; not checked |
| `0x70` | RSA key (260 bytes) | zero; not signed |
| `0x174` | SHA-256 of `0xC..0x174`, `0x194..0x2F0`, `0x3F0..end` | |
| `0x1D8`, `0x1DC` | `0x0E85D101`, address of the app callback table | filled by `system_rtl876x.c` |

- **[V: ROM `0x4BCA..0x4BD0`]** The ROM checks the header, then does `blx (exe_base | 1)`. The entry does not have to be at offset `0x400`.
- **[V: ran it]** `mkimg.py` (appendix, about 20 lines) rebuilds the stock file **byte for byte**. It replaces `prepend_header.exe` fully.
- **[S: `emu/README.md`]** The stock updater refuses a file under `0x2800` bytes. A minimal image is smaller (8,408 B
  here), so it **must be padded**. `mkimg.py` does it.
- Upper limits: app slot `0x24000` (147,456 B), stock updater file `0x24050`.
- **[V: read, ROM `0x4C2C`]** The boot step walks the temp area as a chain of up to 10 images (each `payload_len + 0x400`
  after the last). So one update could carry app + upper stack. Realtek's name for it: `SUPPORT_TEMP_COMBINED_OTA`
  (OTA User Guide). Not run.

## 4. Linking

### ROM
`rom_symbol_gcc.axf` is a text file, a linker script of `name = address;` lines, not an ELF. Give it to `ld` as an input
file. It covers FreeRTOS (`os_*`), flash, FTL, `memcpy`, watchdog, and the power manager (`platform_pm_*`). **[V: built]**

### Upper stack
Example, `server_send_data` in `gap_utils.a`: put the arguments on the stack, `r0 = 0x3108`, `bl SystemCall_Stack`; the
result comes back through a pointer. **[V: disassembled]** The ROM jumps to the dispatcher the stack image installed at `0x2016AC`.

- **[V: compared]** The 182 wrappers of 1.4.1, also present in the ATC copy and the official 8752H v1.3.0, use the same
  numbers there, where the number could be read (174 of 182 in 1.4.1; the other 8 were not parsed, `le_adv_set_param` among them,
  and that one works in the run).
- The R09's stack is a **custom build**: `1.0.68.0`, commit `185c70a2`, name `ring`. No public copy found. The RY02's is
  `1.0.67.0`, `a00`.
- **[V: every parsed number sent to the dispatcher `0x81B8A8` in unicorn]** 131 functions reach a handler: GAP,
  peripheral advertising, GATT server, GATT client, bonding, connection parameters, data length. **Not in this stack**
  (default path): extended advertising and scanning, `le_connect` (central role), `le_set_phy`.
  Reaching a handler is not proof that the feature works. Compile with `bin/upperstack_img/upperstack_a_0/upperstack_config.h`,
  the nearest feature set, and do not expect calls outside the 131 to work.

### ROM patch
Nothing to link. The ROM starts it before the app and it hooks ROM functions through RAM pointers. Leave the image in place.

### ABI
**[V: `readelf -A`]** The libraries are ARMv6S-M with **short enums**. GCC for `arm-none-eabi` uses those by default;
clang does not (it needs `-fshort-enums`). Prefer GCC.

### Mandatory startup
All in the SDK's `system_rtl876x.c`, used **unmodified**:

| Step | Who calls | What it must do |
|---|---|---|
| `SystemInit` | ROM, through `exe_base` | set the ROM pointers `app_pre_main`, `upperstack_entry` (looked up by id `0x279A` in the image table), `app_main`, `app_cb_wdg_reset`; `update_ram_layout(app, heap, cache)`; config bits (watchdog, asserts, log); copy `.data`, clear `.bss` |
| `pre_main` | ROM | print the reset reason, copy our vectors into the RAM table at `0x200000` (only non-default ones) |
| upper stack entry | ROM | |
| `common_main` | ROM | `ftl_init`, then our `main()`, then `os_sched_start()` |

`main()` then: `le_gap_init`, `gap_lib_init`, advertising parameters, `server_init` + services, create the app task. The
task creates two queues and calls `gap_start_bt_stack`; it starts advertising on "stack ready".

- **Vector table.** It is not at a fixed image offset; it is a constant in flash, copied to RAM. The offset-`0x400` word is code.
- **Config block `0x801400`.** Read by the ROM (address, flash layout). An app needs to do nothing with it. The hello
  image neither reads nor writes it. Stock's rewrite-and-reset behaviour is Colmi code, gone with it.
- **GCC trap.** `startup_rtl876x_gcc.s` declares `.section RESET` without flags, so GNU `as` leaves it out of the image.
  On the chip that is harmless (the entry is `SystemInit`). In `ringemu.py` it is fatal: it always enters at base + `0x400`.
  Fix: `.section RESET,"ax",%progbits`. **[V: failed without, boots with]**
- GCC 14 also rejects one line in `system_rtl876x.c` (`NULL` for a bit field): compile that file with `-fpermissive`.

### RAM

| Range | Use |
|---|---|
| `0x200000..0x207400` | ROM data, main stack, ROM patch: fixed |
| `0x207400..0x207C00` | upper stack globals |
| `0x207C00..0x216000` | ours: app globals + heap = 57 KB together, split by `APP_GLOBAL_SIZE` in `mem_config.h` |
| `0x216000..0x218000` | 8 KB flash cache, can become RAM **[S: Memory User Guide]** |

The hello app uses 444 bytes of globals. Heap in use with the real upper stack, app task (2 KB stack) and queues: 15,040 B
data and 4,104 B buffer. **[V]** The ring's ROM lower stack takes about 8.2 KB + 6.7 KB more that the emulator does not
model (`docs/FIRMWARE.md`, "The missing 8 KB"). Stock leaves 528 bytes of data heap free with its 28 KB of globals; cutting
globals to 8 KB would give about 20 KB back. **[G until read on a ring]**

## 5. Toolchain

| Item | State |
|---|---|
| `arm-none-eabi-gcc` on PATH, `C:\Program Files*`, Keil | absent **[V]** |
| **`%USERPROFILE%\.ufbt\toolchain\x86_64-windows\bin`** | **GCC 12.3.1 present** (Flipper `ufbt`), with newlib-nano for v6-m. Builds the hello image; it boots and answers **[V]** |
| Arm GNU Toolchain **14.2.Rel1**, `arm-gnu-toolchain-14.2.rel1-mingw-w64-x86_64-arm-none-eabi.zip` ([direct link](https://developer.arm.com/-/media/Files/downloads/gnu/14.2.rel1/binrel/arm-gnu-toolchain-14.2.rel1-mingw-w64-x86_64-arm-none-eabi.zip), 298 MB, SHA-256 `f074615953f76036e9a51b87f6577fdb4ed8e77d3322a6f68214e92e7859888f`) | tested from a temp folder, no installer; same result **[V]** |
| `make` | absent; not needed (four compiler calls). `cmake` and `ninja` are there |
| LLVM 15 (`clang`, `ld.lld`) | present; not tried: no newlib, enum trap |

Pin 14.2.Rel1 for the project: `ufbt` can replace its own toolchain at any update.

| Realtek tool | Replacement |
|---|---|
| `prepend_header.exe` | `mkimg.py` |
| `Hex2Bin.exe` / `fromelf` | `arm-none-eabi-objcopy -O binary --remove-section=App.trace` |
| `md5.exe` | not needed: it adds an MD5 to the file name for MPTool |
| MP header (`mp.ini`, 512 bytes) | not needed: only MPTool reads it; must **not** be in an over-the-air file |
| MPTool, FlashMapGenerateTool | not needed while the ring's flash layout stays |
| `MemDefine` | not needed: `app.ld` through `gcc -E` with `mem_config.h` + `flash_map.h` |

The build is reproducible: two builds gave identical files. **[V]**

## 6. Proof path: files to create

The code exists and ran; it is in the appendix. Suggested place `fw/`:

| File | Content |
|---|---|
| `fw/get_sdk.py` | sparse checkout of the pinned SDK commit into a gitignored folder, check the hashes |
| `fw/build.py` | the compiler calls of `build.sh` below, then `mkimg` |
| `fw/mkimg.py` | wrapper, padding, digest |
| `fw/app.ld.in` | ATC's `gcc/app.ld` with two lines changed: `*(RESET)`, include paths |
| `fw/startup.s` | the SDK's, with the `RESET` flags fixed (or a 3-line own file) |
| `fw/cfg/` | SDK sample's `mem_config.h`, `flash_map.h`, `otp_config.h`, `board.h`; changed: `BANK0_APP_ADDR 0x826000`, size `0x24000`, `APP_GLOBAL_SIZE` |
| `fw/main.c` | hello |
| `emu/test_fw.py` | boots it (real kernel, real stack), asserts HCI `0x200A 01` and the answer; installs it through the stock updater; one-byte-off file is dropped; `mkimg` rebuilds stock |

**Emulator changes needed first** (all in `emu/ringemu.py`):

1. Line 1060: the watchdog deadline is in the next-event list even when the firmware has the watchdog off. From 4.0 s on
   idle time is no longer skipped and the run crawls (0.04 s became 50 s per 250 ms). **[V: gone when the deadline is moved away]**
   Add it only when `0x20037A` bit 4 is set.
2. Lines 458, 466: enter at the header's `exe_base`, as the ROM does, not at base + `0x400`.
3. Lines 380-382: the RAM layout is preset to `0x7000` / `0x7400`, so another `APP_GLOBAL_SIZE` does not move the heap
   (an 8 KB build still showed a 29,688 B heap **[V]**). An app area over 28 KB would overlap it silently.

**Hello must not go on a ring.** It has no updater, and there is no way back over Bluetooth (`emu/R09-hardware.md` section 4).
The first image for a ring needs a working update service, a watchdog and a fallback (NF5).

## 7. Unknowns and risks

| Risk | How to settle |
|---|---|
| Boots in the emulator, not on the ring: real boot code, ROM patch hooks (heap, timers, queues, reset: encrypted), radio | Stock was built from the same `system_rtl876x.c` and libs, which lowers the risk. Diff our `SystemInit` config writes against stock's one by one before any flash |
| Stock's config bits differ from the SDK sample's (hello has the ROM watchdog **off**; stock keeps a 4 s one) | set `ROM_WATCH_DOG_ENABLE 1` and kick it; test in the emulator |
| Sleep. DLPS code compiles and links with GCC (+1.5 KB flash, +1.3 KB RAM **[V]**) but the emulator never sleeps | NF3; only a ring shows it |
| Heap on the ring | `os_mem_peek` in the first status answer of our firmware |
| Custom `ring` stack behaves differently from the headers | every stack call we use gets an emulator test on `flash_r09.bin`; only the ones hello uses are proven |
| The mirror disappears | keep a private copy of the SDK folder |

## Contradictions with our docs

- `emu/ringemu.py:380-381` says the ring's ROM has the RAM layout "from the flash config". The R09's config block has no such
  item (checked by listing its items), and the ROM's default is app `0x6000` / heap `0x8400`. The ring's heap total (29,688)
  matches the app's own `update_ram_layout`, so the app decides. **[V: dump, ROM `.data`; the conclusion is an inference]**
- `emu/R09-hardware.md` section 4: "No public flash-writing algorithm for the RTL8762E exists". The SDK has one, for Keil:
  `sdk/tool/flash/Bee3_SPI_FLASH.FLM`. Not tested; with SWD access it could make SWD a restore path.
- `emu/README.md` calls `rom_symbol_gcc.axf` a symbol table; it is a linker script and can be linked as is. (Wording only.)

## Appendix: the code that ran

Run with the emulator settings `RINGEMU_KERNEL=real RINGEMU_STACK=real`, `emu/firmware/flash_r09.bin` present, and
`Emu.wdg_kick` set far ahead (emulator change 1).

`main.c`:

```c
#include <string.h>
#include <gap.h>
#include <gap_adv.h>
#include <gap_msg.h>
#include <gap_conn_le.h>
#include <gap_bond_le.h>
#include <profile_server.h>
#include <os_msg.h>
#include <os_task.h>
#include <app_msg.h>
#include <trace.h>

static const uint8_t SVC[16]  = {0x9e,0xca,0xdc,0x24,0x0e,0xe5,0xa9,0xe0,0x93,0xf3,0xa3,0xb5,0xf0,0xff,0x40,0x6e}; /* 6e40fff0-... */
#define CHR(n) 0x9e,0xca,0xdc,0x24,0x0e,0xe5,0xa9,0xe0,0x93,0xf3,0xa3,0xb5,n,0x00,0x40,0x6e
static const T_ATTRIB_APPL tbl[] = {
    {ATTRIB_FLAG_VOID | ATTRIB_FLAG_LE, {LO_WORD(GATT_UUID_PRIMARY_SERVICE), HI_WORD(GATT_UUID_PRIMARY_SERVICE)}, 16, (void *)SVC, GATT_PERM_READ},
    {ATTRIB_FLAG_VALUE_INCL, {LO_WORD(GATT_UUID_CHARACTERISTIC), HI_WORD(GATT_UUID_CHARACTERISTIC), GATT_CHAR_PROP_WRITE | GATT_CHAR_PROP_WRITE_NO_RSP}, 1, NULL, GATT_PERM_READ},
    {ATTRIB_FLAG_VALUE_APPL | ATTRIB_FLAG_UUID_128BIT, {CHR(2)}, 0, NULL, GATT_PERM_WRITE},
    {ATTRIB_FLAG_VALUE_INCL, {LO_WORD(GATT_UUID_CHARACTERISTIC), HI_WORD(GATT_UUID_CHARACTERISTIC), GATT_CHAR_PROP_NOTIFY}, 1, NULL, GATT_PERM_READ},
    {ATTRIB_FLAG_VALUE_APPL | ATTRIB_FLAG_UUID_128BIT, {CHR(3)}, 0, NULL, GATT_PERM_NONE},
    {ATTRIB_FLAG_VALUE_INCL | ATTRIB_FLAG_CCCD_APPL, {LO_WORD(GATT_UUID_CHAR_CLIENT_CONFIG), HI_WORD(GATT_UUID_CHAR_CLIENT_CONFIG), 0, 0}, 2, NULL, GATT_PERM_READ | GATT_PERM_WRITE},
};
static uint8_t adv[] = {2, GAP_ADTYPE_FLAGS, GAP_ADTYPE_FLAGS_GENERAL | GAP_ADTYPE_FLAGS_BREDR_NOT_SUPPORTED,
                        6, GAP_ADTYPE_LOCAL_NAME_COMPLETE, 'H','E','L','L','O'};
static T_SERVER_ID sid;
static void *evt_q, *io_q, *task;

static T_APP_RESULT on_write(uint8_t conn, T_SERVER_ID s, uint16_t idx, T_WRITE_TYPE t, uint16_t len, uint8_t *p, P_FUN_WRITE_IND_POST_PROC *post)
{
    uint8_t r[16] = {0}; int i;
    if (idx != 2 || len < 1) return APP_RESULT_ATTR_NOT_FOUND;
    r[0] = p[0]; memcpy(r + 1, "HELLO", 5);
    for (i = 0; i < 15; i++) r[15] += r[i];
    server_send_data(conn, s, 4, r, sizeof r, GATT_PDU_TYPE_ANY);
    return APP_RESULT_SUCCESS;
}
static T_APP_RESULT on_read(uint8_t c, T_SERVER_ID s, uint16_t i, uint16_t o, uint16_t *l, uint8_t **v) { return APP_RESULT_ATTR_NOT_FOUND; }
static void on_cccd(uint8_t c, T_SERVER_ID s, uint16_t i, uint16_t b) { DBG_DIRECT("hello: cccd %d", b); }
static const T_FUN_GATT_SERVICE_CBS cbs = {on_read, on_write, on_cccd};
static T_APP_RESULT srv_cb(T_SERVER_ID s, void *p) { return APP_RESULT_SUCCESS; }
static T_APP_RESULT gap_cb(uint8_t type, void *p) { return APP_RESULT_SUCCESS; }

static void app(void *arg)
{
    uint8_t ev; T_IO_MSG m; T_LE_GAP_MSG g;
    os_msg_queue_create(&io_q, 32, sizeof(T_IO_MSG));
    os_msg_queue_create(&evt_q, 64, 1);
    gap_start_bt_stack(evt_q, io_q, 32);
    for (;;) {
        if (!os_msg_recv(evt_q, &ev, 0xFFFFFFFF)) continue;
        if (ev != EVENT_IO_TO_APP) { gap_handle_msg(ev); continue; }
        if (!os_msg_recv(io_q, &m, 0) || m.type != IO_MSG_TYPE_BT_STATUS) continue;
        memcpy(&g, &m.u.param, sizeof m.u.param);
        if (m.subtype == GAP_MSG_LE_DEV_STATE_CHANGE) {
            DBG_DIRECT("hello: dev init %d adv %d", g.msg_data.gap_dev_state_change.new_state.gap_init_state, g.msg_data.gap_dev_state_change.new_state.gap_adv_state);
            if (g.msg_data.gap_dev_state_change.new_state.gap_init_state == GAP_INIT_STATE_STACK_READY &&
                g.msg_data.gap_dev_state_change.new_state.gap_adv_state == GAP_ADV_STATE_IDLE && !g.msg_data.gap_dev_state_change.new_state.gap_conn_state) le_adv_start();
        } else if (m.subtype == GAP_MSG_LE_CONN_STATE_CHANGE) {
            DBG_DIRECT("hello: conn state %d", g.msg_data.gap_conn_state_change.new_state);
            if (g.msg_data.gap_conn_state_change.new_state == GAP_CONN_STATE_DISCONNECTED) le_adv_start();
        }
    }
}
int main(void)
{
    uint16_t itv = 1600;                        /* 1 s */
    DBG_DIRECT("hello: main");
    le_gap_init(1);
    gap_lib_init();
    le_adv_set_param(GAP_PARAM_ADV_INTERVAL_MIN, 2, &itv);
    le_adv_set_param(GAP_PARAM_ADV_INTERVAL_MAX, 2, &itv);
    le_adv_set_param(GAP_PARAM_ADV_DATA, sizeof adv, adv);
    le_register_app_cb(gap_cb);
    server_init(1);
    server_add_service(&sid, (uint8_t *)tbl, sizeof tbl, cbs);
    server_register_app_cb(srv_cb);
    os_task_create(&task, "app", app, 0, 2048, 1);
    return 0;                                   /* common_main starts the scheduler */
}
```

`mkimg.py`:

```python
"""raw objcopy output -> Colmi update file. usage: mkimg.py in.raw out.bin [version text]"""
import struct, sys, hashlib
WRAP, HDR, DIGEST = 0x50, 0x400, 0x174
def digest(h): return hashlib.sha256(h[0xC:DIGEST] + h[DIGEST+32:0x2F0] + h[0x3F0:]).digest()
def make(raw, ver=b"RT09_9.00.00_260101", flag=0x0981):
    img = bytearray(raw)
    img += b"\xff" * max(0, 0x2800 - WRAP - len(img)); img += b"\xff" * (-len(img) % 4)   # the stock updater refuses files under 0x2800
    assert img[0] == 0x0C and struct.unpack_from("<H", img, 4)[0] == 0x2793
    assert struct.unpack_from("<I", img, 0x28)[0] == 0x826000
    struct.pack_into("<H", img, 2, flag); struct.pack_into("<H", img, 6, 0); struct.pack_into("<I", img, 8, len(img) - HDR)
    img[DIGEST:DIGEST+32] = digest(bytes(img))
    w = bytearray(WRAP); w[0:4] = bytes.fromhex("e5c3bd81")
    struct.pack_into("<III", w, 4, len(img), len(img), sum(img) & 0xFFFFFFFF)
    w[0x10:0x10+len(ver)] = ver; w[0x30:0x39] = b"RT09_V3.1"
    return bytes(w + img)
if __name__ == "__main__":
    out = make(open(sys.argv[1], "rb").read()); open(sys.argv[2], "wb").write(out); print(len(out), "bytes", out[WRAP:WRAP+48].hex())
```

`build.sh` (`$1` = folder with the SDK clone and toolchain; add `-w -fpermissive` only for the SDK file):

```bash
set -e
S=$1; D=$S/dl/bee3/vendor/realtek/BEE3_SDK_V1.4.1/sdk; P=$S/dl/gcc/bin/arm-none-eabi-
I="-Icfg -I$D/bin/upperstack_img/upperstack_a_0"; for i in app bluetooth/gap bluetooth/gap/gap_lib bluetooth/profile bluetooth/profile/server bluetooth/profile/client os peripheral platform; do I="$I -I$D/inc/$i"; done
C="-mcpu=cortex-m0plus -mthumb -mfloat-abi=soft -Os -std=gnu99 -ffunction-sections -fdata-sections -specs=nano.specs -DSUPPORT_ALONE_UPPERSTACK_IMG $I $EXTRA"
${P}gcc -E -P -x c $I app.ld.in -o app.ld
${P}gcc $C -Wall -c main.c -o main.o
${P}gcc $C -w -fpermissive -c $D/src/mcu/rtl876x/system_rtl876x.c -o system.o
${P}gcc -mcpu=cortex-m0plus -mthumb -x assembler-with-cpp -c startup.s -o startup.o
${P}gcc -mcpu=cortex-m0plus -mthumb -specs=nano.specs -nostartfiles -Tapp.ld -Wl,--gc-sections,-Map=hello.map startup.o system.o main.o $D/bin/gcc/rom_symbol_gcc.axf $D/bin/gcc/gap_utils.a $D/bin/gcc/bee3_sdk.a -lc -lnosys -o hello.elf
${P}size -A hello.elf | grep -v ' 0 *0$'
${P}objcopy -O binary -S --remove-section=App.trace hello.elf hello.raw
ls -l hello.raw
```

## Open questions

1. What do the encrypted ROM patch hooks change for a new app? Same as for stock as far as we know; `patch_ram.bin` read off a ring would tell.
2. Which config bits does stock's `SystemInit` set that the SDK sample does not (pads, watchdog, flash protection)?
3. How much heap is free on the ring with a small app area?
4. Does the boot step really install several images from the temp area on this ring (needed only to replace the upper stack)?
5. Should the SDK files already tracked in `emu/sdk-ref/8762e/` stay in a public repo?

## Recommendation

Build with **GCC (pin Arm 14.2.Rel1), SDK 1.4.1 fetched by script, the SDK's `system_rtl876x.c` unmodified, our own
`main.c`, and a 20-line Python image tool**. Keep the ring's ROM patch, upper stack, config block and flash layout; replace
only the app image. First work item: the `fw/` folder and `emu/test_fw.py` of section 6 plus the three emulator fixes, with
the update service next, before any other feature.
