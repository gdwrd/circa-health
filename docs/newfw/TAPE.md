# TAPE: the ring's record log, as built

The contract between the ring (`fw/tape.h`, `fw/tape.c`), the backend (`backend/app/tape.py`) and the app. It completes
`NF4-data-protocol.md` section 4; where the two differ, this page holds. Test vectors for every implementation:
`fw/tape_vectors.json`. All numbers are little-endian. Format version 1.

## Layout

56 KB of flash at `0x872000`: 14 sectors of 4096 bytes, each 16 pages of 256. **Position** = `sector number × 4096 + offset`, u32,
only grows. Sector number `n` lies in physical sector `n mod 14`.

**Sector header, 16 bytes**

| Bytes | Field |
|---|---|
| 0..1 | `C1 7A` |
| 2, 3 | format version 1; region map 0 (14 sectors) |
| 4..7 | sector number u32 |
| 8..9 | boot number u16, of the frame that opened the sector |
| 10..13 | base u32: the uptime in seconds that frame times count from |
| 14..15 | CRC-16 of bytes 0..13: polynomial `1021`, start `FFFF`, not reflected (`"123456789"` → `29B1`) |

**Frame, n + 5 bytes**

| Bytes | Field |
|---|---|
| 0 | type; `FF` = nothing written, `00` = the rest of this page is unused |
| 1 | payload length n, 0..250 |
| 2..3 | time u16: uptime − base, in seconds, 0..65000 |
| 4..3+n | payload |
| 4+n | CRC-8 of bytes 0..3+n: polynomial `07`, start 0, not reflected (`"123456789"` → `F4`) |

## Payloads (v1)

| Type | Bytes | Frame time |
|---|---|---|
| `01` BOOT, 12 | 0 reset cause · 1..2 firmware build · 3..4 battery mV · 5 flags (bit 0: UTC carried over the reset) · 6..9 last known UTC s, or 0 · 10..11 **boot number** | uptime in the new boot |
| `02` TIME, 14 | 0..3 UTC s · 4..5 UTC ms · 6..7 minutes from UTC, i16 · 8..11 uptime s · 12..13 uptime ms | same uptime |
| `03` STATUS, 8 | 0 state · 1 reason · 2..3 battery mV · 4 percent · 5 charger bits · 6 unsent KB (`PROTOCOL.md`, LOG_ACK) · 7 dropped windows | now |
| `10` MOTION, 16 × 1..6 | one block an epoch, below; consecutive epochs, oldest first | end of the last epoch |
| `11` STILL, 4 | 0 units of 30 s · 1, 2, 3 mean x, y, z, i8, 16 mg | end of the run |
| `12` EVENT, 2, 3 or 5 | 0 code · then the value in the fewest of 1, 2 or 4 bytes | when it happened |
| `20` BEATS, 6 + b | 0 sub-second of the first beat, 1/256 s · 1 detector version · 2..3 first interval · 4 pulse size · 5 LED setting · then beat codes | first beat |
| `21` OPTIC, 14 | 0 bpm · 1 valid % · 2 end reason · 3..4 steady level · 5 L(pulse size) · 6 LED and gain · 7..8 NTC ratio × 16384 · 9 proximity · 10 L(jerk) · 11..12 rMSSD, 1/4 ms · 13 reserved, 0 | end of the window |

**Motion epoch:** 0, 1, 2 mean x, y, z (i8, 16 mg) · 3 L(spread) · 4 L(jerk) · 5 L(count) · 6 still seconds · 7 largest turn, ° ·
8 loose steps · 9 regular steps · 10 step gap, 1/8 sample · 11 rhythm (bits 0..3), missing samples in 1/16 (4..7) · 12 L(energy) ·
13 share of x (0..3), of y (4..7) · 14 L(jump) · 15 taps (0..1), state (2..4), epoch length code (5..7).
`L(v) = min(255, round(16 × log2(1 + v)))`.

**Codes.** State: 0 CHARGER, 1 OFF, 2 DAY, 3 SLEEP, 4 WORKOUT, 5 LOW. Epoch length: 0 = 10 s, 1 = 30 s, 2 = 60 s, 3 = 300 s.
Event: 1 double tap (v2), 2 workout start (value: type), 3 workout stop (type), 4 off, 5 on.

| Byte | Codes, as `fw/ring.c` writes them (NW13) |
|---|---|
| BOOT, reset cause | 0 unknown · 1 power was gone · 2 watchdog: the firmware hung · 3 asked for by the firmware or the rescue · 4 fault or assert |
| STATUS, reason | 0 after 30 minutes without another · 1 start · 2 on the charger · 3 off the charger · 4 taken off · 5 put on · 6 at rest long enough for SLEEP · 7 up again · 8 workout started · 9 workout stopped by the phone · 10 by the 4 h limit · 11 after 15 min still · 12 battery low · 13 economy mode on · 14 full detail again · 15 charger bits changed · 16 restart asked for |
| STATUS, charger bits | 1 power · 2 charging · 4 full · 8 the charger chip does not answer (then the others are 0) |
| STATUS, dropped windows | light windows since the last STATUS that were due and gave no clean beat, or that the allowance did not cover; stops at 255 |
| OPTIC, end reason | 1 its time was up · 2 no contact · 3 no clean beat in 20 s · 4 the state changed · 5 the chip stopped answering · 6 not the end: the summary of a minute of a long window |
| OPTIC, LED and gain | the LED code (chip register `0x42`) at the end; the gain is fixed in v1 |

