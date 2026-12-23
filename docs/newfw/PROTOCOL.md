# PROTOCOL: the ring's own GATT service, version 1

The contract between main (`fw/`), the app and the emulator's fake phone. It completes `NF4-data-protocol.md` section 5; where the two
differ, this page holds. Vectors for every implementation: `fw/proto_vectors.json`. Reference codec: `emu/proto.py`. Nothing here has run on a ring.
Little-endian. "Position", frames, state codes: `TAPE.md`. The rescue does not speak this protocol; it keeps stock's.

## 1. Service

| | UUID | Properties |
|---|---|---|
| Service | `e10f0001-2f98-4c2c-8b5e-d3235d6e4846` | |
| Command | `e10f0002-2f98-4c2c-8b5e-d3235d6e4846` | write (with response) |
| Answer | `e10f0003-2f98-4c2c-8b5e-d3235d6e4846` | notify, CCCD |

| Decision | Why |
|---|---|
| A new UUID, not hello's `c0de0001` | the service's presence tells the app the language; hello speaks another one |
| One notify characteristic for replies and data | one subscription; everything arrives in the order sent, so a reply separates an old download from a new one |
| Attributes in the order of `fw/main.c`: value at service + 2, answer + 4, CCCD + 5 | the emulator's phone writes to these places |
| Notifications, not indications | the link layer already repeats and orders packets; an indication costs a round trip each. What a host still drops is found by position or counter |
| Write with response only | one command at a time needs no second write type |
| No Device Information service | HELLO carries build and board |
| No pairing | section 9 |

**MTU.** Every command and every reply fits 20 bytes, so all of it works at ATT MTU 23. The phone asks for 247 after connecting; the ring never asks.
Data packets fill `min(MTU, 247) − 3` bytes: 244 fits one radio packet. When the MTU rises the ring calls `le_set_data_len(251, 2120)`;
if that fails, the same packets go out in fragments, slower.

## 2. Framing

| | Bytes |
|---|---|
| Command (write) | `op u8 · tag u8 · arguments` |
| Reply (notification) | `op \| 80 · tag · status u8 · data`; data only when status is 0 |
| Packet (notification) | `type u8 (01..7F) · body`, not asked one by one |

