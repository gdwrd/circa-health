#include "startlog.h"
#include <flash_device.h>
#include <os_sched.h>
#include <rtl876x_wdg.h>

#define MINUTES 60000u
static uint64_t answered;
static uint8_t confirmed;                               /* 0 not looked yet, 1 no, 2 yes */

static void mark(int byte, uint8_t value)
{
    int n = log_used();
    if (n) { flash_auto_write_locked(LOG_BASE + 4 * (n - 1), ~((uint32_t)(uint8_t)~value << 8 * byte)); }
}

void start_healthy(void)
{
    mark(MARK_HEALTHY, 0);
    confirmed = 2;
}

void start_go_to_rescue(void)
{
    mark(MARK_RESCUE, 0);
    WDG_SystemReset(RESET_ALL, SW_RESET_APP_START);
}

void start_phone_answered(void) { answered = os_sys_time_get(); }

__attribute__((weak)) void start_ending(void) {}

void start_feed(void)
{
    if (!confirmed) { confirmed = 1 + log_confirmed(); }
    if (os_sys_time_get() < answered + (confirmed == 2 ? 72 * 60 : 15) * MINUTES) { WDG_Restart(); return; }      /* no difference: `answered` may be the later one */
    mark(MARK_END, 0x0F);
    start_ending();
    WDG_SystemReset(RESET_ALL, SW_RESET_APP_START);
}
