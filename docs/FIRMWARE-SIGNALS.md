# Firmware signals: what the rings measure, and what is lost before the phone

Scope: Colmi R02 (hardware `RY02_V3.0`, stock `RY02_3.00.33`) and Colmi R09 (hardware `RT09_V3.1`, stock `RT09_3.10.22`).
Both are RTL8762E with the same ROM. Analysis only; nothing here was sent to a ring.

Evidence marks, on every statement:

| Mark | Meaning |
|---|---|
| **[C]** | seen in code (image address given; details in `docs/FIRMWARE.md`, `docs/FIRMWARE-R09.md`, `emu/R09-optical.md`) |
| **[E]** | seen in the emulator (`emu/ringemu.py`, stock image, `model` kernel, blank storage; one-off runs for this document) |
| **[R]** | seen on a real ring (earlier ledger work or a file in `recordings/`) |
| **[G]** | guess |

Three findings change the plan, so they come first:

| Finding | Ring | Mark |
|---|---|---|
| Every `69` real-time reply already carries the last beat interval in ms (bytes 6..7 counted from 0, little-endian). The app reads only byte 3. `69 0A` streams it for about 61 s instead of 30 s, and sent again every 40 s it runs on without a gap. | R09 | **[E]** 60 bpm model gives 981, 80 bpm gives 756..811 (a second run: 708..764); RAM `0x208610` holds 1000 / 750 |
| `C5 01` turns on a stock debug stream: one `C5` packet per optical sample during any measurement. No patch needed. | R09: 25 packets/s, raw 16-bit sample. RY02: about 10 packets/s, a processed value plus pulse | **[E]** R09 290 packets in 12 s; RY02 297 in 30 s |
| The stock "HR every N minutes" setting with N=1 measures every minute but rewrites a whole 4 KB flash page for most samples, because the log has 5-minute slots. | R09 | **[E]** `16 02 01 01`: 4096-byte writes at `0x878000` about 4 times in 5 minutes |

---

## 1. Sensors

### 1.1 Parts

| Part | RY02 | R09 | Mark |
|---|---|---|---|
| SoC | RTL8762E, 104 KB RAM, 512 KB flash | RTL8762ESF QFN24, 40 MHz crystal, internal 32 kHz RC | **[C]**, R09 package **[R]** (FCC photos) |
| Optical chip | I2C `0x44`, ID bits `0x27` in register 0. Part not named anywhere in the image. | Vcare VC30F family, I2C `0x33`, ID `0x25` / `0x10`; driver strings `core30fx_v0.23`, `vc30fx_sc` | **[C]**; RY02 part name is **[G]** (a Tianyihexin HX39xx-type chip) |
| LEDs | at least 2 light paths: HR set and SpO2 set use different drive registers (`0x26` vs `0x27`) | green for HR, red + IR for SpO2; 3 physical, 2 logical channels | RY02 **[E]**; R09 datasheet + **[C]** |
| Sample width | 3 bytes: bits 0..20 reading, bits 21..22 channel tag | 16-bit big-endian per slot | **[C]**, RY02 also **[R]** (light recordings) |
| Chip FIFO | count register `0x40`, data `0x41` | 128 bytes; write index reg `0x02`, read index `0xFE`, data `0xFF` | **[C]** |
| Sample rate | 25.1 samples/s per channel in every mode | 25 samples/s (40 ms step at `0x834EF8`); divider registers `0x4D/0x4E = 0x031F` | RY02 **[R]**; R09 **[C]**; "799+1 divides 20 kHz" is **[G]** |
| How it is read | 320 ms drain timer (`0x8302C0`), about 8 samples per channel a tick | interrupt GPIO 29 every 5 samples (200 ms) → `0x83384C` → hub task → `0x83518E` | **[C]** |
| Accelerometer | LIS3DH-register part, I2C `0x19`, 25 Hz (`0x20 = 0x37`), ±4 g, 10-bit, 8 mg per step, interrupt GPIO 22 | same register set at `0x19`; real part unknown (the image treats any ID but `0x44` as `0x11`) | **[C]**; RY02 rate 23..25 samples/s **[R]** |
| Accelerometer use | wake on motion; batch read `0x82DBBC` into an 82-sample ring at `0x20BA48`; back to tap-wait about 5 s after movement stops | same: batch read `0x8321D8`, ring at `0x20BDC8`, still decision `0x832E76` | **[C]**; R09 **[E]**: 1.5 FIFO reads/s while moving, 4..6 per minute while lying still with one turn per 20 min |
| Temperature | none | 10 kΩ NTC (B=3380) driven by the VC30F constant-current pin; read from the chip's result block (reg `0x09`, bytes 13..16) | **[C]** + **[R]** (board photos) |
| Charger | I2C `0x07`, MP2662-style traffic | MPS MP2662 at `0x07`; status reg `0x08` (bit 1 power good, bits 4..3 charge state); interrupt GPIO 13 | **[C]** |
| Battery | capacity unknown | cell marked 3.7 V 14 mAh | R09 **[R]**; RY02 17 mAh is **[G]** |
| Battery reading | SoC ADC, 10 reads once a minute in `qc_app` | same; table `0x844E98`: 3150 mV = 0 %, 4080 mV = 100 %; on charger counts up about 1.5 %/min (`0x828A1A`) instead of measuring | **[C]**; once a minute **[R]** on RY02 |
| Anything else on the bus | nothing found | only `0x07`, `0x19`, `0x33` answer; no touch part | R09 **[R]** (dump) + **[C]** |

