# NF6: prior art for a from-scratch R09 firmware

Research date 2026-12-22. Target: Colmi R09, stock `RT09_3.10.22`, Realtek RTL8762ESF ("Bee3", Cortex-M0+).

How to read this:

- Everything is stated by the linked source unless marked **[inference]** (mine). Nothing here was run on a ring.
- "Read" means I opened the code or document. "Listed" means I saw only the repo page, its file list or a search summary.
- Dates are the last push. "No licence" means no licence file: all rights reserved, so read for facts and copy nothing.

## Short answer

1. **No public project shows a from-scratch firmware running on a Realtek Colmi ring.** One attempt was compiled, linked and sent to a ring (InnerFireZ, R11C). The ring never came back.
2. **From-scratch GCC firmware on the same chip family works.** `ATC_RTL_BLE_OEPL` runs on the RTL8762ESL with its own BLE update and DLPS sleep. It is the best base.
3. **Every ring mod that runs is a patched stock image.** That holds for R02, R08, R09, R10 and R12.
4. **No R09 pad map and no wired recovery has been published.** The bricks listed in section 1.3 were not recovered. If the app does not start, there is no known way back over BLE.
5. **No public source exists for the VC30Fx.** Vcare's own HR and SpO2 libraries that I found are Cortex-M4/M33 only, so we need our own algorithms. Panko's `pk_*` files (Apache-2.0, integer C for a Cortex-M0+) are the best start.

## 1. Rings

### 1.1 Realtek Colmi / Yawell rings

