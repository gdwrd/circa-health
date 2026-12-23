/* Main: the ring's state machine, the light scheduler, and what goes on the tape.  One task does everything; it sleeps until a
   sensor's queue is full, a phone writes, or a deadline passes.  As built: docs/newfw/MAIN.md. */
#include <string.h>
#include <app_msg.h>
#include <flash_device.h>
#include <ftl.h>
#include <gap.h>
#include <os_msg.h>
#include <os_sync.h>
#include <os_task.h>
#include <rtl876x_wdg.h>
#include "beats.h"
#include "motion.h"
#include "rescue.h"
#include "ring.h"
#include "startlog.h"

#define SECOND 1000u
#define MINUTE 60000u
#define TAPE_BASE 0x00872000
#define EVENT_WAKE 0xF0                                 /* ours, beside the stack's in the event queue */

#define BATCH 30                                        /* samples: 1.2 s */
#define BATCH_LIVE 10
#define SETTLE_S 10                                     /* still this long: the accelerometer goes to its own motion interrupt, light may start */
#define LATE_MS (5 * MINUTE)                            /* a day window waits this long for stillness */
#define PERIOD_DAY MINUTE
#define PERIOD_NIGHT (5 * MINUTE)
#define PERIOD_LOW (15 * MINUTE)
#define NIGHT_PERIODS 96                                /* 8 h of them: the credit is spread over so many */
#define NIGHT_MIN_S 75
#define DAY_S 60
#define NO_CONTACT_MS (5 * SECOND)
#define NO_BEATS_MS (20 * SECOND)
#define WORKOUT_MS (240 * MINUTE)
#define WORKOUT_STILL_S 900
#define LOW_MV 3500
#define ECONOMY_ON 47872                                /* 3 h of economy records under the 49,152 that can always be read */
#define ECONOMY_OFF 28672
#define WORKOUTS 3                                      /* starts a minute: a phone in a loop would push unsent data out */
#define STILL_UNITS 10                                  /* a still run is written every 5 minutes: that much is lost with the power */
#define BEATS_LEAST 26                                  /* bytes: a shorter frame is not worth the 11 that every one costs */

struct ring ring;
static void *event_queue, *io_queue, *app_task;
static uint32_t next_run;

void wake_by(uint32_t t) { if ((int32_t)(t - next_run) < 0) { next_run = t; } }
void wake_app(void)
{
    uint8_t event = EVENT_WAKE;
    if (event_queue) { os_msg_send(event_queue, &event, 0); }
}

/* ---- the tape's flash: read past the cache, as what was just written must come back */
static void flash_get(uint32_t at, void *to, uint32_t n) { memcpy(to, (const void *)RAW(TAPE_BASE + at), n); }
static void flash_put(uint32_t at, const void *data, uint32_t n) { flash_write_locked(TAPE_BASE + at, n, (uint8_t *)data); }
static void flash_clear(uint32_t at) { flash_erase_locked(FLASH_ERASE_SECTOR, TAPE_BASE + at); }
static const tape_flash_t tape_flash = {flash_get, flash_put, flash_clear};

static uint8_t dropped;                                 /* light windows since the last STATUS that were due and gave nothing */
static uint8_t looks;                                   /* at the battery since the last STATUS */

static void put_status(uint8_t why)
{
    uint32_t kb = unsent() / 1024;
    tape_status_t s = {ring.state, why, ring.mv, ring.percent, ring.charger, (uint8_t)(kb > 255 ? 255 : kb), dropped};
    tape_append(&ring.tape, TAPE_STATUS, &s, sizeof s, uptime_at(now_ms()));
    dropped = looks = 0;
}

static void put_event(uint8_t code, uint8_t value)
{
    uint8_t e[2] = {code, value};
    tape_append(&ring.tape, TAPE_EVENT, e, sizeof e, uptime_at(now_ms()));
}

/* n bytes of payload fit in what is left of the tape's page and `more` would not: written now they fill it, later it stays empty. */
static bool fills_page(uint32_t n, uint32_t more)
{
    uint32_t left = TAPE_PAGE - ring.tape.pos % TAPE_PAGE;
    return n + 5 <= left && n + 5 + more > left;
}