### 1.2 Optical settings per mode

Register values the stock image writes at the start of each mode. LED current is not known for either chip: no public register map (see "Not determined").

| Mode | RY02 registers that differ **[E]** | RY02 on time | R09 config `0x40..0x57` **[E]** | R09 on time |
|---|---|---|---|---|
| Spot HR `69 01` | `23=AF 26=06 27=00 2A=20 2B=10 3D=83` | 30.5 s **[C]** | `90 15 40 95 .. 93 95 0B B5 C8 03 1F 04 00 A6 27 F2 04 BE 3F` | 30.5 s **[E]** |
| Automatic HR (every N min) | same set as spot HR **[C]** | about 15 s **[C]** | same as spot HR | 15.0 s **[E]** |
| SpO2 `69 03` and automatic | `23=7F 26=00 27=06 2A=02 2B=42 3D=80` | 30.5 s live | `94 95 40 95 94 55 40 95 .. 01 A9 ..` (`0x40`, `0x41`, `0x50`, `0x51` differ) | live 30.5 s; automatic 66 s **[E]** |
| HRV `69 0A` | HR set | until the value exists: 46..50.5 s after the command **[E]** | HR set | about 61 s after the command **[E]** |
| Stress `69 08` | HR set | 30.5 s | HR set | 30.5 s; automatic 52 s with temperature **[E]** |
| `69 09` | SpO2 set | 30.5 s | HR set | 30.5 s |
| Temperature `69 0B` | none | none | HR set (same bytes); NTC is read inside the HR frame | 30.5 s live; 10 s inside the half-hour slot **[E]** |
| Combined `69 0C` | HR set; reply = pulse only | 30.5 s | HR set; reply = pulse, beat interval, temperature, two more bytes | about 61 s after the command **[E]** |
| Raw `A1 04` | `23=BF 28=F0 29=F0 2B=14` | until `A1 05` | `0x42=7F 0x46=7F 0x52=2E` | until `A1 05` |
| Wear check | 2.5 s check (`0x82F608`) | 2.5 s | 6-byte not-worn frame; one 2.5 s start seen at 23:23 | 2.5 s **[E]** |

Reading of the table: on R09 one register set serves HR, HRV, stress and temperature, so each of them can be had from any HR measurement **[E]**. On RY02 registers `0x26`/`0x27` swap between the HR and SpO2 sets, so they are very likely the two LED drive levels **[G]**.

R09 frame formats **[C]**: HR/temperature 16 bytes (5 pulse samples + 2 extras + proximity); SpO2 26 bytes (5 × 2 channels + 3), read two frames at a time; not worn 6 bytes.

---

## 2. Duty cycle

Settings as the app sets them: HR every 5 min (`16 02 01 05`), `2C`, `36`, `38` on, R09 also `3A 03` on.

### 2.1 R09, worn, stock **[E]** (160 simulated minutes, 22:30 to 01:10, walking until 23:00, then lying still)

| When | What runs | Optical on | Flash written |
|---|---|---|---|
| every 5 minutes | HR | 15.0 s | 1 byte at `0x878000` + slot |
| minute 0 and 30 | HR + temperature (value stored at second 10) + stress (stored at second 52) | 52 s | 1 byte temperature (`0x87D000`), 1 byte stress (`0x87B000`) |
| minute 0 | the above + HRV (stored at second 61) | 61 s | 1 byte (`0x87C000`); also the hour's SpO2 pair (`0x877000`) and activity record (12 bytes, `0x874000`) |
| minute 32 | SpO2, its own register set | 66 s | 2 bytes an hour (min, max), written at the next hour |
| asleep | no change in cadence or length; the gates only close when the sleep library says "not worn" | same | same |

