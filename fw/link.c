/* Main's Bluetooth side: the advertisement, the service and the protocol of docs/newfw/PROTOCOL.md.  The stack's callbacks only
   copy and count; everything else runs in the app task. */
#include <string.h>
#include <app_msg.h>
#include <flash_device.h>
#include <ftl.h>
#include <gap.h>
#include <gap_adv.h>
#include <gap_conn_le.h>
#include <gap_msg.h>
#include <os_mem.h>
#include <os_msg.h>
#include <profile_server.h>
#include <rtl876x_wdg.h>
#include "ring.h"
#include "startlog.h"

#define SECOND 1000u
#define CONFIG_AT 0x100                                 /* logical address; under 0xE4 is the factory's, 0x200 and 0x400 are stock's */
#define UTC_MIN 1767225600u
#define DEAF_MS (300 * SECOND)                          /* neither a link nor advertising for so long: the stack is dead */
#define PACKET 244
#define UUID(n) 0x46, 0x48, 0x6E, 0x5D, 0x23, 0xD3, 0x5E, 0x8B, 0x2C, 0x4C, 0x98, 0x2F, n, 0x00, 0x0F, 0xE1
#define U16(v) LO_WORD(v), HI_WORD(v)

enum { OK, UNKNOWN_COMMAND, BAD_LENGTH, BAD_ARGUMENT, BAD_POSITION, NOT_NOW, FAILED };
enum { HELLO = 0x01, TIME_SET, STATUS, GET_COUNTERS, CONFIG_GET, CONFIG_SET, LOG_READ = 0x10, LOG_ACK, SET_WORKOUT = 0x20, STREAM,
       CONFIRM_HEALTHY = 0x30, REBOOT, GO_TO_RESCUE };
enum { LOG_DATA = 1, LOG_END, LIGHT, MOTION, STREAM_END };
enum { BY_TIMER = 1, BY_CHARGER, BY_BATTERY };
enum { ATTR_COMMAND = 2, ATTR_ANSWER = 4 };             /* places in the table */

static const uint8_t service[16] = {UUID(1)};
static const T_ATTRIB_APPL table[] =
{
    {ATTRIB_FLAG_VOID | ATTRIB_FLAG_LE, {U16(GATT_UUID_PRIMARY_SERVICE)}, sizeof service, (void *)service, GATT_PERM_READ},
    {ATTRIB_FLAG_VALUE_INCL, {U16(GATT_UUID_CHARACTERISTIC), GATT_CHAR_PROP_WRITE}, 1, NULL, GATT_PERM_READ},
    {ATTRIB_FLAG_VALUE_APPL | ATTRIB_FLAG_UUID_128BIT, {UUID(2)}, 0, NULL, GATT_PERM_WRITE},
    {ATTRIB_FLAG_VALUE_INCL, {U16(GATT_UUID_CHARACTERISTIC), GATT_CHAR_PROP_NOTIFY}, 1, NULL, GATT_PERM_READ},
    {ATTRIB_FLAG_VALUE_APPL | ATTRIB_FLAG_UUID_128BIT, {UUID(3)}, 0, NULL, GATT_PERM_NONE},
    {ATTRIB_FLAG_VALUE_INCL | ATTRIB_FLAG_CCCD_APPL, {U16(GATT_UUID_CHAR_CLIENT_CONFIG), 0, 0}, 2, NULL, GATT_PERM_READ | GATT_PERM_WRITE},
};
static uint8_t adv_data[] = {2, GAP_ADTYPE_FLAGS, GAP_ADTYPE_FLAGS_GENERAL | GAP_ADTYPE_FLAGS_BREDR_NOT_SUPPORTED,
                             17, GAP_ADTYPE_128BIT_COMPLETE, UUID(1), 6, GAP_ADTYPE_LOCAL_NAME_COMPLETE, 'C', 'i', 'r', 'c', 'a'};
static T_SERVER_ID service_id;

/* Set by the stack's callbacks. */
static struct
{
    volatile uint8_t length;                            /* 0: none; set last, cleared when its answer is out */
    uint8_t bytes[20];
    uint64_t at;
} command;
static volatile bool subscribed;
static volatile uint16_t credits, done, failed_at;      /* sent packets the stack is through with */

