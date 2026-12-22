/* Motion epochs, still runs and the state machine's motion questions. Algorithms and results: docs/newfw/ALGO.md.
 * Measured on the Thumb build (GCC 12.3, -Os, Cortex-M0+): code 3800 bytes, no static RAM, motion_t 552, still_t 16, gate_t 24 bytes;
 * deepest stack 224 bytes (motion_take), 136 in motion_push. Cycles, by the M0+ instruction table over an emulated run: 1,230 a
 * sample while walking (2,240 at most), 650 at rest, 2,300 an idle second, 15,000 an epoch; walking about 31,000 a second, 0.08 %
 * of 40 MHz. 64-bit sums once a second, 64-bit divides once an epoch. */
#include "motion.h"
#include <string.h>

#define STILL_MG 50u           /* a second is still when the spread of |a| in it is below this (docs/MOTION.md) */
#define HAVE_S 13              /* samples a second needs to be judged */
#define STEP_MG 40             /* the smallest step peak in the slow band */
#define STEP_GAP_MIN 8         /* samples: steps come at 1 to 3 Hz */
#define STEP_GAP_MAX 25
#define STEP_GAP_DIFF 2        /* a regular step is this close to the median gap */
#define STEP_ROW 6
#define TURN_STILL 5           /* degrees; a run of still epochs does not hide a slow turn above this */
#define POSTURE 4              /* 16 mg; nor a new posture */

static const uint16_t lengths[4] = {10, 30, 60, 300};

uint32_t motion_sqrt(uint32_t v) {
    uint32_t r = 0, bit = 1u << 30;
    while (bit > v) bit >>= 2;
    for (; bit; bit >>= 2) {
        if (v >= r + bit) { v -= r + bit; r = (r >> 1) + bit; }
        else r >>= 1;
    }
    return r;
}

uint8_t motion_log(uint32_t v) {
    uint32_t e = 15, r;
    if (v >= 65535) return 255;
    v++;
    while (!(v >> 15)) { v <<= 1; e--; }             /* now 1..2, Q15 */
    r = e;
    for (int i = 0; i < 5; i++) {                   /* floor(32 log2 v): one bit a squaring */
        v = (v * v + (1 << 14)) >> 15;
        r <<= 1;
        if (v >> 16) { v >>= 1; r |= 1; }
    }
    r = (r + 1) >> 1;
    return (uint8_t)(r > 255 ? 255 : r);
}

static uint32_t sqrt64(uint64_t v) {                /* to 16 bits of precision, so the square root itself is 32-bit */
    uint32_t s = 0;
    while (v >> 32) { v >>= 2; s++; }
    return motion_sqrt((uint32_t)v) << s;
}

static int32_t iabs(int32_t v) { return v < 0 ? -v : v; }

/* A second-order band-pass, Q13, zeros at 0 and 12.5 Hz. */
static int32_t band(motion_bp_t *f, int32_t gain, int32_t a1, int32_t a2, int32_t x) {
    int32_t y = (gain * (x - f->x2) + a1 * f->y1 + a2 * f->y2 + 4096) >> 13;
    f->x2 = f->x1; f->x1 = x;
    f->y2 = f->y1; f->y1 = y;
    return y;
}

static void prime(motion_t *m, int32_t a) {         /* the filters as after a long time at rest */
    memset(&m->slow, 0, sizeof m->slow);
    memset(m->fast, 0, sizeof m->fast);
    m->slow.x1 = m->slow.x2 = m->fast[0].x1 = m->fast[0].x2 = a * 4;
    m->primed = 1;
}

static void epoch_start(motion_t *m) {
    memset(&m->sum, 0, sizeof *m - (uint32_t)((char *)&m->sum - (char *)m));
    m->loose.count = m->regular.count = 0;
}

void motion_length(motion_t *m, uint8_t len) {
    m->len = len;
    m->length = (uint16_t)(lengths[len & 3] * MOTION_HZ);
    m->block_len = (uint16_t)(len == 3 ? 25 * MOTION_HZ : 5 * MOTION_HZ);
}

