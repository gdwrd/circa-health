/* Hello: the smallest firmware that boots on the R09's chip, advertises and answers a phone.  For the emulator only:
   it has no updater, so a ring that got it could never be changed again.

   Service c0de0001-7a1f-4b52-9d36-5e0f8a21c47b: write a command to ...0002, the answer comes as a notification on ...0003.
     01 <up to 16 bytes>   -> 01 <version major> <minor> <the bytes back>
     02                    -> 02 <free data heap> <free buffer heap> <uptime, ms>, each uint32 little-endian

   Built with -DMAIN it is the main image the rescue is tested with (main_stub.bin): linked at MAIN_BASE, watchdog fed by
   start_feed(), and the same service also takes
     03 healthy    04 go to rescue    05 phone answered
   The word after its header is a switch for the tests, patched in the file: what goes wrong 2 s after the start (enum below).  */
#include <string.h>
#include <app_msg.h>
#include <gap.h>
#include <gap_adv.h>
#include <gap_conn_le.h>
#include <gap_msg.h>
#include <os_mem.h>
#include <os_msg.h>
#include <os_sched.h>
#include <os_task.h>
#include <profile_server.h>
#include <rtl876x_wdg.h>
#ifdef MAIN
#include <rtl876x.h>
#include "startlog.h"
#endif

#define VERSION_HI 0
#define VERSION_LO 1
#define UUID(n) 0x7b, 0xc4, 0x21, 0x8a, 0x0f, 0x5e, 0x36, 0x9d, 0x52, 0x4b, 0x1f, 0x7a, n, 0x00, 0xde, 0xc0
#define U16(v) LO_WORD(v), HI_WORD(v)

enum { ATTR_COMMAND = 2, ATTR_ANSWER = 4 };         /* places in the table below */
static const uint8_t service[16] = {UUID(1)};
static const T_ATTRIB_APPL table[] =
{
    {ATTRIB_FLAG_VOID | ATTRIB_FLAG_LE, {U16(GATT_UUID_PRIMARY_SERVICE)}, sizeof service, (void *)service, GATT_PERM_READ},
    {ATTRIB_FLAG_VALUE_INCL, {U16(GATT_UUID_CHARACTERISTIC), GATT_CHAR_PROP_WRITE | GATT_CHAR_PROP_WRITE_NO_RSP}, 1, NULL, GATT_PERM_READ},
    {ATTRIB_FLAG_VALUE_APPL | ATTRIB_FLAG_UUID_128BIT, {UUID(2)}, 0, NULL, GATT_PERM_WRITE},
    {ATTRIB_FLAG_VALUE_INCL, {U16(GATT_UUID_CHARACTERISTIC), GATT_CHAR_PROP_NOTIFY}, 1, NULL, GATT_PERM_READ},
    {ATTRIB_FLAG_VALUE_APPL | ATTRIB_FLAG_UUID_128BIT, {UUID(3)}, 0, NULL, GATT_PERM_NONE},
    {ATTRIB_FLAG_VALUE_INCL | ATTRIB_FLAG_CCCD_APPL, {U16(GATT_UUID_CHAR_CLIENT_CONFIG), 0, 0}, 2, NULL, GATT_PERM_READ | GATT_PERM_WRITE},
};
static uint8_t adv_data[] = {2, GAP_ADTYPE_FLAGS, GAP_ADTYPE_FLAGS_GENERAL | GAP_ADTYPE_FLAGS_BREDR_NOT_SUPPORTED,
                             8, GAP_ADTYPE_LOCAL_NAME_COMPLETE, 'f', 'w', '-', 'd', 'e', 'm', 'o'};
#ifdef MAIN
void vAssertHandler(void);                             /* ROM */
enum { FINE, TASK_FAULT, IRQ_FAULT, HANG, ASSERT, SILENT, NO_HEAP };
__attribute__((section(".main.first"), used)) const volatile uint32_t trouble = FINE;

void Timer2_Handler(void) { *(volatile uint32_t *)0x10000000 = 0; }        /* raised by hand */

/* A long loop: the emulator calls back at every jump. */
__attribute__((naked, noinline)) static void hang(void) { __asm volatile("cpsid i\n1: .rept 400\n nop\n .endr\n b 1b"); }

static void misbehave(void)
{
    switch (trouble)
    {
    case TASK_FAULT: *(volatile uint32_t *)0x10000000 = 0; break;
    case IRQ_FAULT: NVIC_EnableIRQ(Timer2_IRQn); NVIC_SetPendingIRQ(Timer2_IRQn); break;
    case HANG: hang(); break;
    case ASSERT: vAssertHandler(); break;
    case NO_HEAP: while (os_mem_alloc(RAM_TYPE_DATA_ON, 64)) {} while (os_mem_alloc(RAM_TYPE_BUFFER_ON, 16)) {} break;
    }
}
#define feed start_feed
#else
#define feed WDG_Restart
#endif
static T_SERVER_ID service_id;
static void *event_queue, *io_queue, *app_task;

