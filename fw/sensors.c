/* The ring's chips, by register: accelerometer (LIS2DW12, 0x19), optical chip (VC30F, 0x33), charger and battery ADC
   (charger.c, shared with the rescue), and the two interrupt pins.  Sequences and their sources: docs/newfw/MAIN.md section 5.
   Everything runs in the app task and waits, bounded, for the bus: nothing is in flight when the chip goes to sleep. */
#include <string.h>
static unsigned short battery_mv;
#include "charger.c"
#include <ftl.h>
#include <os_msg.h>
#include "ring.h"

enum { ACCEL = 0x19, OPTIC = 0x33, MP2662 = 0x07 };
#define PAD_ACCEL 0xCC                                  /* always-on pad words: P2_6 */
#define PAD_CHARGER 0xA6                                /* P4_0 */
#define PAD_INPUT 0x304                                 /* powered, to the pin function, pull enabled: up */
#define PULL_DOWN 8
#define GPIO_ACCEL (1u << 22)
#define GPIO_CHARGER (1u << 13)
#define GPIO_REG 0x40001000

/* ---- the bus */
static bool bus_ready;

void bus_lost(void) { bus_ready = false; }

/* A reset in the middle of a read leaves a chip holding SDA: nine clocks by hand let it go. */
static void bus_free(void)
{
    for (int i = 0; i < 9; i++)
    {
        btaon_fast_write_safe(0xC8, 0x116);             /* P2_4 by hand, low */
        ((void (*)(uint32_t))platform_delay_us)(5);
        btaon_fast_write_safe(0xC8, 0x114);             /* the pull-up's again */
        ((void (*)(uint32_t))platform_delay_us)(5);
    }
}

static bool bus_failed(void)
{
    bus_free();
    bus_ready = false;
    return false;
}

static bool bus_begin(uint8_t chip, uint8_t reg)
{
    if (!bus_ready) { i2c_init(); bus_ready = true; }
    REG(I2C + 0x6C) = 0;                                /* the address changes only while it is off; that empties the queues too */
    REG(I2C + 0x04) = chip;
    REG(I2C + 0x6C) = 1;
    (void)REG(I2C + 0x54);
    REG(I2C + 0x10) = reg;
    return true;
}

static bool bus_write(uint8_t chip, uint8_t reg, const uint8_t *data, uint32_t n)      /* n up to 15 */
{
    bus_begin(chip, reg);
    while (n--) { REG(I2C + 0x10) = *data++ | (n ? 0 : 0x200); }
    for (int i = TRIES; i--;) { if ((REG(I2C + 0x70) & 5) == 4) { return !REG(I2C + 0x80) || bus_failed(); } }   /* queue empty, bus idle */
    return bus_failed();
}

static bool bus_set(uint8_t chip, uint8_t reg, uint8_t value) { return bus_write(chip, reg, &value, 1); }

static bool bus_sets(uint8_t chip, const uint8_t (*rv)[2], uint32_t n)
{
    for (; n--; rv++) { if (!bus_set(chip, (*rv)[0], (*rv)[1])) { return false; } }
    return true;
}
#define SETS(chip, table) bus_sets(chip, table, sizeof table / sizeof *table)

static bool bus_read(uint8_t chip, uint8_t reg, void *to, uint32_t n)
{
    uint8_t *p = to;
    uint32_t asked = 0, got = 0;
    int idle = TRIES;

    bus_begin(chip, reg);
    while (got < n)
    {
        for (; asked < n && asked - got < 12; asked++) { REG(I2C + 0x10) = 0x100 | (asked + 1 == n ? 0x200 : 0); }     /* the queues are 16 deep at least */
        uint32_t have = REG(I2C + 0x78) & 0x3F;
        if (!have && (!idle-- || REG(I2C + 0x80))) { return bus_failed(); }
        if (have) { idle = TRIES; }
        while (have-- && got < n) { p[got++] = (uint8_t)REG(I2C + 0x10); }
    }
    bus_idle();                                         /* the stop condition comes after the last byte */
    return true;
}

/* ---- interrupt pins */
volatile uint8_t pins;

static void on_pin(uint32_t bit, uint8_t pin)
{
    REG(GPIO_REG + 0x4C) = bit;
    pins |= pin;
    wake_app();
}
void GPIO22_Handler(void) { on_pin(GPIO_ACCEL, PIN_ACCEL); }           /* called by the SDK's group handlers */
void GPIO13_Handler(void) { on_pin(GPIO_CHARGER, PIN_CHARGER); }
void Timer2_Handler(void) { wake_app(); }                               /* the timer is not used: raised by hand below */

