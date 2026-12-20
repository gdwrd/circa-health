# Colmi R09 (`RT09_V3.1`): hardware research

Research for ledger item R09-9, read 2026-12-19 / 2026-12-20. Nothing was sent to any ring.
Companion to `emu/R09.md` (firmware) and `emu/R09-optical.md` (optical chip); neither was edited.

Marks: **[file]** = seen in a file that was opened (the file is named), **[source]** = stated by a source (URL in
section 9), **[inference]** = a conclusion drawn here. Downloads are under `emu/sdk-ref/r09/` (23.3 MB in total) and
are listed with size and SHA-256 in section 9.

## 1. Short answer

**What the R09 is made of**

| Part | What it is | Mark |
|---|---|---|
| SoC | Realtek **RTL8762ESF** ("Bee3", Cortex-M0+, BLE 5.2), package marking `8762ESF / N71FDH2 / G005` | [file] FCC internal photo 5 |
| Crystal | 40.000 MHz, next to the SoC; no 32.768 kHz crystal visible | [file] same photo |
| Flash | inside the SoC package (MCM); 512 KB or 1 MB, not settled (section 3.1) | [inference] |
| Optical | Vcare **VC30F** family, I2C `0x33`, also drives the NTC | [file] VC30F datasheet + `emu/R09-optical.md` |
| Accelerometer | LIS3DH-register part at I2C `0x19` (driver file name `lis3dh_spi.c`); **not** the STK8321 | [file] `emu/R09.md` + [source] |
| Charger | **MPS MP2662** or a register-compatible copy, I2C `0x07` | [file] MP2662 datasheet matches `emu/R09.md` |
| Touch part | none found; the ESF variant has no capacitive-sense input | [file] RTL8762E datasheet + [inference] |
| Temperature | NTC thermistor fed by the VC30F `TEMPO` current output | [file] VC30F datasheet |
| Battery | curved Li-ion cell marked `155628 3.7V 14mAh` | [file] FCC internal photo 4 |
| Antenna | FPC, the bare tail of the flex board, gain -4.22 dBi | [file] FCC antenna spec + photos |
| Board | one flex strip about 60 mm long, potted inside the ring; 9 round gold pads | [file] FCC internal photos 2 and 3 |

**Recovery question.** A bad flash is recoverable by wire in principle, not a permanent brick: the RTL8762E boot ROM
cannot be overwritten and enters UART download mode when the LOG pin (`P0_3`) is held low at reset, whatever is in
flash. In practice nobody has published where those pins come out on the R09 board, the board is potted in epoxy,
and the public UART tool is proven only on the older RTL8762C, so today the only tested way back is the Bluetooth
update itself, which needs the flashed image to still advertise and run its update service. Details in section 4.

## 2. Comparison: R02 / RY02 / RT09

| | R02 (`R02_V3.0`) | RY02 (`RY02_V3.0`) | R09 (`RT09_V3.1`) |
|---|---|---|---|
| SoC | BlueX Micro RF03, Cortex-M0 [source: atc1441] | Realtek RTL8762, exact variant not read from a chip [file: `emu/R09.md`, same ROM UUID as RT09] | Realtek RTL8762ESF [file: FCC photo] |
| RAM / flash | 200 KB / 512 KB [source: atc1441] | 104 KB SRAM (RTL8762E family) [inference] | 104 KB SRAM, 272 KB ROM [file: datasheet]; flash 512 KB or 1 MB [inference] |
| Crystal | not looked up | not known | 40 MHz [file] |
| Optical | Vcare VC30F [source: atc1441] | chip at I2C `0x44` [file: `emu/R09.md`] | Vcare VC30F family at `0x33` [file] |
| Accelerometer | STK8321 [source: atc1441] | LIS3DH-style at `0x19` [file: `emu/R09.md`] | LIS3DH-style at `0x19` [file: `emu/R09.md`] |
| Charger | not known | `0x07`, MP2662 register traffic [file: `emu/R09.md` + datasheet] | `0x07`, MP2662 register traffic [file] |
| Temperature | none | none | NTC on the VC30F `TEMPO` pin [file] |
| Battery | not looked up | not known | 14 mAh, 3.7 V [file: FCC photo] |
| Firmware image | BlueX format | QRing wrapper `0x81BDC3E5` + Realtek image header | same wrapper, unsigned, SHA-256 checked [file: both builds] |
| Wired access known | yes: SWD on pads `P00`/`P01` after scraping epoxy [source: atc1441] | no | no pad map published [source: sseed-presence] |
| Custom firmware flashed by someone | yes (atc1441) | see `NEXTSTEPS.md` (not checked here) | yes, over Bluetooth, and rolled back [source: sseed-presence] |
| FCC filing | not looked up | not looked up | 2AOM3-R09RING, granted 2024-11-18 [file] |

## 3. The parts

### 3.1 SoC and flash

- **Marking** `8762ESF`, `N71FDH2`, `G005`, read from FCC internal photo 5 (page 3 of
  `fcc/Internal-photos-7831028.pdf`). The same photo shows a metal-can crystal marked `40.000 MHz` beside the
  chip. [file] This settles the chip: `emu/R09.md` had "RTL8762E" from the firmware only.
- **Package.** The photo shows a QFN with at least 5 pads on each visible side. Realtek's own datasheet for the
  sibling part mentions "RTL8762ESF-CG QFN24" twice. [file: `realtek/mt-system-fgtq9q.pdf`, pin table] So the R09
  chip is a 24-pin QFN with fewer I/O than the 40-pin EMF. [inference]
- **Family figures** from the RTL8762EMF-VS-CG preliminary datasheet, Rev 0.91, 6 Jan 2023 [file: same PDF]:
  Cortex-M0+ at up to 40 MHz, 104 kB SRAM, 272 kB ROM, 64 bytes of eFuse, flash controller with 8 kB cache,
  2 × I2C, 2 × UART, 8 timers, 10-bit ADC, SWD, TX power up to +7.5 dBm, 40 MHz crystal, internal 32 kHz RC
  oscillator able to keep a BLE link. The R09 board shows no 32 kHz crystal, so it runs on the internal RC. [inference]
- **What the ESF lacks** [file: same PDF]: "RTL8762ESF-CG can't support" the capacitive-sensor feature, and the
  QFN24 has no analog microphone pins.
- **Flash size is not settled.** The EMF datasheet says "internal MCM with 8Mb Flash" (1 MB). [file] No public
  document gives the ESF's size. The firmware's own layout ends at `0x87D000` (OTA slot `0x84E000`+`0x24000`, FTL
  at `0x872000`..`0x87D000`), which fits in 512 KB (`0x800000`..`0x880000`). [source: sseed-presence bank-map note]
  So: at least 512 KB, possibly 1 MB. [inference]
