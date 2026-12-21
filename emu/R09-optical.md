# R09 stock firmware: the optical chip at I2C `0x33`

Image: `emu/firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin`, RTL8762E, app load address `0x826000`.
All addresses are in that image. Every claim carries its evidence:

- **[dis ADDR]** read in the disassembly at that address,
- **[emu]** seen in an emulated run (scratch copy of `ringemu.py`, model kernel, nothing sent to a ring),
- **[inf]** inference.

The chip is a Vcare VC30Fx part: the image holds the strings `core30fx_v0.23` (`0x845688`) and `vc30fx_sc` (`0x846694`) **[dis]**.
The driver accepts ID register 0 = `0x25` or `0x27` and ID register 1 = `0x10` or `0x30` **[dis 0x83560e, 0x83707c..0x8370a4]**.
Only the `0x25` variant has the two temperature fields in its result block **[dis 0x8376a8..0x837730]**, so the R09's chip is taken to read `0x25` **[inf]**; all runs below used `0x25` / `0x10`.

## 1. The driver

### Wiring

| What | Value | Evidence |
|---|---|---|
| I2C controller | `0x40015000`, pads `0x14` (function 5) and `0x15` (function 6) | [dis 0x833714..0x83379a] |
| Interrupt pad | `0x21` = GPIO 29, input, interrupt on, edge trigger, polarity high (rising edge), no debounce | [dis 0x83379c..0x8337fa, 0x8397ae] |
| Interrupt handler | `0x83384c`: masks the pin, clears it, posts app message type 3 sub 0, unmasks | [dis] |
| Message handler | `0x833c94` sub 0 → `0x8355c6` → `0x83518e` (sample handler) | [dis] |
| Register read / write | `0x834C76(reg, buf, len)` / `0x834CAE(reg, buf, len)`, mutex `[0x208c8c]`, 0 = ok, -1 = fail | [dis] |
| RTC counter read | `0x834CE6` returns `[0x40000130]` | [dis] |

`e.raise_pin(29)` reaches the handler in the emulator **[emu]**.

### Driver state

- `[0x208588+0x10]` → device struct (`dev`, `0x540` bytes); `[0x208588+0x1c]` → interrupt work struct (`cfg`); `[0x208588+0x18]` → oscillator check struct; app info struct at `0x20854c` (`info+0xc` → `dev`) **[dis]**.
- `dev[0]` = 1 for ID `0x25`, 0 for ID `0x27`; `dev[1]` = ID register 1 **[dis 0x83707c]**.
- In an HR or temperature measurement `dev` starts `01 10 20 03 05 01 01 00 01 01 01 01 01 01 06 00` **[emu]**: `dev[4]` = 5 PPG samples per frame, `dev[8]`, `dev[9]`, `dev[0xa]`, `dev[0xb]` = 1 (two extra channels in the FIFO), `dev[0xd]` = 1 (temperature on), `dev[0xe]` = 6 (gain index).
- Mode table at `0x845610`, 10 entries of 12 bytes (mode, config function, handler): modes 0, 2, 3 → `0x835ce7`; 1 → `0x835d47`; 4 → `0x835ddb`; 5 → `0x835e3b`; 6 → `0x835f89`; 7 → `0x835e75`; 8 → `0x835eff`; `0xA` → `0x835fc3`. Handlers `0x836b8f` (0–6), `0x836bc9` (7, 8), `0x836c33` (`0xA`) **[dis]**. Which firmware measurement mask picks which driver mode was not traced.

### Register map