static struct
{
    bool up, commanded, slow;
    uint8_t id;
    uint16_t mtu, sent, hello_at;                       /* hello_at: `sent` with the HELLO reply, 0 = none on the way */
    uint16_t interval;                                  /* ms, times latency: what a connection event costs */
    uint32_t active, counted, asked;                    /* asked: when we last asked for the link's end */
    uint16_t done_seen;
    uint8_t reply[20], reply_length;
    uint8_t leaving;                                    /* REBOOT or GO_TO_RESCUE, answered */
    uint32_t leave_at;
} li;
static struct { bool on; uint32_t next, end; } rd;
static uint8_t packet[PACKET];
uint8_t streaming;
static uint8_t stream_over;                             /* a STREAM_END not yet out: its reason */
static uint32_t stream_until;
static uint16_t stream_count[2];
static struct { bool on; uint16_t interval; uint32_t fast_until, last_link, counted, spent, alive; } adv;     /* alive: last seen advertising, or with a link in use */

bool link_up(void) { return li.up; }
void link_fast_adv(void) { adv.fast_until = now_ms() + 60 * SECOND; }

/* ---- settings */
static const struct { uint16_t low, high, normal; } settings[KEYS] = {{0, 1440, 340}, {5, 60, 10}, {1000, 5000, 5000}};
static bool legal(uint32_t key, uint32_t v) { return (v >= settings[key].low && v <= settings[key].high) || (key == KEY_DAY_MINUTES && !v); }

static void config_load(void)
{
    if (ftl_load(ring.config, CONFIG_AT, sizeof ring.config)) { memset(ring.config, 0xFF, sizeof ring.config); }
    for (uint32_t k = 0; k < KEYS; k++) { if (!legal(k, ring.config[k])) { ring.config[k] = settings[k].normal; } }
}

/* ---- callbacks of the stack */
static T_APP_RESULT on_write(uint8_t conn, T_SERVER_ID id, uint16_t attr, T_WRITE_TYPE type, uint16_t len, uint8_t *data,
                             P_FUN_WRITE_IND_POST_PROC *post)
{
    if (attr != ATTR_COMMAND) { return APP_RESULT_ATTR_NOT_FOUND; }
    if (len < 2 || len > sizeof command.bytes) { return APP_RESULT_INVALID_VALUE_SIZE; }
    if (!subscribed) { return APP_RESULT_CCCD_IMPROPERLY_CONFIGURED; }
    if (command.length || li.leaving) { return APP_RESULT_APP_ERR; }
    memcpy(command.bytes, data, len);
    command.at = os_sys_time_get();
    command.length = (uint8_t)len;
    wake_app();
    return APP_RESULT_SUCCESS;
}
static T_APP_RESULT on_read(uint8_t conn, T_SERVER_ID id, uint16_t attr, uint16_t offset, uint16_t *len, uint8_t **data) { return APP_RESULT_ATTR_NOT_FOUND; }
static void on_cccd(uint8_t conn, T_SERVER_ID id, uint16_t attr, uint16_t bits) { subscribed = bits & GATT_CLIENT_CHAR_CONFIG_NOTIFY; }

static T_APP_RESULT on_server(T_SERVER_ID id, void *data)
{
    const T_SERVER_APP_CB_DATA *e = data;
    if (id == SERVICE_PROFILE_GENERAL_ID && e->eventId == PROFILE_EVT_SEND_DATA_COMPLETE)
    {
        credits = e->event_data.send_data_result.credits;
        done++;
        if (e->event_data.send_data_result.cause) { failed_at = done; }
        wake_app();
    }
    return APP_RESULT_SUCCESS;
}
static T_APP_RESULT on_gap(uint8_t type, void *data) { return APP_RESULT_SUCCESS; }

/* ---- sending */
static bool notify(uint8_t *data, uint32_t n, uint32_t keep)           /* keep: credits left for others */
{
    if (!li.up || !subscribed || credits <= keep) { return false; }
    credits--;                                          /* before: the completion may come at once */
    if (!server_send_data(li.id, service_id, ATTR_ANSWER, data, (uint16_t)n, GATT_PDU_TYPE_NOTIFICATION)) { credits++; return false; }
    li.sent++;
    return true;
}
static uint32_t room(void) { return li.mtu - 3u < PACKET ? li.mtu - 3u : PACKET; }

static void put32(uint8_t *p, uint32_t v) { memcpy(p, &v, 4); }
static uint32_t get32(const uint8_t *p) { uint32_t v; memcpy(&v, p, 4); return v; }
static uint32_t get16(const uint8_t *p) { return p[0] | (uint32_t)p[1] << 8; }