/* ---- the light window, which motion looks at too */
enum { NOTHING, CHECK, BEATS };
static struct
{
    uint8_t kind;                                       /* what the scheduler wants of the light; a stream may keep it on besides */
    uint32_t start, length;                             /* ms; length 0: until told */
    uint32_t base;                                      /* uptime s that beat times count from */
    uint32_t contact, minute;                           /* last contact; the last summary of a long window */
    uint32_t jerk, pairs;
    bool any;                                           /* a clean beat was found */
} win;
static void add_jerk(uint32_t jerk) { if (win.kind == BEATS) { win.jerk += jerk; win.pairs++; } }

/* ---- motion */
enum { ACCEL_OFF, ACCEL_WATCH, ACCEL_STREAM };
static struct
{
    uint8_t mode, batch, errors, count;                 /* count: epochs waiting in frame */
    uint32_t since, served;                             /* mode started; queue last read */
    uint32_t failed_at;                                 /* with errors: tried again a second later */
    uint32_t fed;                                       /* the epochs have everything up to here */
    int16_t rest[3];                                    /* posture while nothing moves */
    uint32_t rest_at;
    uint32_t frame_end, run_end;                        /* uptime s */
    motion_t m;
    still_t run;
    gate_t gate;
    uint8_t gate_says;
    tape_motion_t frame[6];
} mo;

static bool recording(void) { return ring.state != CHARGER && ring.state != OFF; }
static bool at_rest(void)
{
    return mo.mode == ACCEL_WATCH || (mo.mode == ACCEL_STREAM && mo.m.still_run >= SETTLE_S && now_ms() - mo.since >= SETTLE_S * SECOND);
}

/* In a row of steps: the swinging hand moves the light as a pulse does. */
static bool stepping(void) { return mo.mode == ACCEL_STREAM && mo.m.loose.row >= 6 && mo.m.since <= MOTION_HZ; }

static uint8_t epoch_length(void)
{
    if (ring.state == WORKOUT) { return 0; }
    if (ring.state == LOW || ring.economy) { return 3; }
    return ring.state == SLEEP ? 1 : 2;
}

static void frame_flush(void)
{
    if (mo.count) { tape_append(&ring.tape, TAPE_MOTION, mo.frame, mo.count * sizeof *mo.frame, mo.frame_end); }
    mo.count = 0;
}

static void run_flush(void)
{
    tape_still_t s;
    if (!mo.run.units) { return; }
    still_take(&mo.run, &s);
    tape_append(&ring.tape, TAPE_STILL, &s, sizeof s, mo.run_end);
}

/* An epoch is complete; it ends at t. */
static void epoch(uint32_t t)
{
    static const uint8_t in_a_frame[4] = {6, 2, 5, 1};  /* a minute's; of whole minutes five, as a still run */
    uint32_t end = uptime_at(t);
    tape_motion_t e;
    bool still = motion_take(&mo.m, &e);

    e.state = ring.state & 7;
    mo.gate_says = gate_push(&mo.gate, &e);
    if (mo.gate_says & GATE_CHECK_WORN) { ring.want_check = true; }
    if (still)
    {
        frame_flush();
        if (!still_add(&mo.run, &e)) { run_flush(); still = still_add(&mo.run, &e); }
        mo.run_end = end;
        if (mo.run.units >= STILL_UNITS) { run_flush(); }
    }
    if (!still)
    {
        run_flush();
        mo.frame[mo.count++] = e;
        mo.frame_end = end;
        if (mo.count >= in_a_frame[e.len & 3] || fills_page(mo.count * sizeof *mo.frame, sizeof *mo.frame)) { frame_flush(); }
    }
    motion_length(&mo.m, epoch_length());
}

static void push(const int16_t *xyz, uint32_t t)
{
    uint32_t before = mo.m.jerk;
    int full = motion_push(&mo.m, xyz);
    add_jerk(mo.m.jerk - before);
    if (full) { epoch(t); }
}

/* A chip counts as dead after three failures a second apart: what follows within the second is the same trouble. */
static bool paused(uint8_t errors, uint32_t failed_at, uint32_t t) { return errors && t - failed_at < SECOND; }

static void accel_failed(void)
{
    uint32_t t = now_ms();
    if (paused(mo.errors, mo.failed_at, t)) { return; }
    mo.failed_at = t;
    if (++mo.errors < 3) { return; }
    ring.accel_ok = false;
    mo.mode = ACCEL_OFF;
    frame_flush();                                      /* what comes after the gap is another frame: epochs in one are consecutive */
}

static void rest_look(uint32_t t)                       /* while the chip watches, every 25 s */
{
    if (t - mo.rest_at < 25 * SECOND) { return; }
    if (accel_posture(mo.rest) && accel_ack()) { mo.errors = 0; }           /* ack: an edge that got lost would leave the line high */
    else { mo.mode = ACCEL_OFF; accel_failed(); }                           /* it may have reset itself: set up again */
    mo.rest_at = t;
}

