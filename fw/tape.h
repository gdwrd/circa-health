/* The tape: what the ring measures, as an append-only log in flash. Format and rules: docs/newfw/TAPE.md.
 * Plain C99 for the ring and the host. The caller owns the state and supplies the flash. One caller at a time: no locking. */
#ifndef TAPE_H
#define TAPE_H
#include <stdint.h>

#define TAPE_SECTOR 4096u
#define TAPE_SECTORS 14u
#define TAPE_PAGE 256u
#define TAPE_HEADER 16u
#define TAPE_MAX_PAYLOAD 250u
#define TAPE_MAX_TIME 65000u   /* s; the frame's time field is a u16 */
#define TAPE_LATE 600u         /* s; a frame may be this much older than the frame that opened the sector */

#define TAPE_BAD (-1)          /* tape_append: not a legal frame, nothing written */
#define TAPE_GONE (-1)         /* tape_read: this position is not on the tape (overwritten, or past the head) */

enum { TAPE_BOOT = 0x01, TAPE_TIME = 0x02, TAPE_STATUS = 0x03, TAPE_MOTION = 0x10, TAPE_STILL = 0x11, TAPE_EVENT = 0x12,
       TAPE_BEATS = 0x20, TAPE_OPTIC = 0x21 };

/* Payloads, little-endian as both CPUs are. Units and codes: TAPE.md. */
#define TAPE_PACKED __attribute__((packed))
typedef struct TAPE_PACKED { uint8_t cause; uint16_t build, mv; uint8_t flags; uint32_t utc; uint16_t boot; } tape_boot_t;
typedef struct TAPE_PACKED { uint32_t utc; uint16_t utc_ms; int16_t offset_min; uint32_t uptime; uint16_t uptime_ms; } tape_time_t;
typedef struct TAPE_PACKED { uint8_t state, reason; uint16_t mv; uint8_t percent, charger, unsent_kb, dropped; } tape_status_t;
typedef struct TAPE_PACKED {   /* one epoch; a MOTION frame holds 1 to 6 */
    int8_t x, y, z;
    uint8_t spread, jerk, count, still_s, turn, loose, regular, gap;
    uint8_t rhythm : 4, missing : 4;
    uint8_t energy;
    uint8_t share_x : 4, share_y : 4;
    uint8_t jump;
    uint8_t taps : 2, state : 3, len : 3;
} tape_motion_t;
typedef struct TAPE_PACKED { uint8_t units; int8_t x, y, z; } tape_still_t;
typedef struct TAPE_PACKED { uint8_t code; uint32_t value; } tape_event_t;   /* append 2, 3 or 5 bytes: the shortest that holds the value */
typedef struct TAPE_PACKED { uint8_t start, detector; uint16_t first; uint8_t pulse, led; } tape_beats_t;   /* then tape_beat() bytes */
typedef struct TAPE_PACKED {
    uint8_t bpm, valid, end; uint16_t level; uint8_t pulse, led; uint16_t ntc; uint8_t proximity, jerk; uint16_t rmssd; uint8_t reserved;
} tape_optic_t;

typedef struct {               /* addr counts from the start of the tape's 56 KB */
    void (*read)(uint32_t addr, void *buf, uint32_t n);
    void (*program)(uint32_t addr, const void *data, uint32_t n);   /* never crosses a 256-byte page */
    void (*erase)(uint32_t addr);                                   /* one 4 KB sector */
} tape_flash_t;

typedef struct {
    const tape_flash_t *io;
    uint32_t pos;              /* head: where the next byte goes */
    uint32_t oldest;           /* first position still on the tape */
    uint32_t base;             /* uptime the frame times count from */
    uint16_t boot;             /* boot number the next frame belongs to; a BOOT frame changes it */
    uint8_t ready;             /* the next sector is erased */
} tape_t;

/* After every reset. Writes nothing. Until a BOOT frame is appended, frames count as the previous boot's. */
void tape_mount(tape_t *t, const tape_flash_t *io);

/* Appends one frame; uptime in seconds. Returns 0 or TAPE_BAD. May erase a sector first: see tape_erase_ahead. */
int32_t tape_append(tape_t *t, uint8_t type, const void *payload, uint32_t n, uint32_t uptime);

/* Erases the next sector, the oldest one when the tape is full, if that is not done yet. Call it when a pause does no harm. */
void tape_erase_ahead(tape_t *t);

/* Reads up to n bytes at pos, not past the end of its sector. Returns the count, 0 at the head, or TAPE_GONE. */
int32_t tape_read(const tape_t *t, uint32_t pos, void *buf, uint32_t n);

/* Codes one interval (1/256 s) of a BEATS frame into out, returns 1 or 3 bytes. *prev starts as the frame's first interval. */
enum { TAPE_BEAT_OK, TAPE_BEAT_LOW, TAPE_BEAT_GAP };
uint32_t tape_beat(uint8_t *out, uint16_t *prev, uint16_t interval, uint8_t kind);
#endif