static void download(void)
{
    while (rd.on && !li.reply_length)
    {
        uint32_t n = 5;
        int32_t got = 0;
        packet[0] = LOG_DATA;
        put32(packet + 1, rd.next);
        if (credits <= 1) { return; }
        if (rd.next < rd.end)
        {
            n = room() - 5;
            got = tape_read(&ring.tape, rd.next, packet + 5, n < rd.end - rd.next ? n : rd.end - rd.next);
            n = 5 + (uint32_t)got;
        }
        if (got <= 0)                                   /* at the end, or overtaken by the writer */
        {
            packet[0] = LOG_END;
            packet[1] = got < 0 ? BAD_POSITION : OK;
            put32(packet + 2, rd.next);
            if (!notify(packet, 6, 1)) { return; }
            rd.on = false;
            return;
        }
        if (!notify(packet, n, 1)) { return; }
        rd.next += (uint32_t)got;
    }
}

void stream_lost(uint8_t kind, uint32_t n) { stream_count[kind - 1] = (uint16_t)(stream_count[kind - 1] + n); }

/* What does not go out at once is lost, and counted. */
static void stream_send(uint8_t kind, uint32_t t, const uint8_t *samples, uint32_t each, uint32_t n)
{
    uint32_t head = kind == STREAM_LIGHT ? 9 : 7;
    while (n)
    {
        uint32_t k = (room() - head) / each;
        if (k > n) { k = n; }
        packet[0] = kind == STREAM_LIGHT ? LIGHT : MOTION;
        memcpy(packet + 1, &stream_count[kind - 1], 2);
        put32(packet + 3, t);
        memcpy(packet + head, samples, k * each);
        notify(packet, head + k * each, 1);
        stream_lost(kind, k);
        samples += k * each;
        t += 40 * k;
        n -= k;
    }
}
void stream_light(uint32_t t, uint8_t led, uint8_t proximity, const uint16_t *green, uint32_t n)
{
    packet[7] = led;
    packet[8] = proximity;
    stream_send(STREAM_LIGHT, t, (const uint8_t *)green, 2, n);
}
void stream_motion(uint32_t t, int16_t (*xyz)[3], uint32_t n) { stream_send(STREAM_MOTION, t, (const uint8_t *)xyz, 6, n); }

/* ---- commands */
static bool confirmed(void) { int n = log_used(); return n && log_healthy(log_word(n - 1)); }

/* The mark of start_go_to_rescue(), ahead of it: that one resets at once, and the answer has to go out first. */
static bool mark_rescue(void)
{
    int n = log_used();
    if (!n) { return false; }
    flash_auto_write_locked(LOG_BASE + 4 * (n - 1), ~(0xFFu << 8 * MARK_RESCUE));
    return !(log_word(n - 1) >> 8 * MARK_RESCUE & 0xFF);
}

static bool clock_set;
static uint32_t clock_at, clock_is;                     /* the last TIME frame: its uptime, and UTC less uptime */
static int16_t clock_offset;

static uint8_t hello(uint8_t *a)
{
    uint32_t oldest = ring.tape.oldest, head = ring.tape.pos;
    a[0] = 1;
    a[1] = LO_WORD(BUILD);
    a[2] = HI_WORD(BUILD);
    a[3] = 1;
    a[4] = LO_WORD(ring.tape.boot);
    a[5] = HI_WORD(ring.tape.boot);
    a[6] = ring.cause;
    a[7] = (uint8_t)((confirmed() ? 0 : 1) | clock_set << 1 | ring.light_ok << 2 | ring.accel_ok << 3);
    put32(a + 8, uptime_at(now_ms()));
    put32(a + 12, head);
    a[16] = (uint8_t)(head / TAPE_SECTOR - oldest / TAPE_SECTOR);
    return 17;
}