void pins_setup(void)
{
    const uint32_t both = GPIO_ACCEL | GPIO_CHARGER;

    REG(0x40000294) = (REG(0x40000294) & ~0xFF0000u) | 0x5A0000;       /* P2_6 and P4_0 are GPIOs */
    REG(0x400002A0) = (REG(0x400002A0) & ~0xFFu) | 0x5A;
    btaon_fast_write_safe(PAD_ACCEL, PAD_INPUT | PULL_DOWN);
    btaon_fast_write_safe(PAD_CHARGER, PAD_INPUT);      /* never an output: 16 s low cuts the battery off */
    REG(0x4000021C) |= 0x100;                           /* the block and its clock */
    REG(0x40000230) |= 0x3000000;
    REG(GPIO_REG + 0x04) &= ~both;
    REG(GPIO_REG + 0x38) |= both;                       /* edges: accelerometer up, charger down */
    REG(GPIO_REG + 0x3C) = (REG(GPIO_REG + 0x3C) & ~both) | GPIO_ACCEL;
    REG(GPIO_REG + 0x4C) = both;
    REG(GPIO_REG + 0x34) &= ~both;
    REG(GPIO_REG + 0x30) |= both;
    NVIC_SetPriority(GPIO22_IRQn, 3);
    NVIC_SetPriority(GPIO13_IRQn, 3);
    NVIC_EnableIRQ(GPIO22_IRQn);
    NVIC_EnableIRQ(GPIO13_IRQn);
}

/* A line that is stuck must not keep the chip awake: a dead accelerometer's, or a charger's that is low already. */
uint8_t pins_wake;
void pins_before_sleep(void) { pins_wake = (ring.accel_ok ? PIN_ACCEL : 0) | (REG(GPIO_REG + 0x50) & GPIO_CHARGER ? PIN_CHARGER : 0); }

/* The edge that woke the chip came before the block had its registers back.  The accelerometer's level is still there; the
   charger's may have been a pulse, but its pad noted it (always-on register AE, bit 3; the accelerometer's D2, bit 6; a 1 clears). */
void pins_after_sleep(void)
{
    uint32_t level = REG(GPIO_REG + 0x50), woke = btaon_fast_read_safe(0xAE);
    if (level & GPIO_ACCEL) { pins |= PIN_ACCEL & pins_wake; }
    if (woke & 8 || !(level & GPIO_CHARGER)) { pins |= PIN_CHARGER & pins_wake; }
    btaon_fast_write_safe(0xAE, (uint16_t)((woke & ~0x7Fu) | 8));
    btaon_fast_write_safe(0xD2, (uint16_t)((btaon_fast_read_safe(0xD2) & ~0x1FFu) | 0x40));
    if (!pins) { return; }
    NVIC_EnableIRQ(Timer2_IRQn);
    NVIC_SetPendingIRQ(Timer2_IRQn);
}

/* ---- accelerometer */
static uint8_t range;                                   /* 1: +-2 g, samples twice as large */

bool accel_probe(void)
{
    uint8_t id = 0;
    if (!bus_set(ACCEL, 0x21, 0x44)) { return false; }  /* reset, addresses count up */
    os_delay(50);
    return bus_read(ACCEL, 0x0F, &id, 1) && id == 0x44;
}

bool accel_off(void) { return bus_set(ACCEL, 0x20, 0x00) && bus_set(ACCEL, 0x23, 0x00) && accel_ack(); }      /* a line left high would wake the chip for ever */

bool accel_stream(uint8_t batch)
{
    const uint8_t want[][2] = {{0x20, 0x00}, {0x2E, 0x00}, {0x22, 0x00}, {0x34, 0x00}, {0x35, 0x00}, {0x25, 0x50}, {0x2E, 0xC0 | batch},
        {0x23, 0x02}, {0x3F, 0x20}, {0x20, 0x30}};
    range = 0;
    return SETS(ACCEL, want);
}

bool accel_watch(void)
{
    static const uint8_t want[][2] = {{0x20, 0x00}, {0x2E, 0x00}, {0x25, 0x00}, {0x34, 0x01}, {0x35, 0x40}, {0x23, 0x20}, {0x3F, 0x20},
        {0x22, 0x10}, {0x20, 0x20}};
    range = 1;
    return SETS(ACCEL, want) && accel_ack();
}

bool accel_ack(void)
{
    uint8_t sources[5];
    return bus_read(ACCEL, 0x37, sources, sizeof sources);
}

int accel_read(int16_t (*xyz)[3], bool *lost)
{
    uint8_t n;
    if (!bus_read(ACCEL, 0x2F, &n, 1)) { return -1; }
    *lost = n & 0x40;
    n &= 0x3F;
    if (n > 32) { n = 32; }
    if (n && !bus_read(ACCEL, 0x28, xyz, 6u * n)) { return -1; }
    ring.count[COUNT_ACCEL]++;
    return n;
}