- **Pins named by the datasheet** (EMF 40-pin numbering; the ESF pin numbers are not public) [file]:

  | Function | Pad | Note |
  |---|---|---|
  | LOG UART TX | `P0_3` | "Power on trap: pull-up for normal operation, pull-down to bypass executing program code in flash"; internal pull-up |
  | SWDIO / SWDCLK | `P1_0` / `P1_1` | default function after reset |
  | HCI UART TX / RX | `P3_0` / `P3_1` | default pads of the download UART |
  | Reset | `HW_RST_N` | active low |

- **Emulator:** CPU clock 40 MHz; ROM 272 kB at `0x0`, flash mapped at `0x800000` for at least `0x80000` bytes;
  RTC and sleep timing come from a 32 kHz RC oscillator (the real one drifts by percent, the firmware calibrates it
  against the 40 MHz crystal); writes to the LOG UART on `P0_3` are the firmware's debug text and are worth
  capturing as a trace sink.

### 3.2 Optical sensor: Vcare VC30F family

Datasheet `vcare/VC30F-datasheet-v1.0.3-lcsc.pdf` (Chengdu Vcare, V1.0.3) [file]:

- I2C slave, 7-bit address **`0x33`**, bus up to 1 MHz. This matches the address the firmware uses
  (`emu/R09-optical.md`). [file]
- Green LED for heart rate, red and infrared for SpO2; 3 physical and 2 logical channels; 128-byte FIFO;
  automatic LED dimming; automatic wear detection; a temperature-measurement function.
- Package: 12-pin OLGA, 2.3 × 2.5 × 0.6 mm. Pins: `EDP` (live-body detect), `VDDIO`, `TEMPO`, `INT`, `GND`,
  `SCL`, `SDA`, `VDD`, `NC`, `GLED`, `RLED`, `ILED`.
- **The datasheet has no register map.** Vcare gives the map only inside its driver library. No public copy of
  a `vc30fx` driver was found (GitHub code search; the hits were this project, sseed-presence and unrelated
  repos). The register map in `emu/R09-optical.md`, taken from the firmware, stays the only one. [file + inference]
- The older VC31B (`vcare/VC31B-datasheet-espruino.pdf`, `vcare/VC31B-guide-espruino-forum.pdf`) does publish
  registers, but it is a different chip (address and ID differ); useful only as a guide to Vcare's naming. [file]
- On the board (FCC internal photo 3): a square optical part with a window in the middle of the strip and a
  light-coloured LED package on each side of it. [file] The user manual labels them "heart rate green light" and
  "blood oxygen red light". [file: `fcc/User-manual-7831038.pdf`]
- **Emulator:** nothing new for heart rate. The 1 MHz bus limit and the 128-byte FIFO size are now confirmed from the
  datasheet rather than inferred from the driver.

### 3.3 Accelerometer

- The firmware talks to I2C `0x19` with LIS3DH registers (`0x20 = 0x37`, click registers `0x38..0x3C`), and knows two
  other addresses, `0x1F` and `0x20`, that it does not use. [file: `emu/R09.md`]
- The firmware contains the driver file name `lis3dh_spi.c`. [source: sseed-presence Ghidra note] The name says SPI
  but the bus is I2C; the file name is inherited. [inference]
- **The STK8321 is not the R09's accelerometer.** The STK8321 answers only at `0x0F` or `0x1F` (ADDSEL pin).
  [source: STK8321 datasheet, search result] `0x1F` is one of the two unused alternatives, so the firmware supports
  an STK8321 board variant but this build's active path is the LIS3DH one at `0x19`. [inference] The STK8321 claim
  in sseed-presence's notes was copied from atc1441's README, which describes the BlueX R02. [inference]
- Which chip actually answers at `0x19` is not known: ST LIS3DH / LIS2DH12 (`WHO_AM_I` = `0x33`) or a Chinese
  register copy such as the Silan SC7A20 (`WHO_AM_I` = `0x11`). The FCC photo does not resolve the marking. [inference]
- **Emulator:** keep the LIS3DH model at `0x19`; `0x1F` and `0x20` must not acknowledge.

### 3.4 Charger: MP2662 register map at I2C `0x07`

`emu/R09.md` records a charger at `0x07` whose register `0x0A` carries ID bits `0xE0`. The MPS MP2662 datasheet
(`charger/MP2662-zlgmcu.pdf`, Rev 1.01) states "IC Address: 07H" and "REG 0AH (Default: 1110 0000)", where bits 7..5
are the address field (`111` = `07H`). [file] The match is exact, so the part is an MP2662 or a pin- and
register-compatible copy (for example ETA4662; not checked). [inference]

MP2662: 500 mA single-cell linear charger with power path, 1 mA termination, shipping mode (battery leakage
under 1 µA), 9-pin WCSP 1.75 × 1.75 mm. [file]

| Reg | Name | Default | Emulator-relevant bits |
|---|---|---|---|
| `0x00` | Input source control | `0x9F` | input current / voltage limit |
| `0x01` | Power-on configuration | `0xAC` | register reset, watchdog reset, charge enable |
| `0x02` | Charge current | `0x0F` | |
| `0x03` | Discharge / termination current | `0x91` | |
| `0x04` | Charge voltage | `0xA3` | |
| `0x05` | Termination / timer | `0x3A` | watchdog, safety timer |
| `0x06` | Miscellaneous | `0xC0` | shipping mode (FET off) and its delay |
| `0x07` | System voltage regulation | `0x39` | |
| `0x08` | System status, read-only | `0x40` | 7 watchdog fault; 6..5 revision = `10` (MP2662); **4..3 charge state** `00` not charging, `01` pre-charge, `10` charging, `11` done; 2 PPM; **1 power good** (charger attached); 0 thermal regulation |
| `0x09` | Fault, read-only | `0x00` | 5 input fault, 4 thermal shutdown, 3 battery OVP, 2 safety timer, 1..0 NTC hot / cold |
| `0x0A` | Address | `0xE0` | 7..5 = `111` |

**Emulator:** replace the RY02 guesses with these defaults. "On the charger" is `0x08` bit 1 = 1 with bits 4..3 =
`10` (charging) or `11` (full); "off the charger" is `0x08` = `0x40`. The battery voltage itself is not in this
chip: the firmware reads it with the SoC's ADC (raw counts about 2000..4095, or about 3000..4200 after conversion
to mV). [source: sseed-presence raw-battery note]

