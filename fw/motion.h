/* Motion: what an epoch of accelerometer samples looks like, and is the hand still or active. Algorithms, constants and results:
 * docs/newfw/ALGO.md; the bytes: docs/newfw/TAPE.md. Plain C99 for the ring and the host. The caller owns the state; no locking. */
#ifndef MOTION_H
#define MOTION_H
#include <stdint.h>
#include "tape.h"

#define MOTION_HZ 25
#define MOTION_LAG_MIN 8       /* samples: 3 steps a second */
#define MOTION_LAG_MAX 36      /* 0.7 a second */
#define MOTION_BLOCKS 12

typedef struct { int32_t x1, x2, y1, y2; } motion_bp_t;

typedef struct {               /* one gap test for a row of steps */
    uint8_t row;               /* peaks in the row, up to 6 */
    uint16_t count;            /* steps this epoch */
} motion_row_t;

typedef struct {
    /* carried from epoch to epoch */
    int16_t last[3];           /* mg */
    uint8_t have_last, primed;
    motion_bp_t slow, fast[2]; /* 0.5 to 3 Hz; 3 to 11 Hz */
    int16_t past[64];          /* the slow band, 8 mg; a ring, so that no sample moves the others */
    uint8_t at;                /* where the next goes */
    int32_t p0, p1, top;       /* step peaks: the last two values, and the decaying height */
    uint8_t since, gaps[5];
    motion_row_t loose, regular;
    uint16_t still_run;        /* seconds still in a row, up to now: the moment for an optical window */
    uint8_t len;               /* TAPE.md epoch length code */
    uint16_t length, block_len;                         /* samples */
    /* this second */
    uint32_t sum, sq, sq_axis[3], sq_slow;
    uint16_t peak;
    uint8_t got_s;
    /* this block, for the turn */
    int32_t block[3];
    uint16_t block_got;
    /* this epoch */
    uint8_t blocks;
    uint16_t pos, got, pairs, still_s, jump, gap_n;
    uint32_t e_sum, jerk, count, gap_sum, rhythm0;
    int32_t axis[3], rhythm[MOTION_LAG_MAX - MOTION_LAG_MIN + 3];       /* one lag more at each end, to see a peak */
    uint64_t e_sq, e_sq_axis[3], e_sq_slow;
    int16_t mean[MOTION_BLOCKS][3];
} motion_t;

/* len: 0 = 10 s, 1 = 30 s, 2 = 60 s, 3 = 300 s. To change the length later, call motion_length right after motion_take. */
void motion_init(motion_t *m, uint8_t len);
void motion_length(motion_t *m, uint8_t len);

/* One sample: the three OUT registers as they are, left-justified at +-4 g (1/8192 g), 12 or 14 bits alike. NULL = a lost sample.
 * Returns 1 when the epoch is complete: call motion_take before the next sample. */
int motion_push(motion_t *m, const int16_t *raw);

/* One second without FIFO data because the motion interrupt has not fired: raw is one sample, for the posture. Returns as motion_push. */
int motion_idle(motion_t *m, const int16_t *raw);

/* Writes the epoch and starts the next one. The caller sets out->taps and out->state. Returns 1 if nothing moved: see still_add. */
int motion_take(motion_t *m, tape_motion_t *out);

/* A run of epochs in which nothing moved. Zero it to start. */
typedef struct { uint8_t units; int32_t x, y, z; } still_t;
/* Adds an epoch for which motion_take returned 1. Returns 0 if it does not belong (other posture, 10 s epoch, run full): write the run
 * with still_take, then add it again; if refused by an empty run, store the epoch as it is. */
int still_add(still_t *s, const tape_motion_t *e);
void still_take(still_t *s, tape_still_t *out);         /* and empties the run */

/* What the state machine asks about motion. Zero it to start; feed it every epoch, absorbed in a run or not. */
enum { GATE_REST = 1, GATE_ACTIVE = 2, GATE_CHECK_WORN = 4 };
typedef struct {
    uint32_t still, easy, hard;                         /* a bit a minute, newest lowest */
    uint16_t still_s, jerk, secs;
    uint8_t steps, rhythm, moved, epochs, quiet, flags;
} gate_t;
/* Returns GATE_REST | GATE_ACTIVE as they stand, plus GATE_CHECK_WORN once after every 10 minutes without any movement. */
uint8_t gate_push(gate_t *g, const tape_motion_t *e);

uint32_t motion_sqrt(uint32_t v);                       /* rounded down */
uint8_t motion_log(uint32_t v);                         /* TAPE.md's L(v) */
#endif
