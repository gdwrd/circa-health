/* RAM split (docs/newfw/NF1-toolchain.md section 4).  Fixed below 0x207C00: ROM, ROM patch, upper stack. */
#pragma once
#include "flash_map.h"
#define APP_BANK             0
#define FEATURE_ENCRYPTION   0
#define APP_GLOBAL_ADDR      0x00207C00
#define APP_GLOBAL_SIZE      (8 * 1024)
#define HEAP_DATA_ON_SIZE    (57 * 1024 - APP_GLOBAL_SIZE)      /* up to 0x216000 */
#define SHARE_CACHE_RAM_SIZE 0