/* Fills in the answer's data, returns its status. */
static uint8_t run(uint8_t op, const uint8_t *c, uint32_t n, uint8_t *a, uint8_t *length, uint32_t t)
{
    static const uint8_t sizes[][2] = {{HELLO, 0}, {TIME_SET, 8}, {STATUS, 0}, {GET_COUNTERS, 1}, {CONFIG_GET, 1}, {CONFIG_SET, 5}, {LOG_READ, 8},
        {LOG_ACK, 4}, {SET_WORKOUT, 2}, {STREAM, 3}, {CONFIRM_HEALTHY, 0}, {REBOOT, 2}, {GO_TO_RESCUE, 2}};
    uint32_t i = 0, v, w;

    while (i < sizeof sizes / sizeof *sizes && sizes[i][0] != op) { i++; }
    if (i == sizeof sizes / sizeof *sizes) { return UNKNOWN_COMMAND; }
    if (n != sizes[i][1]) { return BAD_LENGTH; }
    switch (op)
    {
    case HELLO: *length = hello(a); return OK;
    case TIME_SET:
    {
        tape_time_t f = {get32(c), (uint16_t)get16(c + 4), (int16_t)get16(c + 6), (uint32_t)(command.at / 1000), (uint16_t)(command.at % 1000)};
        if (f.utc < UTC_MIN || f.utc_ms > 999 || f.offset_min < -720 || f.offset_min > 840) { return BAD_ARGUMENT; }
        /* the same clock again within a minute writes nothing: a phone in a loop would push unsent data out */
        if (!clock_set || f.uptime - clock_at >= 60 || f.offset_min != clock_offset || f.utc - f.uptime - clock_is + 1 > 2)
        {
            tape_append(&ring.tape, TAPE_TIME, &f, sizeof f, f.uptime);
            clock_set = true;
            clock_at = f.uptime;
            clock_is = f.utc - f.uptime;
            clock_offset = f.offset_min;
        }
        memcpy(a, &f.uptime, 6);
        *length = 6;
        return OK;
    }
    case STATUS:
        a[0] = ring.state;
        a[1] = ring.worn;
        memcpy(a + 2, &ring.mv, 2);
        a[4] = ring.percent;
        a[5] = ring.charger;
        put32(a + 6, uptime_at(t));
        v = os_mem_peek(RAM_TYPE_DATA_ON);
        w = os_mem_peek(RAM_TYPE_BUFFER_ON);
        put32(a + 10, v | w << 16);
        *length = 14;
        return OK;
    case GET_COUNTERS:
        if (c[0] > 8 || c[0] & 3) { return BAD_ARGUMENT; }
        for (i = 0; i < 4; i++) { put32(a + 4 * i, c[0] + i < COUNTS ? ring.count[c[0] + i] : 0); }
        *length = 16;
        return OK;
    case CONFIG_GET:
    case CONFIG_SET:
        i = c[0] - 1u;
        if (i >= KEYS || (op == CONFIG_SET && !legal(i, get32(c + 1)))) { return BAD_ARGUMENT; }
        if (op == CONFIG_SET && ring.config[i] != (v = get32(c + 1)))
        {
            w = ring.config[i];
            ring.config[i] = v;
            if (ftl_save(ring.config, CONFIG_AT, sizeof ring.config)) { ring.config[i] = w; return FAILED; }
            ring_config();
        }
        put32(a, ring.config[i]);
        *length = 4;
        return OK;
    case LOG_READ:
        v = get32(c);
        w = get32(c + 4);
        if (v > ring.tape.pos) { return BAD_POSITION; }
        if (v < ring.tape.oldest) { v = ring.tape.oldest; }
        if (w > ring.tape.pos - v) { w = ring.tape.pos - v; }
        rd.next = v;
        rd.end = v + w;
        rd.on = get32(c + 4) != 0;
        put32(a, rd.next);
        put32(a + 4, rd.end);
        *length = 8;
        return OK;
    case LOG_ACK:
        v = get32(c);
        if (v > ring.tape.pos) { return BAD_POSITION; }
        if (ring.acked_guess) { ring.acked_guess = false; ring.acked = 0; }
        if (ring.acked < ring.tape.oldest) { ring.acked = ring.tape.oldest; }
        if (v > ring.acked) { ring.acked = v; }
        put32(a, ring.acked);
        *length = 4;
        return OK;
    case SET_WORKOUT:
        if (c[0] > 1 || c[1] > 3) { return BAD_ARGUMENT; }
        return ring_workout(c[0], c[1]) ? OK : NOT_NOW;
    case STREAM:
        v = get16(c + 1);
        if (!v) { streaming = 0; stream_over = 0; return OK; }
        if (!c[0] || c[0] > 3 || v > 600) { return BAD_ARGUMENT; }
        if (ring.state == CHARGER || ring.state == LOW) { return NOT_NOW; }
        for (i = 0; i < 2; i++) { if (c[0] & ~streaming & 1u << i) { stream_count[i] = 0; } }
        streaming = c[0];
        stream_over = 0;
        stream_until = t + v * SECOND;
        return OK;
    case CONFIRM_HEALTHY:
        if (!confirmed()) { start_healthy(); }
        return confirmed() ? OK : FAILED;
    default:                                            /* REBOOT, GO_TO_RESCUE */
        if (c[0] != 'R' || c[1] != (op == REBOOT ? 'B' : 'S')) { return BAD_ARGUMENT; }
        if (op == GO_TO_RESCUE && !mark_rescue()) { return FAILED; }
        li.leaving = op;
        li.leave_at = t + SECOND;
        return OK;
    }
}