Optical seconds per day, worn: 240 × 15 + 24 × 52 + 24 × 61 + 24 × 66 = **7,896 s = 2.2 h = 9.1 %** **[E]**. Of that, 6,312 s uses the green HR set and carries a full 25 Hz pulse wave that is used for one number and dropped.

Not worn **[C]**: each scheduled HR start runs until seconds 4..14, sees "not worn" and stops; on the charger a measurement is refused. So an unworn ring off the charger still lights the LED 288 times a day for 4 s or more: about 20 min a day of waste **[G]** (the 4 s is code, the total is arithmetic).

### 2.2 RY02 **[C]**, **[R]**

| When | What runs | Mark |
|---|---|---|
| every 5 minutes | HR, about 15 s, one byte to `0x878000` | **[C]** `0x82FB28`, `0x82FA60`; cadence **[R]** |
| SpO2, HRV, stress automatic | present (settings `2C`, `36`, `38`); cadence not measured here | **[C]** only |
| not worn | one 2.5 s check a minute, up to 6 times; while worn, one check every 30 minutes | **[C]** `0x82F608` |
| accelerometer | wake on motion; 44 flash writes and 317 bytes in a simulated day | **[E]** (earlier work) |

My RY02 schedule run (75 minutes with a minute interrupt injected) started no measurement, so the RY02 day is not reproduced here; see "Not determined".

### 2.3 Power, rough

All of this is **[G]**: neither chip's LED current is known and the emulator has no power model.

| Quantity | Value | Basis |
|---|---|---|
| R09 battery | 14 mAh | **[R]** cell marking |
| Average ring current if a charge lasts 4 days | 0.15 mA | **[G]** |
| Optical front end while measuring | 0.3..1 mA average | **[G]** typical for a pulsed green LED at 25 Hz |
| Stock optical cost per day (2.2 h) | 0.7..2.2 mAh = 5..16 % of the cell | **[G]** |
| HR set on all night (8 h) | 2.4..8 mAh = 17..57 % of the cell per night | **[G]** |
| HR 60 s every 5 min at night instead of 15 s | adds 1.2 h: 0.4..1.2 mAh per night | **[G]** |
| Temperature at every 5-minute HR | no extra optical time (same register set) | **[E]** for "same set", cost **[G]** |

The first real measurement to make before any dense mode: one night with `69 0A` running from the phone, battery percent before and after.

---

## 3. What the firmware computes and throws away

| Signal | RY02 | R09 | Reaches the phone today? | Mark |
|---|---|---|---|---|
| Raw pulse wave, 25 Hz | chip FIFO → batch `0x830898` → algorithm `0x839DC4` | frames → `0x83518E` → `0x834E4C` | only with our light copy (`A1 0A`/`0C`), or stock `C5 01` (unused) | **[C]**, **[E]**; RY02 light copy **[R]** |
| Beat interval, ms | not located; not in any `69` reply (bytes 4..14 are zero) **[E]** | `0x208610` (u32), sent in bytes 6..7 (counted from 0) of every `69` reply | sent, app ignores it | **[E]** |
| Last 20 pulse values | not located | 20 × u32 at `0x20D034..0x20D080` | no | **[E]** (all 60 vs all 80 in two runs) |
| Pulse (current) | work area G=`0x208500` | `0x208560`, `0x20C012`, `0x20C01C` | yes, after substitution (below) | **[E]** |
| Signal quality / confidence / perfusion | not located | not located; `dev[0xe]` gain index and table `0x8455BC` exist | no | **[C]** for the gain index only |
| Raw SpO2 ratio | not located | library `spo2_VC30F_S_int_limit_ed01` (`0x847870`); internals not traced | no; only hourly min and max | **[C]** |
| HRV value | `69 0A` byte 3 | library `VC_HRV_16Bit_integration_6.0_addRMSSD` (`0x84754C`): an RMSSD exists by name | one byte an hour | **[C]** |
| Motion level used to reject | off-finger flag `0x20BC87`; replacement logic `0x82D120`, `0x82CF40` | motion byte `0x8438C4()` fed to the pulse algorithm at `0x834E4C` (walking turns a fed 55 into 77..83) | no (our motion log carries a separate level) | **[C]**, R09 effect **[E]** (earlier work) |
| Per-minute activity counts | step library per sample | `0x843FA4(0,n)` motion per minute, `0x843FA4(1,n)` steps | hourly 12-byte record only | **[C]** |
| Sleep inputs | not traced | per-minute routine `0x844000`; state block `0x20CDB0`; calm-minute thresholds table `0x8460E9` (night 46 min); pulse baseline `[0x20CDE2]` (default 58) + 2 | stages only (`BC 27`), minute resolution inside the session | **[C]** |
| Step detector internals | library | `0x8437EC(x,y,z)` per sample | counts only | **[C]** |
| Temperature raw | none | raw NTC in tenths °C, int16 at `0x208580` | no | **[C]**, **[E]** |
| Temperature sent | none | adjusted: below 36.0 squeezed into 34.5..36.9, 36.0 and above gets +1.0; one byte = value − 20.0 | yes, the adjusted one | **[C]** `0x835362..0x835398`; **[E]** 33.0 °C in gives `A6` (36.6) |
| Wear values | optical reading `0x20D5DC` against 800 / 1000; wear byte `0x20847D` | proximity byte against the factory span `[0x2089E0]..[0x2089E4]`; verdict `0x208556` | RY02 through our `A1 0F`; R09 no | **[C]** |
| Battery mV | ADC value | ADC value | percent only (`03`) | **[C]** |

