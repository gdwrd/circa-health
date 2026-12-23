/* Charger chip (MP2662, I2C0) and the battery ADC, as Colmi's 3.10.22 drives them: the register values and their order are
   what it writes in the emulator (docs/newfw/RESCUE.md).  The SDK's library has no driver for either.
   Every wait is bounded: a dead or stuck bus must not keep the rescue from advertising.
   Main includes this file too (sensors.c) and calls charger_setup() first thing: RESCUE.md section 4. */
#include <stdbool.h>
#include <platform_utils.h>
#include <rtl876x.h>
#include "rescue.h"

#define REG(a) (*(volatile uint32_t *)(a))
#define PINMUX_P2 REG(0x40000294)                       /* functions of P2_4..P2_7, a byte each */
#define I2C 0x40015000
#define ADC_REG 0x40010000
#define TRIES 5000                                      /* a few ms */

static void i2c_init(void)
{
    PINMUX_P2 = (PINMUX_P2 & ~0xFFFFu) | 0x0605;        /* P2_4 SCL, P2_5 SDA */
    btaon_fast_write_safe(0xC8, 0x315);                 /* both pads: pulled up strongly, to the pin function */
    btaon_fast_write_safe(0xCA, 0x315);
    REG(0x40000238) &= ~1u;                             /* clock */
    REG(0x4000035C) &= ~(3u << 15);
    REG(0x40000238) |= 1;
    REG(0x40000218) |= 0x10000;
    REG(0x40000238) |= 2;
    static const uint8_t setup[][2] = {{0x6C, 0}, {0x00, 0x61}, {0x04, 0x07}, {0x7C, 8}, {0x3C, 0}, {0x38, 0}, {0x00, 0x65},
        {0x1C, 0x34}, {0x20, 0x45}, {0x88, 0}, {0x90, 1}, {0x8C, 0x0F}, {0x30, 0}, {0x6C, 1}};      /* 300 kHz, chip 0x07 */
    for (unsigned i = 0; i < sizeof setup / sizeof *setup; i++) { REG(I2C + setup[i][0]) = setup[i][1]; }
}

static bool wait(uint32_t reg, uint32_t bit)
{
    for (int i = TRIES; i--;) { if (REG(reg) & bit) { return true; } }
    return false;
}

/* The queue is empty before the last byte is on the wire: a transfer is over when the bus is idle too. */
static void bus_idle(void) { for (int i = TRIES; i-- && (REG(I2C + 0x70) & 5) != 4;) {} }

/* After a transfer that failed.  The controller goes off for it: a start that still waits for the bus would come when it gets free, and be cut
   off by the next setup or by deep sleep.  A chip that a reset caught in a 0 bit or an acknowledge holds SDA: clocks by hand let it go, for some reads at the second call. */
static void bus_free(void)
{
    bus_idle();                                         /* after a refusal: the stop */
    REG(I2C + 0x6C) = 0;
    for (int i = 0; i < 7; i++)                         /* never a whole byte: an eighth would shift FF into a cut-off write, a ninth acknowledge it */
    {
        btaon_fast_write_safe(0xC8, 0x116);             /* P2_4 by hand, low */
        ((void (*)(uint32_t))platform_delay_us)(5);
        btaon_fast_write_safe(0xC8, 0x114);             /* the pull-up's again */
        ((void (*)(uint32_t))platform_delay_us)(5);
    }
    btaon_fast_write_safe(0xC8, 0x315);
    REG(I2C + 0x6C) = 1;                                /* empty: ready for the next transfer */
}

static int charger_read(uint8_t reg)
{
    int v;
    (void)REG(I2C + 0x54);                              /* clear the last transfer's error */
    for (int i = 32; REG(I2C + 0x78) & 0x1F; (void)REG(I2C + 0x10)) { if (!i--) { bus_free(); return -1; } }        /* a stuck controller */
    REG(I2C + 0x10) = reg;
    REG(I2C + 0x10) = 0x300;                            /* read one byte, stop */
    if (!wait(I2C + 0x70, 8)) { bus_free(); return -1; }
    v = (int)(REG(I2C + 0x10) & 0xFF);
    bus_idle();
    return v;
}

static void charger_write(uint8_t reg, uint8_t value)
{
    (void)REG(I2C + 0x54);
    REG(I2C + 0x10) = reg;
    REG(I2C + 0x10) = value | 0x200;
    bus_idle();                                         /* else the next user of the bus could cut the byte off */
}