/* ---- the link */
static void answer(uint32_t t)
{
    if (command.length && !li.reply_length)
    {
        uint8_t n = 0, op = command.bytes[0];
        li.reply[0] = op | 0x80;
        li.reply[1] = command.bytes[1];
        li.reply[2] = run(op, command.bytes + 2, command.length - 2u, li.reply + 3, &n, t);
        li.reply_length = li.reply[2] ? 3 : 3 + n;
        li.commanded = true;
        li.active = t;
    }
    if (li.reply_length && notify(li.reply, li.reply_length, 0))
    {
        if (li.reply[0] == (HELLO | 0x80)) { li.hello_at = li.sent; }
        li.reply_length = 0;
        command.length = 0;                             /* the next one may come */
    }
}

/* The two ways out: the answer is on its way, then the tape, the link, the reset. */
static void leave(uint32_t t)
{
    static bool flushed;
    if (li.up && li.sent != done && !passed(t, li.leave_at)) { wake_by(li.leave_at); return; }
    if (!flushed)
    {
        flushed = true;
        ring_flush();
        if (li.up) { le_disconnect(li.id); }
        li.leave_at = t + SECOND / 2;
    }
    if (li.up && !passed(t, li.leave_at)) { wake_by(li.leave_at); return; }
    if (li.leaving == GO_TO_RESCUE) { start_go_to_rescue(); }
    WDG_SystemReset(RESET_ALL, SW_RESET_APP_START);
}

static void conn_param(void)                            /* what a connection event costs in time, from now on */
{
    uint16_t interval = 0, latency = 0;
    le_get_conn_param(GAP_PARAM_CONN_INTERVAL, &interval, li.id);
    le_get_conn_param(GAP_PARAM_CONN_LATENCY, &latency, li.id);
    if (interval >= 80) { li.slow = true; }             /* never back: this runs after a refusal too, and it would ask for ever */
    li.interval = (uint16_t)(interval * 5u / 4 * (latency + 1u));
}

static void count_time(uint32_t t)
{
    static uint32_t events, up;
    if (li.up)
    {
        events += t - li.counted;
        up += t - li.counted;
        if (li.interval) { ring.count[COUNT_CONN] += events / li.interval; events %= li.interval; }
        ring.count[COUNT_CONN_S] += up / 1000;
        up %= 1000;
    }
    li.counted = t;
    if (adv.on) { adv.spent += t - adv.counted; }
    adv.counted = t;
    if (adv.interval) { ring.count[COUNT_ADV] += adv.spent / adv.interval; adv.spent %= adv.interval; }
}

static void advertise(uint32_t t)
{
    uint32_t want = !passed(t, adv.fast_until) ? 1000 : t - adv.last_link >= 7200 * SECOND || ring_empty() ? 5000 : ring.config[KEY_ADV_MS];
    uint16_t units = (uint16_t)(want * 8 / 5);
    T_GAP_DEV_STATE s;
    if (passed(t, adv.fast_until)) { adv.fast_until = t; }                  /* never so old that it looks like the future */
    adv.on = false;
    if (li.up || le_get_gap_param(GAP_PARAM_DEV_STATE, &s) != GAP_CAUSE_SUCCESS) { return; }        /* asked each time: an event could get lost */
    adv.on = s.gap_adv_state == GAP_ADV_STATE_ADVERTISING;
    if (adv.on && want != adv.interval) { le_adv_stop(); }                  /* the stack says when it has stopped; then below */
    if (s.gap_init_state != GAP_INIT_STATE_STACK_READY || s.gap_adv_state != GAP_ADV_STATE_IDLE || le_get_active_link_num()) { return; }
    adv.interval = (uint16_t)want;
    le_adv_set_param(GAP_PARAM_ADV_INTERVAL_MIN, sizeof units, &units);
    le_adv_set_param(GAP_PARAM_ADV_INTERVAL_MAX, sizeof units, &units);
    le_adv_start();                                     /* refused: again in 2 s */
}