void motion_init(motion_t *m, uint8_t len) {
    memset(m, 0, sizeof *m);
    motion_length(m, len);
}

static uint8_t median(const uint8_t *g) {           /* of 5 */
    for (int i = 0; ; i++) {
        int below = 0, same = 0;
        for (int k = 0; k < 5; k++) { below += g[k] < g[i]; same += g[k] == g[i]; }
        if (below <= 2 && below + same > 2) return g[i];
    }
}

static int row(motion_row_t *r, int fits) {         /* 6 peaks in a row, then every one counts */
    if (!fits) r->row = 1;
    else if (r->row >= STEP_ROW) r->count++;
    else if (++r->row == STEP_ROW) r->count = (uint16_t)(r->count + STEP_ROW);
    return r->row >= STEP_ROW;
}

static void steps(motion_t *m, int32_t v) {         /* v: slow band, mg */
    if (m->since < 255) m->since++;
    m->top -= m->top >> 5;
    if (v > m->top) m->top = v;
    if (m->p1 > m->p0 && m->p1 >= v && m->p1 >= STEP_MG && m->p1 * 2 >= m->top && m->since >= STEP_GAP_MIN) {
        uint8_t gap = m->since;
        int fits = gap <= STEP_GAP_MAX;
        if (row(&m->loose, fits)) { m->gap_sum += gap; m->gap_n++; }
        row(&m->regular, fits && iabs(gap - median(m->gaps)) <= STEP_GAP_DIFF);
        memmove(m->gaps + 1, m->gaps, 4);
        m->gaps[0] = gap;
        m->since = 0;
    }
    m->p0 = m->p1;
    m->p1 = v;
}

static void block_end(motion_t *m) {
    if (m->block_got && m->blocks < MOTION_BLOCKS) {
        for (int i = 0; i < 3; i++) m->mean[m->blocks][i] = (int16_t)(m->block[i] / m->block_got);
        m->blocks++;
    }
    memset(m->block, 0, sizeof m->block);
    m->block_got = 0;
}

static void second_end(motion_t *m) {
    uint32_t n = m->got_s;
    if (n >= HAVE_S && (uint64_t)m->sq * n - (uint64_t)m->sum * m->sum < n * n * (STILL_MG * STILL_MG)) {
        m->still_s++;
        if (m->still_run < 65535) m->still_run++;
    } else m->still_run = 0;
    m->e_sum += m->sum;
    m->e_sq += m->sq;
    for (int i = 0; i < 3; i++) m->e_sq_axis[i] += m->sq_axis[i];
    m->e_sq_slow += m->sq_slow;
    m->count += m->peak;
    m->sum = m->sq = m->sq_slow = 0;
    memset(m->sq_axis, 0, sizeof m->sq_axis);
    m->peak = 0;
    m->got_s = 0;
}

static int tick(motion_t *m, uint32_t n) {          /* n samples of time have passed */
    m->pos = (uint16_t)(m->pos + n);
    if (m->pos % MOTION_HZ == 0) {
        second_end(m);
        if (m->pos % m->block_len == 0) block_end(m);
    }
    return m->pos >= m->length;
}

static int32_t to_mg(int32_t raw) { return (raw * 125 + 512) >> 10; }