/* Nothing has moved up to t: the posture stands for the samples. */
static void rest_until(uint32_t t)
{
    rest_look(t);
    while (t - mo.fed >= SECOND)
    {
        uint32_t ms = 40 * (MOTION_HZ - mo.m.pos % MOTION_HZ);
        int full = motion_idle(&mo.m, mo.rest);
        mo.fed += ms;
        if (full) { epoch(mo.fed); }
    }
}

static void motion_start(uint32_t t)                    /* recording begins, or goes on after a pause */
{
    motion_init(&mo.m, epoch_length());
    memset(&mo.gate, 0, sizeof mo.gate);
    mo.gate_says = 0;
    mo.fed = t;
}

static void accel_mode(uint8_t mode, uint8_t batch, uint32_t t)
{
    if (mode == mo.mode && (mode != ACCEL_STREAM || batch == mo.batch)) { return; }
    if (mo.mode == ACCEL_WATCH && recording())
    {
        rest_until(t);
        while (t - mo.fed >= 40) { mo.fed += 40; push(mo.rest, mo.fed); }
    }
    if (!(mode == ACCEL_STREAM ? accel_stream(batch) : mode == ACCEL_WATCH ? accel_watch() : accel_off()))
    {
        if (mode == ACCEL_STREAM) { mo.mode = ACCEL_OFF; }                  /* half set up, and what moved it is told once only: streaming is tried again */
        accel_failed();
        return;
    }
    mo.mode = mode;
    mo.batch = batch;
    mo.since = mo.served = mo.fed = mo.rest_at = t;
}

/* Empties the queue. */
static void motion_read(uint32_t t)
{
    int16_t xyz[32][3];
    bool lost = false;
    int n = accel_read(xyz, &lost);

    if (!n && t - mo.served >= SECOND / 2) { mo.mode = ACCEL_OFF; n = -1; } /* no sample in all that time: it has reset itself */
    if (n < 0) { accel_failed(); return; }
    mo.errors = 0;
    if (n && streaming & STREAM_MOTION) { if (lost) { stream_lost(STREAM_MOTION, (t - mo.served) / 40 - (uint32_t)n); } stream_motion(t - 40 * (uint32_t)(n - 1), xyz, (uint32_t)n); }
    if (recording())
    {
        if (lost) { for (uint32_t gone = (t - mo.served) / 40; gone-- > (uint32_t)n; ) { push(NULL, t); } }
        for (int i = 0; i < n; i++) { push(xyz[i], t); }
        if (n) { memcpy(mo.rest, xyz[n - 1], sizeof mo.rest); }
    }
    mo.served = mo.fed = t;
}

static bool take_pin(uint8_t pin)                       /* against the interrupt that sets it */
{
    uint32_t s = os_lock();
    bool was = pins & pin;
    pins &= (uint8_t)~pin;
    os_unlock(s);
    return was;
}

static void motion_run(uint32_t t)
{
    bool live = streaming & STREAM_MOTION, fired;
    uint8_t batch = live ? BATCH_LIVE : BATCH;

    if (ring.accel_ok && paused(mo.errors, mo.failed_at, t)) { wake_by(mo.failed_at + SECOND); return; }
    fired = take_pin(PIN_ACCEL);
    if (!ring.accel_ok) { return; }
    if (mo.mode == ACCEL_STREAM && (fired || t - mo.served >= 40u * mo.batch + 200)) { motion_read(t); }     /* the late read: a lost edge */
    if (mo.mode == ACCEL_WATCH && fired)
    {
        if (t - mo.since < SECOND / 2) { accel_ack(); fired = false; }      /* its filter settling, not the hand */
        else if (ring.state == OFF) { ring.want_check = true; }
    }
    if (ring.state == CHARGER) { accel_mode(ACCEL_OFF, 0, t); }
    else if (live || ring.state == WORKOUT) { accel_mode(ACCEL_STREAM, batch, t); }
    else if (ring.state == OFF) { accel_mode(ring.want_check || !passed(t, ring.check_due) ? ACCEL_OFF : ACCEL_WATCH, 0, t); }     /* one movement is enough until the next check: in a pocket it would fire 12 times a second */
    else if (mo.mode != ACCEL_WATCH) { if (at_rest()) { motion_read(t); accel_mode(ACCEL_WATCH, 0, t); } else { accel_mode(ACCEL_STREAM, BATCH, t); } }
    else if (fired) { accel_mode(ACCEL_STREAM, BATCH, t); }
    if (mo.mode == ACCEL_WATCH) { if (recording()) { rest_until(t); } else { rest_look(t); } }
    if (mo.mode == ACCEL_STREAM) { wake_by(mo.served + 40u * mo.batch + 200); }
}

