/* What SystemInit writes into the ROM's settings.  Everything not named here stays off or at the ROM's default. */
#pragma once
#include "rtl876x_wdg.h"
#define FLASH_BLOCK_PROTECT_ENABLE    0
#define AFTER_TOGGLE_CS_DELAY         6
#define SWD_PINMUX_ENABLE             1
#define ROM_WATCH_DOG_ENABLE          1             /* the ROM starts it right after SystemInit; main.c feeds it */
#define ROM_WATCH_DOG_MODE            RESET_ALL
#define ROM_WATCH_DOG_CFG_DIV_FACTOR  31            /* 32768 Hz / 32 */
#define ROM_WATCH_DOG_CFG_CNT_LIMIT   15            /* 4095 counts: 4 s */
/* Realtek's own update mode, not in this image: the fields are written all the same */
#define OTA_TIMEOUT_TOTAL             240
#define OTA_TIMEOUT_WAIT4_CONN        60
#define OTA_TIMEOUT_WAIT4_IMAGE_TRANS 200
#define OTA_TIMEOUT_CTITTV            0xFF