1. One write is one command. The phone sends the next one only after the reply, or after 3 s without it.
2. `tag`: any value, another one for each command. The phone drops a reply whose op or tag it is not waiting for. Any command may be sent again after a timeout.
3. The reply may come **before** the write response: listen before writing.
4. The ring checks opcode, then length, then arguments, then whether it can.
5. ATT errors, only for these: `0D` for a write of under 2 or over 20 bytes; `FD` when notifications are off, nothing is done; `C3`
   (the SDK's `APP_RESULT_APP_ERR`) while the command before has not been answered.

| Status | Name | When |
|---|---|---|
| 0 | OK | |
| 1 | UNKNOWN_COMMAND | no such opcode in this firmware |
| 2 | BAD_LENGTH | a request longer or shorter than its table |
| 3 | BAD_ARGUMENT | out of range, unknown key, wrong guard |
| 4 | BAD_POSITION | past the head; in LOG_END: overwritten during the read |
| 5 | NOT_NOW | state CHARGER or LOW forbids it; WORKOUT: too many starts |
| 6 | FAILED | flash refused the write |

**Versions.** HELLO tells the ring's `protocol`. It goes up only when an old app would misread something. New opcodes, packet types, config keys
and bytes added at the end of a reply do not raise it: the phone ignores extra bytes and unknown packet types, and a missing command answers status 1.

- **Frozen in every version:** the framing, HELLO's 20 bytes, CONFIRM_HEALTHY, REBOOT, GO_TO_RESCUE.
- **App meets a `protocol` it does not know, newer or older:** it sends only the frozen commands, confirms the build (or the ring falls back to
  rescue), tells the user which side to update, and disconnects. The tape waits, about a day.
- The app sends no version of its own: the ring speaks one language and would do nothing with it.

## 3. Commands

| Op | Name | Arguments | Reply data |
|---|---|---|---|
| `01` | HELLO | | 17 bytes, below |
| `02` | TIME_SET | utc s u32 · ms u16 · minutes from UTC i16 | uptime s u32 · ms u16 |
| `03` | STATUS | | 14 bytes, below |
| `04` | COUNTERS | first u8: 0, 4 or 8 | 4 × u32 |
| `05` | CONFIG_GET | key u8 | value u32 |
| `06` | CONFIG_SET | key u8 · value u32 | value u32 |
| `10` | LOG_READ | position u32 · length u32 | start u32 · end u32, then packets |
| `11` | LOG_ACK | position u32 | acknowledged u32 |
| `20` | WORKOUT | on u8 · type u8 | |
| `21` | STREAM | mask u8 · seconds u16 | |
| `30` | CONFIRM_HEALTHY | | |
| `31` | REBOOT | `52 42` | |
| `32` | GO_TO_RESCUE | `52 53` | |

### HELLO `01`

| Bytes of the reply | Field |
|---|---|
| 3 | protocol u8 = 1 |
| 4..5 | firmware build u16, as in the BOOT frame |
| 6 | board u8: 1 = `RT09_V3.1` |
| 7..8 | boot number u16 |
| 9 | reset cause u8, the BOOT frame's byte |
| 10 | bits: 0 = this start is not confirmed healthy · 1 = the clock was set in this boot · 2 = the light sensor answers · 3 = the accelerometer answers · 4..7 = 0, for capabilities to come |
| 11..14 | uptime s u32 |
| 15..18 | head u32 |
| 19 | sectors u8, 0..14: **oldest = (head / 4096 − sectors) × 4096** |

First command of every connection. `oldest` is a sector's start by nature, so one byte carries it and the reply still fits MTU 23.

### TIME_SET `02`

Uptime is taken when the write arrives, not when it is handled. The ring appends a TIME frame with these values, then replies with that uptime. Once per
connection, before LOG_READ, so that the frame is in the download. Repeated within a minute with the same clock (to a second) and the same minutes from UTC, it is
answered as ever but adds no frame: the one before says the same.
BAD_ARGUMENT: utc under 1767225600 (2026-01-01), ms over 999, offset outside −720..840.

### STATUS `03`

| Bytes of the reply | Field |
|---|---|
| 3 | state, code of `TAPE.md` |
| 4 | worn: 0 no, 1 yes, 2 not known |
| 5..6 | battery mV u16 |
| 7 | battery % u8, rough: draw conclusions from mV |
| 8 | charger bits: 0 = power present · 1 = charging · 2 = full · 3 = the charger chip does not answer. The same byte goes into the tape's STATUS frame |
| 9..12 | uptime s u32 |
| 13..14, 15..16 | free data heap, free buffer heap, bytes u16 (NF1 wants them from the first build) |

### COUNTERS `04`

u32, from 0 at each boot; the phone subtracts, using the boot number. The ring knows no calendar day.
A place past the last counter reads 0; another `first` is BAD_ARGUMENT.

| # | Counter | # | Counter |
|---|---|---|---|
| 0 | wake-ups from deep sleep | 5 | optical FIFO reads |
| 1 | CPU awake, ms | 6 | advertising events (time ÷ interval, the stack does not report them) |
| 2 | light on, s | 7 | connection events (time ÷ effective interval) |
| 3 | sum of light seconds × LED code | 8 | connected, s |
| 4 | accelerometer FIFO reads | 9 | connections |

Battery millivolts over time are on the tape (STATUS frames).

### CONFIG_GET `05`, CONFIG_SET `06`

| Key | Setting | Range | Default |
|---|---|---|---|
| 1 | light allowance, minutes a day; the night duty adapts to it. 0 = no light | 0..1440 | 340 (0.45 mAh at the datasheet's 80 µA) |
| 2 | minutes between light windows by day; 0 = none by day | 0, 5..60 | 10 |
| 3 | advertising interval with the phone around, ms | 1000..5000 | 5000 |

Kept over a reset, in FTL at `0xE4` or above, **never below** (factory calibration). A value equal to the stored one is not written. Applies at once. These three
are what the power tests of NF3 section 7 and the owner need; workouts ignore keys 1 and 2.

### LOG_READ `10`

- The ring answers `end = start + min(length, head − start)`, then sends exactly the bytes `start..end` as LOG_DATA, then one LOG_END. Frames written meanwhile wait for the next read.
- Position under oldest: `start` = oldest. `start` above the position asked for is the only sign of lost data.
- Position = head: start = end, LOG_END at once. Past the head: BAD_POSITION, no packets.
- Length `FFFFFFFF` = all. **Length 0 stops a running read.** Any OK reply to LOG_READ ends the read before it, which then gets no LOG_END.

| Packet | Bytes |
|---|---|
| `01` LOG_DATA | position u32 · 1 to 239 raw tape bytes (15 at MTU 23) |
| `02` LOG_END | status u8 (0, or 4) · position u32, where the ring stopped |

A packet never crosses a sector, so short ones occur anywhere.

**Flow control.** LOG_READ itself is the window: the phone grants `length` bytes. Inside it the link layer holds the ring back, as a phone with full
buffers does not acknowledge. The ring keeps no list of what is on the way: it hands a packet to the stack only while credits
remain (`PROFILE_EVT_SEND_DATA_COMPLETE`), leaves one for replies, and moves on only when `server_send_data` returned true.

**Loss.** The first LOG_DATA must start at `start`, each next one where the last ended, LOG_END at `end`. Otherwise the phone stops taking packets and
sends LOG_READ from the first byte it misses. Packets that arrive before that reply belong to the old read: drop them. No packet for 5 s: the same.
The third time without a new byte: disconnect. LOG_END status 4: read on from its position; the ring moves `start` up.

### LOG_ACK `11`

"Everything below this is safe off the ring." The ring keeps the highest value in RAM, answers it, and **erases nothing**: old data stays readable
until it is overwritten. Past the head: BAD_POSITION. After a reset the first LOG_ACK counts from `oldest` again.

Unsent = head − max(acknowledged, oldest). From a reset to the first LOG_ACK the ring does not know what the phone has and counts from the head at its start: a reset with a
long tape no longer means economy mode until the next sync. Over 47872 bytes the ring records in economy mode, under 28672 in full again. If the phone never
acknowledges, it stays in economy mode and overwrites its oldest sector for ever; it never stops recording.

### WORKOUT `20`

on 1 = start, 0 = stop (type 0). Type: 0 workout, 1 walk, 2 ride, 3 run; the ring only copies it into the EVENT frame. Starting the running type again, or stopping
none, is OK and writes nothing; another type stops the first. Start is NOT_NOW in CHARGER and LOW, and after three starts within a minute. It ends by itself after 4 h, after 15 min still, or in those
two states. STATUS shows it. It does not need the link.

### STREAM `21`

mask: 1 light, 2 motion. seconds 1..600; **seconds 0 stops**, mask ignored. A new STREAM replaces mask and timer without a gap, so a long session renews it.
BAD_ARGUMENT: other mask bits, mask 0 with seconds, over 600. NOT_NOW in CHARGER and LOW.

Ends at the timer, when the link drops, in CHARGER or LOW. A forgotten stream therefore lasts 10 minutes at most. Recording to the tape goes on as usual.

| Packet | Bytes |
|---|---|
| `03` LIGHT | count u16 · time u32 · LED setting u8 (as BEATS) · proximity u8 · n × u16 raw green samples |
| `04` MOTION | count u16 · time u32 · n × (x, y, z) i16, ±4 g, 8192 = 1 g |
| `05` STREAM_END | reason u8: 1 timer, 2 charger, 3 low battery. Not sent after a stop by the phone |

- 25 samples a second nominal, each kind with its own counter, from 0 at the start of that kind; it wraps. `count` is the number of the first sample in the packet. The
  ring also counts samples it lost itself. Lost = this count − last count − last n, mod 65536.
- `time` = uptime in ms, mod 2³², of the first sample: the clock of TIME_SET's reply. The true rate follows from count against time.
- The ring sends each kind at least every 500 ms, sooner when a packet is full: 117 light or 39 motion samples at MTU 247, 5 or 2 at MTU 23.
- Beats and pulse are not streamed: the app computes them from light, as now.

### CONFIRM_HEALTHY `30`, REBOOT `31`, GO_TO_RESCUE `32`

- **CONFIRM_HEALTHY** writes the "healthy" mark for this start (NF5 4.2). Already there: OK, no write. The app sends it when HELLO bit 0 is set, **after the
  download has ended well**: a build that cannot sync is never healthy.
- **A phone was answered** (the 72 h rule, 15 min unconfirmed): main tells the rescue's kick function when a HELLO reply has gone out (send complete, cause 0). Connecting alone does not count.
- **REBOOT, GO_TO_RESCUE:** GO_TO_RESCUE writes its mark first; if that fails, FAILED and no reset. Then: reply, wait until it is sent (1 s at most), write what is pending to the
  tape, disconnect, reset. The rescue answers at the same address on stock's service. Android may keep the old service list: the app must refresh it after every such change.

## 4. Advertising

| Interval | When |
|---|---|
| 1 s | the first minute after a reset or after leaving the charger |
| key 3, 5 s | normally |
| 5 s, whatever key 3 says | the last connection is over 2 h ago, or state LOW under 3300 mV |

NF3 says 5 s after 30 min; with hourly syncs that would be half of every hour. Two hours means two syncs missed.

Advertisement, 28 bytes: `02 01 06` · `11 07` + the service UUID, `46 48 6E 5D 23 D3 5E 8B 2C 4C 98 2F 01 00 0F E1` · `06 09` "Circa". Scan response: empty.
The UUID alone tells our main from stock and from the rescue without connecting. The name is the same on every ring. Connectable, one link at a time, no advertising while connected.

## 5. Connection

| Who | What | When |
|---|---|---|
| phone | `requestConnectionPriority(HIGH)`: 11.25 to 15 ms, latency 0 | right after connecting, before service discovery; again before a download that follows a stream |
| ring | `le_update_conn_param`: 100 to 125 ms, latency 3, timeout 6 s | when a stream starts and no download runs. Refused: carry on |
| phone | disconnects | right after the last reply of a sync, which waits only for the post; 10 s of idle fast link cost as much as many syncs |
| ring | disconnects | 20 s after connecting without a command; later 10 s without a command received or a notification sent |

The ring never holds a link for later use. The phone asks for fast, the ring only for slow: each asks for what it alone knows it needs.

A link that drops ends the read and the stream; workout, config and acknowledgement stay. The phone keeps what it has, connects again, and reads from its first missing byte.

## 6. What the phone keeps

Per ring: `boot`, `P` (all below is on the phone's disk or uploaded), `A` (safe to acknowledge).

- Write packets to disk as they come, move P, and post them to `/api/v1/import/ringlog` after the last read, on the open link.
  When A moved, send LOG_ACK(A), then disconnect. A post that takes longer than the ring waits (10 s, section 5) loses nothing but this LOG_ACK.
- `A = min(end from the backend, P)`. If that `end` lies under the ring's oldest position, the hole there can never be filled: `A` = the end of what was
  posted without error. Without a backend `A = P`. The LOG_ACK at the start of the next sync is the retry: only after a failed post or a lost link is an
  acknowledgement one sync late.
- **HELLO's boot is lower than the stored one, or its head is under P: another tape.** Post what is left of the old one, then P = 0, no acknowledgement before this tape is posted.

## 7. Syncs

**Hourly**

```
phone                                         ring
connect, HIGH, discovery, MTU 247, notify on
HELLO                                    ->   head, oldest, boot, bits
TIME_SET                                 ->   TIME frame on the tape
LOG_ACK(A), the retry                    ->
LOG_READ(P, FFFFFFFF)                    ->   reply S, E; LOG_DATA ...; LOG_END(E)
STATUS                                   ->
CONFIRM_HEALTHY, only if HELLO bit 0     ->
post P..E; keep end as A
LOG_ACK(A), if A moved                   ->
disconnect
```

COUNTERS (three calls) once a day, and before REBOOT and GO_TO_RESCUE.

| Case | Difference |
|---|---|
| First after an install | P = 0, no LOG_ACK before the post. CONFIRM_HEALTHY follows the download. Must happen within 15 min of the start |
| The tape wrapped past P | the reply has S > P: note the gap P..S, P = S, go on. Post from S. Nothing brings the gap back |
| The ring restarted | boot is higher, head is not lower: the same sequence, P stays. LOG_ACK gives the ring its mark back. Counters start at 0, bit 0 is set again |
| The tape was wiped | section 6: P = 0 |

**Durations [estimate]**, connected time without finding the ring. Discovery, MTU and notify on: about 10 round trips; five commands; a round trip = 2 intervals. Tape: about 48 KB a day, measured in the emulator with
key 1 = 340 (`MAIN.md` section 7), so a day without a sync just fits the 48 to 52 KB that can be read.
One notification an event is the pessimistic case; phones usually take more.

| | Hour, 2.5 KB | Full tape, 56 KB |
|---|---|---|
| Fixed part, 15 ms / 48.75 ms | 0.5 / 1.5 s | same |
| MTU 247, 15 ms, one an event | + 0.2 s | + 4 s |
| MTU 247, 48.75 ms, one an event | + 0.5 s | + 12 s |
| MTU 23, 15 ms, one / four an event | + 2.5 / 0.6 s | + 57 / 14 s |
| MTU 23, 48.75 ms, one / four an event | + 8 / 2 s | + 186 / 47 s |

Finding the ring adds one advertising interval or more, before the link's cost starts.

## 8. RAM on the ring

| | Bytes |
|---|---|
| one command waiting: bytes, length, uptime of arrival | 28 |
| one packet being built, shared by replies, log and stream | 244 |
| read: next, end · acknowledged | 12 |
| stream: mask, deadline, 2 counters, up to 500 ms of samples (13 × 2 + 13 × 6) | 116 |
| counters 40 · config 12 · idle deadline, link, MTU 8 | 60 |
| **Total** | **about 460** |

Besides that the stack's own copy of each notification not yet sent, about 260 bytes each from its buffer heap; the number of credits is not known. All work runs in the app task; the write callback only copies.

## 9. What a stranger in radio range can do

| Can | Consequence |
|---|---|
| read the tape, stream | sees pulse, motion and sleep of about a day |
| set a wrong time, write config, start a workout, fill the tape with TIME frames of changing clocks | wrong dates until the next TIME frame; unsent data pushed out; a flat battery |
| renew STREAM for ever | the light stays on outside the allowance: a flat battery. A phone's own mistake can do it too |
| hold the only link | no sync meanwhile; the ring goes on recording |
| GO_TO_RESCUE, then send any firmware | the ring is theirs, short of the rescue itself |

**Accepted for v1.** The last row stands as long as the rescue takes any file from any phone, as stock does today; pairing in main would close only the rows above it
and add a way to lock ourselves out (lost bond, dead phone). Stock leaves the same data open. Guards on REBOOT and GO_TO_RESCUE are against mistakes, not strangers.

## 10. Not in v1

| Cut | Why |
|---|---|
| LOG_INFO, LOG_STOP | HELLO and LOG_READ's reply say it; LOG_READ of length 0 stops |
| Erase / forget the tape | it overwrites itself in about a day; a wipe is one more way to lose data, open to any phone |
| Unasked state, battery, tap, workout notices | the ring is not connected when they happen |
| HINT "going to bed", DENSE_NIGHT, RAW_SNAP, SpO2 | v2 features |
| Beat and pulse streams | the app has a detector |
| BLINK | nothing in v1 needs it |
| Pairing, encryption | section 9 |
| Service Changed, 2M PHY, extended advertising | the first is untested with this stack, the others are not in it |
| Update commands | the rescue's job |

## 11. Where this departs from NF4 section 5

1. One notify characteristic, not two; no Device Information service.
2. The phone sends no protocol version. HELLO adds board, reset cause, uptime, head and oldest, and drops "largest payload" (the MTU says it).
3. COUNTERS is new. Status codes are renumbered: BUSY is an ATT error, BAD_LENGTH, BAD_POSITION and FAILED are new.
4. LOG_END is a packet with a status, not an unasked event. LOG_ACK follows the backend's `end`, not the phone's disk, in the same sync.
5. Streams: 10 minutes at most instead of an hour; raw i16 motion instead of 10 bits; time in ms.
6. Opcodes renumbered from `11` on.

## 12. To settle elsewhere

- Done with NW13: `TAPE.md` has the codes for reset cause and status reason. How main implements this page: `MAIN.md`.
- That "healthy" counts per start, and the names of the three rescue functions main calls (healthy, go to rescue, phone answered), belong to NW7.
- Untested on this stack: `le_update_conn_param`, `le_set_data_len`, send-complete credits. NF1 shows only that the first two reach a handler. The emulator shows the calls, a ring the effect.