| Reg | Dir | Len | Meaning | Evidence |
|---|---|---|---|---|
| `0x00` | R | 1 | ID 0: `0x25` or `0x27` | [dis 0x837550] |
| `0x01` | R | 1 | ID 1: `0x10` or `0x30` | [dis 0x83755a] |
| `0x02` | R | 3 (ID1 `0x10`) / 4 (ID1 `0x30`) | byte 0 = interrupt status, byte 1 unused here, byte 2 = FIFO write index | [dis 0x837564..0x8375dc] |
| `0x05` (ID1 `0x10`) / `0x06` (ID1 `0x30`) | R | 4 | two big-endian u16 oscillator counters | [dis 0x8375de..0x837632] |
| `0x09` (ID1 `0x10`) / `0x0A` (ID1 `0x30`) | R | `0x11` (ID0 `0x25`) / 6 (ID0 `0x27`) | result block, below | [dis 0x837634..0x837730] |
| `0x40`..`0x57` | R/W | 1, 4 or `0x18` | configuration; `0x40`..`0x57` is read back and rewritten as one `0x18`-byte block | [dis 0x83742c, 0x837446] [emu] |
| `0x7B` | W | 1 | work control: `a5` then `00` = stop / reset; `a5` … `5a` = configure then start | [dis 0x8382ae] [emu] |
| `0xFE` | W | 1 | FIFO read index | [dis 0x837898] |
| `0xFF` | R | n | FIFO data from that index | [dis 0x8378aa] |

Status byte (reg 2 byte 0) bits **[dis 0x836694, 0x836480, 0x8364cc]**: `0x10` set → the handler skips the result and FIFO reads; `0x04` set and `0x20` clear with exactly one frame read → read index is resynced to the write index; `0x20` set → the last two extra-channel samples are copied to `dev[0x10]` / `dev[0x12]`. All runs here used status `0x04`.

Result block for ID `0x25` (17 bytes) **[dis 0x8376a8..0x837730]**:

| Byte | Goes to |
|---|---|
| 0 | bits 1:0, 3:2, 5:4 = high bits for bytes 1, 2, 3 |
| 1, 2, 3 | slot 0, 1, 2 value (`dev[0xa2]`, `dev[0x22e]`, `dev[0x3ba]`) |
| 4, 5 | slot 0, 1 second value |
| 6 | `dev[0x3bc]`: proximity byte. Must agree with the newest proximity FIFO sample (`sample >> 9 == byte >> 1`), or the driver rewrites the whole configuration **[dis 0x836496..0x8364c0] [emu]** |
| 7–8, 9–10, 11–12 | big-endian u16 → `dev[0x10]`, `dev[0x12]`, `dev[0x16]` |
| 13–14 | big-endian u16 → `dev[0x18]` (temperature numerator) |
| 15–16 | big-endian u16 → `dev[0x1a]` (temperature denominator) |

### FIFO **[dis 0x8377ac..0x837a70] [emu]**

- Circular, `0x80` bytes for ID `0x25` (`0x60` for `0x27`). Samples are big-endian u16 (`0x8382de`).
- Available bytes = (write index − read index) mod size. The driver reads only whole frames: writes the read index to `0xFE`, reads the bytes from `0xFF`, then advances its read index.
- Frame in HR and temperature mode = 16 bytes: 5 PPG samples, extra channel 1 (`dev[8]`), extra channel 2 (`dev[9]`), proximity sample. The PPG samples are fed to the HR algorithm with a 40 ms step (`0x834ef8`: `movs r1, #0x28`), so 25 Hz, one frame every 200 ms **[dis] [emu]**.

### Oscillator check **[dis 0x836874..0x836b48] [emu]**

On every interrupt the driver reads the two counters at reg 5 with the RTC counter before and after. It needs counter 1 ≤ counter 2. Over three reads it computes `Δcounter × [0x208590] / ΔRTC` (`[0x208590]` = `0x7d00` = 32000 **[emu]**). If the result is in 19901..19999 it sets the "clock ok" flag (`[[0x2085a0]+0x38]`); otherwise it steps a trim value and tries again. **Until that flag is set, every PPG sample is thrown away** (`0x8366b6` clears the sample count) and no heart rate can appear **[emu]**.
In the emulator the RTC counter runs at 32768 Hz, so the counter must advance 20.4288 counts per millisecond **[emu]**.

### Sequences seen **[emu]**