### 3.5 Touch part

- The firmware strings `CAP_Touch` and `RT08_TP_FILE_0x1FD4_250106_01` are in the image. [file: `emu/R09.md`]
- The RTL8762ESF has no capacitive-sense input. [file: datasheet] The component side of the board shows no
  separate touch controller that can be told apart from the other small ICs, and nothing on the outside of the ring
  is a touch surface. [file: FCC photos, low resolution]
- `RT08_TP_FILE_…` reads as a touch-controller configuration blob for another model (`RT08`), version `0x1FD4`,
  dated 2025-01-06, linked into a shared code base. [inference] No search engine returns that string or any
  description of it. The Colmi R12 does have a touch surface. [source: sseed-presence scope note]
- The R09's "gestures" (Gadgetbridge wording) therefore come from the accelerometer's click detection and are sent
  through the firmware's HID service. [inference; sseed-presence locates a HID path at `0x8448BC`]
- **Emulator:** keep "no touch part". If the firmware ever probes a touch address, it should get no acknowledge.

### 3.6 NTC (skin temperature)

- The VC30F has a `TEMPO` pin (pin 3): a programmable constant-current output in four ranges, 4 / 8 / 16 / 32 µA,
  meant to drive an external NTC to ground; the reference circuit shows a 10 kΩ part with a 2.2 nF capacitor. The
  chip measures the voltage on that pin. [file: VC30F datasheet]
- This confirms the path `emu/R09-optical.md` found in the firmware (temperature read through the optical chip,
  10 kΩ NTC with B = 3380). There is no separate temperature IC to model. [file + inference]
- **Emulator:** the NTC reading is `current × R(T)` digitised by the VC30F. With R25 = 10 kΩ and B = 3380 the
  resistance is about 6.5 kΩ at 35 °C and 5.5 kΩ at 40 °C. Which current range the firmware selects, the ADC full
  scale and the factory calibration words are not in the datasheet; the made-up calibration stays until a real
  ring's values are read (section 8).

### 3.7 Battery

- FCC internal photo 4: a curved silver cell, about 20 mm long, printed `155628 3.7V 14mAh`. [file] By the usual
  naming that is 1.5 mm thick, 5.6 mm wide, 28 mm along the curve. [inference]
- The test report gives the supply as "DC 3.7V from battery or DC 5V from adapter". [file: `fcc/Test-report-7831022.pdf`]
- 14 mAh is smaller than the figures in shop listings. Treat listings as marketing. [inference]
- **Emulator:** battery percentage should follow a single Li-ion cell between about 3.0 V and 4.2 V.

### 3.8 Antenna and radio

- Antenna specification from Shenzhen Huaxunshitong, customer "Yawei", project name **"R02"**, type FPC, band BT,
  dated 2024-01-23. [file: `fcc/Antenna-Specification-7831018.pdf`] The same antenna document serves the whole ring
  family. [inference]
- Gain -4.22 dBi; maximum peak conducted power -2.31 / -1.89 / -2.47 dBm at 2402 / 2440 / 2480 MHz; BLE 1M only
  in the report, 40 channels, GFSK. [file: `fcc/Test-report-part-15-247-BLE-7831021.pdf`]
- In the photos the antenna is the bare end of the flex strip beyond the SoC (labelled "BT Antenna"). [file]
- **Emulator:** nothing.

### 3.9 Board and pads

From the five photos in `fcc/Internal-photos-7831028.pdf` [file]:

| Photo | Page | What it shows |
|---|---|---|
| 1 | 1 top | The ring shell (a closed band) and, removed from it, the flex board still curved into a three-quarter circle with parts along the inside. The potting has been removed. |
| 2 | 1 bottom | The flex strip laid flat, back side up, labelled "BT Antenna" at the plain end. Round gold pads: **three in a triangle at one end, two more near the middle**. A light rectangular patch and a white blob of glue near the pad end. |
| 3 | 2 top | The strip, component side up, about 60 mm long and 5 mm wide. From the pad end: two white rectangular pads at the very end (battery tabs [inference]); a small dark QFN; a round part about 3 mm across with concentric rings (not identified); a light LED package; the square optical sensor; a second LED package; small ICs and passives; **four round gold pads in a row along one edge under the LED / sensor group**; a large dark QFN (the SoC) with the crystal beside it; then the bare antenna tail. |
| 4 | 2 bottom | The battery, `155628 3.7V 14mAh`. |
| 5 | 3 | Close-up of the SoC marking `8762ESF N71FDH2 G005`, the `40.000 MHz` crystal, and passives around them. |

- So the board carries **nine round gold pads** (4 on the component side, 5 on the back). The charging contacts
  must be among them (the ring charges through a magnetic port, per the user manual); the rest are factory test
  points. [inference] Which pad is which signal cannot be read from the photos, and no document says.
- There is no schematic, block diagram or operational description among the public exhibits. [file: the exhibit
  list on fccid.io, as read]
- Other exhibits, opened and read:

  | Exhibit | File | Content |
  |---|---|---|
  | External photos | `fcc/External-photos-7831023.pdf` | 4 pages, 8 photos: the package contents (three rings, a charging case, two cables) and single views of a black ring from each side against a ruler |
  | Test setup photos | `fcc/Test-setup-Photos-7831037.pdf` | 2 pages: anechoic chamber and a wooden bench with the EUT and a mains strip |
  | User manual | `fcc/User-manual-7831038.pdf` | 2 pages, EN / FR / ZH / DE quick guide: "put the ring into the charging compartment and you can turn it on", magnetic charging port, sensor diagram, QRing app |
  | Antenna specification | `fcc/Antenna-Specification-7831018.pdf` | 4 pages, see 3.8 |
  | Label, label location | `fcc/Label-7831026.pdf`, `fcc/Label-location-7831027.pdf` | 1 page each, byte-identical files: the FCC ID label artwork and where it is printed |
  | RF exposure | `fcc/RF-Exposure-7831034.pdf` | 1 page, SAR exemption calculation from the output power |
  | Test report (BLE data) | `fcc/Test-report-part-15-247-BLE-7831021.pdf` | 22 pages of conducted measurements |
  | Test report | `fcc/Test-report-7831022.pdf` | 39 pages; report CTL2410143041-WF; applicant ShenZhen YaWell intelligent Technology; product "Smart Ring", model R09; sample received 2024-10-31, tested to 2024-11-04, issued 2024-11-06 |

## 4. Wired access and recovery

**What the chip offers** [file: RTL8762EMF datasheet unless marked]

