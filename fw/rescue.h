#pragma once
#include <stdint.h>
enum { RESCUE_STAY = 1, RESCUE_WINDOW };                /* until an update; or 60 s, then main */
extern uint8_t rescue_why;

/* charger.c: the ring's own chips, by register (docs/newfw/NF2-hardware.md) */
void charger_setup(void);                               /* safe to repeat: writes only what differs */
int charger_charging(void);
int battery_percent(void);

/* update.c: stock's update protocol */
void update_receive(const uint8_t *data, uint16_t len, void (*send)(uint8_t *answer, uint16_t len));
void update_reset(void);                                /* the phone left: a half packet is dropped */