Start of an HR measurement (`69 01`), all at one instant:
`R 00`, `R 01`, `R 00`, `R 01`, `W 7b a5`, `W 4c c8`, `W 4d 03 1f 04 00`, `W 52 27`, `W 55 be`, `R 42`, `W 42 40`, `R 4a`, `W 4a 00`, `R 40`, `R 43`, `W 40 90`, `W 43 95`, `R 40 ×4`, `W 40 90 15 40 95`, `R 40`, `W 40 90`, `R 4a`, `W 4a 0b`, `R 42`, `W 42 40`, `R 48`, `R 4b`, `W 48 10`, `W 4b b0`, `R 48 ×4`, `W 48 13 95 0b b5`, `R 49`, `W 49 95`, `R 48`, `W 48 93`, `W 53 f2`, `W 54 04`, `W 56 3f`, `R 40 ×24`, `W 51 a6`, `W 7b 5a`.
A temperature measurement (`69 0B`) writes the same values.

Each interrupt while measuring: `R 02 ×3`, `R 09 ×17`, single reads of `42 40 43 46 44 47`, `W 52 2f` (until the clock is ok), `R 05 ×4`, `W fe <index>`, `R ff ×16`, `R 40 ×24`.

Stop (`6A 01`): `W 7b a5`, `W 7b 00`.

Boot with no chip: `W 7b a5`, `W 7b 00`, then reads of reg 0 and 1 at 101, 401, 701 and 1001 ms, then `W 7b a5`, `W 7b 00`.

## 2. Skin temperature

### Source

An NTC thermistor measured by the optical chip, not an RTL8762E ADC channel and not the accelerometer **[dis]**.

`0x834F8A(info)` **[dis]**, run for every interrupt from `0x83517c` and `0x835364`:

```
if dev[0xd] != 0 and k = table_0x8455BC[dev[0xe]] != 0:      # table: 00 02 04 08 0c 10 14 18
    R = float(dev[0x18] * 200) / float(dev[0x1a] * k)        # kΩ
    info[0x34] = 0x8357BC(R)
```

With `dev[0xe]` = 6, `k` = 20, so `R` = 10 × `dev[0x18]` / `dev[0x1a]` kΩ **[emu]**.

`0x8357BC(R)` **[dis]**: `T = 1 / (ln(R / 10) / 3380 + 1 / 298.15) − 273.15`, returned as tenths of a degree (int16). That is a 10 kΩ NTC with B = 3380.

### Adjustment **[dis 0x835362..0x835398]**

Only while measurement mask bit `0x1000` is set in `[0x20c010]`:

```
v = info[0x34]                       # tenths of °C from the NTC
if v <= 100: nothing is stored
elif v < 360: v = (v - 280) / 8 + 360      # integer, toward zero
else:         v = v + 10
if v <= 345: v = 345
set_temp(v)
```

`set_temp` `0x834B32` **[dis]**: byte = `v − 200` when `201 <= v <= 449`, else 0; kept at `[0x20c0f4]`. So the app's `°C = byte / 10 + 20` is right for the stored byte, but the byte is not the NTC reading: everything below 36.0 °C is squeezed into 34.5..36.9 °C, and 36.0 °C and above gets +1.0 °C.

Checked once **[emu]**: result bytes 13–16 = `1d 0c 27 10` (R = 7.436 kΩ, NTC = 33.0 °C) gave byte `0xa6` (36.6 °C), as the formulas predict.

### When it runs

Second tick `0x8271b2` → at second 0 of a minute, with `[0x208c42]` = 1 and `[0x208c40]` = 3 **[dis 0x8271ea..]**: every `[0x208aa8]` minutes HR (`0x834328`); minute 32 SpO2 (`0x834070`); minute 0 `0x834954`; minute % 30 = 0 → `0x8347be` and the temperature start `0x834BBA`.

`[0x208c42]` is set to 1 by the set-time command `01` (`0x82a8d0`) **[dis] [emu]**. Nothing periodic runs before the phone has set the time since boot.

`0x834BBA` starts a measurement only when all hold **[dis]**:

1. `0x827822()` != 0: bit 4 of the settings byte `[0x208aa9]`, the `3A 03` setting. **It reads 0 on fresh settings in the emulator** (`3A 03 01` → `3a 03 01 00`) **[emu]**; what a real ring has stored is not known.
2. `[0x208c42]` != 0 (time set).
3. `0x8316f6()` != 1 (`[0x20bd34]`): the sleep library's verdict, 1 = the ring is taken for not worn (section 6).
4. `0x828cee()` == 0 (not charging, bit 0 of `[0x209cdc]`).
5. `0x8285f2()` != 0 (day number).

Then it starts mask `0x1000` (`0x833C60`) and a 1 s timer with callback `0x834B50` **[dis]**:

| Second | Action |
|---|---|
| 1–3 | nothing |
| 4–9 | if not worn (`0x835556()` == 0): stop, nothing stored |
| 10 and later | if byte != 0: store it (`0x834A78`) and stop |
| 50 and later, byte still 0 | `set_temp(360 + rand() % 2)`: a made-up 36.0 or 36.1 °C, stored on the next second |

`0x834A78(byte)` **[dis]**: a zero byte is not stored; otherwise 1 byte at offset `(minute of day / 30) + 4` of the day record (descriptor `0x8455B0`, flash `0x87D000`, size `0x1000`), then event `0x27` → notification `73 27 <byte>`.

Seen **[emu]**: with the setting on, time set, the chip model below and `0x834BBA` started by hand, `73 27 a6` arrived 10 s later.

### What leaves a slot 0

- `3A 03` setting off (bit 4 of `[0x208aa9]`).
- Time not set since boot.
- Charging at the half hour.
- Not worn during seconds 4–9.
- The ring was off or resetting at the half hour.

A chip that never gives a reading does not leave 0: after 50 s the firmware stores a random 36.0 or 36.1 °C.

## 3. Wear detection

