# NF2: R09 board and driver specification

Scope: what a from-scratch firmware must know to drive every part on the R09. Stock image `RT09_3.10.22`, addresses in its `0x826000` load space.

Marks on every statement (a mark on a table header or section line covers what is under it):

- **[D]** verified here: read in the disassembly at the address given.
- **[E]** verified here: seen in the bus / register log of an emulated run of the stock image. The *values written* are the image's own; the *answers* come from our chip model.
- **[R]** verified here: read in the RAM dump of a real R09 (`emu/firmware/dump_r09_20261221/`, local file, ring lying on a desk, build ca0001).
- **[S: …]** named source. Datasheets: `LIS` = [LIS2DW12 DS11811](https://www.st.com/resource/en/datasheet/lis2dw12.pdf), `AN` = [AN5038](https://www.st.com/resource/en/application_note/an5038-lis2dw12-alwayson-3d-accelerometer-stmicroelectronics.pdf), `MP` = [MP2662 Rev 1.01](https://www.zlgmcu.com/data/upload/file/ppowermanage/MP2662-sjsc.pdf), `VC30` / `VC31` = the Vcare PDFs in `emu/sdk-ref/r09/vcare/`, `RTL` = RTL8762EMF datasheet in `emu/sdk-ref/r09/realtek/`.
- **[G]** guess or inference.

## 0. Pin map

The image configures six pads and no others, so there is no LED, motor, button or touch pin in use **[E: calls to `Pinmux_Config` 0x8389A2, `Pad_Config` 0x8389C0, `GPIO_Init` 0x8396B0 during boot; paths that never ran are not covered]**. Pad names: **[S: `emu/sdk-ref/8762e/rtl876x.h`:195-232]**.

| Pad no. | Name | GPIO | Signal | Function | Pull | Interrupt (stock) | DLPS wake level |
|---|---|---|---|---|---|---|---|
| `0x14` | P2_4 | 20 | I2C0 SCL | 5 | up, strong | | |
| `0x15` | P2_5 | 21 | I2C0 SDA | 6 | up, strong | | |
| `0x16` | P2_6 | 22 | accelerometer INT1 | `0x5A` (GPIO) | none | rising edge, no debounce, IRQ 27, prio 3 | high |
| `0x17` | P2_7 | 23 | battery divider | analog, ADC ch 3 | arg 2 | | |
| `0x20` | P4_0 | **13** | charger INT (open drain) | `0x5A` | up | falling edge, IRQ 29, prio 3 | low |
| `0x21` | P4_1 | **29** | optical INT | `0x5A` | none | rising edge, no debounce, IRQ 29, prio 3 | re-armed to the opposite of the present level (`0x83389E`) |

- Pad numbers, functions, edges, IRQs: **[E]**. Pull names (0 = up, 1 = none, 2 = down) and wake polarity names (0 = high, 1 = low) follow the usual SDK enum order: **[G]**.
- GPIO 13 and GPIO 29 share NVIC IRQ 29. One handler must test both bits. **[E]**
- GPIO block `0x40001000`; interrupt status is the word the handlers read at `0x40001050`. **[D]**
- Handler order in stock: mask the pin, interrupt off, clear pending, post a message, unmask. **[D]**
- Around DLPS: on entry the I2C, optical INT, accelerometer INT, charger INT and ADC pads go to software mode (`0x8338E4`, `0x831A92`, `0x8287F2`, `0x828CA2`); on exit back to pinmux (`0x83391C`, `0x831AA8`, `0x828808`, `0x828CB8`). A new firmware must do the same or it loses pin state in sleep. **[D]**, the "must" is **[G]**.

## 1. I2C bus (e)

| Item | Value | Mark |
|---|---|---|
| Controller | I2C0 `0x40015000` (DesignWare-style), pads P2_4 / P2_5 | [D 0x833714] |
| Clock | 40 MHz source, bus **300 kHz**, 7-bit, own address `0x41` | [D 0x833714, 0x839248] |
| Clock gate | `RCC_PeriphClockCmd(0x08010000, 0x60000001, 1)` | [D] |
| Devices | `0x07` MP2662, `0x19` accelerometer, `0x33` VC30F | [E], [S: `docs/FIRMWARE-SIGNALS.md` 1.1] |
| Transfers | register byte, then data; read = write register, restart, read. Write `0x833B26(dev, reg, buf, len)`, read `0x833C2A(…)`, one mutex `[0x208C8C]` | [D] |
| Waiting | polls with 10 ms OS delays, limit 5000 | [D] |
| Recovery | after 10 failed transfers (`0x8339D8`): pads to software mode, 9 SCL pulses (1 ms low, 1 ms high), SDA toggle, controller re-init | [D] |

Maximum speeds: LIS2DW12 400 kHz **[S: LIS table 8]**, VC30F 1 MHz **[S: VC30]**. MP2662 400 kHz **[S: MP, I2C timing table]**. So the bus can run at **400 kHz**. Every byte costs about 9 bits: 192 accelerometer bytes take about 4.4 ms at 400 kHz, 5.9 ms at 300 kHz (arithmetic).

## 2. Optical front end: Vcare VC30Fx at `0x33` (a)

### 2.1 Part

| Item | Value | Mark |
|---|---|---|
| Identity | reg `0x00` = `0x25`, reg `0x01` = `0x10` | **[R]** driver info block `0x208550` = `25 10` |
| Supply | VDD 3.0..3.6 V, VDDIO 1.8..3.6 V, 12-pin OLGA | [S: VC30] |
| LED current | 1.25..160 mA | [S: VC30] |
| FIFO | 128 bytes, circular | [S: VC30], [D 0x8377AC] |
| Light paths | green (HR), red and IR (SpO2), proximity | [S: VC30] |
| Current draw | not in the datasheet text. Sibling VC31B: about 25 µA at 25 Hz with LED, about 2 µA unworn, about 400 nA asleep | [S: VC31 guide], for VC30F **[G]** |

No register map is public. The map below was decoded from the stock setters `0x837B72`..`0x8382D8`, with names from the sibling chip's [Espruino VC31 driver](https://github.com/espruino/Espruino/blob/master/libs/misc/hrm_vc31.c). Bit positions and values are **[D]**; the *meaning* is **[G]** unless marked.

### 2.2 Registers

| Reg | Content |
|---|---|
| `0x02` (R, 3 bytes) | byte 0 status: b0 light level needs adjusting, b1 ambient, b2 FIFO, b4 skip this result, b5 extra data. Byte 2 = FIFO write index |
| `0x05` (R, 4) | two big-endian u16 counters of the chip's 20 kHz oscillator |
| `0x09` (R, 17) | result block: byte 0 high bits; 1..3 slot levels; 4, 5 second values; **6 proximity**; 7..12 three u16; **13..14 NTC numerator; 15..16 NTC denominator** |
| `0x40`+4n, n = 0, 1, 2 | slot control: b7 enable, b6:4 gain field A, b3 set only in slot 2, b2:0 ambient level (≤ 3 on this ID) |
| `0x41`+4n | b7:6 LED select (0 green, 1 red, 2 IR; which of 1 / 2 is red is inferred), b5:4 option, low nibble 2 / 5 / 8 / `0xB` follows the option |
| `0x42`+4n | b6:0 LED current code `0..0x7F`. Scale probably (code + 1) × 1.25 mA, which hits the datasheet's 160 mA at `0x7F` |
| `0x43`+4n | high nibble gain code, low nibble as in `0x41` |
| `0x4C` | `C8` always |
| `0x4D`, `0x4E` | sample period − 1, big-endian, in 20 kHz ticks: `031F` = 800 ticks = 25 Hz; stock's boot bursts use `00C8`, about 100 Hz |
| `0x4F` | samples per slot per frame − 1 (`04` = 5) |
| `0x50` | frames per interrupt − 1 (`00` HR, `01` SpO2) |
| `0x51` | auto-gain window, high / low nibble (`A6`; `A9` for SpO2) |
| `0x52` | b3:0 interrupt enables (b0 level, b1 ambient, b2 FIFO, b3 overload or oscillator); `27` normal, `2F` until the clock check passes, `2E` raw mode (no level adjust) |
| `0x53` | what goes in the FIFO after the PPG samples: b7 extra 1, b6 extra 2, b5 proximity; b4 = 1, b1:0 = 2. `F2` = all three |
| `0x54` | b7:3 trim, b2:0 by samples per frame: 5→4, 10→3, 20 / 40→2, 80→1 |
| `0x55` | temperature channel: `BE` = on, gain index 6 (table `0x8455BC`: `00 02 04 08 0c 10 14 18`) |
| `0x56` | oscillator trim `0..0x7F`, starts at `3F` |
| `0x7B` | `a5` stop and allow configuration; then `00` = off, or `5a` = run |
| `0xFE` / `0xFF` | write FIFO read index / read FIFO data |

Gain steps (table `0x845697`, index → high nibble of `0x43`, field A of `0x40`): 0:(0,0), 1..0x0D:(index, 1), 0E:(C,2), 0F:(D,2), 10:(C,3), 11:(D,3), 12:(C,4), 13:(D,4), 14:(C,5), 15:(D,5). **[D]**

### 2.3 Configurations stock writes (`0x40`..`0x57`) **[E]**

| Use | Driver mode | Bytes |
|---|---|---|
| HR, HRV, stress, temperature, combined (masks `0x1 0x10 0x100 0x200 0x400 0x1000 0x1301`; `0x10` by its identical bytes) | 0 | `90 15 40 95  00 00 00 00  93 95 0B B5  C8 03 1F 04 00 A6 27 F2 04 BE 3F 00` |
| SpO2 (mask `0x20`) | 1 | `94 95 40 95  94 55 40 95  93 95 0B B5  C8 03 1F 04 01 A9 27 F2 04 BE 3F 00` |
| Raw (`A1 04`, mask `0x800`) | 7 | `90 15 7F B5  90 55 7F B5  93 95 0B B5  C8 03 1F 04 00 A6 2E F2 04 BE 3F 00` |
| Off the finger (driver switches by itself) | same | HR bytes with `0x40` = `10` (green off) and `0x48` = `90` |

This answers `emu/R09-optical.md`'s open "mask to mode" point. Driver start: `0x835FC6(info, mode, period = 800, samples = 5, frames)`. **[D]**
Modes 5 (`0x835E3B`) and 6 (`0x835F89`) enable only the proximity slot, the extras and the temperature channel: **wear plus skin temperature with no green LED**. The code is there **[D]**; no stock mask was seen using it.

### 2.4 Start, service, stop

1. Read `0x00`, `0x01`; expect `25 10`.
2. `7B=a5`. Write `4C=C8`, `4D..50`, `52=27`, `55=BE`, slot 0, (slot 1), slot 2, `53=F2`, `54=04`, `56=<trim>`, `51=A6`.
3. `7B=5a`. The write order seen is in `emu/R09-optical.md` section 1. **[E]**
4. On INT: read `0x02` ×3, `0x09` ×17, then `FE=<read index>` and only whole frames from `0xFF`. **[E]**
5. Stop: `7B=a5`, `7B=00`. Stock does this between all measurements. **[E]**

At boot stock also runs short 100 Hz bursts between 101 and 501 ms (`40=80 15 29 B5`, `52=20`, `56=40`), then stops. Purpose: self test or trim **[G]**.

### 2.5 Data

| Item | Format | Mark |
|---|---|---|
| Sample | big-endian u16, no unit | [D 0x8382DE] |
| HR frame | 5 green, extra 1, extra 2, proximity = 16 bytes per 200 ms | [D], [E] |
| SpO2 frame | 5 + 5 samples and the 3 extras = 26 bytes, 2 frames per interrupt | [G from the registers] |
| Off-finger frame | the 3 extras = 6 bytes | [E] |
| Oscillator | step the trim until counter delta × 32000 / RTC delta is 19901..19999. Stock discards all PPG until then | [D 0x836874] |
| Light level | software loop on b0 of the status: walks LED code and gain index | [D] |
| Temperature | `R = 10 × num / den` kΩ (gain index 6); `T = 1 / (ln(R/10)/3380 + 1/298.15) − 273.15` | [D 0x834F8A, 0x8357BC] |
| Temperature, real ring | num 5815, den 5313 → 10.945 kΩ → 22.9 °C at rest on a desk. The formula gives a sane value on real hardware | **[R]** |
| Wear | proximity byte (result byte 6) against factory `lo` `[0x2089E0]` and `hi` `[0x2089E4]`: off below `lo + 0.3 span`, on above `lo + 0.4 span`, 3 readings | [D 0x836050] |
| Wear calibration, real ring | `lo` 85, `hi` 254, span 169 → off below about 136, on above about 153 | **[R]** record at `0x208998` |

The calibration record is per ring and lives in flash (loaded at `0x8296CC`). **The new firmware must read or preserve it**; a fixed threshold would be a guess for other rings. **[G]**

### 2.6 Low power: offered and used

- Used by stock: off between measurements; green off when unworn; 25 Hz. **[E]**
- Not used by stock: longer FIFO batches. Stock wakes every 200 ms in HR. 128 bytes hold at most 7 HR frames with one spare (1.4 s); without the extras, or with 20 or more samples per frame, about 2 s. This would cut wakeups 7 to 10 times, if `0x4F` / `0x50` behave as decoded. **[G]**
- Not used: proximity / temperature-only modes, sample rates below 25 Hz. **[G]**
- LED drive dominates: start code `0x40` is about 81 mA peak by the inferred scale; pulse width is unknown, so the average cannot be computed. **[G]**

## 3. Accelerometer at `0x19` (b)

### 3.1 Which part

**WHO_AM_I is `0x44`**: RAM byte `0x20BD8C`, where the probe (`0x8320C2`) stores the ID, holds `0x44` on the real ring **[R]**. `0x44` at register `0x0F`, addresses `0x18` / `0x19` and the register set stock then uses are the **ST LIS2DW12**'s **[S: LIS 8.3; [driver source](https://docs.rs/crate/lis2dw12/latest/source/src/reg.rs)]**. A register-compatible clone, or ST's LIS2DTW12, which I recall sharing this ID, cannot be excluded **[G]**.

Real FIFO samples in the dump are multiples of 4 with 1 g near 8190: 14-bit left-justified, ±4 g, 8192 counts per g of the 16-bit word (0.488 mg per 14-bit step). **[R]**

This contradicts `emu/R09-hardware.md` 3.3, `docs/FIRMWARE-SIGNALS.md` 1.1 and `emu/README.md` line 140, which take the LIS3DH path (`0x20=0x37`, 10-bit, 8 mg). On the real ring that path never runs. The emulator's default ID selects the wrong driver branch.

### 3.2 What stock writes on the `0x44` path **[E, emulator ID set to `0x44`]**

| Step | Writes |
|---|---|
| Probe | read `0x70`; `21=44` (soft reset + address increment); 50 ms; read `0F` |
| Stream (`0x831FA2`) | `25=10`, `3F=00`, `25=50` (±4 g, bandwidth ODR/4, low-noise off), `2E=DF` (continuous FIFO, threshold 31), `20=32` (**25 Hz, low-power mode 3**), `23=00`, `22=00` |
| Drain (`0x83232C`) | every 800 ms by OS timer: count = `2F` & `3F`, then **one 6-byte transaction at `28` per sample** |
| Wake on motion (`0x832944`) | `25=00` (±2 g), `20=02`, `20=62` (200 Hz, LPM3), `22=00`, `3F=00`, `35=40` (2 samples), `34=41` (SLEEP_ON, threshold 1 = 31 mg), `23=20` (wake-up on INT1), `3F=20` (interrupts on), `22=10` (latched, active high) |
| Acknowledge (`0x831EF8`) | read 5 bytes from `37` |
| Tap (`0x8324EA`) | `32=E0`; `30`, `31` = level; `32` = level + `E0`; `33=0C`, `33=0E`; `34 &= 7F`; `23 \|= 40`; levels `00 03 08 0C 0E 11 14 16 18 1A 1F` at `0x832864` **[D only]** |
| Off | `20=00` |

### 3.3 What the part offers **[S: AN table 7 and 9, LIS]**

Typical current at 1.8 V, low-noise off (µA), and RMS noise at ±2 g:

| ODR | LPM1 | LPM2 | LPM3 | LPM4 | High performance |
|---|---|---|---|---|---|
| 1.6 Hz | 0.38 | 0.45 | 0.55 | 0.65 | |
| 12.5 Hz | 1 | 1.6 | 2.5 | 4 | 90 |
| 25 Hz | **1.5** | 3 | **4.5** (stock) | 8.5 | 90 |
| 50 Hz | 3 | 5.5 | 9 | 16 | 90 |
| 100 Hz | 5 | 10.5 | 17.5 | 32 | 90 |
| 200 Hz | 10 | 20.5 | 34.5 | 63 | 90 |
| Noise | 5.5 mg, 12-bit | 3.0 mg | 2.1 mg | 1.6 mg | |

- Power-down 50 nA. Boot 20 ms after power-up. Turn-on 1/ODR.
- FIFO 32 samples × 6 bytes. Threshold interrupt: `23` bit 1 (`INT1_FTH`), level in `2E` b4:0. ST recommends one 192-byte burst from `28`. **Stock uses neither.**
- Inactivity (`SLEEP_ON`, `34` b6): drops to 12.5 Hz in the chosen low-power mode when still, returns by itself on motion. `SLEEP_DUR` (`35` b3:0): 0 = 16 samples, else 512 samples a step.
- `STATIONARY` (`35` b4): detects still / moving without changing ODR.
- Tap: ST recommends 400 Hz or more, which means high-performance mode, 90 µA. Too expensive to leave on.
- 6D orientation, free fall, 8-bit temperature (`26`, 1 °C a step). **No step counter in the register map.**

## 4. Charger MP2662 at `0x07` (c)

### 4.1 Stock register values **[E]**, field meaning **[S: MP]**

Boot: read `0A` (ID bits `E0`), `02=8F` (register reset), then:

| Reg | Value | Meaning |
|---|---|---|
| `00` | `9F` | input limit 4.60 V, 500 mA |
| `01` | `AC` / **`A4`** | b3 = 1 charge disabled; stock writes `A4` (enabled) when power appears. UVLO 2.76 V. INT held low 16 s cuts the battery for 4 s |
| `02` | `01` | charge current **16 mA** (8 mA + 8 mA steps) |
| `03` | `90` | discharge limit 2 A, termination 1 mA |
| `04` | `AE` | 4.245 V, pre-charge below 3.0 V, recharge at −100 mV |
| `05` | `1A` | **watchdog off**, termination on, 5 h timer |
| `06` | `40` | NTC off; b5 = `FET_DIS` (shipping mode); b4..b0 interrupt masks |
| `07` | `B6` | board over-temperature function off, system rail 4.5 V |
| `0A` | `E4` | address |
| `08` (R) | | b7 watchdog fault, b6:5 = `10`, b4:3 `00` idle / `01` pre / `10` charging / `11` done, b1 power good, b0 thermal |
| `09` (R) | | faults; b7:6 shipping-mode delay |

- Plug-in and unplug both raise GPIO 13. Stock rewrites the whole set and polls `08` about once a second while powered. **[E]**
- After a register reset or watchdog timeout the defaults return, charging at a default current above 16 mA (`02` default `0F` = 128 mA). For a 14 mAh cell that is **dangerous: write `02` and `05` first thing at boot, before anything can fail**. Default: **[S: MP]**; the danger: **[G]**.

### 4.2 Power

- Battery-side quiescent current with the board over-temperature function off: **6.5 µA typ, 7.5 max**; on: 14.5; with watchdog too: 22.5. **[S: MP]** Stock is already in the lowest running mode.
- Shipping mode: ≤ 350 nA at 4.5 V. Enter by `06` b5 = 1; leave by plugging in, or INT low for 2 s. **[S: MP]**
- Stock has it: power-off routine `0x829466` sets `FET_DIS` (up to 3 tries), waits while external power is present, then resets by watchdog. **[D]** The ring has no button, so only the charger wakes it. **[G]**
- INT is a two-way pin. Firmware that drives GPIO 13 low for 16 s power-cycles the ring. That is a possible last-resort hard reset, and also a trap: never configure the pad as an output by accident. **[S: MP]** for the function, use **[G]**.

## 5. Battery (d)

| Item | Value | Mark |
|---|---|---|
| Cell | 14 mAh, 3.7 V, printed `155628` | [S: FCC photo, `emu/R09-hardware.md` 3.7] |
| Input | P2_7, ADC `0x40010000`, channel 3, one-shot | [E], [D 0x828896] |
| Averaging | 10 reads, drop min and max, mean of 8 (`0x82892E`) | [D] |
| Divider | mV × 4.845 | [D] |
| Without chip calibration | mV = (raw × 0.2511 − 32.72) × 4.845 | [D] |
| With calibration | SDK routine `0x83C6C4`, then × 4.845. The calibration flag `[0x209CD4]` is 1 on the real ring | [D], **[R]** |
| Real reading | 3948 mV, 86 % | **[R]** |

Stock table (`0x844E98`), linear between points (`0x82896C`) **[D]**. It maps 3948 mV to 86 %, matching the ring:

| % | 100 | 90 | 80 | 70 | 60 | 50 | 40 | 30 | 20 | 10 | 0 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| mV | 4080 | 3986 | 3877 | 3858 | 3823 | 3798 | 3765 | 3731 | 3701 | 3581 | 3150 |

- 80..20 % spans 176 mV: a few mV of noise is a percent. Average, and never read during an LED burst or radio event. **[G]**
- Budget: 14 mAh over 7 days is **83 µA average for everything**, before ageing and the unusable tail (arithmetic). The charger's quiescent current alone takes 8 % of it.

## 6. Clock and time (f)

| Item | Value | Mark |
|---|---|---|
| RTC | block `0x40000100`: status `+08`, prescaler `+0C`, compare 0 `+10`, counter `+30`; IRQ 13 | [D] |
| Low-speed clock | internal 32 kHz RC; no 32 kHz crystal on the board | [S: `emu/R09-hardware.md` 3.1, inferred there from photos] |
| Low-speed clock setting | `[0x2003C8]` = **32000** | **[R]** |
| Stock wall time | `[0x208BE0] + [0x209CA0] + (counter − [0x208BE4]) / 32768` (`0x8279EE`) | [D] |
| Minute tick | compare 0 set to the next full minute (`0x82792E`) | [D] |
| Counter wrap | 32 bits; stock adds 131071 s | [D] |

**Conflict inside stock:** wall time divides by 32768, the optical driver assumes 32000 **[D]**. One is 2.4 % wrong (35 min a day, or 25.6 Hz instead of 25 Hz). Which one is not known. The new firmware should measure the RC against the 40 MHz crystal and use one figure everywhere, and take the time from the phone at each sync. **[G]**

## 7. UART, SWD, pads, recovery (e, g)

| Item | Value | Mark |
|---|---|---|
| Log UART TX | P0_3, log UART block `0x40011000` | [S: RTL], [D] |
| Boot strap | P0_3 low at reset: flash code is not run (ROM download); internal pull-up | [S: RTL] |
| HCI / download UART | P3_0 TX, P3_1 RX | [S: RTL] |
| SWD | P1_0 SWDIO, P1_1 SWCLK after reset. Stock never reconfigures them in the boot trace; whether its `OTP->SWD_ENABLE` is 1 was not settled | [S: RTL], [E], [S: `system_rtl876x.c`:866-870] |
| Board | nine round gold pads, signals unknown; potted | [S: `emu/R09-hardware.md` 3.9, 4] |
| `CAP_Touch` string | an entry in an interrupt-name table at `0x846814`, between `I2S0` and `Qdecode`. Not evidence of a touch part (`emu/R09-hardware.md` 3.5 lists it as if it might be) | [D] |

- **There is no proven wired recovery for the R09.** Treat over-the-air as the only way back: details in `emu/R09-hardware.md` section 4.
- Consequences for the new firmware **[G]**: never touch P0_3, P1_0, P1_1, P3_0, P3_1; keep SWD enabled; bring up BLE and the update service before any sensor driver, and let a sensor fault never block it.
- Stock's factory command `CD` reads and writes any I2C register, resets the bus, and drives GPIOs (`0x82A9xx`) **[D]**. It is the tool that can settle several questions below on stock firmware, and is dangerous for the same reason (charger registers).

## 8. Open questions

| # | Question | Read or experiment that settles it |
|---|---|---|
| 1 | VC30F current: running, proximity only, stopped | Current meter in the battery lead of an opened ring; without one, battery slope over 24 h per mode on a test build |
| 2 | LED current scale and pulse width | Same meter with `0x42` = `10`, `40`, `7F`; or a photodiode and scope on the green LED |
| 3 | Do `0x4F` / `0x50` batch as decoded | Test build with `50=06`: count GPIO 29 interrupts per second, check frame continuity |
| 4 | Do driver modes 5 / 6 work (wear and temperature without green) | Test build: `0x40` b7 = 0, `0x48` = `93`; compare the NTC words with the normal mode; look at the LED |
| 5 | Red or IR on LED select 1 / 2 | Phone camera at the ring with only slot 0 on and `0x41` = `55`, then `95` |
| 6 | Genuine LIS2DW12 or a clone; do FIFO threshold, `SLEEP_ON` and `STATIONARY` work | Read registers `00`..`3F` and compare defaults with the datasheet; test each feature. Do this before relying on section 3.3 |
| 7 | True low-speed clock rate | RTC counter at two phone syncs some hours apart, against phone time |
| 8 | Per-ring spread of the wear calibration | Read the record at `0x208998` on a second R09 |
| 9 | SWD state and pad map | Sacrificed ring: continuity from the nine pads to the SoC, probe on P1_0 / P1_1 |
| 10 | Rail that feeds the sensors (LIS currents are for 1.8 V; the VC30F needs 3.0 V or more) | Voltage on the opened ring |

## 9. Recommendation

All **[G]**: design choices built on the facts above.

| Part | Mode for a low-power firmware |
|---|---|
| Accelerometer, always on | 25 Hz **LPM1** (`20=30`, 1.5 µA) for day activity and sleep, or LPM2 (`20=31`, 3 µA) if 5.5 mg noise hurts sleep staging. ±4 g (`25=50`), `21=04`, `2E=D9` (continuous, threshold 25), `23=02` (threshold on INT1), `3F=20`. One wake a second, one burst of the counted samples. Batching costs nothing and removes stock's 800 ms poll and per-sample transactions |
| Accelerometer, still or off the finger | 12.5 Hz LPM1 (`20=20`, 1 µA) with wake-up on INT1 (`25=00` for a 31 mg step, `34=01`, `35=40`, `23=20`, `3F=20`, latched `22=10`) and the MCU asleep. Avoid stock's 200 Hz wake mode: 34.5 µA until its 16-sample inactivity timer drops it to 12.5 Hz (2.5 µA) |
| Tap gestures | Leave out. They need 90 µA |
| Optical, heart rate | Short windows at 25 Hz, mode 0 bytes, `50` raised to batch, stop with `7B=a5,00`. Start only when the accelerometer says worn or recently moved; check proximity first with green off. Keep the last good trim, LED code and gain to shorten the start |
| Optical, SpO2 | Sleep only, few windows, only while still: two LEDs, highest cost |
| Optical, temperature and wear | Proximity + NTC only (question 4). Store the real NTC value, not stock's remapped one |
| Charger | Stock values, `02=01` and `05=1A` first at boot; charge on (`01=A4`) only while power is good; react to INT, no poll off the charger; shipping mode at a low-voltage cutoff and on "power off" |
| Battery | One averaged reading every 10 to 15 minutes, radio and LED idle |
| I2C | 400 kHz, interrupt or DMA driven, CPU asleep during the burst; keep the 9-clock recovery |
| Ownership | Accelerometer 1.5 µA + charger 6.5 µA = about 8 µA fixed. About 75 µA remains for SoC sleep, radio and light: the LED duty cycle decides the 7 days |

Order of work: answer questions 6, 7 and 3 first. They need only a test build and no opened ring.
