/* Beats: pulse intervals from the green light at about 25 Hz, each with a quality mark. Algorithm, constants and results:
 * docs/newfw/ALGO.md; the bytes: docs/newfw/TAPE.md. Plain C99 for the ring and the host. The caller owns the state; no locking. */
#ifndef BEATS_H
#define BEATS_H
#include <stdint.h>
#include "tape.h"

#define BEATS_VERSION 1        /* the detector version of a BEATS frame */
#define BEATS_HALF 5           /* samples each side of the upstroke that make up a beat's shape */
#define BEATS_SHAPE (2 * BEATS_HALF + 1)

typedef struct {               /* the interval that ends in a beat */
    uint32_t at;               /* when the beat came, 1/256 s, on the clock beats_start was given */
    uint32_t interval;         /* 1/256 s; 0 = the first beat of a window */
    uint32_t pulse;            /* the light's swing over the interval */
    uint8_t kind;              /* TAPE_BEAT_OK, _LOW or _GAP: a GAP is time in which beats were missed, not an interval */
} beat_t;

typedef struct {
    int8_t shape[BEATS_SHAPE]; /* the wearer's average upstroke; kept from window to window */
    uint16_t recent[5];        /* the last intervals, 1/256 s */
    uint32_t now;              /* 1/65536 s */
    uint16_t period;
    int32_t x[4], slope[16];   /* the last samples and slopes, by sample number */
    uint32_t n;                /* samples since the last break */
    uint8_t warm;              /* samples until the pulse size is known */
    int32_t top;               /* the steepest slope lately, decaying */
    int32_t best;              /* the candidate beat: its slope and sample; 0 = none */
    uint32_t best_n;
    uint32_t last_at;
    uint8_t have_last, last_good, broken;
    int32_t low, high;         /* the light since the last beat */
    uint32_t size;             /* the usual swing of a beat; 0 = not known */
    /* since the last beats_optic */
    uint32_t samples, lost, level, clean, clean_time, pulse, diffs, diff_sq;
    uint16_t before;           /* the last interval if it was clean, else 0 */
} beats_t;

/* Once after a reset. */
void beats_init(beats_t *b);
/* A new window. t0: the time of its first sample, 1/65536 s, so that beat times count from a whole second of uptime.
 * period: 1/65536 s a sample as measured on the ring's clock (2621 at 25.0 Hz): an error here is an error of every interval. */
void beats_start(beats_t *b, uint32_t t0, uint16_t period);

/* One sample. The light must fall when blood arrives, as the RY02's does: negate it if the chip counts the other way.
 * Returns 1 when a beat was found; it lies about 8 samples back. */
int beats_push(beats_t *b, int32_t x, beat_t *out);
/* n samples were lost, or (n = 0) the LED or gain has just been changed. The interval across it becomes a gap. */
void beats_skip(beats_t *b, uint32_t n);

/* bpm, valid, level, pulse and rmssd since the last call or the window's start; the caller fills the rest. */
void beats_optic(beats_t *b, tape_optic_t *out);

/* Collects a BEATS payload. Set n = 0 to start one. */
typedef struct {
    uint32_t start, last;      /* the first and last beat in it, 1/256 s */
    uint32_t pulse;
    uint16_t prev, clean;
    uint8_t n;                 /* bytes in buf; 0 = nothing to write yet */
    uint8_t buf[TAPE_MAX_PAYLOAD];
} beats_frame_t;
/* Returns 0 when the beat does not fit: append buf[0..n) with the uptime start / 256, set n = 0 and add it again. */
int beats_frame_add(beats_frame_t *f, const beat_t *b, uint8_t led);
#endif
