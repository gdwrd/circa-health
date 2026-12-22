/* The start log at LOG_BASE: the only thing main and rescue share.  1024 words, one for each start of main; format frozen,
   see docs/newfw/RESCUE.md.  Bytes of a word, low first; 0xFF = not marked, and a half-written mark counts as marked:
     0  main was started      1  00: main called start_healthy()      2  go to rescue and stay
     3  00: rescue's window is over, start main next; other: main stopped feeding, open the window  */
#pragma once
#include <stdbool.h>
#include <stdint.h>
#include "flash_map.h"

#define LOG_WORDS 1024
#define LOG_FREE  0xFFFFFFFFu
#define LOG_SERVED 0x00FFFFFFu                          /* a word of the rescue's, not a start */
enum { MARK_START, MARK_HEALTHY, MARK_RESCUE, MARK_END };

/* Past the cache, as the ROM reads images: what the chip holds, not what was read before. */
#define RAW(a) ((a) | 0x01000000)
static inline uint32_t raw32(uint32_t a) { return *(volatile uint32_t *)RAW(a); }
static inline uint32_t log_word(int i) { return raw32(LOG_BASE + 4 * i); }
static inline int log_used(void) { int n = LOG_WORDS; while (n && log_word(n - 1) == LOG_FREE) { n--; } return n; }
static inline bool log_healthy(uint32_t w) { return (w & 0xFFFFFF) == 0xFF0000; }
static inline bool log_confirmed(void) { for (int i = log_used(); i--;) { if (log_healthy(log_word(i))) { return true; } } return false; }

/* False: the sector holds something else, or an erase of it was cut.  Words are written one after the other, and none gets both a
   rescue mark and an end mark. */
static inline bool log_sound(int n)
{
    while (n--) { uint32_t w = log_word(n); if (w == LOG_FREE || ((uint8_t)(w >> 8 * MARK_RESCUE) != 0xFF && w >> 8 * MARK_END != 0xFF)) { return false; } }
    return true;
}

bool log_empty(void);                                   /* the rescue's, in update.c; false: the sector does not erase */

/* Main's side, compiled into main.  start_feed() is main's only watchdog kick: call it from the app task at least every 2 s.
   It stops kicking and resets into the rescue window when no phone was answered for 72 h, 15 min on a build that was never
   healthy. */
void start_healthy(void);
void start_go_to_rescue(void);                          /* does not return */
void start_phone_answered(void);
void start_feed(void);
void start_ending(void);                                /* main may define it: called at the time limit, the mark is set, the reset follows */
