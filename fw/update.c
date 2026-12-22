/* Stock's update protocol (service de5bf728) as the phone app already speaks it, and what is done with the file:
   docs/newfw/RESCUE.md.  Every file goes to the staging area first; main and the ROM's slot change only after its hash matched.
   Packet: BC, type, length and CRC-16 of the payload (both 16 bit), payload.  Answer: the same with one status byte. */
#include <flash_device.h>
#include "image.h"
#include "rescue.h"

enum { OK, BAD_ORDER, REFUSED, BAD_CRC, FLASH_FAILED, BAD_HASH };
enum { START = 1, ANNOUNCE, DATA, END, INSTALL };
enum { WRAP = 0x50, HDR = 0x400, PART = 1024, HEAD = 6, NOT_READY = 0x80 };

static uint8_t packet[HEAD + 2 + PART] __attribute__((aligned(4)));
static uint16_t have;                                   /* bytes in packet */
static uint8_t state;                                   /* the last type that went through, 0 none */
static uint32_t size, got;                              /* of the file */
static uint16_t part, file_crc, file_sum, crc_now, sum_now;

static uint32_t get32(const uint8_t *p) { return p[0] | p[1] << 8 | p[2] << 16 | (uint32_t)p[3] << 24; }
static uint16_t get16(const uint8_t *p) { return p[0] | p[1] << 8; }

static uint16_t modbus(uint16_t crc, const uint8_t *p, uint32_t n)
{
    while (n--)
    {
        crc ^= *p++;
        for (int i = 0; i < 8; i++) { crc = crc >> 1 ^ (crc & 1 ? 0xA001 : 0); }
    }
    return crc;
}

static bool erase(uint32_t sector)
{
    WDG_Restart();
    return flash_erase_locked(FLASH_ERASE_SECTOR, sector);
}

/* Empties the start log.  A bit that stays 0 would make it "spoilt" (or "stay in the rescue") after every erase, and main would never run:
   the words up to it are used up as "window over", which count for nothing, and one more behind them is the last. */
bool log_empty(void)
{
    if (!erase(LOG_BASE) || log_confirmed()) { return false; }          /* a healthy word still there: nothing was erased */
    int n = log_used();
    for (int i = 0; i < n; i++) { if ((uint8_t)(log_word(i) >> 8 * MARK_RESCUE) == 0xFF) { flash_auto_write_locked(LOG_BASE + 4 * i, LOG_SERVED); } }
    if (n && n < LOG_WORDS) { flash_auto_write_locked(LOG_BASE + 4 * n, LOG_SERVED); }
    return true;
}

/* What the phone's file says it is: the wrapper's board and version, then main's or the app slot's header.  p: the file's first
   part.  Only this decides that the ROM may ever see the image, so nothing but id 0x2793 for this board gets by. */
static bool acceptable(const uint8_t *p)
{
    static const uint8_t wrap[4] = {0xE5, 0xC3, 0xBD, 0x81}, board[10] = "RT09_V3.1";
    static const uint8_t uuid[16] = {0xF9, 0x4C, 0x6B, 0x7E, 0x11, 0xC5, 0xEB, 0x11, 0x82, 0x82, 0xF7, 0x4A, 0x0C, 0x0C, 0xEF, 0x5B};
    const uint8_t *image = p + WRAP;
    uint32_t length = size - WRAP, entry = get32(image + 0x1C);

    if (memcmp(p, wrap, 4) || memcmp(p + 0x30, board, sizeof board) || memcmp(p + 0x10, "RT09_", 5)) { return false; }
    if (get32(p + 4) != length) { return false; }
    if (length & 3) { return false; }                   /* the ROM reads the next header right behind an image: unaligned, it hangs at every reset */
    if (get32(image) == MAIN_MAGIC) { return get32(image + 4) == length && get32(image + 12) == BOARD && length <= MAIN_SIZE; }
    return image[0] == 0x0C && (get16(image + 2) | NOT_READY) == 0x0981 && get16(image + 4) == 0x2793 && get16(image + 6) == 0
        && get32(image + 8) == length - HDR && !memcmp(image + 0x0C, uuid, sizeof uuid)
        && get32(image + 0x28) == SLOT_BASE && entry >= SLOT_BASE + HDR && entry < SLOT_BASE + length;
}

/* The staging area may hold an image the ROM has installed: "obsolete", but else whole.  A power cut in its erase could give the flag
   back, and the ROM would copy what is left.  So its UUID goes first, then its id: only stores of zeros, no cut brings them back.
   The UUID first: an id half way from 0x2793 to 0 can be that of a system image. */
static bool void_staged(void)
{
    for (uint32_t a = STAGE_BASE + 0x0C; a < STAGE_BASE + 0x1C; a += 4) { flash_auto_write_locked(a, 0); }
    if (raw32(STAGE_BASE + 0x0C) | raw32(STAGE_BASE + 0x10) | raw32(STAGE_BASE + 0x14) | raw32(STAGE_BASE + 0x18)) { return false; }
    flash_auto_write_locked(STAGE_BASE + 4, 0);
    return !raw32(STAGE_BASE + 4);
}

