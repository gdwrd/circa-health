/* Beat detection on the green light. Algorithm and results: docs/newfw/ALGO.md.
 * Measured on the Thumb build (GCC 12.3, -Os, Cortex-M0+): code 1727 bytes, no static RAM, beats_t 188 and beats_frame_t 268 bytes;
 * deepest stack 120 bytes. Cycles, by the M0+ instruction table over an emulated run: 175 a sample, 2,000 to 2,500 for the sample
 * that confirms a beat, 320 to add it to a frame, 1,090 a summary; about 6,500 a second at 62 bpm, 0.02 % of 40 MHz. */
#include "beats.h"
#include "motion.h"
#include <string.h>

#define WARM 25                /* samples */
#define APART 6                /* samples; of two upstrokes this close only the steeper one is a beat */
#define SAME_PERCENT 81        /* correlation squared: 0.9 with the average upstroke */
#define BEAT_PERCENT 36        /* 0.6: anything less alike is not a beat */
#define MIN_INTERVAL 77u       /* 300 ms */
#define MAX_INTERVAL 512u      /* 2 s */

/* A plain upstroke to start from: the first beats teach the wearer's. */
static const int8_t plain[BEATS_SHAPE] = {-30, -30, -20, 10, 70, 100, 70, 10, -20, -30, -30};

void beats_init(beats_t *b) {
    memset(b, 0, sizeof *b);
    memcpy(b->shape, plain, sizeof plain);
}

static void optic_start(beats_t *b) {
    memset(&b->samples, 0, sizeof *b - (uint32_t)((char *)&b->samples - (char *)b));
}

void beats_start(beats_t *b, uint32_t t0, uint16_t period) {
    b->now = t0 - period;
    b->period = period;
    b->n = 0;
    b->warm = WARM;
    b->top = b->best = 0;
    b->have_last = b->broken = 0;
    b->size = 0;
    optic_start(b);
}

static void lost_track(beats_t *b) {
    b->n = 0;
    b->best = 0;
    b->broken = 1;
}

void beats_skip(beats_t *b, uint32_t n) {
    b->now += n * b->period;
    b->lost += n;
    if (!n) b->size = 0;
    lost_track(b);
}

static int32_t iabs(int32_t v) { return v < 0 ? -v : v; }

/* How like the average upstroke is the one at sample k? Percent of the squared correlation; and learns from it. */
static uint32_t likeness(beats_t *b, uint32_t k) {
    int32_t w[BEATS_SHAPE], mean = 0, big = 1, dot = 0, ww = 0, ss = 0, scale;
    for (int i = 0; i < BEATS_SHAPE; i++) mean += w[i] = b->slope[(k + (uint32_t)i - BEATS_HALF) & 15];
    mean /= BEATS_SHAPE;
    for (int i = 0; i < BEATS_SHAPE; i++) {
        w[i] -= mean;
        if (iabs(w[i]) > big) big = iabs(w[i]);
    }
    scale = (120 << 16) / big;
    for (int i = 0; i < BEATS_SHAPE; i++) {
        int32_t v = (w[i] * scale) >> 16, s = b->shape[i];
        dot += v * s; ww += v * v; ss += s * s;
        b->shape[i] = (int8_t)(s + ((v - s + 4) >> 3));
    }
    if (dot <= 0 || !ww || !ss) return 0;
    while (dot >> 15) { dot >>= 1; ww >>= 1; ss >>= 1; }        /* the ratio stays */
    return (uint32_t)(dot * dot) / ((uint32_t)(ww * (ss >> 4) / 100 + 1) << 4);
}

static uint32_t median(const beats_t *b) {          /* of the recent intervals there are; 0 with fewer than 3 */
    int have = 0;
    while (have < 5 && b->recent[have]) have++;
    if (have < 3) return 0;
    for (int i = 0; ; i++) {
        int below = 0, same = 0;
        for (int k = 0; k < have; k++) { below += b->recent[k] < b->recent[i]; same += b->recent[k] == b->recent[i]; }
        if (below <= have / 2 && below + same > have / 2) return b->recent[i];
    }
}