Values the stock firmware invents. Each one is data the app currently stores as measured:

| Invented value | RY02 | R09 | Mark |
|---|---|---|---|
| Pulse below 40 logged as random 40..49 | yes | yes (awake) | **[C]** |
| Pulse above 100/120 replaced by random 90..99 / 95..104 | yes: 100 and up asleep; above 120 awake with fewer than 30 steps in two minutes and no workout | above 120 with little motion | **[C]**, **[E]** |
| Real-time reply of 0 replaced by `0x5F + rand%4` | yes, except type `0A` (`0x827940`); a pulse outside 40..220 is zeroed first | yes, except types `0A`, `0B` | **[C]** `0x829F86`, **[E]** |
| Temperature: no value by second 50 → random 36.0 / 36.1 | none | yes | **[C]** `0x834B50` |
| `69 0B` below 35.0 °C → random 36.0..36.9 | none | yes | **[C]** |
| `69 0C` bytes 9..10 (`7A 50` = 122 / 80) look like a blood pressure pair with no sensor behind it | not seen | yes | bytes **[E]**, meaning **[G]** |

---

## 4. Storage

### 4.1 History areas **[C]** (descriptors RY02 `0x83E22C`, R09 `0x845500`; third word = day slot size and half size), slot use **[E]** on R09

| Area | Holds | Cadence | Day slot | Slots | RY02 / R09 |
|---|---|---|---|---|---|
| `0x872000` 8 KB | erased at first boot, use not traced | | | | both |
| `0x874000` 8 KB | activity: 12-byte record an hour | hourly | `0x200` | 16 | both |
| `0x876000` | sleep sessions | per session | `0x80` | RY02 4 KB; R09 2 KB + a second 2 KB area at `0x876800` | differ |
| `0x877000` 4 KB | SpO2: 2 bytes an hour (min, max) | hourly | `0x80` | 32 | both; "SpO2" **[E]** from the values 95..99, so partly **[G]** |
| `0x878000` 8 KB | HR log: 1 byte per 5-minute slot, 288 a day | 5 min | `0x200` | 16 | both |
| `0x87A000` 4 KB | not named | | | | both |
| `0x87B000` 4 KB | stress: 1 byte per half hour | 30 min | `0x100` | 16 | both |
| `0x87C000` 4 KB | HRV: 1 byte | hourly on R09 **[E]** | `0x100` | 16 | both |
| `0x87D000` 4 KB | temperature: 1 byte per half hour | 30 min | `0x100` | 16 | R09 only (on RY02 this is the start of our motion log) |
| motion log (ours) | 4 bytes a minute | 1 min | 62 min a page | RY02 48 pages (33 h); R09 32 pages (16.5 h) | patched builds |

Days kept: 16 slots are **[C]**; the app reads 7 days **[R]**. Whether all 16 are served was not checked.

A worn R09 night writes 173 times, 299 bytes, with no erase; an RY02 day 44 writes, 317 bytes **[E]** (earlier work).

### 4.2 Free space