/* The staged file's image part: written in the order it comes, each sector erased when the first byte for it is there. */
static uint8_t store(uint8_t *p, uint32_t n)
{
    uint32_t skip = got ? 0 : WRAP, at = STAGE_BASE + got - (got ? WRAP : 0), end;

    if (!got)
    {
        if (n < WRAP + sizeof(struct main_header) || !acceptable(p)) { return REFUSED; }
        if (p[WRAP] == 0x0C) { p[WRAP + 2] |= NOT_READY; }              /* whatever the file says: only install() makes it ready */
        if (!void_staged()) { return FLASH_FAILED; }
    }
    p += skip;
    n -= skip;
    end = at + n;
    for (uint32_t s = (at + SECTOR - 1) & ~(SECTOR - 1); s < end; s += SECTOR) { if (!erase(s)) { return FLASH_FAILED; } }
    WDG_Restart();
    if (!flash_write_locked(at, n, p)) { return FLASH_FAILED; }
    for (uint32_t i = 0; i < n; i++) { if (*(volatile uint8_t *)RAW(at + i) != p[i]) { return FLASH_FAILED; } }
    return OK;
}

/* The whole file is in flash: read it back and check it there. */
static uint8_t verify(void)
{
    uint32_t length = size - WRAP;
    SHA256_CTX ctx;

    if (raw32(STAGE_BASE) == MAIN_MAGIC) { return main_entry(STAGE_BASE) ? OK : BAD_HASH; }
    /* The ROM looks for a next image right behind this one: there must be none. */
    if (!(length & (SECTOR - 1)) && length < SLOT_SIZE && !erase(STAGE_BASE + length)) { return FLASH_FAILED; }
    SHA256_Init(&ctx);                                  /* as the ROM hashes it (NF1 section 3) */
    hash_flash(&ctx, STAGE_BASE + 0x0C, STAGE_BASE + 0x174);
    hash_flash(&ctx, STAGE_BASE + 0x194, STAGE_BASE + 0x2F0);
    hash_flash(&ctx, STAGE_BASE + 0x3F0, STAGE_BASE + length);
    return hash_is(&ctx, STAGE_BASE + 0x174) ? OK : BAD_HASH;
}

/* Ends in a reset.  The log goes first: a new build starts unconfirmed, and if the power fails here the old one does.  Returns only
   when the log cannot be emptied, with nothing else touched: an old mark in it could keep the new main from ever starting. */
static uint8_t install(void)
{
    uint32_t length = size - WRAP;

    if (!log_empty()) { return FLASH_FAILED; }
    if (raw32(STAGE_BASE) == MAIN_MAGIC)
    {
        for (uint32_t s = (length - 1) & ~(SECTOR - 1);; s -= SECTOR)   /* the header's sector last: until then the hash is wrong */
        {
            erase(MAIN_BASE + s);
            for (uint32_t i = 0; i < SECTOR; i += PART)
            {
                for (uint32_t j = 0; j < PART; j += 4) { *(uint32_t *)(packet + j) = raw32(STAGE_BASE + s + i + j); }
                flash_write_locked(MAIN_BASE + s + i, PART, packet);
            }
            if (!s) { break; }
        }
    }
    else { flash_auto_write_locked(STAGE_BASE, raw32(STAGE_BASE) & ~((uint32_t)NOT_READY << 16)); }       /* one store: the ROM copies it at the next start */
    WDG_SystemReset(RESET_ALL, DFU_ACTIVE_RESET);
    return OK;
}

static uint8_t handle(uint8_t type, uint8_t *p, uint16_t n)
{
    uint8_t status;

    switch (type)
    {
    case START:
        return OK;
    case ANNOUNCE:
        if (state != START || n != 9) { return BAD_ORDER; }
        size = get32(p + 1);
        file_crc = get16(p + 5);
        file_sum = get16(p + 7);
        got = part = sum_now = 0;
        crc_now = 0xFFFF;
        return size > WRAP + sizeof(struct main_header) && size <= WRAP + SLOT_SIZE ? OK : REFUSED;
    case DATA:
        if ((state != ANNOUNCE && state != DATA) || n < 3 || get16(p) != (uint16_t)(part + 1)) { return BAD_ORDER; }
        p += 2;
        n -= 2;
        if (n != (size - got < PART ? size - got : PART)) { return BAD_ORDER; }         /* also anything past the end */
        crc_now = modbus(crc_now, p, n);
        for (int i = 0; i < n; i++) { sum_now += p[i]; }
        status = store(p, n);
        if (status) { return status; }
        got += n;
        part++;
        return OK;
    case END:
        if (state != DATA || got != size) { return BAD_ORDER; }
        return crc_now != file_crc || sum_now != file_sum ? BAD_CRC : verify();
    default:
        return BAD_ORDER;
    }
}

/* One write of the phone's; a packet comes in several.  A packet that fails leaves nothing going: the phone starts over. */
void update_receive(const uint8_t *data, uint16_t len, void (*send)(uint8_t *answer, uint16_t len))
{
    uint16_t need, crc;
    uint8_t type, status;

    if (have + len > sizeof packet) { have = 0; return; }
    memcpy(packet + have, data, len);
    have += len;
    if (packet[0] != 0xBC) { have = 0; return; }
    if (have < HEAD) { return; }
    need = get16(packet + 2);
    if (need > sizeof packet - HEAD) { have = 0; return; }
    if (have < HEAD + need) { return; }
    have = 0;
    type = packet[1];
    if (modbus(0xFFFF, packet + HEAD, need) != get16(packet + 4)) { status = BAD_CRC; }
    else if (type == INSTALL && state == END) { status = install(); }   /* no answer when it works: the ring restarts */
    else { status = handle(type, packet + HEAD, need); }
    state = status ? 0 : type;
    crc = modbus(0xFFFF, &status, 1);
    send((uint8_t[]){0xBC, type, 1, 0, crc & 0xFF, crc >> 8, status}, HEAD + 1);
}

void update_reset(void) { have = state = 0; }           /* the phone left */
