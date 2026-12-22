/* Main: what its files share.  As built: docs/newfw/MAIN.md; the contracts: PROTOCOL.md, TAPE.md. */
#pragma once
#include <stdbool.h>
#include <stdint.h>
#include <os_sched.h>
#include "tape.h"

#define BUILD 0x0100                                    /* HELLO's and the BOOT frame's firmware build */
#define REG(a) (*(volatile uint32_t *)(a))

/* Codes of TAPE.md. */
enum { CHARGER, OFF, DAY, SLEEP, WORKOUT, LOW };
enum { CAUSE_UNKNOWN, CAUSE_POWER, CAUSE_WATCHDOG, CAUSE_ASKED, CAUSE_FAULT };
enum { WHY_TIMER, WHY_BOOT, WHY_POWER, WHY_NO_POWER, WHY_TAKEN_OFF, WHY_PUT_ON, WHY_REST, WHY_UP, WHY_WORKOUT, WHY_WORKOUT_STOP,
       WHY_WORKOUT_LIMIT, WHY_WORKOUT_STILL, WHY_BATTERY, WHY_ECONOMY, WHY_FULL_DETAIL, WHY_CHARGER, WHY_RESTART };
enum { END_DONE = 1, END_NO_CONTACT, END_NO_BEATS, END_STATE, END_FAILED, END_GOES_ON };
enum { EV_WORKOUT = 2, EV_WORKOUT_STOP, EV_OFF, EV_ON };
enum { CH_POWER = 1, CH_CHARGING = 2, CH_FULL = 4, CH_SILENT = 8 };
enum { NOT_WORN, WORN, WORN_UNKNOWN };
enum { COUNT_WAKES, COUNT_AWAKE_MS, COUNT_LIGHT_S, COUNT_LIGHT_LED, COUNT_ACCEL, COUNT_LIGHT, COUNT_ADV, COUNT_CONN, COUNT_CONN_S, COUNT_LINKS, COUNTS };
enum { KEY_ALLOWANCE, KEY_DAY_MINUTES, KEY_ADV_MS, KEYS };

struct ring
{
    uint8_t state, worn, cause, charger, percent, economy;
    uint16_t mv;
    bool light_ok, accel_ok;
    tape_t tape;
    uint32_t acked;                                     /* the phone has everything below */
    bool acked_guess;                                   /* no LOG_ACK in this boot yet: acked is where the boot began */
    uint32_t config[KEYS];
    uint32_t count[COUNTS];
    bool want_check;                                    /* is it still worn?  In OFF not before check_due */
    uint32_t check_due;
};
extern struct ring ring;

/* Time: ms since the start, 32 bits, compared by difference; seconds for the tape. */
static inline uint32_t now_ms(void) { return (uint32_t)os_sys_time_get(); }
static inline bool passed(uint32_t now, uint32_t t) { return (int32_t)(now - t) >= 0; }
static inline uint32_t uptime_at(uint32_t t) { uint64_t now = os_sys_time_get(); return (uint32_t)((now - ((uint32_t)now - t)) / 1000); }
void wake_by(uint32_t t);                               /* the app task runs again at t at the latest */
void wake_app(void);                                    /* from an interrupt or a stack callback: run now */

/* ring.c */
void ring_flush(void);                                  /* everything unwritten goes to the tape */
bool ring_workout(bool on, uint8_t type);               /* false: not now */
void ring_config(void);                                 /* a setting has changed */
static inline uint32_t unsent(void) { return ring.tape.pos - (ring.acked > ring.tape.oldest ? ring.acked : ring.tape.oldest); }

/* Nearly flat: no light, advertising every 5 s.  The charger chip cuts the cell off at 2.76 V. */
static inline bool ring_empty(void) { return ring.state == LOW && ring.mv < 3300; }

/* link.c */
enum { STREAM_LIGHT = 1, STREAM_MOTION = 2 };
extern uint8_t streaming;                               /* STREAM's mask */
void link_setup(void);
void link_start(void *event_queue, void *io_queue);
void link_event(uint8_t event, void *io_queue);
void link_run(uint32_t now);
void link_fast_adv(void);                               /* a minute at 1 s */
bool link_up(void);
void stream_light(uint32_t t, uint8_t led, uint8_t proximity, const uint16_t *green, uint32_t n);   /* t: of the first sample */
void stream_motion(uint32_t t, int16_t (*xyz)[3], uint32_t n);
void stream_lost(uint8_t kind, uint32_t n);

/* sensors.c.  Reads return a negative count, writes and starts false, when the chip does not answer. */
void pins_setup(void);
void bus_lost(void);                                    /* deep sleep took the controller's registers */
bool accel_probe(void);
bool accel_stream(uint8_t batch);                       /* 25 Hz, +-4 g, an interrupt every `batch` samples */
bool accel_watch(void);                                 /* 12.5 Hz, an interrupt on movement */
bool accel_off(void);
int accel_read(int16_t (*xyz)[3], bool *lost);          /* up to 32 samples */
bool accel_posture(int16_t xyz[3]);                     /* one sample while watching, scaled as the stream's; false too when the chip has lost its setup */
bool accel_ack(void);
bool light_probe(void);
bool light_start(uint8_t led);                          /* led 0: proximity and temperature only */
bool light_led(uint8_t led);
bool light_stop(void);
struct light { uint8_t proximity; uint16_t ntc; };
int light_read(uint16_t *green, struct light *out);     /* frames of 5 samples, up to 7 */
bool wear_limits(uint8_t *off, uint8_t *on);            /* the ring's own calibration */
uint8_t charger_bits(void);
void battery_read(void);                                /* into ring.mv, ring.percent */
extern volatile uint8_t pins;                           /* interrupts not yet looked at */
enum { PIN_ACCEL = 1, PIN_CHARGER = 2 };
extern uint8_t pins_wake;                               /* those that may end a deep sleep */
void pins_before_sleep(void);
void pins_after_sleep(void);

/* sleep.c */
void sleep_setup(void);