| Space | RY02 | R09 | Mark |
|---|---|---|---|
| Code room after stock | 55,164 bytes (image ends `0x83F884`, staging at `0x84D000`) | 9,876 bytes (stock ends `0x84796C`, slot ends `0x84A000`) | **[C]** |
| Code room after our latest build | 52,384 bytes (`ca0009` and `ca0010` end `0x840360`) | **6,908 bytes** (`ca0004` ends `0x848504`) | **[C]** |
| RAM free after our patches | 3,660 bytes (`0x20DDB4..0x20EC00`) | **864 bytes** (`0x20E8A0..0x20EC00`); power-up noise on a ring, must be cleared | **[C]**, noise **[R]** (dump) |
| Heap | not measured | 264 bytes free, 104 lowest: a patch must not allocate | **[R]** (dump) |
| Flash for new logs | `0x872000` (8 KB) and `0x87A000` (4 KB) if truly unused; else share the motion log | same two areas; motion log is 8 KB | **[C]** that they are declared; "unused" is **[G]** |

R09 is the tight ring: 6.9 KB of code and 864 bytes of RAM decide what fits.

### 4.3 Cost of denser logs

| Log | Bytes | Fits? | Mark |
|---|---|---|---|
| HR every minute, 8 h night, 1 byte | 480 a night; a 4 KB page holds 8 nights | yes, in its own area. Not through the stock setting: see the page rewrite finding at the top | arithmetic; rewrite **[E]** |
| Beat intervals, every beat, 1 byte each (8 ms steps) | about 3.6 KB an hour, 29 KB a night | no. Either stream live (`69 0A`) or store a summary | **[G]** |
| Beat summary: RMSSD + mean interval + beat count per 5 minutes | 4 bytes × 96 = 384 a night | yes | **[G]** |
| Temperature every 5 minutes, raw int16 | 576 a day; a 4 KB page holds 7 days | yes | arithmetic |
| Quality byte beside each HR sample | 288 a day | yes | arithmetic |

Each new 4 KB area costs one page erase per fill; the motion log code already has the write-then-erase-next pattern to copy **[C]**.

---

## 5. Commands

Full byte tables with handler addresses are in `docs/FIRMWARE.md` (73 rows) and `docs/FIRMWARE-R09.md` §7.1 (81 rows). This part sorts them by use. Dispatchers **[C]**: RY02 `0x8286DA` (second level `0x829120`), R09 `0x82B616` (second level `0x82C300`). Unknown bytes answer `<byte|0x80> EE`.

### 5.1 V1 channel (`6e40…`, 16-byte packets)