/* ---- light */
static struct
{
    uint8_t led, on_with;                               /* the last good LED code; the one now lit, 0 = proximity only */
    bool lit;
    uint8_t errors, low, high, off_below, on_from, proximity, checks;
    uint16_t ntc, period;                               /* period: a sample on our clock, 1/65536 s */
    uint32_t read_at, clock_at, samples;                /* the measured rate counts from here */
    uint32_t failed_at;                                 /* as the accelerometer's */
    uint32_t due, checked;
    uint32_t credit, credit_at;                         /* the allowance: seconds of light x 1440 */
    uint32_t led_ms;
    beats_t b;
    beats_frame_t frame;
} li;

static void beats_flush(void)
{
    if (li.frame.n) { tape_append(&ring.tape, TAPE_BEATS, li.frame.buf, li.frame.n, win.base + (li.frame.start >> 8)); }
    li.frame.n = 0;
}

static void summary(uint8_t end, uint32_t t)
{
    tape_optic_t o = {0};
    beats_optic(&li.b, &o);
    o.end = end;
    o.led = li.on_with;
    o.ntc = li.ntc;
    o.proximity = li.proximity;
    o.jerk = motion_log(win.pairs ? win.jerk / win.pairs : 0);
    tape_append(&ring.tape, TAPE_OPTIC, &o, sizeof o, uptime_at(t));
    win.jerk = win.pairs = 0;
    win.minute = t;
}

static void light_failed(void);

static void lamp(uint8_t led, bool on, uint32_t t)      /* the chip itself */
{
    if (li.lit && (!on || !led != !li.on_with))
    {
        if (!light_stop()) { light_failed(); return; }  /* still lit: again in a second */
        li.lit = false;
    }
    if (!on || li.lit || !ring.light_ok) { return; }
    li.on_with = led;
    li.read_at = li.clock_at = t;
    li.samples = 0;
    if (light_start(led)) { li.lit = true; return; }
    light_stop();                                       /* its last write may have come through */
    light_failed();
}

static void window(uint8_t kind, uint32_t length, uint32_t t)
{
    if (kind == CHECK) { li.checked = t; ring.want_check = false; li.low = li.high = 0; }
    uint8_t led = kind == BEATS || streaming & STREAM_LIGHT ? li.led : 0;
    lamp(led, true, t);
    if (!li.lit || !led != !li.on_with) { li.due = t; ring.want_check |= kind == CHECK; return; }      /* tried again */
    memset(&win, 0, sizeof win);
    win.kind = kind;
    win.start = win.contact = win.minute = t;
    win.length = length;
    win.base = uptime_at(t);
    li.read_at = t;
    if (kind == BEATS) { beats_start(&li.b, (uint32_t)(os_sys_time_get() - (uint64_t)win.base * 1000) * 8192 / 125, li.period); }
}

static void window_end(uint8_t why, uint32_t t)
{
    if (win.kind == BEATS)
    {
        beats_flush();
        summary(why, t);
        if (!win.any && dropped < 255) { dropped++; }
        if (ring.state != WORKOUT)
        {
            uint32_t cost = (t - win.start) / 1000 * 1440;
            li.credit = li.credit > cost ? li.credit - cost : 0;
        }
    }
    win.kind = NOTHING;
    lamp(li.led, streaming & STREAM_LIGHT, t);
}

static void light_failed(void)
{
    uint32_t t = now_ms();
    if (paused(li.errors, li.failed_at, t)) { return; }
    li.failed_at = t;
    if (++li.errors < 3) { return; }
    light_stop();                                       /* if it hears that much; again before it is looked for */
    ring.light_ok = li.lit = false;
    ring.worn = WORN_UNKNOWN;
    if (win.kind) { window_end(END_FAILED, t); }
}