static T_APP_RESULT on_write(uint8_t conn, T_SERVER_ID id, uint16_t attr, T_WRITE_TYPE type, uint16_t len, uint8_t *data,
                             P_FUN_WRITE_IND_POST_PROC *post)
{
    uint8_t answer[19] = {0};
    uint16_t n = 0;

    if (attr != ATTR_COMMAND) { return APP_RESULT_ATTR_NOT_FOUND; }
    if (len < 1 || len > 17) { return APP_RESULT_INVALID_VALUE_SIZE; }
    answer[0] = data[0];
    if (data[0] == 1)
    {
        answer[1] = VERSION_HI;
        answer[2] = VERSION_LO;
        memcpy(answer + 3, data + 1, len - 1);
        n = len + 2;
    }
    else if (data[0] == 2)
    {
        uint32_t v[3] = {os_mem_peek(RAM_TYPE_DATA_ON), os_mem_peek(RAM_TYPE_BUFFER_ON), (uint32_t)os_sys_time_get()};
        memcpy(answer + 1, v, sizeof v);
        n = 1 + sizeof v;
    }
#ifdef MAIN
    else if (data[0] == 3) { start_healthy(); n = 1; }
    else if (data[0] == 4) { start_go_to_rescue(); }
    else if (data[0] == 5) { start_phone_answered(); n = 1; }
#endif
    else { return APP_RESULT_APP_ERR; }
    server_send_data(conn, id, ATTR_ANSWER, answer, n, GATT_PDU_TYPE_NOTIFICATION);
    return APP_RESULT_SUCCESS;
}

static T_APP_RESULT on_read(uint8_t conn, T_SERVER_ID id, uint16_t attr, uint16_t offset, uint16_t *len, uint8_t **data)
{
    return APP_RESULT_ATTR_NOT_FOUND;
}
static void on_cccd(uint8_t conn, T_SERVER_ID id, uint16_t attr, uint16_t bits) {}
static T_APP_RESULT on_server(T_SERVER_ID id, void *data) { return APP_RESULT_SUCCESS; }
static T_APP_RESULT on_gap(uint8_t type, void *data) { return APP_RESULT_SUCCESS; }

static void advertise(void)
{
#ifdef MAIN
    if (trouble == SILENT) { return; }
#endif
    le_adv_start();
}

static void on_bt_status(T_IO_MSG *io)
{
    T_LE_GAP_MSG msg;
    memcpy(&msg, &io->u.param, sizeof io->u.param);
    if (io->subtype == GAP_MSG_LE_DEV_STATE_CHANGE)     /* sent on every change: advertising goes on whenever it is off and no phone is there */
    {
        T_GAP_DEV_STATE s = msg.msg_data.gap_dev_state_change.new_state;
        if (s.gap_init_state == GAP_INIT_STATE_STACK_READY && s.gap_adv_state == GAP_ADV_STATE_IDLE
            && s.gap_conn_state == GAP_CONN_DEV_STATE_IDLE) { advertise(); }
    }
    else if (io->subtype == GAP_MSG_LE_CONN_STATE_CHANGE
             && msg.msg_data.gap_conn_state_change.new_state == GAP_CONN_STATE_DISCONNECTED) { advertise(); }
}

static void app(void *arg)
{
    uint8_t event;
    T_IO_MSG io;

    os_msg_queue_create(&io_queue, 32, sizeof(T_IO_MSG));
    os_msg_queue_create(&event_queue, 64, sizeof(uint8_t));
    gap_start_bt_stack(event_queue, io_queue, 32);
    for (;;)
    {
        feed();                                         /* here only: a stuck app task resets the chip after 4 s */
#ifdef MAIN
        if (os_sys_time_get() > 2000) { misbehave(); }
#endif
        if (!os_msg_recv(event_queue, &event, 2000)) { continue; }
        if (event != EVENT_IO_TO_APP) { gap_handle_msg(event); }
        else if (os_msg_recv(io_queue, &io, 0) && io.type == IO_MSG_TYPE_BT_STATUS) { on_bt_status(&io); }
    }
}

int main(void)
{
    uint16_t interval = 1600;                           /* x 0.625 ms: 1 s */

    le_gap_init(1);
    gap_lib_init();
    le_adv_set_param(GAP_PARAM_ADV_INTERVAL_MIN, sizeof interval, &interval);
    le_adv_set_param(GAP_PARAM_ADV_INTERVAL_MAX, sizeof interval, &interval);
    le_adv_set_param(GAP_PARAM_ADV_DATA, sizeof adv_data, adv_data);
    le_register_app_cb(on_gap);
    server_init(1);
    server_add_service(&service_id, (uint8_t *)table, sizeof table, (T_FUN_GATT_SERVICE_CBS){on_read, on_write, on_cccd});
    server_register_app_cb(on_server);
    os_task_create(&app_task, "app", app, NULL, 2048, 1);
    return 0;                                           /* common_main starts the scheduler */
}