| Bytes | What | Used by the app | Mark |
|---|---|---|---|
| `01` | set clock | yes | **[R]** |
| `03` | battery percent, charging | yes | **[R]** |
| `15` | HR log of a day | yes | **[R]** |
| `16` | HR log setting (on, minutes) | yes | **[R]** |
| `2C`, `36`, `38` | automatic SpO2 / stress / HRV on-off | yes | **[C]** bits 1..3 of the settings byte |
| `3A 03` | temperature logging (R09) | yes | **[C]** bit 4 |
| `37`, `39` | stress, HRV history | yes | **[R]** |
| `43` | activity history | yes | **[R]** |
| `69 01` / `6A` | live HR start / stop | yes (byte 3 only) | **[R]** |
| `69 03`, `08`, `09` | live SpO2, stress, a third value | no | **[E]** |
| `69 0A` | live HRV: reply every 0.5 s; ends by itself about 61 s after the command (started at second 3, chip off in second 64), sent again every 40 s it ran 197 s with a reply in every second; `6A 0A` stops it at once; a dropped connection does not stop it, the same 61 s does; R09 carries beat interval ms; byte 3 is 0 until the last reply (`20` in the run). RY02: one answer at once, the next reply 25.5 s later, then every 0.5 s; bytes 4..14 zero (no beat interval); ends with the HRV value, 46..50.5 s after the command; `6A 0A` stops it at once, unanswered (`docs/FIRMWARE.md` "Honest pulse") | no | **[E]** |
| `69 0B` | live temperature (R09) | no | **[E]** reply `A6` |
| `69 0C` | combined: R09 pulse (byte 3) + interval (6..7) + temperature (8) + 2 bytes (9..10); ends by itself after about 61 s like `69 0A`; the last reply also fills bytes 4..5 (`25 30` in the run, not traced) | no | **[E]** |
| `69 0D`, `0E` | timed variants with a duration byte; a second record stream is built at `0x835314` (sequence, pulse, three 16-bit values) and sent by `0x82C5AC` | no | **[C]** only, not run |
| `69 06 01..04` | sub 1 and 3 start the HR set and reply with pulse, no limit; 2 and 4 stop | no | **[E]** |
| `73 xx` | events from the ring: `01` HR, `0C` battery, `12`, `25`, `27` temperature, `28`, `2B` HRV, `2C` stress, `38` | received | **[C]** `0x82C43A`, `73 12` **[E]** |
| `A1 04` / `05` | raw stream, 1 packet a second per kind (`A1 01` SpO2, `02` PPG, `03` accel; R09 also `05`) | yes (too slow to be useful) | **[R]** |
| `A1 03` | one raw set | no | **[C]** |
| `A1 02`, R09 `A1 07`, `08` | not traced | no | **[C]** |
| `A1 01`, `A1 06` | factory calibration; both zero the wear spans. **Never send.** | no | **[C]** |
| `A1 05`/`14`, `07`/`15`, `08`/`16`, `09..13` | ours: samples, motion-only, double tap, light copy, motion log, wear, peek, crash, AON, fault select (R09 numbers after the slash) | yes | patched builds |
| `C5 01` | debug stream on: one `C5` packet per optical sample while a measurement runs (R09 flag `[0x208C43]`, sender `0x82A616` from `0x83527C` / `0x835528`) | **no: the best unused command** | **[E]** both rings |
| `C5` packet, R09 | byte 1..2 raw sample (LE; the model's 20000 comes back), byte 11 proximity high byte | | **[E]** |
| `C5` packet, RY02 | bytes 1..2 a value moving between about 2,600 and 11,000, bytes 3..4 `FF 7F`, byte 11 pulse | | bytes **[E]**, meaning **[G]** |
| `C3 a b`, `C8 n` | not traced (`0x82CF56`, `0x82F212`); no reply in the emulator | no | **[E]** |
| R09 `27`, `28`, `51`, `52`, `60`, `7B` | answer `<byte> 00 …` to an empty request; purpose not traced | no | **[E]** |
| R09 `05`, `7C` | no reply to an empty request | no | **[E]** |
| R09 `25`, `26`, `72`, `7A`, `BF`, `C4`, `C7` | R09-only, described in `docs/FIRMWARE-R09.md` | no | **[C]** |
| `90..A0` | factory block | no | **[C]** |
| `FE <minutes>`, `FF 66 66` | **never send** (see `docs/FIRMWARE.md`) | no | **[C]** |

### 5.2 V2 channel (`de5bf…`, `BC <kind> <len> <crc16> payload`)

| Kind | What | Used | Mark |
|---|---|---|---|
| `BC 25` | temperature history (R09) | yes | **[C]** |
| `BC 27` | sleep sessions (`0x82ED24`) | yes | **[R]** |
| `BC 2A` | SpO2 history | yes | **[R]** |
| update types 2..5 | firmware transfer (`0x82E19A..0x82E3FE`) | yes | **[E]** |
| other kinds | the V2 kind table was not mapped | | not determined |

---

## 6. How far the emulator can be trusted for sensor behaviour

| Part | Real or model | Consequence |
|---|---|---|
| Firmware code, vendor libraries, ROM heap / FTL / image check | real code **[E]** | schedule, gates, flash layout, packet formats, patch code paths are trustworthy |
| Kernel | `model` (no time passes while code runs) or `real` (ROM FreeRTOS) | timing between tasks is not the ring's; a race found only on a ring stays possible |
| Optical signal, R09 | model: clean sine `20000 + 600·sin`, no noise, no red/IR difference, extras fixed at 1000, proximity two fixed values, 16-byte frames only | pulse and beat-interval plumbing can be checked; SpO2 values, quality, perfusion, motion rejection cannot |
| Optical signal, RY02 | model: sine on a fixed level; `PPG_STEP_MS = 17.24` was found by trial; always worn | same; SpO2 gives no value at all **[E]** |
| Motion | invented patterns; **`Emu.recording` already replays a list of (x, y, z) mg samples** | recorded motion files can be replayed today |
| Temperature | `--skin` sets the NTC | adjustment curve and logging are checkable |
| Battery | `battery_mv`; with the dump's calibration the path does not match | percent logic only |
| Random numbers | constant | the invented values show up as fixed numbers |
| Radio, link layer, sleep (DLPS), flash timing | model | throughput, connection interval, MTU, power: ring only |
| Speed | 160 simulated minutes in 20 s **[E]** | a whole recorded night replays in about a minute |

### 6.1 Where each candidate of part 7 can be checked

| Candidate | Emulator as is | Needs a replayed recording | Ring only |
|---|---|---|---|
| A1 beat interval from `69` replies | format | realistic interval spread | values on a finger |
| A2 `C5 01` stream | format, rate | | whether the link carries 25 packets/s |
| B1 honest values | yes, fully | | |
| B2 raw temperature every 5 min | yes (`--skin`) | | sensor noise, self-heating |
| B3 night beat summary | arithmetic on a clean sine | yes: real pulse wave | power |
| B4 minute HR at night | storage and schedule | | power |
| B5 quality byte | no (not located) | yes | yes |
| C1..C4 optimisations | gating logic | not-worn optical frames | power, throughput |

### 6.2 Smallest replay harness (proposal, not built)

| Piece | What it is | Size |
|---|---|---|
| Motion | load a `recordings/circa-motion-*.csv` (columns `x_mg, y_mg, z_mg`, 25.1 Hz) into `Emu.recording` | exists; a 5-line loader |
| Optical, RY02 | replace the `wave(ms)` lambda in `ppg_read` with a lookup into a `circa-light-*.csv` (`value` column: 3-byte samples with the channel tag in bits 21..22, exactly what the chip FIFO returns) | about 10 lines |
| Optical, R09 | same in `vc30_frame`: 5 samples per frame from a recorded 16-bit list. There is no R09 optical recording yet: the first one comes from `C5 01` (A2) | about 10 lines + one recording |
| Check | run a recorded minute, compare the image's pulse and beat intervals with intervals computed from the same file in Python | one test |

Limits to state in the harness: a recording made through the light copy has gaps when packets drop, and it has the gain the stock algorithm chose at the time, so replay cannot test gain control or wear detection.

---

## 7. Candidates, ranked

Rank = value for the app against cost and risk. "Size" is against R09's 6,908 bytes of code and 864 bytes of RAM (RY02 has room for all of them).

### A. No firmware change (app only)

| # | Signal | How | Cost | Risk | Verify | Phone must |
|---|---|---|---|---|---|---|
| A1 | Beat intervals, R09 | read bytes 6..7 (counted from 0) of every `69` reply; for a long window send `69 0A` again every 40 s (one command lasts about 61 s) | optical on for as long as it runs | none to the ring; the reply is the last interval sampled twice a second, not a list of beats: it repeats while no new beat came and beats are missed above about 120 bpm **[G]** | emulator done; then one finger session | parse 2 bytes; compute RMSSD; stop with `6A` |
| A2 | Raw pulse wave, both rings | `C5 01`, then any measurement | 25 packets/s on R09 | unknown how the flag is cleared (reboot **[G]**); the send queue has no room check (128 slots), so a slow link may drop packets | emulator done; ring: one 30 s try on the bench ring | parse `C5`; this also gives the first R09 optical recording for the replay harness |
| A3 | Temperature + pulse + interval in one request, R09 | `69 0C` | as A1 | bytes 9..10 are not a measurement | emulator done | parse; ignore bytes 9..10 |

### B. New signals (firmware)

| # | Signal | Hook | Size | Power | Risk | Verify | Phone must |
|---|---|---|---|---|---|---|---|
| B1 | Honest values: no random pulse, no random or squeezed temperature; send 0 / "no value" instead | R09: branches at `0x834B50`, `0x835362..0x835398`, `0x829F86`, HR store `0x8341EC` (built: `ca0005`); RY02: `0x82FA98`, `0x82F9C4`, `0x82FA42`, `0x8278BE`, `0x827940` (built: `ca0010`, in place) | under 100 bytes, no RAM | none | low: the stock app is not used | emulator, fully (`--skin 33.0` must come back as 33.0) | treat 0 as a gap; redo temperature baselines |
| B2 | Raw temperature at every 5-minute HR, R09 | set mask bit 12 in the scheduled HR start (`0x834328`); the frame handler already computes it (`0x83535A`, `0x834F8A`); store int16 from `0x208580` in a new area | about 200 bytes, 4 bytes RAM | no extra optical time | low; needs a flash area (4.2) | emulator with `--skin` | new read command; 288 values a day |
| B3 | Night beat summary (RMSSD, mean interval, beat count per 5 min) | after the pulse algorithm updates `0x208610`; lengthen the scheduled HR from 15 s to 60 s while the sleep state says asleep (timer `0x834480`) | about 400 bytes, 16 bytes RAM | +1.2 h of optical a night | medium: longer measurements change the sleep library's input; RY02 needs the interval located first | replay harness; then a night on a ring | new read command; show overnight HRV |
| B4 | HR every minute while asleep, own 1-byte log | second-tick scheduler `0x8271B2`; never the stock setting (page rewrites) | about 300 bytes | +4 × 15 s per 5 min: +1.6 h a night | medium (power) | emulator for schedule and storage | read command; denser night chart |
| B5 | Quality beside each HR value (proximity byte, gain index, motion byte) | R09: proximity from the result block, `dev[0xe]`, `0x8438C4()`; RY02: `0x20D5DC`, `0x20BC87` | about 200 bytes | none | low; a true confidence value was not located | recording replay | drop or grey out low-quality samples |
| B6 | Per-minute sleep inputs (motion per minute, steps per minute) | R09 `0x843FA4(0,n)`, `(1,n)` at the minute routine `0x844000` | about 150 bytes if added to the motion log record | none | low | emulator with a motion recording | own sleep staging on the backend |
| B7 | Battery in mV | the minute sample in `qc_app`; return through the existing peek or wear reply | about 60 bytes | none | low | emulator (`battery_mv`) | real discharge curve, charge detection |

### C. Optimisations of stock behaviour

| # | Change | Hook | Gain | Risk | Verify |
|---|---|---|---|---|---|
| C1 | No optical start when the ring has not moved since the last "not worn" verdict | scheduled starts `0x834328` (R09), `0x82FB28` (RY02), using the still time the motion log already keeps | about 20 min of LED a day on an unworn ring **[G]** | a ring put on without movement is impossible, so low | emulator |
| C2 | Fast bulk read: send log pages as V2 notifications at the negotiated MTU instead of 12 bytes per `A1 10` read (about 45 bytes/s on R09 **[R]**) | our read handler; the V2 send path of `BC 27` | 244 bytes per notification; 1 KB/s or more **[G]** | medium: TX ring has no room check; pace by the sent-callback | format in the emulator (MTU 247 works there); speed on a ring |
| C3 | Ask for a short connection interval only during a transfer, long otherwise | `le_vendor_update_conn_param` (string present; request values not traced) | sync time, idle power | medium: Android may refuse | ring only |
| C4 | Skip the hourly SpO2 by day (keep it at night) | minute-32 start `0x834070` | 16 × 66 s = 18 min of red/IR a day | low | emulator |
| C5 | One 61 s measurement on the hour instead of HR + stress + HRV + temperature kept alive in turn | scheduler | small | medium, touches four modules | emulator |

### Suggested order

1. A1 and A2 on the bench ring: they cost no flash and decide how much of B is needed at all.
2. B1 (honest values): tiny, fully checkable in the emulator, and it stops invented data entering `circa.db`.
3. B2 (temperature every 5 minutes, raw): no power cost.
4. Replay harness (6.2), fed by the first A2 recording.
5. B3 or B4 after one measured night of power cost.
6. C2 once any dense log exists; C1 and C4 with the next build anyway.

---

## Not determined

| Item | Why |
|---|---|
| LED current, ADC width and photodiode count of both optical chips | no register map: the VC30F datasheet has no register table and the RY02 chip is not identified |
| RY02 optical part name | no string in the image; only the I2C address and ID bits |
| RY02 beat interval, pulse history and quality locations | the algorithm at `0x839DC4` was not traced; the RAM comparison was done on R09 only |
| A true signal-quality or perfusion value on R09 | not found by the RAM comparison (the model signal has constant quality) |
| RY02 automatic schedule in the emulator | my 75-minute run started no measurement; the gate that was missing was not looked for |
| R09 measurement mask during the schedule | read from the wrong address in my run; the register sets identify the mode instead |
| What clears the `C5 01` flag; the meaning of RY02 `C5` bytes 1..2 | handler not traced beyond the flag and the sender |
| `69 0D` / `0E`, `C3`, `C8`, R09 `05 27 28 51 52 60 7B 7C`, `A1 02 / 07 / 08` | only the reply to an empty request was observed |
| V2 kind table | not mapped |
| Connection interval the ring asks for, advertising interval | request values not traced; 48.75 ms is what the phone chose **[R]** |
| How many history days are served | slots counted in the descriptors only |
| All power figures | no LED current, no power model; needs a ring |
| The "resets 1" counter in every RY02 emulator run | seen, not investigated; R09 runs show 0 |
