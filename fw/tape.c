/* The tape, ring side. Format: docs/newfw/TAPE.md.
 * Measured on the Thumb build (GCC 12.3, -Os, Cortex-M0+): code 1352 bytes, no static RAM, tape_t 20 bytes; deepest stack
 * without the caller's flash functions: mount 120, append 80, read 16, erase ahead 8 bytes. A mount reads under 5 KB. */
#include "tape.h"
#include <string.h>

typedef char sizes_match[sizeof(tape_boot_t) == 12 && sizeof(tape_time_t) == 14 && sizeof(tape_status_t) == 8 && sizeof(tape_motion_t) == 16
    && sizeof(tape_still_t) == 4 && sizeof(tape_event_t) == 5 && sizeof(tape_beats_t) == 6 && sizeof(tape_optic_t) == 14 ? 1 : -1];

static uint32_t phys(uint32_t pos) { return pos % (TAPE_SECTORS * TAPE_SECTOR); }

static uint8_t crc8(uint8_t crc, const uint8_t *p, uint32_t n) {   /* poly 07, init 0 */
    while (n--) {
        crc ^= *p++;
        for (int i = 0; i < 8; i++) crc = (uint8_t)(crc & 0x80 ? crc << 1 ^ 0x07 : crc << 1);
    }
    return crc;
}

static uint16_t crc16(const uint8_t *p, uint32_t n) {              /* poly 1021, init FFFF */
    uint16_t crc = 0xFFFF;
    while (n--) {
        crc ^= (uint16_t)(*p++ << 8);
        for (int i = 0; i < 8; i++) crc = (uint16_t)(crc & 0x8000 ? crc << 1 ^ 0x1021 : crc << 1);
    }
    return crc;
}

static uint32_t le(const uint8_t *p, uint32_t n) {
    uint32_t v = 0;
    while (n--) v = v << 8 | p[n];
    return v;
}

static void put(uint8_t *p, uint32_t v, uint32_t n) {
    while (n--) { *p++ = (uint8_t)v; v >>= 8; }
}

/* Length of the valid frame at pos, or 0; its first 4 bytes go to h. */
static uint32_t frame(const tape_t *t, uint32_t pos, uint32_t end, uint8_t h[4]) {
    uint8_t buf[16], crc;
    if (end - pos < 5) return 0;
    t->io->read(phys(pos), h, 4);
    uint32_t left = h[1] + 1u;   /* payload and CRC: the CRC over a frame with its own CRC is 0 */
    if (h[0] == 0x00 || h[0] == 0xFF || 4 + left > end - pos) return 0;
    crc = crc8(0, h, 4);
    for (uint32_t at = pos + 4; left; ) {
        uint32_t n = left < sizeof buf ? left : sizeof buf;
        t->io->read(phys(at), buf, n);
        crc = crc8(crc, buf, n);
        at += n; left -= n;
    }
    return crc ? 0 : h[1] + 5u;
}

static int blank(const tape_t *t, uint32_t pos, uint32_t end) {
    uint8_t buf[16];
    while (pos < end) {
        uint32_t n = end - pos < sizeof buf ? end - pos : sizeof buf;
        t->io->read(phys(pos), buf, n);
        for (uint32_t i = 0; i < n; i++) if (buf[i] != 0xFF) return 0;
        pos += n;
    }
    return 1;
}

void tape_mount(tape_t *t, const tape_flash_t *io) {
    uint8_t h[TAPE_HEADER];
    uint32_t head = 0, low = 0xFFFFFFFF;
    memset(t, 0, sizeof *t);
    t->io = io;
    for (uint32_t s = 0; s < TAPE_SECTORS; s++) {
        io->read(s * TAPE_SECTOR, h, sizeof h);
        uint32_t number = le(h + 4, 4);
        if (h[0] != 0xC1 || h[1] != 0x7A || h[2] != 1 || h[3] != 0 || number % TAPE_SECTORS != s || crc16(h, 14) != le(h + 14, 2)) continue;
        if (number < low) low = number;
        if (number >= head) {
            head = number;
            t->boot = (uint16_t)le(h + 8, 2);
            t->base = le(h + 10, 4);
        }
    }
    if (low == 0xFFFFFFFF) return;   /* blank: sector 0 comes first */
    if (head - low >= TAPE_SECTORS) low = head - (TAPE_SECTORS - 1);
    t->oldest = low * TAPE_SECTOR;
    head *= TAPE_SECTOR;
    t->pos = head + TAPE_HEADER;
    for (uint32_t page = head; page < head + TAPE_SECTOR; page += TAPE_PAGE) {
        uint32_t p = page == head ? t->pos : page, end = page + TAPE_PAGE, n;
        if (blank(t, p, end)) continue;
        while ((n = frame(t, p, end, h)) != 0) {
            if (h[0] == TAPE_BOOT && h[1] == sizeof(tape_boot_t)) {
                io->read(phys(p + 4 + 10), h, 2);
                t->boot = (uint16_t)le(h, 2);
                t->base = 0;
            }
            p += n;
        }
        t->pos = blank(t, p, end) ? p : end;   /* a torn frame or a skip mark closes its page */
    }
}