1. **ROM download mode.** With `P0_3` (LOG) low at reset the ROM does not run the code in flash and waits on the
   UART. This is Realtek's factory programming route ("MP mode") and it does not depend on anything in flash, so a
   bad application image cannot disable it. [file + inference]
2. **SWD** on `P1_0` / `P1_1` by default. The application can re-use those pads as GPIO, and a configuration
   setting can turn SWD off. [inference from the pin table; the R09's setting is not known]
3. **eFuse** (64 bytes) can hold lock settings. A normal firmware update cannot burn it. [source: sseed-presence
   recovery note] The only ways to lose routes 1 and 2 for good are running Realtek's eFuse commands or physical damage.

**Tools**

- `rtltool` (github.com/wuwbobo2021/rtltool, a fork of cyber-murmel's): Python UART programmer for the RTL8762C.
  It asserts DTR = LOG low and RTS = reset, uploads a RAM stub taken from Realtek's "MP Tool Kit", then offers
  `read_mac`, `read_flash`, `erase_flash`, `write_flash`, `verify_flash`. [source: sseed-presence recovery note,
  which read the tool's code]
- The stub it ships is for the RTL8762C ("Bee2"). The RTL8762E is "Bee3"; whether the C stub or the ROM protocol
  alone works on an E is untested. Realtek's Bee3 MP Tool is behind a login on realmcu.com. [source: same note]
- SWD with any CMSIS-DAP / ST-Link probe can halt the core and read the flash through its memory map at
  `0x800000`. No public flash-writing algorithm for the RTL8762E exists, so SWD is a way to dump, not to restore.
  [source: same note; inference]

**What the R09 exposes**

- Nine round gold pads (section 3.9). No public document, photo or project maps any of them to LOG, reset, UART or
  SWD. [file: FCC photos; source: sseed-presence, "no R09 SWD/UART pad map exists anywhere"]
- The board is potted in epoxy inside the ring; reaching the pads means destroying the potting, and usually the
  ring's finish. [source: Colmi wording quoted by sseed-presence; file: FCC photo 1 shows the board out of the shell]
- The atc1441 scrape-and-solder method and pad names (`P00`, `P01`) are for the BlueX R02 and do not transfer.
  [source: atc1441 README]

**The Bluetooth route, which is the one that has been used** [source: sseed-presence notes unless marked]

- The image is not signed: the RSA key field is all zero, and the only gates are a SHA-256 over three ranges of the
  file at offset `0x1C4`, a "not ready" flag at `0x52`, and the wrapper's byte sum at `0x0C`. [file: recomputed here
  for both `RT09_3.10.21_251107.bin` and `RT09_3.10.22_260420.bin`; SHA, byte sum and payload length all match,
  flags `0x0981`, RSA field zero]
- Every update is written to one fixed slot at `0x84E000` (up to `0x24000` bytes) while the running image at
  about `0x824CAC` is untouched; the ROM / boot code then moves it into place at the next boot. An image that fails
  the transfer checks is never activated.
- **This is not two bootable copies.** The running image has one link address, so an accepted image replaces the
  old one. An image that passes the checks but then fails to advertise or to run the update service leaves no way
  back over Bluetooth. sseed-presence's notes call the scheme "dual-bank" in one place and "copy-based" in another;
  the second is the careful reading, and it is still unproven without a ROM dump. [inference]
- Track record: sseed-presence flashed a modified image on a worn R09 on 2026-09-26 / 27 (135 of 135 blocks), the
  ring kept working, and on 2026-10-07 they flashed stock `RT09_3.10.21_251107` back over it. Their ring had shipped
  with 3.10.22, so **the ring accepts an older build**: there is no downgrade block. Settings reset to defaults
  after each flash (periodic temperature measurement turned itself off).
- They could not flash from Linux / BlueZ (notification subscribe failed with ATT error `0x0E`); Windows worked.

**Risk of a first flash, in order**

1. Image accepted, boots, but Bluetooth or the update service is broken: ring lost unless opened. This is the case
   the emulator gate exists for; the emulated update must end with the patched image advertising and accepting a
   second update.
2. Image rejected during transfer: nothing happens.
3. Power loss during the boot-time copy: outcome unknown (depends on the ROM / boot code, not dumped).

## 5. Firmware builds

| Build | Hardware string | Size | SHA-256 | Where | Mark |
|---|---|---|---|---|---|
| `RT09_3.10.22_260420` | `RT09_V3.1` | 137,660 | `5e85bb1a2fc0c4d2f25dd7ef8927bf00b17d15c78b60851f0183fe0aa4d71d2e` | `emu/firmware/RT09_3.10.22_260420/` (already present) | [file] |
| `RT09_3.10.21_251107` | `RT09_V3.1` | 137,492 | `ac833c69852ccfeae7b4f4ae18b664d26a036f96ecc23e6111f78b88b11c23f2` | **fetched now** to `emu/firmware/RT09_3.10.21_251107/` | [file] |
| `RY09_3.10.21_251107` | not known | | | named in atc1441 issue 42 | [source] |
| `RT09_3.10.16…` | | | | Gadgetbridge discussion, date suffix unknown | [source: `emu/R09.md`] |

- Download URL pattern: `http://api2.qcwxkjvip.com/download/ota/<hardware>/<build>.bin`. [source: atc1441
  `Firmware_URLs.txt`] One request was made in this research:
  `http://api2.qcwxkjvip.com/download/ota/RT09_V3.1/RT09_3.10.21_251107.bin` → HTTP 200, 137,492 bytes. The hash
  equals the one sseed-presence published for the same file. [file + source]
- The vendor's update query at `http://api2.qcwxkjvip.com/qcwx/` offered 3.10.21_251107 (uploaded 2026-04-01) as the
  latest, and answered "no update" (code 60001) to a ring reporting 3.10.22_260420. [source: sseed-presence
  firmware-pull note] So 3.10.22_260420 is a factory build that the update service does not push, and nothing newer
  is known. [inference]
- No changelog exists in any language searched. The two builds differ by 168 bytes in length; a diff is now
  possible locally and was not done here.
- 3.10.21 is the build with a real-world flash-and-restore record (section 4), so it is the natural second test
  image for the emulator. [inference]

## 6. Open projects and protocol findings

| Project | What it has for the R09 | Mark |
|---|---|---|
| **JohnnySn0w/sseed-presence-public** | The only public R09 custom-firmware work. Notes on the update format, the SHA scheme, the flash map, the flash and rollback, raw PPG and battery hooks, the big-data commands; Python tools (`r09_dfu_flash.py`, builders, probes). 62 files copied to `sdk-ref/r09/sseed-presence/` at commit `97e3f5261d3b8557df76e19ce42b0788ac3177c9`. Not executed. | [file] |
| atc1441/ATC_RF03_Ring | R02 (BlueX) custom firmware, the vendor URL list, issues 42 and 43 with Realtek build names. No R09 hardware. | [source] |
| atc1441/ATC_RTL_BLE_OEPL | An RTL8762E SDK tree (already in `sdk-ref/8762e`). | [source: `emu/R09.md`] |
| GeFengthe/RTL8762 | Mirror of a Realtek RTL8762 SDK; sseed-presence took the SHA scheme from its `silent_dfu_flash.c`. Not downloaded (about 68 MB, over the budget). | [source] |
| wuwbobo2021/rtltool | UART programmer, section 4. Not downloaded. | [source] |
| Nosh118 (colmi ring tools) | Described the update protocol and the activation recipe for the RT02R; sseed-presence builds on it. Repository not opened here. | [source: sseed-presence deep-dive note] |
| Gadgetbridge | Supports the R09 as a Yawell ring; "temperature measurements and gestures". | [source: `emu/R09.md`] |
| roshanis/Vilya, marconeri70/my-heart-monitor, waldonaldo/colmi-ring | Bluetooth clients; build strings only. | [source: `emu/R09.md`] |
| PulseLoop (iOS) | Names RTL8762 for this ring class and VC30F for R10 / R12. | [source: `emu/R09.md`] |

Findings in sseed-presence's notes that matter here [source; addresses are for build 3.10.21 unless they say 3.10.22]:

- Update service `de5bf728…`, write `de5bf72a`, notify `de5bf729`; frames start `0xBC`, CRC16-MODBUS; start / init
  (type `0x04`, whole-file length, CRC16, byte sum) / 1024-byte data blocks in 240-byte writes / check / end.
- Flash map: configuration at `0x800000` (the Bluetooth address is stored there), running image near `0x824CAC`,
  update slot `0x84E000`, FTL `0x872000`..`0x87D000` (bond keys, calibration, the "update written" flag).
- The firmware's safe flash reader and the ROM calls it uses are named with addresses in the bank-map note; a
  custom image can read the update slot but cannot dump the image it replaced.
- Their note calls the core "M4F" in one place. It is a Cortex-M0+. [file: datasheet]
- Their notes carry the STK8321 as the R09's accelerometer. It is not (section 3.3).

## 7. What this changes in the emulator

Most important first.

1. **Charger = MP2662.** Give the `0x07` model the register table of section 3.4: defaults, read-only `0x08` /
   `0x09`, `0x0A` = `0xE0`, revision bits `10` in `0x08`. Drive "on charger / charging / full" from `0x08` bits 1 and
   4..3. This replaces the RY02 guesses and should fix the battery / charging status that `emu/R09.md` lists as open.
2. **The emulated update must model one slot plus a copy**, and the pass condition for any patch is "the new image
   advertises and accepts another update", because that is the only recovery the real ring has (section 4).
3. **Run the same emulator checks on `RT09_3.10.21_251107`.** It is the proven rollback image; if the emulator
   boots and updates it, a first flash on the ring can be "patched 3.10.22, with stock 3.10.21 as the way back".
4. **Flash window:** map at least `0x800000`..`0x880000`; keep the FTL region `0x872000`..`0x87D000` writable and
   persistent; do not assume more than 512 KB exists.
5. **Battery:** one Li-ion cell, 14 mAh, read through the SoC ADC; feed the ADC a value that converts to 3.0..4.2 V.
6. **NTC:** keep the model in `emu/R09-optical.md`; the physical side is a 10 kΩ NTC driven with 4 / 8 / 16 / 32 µA.
   The calibration remains invented until read from a ring.
7. **Accelerometer:** keep LIS3DH at `0x19`; make `0x1F` (STK8321 variant) and `0x20` not acknowledge.
8. **Touch:** keep absent. The SoC variant cannot do capacitive sensing.
9. **Clocks:** 40 MHz core, 32 kHz internal RC for sleep and RTC. Capture `P0_3` UART output as a log.
10. **Optical bus:** `0x33`, up to 1 MHz, 128-byte FIFO: no change, now confirmed by the datasheet.

## 8. Open questions only the real ring can answer

| Question | What would settle it |
|---|---|
| Which gold pad is LOG, reset, UART TX / RX, SWDIO, SWDCLK, charge + / - | A sharp photo of both sides of an opened (sacrificial) R09 board, then continuity from each pad to the SoC pins; or a logic analyser on the pads at power-on (LOG prints boot text) |
| Flash size, 512 KB or 1 MB | A read of the flash ID through the ROM UART, or a patched image that reads `0x880000`..`0x8FFFFF` and reports whether it mirrors or holds `0xFF` |
| Does the RTL8762C stub in `rtltool` drive the RTL8762E | One attempt on an opened ring (`read_mac`) |
| Is the update one slot plus copy, and what happens on power loss during it | A ROM dump (272 kB at `0x0`, readable from a patched image through plain memory reads if the ROM is not read-protected) |
| Which chip answers at `0x19` | A patched image that returns register `0x0F` (`0x33` = ST, `0x11` = SC7A20) |
| Charger really an MP2662, and its live settings | A patched image that returns registers `0x00`..`0x0A` of device `0x07` on and off the charger |
| NTC current range, ADC scale, factory calibration words | A patched image that returns the optical chip's temperature registers and the calibration bytes from the FTL |
| Is SWD left enabled | A probe on the SWD pads of an opened ring |
| What is the round 3 mm part on the board | The same photo as row 1 |
| What changed between 3.10.21 and 3.10.22 | No ring needed: a local diff of the two files |

## 9. Sources

All read 2026-12-19 / 2026-12-20.

**FCC filing 2AOM3-R09RING** (grantee ShenZhen YaWell intelligent Technology, granted 2024-11-18)

- Index: https://fccid.io/2AOM3-R09RING . Mirrors https://fcc.report/FCC-ID/2AOM3-R09RING and
  https://device.report/shenzhen-yawell-intelligent-technology/r09ring .
- Direct exhibit URLs (`https://fccid.io/2AOM3-R09RING/<type>/<name>-<id>.pdf`, `https://fcc.report/…/<id>.pdf`,
  `https://apps.fcc.gov/eas/GetApplicationAttachment.html?id=<id>`) all answered 403 or a bot check to a script.
  What worked: Wayback Machine copies
  (`https://web.archive.org/web/20250110045958id_/https://fccid.io/2AOM3-R09RING/External-Photos/External-photos-7831023.pdf`,
  `…/20250110133053id_/https://fccid.io/2AOM3-R09RING/Label/Label-location-7831027.pdf`,
  `…/20250109120141id_/https://fcc.report/FCC-ID/2AOM3-R09RING/7831022.pdf`), and for the rest
  `https://fccid.io/png.php?id=<id>&page=1`, which redirects to `https://fccid.io/m/<hash>.png`; the same path with
  `.txt` returns the original PDF.

**Datasheets**

- VC30F: https://atta.szlcsc.com/upload/public/pdf/source/20230801/244778E513C3486333E0411205047030.pdf
- VC31B: https://www.espruino.com/datasheets/VC31B.pdf ,
  https://espruino.com/forumattachments/f35a4d29e5f1ab54ca362d87705c23b1ec1da59f.pdf
- RTL8762EMF-VS-CG Rev 0.91: https://mt-system.ru/upload/iblock/166/fgtq9qp6kdwfaxnqw6uwab4btu5szasg.pdf
- Realtek Bluetooth solutions / RTL8762D board (background only):
  https://mt-system.ru/upload/iblock/665/jnvnhhalarpb289fe7nogjlfyn3sg1xz.pdf
- RTL8762E module by Unisem (background only): https://robu.in/wp-content/uploads/2024/04/USE_8762E-BLE-DATASHEET.pdf
- MP2662 Rev 1.01: https://www.zlgmcu.com/data/upload/file/ppowermanage/MP2662-sjsc.pdf
- STK8321 (address only, from the search result, file not downloaded): https://cdn.hackaday.io/files/1822057795458720/STK8321.pdf
- Fetched, found to be the RTL8762CMF, deleted: https://atta.szlcsc.com/upload/public/pdf/source/20220629/8E169BC160ECC7EEB6325861462CCB80.pdf

**Projects**

- https://github.com/JohnnySn0w/sseed-presence-public (commit `97e3f5261d3b8557df76e19ce42b0788ac3177c9`)
- https://github.com/atc1441/ATC_RF03_Ring , issues 42 and 43
- https://github.com/wuwbobo2021/rtltool , https://github.com/GeFengthe/RTL8762 (named by sseed-presence; not opened)
- https://gadgetbridge.org/gadgets/rings/yawell/
- https://hackaday.com/2024/06/16/new-part-day-a-hackable-smart-ring , https://tedium.co/2024/11/08/colmi-r02-hacker-ring-review/ (R02 only)

**Firmware**

- http://api2.qcwxkjvip.com/download/ota/RT09_V3.1/RT09_3.10.21_251107.bin (one request, HTTP 200)

**Not found or not opened**

- No R09 teardown, in English, Chinese, Russian, Ukrainian, German, Italian or Spanish. The FCC photos are the only
  pictures of the board.
- No schematic, no pad map, no RTL8762ESF-specific datasheet (pinout, flash size).
- No Vcare `vc30fx` driver source and no VC30F register map.
- No changelog for any RT09 build; no build newer than 3.10.22_260420.
- Nothing on `RT08_TP_FILE` or `CAP_Touch`.
- Realtek's Bee3 MP Tool and RTL8762E SDK documents on realmcu.com need an account; not attempted.
- http://tingo.homedns.org/gadgets/colmi_r09/ timed out earlier (`emu/R09.md`) and was not retried.
- The QRing APK was not decompiled.

**Downloads** (all under `emu/sdk-ref/r09/`; untrusted, never executed)

| File | Bytes | SHA-256 |
|---|---|---|
| `fcc/Internal-photos-7831028.pdf` | 1,029,586 | `3c4a9e7a2e47ed4dce2839296fb0937a6fff13646029bfc813847757248a847a` |
| `fcc/External-photos-7831023.pdf` | 1,088,296 | `1d9c37ad0fbe6a8bb8202f260af3f1d8c3d86dac92a9bc2e369cbf9e87e57b36` |
| `fcc/Test-setup-Photos-7831037.pdf` | 386,691 | `3339c2a119af6df91367eba91182f847ea1ce26f8d875382007c90c5f8b06419` |
| `fcc/User-manual-7831038.pdf` | 2,286,762 | `faba3b0436fea87764c97316ed4f711ca178e7926126bee806b69a36c6db9a2b` |
| `fcc/Antenna-Specification-7831018.pdf` | 365,375 | `60ebc2d1106d7390e150162129b3be5313fe44ff4a0ed1bef3c6fe2119fa3a50` |
| `fcc/Label-7831026.pdf` | 319,008 | `71e83d5406573fdbea54eaaa7e6b97757ec0884b5b180d03bc47b6a61eab72da` |
| `fcc/Label-location-7831027.pdf` | 319,008 | `71e83d5406573fdbea54eaaa7e6b97757ec0884b5b180d03bc47b6a61eab72da` |
| `fcc/RF-Exposure-7831034.pdf` | 162,725 | `cf12aab1319c4fa4e3f42818817068c8b461010f781060457b8fee01764bd995` |
| `fcc/Test-report-part-15-247-BLE-7831021.pdf` | 1,522,915 | `bc4bec37221ecac437ff8ff2c1849694b77784a3360f04a3d4327d37b5a7ef5c` |
| `fcc/Test-report-7831022.pdf` | 5,018,386 | `f64a7ce3915e7f4677650946c65cbc1f54dc0007d8479021f5519591c0885e7e` |
| `vcare/VC30F-datasheet-v1.0.3-lcsc.pdf` | 1,444,047 | `5e181eea1ac6cb303aac273ec9f1f3a1d8de5ff1c988a079110fec10242b0826` |
| `vcare/VC31B-datasheet-espruino.pdf` | 665,443 | `ed4bc1d85fa0bd161f0338b694f472cac687a375e23630315c431881c3723d34` |
| `vcare/VC31B-guide-espruino-forum.pdf` | 991,124 | `429a8de4926bf1fac9df3a6920048e2b029d963980fcf9c26f3456fdd3e1b88f` |
| `realtek/mt-system-fgtq9q.pdf` (RTL8762EMF datasheet) | 3,211,030 | `abf06f4e37b952499a9c2d0210b7434bfb2d06d51e88ef1bfd8f0fda044c73df` |
| `realtek/mt-system-jnvnhh.pdf` | 2,536,020 | `01511843129585404c8d942c8cf5f15bab325bc8619109ffba13d8792d404256` |
| `realtek/robu-USE_8762E-BLE-DATASHEET.pdf` | 599,062 | `1aa21e458be0024f686dd49dff3cf9e91fe6d075330b49c333c9db78ee9ed31f` |
| `charger/MP2662-zlgmcu.pdf` | 873,344 | `b126a83ca6ea90c150360497cb742c15b2ddc9c90a8c1cb077183ef94864ea36` |

`sseed-presence/`: 62 text files from the repository above. Local names flatten the repository path
(`notes_X.md` = `notes/X.md`, `tools_colmi_X` = `tools/colmi/X`, `tools_X` = `tools/X`); the URL of each is
`https://raw.githubusercontent.com/JohnnySn0w/sseed-presence-public/97e3f5261d3b8557df76e19ce42b0788ac3177c9/<path>`.

| File | Bytes | SHA-256 |
|---|---|---|
| `sseed-presence/notes_2026-09-13-smart-rings-cfw-scope.md` | 18897 | `3d7cfcc0dea3b2afb46b5147a0a2d50e9d5b19a74d0affc6b7ad5e8842ead769` |
| `sseed-presence/notes_2026-09-14-colmi-ppg-vs-reported-hrv-tip.md` | 11140 | `a5f22a42d47057705b7fd71d36f0f5641c3076a85f49346c04c59ff891179a05` |
| `sseed-presence/notes_2026-09-21-colmi-r09-realtek-ota.md` | 8100 | `db5510615e98596cc4e4467497a7b1357ce3a64d3ce2fb9c79e5b844ca1b847a` |
| `sseed-presence/notes_2026-09-22-r09-ble-capture-playbook.md` | 4350 | `59fafc76a87e226824947e2fe7fffc8c0bbe52005ecf6c4ba5afbe9807d2b935` |
| `sseed-presence/notes_2026-09-22-r09-chip-ota-re-findings.md` | 6561 | `5ca976ff9861dc3c6aba6ed607498e3c38bfe25b86d94812d6703269bb89e8e1` |
| `sseed-presence/notes_2026-09-22-r09-dfu-ota-nosh118-deepdive.md` | 7336 | `9c228d4b4d9483b76bea7e0359d1c314640da065d734d6b3cdaa84d406fd812f` |
| `sseed-presence/notes_2026-09-22-r09-ha-biosignal-readout.md` | 3131 | `e41ed0b09f2d544757620e7f42f618f68944c69a551c5e2949ab9d46fffdc813` |
| `sseed-presence/notes_2026-09-22-r09-internals-ble-recon.md` | 5311 | `6ad04a151c0232d619dd11fe0db15eeca17d730589ff947dbb19fb6e6879fd64` |
| `sseed-presence/notes_2026-09-22-r09-recovery-game-plan.md` | 8388 | `4ac37f477cb8c86baef375d52e5c9d2ee01889aa915022ae051d19cac2427ee9` |
| `sseed-presence/notes_2026-09-22-r09-recovery-net-recon.md` | 21168 | `f47496c767770598f3d03d8f36fdf08cfd93b4e5f9c8f00a93f223bc9af51eb3` |
| `sseed-presence/notes_2026-09-22-r09-sha-cracked-custom-image-recipe.md` | 6314 | `190c64e318328d0da8e12473deef51b29d39fb784a3798035c304c05f625036e` |
| `sseed-presence/notes_2026-09-22-r09-stock-firmware-pull.md` | 4310 | `cc0260fca02933cf0ce5bd7dc1c69df2623bd6947b242953c3ab7f673dd61003` |
| `sseed-presence/notes_2026-09-23-zrun-ota-endpoint-re.md` | 23749 | `fec74993dc95e8470062fd4b18f1c96b31353005290e2408ebcca4917fde799e` |
| `sseed-presence/notes_2026-09-24-r09-cfw-session-decisions.md` | 15514 | `07f8a00ff8e04a02a3f45602d5831b1d47788378248eff1dbc85da6984cf719b` |
| `sseed-presence/notes_2026-09-24-r09-ghidra-cfw-plan.md` | 26809 | `408d5005b98876878498d1086c54179cc5ec73d291eeda969a19a4dfdb593b40` |
| `sseed-presence/notes_2026-09-24-r09-t3975-air-keyboard-scoping.md` | 6730 | `e5d78e6081319e36e59dc47a5afc694f22a42a84f41e777aaa79277793d45da1` |
| `sseed-presence/notes_2026-09-24-r09-t3977-metrics-pipeline-plan.md` | 4211 | `8365897f7044bd1c1b8e5a74ad3671b46b6c81b157fc80dd89debe386c490a08` |
| `sseed-presence/notes_2026-09-25-r09-dfu-notify-0x0e-blocker.md` | 6222 | `2ed39e850e78f203a756748bfbdd7c1901bae539e25cc92d0960f8253ea5d38d` |
| `sseed-presence/notes_2026-09-25-r09-ota-bank-map-dump-feasibility.md` | 4485 | `999676fd9025c35ef02cb3cff7a56ea5d1c133a4de111da58e78eb4aec7de4ba` |
| `sseed-presence/notes_2026-09-25-r09-rawbatt-mv-emit.md` | 14280 | `36b4fc38fc181e6ec2a2a753aade66c4e1b684a12d8f27e7c2f8634745d4ad70` |
| `sseed-presence/notes_2026-09-26-r09-native-ppg-re.md` | 38127 | `e3572b2cd217d7fd1f1729700f537c72269a6c6a704745fd4fd44832a6490eab` |
| `sseed-presence/notes_2026-10-07-device-dump-checklist.md` | 4250 | `4ff18dcb2f9e32e00dc0fdaa168eb28750aabff0575db95d44367c40c564b43b` |
| `sseed-presence/notes_2026-10-07-re-bench-plan.md` | 6080 | `c67608cb44ad12670f7ee29fc80598af74f9e0561ef8e6d82b1a4dfbf3c58b21` |
| `sseed-presence/notes_2026-10-08-r09-qring-bigdata-request-map.md` | 4477 | `7963e29147d20620f444b328f2e880f602820c3d6e3a804d2317dc0a27efa663` |
| `sseed-presence/tools_colmi_README.md` | 15211 | `a1a478c274f0647fcfa3ee591219de45e9ce4a57aa72db6baf4cd10d7178b744` |
| `sseed-presence/tools_colmi_firmware.py` | 6655 | `e4163d6ef1f9cf7b00557f87a14e8fb5ba3e84acfbc73a58d8990a03dc9c5c55` |
| `sseed-presence/tools_colmi_gatt_dump.py` | 2111 | `18069f37c4ee7e5df05bc50a3260f4afaf387764c85925342b62a8c889736979` |
| `sseed-presence/tools_colmi_gatt_enum.py` | 1532 | `fda597eed3a1b14f4d12ed564e20bf94a7188b1dec47c581dd643462538e119d` |
| `sseed-presence/tools_colmi_probe.py` | 4898 | `fbba138f617db69307ecc52256d9513ec250267d4556ac02442f8d9b5dcd60f2` |
| `sseed-presence/tools_colmi_probe_r09_integrity.py` | 2857 | `4badaab58eafec9656c3d2d3f8dae19b2b279444edc72e058c31ec8fa1c85502` |
| `sseed-presence/tools_colmi_r09_a1_egress_check.py` | 4690 | `c802b2862c9e212d4ad6bf722007ea203d0e9e1898bd4b8dbe7b351d0c5af016` |
| `sseed-presence/tools_colmi_r09_bond_test.py` | 5239 | `de431f4eb8e583c83cf7f7b80a0cc76bfad927675be1692c79c1f256558ba81a` |
| `sseed-presence/tools_colmi_r09_build_rawppg_bc.py` | 10958 | `6356b529dbecf80cf3e10596a371554be2625f9e452aa347c5156ef903aad435` |
| `sseed-presence/tools_colmi_r09_build_rawppg_rt.py` | 8751 | `76fb05b7a182f444d63666dc66a4bcc69063fa3fa6cbd61d71be2d29f7708a45` |
| `sseed-presence/tools_colmi_r09_ecg_measure.py` | 6454 | `a840809807e2fe656598f523b455cfd494460900d372e262f96b629bd4963b41` |
| `sseed-presence/tools_colmi_r09_flashdiag.py` | 4372 | `e94095b22849d320f9941395b037e9abeb0e7b0432cbe03601594409897b05d2` |
| `sseed-presence/tools_colmi_r09_full_sync.py` | 7634 | `8c90da8f59bec0daf9eb89b8ce85387972eaf3b2da0aca58922ad72b16bcef90` |
| `sseed-presence/tools_colmi_r09_metrics.py` | 11312 | `4aa5c3ab993c50ca3528aadf9bd4c6aa99c093d7b91652e6837c125f051db85e` |
| `sseed-presence/tools_colmi_r09_raw_probe.py` | 6048 | `d254653bfea825278ebf30c477474314d661d3a8f868c8fea6a8ca7b99693a65` |
| `sseed-presence/tools_colmi_r09_rawppg_stream.py` | 7056 | `3305823f9477e7da8987de922b59f99c3838aabc43210e7b4a0b088957391522` |
| `sseed-presence/tools_colmi_r09_spo2_rawppg.py` | 4378 | `544339bc0576d8c38c39ff9531fadcecb22f9ce99b3ea9d63bfe4b4c990cf63c` |
| `sseed-presence/tools_colmi_read_info.py` | 2160 | `affafadd77df78ebb9c4cdea14cb085eec0c8a8ad244452d2176005015b30b79` |
| `sseed-presence/tools_colmi_regen_image_sha.py` | 1786 | `7c3568dc9e541d2b7bcc0c706a5961c7f63e6b17161d83cf363155eba72ed40e` |
| `sseed-presence/tools_colmi_requirements.txt` | 14 | `b51dfa7c444666c366477013066bfe5102884d4b8228b73bcc57c1be24893107` |
| `sseed-presence/tools_colmi_rssi.py` | 715 | `030e148da0335468697406925c8822988da15135d6fa82babc08585d7eab9e84` |
| `sseed-presence/tools_colmi_temp_probe2.py` | 2523 | `46355f604ced6d2e4aa87e4649d8908372b5f64e9e4b1f4d31815aca42bfac0e` |
| `sseed-presence/tools_colmi_test_ble_bounded.py` | 3544 | `197952e6975e1b917dddc732a6e0ce0c763c8dee21b93b3aabe68d18ceaf82ae` |
| `sseed-presence/tools_colmi_test_firmware.py` | 2444 | `b58c4220252a04c74425dab5ba296a4061ea9477c776972dad79ab69351b8ee2` |
| `sseed-presence/tools_r09_build_battery.py` | 4875 | `fae82621dba3508806d694dfed9a9eb58321e96ffaa4debc6184f27f3cc3502f` |
| `sseed-presence/tools_r09_build_combined.py` | 3456 | `a6347949497248970d7707041b2c0a3a11ce5d4eaa704a6269f47d026eb42baf` |
| `sseed-presence/tools_r09_build_rawppg.py` | 4969 | `cc5fa54ed3f9be911b34f3e958d36a5a4fdb8b4d6ba7ef1bb9beff155e59e442` |
| `sseed-presence/tools_r09_dfu_flash.py` | 13897 | `7d22a09ca48c10b98dda4d71baeb7477ca5411935dae71044bf5ceff7b032868` |
| `sseed-presence/tools_r09_emulate_battery.py` | 3909 | `057c2bfab604707f2eabd146807c671afc6c384f6938e136777a750e84b1ae7c` |
| `sseed-presence/tools_r09_emulate_stub.py` | 4741 | `89928478c0f24c2ec1ee5265aa24341d9576685e7b2b7a80ad10d8805f7be1e3` |
| `sseed-presence/tools_r09_ghidra_decompile.py` | 2626 | `f585324987306380a78b69e8e5a63b5f8a5590cf559f50c0f1408359075c2ffb` |
| `sseed-presence/tools_r09_ghidra_xref.py` | 2445 | `465d5f2440c4037164849c500b4971eecd0193daffdacbf1cb62a5ba19bd1417` |
| `sseed-presence/tools_r09_ppg_capture.py` | 9111 | `9e3a86d8ce029337af5a707f5f677e1ed2e50fdc9924ee282dc688235dedf73e` |
| `sseed-presence/tools_r09_raw_accel.py` | 5856 | `863981ff56ade3a323aed95e0fb7c994a4dd02b7d203e00b8dac48476a6d379b` |
| `sseed-presence/tools_r09_readall.py` | 5963 | `aaa33c32e6f89253f4964c2a3463d23b5b76364e12af59d04f4f0fb86a5766fa` |
| `sseed-presence/tools_r09_resolve_refs.py` | 3049 | `9cf8742f531ec1bf60aa0786fd9e93c28ee125eb87e7ac7f16237bcf58001482` |
| `sseed-presence/tools_r09_resolve_refs2.py` | 2538 | `05c84d259a66950b767e9d3472e8fd95dc8e8be941695df62d79d37ca8069d42` |
| `sseed-presence/tools_r09_temp.py` | 16588 | `13f64340bf0f4a90bd2f3afe4c4917fa26b0855d114487060cc9cf9087b3fc4d` |