static void on_bt_status(T_IO_MSG *io)
{
    T_LE_GAP_MSG msg;
    uint32_t t = now_ms();
    memcpy(&msg, &io->u.param, sizeof io->u.param);
    if (io->subtype == GAP_MSG_LE_CONN_STATE_CHANGE)
    {
        uint8_t s = msg.msg_data.gap_conn_state_change.new_state;
        if (s == GAP_CONN_STATE_CONNECTED)
        {
            uint16_t n = 0;
            memset(&li, 0, sizeof li);
            li.up = true;
            li.id = msg.msg_data.gap_conn_state_change.conn_id;
            li.mtu = 23;
            li.active = li.counted = t;
            done = failed_at = 0;
            le_get_gap_param(GAP_PARAM_LE_REMAIN_CREDITS, &n);
            credits = n;
            ring.count[COUNT_LINKS]++;
            conn_param();
        }
        else if (s == GAP_CONN_STATE_DISCONNECTED)
        {
            uint8_t leaving = li.leaving;
            uint32_t at = li.leave_at;
            memset(&li, 0, sizeof li);
            li.leaving = leaving;
            li.leave_at = at;
            rd.on = subscribed = false;
            command.length = 0;
            streaming = stream_over = 0;
            adv.last_link = t;
        }
    }
    else if (io->subtype == GAP_MSG_LE_CONN_PARAM_UPDATE) { conn_param(); }
    else if (io->subtype == GAP_MSG_LE_CONN_MTU_INFO)
    {
        li.mtu = msg.msg_data.gap_conn_mtu_info.mtu_size;
        if (li.mtu > 23) { le_set_data_len(li.id, 251, 2120); }         /* refused: the same packets go in pieces */
    }
}

void link_event(uint8_t event, void *io_queue)
{
    T_IO_MSG io;
    if (event == EVENT_IO_TO_APP) { if (os_msg_recv(io_queue, &io, 0) && io.type == IO_MSG_TYPE_BT_STATUS) { on_bt_status(&io); } }
    else if (event < 0xF0) { gap_handle_msg(event); }
}

void link_run(uint32_t t)
{
    count_time(t);
    if (li.leaving && !li.reply_length) { leave(t); return; }
    advertise(t);
    if (adv.on) { adv.alive = t; }
    if (t - adv.alive >= DEAF_MS) { li.leaving = REBOOT; li.leave_at = t; li.reply_length = 0; wake_by(t); return; }
    if (!li.up) { return; }
    if (done != li.done_seen)
    {
        li.done_seen = done;
        li.active = t;
        if (li.hello_at && (int16_t)(done - li.hello_at) >= 0)
        {
            if (failed_at != li.hello_at) { start_phone_answered(); }
            li.hello_at = 0;
        }
    }
    answer(t);
    download();
    if (streaming)
    {
        stream_over = ring.state == CHARGER ? BY_CHARGER : ring.state == LOW ? BY_BATTERY : passed(t, stream_until) ? BY_TIMER : 0;
        if (stream_over) { streaming = 0; } else { wake_by(stream_until); }
        if (!li.slow && !rd.on) { li.slow = true; le_update_conn_param(li.id, 80, 100, 3, 600, 159, 199); }        /* asked once a link */
    }
    if (stream_over)
    {
        uint8_t p[2] = {STREAM_END, stream_over};
        if (notify(p, sizeof p, 1)) { stream_over = 0; }
    }
    uint32_t idle = li.commanded ? 10 * SECOND : 20 * SECOND;
    if (t - li.active < idle) { adv.alive = t; wake_by(li.active + idle); }
    else if (t - li.asked >= 10 * SECOND) { le_disconnect(li.id); li.asked = t; }
}

void link_setup(void)
{
    le_gap_init(1);
    gap_lib_init();
    le_adv_set_param(GAP_PARAM_ADV_DATA, sizeof adv_data, adv_data);
    le_register_app_cb(on_gap);
    server_init(1);
    server_add_service(&service_id, (uint8_t *)table, sizeof table, (T_FUN_GATT_SERVICE_CBS){on_read, on_write, on_cccd});
    server_register_app_cb(on_server);
}

void link_start(void *event_queue, void *io_queue)
{
    config_load();
    link_fast_adv();
    adv.last_link = adv.alive = now_ms();
    gap_start_bt_stack(event_queue, io_queue, 32);
}
