/* The first code after the ROM on every reset, at SLOT_BASE + 0x400 (the header's exe_base): starts main or the rescue.
   Runs on the ROM's stack before the OS, before any .data or .bss: constants and locals only.
   Whatever it calls ends by returning to the ROM, which goes on with the hooks that image's SystemInit has set. */
#include <rtl876x.h>
#include "image.h"
#include "rescue.h"

void SystemInit(void);
int flash_auto_write(uint32_t addr, uint32_t data);     /* ROM: one bare store, works before the OS; the ROM's own image copy uses it */

/* Power was gone: the watchdog's latched lr (AON 0x1C4, 0x1C6) is 0 then only, and every image sets it at once (the SDK's
   print_reset_reason, same rule).  reset_reason_get() cannot tell: the ROM patch makes it 0 after a RESET_ALL too. */
static bool cold(void) { return !(btaon_fast_read_safe(0x1C4) | btaon_fast_read_safe(0x1C6)); }

/* RESCUE_STAY, RESCUE_WINDOW, or 0: start main */
static int decide(int n)
{
    uint32_t last = n ? log_word(n - 1) : LOG_FREE;
    uint8_t rescue = last >> 8 * MARK_RESCUE, end = last >> 8 * MARK_END;
    int unhealthy = 0;

    if (rescue != 0xFF) { return RESCUE_STAY; }
    for (int i = n; i-- && !log_healthy(log_word(i));) { unhealthy += (uint8_t)log_word(i) != 0xFF; }
    if (unhealthy >= 3) { return RESCUE_STAY; }
    if (n == LOG_WORDS) { return RESCUE_WINDOW; }       /* the rescue empties the log */
    if (n && end == 0) { return 0; }                    /* the window was open a moment ago */
    return end != 0xFF || cold() ? RESCUE_WINDOW : 0;
}

__attribute__((section(".selector"), used, noinline)) void selector(void)
{
    int n, why;
    uint32_t entry = 0;

    WDG_ClockEnable();
    WDG_Config(31, 15, RESET_ALL);                      /* 4 s; the ROM starts it again after us with the same values */
    WDG_Enable();
    n = log_used();
    why = decide(n);
    if (!why)
    {
        entry = main_entry(MAIN_BASE);
        if (!entry) { why = RESCUE_STAY; }
    }
    if (!why)                                           /* no start without its mark in the log */
    {
        flash_auto_write(LOG_BASE + 4 * n, LOG_FREE << 8);
        if (log_word(n) != LOG_FREE << 8) { why = RESCUE_WINDOW; }
    }
    if (!why) { ((void (*)(void))(entry | 1))(); return; }
    SystemInit();
    rescue_why = why;                                   /* after SystemInit, which clears .bss */
}