void charger_setup(void)
{
    static const uint8_t want[][2] = {{2, 0x01}, {5, 0x1A}, {0, 0x9F}, {3, 0x90}, {4, 0xAE}, {6, 0x40}, {7, 0xB6}, {1, 0xA4}};
    i2c_init();
    for (unsigned i = 0; i < sizeof want / sizeof *want; i++)
    {
        int v = charger_read(want[i][0]);
        if (v < 0) { return; }                          /* the caller tries again */
        if (v == want[i][1]) { continue; }
        if (want[i][0] == 1 && (charger_read(2) & 0x3F) != 0x01) { return; }   /* 01 enables charging: not before 02 says 16 mA (reset default: 128) */
        charger_write(want[i][0], want[i][1]);
    }
}

int charger_charging(void)
{
    int v = charger_read(8);
    return v >= 0 && (v & 2) && (v & 0x18);             /* power good, and charging or done */
}

static void adc_init(void)
{
    btaon_fast_write_safe(0xCE, 0x300);                 /* P2_7, channel 3: analogue */
    PINMUX_P2 &= 0x00FFFFFF;
    REG(0x4000020C) |= 0x14400000;                      /* clocks */
    REG(0x4000021C) |= 1;
    REG(0x40000238) |= 0x3000000;
    btaon_fast_write_safe(0x116, btaon_fast_read_safe(0x116) | 0x400);
    btaon_fast_write_safe(0x116, btaon_fast_read_safe(0x116) | 0x30);
    REG(ADC_REG + 0x0C) = 0x1F0000;
    REG(ADC_REG + 0x50) = 0x40;
    REG(ADC_REG + 0x08) = 0;
    for (int r = 0x10; r <= 0x2C; r += 4) { REG(ADC_REG + r) = 0x30003; }
    REG(ADC_REG + 0x08) = 0xFFFF;
    REG(ADC_REG + 0x04) = 0xA06000;
    REG(ADC_REG + 0x54) = 0;
    REG(ADC_REG + 0x58) = 0xC00;
    REG(ADC_REG + 0x5C) = 0x13;
    REG(ADC_REG + 0x04) = 0x4A06000;
    REG(ADC_REG + 0x0C) = 0x1F1F00;
    REG(ADC_REG + 0x0C) = 0x1F1F10;
    btaon_fast_write_safe(0x118, btaon_fast_read_safe(0x118) | 8);      /* channel 3 past the divider */
    ((void (*)(uint32_t))platform_delay_us)(1000);
}

/* Ten readings without the highest and the lowest, as stock; 0 when the converter does not answer. */
int battery_percent(void)
{
    static const uint16_t full[] = {4080, 3986, 3877, 3858, 3823, 3798, 3765, 3731, 3701, 3581, 3150};   /* mV at 100 %, 90 % ... 0 % */
    uint32_t sum = 0, low = 0xFFFF, high = 0;
    int mv, i;

    adc_init();
    for (i = 0; i < 10; i++)
    {
        btaon_fast_write_safe(0x113, (btaon_fast_read_safe(0x113) & 0xFF) & ~4u);
        REG(ADC_REG + 0x04) = (REG(ADC_REG + 0x04) & ~3u) | 2;          /* one conversion */
        if (!wait(ADC_REG + 0x0C, 16u << 16)) { return 0; }
        uint32_t raw = REG(ADC_REG + 0x30) & 0xFFFF;
        REG(ADC_REG + 0x04) &= ~3u;
        btaon_fast_write_safe(0x113, (btaon_fast_read_safe(0x113) & 0xFF) | 4);
        REG(ADC_REG + 0x0C) |= 16u << 8;
        sum += raw;
        if (raw < low) { low = raw; }
        if (raw > high) { high = raw; }
    }
    mv = (int)((sum - low - high) / 8 * 12166 / 10000) - 159;           /* (raw x 0.2511 - 32.7247) x 4.845161 */
#ifdef MAIN
    battery_mv = (uint16_t)mv;                          /* sensors.c includes this file */
#endif
    if (mv >= full[0]) { return 100; }
    for (i = 1; i <= 10; i++)
    {
        if (mv >= full[i]) { return 100 - 10 * i + 10 * (mv - full[i]) / (full[i - 1] - full[i]); }
    }
    return 0;
}