static void on_proximity(uint8_t v, uint32_t t)
{
    uint8_t was = ring.worn;
    li.proximity = v;
    if (!li.on_from) { win.contact = t; return; }       /* no calibration: never known, never "off" */
    if (v < li.off_below) { li.high = 0; if (++li.low >= 3) { li.low = 3; ring.worn = NOT_WORN; } }
    else if (v >= li.on_from) { li.low = 0; if (++li.high >= 3) { li.high = 3; ring.worn = WORN; li.checks = 0; } }
    if (v >= li.on_from || (v >= li.off_below && ring.worn == WORN)) { win.contact = t; }
    if (ring.worn != was) { put_event(ring.worn == WORN ? EV_ON : EV_OFF, 0); }
}

/* shortcut: a plain window on the raw level, one step a read; stock also walks the gain.  NW4 measures the levels on a finger. */
static void adjust_led(uint32_t mean)
{
    uint8_t led = li.led;
    if (mean > 52000 && led > 8) { led = (uint8_t)(led - led / 4); }
    else if (mean < 12000 && led < 0x7F) { led = (uint8_t)(led + led / 4 > 0x7F ? 0x7F : led + led / 4); }
    if (led == li.led || !light_led(led)) { return; }
    li.led = li.on_with = led;
    if (win.kind == BEATS) { beats_skip(&li.b, 0); }
}

static void on_green(const uint16_t *green, uint32_t frames, uint32_t t)
{
    uint32_t gone = 0, passed_frames = (t - li.read_at) / 200, sum = 0;
    bool hand = ring.state != WORKOUT && stepping();    /* no pulse from these: a workout wants one all the same */
    beat_t b;

    if (passed_frames >= frames + 4) { gone = (passed_frames - frames + 4) / 8 * 8; }      /* its queue holds 8 frames: we came too late */
    if (streaming & STREAM_LIGHT)
    {
        if (gone) { stream_lost(STREAM_LIGHT, 5 * gone); }
        stream_light(t - 200 * frames, li.on_with, li.proximity, green, 5 * frames);
    }
    if (gone) { li.samples = 0; li.clock_at = 0; }
    if (!frames) { return; }
    if (!li.samples) { li.clock_at = t; li.samples = 1; }  /* counted from the end of these */
    else { li.samples += 5 * frames; }
    if (win.kind == BEATS && (gone || hand)) { beats_skip(&li.b, 5 * (gone + (hand ? frames : 0))); }
    for (uint32_t i = 0; i < 5 * frames; i++)
    {
        sum += green[i];
        if (win.kind != BEATS || hand || !beats_push(&li.b, green[i], &b)) { continue; }        /* less light comes back when blood arrives [assumed: as on the RY02] */
        win.any |= b.kind == TAPE_BEAT_OK;
        if (ring.economy && ring.state != WORKOUT) { continue; }
        if (!beats_frame_add(&li.frame, &b, li.on_with)) { beats_flush(); beats_frame_add(&li.frame, &b, li.on_with); }
        if (li.frame.n >= BEATS_LEAST && fills_page(li.frame.n, 3)) { beats_flush(); }
    }
    if (li.samples > 1250)                              /* 50 s without a hole: how long a sample is on our clock */
    {
        uint32_t is = (t - li.clock_at) * 8192 / 125 / (li.samples - 1) , was = li.period;
        if (is > 2490 && is < 2752) { li.period = (uint16_t)(was + ((int32_t)(is - was) + 2) / 4); }
        li.samples = 0;
    }
    if (win.contact == t) { adjust_led(sum / (5 * frames)); }               /* in the air it would go up to the top, and stay there on the finger */
}

static void light_read_out(uint32_t t)
{
    uint16_t green[35];
    struct light now;
    int n = light_read(li.on_with ? green : NULL, &now);

    if (n < 0) { light_failed(); return; }
    li.errors = 0;
    if (li.on_with)
    {
        uint32_t ms = t - li.read_at;
        li.led_ms += ms;
        ring.count[COUNT_LIGHT_S] += li.led_ms / 1000;
        ring.count[COUNT_LIGHT_LED] += li.led_ms / 1000 * li.on_with;
        li.led_ms %= 1000;
    }
    li.ntc = now.ntc;
    on_proximity(now.proximity, t);
    if (li.on_with) { on_green(green, (uint32_t)n, t); }
    li.read_at = t;
}

static bool pay(uint32_t seconds)
{
    if (li.credit >= seconds * 1440) { return true; }
    if (dropped < 255) { dropped++; }
    return false;
}