**Beats.** Intervals in 1/256 s. The first beat is at frame time + sub-second; each interval leads to the next beat. First interval:
bits 0..14, bit 15 = low quality. Then, for each interval:

| Code | Meaning |
|---|---|
| low 7 bits 0..126 | the interval before + code − 63; bit 7 = low quality |
| `7F`, u16 | an interval in full: bits 0..14, bit 15 = low quality |
| `FF`, u16 | a gap of that length, all 16 bits. The next code still counts from the last interval, not from the gap |

A frame holds at most 60 s, less where a page ends. The next frame of a window starts at the last beat of the one before, so no interval is lost.

## Rules

- **Page.** A frame never crosses a page. If it does not fit, the writer puts `00` and goes to the next page.
- **Write order.** Bytes 1 to the end first, byte 0 last, for frames and headers. So a cut write leaves `FF` followed by something, or
  one damaged byte, and is never taken for a frame.
- **Damage.** Bad CRC, a length past the page, or `FF` with anything behind it in the page: skip to the next page.
- **New sector.** When the last page is used up or time would pass 65000 s. The sector is erased, then gets its header. Base = the
  uptime of the frame that opens it − 600 (not under 0), or 0 when that frame is BOOT.
- **Late frames.** Frames are in the order written, not of time: BEATS carries its first beat. A frame may be 600 s older than the one
  that opened the sector; an older one is refused.
- **Restart.** BOOT sets the boot number and base = 0 for the frames after it. What was saved from the old boot is appended
  **before** BOOT and still counts as the old boot. Boot number = the one after mount + 1.
- **Full.** The next sector, the oldest, is erased; the tape does not ask whether it was sent. `tape_erase_ahead` does this early, at a
  moment the firmware picks. 12 whole sectors and what is written of the current one are readable. Economy mode and acknowledgements belong to the firmware, not to the tape.
- **Mount.** Highest valid sector number; go on after the last frame of its last used page, or at the next page if that page ends
  in a skip mark or damage. Nothing is written. The next sector is always erased again: a cut erase can look finished. No valid
  header = blank tape, positions start at 0, whatever else is in the flash.
- **Read.** Raw bytes by position. A position under the oldest sector or past the head is refused, checked at every call. If the head
  is below what the phone has already read, the tape was wiped.
- **Unknown type**, or a known one with another length: skipped by its length and reported. A change of BOOT, or of a header, needs a new
  format version.

## Dating

- Ring time is boot number and uptime. Between two TIME frames of a boot: a straight line. Before the first and after the last: the
  nearest one, at one second a second.
- If two TIME frames disagree by over 10 % + 2 s, the phone's clock was corrected: the later one dates what lies between them.
- A boot with no TIME frame uses the carried clock of its BOOT frame, marked `approx`. Without that the time is unknown, not guessed.
- After damage a BOOT frame may be missing. The records that follow stay undated until the next BOOT or sector header shows that no
  boot number was skipped; then they are dated as usual. A write cut by a power loss never causes this, as BOOT comes right after it.

## Decisions where NF4 was silent or did not add up

1. Boot number added to BOOT (12 bytes, not 10): a restart inside a sector could not be told apart, and NF4 dates by boot number.
2. BOOT resets the base to 0. NF4's "seconds since the sector's start" has no meaning after a restart.
3. Base lies 600 s before the opening frame, as BEATS and saved minutes are older than the moment they are written.
4. First byte last; mount looks at the whole page, not at the first `FF`.
5. The next sector is erased again after every mount.
6. The epoch length is in byte 15 of each epoch; the frame has no "state flag". Bit order: the field named first is in the low bits.
7. Low quality for intervals written in full: bit 15. NF4 had no way to say it, since `FF` is the gap.
8. OPTIC is stamped at the window's end. Window length is not in it.
9. CRC parameters, code tables, the width of an event value, L capped at 255 (it reaches 256 just above 64,000).
10. Dating outside TIME frames, after a clock correction and after damage.

## Size

**Measured** in the emulator over the reference day with main's default of 340 minutes of light: 47,927 bytes, page ends (5 %) included, so a day fits (`MAIN.md` section 7). BEATS are half of it.
The phone syncs hourly; without a sync main goes into economy mode at 47,872 bytes, after a whole such day.

The older estimate, for 120 windows of 300 s at night: by NF4 4.4's assumptions the frames of a day come to 40 to 42 KB before losses, in line with its figures. Page ends then cost **about
11 to 12 %, not 4 %**, because BEATS frames of about 75 bytes leave large gaps: 46 to 47 KB a day.