- The sample handler `0x83518E` takes the wear state from the driver: `info[0xa] = 0x836d1e(info)`, 2 = worn **[dis]**. Not worn sets `[0x20c013]` = 1 and state `[0x20c014]` = 3; worn clears `[0x20c013]`. `0x835556()` returns 1 when `[0x20c013]` == 0.
- The driver decides in `0x836050` from: the proximity byte (result byte 6), an 8-entry history of it compared as two 4-entry sums, the two extra FIFO channels, and the factory calibration span `[0x2089e4] − [0x2089e0]` (30 when that is 0) **[dis 0x8360a0..0x836190]**. The state starts as worn (`0x8360c8`). With `lo` = `[0x2089e0]` and `span` = `[0x2089e4] − lo`: not worn when the proximity byte is below `lo + 0.3 × span` on 3 interrupts, worn again above `lo + 0.4 × span` **[R09-5c; run in `test_r09_logs_a_half_hour_temperature_only_when_worn` on the emulator's made-up span 4..24]**.
- With a constant proximity value the state stayed worn for every value tried (0, 200, 1000, 2000, 3000, 60000) **[emu]**.
- There is no wear state without a running measurement: the chip is stopped between measurements.
- Every periodic module stops when not worn: callers of `0x835556` at `0x833d62`, `0x834020`, `0x8342a2`, `0x834770`, `0x8348f6`, `0x834b6a` **[dis]**.

Over the protocol:

- No wear notification exists. The `73` events are `0x12`, `0x0C` (`73 0C <battery> <charging>`), `0x25`, `0x38`, `0x27` (temperature), `0x28`, `0x2B`, `0x2C` **[dis 0x82C43A]**.
- The only signal is indirect: during a real-time measurement the 1 s timer `0x829F86` sends `69 <type> 01 00` and stops when (not worn or charging) has held for more than 6 s **[dis]**. The same reply is sent at once when charging.
- So wear can be asked only by starting a real-time measurement (`69 01`) and waiting about 7 s for an error byte of `01`.

## 4. Commands

### Dispatch

| | R09 | RY02 |
|---|---|---|
| First-level dispatcher | `0x82B616` (entry `0x82B9A4`) | `0x8286DA` |
| Default reply | `0x82A98E` | `0x827F66` |
| Deferral | `0x82AB6C` (10-entry queue at `0x209d44`) | `0x828070` |
| Second-level dispatcher | `0x82C300` | `0x829120` |

The R09 entry drops a packet when `[0x208c40]` == 1 or the length is not 16 **[dis]**.

R09 first level **[dis]**: `01 05 08 0E 15 18 37 38 39 3A 3B 43 72 77 7A 81 A1 C6 C7 FF` are deferred. Direct handlers: `02`→`0x82b322`, `03`→`0x82a950`, `04`→`0x82b268`, `0A`→`0x82a6bc`, `0C`→`0x82adfe`, `0D`→`0x8346ae`, `10`→`0x82a6a4`, `16`→`0x82aedc`, `19`→`0x82b2d0`, `21`→`0x82acf8`, `25`→`0x82ace8`, `26`→`0x82acbc`, `27`→`0x82b508`, `28`→`0x82b4cc`, `2B`→`0x82a750`, `2C`→`0x82ae84`, `36`→`0x82ae32`, `3C`→`0x82b35a`, `48`→`0x82ac26`, `50`→`0x829b38`, `51`→`0x82b5d4`, `52`→`0x82b57c`, `60`→`0x82ab9a`, `61`→`0x82abe4`, `69`→`0x82b0a8`, `6A`→`0x82af5a`, `7B`→`0x82b3a4`, `7C`→`0x82b51c`, `BF`→`0x82a776`, `C0`→`0x82a7d4`, `C4`→`0x8305e8`, `FE`→`0x843df4`, plus the `90`..`A0` block, `C3`, `CD`, `CE`. No call for `14 B0 C1 C2 C8 C9 CC F0 F1`.

R09 second level **[dis]**: `01`→`0x82a816`, `15`→`0x82bffc`, `18`→`0x82bd64`, `37`→`0x82baea`, `38`→`0x82ba98`, `39`→`0x82ba1e`, `3A`→`0x82bd0c`, `3B`→`0x82bc10`, `43`→`0x82c0ce`, `72`→`0x829e42`, `77`→`0x82bec0`, `7A`→`0x82bb64`, `81`→`0x82be60`, `A1`→`0x828060`, `C7`→`0x832b28`, `FF`→`0x82be9c`, also `08` and `C6`. `05` and `0E` are deferred and then dropped.

### Difference

- R09 only (handler present): `25 26 27 28 51 52 60 72 7A 7B 7C BF C4 C7`.
- `05`: silently dropped on the R09; the RY02 sends its default reply.
- RY02 only: none.

### Real-time `69` (`0x82B0A8`) **[dis]**

Refusals before anything starts:

- charging → `69 <type> 01` (`02` for type 6);
- `[0x2089da]` (u16) == 0 or `[0x2089e8]` == 0 → `69 <type> 02`. These are spans in the factory calibration record (`0x208998`, `0xE4` bytes, loaded from flash at `0x8296cc`, written by the factory command `A1 01` / `A1 02`, `0x828060`). A ring that passed the factory has them; **an empty emulated flash does not, so every `69` answers `02` there** **[emu]**.

| Type | Mask | Note |
|---|---|---|
| `01` | `0x1` | heart rate |
| `03` | `0x20` | |
| `08` | `0x200` | |
| `09` | `0x400` | |
| `0A` | `0x100` | |
| `0B` | `0x1000` | **temperature on demand: new on the R09** |
| `0C` | `0x1301` | combined; reply carries HR, two more values and the temperature byte at offset 8 |
| `0D` | `0x1` | with a duration in bytes 2–3 (minimum 10) |
| `0E` | `0x20` | with a duration in bytes 2–3 (minimum 10) |
| `06` | | sub-commands 1–4 |

Replies come from the 1 s timer `0x829F86` (two packets a second were seen **[emu]**): `69 <type> 00 <value> 00 00 <lo> <hi>` with `[0x20c016]` in bytes 6–7.

- HR: `69 01 00 4c 00 00 13 03` for a fed 75 bpm; the value first appeared 10 s to 25 s after the start **[emu]**.
- `69 0B`: at seconds 51..60, `69 0B 00 <temp byte>`; **a byte below `0x96` (35.0 °C) is replaced by `0xA0 + rand() % 10`** (36.0..36.9 °C) **[dis]**. Not run that long in the emulator.
- Other types except `0A` and `0B`: a zero value is replaced by `0x5F + rand() % 4` **[dis]**.

There is no command for temperature units or calibration **[dis: none in either dispatch table]**.

### Settings byte `[0x208aa9]`

Bit 1 = `2C`, bit 2 = `36`, bit 3 = `38`, bit 4 = `3A 03` **[dis]**. Fresh value `0x60` **[emu]**.

| Command | Read | Write | Evidence |
|---|---|---|---|
| `2C` (`0x82AE84`) | `2C 01` → `2c 01 <bit 1> <[0x208aaa]>` | `2C 02 <enable> <x>`: bit 1 = byte 2, byte 3 stored unchecked in `[0x208aaa]`; reply is the request echoed | [dis] [emu] |
| `36` (`0x82AE32`) | `36 01` → `36 01 <bit 2>` | **any sub-command other than 1 writes**: bit 2 = (byte 2 == 1); reply `36 <sub> <byte 2>` | [dis] |
| `38` (`0x82BA98`) | `38 01` → `38 01 <bit 3>` | same shape as `36`, on bit 3 | [dis] [emu read] |
| `3A` (`0x82BD0C`) | `3A 03 01` → `3a 03 01 <bit 4>` | `3A 03 02 <v>`: bit 4 = (v != 0); reply is the request echoed. Other sub-commands: no reply | [dis] [emu] |

### `2C 02 01 00`

- Byte 3 is a stored value, default `0x1E` (30): `2C 01` on fresh settings → `2c 01 00 1e` **[emu]**.
- `2C 02 01 00` stores 0: the next `2C 01` → `2c 01 01 00` **[emu]**.
- Nothing in the image uses the value: the only readers of `[0x208aaa]` are the `2C 01` reply and the default fixer `0x8340c8`, which turns `0xFF` into `0x1E` **[dis, scan of literal loads]**. SpO2 runs at minute 32 of each hour whatever it holds **[dis]**.
- So zero is harmless to the firmware. It changes only what `2C 01` reads back; another app that shows that byte as an interval would show 0. Sending `2C 02 01 1E` keeps the stock value **[inf]**.

### What the Android app should not send

- `36 <sub>` or `38 <sub>` with a sub-command other than `01` or `02`: it is taken as a write, and a byte 2 other than 1 turns the setting off.
- `C5 01`: sets `[0x208c43]` = 1, which turns on a debug stream of `C5` packets with raw sensor values (`0x83527c`, `0x835528`); `C5 <other>` turns it off **[dis 0x82b97e]**.
- `A1 01`: starts the factory calibration and **zeroes the calibration spans first** (`0x828108..0x828112`); if it never finishes, every later `69` answers `02` **[dis]**.
- `C3`, `C4`, `C7`, `FF`, `FE`: firmware update, reset or factory paths. `FE` writes a made-up sleep session over the stored one and `FF 66 66` is the factory reset: `docs/FIRMWARE-R09.md` section 7.2, "Never send to a ring".
- `69 0B` is safe but its reply is not a measurement when the reading is under 35.0 °C.
- Enable periodic temperature with `3A 03 02 01`; `2C 02 01`, `36 02 01`, `38 02 01` zero-padded are fine.

## 5. The smallest chip model

Verified in a scratch run **[emu]**: 75 bpm fed → `69 01 00 4c …`; NTC ratio for 33.0 °C fed → `73 27 a6`.

Registers the model must answer:

| Reg | Value |
|---|---|
| `0x00`, `0x01` | `0x25`, `0x10` |
| `0x02`..`0x04` | `04`, `00`, FIFO write index |
| `0x05`..`0x08` | counter high, low, high, low; counter = (emulated ms × 20.4288) & `0xFFFF` |
| `0x09`..`0x19` | 17 result bytes: all 0 except byte 6 = proximity sample >> 8, bytes 13–14 = numerator, 15–16 = denominator |
| `0xFE` | write: FIFO read index |
| `0xFF` | read: FIFO bytes from that index, wrapping at `0x80` |
| everything else | plain store: writes kept, reads return the last write |

Behaviour:

1. On `W 7b 5a` start a 200 ms timer; on `W 7b 00` stop it and reset the FIFO write index.
2. Each tick: append one 16-byte frame (5 big-endian PPG samples at 25 Hz, extra 1, extra 2, proximity), update regs 2–8 and the result block, then `raise_pin(29)`.
3. PPG used: `20000 + 600 × sin(2π × bpm / 60 × t)`; extras `1000`; proximity `3000` (worn).
4. Temperature: numerator / denominator = `exp(3380 × (1/(T+273.15) − 1/298.15))`, for example `0x1d0c` / `0x2710` for 33.0 °C. The stored byte follows section 2 (33.0 °C → `0xa6`).

Sketch of the tick (register dict `r` is the emulator's store for device `0x33`):

```python
def tick():
    for _ in range(5):
        put(20000 + 600 * math.sin(2 * math.pi * bpm / 60 * n / 25)); n += 1
    put(1000); put(1000); put(prox)                    # put = big-endian u16 into fifo[wr], wr = (wr + 2) % 0x80
    r[2], r[3], r[4] = 0x04, 0, wr
    c = int(e.now * 20.4288) & 0xFFFF
    r[5], r[6], r[7], r[8] = c >> 8, c & 0xFF, c >> 8, c & 0xFF
    r[9:26] = result                                   # result[6] = prox >> 8, result[13:17] = num, den
    rd = r.get(0xFE, 0)
    for k in range(0x80): r[0xFF + k] = fifo[(rd + k) % 0x80]
    e.raise_pin(29)
```

What the emulator needs besides the chip:

- **Factory calibration gate**: write a nonzero u16 at `0x2089da` and a nonzero u32 at `0x2089e8` after boot (or model the flash record), or `69` always answers `02` **[emu]**.
- **Time set**: send `01` after the phone is connected. (Under the real kernel the first write got no answer: the emulator ran the write callback before the app task had handled CONNECTED. Fixed for the R09 image in `Emu.ble_write`, R09-12.)
- **Half-hour path**: the emulator raises the image's RTC comparator interrupt (`Emu.rtc_arm`, R09-5c), so the minute tick runs and starts every scheduled measurement by itself; nothing is started by hand. The RTC counter must also move between two reads (section 6, "Clock").
- **Setting**: send `3A 03 02 01` first.

## 6. The other logs (R09-12)

All **[emu]** on the stock image with nothing written from Python (`test_r09_day_*`, one worn night), addresses **[dis]**.

| Data | Command | Path | Emulator |
|---|---|---|---|
| Heart-rate log | `15 <day timestamp>` → `15 00 18 05` + 23 packets, 288 five-minute slots (`0x82BFFC`; record at `0x878000`, descriptor `0x845560`) | start `0x834328` (setting `16`, time set, `[0x208c40]` == 3, not "not worn", not charging), mask `0x10`, 1 s timer `0x83428C`: stops in seconds 4..14 if not worn; takes `0x83556C()` from 15 s when the algorithm is ready, at 50 s at the latest; awake: below 40 → random 40..49, above 120 with little motion → random 95..104; stored by `0x8341EC` (values outside 40..220 read back as 0), event `73 01` | works: 55 fed → 56 in every slot of the night |
| HRV | `39` → `39 00 05 1e` + 4 packets | event `73 2b <value>`; stored on the hour | entries appear; values not checked |
| Stress | `37` → `37 00 05 1e` + 4 packets | event `73 2c <value>`; every half hour | entries appear; values not checked |
| SpO2 | `BC 2A` → per day `<days ago>` + 24 (low, high) pairs | hourly | entries 94..99 appear; the fake light carries no red / infrared difference, so the number means nothing |
| Steps | `43 <days ago> 0f 00 5f 01` → `43 f0 <n> 01` + n hourly records (`0x82C0CE`, `0x8314B4`; flash `0x874000`) | every accelerometer sample goes to the step library `0x8437EC(x, y, z)` | works with a walking motion (`Emu.walk_hz`): 3592 counted for 3600 fed. The spinning default motion counts 0 |
| Sleep | `BC 27` → `<days> <days ago> <length> <start minute> <end minute>` + (stage, minutes) pairs (`0x82ED24`, `0x8314C4`) | sleep library, per minute `0x844000`, state block `0x20CDB0` | works: 23:02..07:00 for a night in bed 23:00..07:00, stages 2 / 3 / 4 |
| Temperature | `BC 25` | section 2 | works, every half hour of the night |
| Battery | `03` → `03 <percent> <charging>` | charger chip status, I2C `0x07` register 8: bit 1 power present (`0x8291B8`), bits 3..4 charge state (`0x829270`; MP2662: 2 charging, 3 done, which the image needs to show 100 %, `0x8294A4`), read at boot (`0x8292CE`) and after its interrupt on GPIO 13 (`0x82934C`) | `Emu.charging`: event `73 0c 29 01`, `03 29 01`; `A1 04` → `A1 FF`, `69 01` → `69 01 01`, no measurement at the half hour |

**Clock.** `0x8279EE` computes `[0x208be0] + [0x209ca0] + (RTC counter − [0x208be4]) / 32768` and takes a counter not above the value the minute handler `0x82792E` latched for a wrapped one (+131071 s). The emulator's counter used to stand still while code ran, so every record written in the minute tick landed two days ahead and `15` answered `15 ff`. Now each read of the counter is at least one count after the last (R09 image only).

**The sleep library decides "not worn" too** (`0x8316F6()` = `[0x20BD34]`, set at `0x831408` from the state at `0x20CDB0`): state 0 awake, 1 not worn or idle, 2 / 3 / 4 sleep stages, 5 ending. State 1 closes the heart-rate, temperature and SpO2 gates whatever the optical chip says. What moves it:
- Motion per minute `[+0x24]` comes from `0x843FA4(0, n)`, called by the accelerometer poll `0x832E50` with the motion library's byte `0x8438C4()`; steps from `0x843FA4(1, n)`.
- `[+0x16]` counts minutes in a row with motion ≤ 1. Above 85 when sleep would start → state 1 (`0x8445CC`). Above 150 while asleep → state 1, event 7, the session dropped (`0x844384`, `0x844A40`). A ring lying perfectly still is a ring on a table.
- Sleep starts (`0x84458A`, state 2) after the calm minutes of the time class (`0x844850`, table `0x8460E9`: night 23:00..08:00 46 minutes) and only when the pulse `0x83556C()` is at most the baseline `[0x20CDE2]` (default 58) + 2.
- So the emulated night needs a pulse of 60 or less and some movement: `Emu.turn()` every 20 minutes (3 s of motion, a new resting angle). Made up; what a real sleeper's ring records is not known here.

**Motion leaks into the pulse.** The sample handler feeds the accelerometer samples to the pulse algorithm (`0x834E4C`). With the walking motion a fed 55 is logged as 77..83; still, it is exact. This is the image's own motion handling, not the model.

## Not done

- SpO2, HRV and stress: the scheduled measurements run on the model and store entries (section 6), but their frame layouts were not traced and the stored values were not checked against anything. Heart rate (mask `0x1`, `0x10`) and temperature (`0x1000`) are the verified ones.
- The mapping from measurement mask to driver mode, and the meaning of each `0x40`..`0x57` configuration bit.
- The `69 0B` final reply and a `BC 25` read-back of the stored slot were not run.
- Chip identification is by the driver strings only; no datasheet was consulted.