int motion_push(motion_t *m, const int16_t *raw) {
    int32_t v[3], a, slow, fast;
    uint32_t step = 0, sq = 0;
    if (!raw) {
        m->have_last = 0;
        if (m->since < 255) m->since++;
        return tick(m, 1);
    }
    for (int i = 0; i < 3; i++) {
        uint32_t q;
        v[i] = to_mg(raw[i]);
        q = (uint32_t)(v[i] * v[i]);
        sq += q;
        m->sq_axis[i] += q;
        m->axis[i] += v[i];
        m->block[i] += v[i];
        step += (uint32_t)iabs(v[i] - m->last[i]);
        m->last[i] = (int16_t)v[i];
    }
    a = (int32_t)motion_sqrt(sq);
    m->sum += (uint32_t)a;
    m->sq += (uint32_t)(a * a);
    if (m->have_last) {
        m->jerk += step;
        m->pairs++;
        if (step > m->jump) m->jump = (uint16_t)step;
    }
    m->have_last = 1;
    if (!m->primed) prime(m, a);

    slow = band(&m->slow, 2009, 11765, -4174, a * 4) >> 2;
    fast = band(&m->fast[1], 5401, -12039, -4893, band(&m->fast[0], 5401, 7797, -3013, a * 4)) >> 2;
    m->sq_slow += (uint32_t)(slow * slow);
    if (iabs(fast) > m->peak) m->peak = (uint16_t)iabs(fast);
    steps(m, slow);

    slow /= 8;                                      /* 8 mg; 511 squared times 7500 samples fits */
    if (slow > 511) slow = 511;
    if (slow < -511) slow = -511;
    if (slow) {
        m->rhythm0 += (uint32_t)(slow * slow);
        for (int k = 0; k < MOTION_LAG_MAX - MOTION_LAG_MIN + 3; k++) m->rhythm[k] += slow * m->past[(m->at - (MOTION_LAG_MIN - 1) - k) & 63];
    }
    m->past[m->at++ & 63] = (int16_t)slow;
    m->got_s++;
    m->block_got++;
    m->got++;
    return tick(m, 1);
}

int motion_idle(motion_t *m, const int16_t *raw) {
    int32_t a;
    uint32_t sq = 0;
    if (m->pos % MOTION_HZ) {                       /* finish a second that has begun */
        while (!motion_push(m, raw)) if (m->pos % MOTION_HZ == 0) return 0;
        return 1;
    }
    for (int i = 0; i < 3; i++) {
        int32_t v = to_mg(raw[i]);
        sq += (uint32_t)(v * v);
        m->sq_axis[i] = (uint32_t)(v * v) * MOTION_HZ;
        m->axis[i] += v * MOTION_HZ;
        m->block[i] += v * MOTION_HZ;
        m->last[i] = (int16_t)v;
    }
    a = (int32_t)motion_sqrt(sq);
    m->sum = (uint32_t)a * MOTION_HZ;
    m->sq = (uint32_t)(a * a) * MOTION_HZ;
    m->got_s = MOTION_HZ;
    m->block_got = (uint16_t)(m->block_got + MOTION_HZ);
    m->got = (uint16_t)(m->got + MOTION_HZ);
    m->pairs = (uint16_t)(m->pairs + MOTION_HZ);
    m->have_last = 1;
    prime(m, a);
    memset(m->past, 0, sizeof m->past);
    m->p0 = m->p1 = m->top = 0;
    m->since = 255;
    return tick(m, MOTION_HZ);
}

static uint32_t angle(const int16_t *a, const int16_t *b) {     /* degrees between two vectors in mg */
    static const uint16_t atans[9] = {11520, 6801, 3593, 1824, 916, 458, 229, 115, 57};    /* atan(2^-i), 1/256 degree */
    int32_t u[3], w[3], c[3], dot = 0, big, y, x, t = 0;
    for (int i = 0; i < 3; i++) { u[i] = a[i] >> 2; w[i] = b[i] >> 2; dot += u[i] * w[i]; }
    for (int i = 0; i < 3; i++) c[i] = u[(i + 1) % 3] * w[(i + 2) % 3] - u[(i + 2) % 3] * w[(i + 1) % 3];
    big = iabs(dot) | iabs(c[0]) | iabs(c[1]) | iabs(c[2]);
    if (!big) return 180;                           /* the mean has no direction: the hand turned over */
    while (big >> 14) { big >>= 1; dot /= 2; for (int i = 0; i < 3; i++) c[i] /= 2; }
    y = (int32_t)motion_sqrt((uint32_t)(c[0] * c[0] + c[1] * c[1] + c[2] * c[2])) << 8;
    x = iabs(dot) << 8;
    for (int i = 0; i < 9; i++) {                   /* turn the vector onto the x axis */
        int32_t dx = y >> i, dy = x >> i;
        if (y > 0) { x += dx; y -= dy; t += atans[i]; }
        else { x -= dx; y += dy; t -= atans[i]; }
    }
    if (t < 0) t = 0;
    t = (t + 128) >> 8;
    return (uint32_t)(dot < 0 ? 180 - t : t);
}