/* Is it time for light? */
static void light_plan(uint32_t t)
{
    uint32_t allow = ring.config[KEY_ALLOWANCE], every = ring.config[KEY_DAY_MINUTES] * MINUTE, s;
    bool workout = ring.state == WORKOUT;

    if (ring.state == CHARGER || (!allow && !workout) || ring_empty())
    {
        ring.want_check = false;
        if (!allow) { ring.worn = WORN_UNKNOWN; }       /* nothing will tell: record as if worn */
        return;
    }
    if (ring.state == OFF && !ring.accel_ok) { ring.want_check = true; }
    if (ring.want_check && (ring.state != OFF || passed(t, ring.check_due)))
    {
        if (ring.state == OFF) { if (li.checks < 10) { li.checks++; } ring.check_due = t + (li.checks < 10 ? MINUTE : 10 * MINUTE); }
        window(CHECK, 0, t);
        return;
    }
    if (ring.state == OFF) { if (t - ring.check_due < 0x80000000 && t - ring.check_due > 10 * MINUTE) { li.checks = 0; } return; }
    if (workout)
    {
        if (ring.worn != NOT_WORN) { window(BEATS, 0, t); }
        else if (t - li.checked >= MINUTE) { window(CHECK, 0, t); }
        return;
    }
    if (!passed(t, li.due)) { wake_by(li.due); return; }
    if (ring.state == DAY)
    {
        if (!every || stepping() || (!at_rest() && !passed(t, li.due + LATE_MS) && ring.accel_ok)) { return; }
        li.due = t + every;
        if (pay(DAY_S)) { window(BEATS, PERIOD_DAY, t); }
    }
    else if (ring.state == SLEEP)
    {
        s = li.credit / 1440 / NIGHT_PERIODS + 300 * allow / 1440;
        s = s > 300 ? 300 : s < NIGHT_MIN_S ? NIGHT_MIN_S : s;
        li.due = t + PERIOD_NIGHT;
        if (pay(s)) { window(BEATS, s * SECOND, t); }
    }
    else                                                /* LOW: at night only, and no clock says when that is */
    {
        if (!(mo.gate_says & GATE_REST)) { return; }
        li.due = t + PERIOD_LOW;
        if (pay(DAY_S)) { window(BEATS, DAY_S * SECOND, t); }
    }
}

static void light_run(uint32_t t)
{
    uint32_t s = (t - li.credit_at) / 1000, full = ring.config[KEY_ALLOWANCE] * 86400;
    uint32_t poll = streaming & STREAM_LIGHT || win.kind == CHECK ? 400 : 1200;

    li.credit += s * ring.config[KEY_ALLOWANCE];        /* the loop runs every 2 s: no overflow */
    li.credit_at += s * 1000;
    if (li.credit > full) { li.credit = full; }
    if (!ring.light_ok) { return; }
    if (paused(li.errors, li.failed_at, t)) { wake_by(li.failed_at + SECOND); return; }

    if (li.lit && t - li.read_at >= poll - 5) { light_read_out(t); }
    if (win.kind == CHECK && (li.low >= 3 || li.high >= 3 || t - win.start >= 2 * SECOND)) { window_end(END_DONE, t); }
    else if (win.kind == BEATS)
    {
        if (win.length && t - win.start >= win.length) { window_end(END_DONE, t); }
        else if (t - win.contact >= NO_CONTACT_MS) { li.checked = t; window_end(END_NO_CONTACT, t); }
        else if (!win.any && win.length && t - win.start >= NO_BEATS_MS) { window_end(END_NO_BEATS, t); }
        else if (!win.length && t - win.minute >= MINUTE) { beats_flush(); summary(END_GOES_ON, t); }
    }
    if (ring.light_ok && win.kind == NOTHING)
    {
        if (!li.lit != !(streaming & STREAM_LIGHT)) { lamp(li.led, streaming & STREAM_LIGHT, t); }
        light_plan(t);
    }
    if (li.lit) { wake_by(li.read_at + (streaming & STREAM_LIGHT || win.kind == CHECK ? 400 : 1200)); }
}

/* ---- states */
static struct
{
    uint32_t status_due, charger_due;
    uint32_t unplugged;                                 /* when the power went, while CHARGER lasts */
    bool no_power, low_once;
    uint8_t workout;                                    /* its type */
    uint8_t starts, tries;                              /* workouts in this minute; how often a dead sensor was looked for */
    uint32_t workout_at, starts_at;
} st;

