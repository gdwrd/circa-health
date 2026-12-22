/* The rescue: the only updater of our firmware.  It charges, advertises as "Circa rescue", answers what the app reads before an
   update (versions, command 03: battery) and takes update files.  Nothing else; frozen once it is on a ring. */
#include <string.h>
#include <app_msg.h>
#include <gap.h>
#include <gap_adv.h>
#include <gap_conn_le.h>
#include <gap_msg.h>
#include <flash_device.h>
#include <os_msg.h>
#include <os_sched.h>
#include <os_task.h>
#include <profile_server.h>
#include <rtl876x_wdg.h>
#include "rescue.h"
#include "startlog.h"

#define WINDOW_MS 60000
#define SILENT_MS 3600000                               /* no write for so long: start over, the stack may be dead */
#define IDLE_MS 180000                                  /* a phone that writes nothing makes room for another */
#define U16(v) LO_WORD(v), HI_WORD(v)
#define UUID_1(n) 0x9e, 0xca, 0xdc, 0x24, 0x0e, 0xe5, 0xa9, 0xe0, 0x93, 0xf3, 0xa3, 0xb5, n, 0xff, 0x40, 0x6e
#define UUID_1C(n) 0x9e, 0xca, 0xdc, 0x24, 0x0e, 0xe5, 0xa9, 0xe0, 0x93, 0xf3, 0xa3, 0xb5, n, 0x00, 0x40, 0x6e
#define UUID_2(n) 0xc7, 0x5d, 0x2a, 0x01, 0xe3, 0x65, 0x26, 0xaf, 0x47, 0x4e, 0x11, 0xd7, n, 0xf7, 0x5b, 0xde

/* Both of stock's services have the same shape, which the phone counts on: write at +2, notify at +4, its switch at +5. */
#define SERVICE(uuid, write, notify) \
    {ATTRIB_FLAG_VOID | ATTRIB_FLAG_LE, {U16(GATT_UUID_PRIMARY_SERVICE)}, 16, (void *)uuid, GATT_PERM_READ}, \
    {ATTRIB_FLAG_VALUE_INCL, {U16(GATT_UUID_CHARACTERISTIC), GATT_CHAR_PROP_WRITE | GATT_CHAR_PROP_WRITE_NO_RSP}, 1, NULL, GATT_PERM_READ}, \
    {ATTRIB_FLAG_VALUE_APPL | ATTRIB_FLAG_UUID_128BIT, {write}, 0, NULL, GATT_PERM_WRITE}, \
    {ATTRIB_FLAG_VALUE_INCL, {U16(GATT_UUID_CHARACTERISTIC), GATT_CHAR_PROP_NOTIFY}, 1, NULL, GATT_PERM_READ}, \
    {ATTRIB_FLAG_VALUE_APPL | ATTRIB_FLAG_UUID_128BIT, {notify}, 0, NULL, GATT_PERM_NONE}, \
    {ATTRIB_FLAG_VALUE_INCL | ATTRIB_FLAG_CCCD_APPL, {U16(GATT_UUID_CHAR_CLIENT_CONFIG), 0, 0}, 2, NULL, GATT_PERM_READ | GATT_PERM_WRITE}
#define TEXT(uuid, text) \
    {ATTRIB_FLAG_VALUE_INCL, {U16(GATT_UUID_CHARACTERISTIC), GATT_CHAR_PROP_READ}, 1, NULL, GATT_PERM_READ}, \
    {ATTRIB_FLAG_VOID, {U16(uuid)}, sizeof text - 1, (void *)text, GATT_PERM_READ}

enum { ATTR_WRITE = 2, ATTR_NOTIFY = 4 };
static const char version[] = "RT09_NF_rescue_1", hardware[] = "RT09_V3.1";
static const uint8_t uuid_command[16] = {UUID_1(0xf0)}, uuid_update[16] = {UUID_2(0x28)};
static const T_ATTRIB_APPL command_table[] = {SERVICE(uuid_command, UUID_1C(0x02), UUID_1C(0x03))};
static const T_ATTRIB_APPL update_table[] = {SERVICE(uuid_update, UUID_2(0x2a), UUID_2(0x29))};
static const T_ATTRIB_APPL info_table[] =
{
    {ATTRIB_FLAG_VALUE_INCL | ATTRIB_FLAG_LE, {U16(GATT_UUID_PRIMARY_SERVICE), U16(0x180A)}, 2, NULL, GATT_PERM_READ},
    TEXT(0x2A26, version),
    TEXT(0x2A27, hardware),
};
static uint8_t adv_data[] = {2, GAP_ADTYPE_FLAGS, GAP_ADTYPE_FLAGS_GENERAL | GAP_ADTYPE_FLAGS_BREDR_NOT_SUPPORTED,
                             13, GAP_ADTYPE_LOCAL_NAME_COMPLETE, 'C', 'i', 'r', 'c', 'a', ' ', 'r', 'e', 's', 'c', 'u', 'e'};
uint8_t rescue_why;
static T_SERVER_ID command_id, update_id, info_id;
static uint8_t phone;                                   /* its connection */
static uint64_t last_write;                             /* set by the stack's task: may be later than the app task's `now` */
static void *event_queue, *io_queue, *app_task;
static uint8_t percent, charging;                       /* command 03's answer: only the app task uses the bus */

static void send_update(uint8_t *answer, uint16_t len) { server_send_data(phone, update_id, ATTR_NOTIFY, answer, len, GATT_PDU_TYPE_NOTIFICATION); }