static uint8_t rhythm(const motion_t *m) {          /* 0..15: the first peak of the autocorrelation near the highest */
    const int32_t *r = m->rhythm;
    int32_t top = 0;
    int n = MOTION_LAG_MAX - MOTION_LAG_MIN + 1, pass;
    if (m->rhythm0 < (uint32_t)m->got * 4) return 0;            /* under 16 mg: nothing swings */
    for (pass = 0; pass < 2; pass++)
        for (int k = 1; k <= n; k++) {
            if (r[k] < r[k - 1] || r[k] < r[k + 1]) continue;
            if (pass == 0) { if (r[k] > top) top = r[k]; }
            else if (r[k] > 0 && r[k] >= top - top / 5) {
                uint32_t s = ((uint32_t)r[k] + m->rhythm0 / 30) / (m->rhythm0 / 15 + 1);
                return (uint8_t)(s > 15 ? 15 : s);
            }
        }
    return 0;
}

static int8_t to_i8(int32_t v) {                    /* mg to 16 mg */
    v = (v + 8) >> 4;
    return (int8_t)(v > 127 ? 127 : v < -128 ? -128 : v);
}

static uint8_t to_u8(uint32_t v) { return (uint8_t)(v > 255 ? 255 : v); }

int motion_take(motion_t *m, tape_motion_t *out) {
    int32_t n = m->got;
    uint64_t var[3], all = 0;
    int still = m->still_s >= m->length / MOTION_HZ;
    block_end(m);
    memset(out, 0, sizeof *out);
    out->len = m->len & 7;
    if (n) {
        int16_t mean[3];
        uint32_t turn = 0, missing = ((uint32_t)(m->length - n) * 16 + m->length / 2u) / m->length;
        for (int i = 0; i < 3; i++) {
            mean[i] = (int16_t)(m->axis[i] / n);
            var[i] = m->e_sq_axis[i] * (uint32_t)n - (uint64_t)((int64_t)m->axis[i] * m->axis[i]);
            all += var[i];
        }
        out->x = to_i8(mean[0]); out->y = to_i8(mean[1]); out->z = to_i8(mean[2]);
        out->spread = motion_log((sqrt64(m->e_sq * (uint32_t)n - (uint64_t)m->e_sum * m->e_sum) + (uint32_t)n / 2) / (uint32_t)n);
        out->jerk = motion_log(m->pairs ? (m->jerk + m->pairs / 2u) / m->pairs : 0);
        out->count = motion_log(m->count);
        out->still_s = to_u8(m->still_s);
        for (int i = 0; i < m->blocks; i++) {
            uint32_t t = angle(m->mean[i], mean);
            if (t > turn) turn = t;
        }
        out->turn = (uint8_t)turn;
        out->loose = to_u8(m->loose.count);
        out->regular = to_u8(m->regular.count);
        if (m->gap_n) out->gap = to_u8((m->gap_sum * 8 + m->gap_n / 2u) / m->gap_n);
        out->rhythm = rhythm(m) & 15;
        out->missing = (missing > 15 ? 15 : missing) & 15;
        out->energy = motion_log(motion_sqrt((uint32_t)(m->e_sq_slow / (uint32_t)n)));
        while (all >> 28) { all >>= 1; var[0] >>= 1; var[1] >>= 1; }
        if (all) {
            uint32_t d = (uint32_t)all;
            out->share_x = (((uint32_t)var[0] * 15 + d / 2) / d) & 15;
            out->share_y = (((uint32_t)var[1] * 15 + d / 2) / d) & 15;
        }
        out->jump = motion_log(m->jump);
        still = still && turn <= TURN_STILL;
    } else out->missing = 15;
    epoch_start(m);
    return still;
}