static void enter(uint8_t to, uint8_t why, uint32_t t)
{
    bool was = recording();

    if (win.kind) { window_end(END_STATE, t); }
    if (ring.state == WORKOUT) { put_event(EV_WORKOUT_STOP, st.workout); }
    if (mo.mode == ACCEL_STREAM && was) { motion_read(t); }
    if (mo.mode == ACCEL_WATCH && was) { rest_until(t); }
    if (to == CHARGER || to == OFF) { frame_flush(); run_flush(); }
    ring.state = to;
    if (to == OFF) { ring.check_due = t + MINUTE; }
    if (!was && recording()) { motion_start(t); }
    li.due = t;                                         /* the new state starts with a window */
    put_status(why);
    st.status_due = t + 10 * MINUTE;
    wake_by(t);
}

bool ring_workout(bool on, uint8_t type)
{
    uint32_t t = now_ms();
    if (ring.state == CHARGER || ring.state == LOW) { return !on; }
    if (on && (ring.state != WORKOUT || type != st.workout))
    {
        if (t - st.starts_at >= MINUTE) { st.starts_at = t; st.starts = 0; }
        if (st.starts >= WORKOUTS) { return false; }
        st.starts++;
    }
    if (ring.state == WORKOUT && (!on || type != st.workout)) { enter(DAY, WHY_WORKOUT_STOP, t); }
    if (on && ring.state != WORKOUT)
    {
        st.workout = type;
        st.workout_at = t;
        enter(WORKOUT, WHY_WORKOUT, t);
        put_event(EV_WORKOUT, type);
    }
    return true;
}

void ring_config(void)
{
    uint32_t t = now_ms();
    if (ring.state == DAY && ring.config[KEY_DAY_MINUTES] && (int32_t)(li.due - t) > (int32_t)(ring.config[KEY_DAY_MINUTES] * MINUTE)) { li.due = t; }
    if (!ring.config[KEY_ALLOWANCE] && ring.state != WORKOUT && win.kind) { window_end(END_STATE, t); }
}

void ring_flush(void)
{
    beats_flush();
    frame_flush();
    run_flush();
    put_status(WHY_RESTART);
}

void start_ending(void) { ring_flush(); }               /* no phone for 72 h: the reset comes next */

static void charger_look(uint32_t t)
{
    uint8_t was = ring.charger;
    ring.charger = charger_bits();
    if (ring.charger & CH_SILENT) { return; }
    if (ring.charger & CH_POWER)
    {
        st.no_power = false;
        if (ring.state != CHARGER) { enter(CHARGER, WHY_POWER, t); battery_read(); }
        else if (ring.charger != was) { battery_read(); put_status(WHY_CHARGER); }
    }
    else if (ring.state == CHARGER)
    {
        if (!st.no_power) { st.no_power = true; st.unplugged = t; }
        else if (t - st.unplugged >= 5 * SECOND)
        {
            ring.worn = WORN_UNKNOWN;
            li.low = li.high = 0;
            battery_read();
            st.low_once = false;
            enter(DAY, WHY_NO_POWER, t);
            link_fast_adv();
        }
    }
}

static void state_run(uint32_t t)
{
    if (take_pin(PIN_CHARGER) || passed(t, st.charger_due))
    {
        charger_setup();                                /* its registers fall back to 128 mA when it resets itself */
        if (!ring.accel_ok) { ring.accel_ok = accel_probe(); mo.errors = 0; mo.mode = ACCEL_OFF; if (ring.accel_ok) { motion_start(t); } }
        if (!ring.light_ok) { light_stop(); ring.light_ok = light_probe(); li.errors = 0; }
        charger_look(t);
        st.tries = ring.accel_ok && ring.light_ok ? 0 : st.tries + 1;
        st.charger_due = t + 60 * MINUTE;
    }
    else if (ring.state == CHARGER) { charger_look(t); }
    /* trouble: again in a minute, for a dead sensor twice, for a charger that is silent or does not charge until it does */
    if (((!ring.accel_ok || !ring.light_ok) && st.tries < 2) || ring.charger & CH_SILENT
        || (ring.charger & CH_POWER && !(ring.charger & (CH_CHARGING | CH_FULL))))
    {
        if (st.charger_due - t > MINUTE) { st.charger_due = t + MINUTE; }
    }

    if (passed(t, st.status_due) && (!li.lit || passed(t, st.status_due + MINUTE)))
    {
        battery_read();
        if (++looks >= 3) { put_status(WHY_TIMER); }    /* the battery is looked at every 10 minutes, written every 30 */
        st.status_due = t + 10 * MINUTE;
        if (ring.mv && ring.mv < LOW_MV && ring.state != CHARGER && ring.state != LOW)
        {
            if (st.low_once) { enter(LOW, WHY_BATTERY, t); }
            else { st.low_once = true; st.status_due = t + MINUTE; }            /* once may be the radio's dip */
        }
        else { st.low_once = false; }
    }

    if (ring.state == DAY || ring.state == SLEEP)
    {
        if (ring.worn == NOT_WORN) { enter(OFF, WHY_TAKEN_OFF, t); }
        else if (ring.state == DAY && mo.gate_says & GATE_REST) { enter(SLEEP, WHY_REST, t); }
        else if (ring.state == SLEEP && !(mo.gate_says & GATE_REST)) { enter(DAY, WHY_UP, t); }
    }
    else if (ring.state == OFF) { if (ring.worn != NOT_WORN) { enter(DAY, WHY_PUT_ON, t); } }
    else if (ring.state == WORKOUT)
    {
        if (t - st.workout_at >= WORKOUT_MS) { enter(DAY, WHY_WORKOUT_LIMIT, t); }
        else if (mo.m.still_run >= WORKOUT_STILL_S) { enter(DAY, WHY_WORKOUT_STILL, t); }
    }

    if (ring.economy ? unsent() < ECONOMY_OFF : unsent() > ECONOMY_ON)
    {
        ring.economy = !ring.economy;
        put_status(ring.economy ? WHY_ECONOMY : WHY_FULL_DETAIL);
    }
    if (!ring.tape.ready && !li.lit && !link_up()) { tape_erase_ahead(&ring.tape); }        /* 45 ms with everything stopped */
}