static T_APP_RESULT on_write(uint8_t conn, T_SERVER_ID id, uint16_t attr, T_WRITE_TYPE type, uint16_t len, uint8_t *data,
                             P_FUN_WRITE_IND_POST_PROC *post)
{
    if (attr != ATTR_WRITE) { return APP_RESULT_ATTR_NOT_FOUND; }
    phone = conn;
    if (id == update_id) { update_receive(data, len, send_update); }
    else if (len == 16 && data[0] == 3)
    {
        uint8_t a[16] = {3, percent, charging};
        a[15] = a[0] + a[1] + a[2];
        server_send_data(conn, id, ATTR_NOTIFY, a, sizeof a, GATT_PDU_TYPE_NOTIFICATION);
    }
    last_write = os_sys_time_get();
    return APP_RESULT_SUCCESS;
}

static T_APP_RESULT on_read(uint8_t conn, T_SERVER_ID id, uint16_t attr, uint16_t offset, uint16_t *len, uint8_t **data)
{
    return APP_RESULT_ATTR_NOT_FOUND;
}
static void on_cccd(uint8_t conn, T_SERVER_ID id, uint16_t attr, uint16_t bits) {}
static T_APP_RESULT on_server(T_SERVER_ID id, void *data) { return APP_RESULT_SUCCESS; }
static T_APP_RESULT on_gap(uint8_t type, void *data) { return APP_RESULT_SUCCESS; }

/* On every turn of the app task: a start that failed is tried again. */
static void advertise(void)
{
    T_GAP_DEV_STATE s;
    if (le_get_gap_param(GAP_PARAM_DEV_STATE, &s) == GAP_CAUSE_SUCCESS
        && (s.gap_init_state != GAP_INIT_STATE_STACK_READY || s.gap_adv_state != GAP_ADV_STATE_IDLE)) { return; }
    le_adv_start();
}

static void on_bt_status(T_IO_MSG *io)
{
    T_LE_GAP_MSG msg;
    memcpy(&msg, &io->u.param, sizeof io->u.param);
    if (io->subtype == GAP_MSG_LE_CONN_STATE_CHANGE
        && msg.msg_data.gap_conn_state_change.new_state == GAP_CONN_STATE_DISCONNECTED) { update_reset(); }
}

static void power_look(void)
{
    charger_setup();
    percent = battery_percent();
    charging = charger_charging();
}

/* The window is over: the log says so, then the selector starts main.  A full or spoilt log is emptied here, keeping "was healthy".
   One that stays full or spoilt cannot start main: the rescue stays, until SILENT_MS brings the next try. */
static void end_window(void)
{
    int n = log_used();
    uint32_t word = LOG_SERVED;
    if (n == LOG_WORDS || !log_sound(n))
    {
        if (log_confirmed()) { word = 0x00FF0000; }
        if (!log_empty() || (n = log_used()) == LOG_WORDS || !log_sound(n)) { rescue_why = RESCUE_STAY; return; }
    }
    flash_auto_write_locked(LOG_BASE + 4 * n, word);
    WDG_SystemReset(RESET_ALL, SW_RESET_APP_START);
}

static void app(void *arg)
{
    uint8_t event;
    T_IO_MSG io;
    uint64_t now, charger_at = 0, alone = 0;            /* alone: last seen without a phone */

    os_msg_queue_create(&io_queue, 32, sizeof(T_IO_MSG));
    os_msg_queue_create(&event_queue, 64, sizeof(uint8_t));
    gap_start_bt_stack(event_queue, io_queue, 32);
    power_look();
    for (;;)
    {
        WDG_Restart();
        now = os_sys_time_get();
        if (rescue_why == RESCUE_WINDOW && now >= last_write + WINDOW_MS) { end_window(); }
        if (now >= last_write + SILENT_MS) { WDG_SystemReset(RESET_ALL, SW_RESET_APP_START); }          /* the selector comes back here */
        if (!le_get_active_link_num()) { alone = now; advertise(); }
        else if (now >= (alone > last_write ? alone : last_write) + IDLE_MS) { le_disconnect(0); alone = now; }        /* the only link */
        if (now - charger_at >= 10000) { power_look(); charger_at = now; }
        if (!os_msg_recv(event_queue, &event, 2000)) { continue; }
        if (event != EVENT_IO_TO_APP) { gap_handle_msg(event); }
        else if (os_msg_recv(io_queue, &io, 0) && io.type == IO_MSG_TYPE_BT_STATUS) { on_bt_status(&io); }
    }
}

int main(void)
{
    static const T_FUN_GATT_SERVICE_CBS callbacks = {on_read, on_write, on_cccd};
    uint16_t interval = 1600;                           /* x 0.625 ms: 1 s */

    charger_setup();                                    /* first: whatever goes wrong below, the cell charges */
    le_gap_init(1);
    gap_lib_init();
    le_adv_set_param(GAP_PARAM_ADV_INTERVAL_MIN, sizeof interval, &interval);
    le_adv_set_param(GAP_PARAM_ADV_INTERVAL_MAX, sizeof interval, &interval);
    le_adv_set_param(GAP_PARAM_ADV_DATA, sizeof adv_data, adv_data);
    le_register_app_cb(on_gap);
    server_init(3);
    server_add_service(&command_id, (uint8_t *)command_table, sizeof command_table, callbacks);
    server_add_service(&update_id, (uint8_t *)update_table, sizeof update_table, callbacks);
    server_add_service(&info_id, (uint8_t *)info_table, sizeof info_table, callbacks);
    server_register_app_cb(on_server);
    os_task_create(&app_task, "app", app, NULL, 2048, 1);
    return 0;
}