bool accel_posture(int16_t xyz[3])
{
    uint8_t mode;
    int16_t v[3];
    if (!bus_read(ACCEL, 0x20, &mode, 1) || mode != 0x20 || !bus_read(ACCEL, 0x28, v, 6)) { return false; }
    for (int i = 0; i < 3; i++) { xyz[i] = (int16_t)(v[i] >> range); }
    return true;
}

/* ---- optical chip */
static uint8_t queue_at;                                /* our place in its 128-byte queue */

bool light_probe(void)
{
    uint8_t id[2];
    return bus_read(OPTIC, 0x00, id, 2) && id[0] == 0x25 && id[1] == 0x10;
}

bool light_start(uint8_t led)
{
    static const uint8_t timing[] = {0x03, 0x1F, 0x04, 0x05};           /* 25 Hz, 5 samples a frame, its interrupt (not used) every 6 */
    uint8_t slots[12] = {led ? 0x90 : 0x10, 0x15, led ? led : 0x40, 0x95, 0, 0, 0, 0, led ? 0x93 : 0x90, 0x95, 0x0B, 0xB5};
    static const uint8_t rest[][2] = {{0x53, 0xF2}, {0x54, 0x04}, {0x56, 0x3F}, {0x51, 0xA6}, {0x7B, 0x5A}};

    queue_at = 0;
    return bus_set(OPTIC, 0x7B, 0xA5) && bus_set(OPTIC, 0x4C, 0xC8) && bus_write(OPTIC, 0x4D, timing, sizeof timing)
        && bus_set(OPTIC, 0x52, 0x27) && bus_set(OPTIC, 0x55, 0xBE) && bus_write(OPTIC, 0x40, slots, sizeof slots) && SETS(OPTIC, rest);
}

bool light_led(uint8_t led) { return bus_set(OPTIC, 0x42, led); }

bool light_stop(void) { return bus_set(OPTIC, 0x7B, 0xA5) && bus_set(OPTIC, 0x7B, 0x00); }

int light_read(uint16_t *green, struct light *out)
{
    uint8_t status[3], r[17], f[112];
    uint32_t n, num, den, ntc;

    if (!bus_read(OPTIC, 0x02, status, sizeof status) || !bus_read(OPTIC, 0x09, r, sizeof r)) { return -1; }
    ring.count[COUNT_LIGHT]++;
    out->proximity = r[6];
    num = (uint32_t)r[13] << 8 | r[14];
    den = (uint32_t)r[15] << 8 | r[16];
    ntc = den ? num * 16384 / den : 0;
    out->ntc = (uint16_t)(ntc > 65535 ? 65535 : ntc);
    if (!green) { return 0; }
    n = ((status[2] - queue_at) & 0x7F) / 16;
    if (!n) { return 0; }
    if (!bus_set(OPTIC, 0xFE, queue_at) || !bus_read(OPTIC, 0xFF, f, 16 * n)) { return -1; }
    queue_at = (queue_at + 16 * n) & 0x7F;
    for (uint32_t i = 0; i < n; i++)
    {
        for (int k = 0; k < 5; k++) { *green++ = (uint16_t)(f[16 * i + 2 * k] << 8 | f[16 * i + 2 * k + 1]); }
    }
    return (int)n;
}

/* The factory's record, logical 0 of the settings storage: byte 0 = 4 when it is there, readings off and on a finger. */
bool wear_limits(uint8_t *off, uint8_t *on)
{
    uint32_t kind, span[2];
    if (ftl_load(&kind, 0, 4) || (kind & 0xFF) != 4 || ftl_load(span, 0x48, 8) || span[1] <= span[0] || span[1] > 255) { return false; }
    *off = (uint8_t)(span[0] + (span[1] - span[0]) * 3 / 10);
    *on = (uint8_t)(span[0] + (span[1] - span[0]) * 4 / 10);
    return true;
}

/* ---- charger and battery */
uint8_t charger_bits(void)
{
    uint8_t s;
    if (!bus_read(MP2662, 0x08, &s, 1)) { return CH_SILENT; }
    if (!(s & 2)) { return 0; }
    s = s >> 3 & 3;
    return CH_POWER | (s == 3 ? CH_FULL : s ? CH_CHARGING : 0);
}

void battery_read(void)
{
    battery_mv = 0;
    int percent = battery_percent();
    if (battery_mv) { ring.mv = battery_mv; ring.percent = (uint8_t)percent; }
}