void tape_erase_ahead(tape_t *t) {
    if (t->ready) return;
    uint32_t next = (t->pos + TAPE_SECTOR - 1) / TAPE_SECTOR * TAPE_SECTOR, kept = (TAPE_SECTORS - 1) * TAPE_SECTOR;
    if (next > kept && t->oldest < next - kept) t->oldest = next - kept;
    t->io->erase(phys(next));
    t->ready = 1;
}

/* First byte last: a write cut by a power loss leaves FF there, or one damaged byte, which the CRC always finds. */
static void open_sector(tape_t *t, uint32_t base) {
    uint8_t h[TAPE_HEADER] = {0xC1, 0x7A, 1, 0};
    tape_erase_ahead(t);
    t->base = base;
    put(h + 4, t->pos / TAPE_SECTOR, 4);
    put(h + 8, t->boot, 2);
    put(h + 10, base, 4);
    put(h + 14, crc16(h, 14), 2);
    t->io->program(phys(t->pos) + 1, h + 1, sizeof h - 1);
    t->io->program(phys(t->pos), h, 1);
    t->pos += sizeof h;
    t->ready = 0;
}

int32_t tape_append(tape_t *t, uint8_t type, const void *payload, uint32_t n, uint32_t uptime) {
    uint8_t h[4], crc;
    uint32_t at, left, late = TAPE_LATE;
    if (type == 0x00 || type == 0xFF || n > TAPE_MAX_PAYLOAD) return TAPE_BAD;
    if (type == TAPE_BOOT) {
        if (n != sizeof(tape_boot_t) || uptime > TAPE_MAX_TIME) return TAPE_BAD;
        t->boot = (uint16_t)le((const uint8_t *)payload + 10, 2);
        t->base = 0;
        late = uptime;               /* a sector it opens counts from 0 too */
    }
    if (t->pos % TAPE_SECTOR) {
        if (uptime < t->base) return TAPE_BAD;
        if (uptime - t->base > TAPE_MAX_TIME) t->pos += TAPE_SECTOR - t->pos % TAPE_SECTOR;
    }
    for (;;) {
        if (t->pos % TAPE_SECTOR == 0) open_sector(t, uptime > late ? uptime - late : 0);
        left = TAPE_PAGE - t->pos % TAPE_PAGE;
        if (n + 5 <= left) break;
        h[0] = 0x00;
        t->io->program(phys(t->pos), h, 1);
        t->pos += left;
    }
    at = phys(t->pos);
    h[0] = type;
    h[1] = (uint8_t)n;
    put(h + 2, uptime - t->base, 2);
    crc = crc8(crc8(0, h, 4), payload, n);
    t->io->program(at + 1, h + 1, 3);
    if (n) t->io->program(at + 4, payload, n);
    t->io->program(at + 4 + n, &crc, 1);
    t->io->program(at, h, 1);
    t->pos += n + 5;
    return 0;
}

int32_t tape_read(const tape_t *t, uint32_t pos, void *buf, uint32_t n) {
    uint32_t sector = TAPE_SECTOR - pos % TAPE_SECTOR;
    if (pos < t->oldest || pos > t->pos) return TAPE_GONE;
    if (n > sector) n = sector;
    if (n > t->pos - pos) n = t->pos - pos;
    if (n) t->io->read(phys(pos), buf, n);
    return (int32_t)n;
}

uint32_t tape_beat(uint8_t *out, uint16_t *prev, uint16_t interval, uint8_t kind) {
    int32_t step = (int32_t)interval - *prev + 63;
    uint8_t low = kind == TAPE_BEAT_LOW;
    if (kind != TAPE_BEAT_GAP) {
        *prev = interval;
        if (step >= 0 && step < 127) {
            out[0] = (uint8_t)(step | low << 7);
            return 1;
        }
    }
    out[0] = kind == TAPE_BEAT_GAP ? 0xFF : 0x7F;
    put(out + 1, interval | (uint32_t)low << 15, 2);
    return 3;
}