int still_add(still_t *s, const tape_motion_t *e) {
    int32_t units = e->len == 0 ? 0 : lengths[e->len & 3] / 30, n = s->units;
    if (!units || n + units > 255) return 0;
    if (n && (iabs(s->x / n - e->x) > POSTURE || iabs(s->y / n - e->y) > POSTURE || iabs(s->z / n - e->z) > POSTURE)) return 0;
    s->units = (uint8_t)(n + units);
    s->x += e->x * units; s->y += e->y * units; s->z += e->z * units;
    return 1;
}

void still_take(still_t *s, tape_still_t *out) {
    int32_t n = s->units ? s->units : 1;
    out->units = s->units;
    out->x = (int8_t)(s->x / n); out->y = (int8_t)(s->y / n); out->z = (int8_t)(s->z / n);
    memset(s, 0, sizeof *s);
}

/* NF4 section 3.1's rules, a bit a minute. */
#define REST_S 54              /* a minute at rest: at most 6 s of movement */
#define EASY_S 20              /* a minute with more still seconds than this is not exercise */
#define HARD_S 3
#define HARD_JERK 139          /* L(400 mg a sample) */
#define HARD_RHYTHM 8          /* of 15 */
#define WALK_STEPS 20
#define QUIET_JUMP 108         /* L(100 mg): sensor noise and pulse stay below */
#define QUIET_MIN 10

static int bits(uint32_t v) { int n = 0; for (; v; v &= v - 1) n++; return n; }

static void minute(gate_t *g, uint32_t still, uint32_t jerk) {
    g->still = g->still << 1 | (still >= REST_S);
    g->easy = g->easy << 1 | (still > EASY_S);
    g->hard = g->hard << 1 | (still <= HARD_S && (jerk > HARD_JERK || g->rhythm >= HARD_RHYTHM));
    if (g->flags & GATE_REST) {
        if (!(g->still & 31) || g->steps >= WALK_STEPS) { g->flags &= (uint8_t)~GATE_REST; g->still = 0; }
    } else if (bits(g->still & 0xFFFFF) >= 17) g->flags |= GATE_REST;
    if (g->flags & GATE_ACTIVE) {
        if (bits(g->easy & 63) >= 5) { g->flags &= (uint8_t)~GATE_ACTIVE; g->hard = 0; }
    } else if (bits(g->hard & 31) >= 4) { g->flags |= GATE_ACTIVE; g->easy = 0; }
    if (g->moved || still < 60) g->quiet = 0;
    else if (++g->quiet >= QUIET_MIN) { g->quiet = 0; g->flags |= GATE_CHECK_WORN; }
}

uint8_t gate_push(gate_t *g, const tape_motion_t *e) {
    uint32_t len = lengths[e->len & 3], still = e->still_s == 255 ? 300 : e->still_s, steps = g->steps + e->regular;
    uint8_t out;
    g->still_s = (uint16_t)(g->still_s + still);
    g->jerk = (uint16_t)(g->jerk + e->jerk);
    g->secs = (uint16_t)(g->secs + len);
    g->steps = to_u8(steps);
    if (e->rhythm > g->rhythm) g->rhythm = e->rhythm;
    if (e->jump > QUIET_JUMP) g->moved = 1;
    g->epochs++;
    if (g->secs >= 60) {
        uint32_t n = g->secs / 60, s = g->still_s / n, j = g->jerk / g->epochs;
        g->steps = (uint8_t)(g->steps / n);
        while (n--) minute(g, s, j);
        g->still_s = g->jerk = g->secs = 0;
        g->steps = g->rhythm = g->moved = g->epochs = 0;
    }
    out = g->flags;
    g->flags &= (uint8_t)~GATE_CHECK_WORN;
    return out;
}