static int beat(beats_t *b, beat_t *out) {
    uint32_t k = b->best_n, like, mid, d;
    int32_t s0 = b->slope[(k - 1) & 15], s1 = b->slope[k & 15], s2 = b->slope[(k + 1) & 15], den = 2 * s1 - s0 - s2, off = 0;
    int good;
    like = likeness(b, k);
    if (like < BEAT_PERCENT || s0 > s1) return 0;               /* s0 > s1: the tail of the upstroke before */
    good = like >= SAME_PERCENT;
    while (den >> 14) { den >>= 1; s0 >>= 1; s2 >>= 1; }
    if (den > 0) off = (s2 - s0) * (int32_t)(b->period / 2) / den;             /* the top of the parabola through the three */
    out->at = (b->now - (b->n - k + 2) * b->period + (uint32_t)off + 128) >> 8;
    out->interval = 0;
    out->pulse = (uint32_t)(b->high - b->low);
    out->kind = TAPE_BEAT_LOW;
    if (good) {
        if (!b->size) b->size = out->pulse;
        good = out->pulse * 2 <= b->size * 5;      /* a hand that swings looks like a pulse, only larger */
        b->size += good ? (uint32_t)((int32_t)(out->pulse - b->size) >> 3) : (b->size >> 4) + 1;
    }
    if (b->have_last) {
        out->interval = d = (out->at - b->last_at) & 0xFFFFFF;
        mid = median(b);
        if (b->broken || d > MAX_INTERVAL || (mid && d * 4 > mid * 7)) out->kind = TAPE_BEAT_GAP;
        else if (good && b->last_good && mid && d >= MIN_INTERVAL && (uint32_t)iabs((int32_t)(d - mid)) * 4 <= mid) out->kind = TAPE_BEAT_OK;
        if (!b->broken && good && b->last_good && d >= MIN_INTERVAL && d <= MAX_INTERVAL) {
            memmove(b->recent + 1, b->recent, sizeof b->recent - sizeof b->recent[0]);
            b->recent[0] = (uint16_t)d;
        }
        if (out->kind == TAPE_BEAT_OK) {
            b->clean++;
            b->clean_time += d;
            b->pulse += out->pulse;
            if (b->before) {
                int32_t e = (int32_t)d - b->before;
                b->diffs++;
                b->diff_sq += (uint32_t)(e * e);
            }
            b->before = (uint16_t)d;
        } else b->before = 0;
    }
    b->last_at = out->at;
    b->last_good = (uint8_t)good;
    b->have_last = 1;
    b->broken = 0;
    b->low = b->high = b->x[b->n & 3];
    return 1;
}

int beats_push(beats_t *b, int32_t x, beat_t *out) {
    int32_t s, jump = b->n ? iabs(x - b->x[b->n & 3]) : 0;
    b->now += b->period;
    b->samples++;
    b->level += (uint32_t)(x < 0 ? 0 : x);
    if (b->n && (jump > iabs(x) >> 4 || (!b->warm && jump > b->top))) {        /* not blood: a knock, a start, another LED level */
        if (b->warm) { b->warm = WARM; b->top = 0; }
        else if (jump > b->top) b->top = 2 * b->top + 1;       /* so that a pulse grown larger gets through soon */
        lost_track(b);
    }
    b->n++;
    if (b->n <= 4) {
        b->x[b->n & 3] = x;
        b->slope[b->n & 15] = 0;
        if (b->n == 1) b->low = b->high = x;
        return 0;
    }
    /* the fall over three samples, smoothed over three; it belongs to sample n - 2 */
    s = b->x[b->n & 3] + b->x[(b->n - 3) & 3] - b->x[(b->n - 1) & 3] - x;
    b->x[b->n & 3] = x;
    b->slope[b->n & 15] = s;
    if (x < b->low) b->low = x;
    if (x > b->high) b->high = x;
    b->top -= b->top >> 6;
    if (s > b->top) b->top = s;
    if (b->warm) { b->warm--; return 0; }
    if (s > b->best && s * 5 > b->top * 2) { b->best = s; b->best_n = b->n; }
    if (!b->best || b->n - b->best_n < APART) return 0;
    b->best = 0;
    return b->best_n > BEATS_HALF + 4 && beat(b, out);      /* its shape needs that many slopes before it */
}

void beats_optic(beats_t *b, tape_optic_t *out) {
    uint32_t time = (b->samples + b->lost) * b->period >> 8, v = 0;
    out->level = 0;
    if (b->samples) {
        v = b->level / b->samples;
        out->level = (uint16_t)(v > 65535 ? 65535 : v);
    }
    v = time ? (b->clean_time * 100 + time / 2) / time : 0;
    out->valid = (uint8_t)(v > 100 ? 100 : v);
    out->bpm = (uint8_t)(b->clean ? (15360 * b->clean + b->clean_time / 2) / b->clean_time : 0);
    out->pulse = motion_log(b->clean ? b->pulse / b->clean : 0);
    v = b->diffs ? motion_sqrt((b->diff_sq * 64 / b->diffs) * 61 / 16) : 0;     /* 1/256 s to 1/4 ms: times 15.625 */
    out->rmssd = (uint16_t)v;
    optic_start(b);
}

int beats_frame_add(beats_frame_t *f, const beat_t *b, uint8_t led) {
    if (!f->n) {
        tape_beats_t h = {0, BEATS_VERSION, 0, 0, led};
        if (!b->interval || b->kind == TAPE_BEAT_GAP) return 1;                 /* a frame starts with an interval */
        f->start = b->at - b->interval;
        f->prev = (uint16_t)b->interval;
        f->pulse = f->clean = 0;
        h.start = (uint8_t)f->start;
        h.first = (uint16_t)(b->interval | (b->kind == TAPE_BEAT_LOW ? 0x8000u : 0));
        memcpy(f->buf, &h, sizeof h);
        f->n = sizeof h;
    } else {
        if (b->at - f->start > 60 * 256 || f->n + 3u > sizeof f->buf) return 0;
        f->n = (uint8_t)(f->n + tape_beat(f->buf + f->n, &f->prev, (uint16_t)b->interval, b->kind));
    }
    f->last = b->at;
    if (b->kind == TAPE_BEAT_OK) {
        f->pulse += b->pulse;
        f->clean++;
        f->buf[4] = motion_log(f->pulse / f->clean);
    }
    return 1;
}
