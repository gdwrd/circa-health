/* The R09's app slot, from its image table at 0x802000, and how our images share it (docs/newfw/RESCUE.md).
   Everything else in flash is the ring's and stays. */
#pragma once
#define SLOT_BASE   0x00826000                          /* the ROM starts the image here: selector + rescue */
#define RESCUE_SIZE 0x0000A000
#define MAIN_BASE   0x00830000
#define MAIN_SIZE   0x00019000
#define LOG_BASE    0x00849000                          /* start log, one sector */
#define STAGE_BASE  0x0084E000                          /* received files; the ROM installs a ready slot image from here */
#define SLOT_SIZE   0x00024000                          /* and of the staging area */
#define SECTOR      0x1000
/* First word of a main image.  A main in the staging area must look "not ready" (bit 7 of byte 2) and "obsolete" (bit 0 of
   byte 3) to the ROM: it reads an image id from any other header there and stores its verdict at an address made from it. */
#define MAIN_MAGIC  0x00804D43
#define BOARD       0x39305452                          /* "RT09" */

#if defined(MAIN)
#define BANK0_APP_ADDR MAIN_BASE
#define BANK0_APP_SIZE MAIN_SIZE
#elif defined(RESCUE)
#define BANK0_APP_ADDR SLOT_BASE
#define BANK0_APP_SIZE RESCUE_SIZE
#else
#define BANK0_APP_ADDR SLOT_BASE
#define BANK0_APP_SIZE SLOT_SIZE
#endif
