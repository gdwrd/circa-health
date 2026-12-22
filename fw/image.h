/* Main's header, MAIN_BASE (docs/newfw/RESCUE.md): frozen with the rescue. */
#pragma once
#include <stdint.h>
#include <platform_utils.h>
#include <rtl876x_wdg.h>
#include <sha256.h>
#include <string.h>
#include "startlog.h"

struct main_header { uint32_t magic, length, entry, board; char version[16]; uint8_t sha256[32]; };
#define MAIN_HASHED 0x20                                /* the header up to its hash, then everything after the header */

/* Adds flash [a, b) to a hash; the watchdog is kicked on the way (100 KB may take most of its 4 s). */
static inline void hash_flash(SHA256_CTX *ctx, uint32_t a, uint32_t b)
{
    for (; a < b; a += 1024)
    {
        WDG_Restart();
        SHA256_Update(ctx, (const uint8_t *)RAW(a), b - a < 1024 ? b - a : 1024);
    }
}

static inline bool hash_is(SHA256_CTX *ctx, uint32_t digest)
{
    uint8_t out[32], bad = 0;
    SHA256_Final(ctx, out);
    for (int i = 0; i < 32; i++) { bad |= out[i] ^ *(volatile uint8_t *)RAW(digest + i); }
    return !bad;
}

/* A whole main at `at`, linked for MAIN_BASE.  Returns its entry, or 0. */
static inline uint32_t main_entry(uint32_t at)
{
    const volatile struct main_header *h = (void *)RAW(at);
    uint32_t length = h->length, entry = h->entry & ~1u;
    SHA256_CTX ctx;

    if (h->magic != MAIN_MAGIC || h->board != BOARD || length <= sizeof *h || length > MAIN_SIZE) { return 0; }
    if (entry < MAIN_BASE + sizeof *h || entry >= MAIN_BASE + length) { return 0; }
    SHA256_Init(&ctx);
    hash_flash(&ctx, at, at + MAIN_HASHED);
    hash_flash(&ctx, at + sizeof *h, at + length);
    return hash_is(&ctx, at + MAIN_HASHED) ? entry : 0;
}