| Project | Licence | Chip / ring | What it gives us | Maturity | Last push |
|---|---|---|---|---|---|
| [danbiocchi/colmi-ring-firmware](https://github.com/danbiocchi/colmi-ring-firmware) (read) | MIT code, CC BY 4.0 docs | RTL8762E; R09 `RT09CR2_V3.0` `3.00.03_260929`, R12 `RT11CR_V1.0` | The largest document set: `docs/01-boot-os.md`, `04-storage.md`, `05-hr-spo2.md`, `06-accel.md`, `08-power.md`, `10-peripheral-drivers.md`, `15-system-images.md`, `18-prior-work.md`. Pin map, charger registers, pad retention bits, BLE parameters, brick rules, update rehearsal in an emulator | Patched stock image, installed on real rings and read back byte for byte. **Another board and firmware branch than ours**: check each address and pin | 2026-12-22 |
| [InnerFireZ/pwnring](https://github.com/InnerFireZ/pwnring) (read), [write-up](https://innerfirez.github.io/posts/automating-reverse-engineering-pwnring/) | MIT; also contains vendor SDK and stock binaries | 8762ESF, R11C (`RT11C`, `R11C_1304`) | **The only from-scratch attempt found**: `source/firmware-buildtree/firmware/r11c-owned/` (about 2,200 lines of C, linker script, link against BEE3 SDK V1.4.1). Also a pad map (section 1.4) | Owned firmware never booted. The firmware it ships is stock plus an overlay. Its purpose is keystroke injection; only the bring-up evidence matters here | 2026-12-10 |
| [dsxksss/smart-ring](https://github.com/dsxksss/smart-ring) (read, Chinese) | No licence | RTL8762E, R08 `RT08_3.10.48_260309` | Very careful notes on activation and recovery, checked against RTL8762E SDK v1.5.0: `firmware_research/RTL8762E_IMAGE_AND_RECOVERY_20260826.md`, `OFFICIAL_REALTEK_EVIDENCE_20260826.md`, `RTL8762E_MP_TOOL_STATIC_AUDIT_20260827.md`, `SOFTWARE_ONLY_RECOVERY_STRATEGY_20260827.md`. Uses LIS3DH FIFO at 25 Hz; touch controller channel registers | Patched image v11 installed and active. Power use not tested | 2026-10-20 |
| [Nosh118/colmi-ring-tools](https://github.com/Nosh118/colmi-ring-tools) (read) | MIT | RT02R / RT02CR | First Realtek ring mod found: about 50 Hz raw stream; Web Bluetooth flasher; `docs/research.md` | Patched, runs | 2026-08-05 |
| [lachlanmcalpine/colmi-ring](https://github.com/lachlanmcalpine/colmi-ring) (read) | MIT | RT02CR, STK8321 | Injected code and builder; accelerometer rate limits measured. Lesson: it bricked a ring by transmitting at boot before a connection existed | Patched, runs | 2026-07-25 |
| [languel/forgering](https://github.com/languel/forgering) (read) | GPL-3.0 | R10 `RY03CR_V1.0` | Digest ranges and the `check_image_chksum` → `dfu_set_ready` flow in `docs/ring-firmware.md` | Patched, runs | 2026-11-24 |
| [JohnnySn0w/sseed-presence-public](https://github.com/JohnnySn0w/sseed-presence-public) (read) | MIT | **R09 `RT09`, 3.10.22: our firmware** | `notes/2026-09-22-r09-sha-cracked-custom-image-recipe.md`, update bank map, recovery plan | Notes and tools; R09 work paused | 2026-12-17 |
| [covdetbaba/modal-ring-android](https://github.com/covdetbaba/modal-ring-android) (read) | **Own restrictive licence** ("attribution-required, ownership-retained") | "COLMI Ring 2" `RT12CR2_V1.0`, LIS2DW12 | Accelerometer 12.5–100 Hz without loss; register values; the `SLEEP_ON` pitfall in `WAKE_UP_THS` | Patched, runs. Facts only, do not copy | 2026-12-03 |
| [luki34567780/colmi_r11cr_reverse_engineering](https://github.com/luki34567780/colmi_r11cr_reverse_engineering) (read) | No licence | R12 | Code hooks, ROM/RAM notes. One ring bricked by a stale SHA | Patched | 2026-11-04 |
| [DevanMetz/colmi-r12-zwift](https://github.com/DevanMetz/colmi-r12-zwift) (listed) | MIT | R12 | Standard BLE heart-rate service added by patch | Patched | 2026-08-09 |
| [bbetter173/173_RTL8762E_Ring](https://github.com/bbetter173/173_RTL8762E_Ring) | No licence | R08, RTL8762E | Nothing: announces "hopefully custom firmware", repo is empty | Abandoned | 2025-02-03 |

### 1.2 Other rings, protocol and app projects

| Project | Licence | Chip | What it gives us | Maturity | Last push |
|---|---|---|---|---|---|
| **[drjozd/panko](https://github.com/drjozd/panko)** (read) | **Apache-2.0** | Dialog DA14535, Cortex-M0+ (Kmart Anko ring) | **From-scratch replacement firmware**: portable integer C core (section 4.1), power-cut-safe minute log, "everything after N" sync, host tests, `firmware/docs/protocol.md`, `update-path.md` | Core tested on a PC with recorded data. `firmware/README.md`: "Not flashed on any ring yet" | 2026-12-21 |
| [atc1441/ATC_SR08_Ring](https://github.com/atc1441/ATC_SR08_Ring) (README read) | No licence | Dialog DA14585 (SR08) | Proof that a ring can run fully custom firmware | Works, demo | 2025-12-27 |
| [joeycastillo/LuaRing](https://github.com/joeycastillo/LuaRing) (README read) | No top-level licence found | DA14585, 16 mAh | **Best recovery design seen**: radio comes up before anything else, service mode, boot-loop breaker, dual-bank fallback, emulator built from the same source | Works on SR08 | 2026-12-03 |
| [atc1441/ATC_RF03_Ring](https://github.com/atc1441/ATC_RF03_Ring) (read) | GPL-3.0 | BlueX RF03 (R02) | Web flasher, SWD pads `P00`/`P01` under epoxy, patched raw stream. Not our chip | Widely used | 2025-03-21 |
| [oniondas/Onion-Ring](https://github.com/oniondas/Onion-Ring) (read) | MIT software, CERN-OHL-P hardware | nRF54 | Power model with numbers (section 5), HR method scored on public ring data (section 4.2) | **Hardware never built**; simulation only | 2026-12-21 |
| [TheInsidiousMachine/smart-ring-repacker](https://github.com/TheInsidiousMachine/smart-ring-repacker) (read) | MIT | SY01 ring | Emulator as a test gate before install | Patched | 2026-11-25 |
| [kerv/r13smartring](https://github.com/kerv/r13smartring) (read) | MIT | OnMicro OM6621P (R13) | Other chip; little for us | Patched | 2026-11-14 |
| [josearruticuanda/smart-ring](https://github.com/josearruticuanda/smart-ring) (read) | MIT | nRF52832 | NLMS motion cancelling; 20-byte record every 30 s | Prototype, uses float | 2026-09-12 |
| [tahnok/colmi_r02_client](https://github.com/tahnok/colmi_r02_client) | MIT | R02 family | Python client for the stock protocol | Mature | 2026-07-10 |
| [Puxtril/colmi-docs](https://github.com/Puxtril/colmi-docs) | No licence | R02 family | Stock protocol description | Docs | 2026-02-08 |
| [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) | AGPL-3.0 | R02–R10 | Stock sync; no Colmi firmware install code. Its support ends if our firmware drops the stock protocol [inference] | Mature | active |
| [danbiocchi/colmi-ring-tools](https://github.com/danbiocchi/colmi-ring-tools), [colmi-ring-app](https://github.com/danbiocchi/colmi-ring-app) | MIT; GPL-3.0 | R09, R12 | PC sync tool with a command allow-list; Android app | New | 2026-12-21 |
| [themrzmaster/R02_3.00.06_240523](https://github.com/themrzmaster/R02_3.00.06_240523) (read) | No licence | RF03 | Decompiled C, "Not guaranteed to work"; says VC30F is at 0x57, against 0x33 everywhere else. **Do not rely on it** | Unusable | 2025-12-08 |

More app-only projects pushed in December 2026 (`ring-stats`, `ringlab`, `ringlife`, `aegis-ring-r12`, `ring-set`, `ha-colmi-ble`, `S.RING`) use the stock protocol and contain no firmware, judging by their descriptions (listed only).

Press: [Hackaday, 2024-06-16](https://hackaday.com/2024/06/16/new-part-day-a-hackable-smart-ring/) and [Hackster](https://www.hackster.io/news/this-hack-has-a-nice-ring-to-it-c71182e2cdc0). Both cover the BlueX R02.

### 1.3 `ATC_RF03_Ring` issues that matter

| Issue | Date | Content |
|---|---|---|
| [#42](https://github.com/atc1441/ATC_RF03_Ring/issues/42) | 2026-08-17 | R09 stock `3.10.21_251107`: raw stream about 1 Hz per subtype. Asks whether anyone flashed an R09. No answer |
| [#43](https://github.com/atc1441/ATC_RF03_Ring/issues/43) | 2026-08-31 | RY02_V3.0 rejects changed images. A reply on 2026-09-03 changes flags `0x0981` to `0x0901` to get activation |
| [#40](https://github.com/atc1441/ATC_RF03_Ring/issues/40) | 2026-05 to 07 | RT02R/RT02CR use the RTL8762ESF. atc1441 says `ATC_RTL_BLE_OEPL` "should be a perfect base" and advises testing only on a fully opened ring |
| [#34](https://github.com/atc1441/ATC_RF03_Ring/issues/34) | to 2026-12-22 | R12 thread. InnerFireZ bricked three rings; Snoarlax lost one by going for SWD through the epoxy |

**Bricks.** `18-prior-work.md` of danbiocchi's repo counts six bricked rings, none recovered. Causes found across the repos: wrong or stale SHA-256, code that transmits before a connection exists, a damaged board while opening it, and an owned image that did not start.

### 1.4 Recovery and test pads

| Fact | Source | Holds for our R09? |
|---|---|---|
| Programming UART is `P3_0` TX / `P3_1` RX. Pulling `P0_3` low during reset enters MP mode | RealMCU MP Tool guide, [PDF](https://www.realmcu.com/img/ipd/en_638115612700983899.pdf), quoted in dsxksss's notes | Chip fact, so yes. Where the pins surface on the R09 board is unknown |
| RT11C board has pads 3V3, GND, RX, TX, LOG. LOG prints the boot log at 2 Mbaud; LOG low through 1 kΩ at power-up gives programming boot | pwnring | Different board |
| SWD is allowed only at security level 0; levels 1–3 turn it off, level 3 also blocks eFuse reads | RTL8762E Security Mechanism guide v1.1, quoted by dsxksss | Level of our ring unknown |
| App encryption is off in the stock R08 header, but the patch image is always encrypted | same | Likely the same on R09 [inference] |
| Stock update stages the image at `0x0084E000`; the ROM boot program copies it over `0x00826000` after reset. No bank switch, no second app copy | dsxksss, danbiocchi | Same family; matches our own notes |
| The R08 app contains no call that enters ROM update mode if the app fails | dsxksss, static search; indirect calls not excluded | Unknown for R09. **Worth checking in our image** |
| The manual does not say what happens if power fails during that copy | dsxksss on `RTL8762E_OTA_User_Manual_EN-v1.3` | Open risk |

### 1.5 Why the one from-scratch attempt failed

From `source/firmware-device-tree/FIRMWARE-READINESS.md` in pwnring:

1. Package one had a wrong SHA. It was not activated and stock kept running.
2. Package two (42,648 bytes, correct SHA, every block acknowledged) left the ring "blank/unresponsive". The file says all firmware writes must stop.
3. Defects found later: SHA over the body only, and an ABI mismatch. The SDK libraries use short enums; the Clang build used int enums, so callbacks got wrong arguments. The cause of the failed boot is not proven.

Consequences for us **[inference]**: build with `-fshort-enums` if we link SDK libraries, and add a compile-time check on enum sizes. Check the header against `prepend_header`. Boot the image in our emulator through the emulated update first. Make the first image do only three things: start BLE, accept an update, feed the watchdog.

## 2. From-scratch firmware on Realtek RTL876x

| Project | Licence | Chip | What it gives us | Maturity | Last push |
|---|---|---|---|---|---|
| **[atc1441/ATC_RTL_BLE_OEPL](https://github.com/atc1441/ATC_RTL_BLE_OEPL)** (read) | **No licence file**; SDK files "remain under" Realtek | **RTL8762ESL** (512 KB, M0+), RTL8752HJL | Makefile for `arm-none-eabi-gcc`, linker script, needed subset of SDK v1.5.0, DLPS enter/exit callbacks, watchdog, BLE update, pure-Python UART loader `rtl8762_loader.py` | **Works on real tags, with releases** | 2026-12-13 |
| [shan-hongzhi/MIOT-RTL8762E-B12G](https://github.com/shan-hongzhi/MIOT-RTL8762E-B12G) (tree and parts read) | Mixed. SDK files say "Realtek… All rights reserved" | **RTL8762E** | Complete `vendor/realtek/BEE3_SDK_V1.4.1` with GCC makefiles, `bee3_sdk.a`, `gap_utils.a`, `rom_symbol_gcc.axf`, STK8321 I2C and ADC samples, `silent_ota`, and a **native Linux `prepend_header`**. Also a NuttX port in `vendor/realtek/chips/rtl8762e/` | Vendor product tree | 2026-07-06 |
| [rtkconnectivity/rtl8752h_sdk](https://github.com/rtkconnectivity/rtl8752h_sdk) (read) | `LicenseRef-Realtek-5-Clause`: redistribution allowed, Realtek chips only, no reverse engineering of binaries | RTL8752H | Official sibling SDK with the clearest licence; wearable sample with DLPS | Official | 2026-04-07 |
| [Zephyr `soc/realtek/bee`](https://github.com/zephyrproject-rtos/zephyr/tree/main/soc/realtek/bee), [realtek-zephyr-project](https://github.com/rtkconnectivity/realtek-zephyr-project) | Apache-2.0 | **RTL8752H and RTL87x2G only** | Nothing directly: **Bee3 is not supported**. Release notes v4.4.0-rtk-01.01.00 list the power manager as not available | Early | active |
| [evargre/NX9-Smartwatch-Open-Firmware](https://github.com/evargre/NX9-Smartwatch-Open-Firmware) (read) | MIT | RTL8762D (M4F) | **Model for a public repo without vendor files**: a script fetches the SDK, another applies the changes. BLE install from Linux | Works on a watch | 2026-12-08 |
| [once-human/bsw051-open-firmware](https://github.com/once-human/bsw051-open-firmware) (read) | No licence | RTL8762D | `HANDOFF.md`, silent update from a laptop | Works | 2026-11-22 |
| [realmcu/HoneyOTA](https://github.com/realmcu/HoneyOTA) (read) | No licence | 62D / 73G | Official Python BLE updater; header parsing and SHA-256 in `honeyota/firmware.py` | Official | 2026-12-17 |
| [cyber-murmel/rtltool](https://github.com/cyber-murmel/rtltool) (read) | GPL-3.0 | RTL8762C | UART programmer; needs a vendor stub | Works on C series | 2023-10-03 |
| [cyber-murmel/rtl8762c-gcc-examples](https://github.com/cyber-murmel/rtl8762c-gcc-examples), [wuwbobo/rtl8762c-sdk-gcc](https://github.com/wuwbobo/rtl8762c-sdk-gcc) | No licence | RTL8762C | GCC start-up examples | Examples | 2023-10-23; 2026-08-08 |

### 2.1 Facts to take from `ATC_RTL_BLE_OEPL`

- Its flash map is not the ring's. Tag: app `0x832000`, staging `0x85B000`, FTL `0x857000`. Ring: app `0x826000`, staging `0x84E000`, FTL `0x872000`.
- Update: receive to staging, check header id `0x2793` and `check_image_chksum`, then a function in RAM copies over the app with interrupts off and resets. **It is not safe against power loss.**
- DLPS: pads switch to software mode on entry and are restored on exit, and the always-on watchdog restarts there.
- Advertising every 2 s, watchdog 30 s, idle link closed after 5 minutes.
- Known defect: the 802.15.4 radio fails after DLPS cycles. The BLE build is not affected.

### 2.2 Image format, tools and documents

| Item | Fact | Source |
|---|---|---|
| Header | 0x400 bytes; SHA-256 at `0x174`; `ic_type` 12; image id `0x2793` | dsxksss, against SDK v1.5.0 |
| Digest ranges | `[0x0C,0x174)` + `[0x194,0x2F0)` + `[0x3F0,end)`, header-relative | forgering and pwnring agree |
| Signing | No secret key was needed for any mod above | all patched projects |
| Packing without Windows | Native Linux `prepend_header` in the MIOT tree, or a few lines of Python with the ranges above [inference] | above |
| SDK guide | RTL8762E SDK User Guide | [RealMCU PDF](https://www.realmcu.com/img/ipb/en_638358166065142992.pdf) |
| Chip datasheet | RTL8762ESF | [PDF copy](https://device.report/m/3891ec62d6b920cb76ec1294aaa785ced61d8cfda2085893e1e9b51fe4f72b6b.pdf) |
| Pads in deep sleep | A pin must sit at VDD or GND; anything between leaks | [RTL8762C manual](https://www.manualslib.com/manual/3599168/Realtek-Rtl8762c.html?page=11) (sibling chip) |

SDK v1.5.0 (`RTL8762E_SDK_v1.5.0.zip`, 123,872,042 bytes) is described by dsxksss as supplied by RealMCU. I did not check whether it can be downloaded today without an account.

## 3. Drivers for our parts

### 3.1 Optical front end (Vcare)

**No public source or register map for the VC30Fx was found**, except our own `emu/R09-optical.md`.

| Source | Licence | Part | Use |
|---|---|---|---|
| [OpenSiFli/SiFli-SDK `customer/peripherals/sensor/vc32s/`](https://github.com/OpenSiFli/SiFli-SDK/tree/main/customer/peripherals/sensor/vc32s) (read) | Repo Apache-2.0, **but file headers say "Copyright Vcare… All rights reserved"** | VC31B/32S/51B/52S/9201, I2C 0x33 | Full driver `vcHr02Hci.c`: start-up, gain loop, wear, FIFO order. Read for behaviour, do not copy |
| [lvgl/lv_port_actions_technology](https://github.com/lvgl/lv_port_actions_technology), `…/sensor_algo/SensorAlgoHR_Vcare_VC9202/` (read) | Not clear for the Vcare files | VC9202 | Its config header names "vc30x, vc91x, vc92x", so the driver family covers our part. The **register map differs**: VC9202 config 0x10–0x24, FIFO window 0x80–0xFF; ours config 0x40–0x57, FIFO 0xFE/0xFF |
| [Espruino `libs/misc/hrm_vc31.c`](https://github.com/espruino/Espruino/blob/master/libs/misc/hrm_vc31.c) (read) | **MPL-2.0** | VC31A/VC31B | **Best cleanly licensed Vcare driver**, 907 lines, with gain control and wear handling. Different registers |
| [ftilde/skatebuddy `drivers-hw/src/hrm.rs`](https://github.com/ftilde/skatebuddy) (read) | MPL-2.0 | VC31 | Second independent reading of the same part |
| [iscle/Watch_nRF52840 `src/drivers/VchR02/`](https://github.com/iscle/Watch_nRF52840) (read) | Vendor files | VC32S family | Vcare HR, SpO2 and motion libraries, Cortex-M4 |
| [fmctools/cmf-watch-utils](https://github.com/fmctools/cmf-watch-utils) (listed) | AGPL-3.0 | VC9202 | `emulator/wp1/wp1-vc9202.h`, a sensor model for an emulator |

All Vcare algorithm libraries found are built for M4 or M33. They cannot run on an M0+.

### 3.2 Accelerometer

Our firmware talks to I2C `0x19` with LIS3DH registers (`emu/R09-hardware.md`). dsxksss reports a LIS3DH with 25 Hz FIFO in the R08. The R09 board in danbiocchi's repo and the `RT12CR2` ring appear to use the LIS2DW12 (`WHO_AM_I` 0x44). **Read `WHO_AM_I` on our ring before writing the driver.**

| Source | Licence | Use |
|---|---|---|
| [STMicroelectronics/lis3dh-pid](https://github.com/STMicroelectronics/lis3dh-pid) | BSD-3-Clause, 2026-10-13 | Register names and FIFO calls. Ready to use |
| [STMicroelectronics/lis2dw12-pid](https://github.com/STMicroelectronics/lis2dw12-pid) | BSD-3-Clause, 2026-10-13 | The same for the LIS2DW12 |
| [Zephyr `drivers/sensor/st/lis2dh`, `lis2dw12`](https://github.com/zephyrproject-rtos/zephyr/tree/main/drivers/sensor/st) | Apache-2.0 | Interrupt handling examples |

LIS2DW12 current in low-power mode 1 is about 1 µA at 12.5 Hz and 1.5 µA at 25 Hz, per [AN5038](https://www.st.com/resource/en/application_note/an5038-lis2dw12-alwayson-3d-accelerometer-stmicroelectronics.pdf) (read through a search summary).

### 3.3 Charger (MP2662)

| Source | Licence | Use |
|---|---|---|
| [danbiocchi `docs/08-power.md`](https://github.com/danbiocchi/colmi-ring-firmware/blob/main/docs/08-power.md) (read) | CC BY 4.0 | Stock settings for a charger at 0x07: 16 mA, 4.245 V, 500 mA input limit; interrupt on `P4_0`. That author lists the part number as unknown |
| [tiko0755/MAX_GR5515X](https://github.com/tiko0755/MAX_GR5515X) `maxeye_mp2662.*` (listed) | No licence, 2023-08-05 | The only open MP2662 driver found. Cross-check only |

16 mA is about 1 C for a 15–18 mAh cell (same source). Our smaller cell needs its own limit from the cell's datasheet. **This is a safety point; do not copy the value.**

## 4. Algorithms

### 4.1 On the ring

| Algorithm | Source | Licence | Fits an M0+? | Stated quality |
|---|---|---|---|---|
| **Beat detection** | panko `firmware/core/pk_beats.c`, 72 lines | Apache-2.0 | **Yes**: integer, about 24 Hz input | 99–100 % of beats, 2–4 ms median interval error, on a tester's recordings |
| HR and its quality | `pk_hr.c` (117), `pk_hrq.c` (76) | Apache-2.0 | Yes | Median of 9 intervals plus a periodicity check. Rejects values at 0.5, 1, 1.5 or 2 times the step rate |
| HRV, breathing rate | `pk_hrv.c` (103) | Apache-2.0 | Yes | RMSSD within 3 ms of the offline beats |
| SpO2 | `pk_spo2.c` (189) | Apache-2.0 | Yes | Method reusable: 4 s windows, correlation ≥ 0.9, median. **The calibration belongs to that ring's sensor** |
| Steps | `pk_steps.c` (54) | Apache-2.0 | Yes, written for 50 Hz | No accuracy figure found |
| Sleep codes | `pk_sleep.c` (30) | Apache-2.0 | Yes | Fitted on **one night**; weak evidence |
| Tap / flick | `pk_flick.c` (248) | Apache-2.0 | Yes | Not reviewed |
| Minute log in flash | `pk_log.c` (192) | Apache-2.0 | Yes | 8 bytes per minute; magic written last, so a power cut never leaves a valid-looking header |
| Beat detection, alternative | [SparkFun MAX3010x `heartRate.cpp`](https://github.com/sparkfun/SparkFun_MAX3010x_Sensor_Library) | MIT-style, Maxim | Yes, integer | None stated |
| Steps at 12.5 Hz | [Espruino `libs/misc/stepcount.c`](https://github.com/espruino/Espruino/blob/master/libs/misc/stepcount.c) | MPL-2.0 | Yes: 7-tap integer filter, counts after 6 steps in a row | Test values in the header; test set [gfwilliams/step-count](https://github.com/gfwilliams/step-count) |
| Steps, alternative | [Oxford C-Step-Counter](https://github.com/Oxford-step-counter/C-Step-Counter) (listed) | MIT, 2021 | Probably [inference] | Not checked |
| HR, spectrum | InfiniTime `HeartRateTask` and PPG code | GPL-3.0 | Poor: 64-point float FFT | Reference only |
| HR with motion | Onion-Ring `firmware/lib/ring_hr.c`, 282 lines | MIT | **Poor**: float; 0.56 M instructions per estimate at rest, 2.0 M in motion, counted on an M33 with FPU | See 4.2 |

Activity classification: no small, open and validated M0+ code found. Tap detection is available in the LIS3DH itself (click registers `0x38`–`0x3C`), as stock uses it.

### 4.2 How well can ring HR work in motion?

[Onion-Ring `docs/hr-validation.md`](https://github.com/oniondas/Onion-Ring/blob/main/docs/hr-validation.md) scores its method on the HealthRing data set (Zenodo record 18426864, CC BY 4.0, 54 adults, 25 Hz). Errors are mean absolute errors in bpm:

| Case | Python | C |
|---|---|---|
| All windows | 8.25 (median 2.21) | 8.98 |
| Sitting | 6.06 | 6.90 |
| Walking in place | 17.4 | 18.7 |
| Squats | 23.8 | 25.3 |

On the shared squat and walking windows Oura Gen 3 scored 40.8 and Samsung Galaxy Ring 35.3. The authors call the comparison indicative, not controlled. In 55 % of those windows the true rate is not among the three strongest peaks.

**[inference]** Measure at rest, mark motion and store "no value". Do not spend battery on HR under motion. HealthRing is also a ready test set for our own beat detector.

### 4.3 Phone and server

| Project | Licence | Use | Last push |
|---|---|---|---|
| [NeuroKit2](https://github.com/neuropsychology/NeuroKit) | MIT | PPG peaks, HRV; reference for host tests | 2026-12-17 |
| [HeartPy](https://github.com/paulvangentcom/heartrate_analysis_python) | MIT | PPG peaks | 2025-12-30 |
| [GGIR](https://github.com/wadpac/GGIR) | Apache-2.0, R | Sleep window and activity from raw acceleration | 2026-12-21 |
| [scikit-digital-health](https://github.com/pfizer-opensource/scikit-digital-health) | MIT | Python activity and sleep from raw acceleration | 2026-11-04 |
| [panko `core/`](https://github.com/drjozd/panko) `SleepStager` | Apache-2.0, Kotlin | Runs on the phone. About 60 % epoch agreement with Fitbit over 38 nights | 2026-12-21 |
| [ojwalch/sleep_classifiers](https://github.com/ojwalch/sleep_classifiers) | No licence | HR plus motion staging; ideas only | 2026-10-26 |
| [pyActigraphy](https://github.com/ghammad/pyActigraphy) | GPL-3.0 | Actigraphy sleep scoring; tests only | 2026-10-30 |
| [actigraph/agcounts](https://github.com/actigraph/agcounts) | GPL-3.0 | Turns raw data into the counts classic sleep formulas expect | 2025-03-11 |
| [Aura hrv-analysis](https://github.com/Aura-healthcare/hrv-analysis) | GPL-3.0 | HRV; NeuroKit2 covers it | 2026-11-10 |
| [Oxford stepcount](https://github.com/OxWearables/stepcount), [asleep](https://github.com/OxWearables/asleep) | **Academic use only** | Do not build on them | 2026-12-12 |
| [Open Wearables](https://github.com/the-momentum/open-wearables) | MIT | Ingestion API; we already have a backend | 2026-12-21 |

**Sleep window.** HDCZA ([van Hees 2018](https://www.nature.com/articles/s41598-018-31266-z)) uses only the arm angle, averaged over 5 s. Against 3,752 people it missed sleep onset by 39.9 minutes and waking by 29.9 minutes on average. It was validated on the **wrist**. A finger turns differently, so it needs re-tuning [inference]. Cole-Kripke and Sadeh expect ActiGraph-style counts, not our raw units; their weights cannot be used unchanged [inference].

**Design consequence [inference].** If the ring stores a movement value and an angle every few seconds or per minute, all staging can stay on the phone and be improved without a firmware update.

## 5. How low-power wearables last

| Device / project | HR duty | Motion | BLE | Battery life | Kind of number |
|---|---|---|---|---|---|
| Bangle.js 2, `health` app, 10 min | On every 10 min, up to 2 min, off at a good reading | 12.5 Hz | not checked | – | [README](https://github.com/espruino/BangleApps/blob/master/apps/health/README.md) and `boot.js`, read |
| same, 3 min | On every 3 min, up to 1 min | 12.5 Hz | – | – | same |
| same, always on | 100 % | 12.5 Hz | – | **about 36 h** | same |
| Bangle.js 2, basic | Off | 12.5 Hz | – | 4 weeks standby on 175 mAh | [Maker's page](https://github.com/espruino/EspruinoDocs/blob/master/boards/Bangle.js2.md) |
| InfiniTime | Set interval, at most 30 s per try, stops at the first valid value | Step count inside the sensor, 100 Hz | 20–29 ms for 30 s, then about 1.02 s | Idle cut from about 900 µA to 200 µA: over 10 days | [Release 1.13.0](https://github.com/InfiniTimeOrg/InfiniTime/releases/tag/1.13.0) and code |
| Onion-Ring "every beat" | 100 % | 25 Hz | Fast for 30 s, then 2 s | 162 µA: 5.3 days on 27 mAh | **Model only** |
| Onion-Ring "balanced" | Day 1 min in 5 | 25 Hz | same | 132 µA: 6.5 days | **Model only** |
| Onion-Ring "endurance" | Day 10 %, night 50 %, less SpO2 | 25 Hz | same | 78 µA: 10.9 days | **Model only** |
| `ATC_RTL_BLE_OEPL` | – | – | 2 s; link closed after 5 min idle | none found | Read in code |
| Stock R09 (danbiocchi's branch) | see that repo | – | 1 s; 5 connection profiles, 7.5 ms up to 250–312.5 ms with latency 5 | none found | Read in docs |

Rules these projects share:

1. **Optics dominates.** Onion-Ring's model puts it at about 70 % of the budget, radio plus CPU at about 8 %.
2. **Stop at the first good reading**, with a hard time limit. Bangle.js and InfiniTime both do this.
3. **Do not measure when not worn.** Bangle.js checks movement and orientation, or temperature, before it lights the LED.
4. **Advertise fast only briefly.** In Onion-Ring's model, never slowing down cuts 5.3 days to 3.8.
5. **Ask for a long connection interval.** In the same model a phone connected all day costs 0.3 days at 50 ms and almost nothing at 1 s.
6. **Let the sensor FIFO collect.** Onion-Ring gains only about 1 µA from this on its chip.

**Budget check [inference].** For 14 mAh, 80 % usable and 7 days, the whole average is 14 × 0.8 / 168 h ≈ **67 µA**. That is below Onion-Ring's "endurance" case. Seven days therefore excludes continuous HR and probably long SpO2 periods. Our own numbers belong in `NF3-power-budget.md`.

## 6. What to reuse, ranked

Our repo is public and MIT. That sets the last column.

| # | Take | For | Licence handling |
|---|---|---|---|
| 1 | **`ATC_RTL_BLE_OEPL`**: build set-up, linker layout, DLPS callbacks, UART loader | Skeleton | **No licence. Ask the author, or write our own from the facts.** Do not copy files in |
| 2 | **Panko `pk_beats`, `pk_hr`, `pk_hrq`, `pk_hrv`, `pk_steps`, `pk_log`** and their tests | HR, HRV, steps, storage | Apache-2.0: copy, keep headers and licence text, mark changes. Fits an MIT repo as separate files |
| 3 | **RTL8762E SDK** (`rom_symbol_gcc.axf`, `bee3_sdk.a`, `gap_utils.a`, headers) | ROM BLE stack and power manager | **Never commit it.** A script checks a user-supplied copy by hash, as NX9 and dsxksss do |
| 4 | danbiocchi's docs, dsxksss's recovery notes, pwnring's failure record | Pins, power, brick rules | danbiocchi: CC BY 4.0, name the source. dsxksss: facts only. pwnring: MIT text, but not its vendor files |
| 5 | ST `lis3dh-pid` or `lis2dw12-pid` | Accelerometer | BSD-3-Clause: copy with notice |
| 6 | Espruino `hrm_vc31.c`, `stepcount.c` | Gain-loop design; 12.5 Hz step counter | MPL-2.0: allowed if those files stay MPL and changes to them stay public. Studying them is simpler |
| 7 | LuaRing's recovery ideas | Radio first, boot-loop breaker, service mode | Ideas only |
| 8 | HealthRing data, NeuroKit2 | Host tests | CC BY 4.0 data, do not commit; MIT |
| 9 | SiFli and Actions Vcare drivers | Understanding gain and wear logic | Vcare copyright: read, never copy |

**Keep out of the repo:** GPL/AGPL code (InfiniTime, `rtltool`, `ATC_RF03_Ring`, forgering, pyActigraphy, cmf-watch-utils), covdetbaba's code, Oxford's packages, vendor SDK files, stock firmware and Vcare libraries.

## 7. What nobody has done

No public example was found of any of these:

1. A from-scratch firmware that **boots** on a Realtek Colmi ring.
2. A return from custom firmware to stock on such a ring by a **custom** update service.
3. A power-loss-safe update on the RTL8762E ring layout (one app slot).
4. A published R09 pad map, or a bricked Realtek Colmi ring brought back by wire.
5. A full flash read-out of an R09 through MP mode.
6. A VC30Fx driver in source form, or a VC30Fx datasheet.
7. Zephyr on the RTL8762E.
8. A measured current profile of an R09, stock or modified. Battery figures found were models, or came from other devices.
9. Raw-signal HR or SpO2 on an R09 checked against a reference device with published numbers.

**Consequence [inference].** Items 1–4 are the project's main risk, not the algorithms. Before our own image goes on the only ring, we should have a second ring to lose or a proven wired path, and a first image whose only job is to start and accept the next update.

## 8. Searches that found nothing

- GitHub code search: `VC30FX` in C, `vc30f_driver`, `vc30s_driver`: 0 hits. `core30fx`: 3 hits, none with source.
- GitHub repo search: "RTL8762ESF", "RTL8762E zephyr", "bee3 rtl8762", "colmi R08 firmware", and Chinese queries for smart ring plus firmware or RTL8762E: 0 results. `dsxksss/smart-ring` surfaced only through web search, because its repo has no description. Similar unlabelled repos may exist.
- Web search in English and Chinese for an unbrick or SWD guide for an RTL8762ESF ring: none.
- Zephyr main tree: no RTL8762E board or SoC.

Not covered: Discord, Telegram, Baidu and other closed forums, videos, and patents.
