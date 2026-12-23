/* Deep sleep (DLPS).  The ROM's idle task enters it by itself when the kernel, the radio and the callbacks agree; memory stays,
   the peripherals lose their registers.  Everything about it is in this file.  No check callback: our task finishes every
   transfer before it waits, and one that failed is thrown out of the controller (bus_free), so an idle CPU means nothing is in flight.
   A callback that refused while the bus is busy would keep the chip awake for as long as a chip holds SDA.
   It has run in the emulator's model of deep sleep, not on a ring (MAIN.md section 6). */
#include <dlps.h>
#include <platform_utils.h>
#include <rtl876x.h>
#include "ring.h"

#define VTOR (*(volatile uint32_t *)0xE000ED08)
static uint32_t enabled, priority[8], vectors, functions[10], woke_at, awake;

/* The order of stock's own callbacks, from its disassembly. */
static void before(void)
{
    enabled = NVIC->ISER[0];
    for (int i = 0; i < 8; i++) { priority[i] = NVIC->IP[i]; }
    vectors = VTOR;
    for (int i = 0; i < 10; i++) { functions[i] = REG(0x40000280 + 4 * i); }
    btaon_fast_write_safe(0xC8, 0x114);                 /* I2C: held up by their pulls, no function */
    btaon_fast_write_safe(0xCA, 0x114);
    pins_before_sleep();
    btaon_fast_write_safe(0xCC, pins_wake & PIN_ACCEL ? 0x12C : 0x10C);     /* accelerometer: pulled down, wakes when high */
    btaon_fast_write_safe(0xA6, pins_wake & PIN_CHARGER ? 0x164 : 0x144);   /* charger: pulled up, wakes when low */
}

static void after(void)
{
    uint32_t wakes, wake_clock, sleep_clock;

    for (int i = 0; i < 10; i++) { REG(0x40000280 + 4 * i) = functions[i]; }
    for (int i = 0; i < 8; i++) { NVIC->IP[i] = priority[i]; }
    VTOR = vectors;
    bus_lost();
    pins_setup();
    NVIC->ISER[0] = enabled;
    pins_after_sleep();
    platform_pm_get_statistics(&wakes, &wake_clock, &sleep_clock);
    ring.count[COUNT_WAKES]++;
    awake += sleep_clock - woke_at;                     /* 32 kHz counts between the last wake-up and this sleep */
    ring.count[COUNT_AWAKE_MS] = awake / 32;
    woke_at = wake_clock;
}

void sleep_setup(void)
{
    dlps_hw_control_cb_reg(before, PLATFORM_PM_STORE);
    dlps_hw_control_cb_reg(after, PLATFORM_PM_PEND);
    lps_mode_set(PLATFORM_DLPS_PFM);
}