/* ---- start */
/* Why did the chip start?  The watchdog leaves where the CPU was in always-on registers that only a power loss clears. */
static uint8_t cause(void)
{
    uint32_t lr = btaon_fast_read_safe(0x1C4) | (uint32_t)btaon_fast_read_safe(0x1C6) << 16;
    uint32_t pc = ((uint32_t)btaon_fast_read_safe(0x1C0) | (uint32_t)btaon_fast_read_safe(0x1C2) << 16) << 1;
    if (!lr && !pc) { return CAUSE_POWER; }
    if (pc >= 0x12A00 && pc < 0x12B20) { return CAUSE_ASKED; }                      /* the ROM's WDG_SystemReset */
    if ((pc & ~0xFFu) == 0x4700 || (pc & ~0xFFu) == 0x8D00) { return CAUSE_FAULT; } /* its HardFault handler, its assert */
    return CAUSE_WATCHDOG;
}

static void app(void *arg)
{
    uint8_t event;
    uint32_t t;

    os_msg_queue_create(&io_queue, 32, sizeof(T_IO_MSG));
    os_msg_queue_create(&event_queue, 64, sizeof(uint8_t));
    link_start(event_queue, io_queue);                  /* before the sensors: whatever they do, a phone gets in */

    ring.accel_ok = accel_probe();
    ring.light_ok = light_probe();
    if (!wear_limits(&li.off_below, &li.on_from)) { li.off_below = li.on_from = 0; }
    pins_setup();
    battery_read();
    tape_mount(&ring.tape, &tape_flash);
    ring.acked = ring.tape.pos;                         /* not known: `unsent` counts from here until the phone says */
    ring.acked_guess = true;
    tape_boot_t boot = {ring.cause = cause(), BUILD, ring.mv, 0, 0, (uint16_t)(ring.tape.boot + 1)};
    t = now_ms();
    tape_append(&ring.tape, TAPE_BOOT, &boot, sizeof boot, uptime_at(t));
    ring.state = DAY;
    ring.worn = WORN_UNKNOWN;
    li.led = 0x40;
    li.period = 2621;
    li.credit = ring.config[KEY_ALLOWANCE] * 86400 / 4;
    li.credit_at = li.due = t;
    beats_init(&li.b);
    motion_start(t);
    st.charger_due = t;
    put_status(WHY_BOOT);
    st.status_due = t + 10 * MINUTE;
    sleep_setup();
    for (;;)
    {
        start_feed();                                   /* the only one, at least every 2 s */
        t = now_ms();
        next_run = t + 2000;
        link_run(t);
        motion_run(t);
        light_run(t);
        state_run(t);
        t = next_run - now_ms();
        if (os_msg_recv(event_queue, &event, (int32_t)t > 0 ? t : 0)) { link_event(event, io_queue); }
    }
}

int main(void)
{
    charger_setup();                                    /* first: whatever goes wrong below, the cell charges */
    link_setup();
    os_task_create(&app_task, "app", app, NULL, 3072, 1);
    return 0;
}
