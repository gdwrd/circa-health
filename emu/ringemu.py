"""Runs the Colmi RY02 app image (Realtek RTL8762E), with the chip's ROM where it can.

Without firmware/rom_rtl8762.bin (or with RINGEMU_NO_ROM=1) the ROM never executes: every ROM function the app
calls is replaced by a Python stand-in looked up by name in the SDK symbol table.  With the dump, the functions in
ROM_REAL (heap, libc helpers, reset and fault paths) run from it; Bluetooth, flash, logging and the hardware stay
stand-ins (see README).  The kernel is a Python model unless RINGEMU_KERNEL=real (ROM needed): then the ROM's
FreeRTOS runs on a Cortex-M0+ exception layer (SysTick, PendSV, NVIC) with time from executed instructions.  With
RINGEMU_STACK=real (real kernel + firmware/flash_ring.bin) the ring's Bluetooth upper stack runs too, down to the ROM's
hci_if API, below which a Python controller and phone answer.
Every peripheral register access is logged.  Sensors, the phone and interrupts are faked.

  python ringemu.py --ms 5000                      boot only
  python ringemu.py --ms 9000 --pin 3000:22        accelerometer interrupt at 3 s: motion sampling starts
  python ringemu.py --ms 34000 --cmd 3000:6901     phone starts real-time heart rate at 3 s
  python ringemu.py --ms 6000 --pin 3000:13        charger interrupt at 3 s
  python ringemu.py --ms 16000 --ota 3000:firmware/RY02_3.00.33_fullaccel.bin --pin 11000:22 --cmd 11500:a104
                                                   phone installs the patched firmware, then streams motion
  python ringemu.py --image FILE ...               boot another update file directly
  python ringemu.py --image firmware/RT09_3.10.22_260420/RT09_3.10.22_260420.bin --cmd 3000:03 --cmd 3500:v2:bc2501003e8102
                                                   the R09's image (load address from its header); a V2 "big data" read
  python ringemu.py --image <R09 image> --charging --charged --battery 4150     R09: on the charger, charge done, a 4.15 V cell
  python ringemu.py --image <R09 image> --flash FILE --save-flash FILE2          start from a whole-flash dump; write one at the end
An R09 image starts from firmware/flash_r09.bin by itself when that file is there (Emu.flash_load).
Add --quiet-mem to hide raw register lines, --trace trace.js to record the run for viewer.html.
"""
import argparse, bisect, collections, csv, hashlib, itertools, json, math, os, random, re, struct, sys
from pathlib import Path
from unicorn import Uc, UcError, UC_ARCH_ARM, UC_MODE_THUMB, UC_HOOK_CODE, UC_HOOK_BLOCK, UC_HOOK_INTR, \
    UC_HOOK_MEM_READ, UC_HOOK_MEM_WRITE, UC_MEM_WRITE, UC_PROT_READ, UC_PROT_EXEC
from unicorn.arm_const import *

HERE = Path(__file__).parent
IMAGE = HERE / "firmware" / "RY02_3.00.33_250117.bin"
SDK = HERE / "sdk-ref" / "8762e"

APP_BASE, OTA_HDR = 0x824000, 0x50          # app image sits after a 0x50-byte OTA wrapper
APP_SLOT, APP_SLOT_RT09 = (APP_BASE, 0x25000), (0x826000, 0x24000)      # address and size of the app in each ring's image table
IMG_TABLE, APP_ENTRY = 0x802000, 0x8021A8   # the image table (its own header has image id 0x2790) and the app's entry in it
ROM_UUID = bytes.fromhex("f94c6b7e11c5eb118282f74a0c0cef5b")            # in every image for this ROM (ROM 0x8CC4)
# Why the ROM refuses an image: the codes its checks (0x8A82, 0x8A5C, 0x49E2) leave in RAM 0x200060 + image id - 0x2790
REFUSED = {0x11: "ic_type is not 0x0C", 0x12: "the image table's header is damaged", 0x13: "it is marked not ready", 0x14: "wrong image id",
           0x15: "it is for another ROM (UUID)", 0x16: "the integrity check its ctrl_flag asks for fails", 0x19: "it is larger than its slot"}
HDR_SIZE = 0x400                            # Realtek image header in front of the code
OTA_TMP, OTA_TMP_SIZE = 0x84D000, 0x25000   # where the firmware itself stages an update (seen in its flash writes); size is a guess
# The R09 image: 0x84E000 is a constant in its update handler (0x82E286; seen in its flash writes).  Size: the handler
# refuses a file over 0x24050 bytes (0x82E1C8), so the image may end at 0x872000, where its history area starts.
# The R09's config block names the same address and size as its temp bank (firmware/flash_r09.bin, read 2026-12-21).
OTA_TMP_RT09, OTA_TMP_SIZE_RT09 = 0x84E000, 0x24000
APP_GLOBALS = 0x207C00                      # below this, RAM belongs to the ROM
HEAP, HEAP_END = 0x220000, 0x240000         # our own heap, outside the chip's real 88K of RAM
EXIT = 0xFFFF0                              # fake return address: "this call chain is done"
DELAY_US, DELAY_MS = 0xFFF00, 0xFFF10       # fake ROM addresses for RAM function pointers
ROM_HARDFAULT = 0xFFF20                     # fake ROM HardFault handler, in RAM vector slot 3 (0x20000C) from boot
CALL_RET = 0xFFF30                          # fake return address of Emu.call
RAM_END = 0x216000                          # the chip's 88 KB of RAM end here (SDK mem_config.h)
# The ROM dump (FW16b, untracked: Realtek's code).  Optional: without it everything below ROM_REAL is a stand-in.
ROM_FILE = None if os.environ.get("RINGEMU_NO_ROM") else HERE / "firmware" / "rom_rtl8762.bin"
BUF_RAM = 0x280000                          # the chip's buffer RAM; the ROM's second heap (type 1) is at 0x280790..0x284000
# ROM functions that run from the dump.  Everything they call that is not listed (kernel, logging, AON, watchdog,
# flash) is still a stand-in; unnamed ROM helpers reached from these run for real.
ROM_REAL = {"__aeabi_memcpy", "__aeabi_memcpy4", "__aeabi_memcpy8", "__rt_memcpy", "memcpy", "__aeabi_memset", "_memset_w",
            "_memset", "__aeabi_memclr", "__rt_memclr", "__aeabi_memclr4", "__aeabi_memclr8", "__rt_memclr_w", "memcmp",
            "strlen", "os_mem_alloc_intern", "os_mem_zalloc_intern", "os_mem_aligned_alloc_intern", "os_mem_free",
            "os_mem_aligned_free", "os_mem_peek", "pvPortMalloc", "pvPortMalloc_auto_type", "vPortFree",
            "xPortGetFreeHeapSize", "xPortGetMinimumEverFreeHeapSize", "update_ram_layout", "reset_reason_get",
            "WDG_SystemReset", "vAssertHandler", "check_header_valid", "get_active_bank_image_size_by_img_id",
            # the integrity check of an update: software CRC16 / SHA-256 over the staged image, no hardware engine
            "check_image_chksum", "dfu_process_crc", "dfu_process_sha256", "btxfcs", "SHA256_Init", "SHA256_Update",
            "SHA256_Final"}
# Kernel mode.  "model": tasks, queues, timers and delays are Python stand-ins (round robin, no preemption).
# "real" (needs the ROM): the ROM's FreeRTOS and its osif wrappers run, on the exception layer below (SysTick,
# PendSV, NVIC); the app's tasks run under the real scheduler.
KERNEL = os.environ.get("RINGEMU_KERNEL", "model")
KERNEL_ROM = ((0xE884, 0x115D2), (0x12C30, 0x14000))   # FreeRTOS lists..heap, osif; real in the real-kernel mode
# Bluetooth stack.  "model": SystemCall_Stack is a Python stand-in.  "real" (real kernel + the ring's flash dump): the
# upper stack image (0x80E000, UpperStackTask) runs from the dump; below it the ROM's hci_if API is the boundary and a
# Python controller and phone answer there (docs/FIRMWARE.md "Upper stack").
STACK = os.environ.get("RINGEMU_STACK", "model")
FLASH_FILE = None if os.environ.get("RINGEMU_NO_ROM") else HERE / "firmware" / "flash_ring.bin"   # personal logs inside: untracked
STACK_SPANS = ((0x802000, 0x400), (0x80E000, 0x14600))     # OTA header (image table), upper stack code + .data image
# The ROM patch (v1.0.191, the same on both rings), from the R09's dump: its RAM part (0x203800, 0x3510 bytes; encrypted in
# flash, so taken from the running ring's RAM) and its flash part (0x803000..0x80D000).  Personal data inside: untracked.
PATCH_RAM, PATCH_FLASH = (HERE / "firmware" / "dump_r09_20261221" / n for n in ("00200000.bin", "00803000.bin"))
# What the ROM's lower stack holds of the (data, buffer) heap, and what the upper stack does: the free heap in the R09's RAM
# dump (264, 3,680) against a run with the real upper stack, and that against one with the stand-in.
LOWER_HEAP, UPPER_HEAP = (8056, 6656), (5744, 4104)
HCI_IF = {0x177A4: "hci_if_open", 0x177CC: "hci_if_close", 0x17804: "hci_if_write", 0x178CC: "hci_if_rx_done",
          0x178FA: "hci_if_rx_done", 0x7A92: "ftl_load_intern", 0x79BE: "ftl_save_intern"}  # unnamed ROM entries the stack calls
LE_ACL_LEN, LE_ACL_BUFS = 251, 10   # the ROM lower stack's answer to LE Read Buffer Size (rombootprobe.py --hci)
# Command Complete parameters the ROM's lower stack returns (ROM default config, after the status byte) for the commands
# the upper stack sends before a link: recorded with rombootprobe.py --hci, checked by test_rom_lower_stack_answers_hci.
ROM_HCI = {0x1001: bytes.fromhex("0a0c000a5d006287"), 0x1003: bytes.fromhex("fffffffedbff7b87"),
           0x1002: bytes.fromhex("b3ffbb03c0feffff3fffe49ff30fa8fe07e783ff1c00000061f7ffff7f000000fec0f9ffffffffe7ff030000f801") + bytes(18),
           0x1005: bytes.fromhex("fd030000000000"), 0x2002: struct.pack("<HB", LE_ACL_LEN, LE_ACL_BUFS),
           0x2003: bytes.fromhex("fd7ffe030e000000"), 0x201C: bytes.fromhex("ffffffffff030000"), 0x200F: b"\x08",
           0x202A: b"\x08", 0x204B: bytes.fromhex("a600")}
CONN_MS = 49                        # how long the controller takes over a request that needs the phone
# A link: interval (1.25 ms units), events the ring may skip (slave latency), supervision timeout (10 ms units).  LINK: what Android starts with.
# LINK_RT09: what the R09's stack kept of the link the dump was read over (link control block in the dump's RAM), so the phone's answer to what
# stock asks for at a reconnection, (20..40, 4, 500): 45 ms, and with nothing to say an event every 225 ms.
LINK, LINK_RT09 = (39, 0, 2000), (36, 4, 500)
EVENT_PDUS = 6                      # packets a phone takes in one connection event each way, assumed
ROM_DATA = (0x42E6C, 0x2000E8, 0x10E0)      # the reset handler's .data copy (0x8D52): ROM source, RAM, length
ROM_BSS = (0x2011C8, 0x1F8C)                # and its .bss clear; it stops at the reset-reason word 0x203154
SCS = 0xE000E000                            # Cortex-M system control space: SysTick, NVIC, SCB
EXC_PAGE = 0xFFFFF000                       # mapped so that a branch to EXC_RETURN (0xFFFFFFF1/9/D) is caught
BT_STUB, BT_DONE = 0x23E000, 0xFFF40        # real-kernel mode: code of the Bluetooth-stack stand-in task; its "done" call
BOOT_NEXT = 0xFFF50                         # real-kernel mode: fake return address between the app's boot entries
# Flash timing with interrupts off (the ROM's flash lock): typical SPI NOR figures, not measured on this ring
FLASH_ERASE_MS, FLASH_PAGE_MS = 45, 0.7     # 4 KB sector erase; one 256-byte page program
# Endless loops in the ROM, where the chip waits for its watchdog: name -> address
ROM_SPINS = {"wdg_reset_spin": 0x12B08,     # end of WDG_SystemReset: watchdog armed with a tiny timeout, reset follows
             "assert_spin": 0x8D38,         # vAssertHandler with asserts on: interrupts off, waits forever
             "hardfault_spin": 0x4782}      # HardFault handler when its reset bit (0x2003C2 bit 1) is clear
WFI = b"\x30\xbf"
SPIN = b"\xfe\xe7"  # b . : in the HardFault handler (the patch's fault hook, FW16g) a hang until the watchdog
AON_LATCH = range(0x1C0, 0x1CC, 2)  # watchdog latch: pc >> 1 (lo, hi), lr (lo, hi), psr (lo, hi); read-only, survives a reset
AON_WDG_LATCH = range(0x1CC, 0x1D8, 2)      # the same for the AON watchdog
# The watchdog (0x40006000, one word: WDG_BITS of the SDK's rtl876x_wdg.h and the ROM's WDG_* 0x12958..0x129FA): 15:0 divider,
# 23:16 enable (A5 = on), 24 kick, 28:25 counter limit, 30:29 mode (0 interrupt, 1 reset all but AON, 2 core domain, 3 reset
# all), 31 timeout flag, write 1 clears.  Period (divider + 1) / 32000 * (2^(limit + 1) - 1) s, at most 2^12 - 1.  The clock is
# the ring's 0x2003C8; the formula is Realtek's (a demo for the next chip) and gives the SDK's "31: 4 s, 63: 8 s".
WDG_HZ, WDG_ON = 32000, 0xA5
# The ROM's setting (its .data: 0x200379 divider 31, 0x20037A limit 15, mode 3, bit 4 "start it" clear).  The ROM starts the
# watchdog after the app's entry, only if that set bit 4 (0x4122); the stock images' SystemInit does.  WDG_TIMEOUT_MS: that setting.
WDG_ROM, WDG_TIMEOUT_MS = bytes([0x1F, 0xCF]), 4095
AON_WDG_OFF = 0x2       # CRT after power-up: EN = 10b, off (assumed)
AON_WDG_HZ = 2300       # shortcut: the header says 1/450 Hz..1/2.3 kHz a count; the fast end is the one that catches a late feed.  Measure it on a ring before setting it tight
IDLE_LOOP = 0xF516      # end of the ROM idle task's endless loop (0xF4F2..0xF516): one pass of cleanup and idle hook is done
TICK_COUNT, NEXT_UNBLOCK = 0x20134C, 0x201368   # xTickCount; xNextTaskUnblockTime, the first tick that wakes a task
HEAP_WORDS = 0x2014D8   # xFreeBytesRemaining[2], xMinimumEverFreeBytesRemaining[2], xHeapTotalSize[2]; [0] data, [1] buffer
UNTIL, SLICE = 0xFFFFFFF0, 2_000_000
FOREVER = 0xFFFFFFFF
BLOCK = object()
CPU_HZ = 40_000_000  # assumption: timers run from the 40 MHz system clock
# The low-speed clock behind the RTC, the power manager's RTC and the deep-sleep times: 32,000 or 32,768 Hz, not measured on a
# ring.  Everything on the ring takes 32,000: the ROM's config (0x2003C8), its power manager (31.25 us a tick, 0x8F72), and stock,
# whose clock and minute (0x8279EE, 0x827A2C) divide by 32,000 or 32,768 as OTP bw_rf_low_clk_frac (0x2001EC) says: 1 on the ring.
LOW_HZ = 32000
RTC_REGS = {0x00: "CR0", 0x04: "INT_CLR", 0x08: "INT_SR", 0x0C: "PRESCALER", 0x10: "COMP0", 0x14: "COMP1",
            0x18: "COMP2", 0x1C: "COMP3", 0x38: "PRE_COMP", 0x3C: "BACKUP",
            0x40: "PM CR", 0x44: "PM COMP0", 0x48: "PM COMP1", 0x54: "PM STATUS", 0x5C: "PM CLR", 0x60: "PM SR2"}
# Deep sleep (DLPS).  The ROM's power manager with the ROM patch's hooks runs as it is (real kernel); the emulator does what
# the hardware does at its last wfi: DLPS_LOST is gone, the RAM, the pads, the AON registers and both RTCs stay.  Evidence: what
# the SDK's rtl876x_io_dlps.c saves and restores, what the ROM's way out sets up again (0xE210..0xE2F0), and the RTC it leaves alone.
DLPS_LOST = ((0x40000200, 0x200), (0x40001000, 0x24000), (0x40058000, 0x1000), (0x40080000, 0x1000), (SCS, 0x1000))
RESET_ENTRY = 0x4EFE        # the ROM's reset handler; with the DLPS bit (AON register 0 bit 1) set it goes to the pointer at 0x2000F8
PM_BT, BT_UNIT = 0xFFF60, 0x23E100      # check function and struct of the Bluetooth unit's stand-in in the power manager's table
# Reset values of the clock block (0x40000200..) the SDK's rtl876x.h gives; no timer, I2C, SPI, GPIO, ADC clock is on.  The ROM then sets
# ROM_CLOCKS (0x3E0A, at boot and after deep sleep).
CLOCKS = {0x208: 0xFF00, 0x20C: 0x15600120, 0x210: 0x34, 0x218: 0x0E000000, 0x220: 0x200, 0x230: 0x12D, 0x234: 0x10, 0x244: 3}
ROM_CLOCKS = 0xD0
# block -> its (register, bits) that must all be set for it to work: function and clock enable, RCC_PeriphClockCmd
GATES = {"TIM": ((0x210, 1 << 16), (0x230, 1 << 14)), "WDG": ((0x210, 1 << 16), (0x230, 1 << 6), (0x360, 1 << 8)),
         "I2C0": ((0x218, 1 << 16), (0x238, 1 << 0)), "I2C1": ((0x218, 1 << 17), (0x238, 1 << 2)),
         "SPI0": ((0x218, 1 << 8), (0x234, 1 << 16)), "SPI1": ((0x218, 1 << 9), (0x234, 1 << 18)),
         "UART0": ((0x218, 1 << 0), (0x234, 1 << 0)), "ADC": ((0x21C, 1 << 0), (0x238, 1 << 24)), "GPIO": ((0x21C, 1 << 8), (0x230, 1 << 24))}
# Pads: AON register of each pad, and the (register, bit) of its wake-up status (rtl876x_pinmux.c); None: the pad has none
PAD_REG = bytes.fromhex("e0e2e4e6e8a0a2a4eaeceef0f2808284c0c2c4c6c8caccce86888a8c8e909200a6a8aaacd09698")
PAD_WAKE = [(0xF4, i) for i in range(5)] + [(0xAE, i) for i in range(3)] + [(0xF4, i) for i in range(5, 10)] + [(0x9A, i) for i in range(3)] \
    + [(0xD2, i) for i in range(8)] + [(0x9A, i) for i in range(3, 10)] + [None] + [(0xAE, i) for i in range(3, 7)] + [(0xD2, 8), (0x9A, 11), (0x9A, 12)]
PAD_PULL, PAD_PULL_DOWN, PAD_WAKE_EN, PAD_WAKE_LOW, PAD_POWER, PAD_PINMUX, PAD_DEBOUNCE = 4, 8, 0x20, 0x40, 0x100, 0x200, 0x400
AON_W1C = {r: sum(1 << b for q, b in filter(None, PAD_WAKE) if q == r) for r in (0x9A, 0xAE, 0xD2, 0xF4)}     # write 1 clears
DWGPIO = 0x5A                   # pin function "GPIO"
CHARGER_PIN = 13                # open drain, low = active; the other lines rest low
pad_gpio = lambda pad: 13 if pad == 32 else pad - 4 if 33 <= pad <= 35 else pad - 26 if pad >= 36 else pad      # GPIO_GetNum
TIMER_VEC = {"TIM2": 20, "TIM3": 19, "TIM4": 48, "TIM5": 49}          # RAM vector table slots
SHARED_VEC = {48: 24, 49: 24}   # second-level slots -> their NVIC line (Timer4_5_IRQn 8); ROM 0x47E8 reads each timer's status
# chip-ID bits the firmware checks before it will use a device: (i2c address, register) -> bits always read as set
OTA_UUID = "de5bf728"                        # Colmi firmware-update service
ID_BITS = {(0x44, 0x00): 0x27, (0x07, 0x0A): 0xE0}
PPG, PPG_DC, PULSE_BPM = 0x44, 200_000, 75  # optical heart-rate sensor: fake light level and pulse rate
# found by trial: with queue entries this far apart the firmware reports the pulse rate that was fed in.
# The sensor's real queue format is not known, so this is a calibration, not a fact about the chip.
# (The format is known now: load_light.  The fake is left as it was; a replay uses the real one.)
PPG_STEP_MS = 17.24
# The R09's optical chip (Vcare VC30Fx, R09-optical.md; registers: NF2 2.2), interrupt on GPIO 29.  Its
# proximity byte is made up to fit the made-up factory span in Emu.__init__: 24 on a finger, 4 in the air.
VC30, VC30_PIN, VC30_PROX = 0x33, 29, {True: 0x1800, False: 0x0400}
VC30_REGS = [range(0x1A), range(0x40, 0x58)]        # what can be read beside the queue; the second also written.  No register map is public
LIGHT_DC = 26000                            # made up: light sample on a finger at stock's start setting (LED code 40, gain 9), inside its window
ACCEL, ACCEL_HZ, ACCEL_PIN = 0x19, 25, 22   # accelerometer: LIS2DW12 on the R09 (Lis2dw12), LIS3DH-style on the RY02 (accel_read; no dump
                                            # proves its part); the rate of a recording and of the RY02's fake; its INT1 on GPIO 22
# The I2C block is Synopsys' DW_apb_i2c (the SDK's rtl876x_i2c.h names it; registers rtl876x.h I2C_TypeDef).  Queue depths: that header's limits
# for the two thresholds.  I2C_EXTRA: clocks a bit takes beside the two SCL counts, so that stock's 0x34 + 0x45 at 40 MHz give the 300 kHz it asks for.
I2C_TX, I2C_RX, I2C_EXTRA = 24, 16, 12
I2C_BASE = {"I2C0": 0x40015000, "I2C1": 0x40015400}
I2C_PADS = ((0x14, 5), (0x15, 6))           # R09: P2_4 SCL, P2_5 SDA and their pin functions
RX_UNDER, RX_OVER, RX_FULL, TX_OVER, TX_EMPTY, TX_ABRT, STOP_DET, START_DET = (1 << b for b in (0, 1, 2, 3, 4, 6, 9, 10))     # IC_RAW_INTR_STAT
I2C_CLR = {0x40: ~0, 0x44: ~RX_UNDER, 0x48: ~RX_OVER, 0x4C: ~TX_OVER, 0x54: ~TX_ABRT, 0x60: ~STOP_DET, 0x64: ~START_DET}     # reading one clears it
GPIO_GROUP_VEC = {0: 46, 1: 45, 2: 43, 3: 42}                         # pin % 4 -> GPIO_GroupN slot
ADC_RAW = 0xA00     # arbitrary mid-scale reading; the battery voltage this maps to is not calibrated
ADC_RAW_RT09 = 0xC9E   # = BATTERY_MV through Emu.adc: the RT09 image answers 03 with 41 %, as the real ring did (testdata/r09/capture1.txt)
BATTERY_MV = 3771      # R09 image: the cell voltage that reads 41 % in the image's table (0x844E98: 3150 mV 0 % .. 4080 mV 100 %)
# The R09's charger, MPS MP2662 (R09-hardware.md 3.4; datasheet rev 1.01): reset values of registers 00..0A.  08 is
# read-only status: bits 6..5 revision 10, 4..3 charge state (00 none, 01 pre-charge, 10 charge, 11 done), bit 1 power good.
MP2662, MP2662_REGS = 0x07, bytes.fromhex("9fac0f91a33ac0394000e0")
I2C_RT09 = {MP2662, 0x19, 0x33}     # every part on the R09's bus (R09-hardware.md 3.5: no STK8321 at 0x1F, no 0x20, no touch part)
# A whole R09 flash, 0x800000..0x880000 (python ringprobe.py dump 0x800000 0x80000 firmware/flash_r09.bin; personal
# data inside: untracked).  When it is there an Emu on an R09 image starts from it (Emu.flash_load).
FLASH_R09 = HERE / "firmware" / "flash_r09.bin"
FLASH_ALIAS = 0x01000000    # the ROM's flash code works on 0x01800000.., the uncached mapping of the same flash (flash_get_bank_addr 0x80B8)
# The ROM's default flash layout (its .data, OTP struct 0x200164 + 0x280), 16 words: OTA bank 0 addr, size; bank 1 addr,
# size; FTL addr, size; update temp area addr, size; ...  Items of the config block at 0x801400 replace it on a ring.
LAYOUT_ROM = (0x802000, 0x53000, 0x855000, 0, 0x855000, 0x4000, 0x859000, 0x27000, 0, 0, 0, 0, 0, 0x800000, 0x801000, 0)
# What the R09's config block names (eight 4-byte items at 0x280..0x29C in firmware/flash_r09.bin, read 2026-12-21; the
# values guessed before that dump were the same).  The image table at 0x802000 gives the app 0x826000..0x84A000.
LAYOUT_RT09 = (0x802000, 0x48000, 0x84A000, 0, 0x84A000, 0x4000, 0x84E000, 0x24000)
FTL_ROM = ("ftl_init", "ftl_load", "ftl_save", "crc8EtsGen", "flash_get_bit", "flash_set_bit")   # run from the ROM over a flash dump
REGS = [UC_ARM_REG_R0, UC_ARM_REG_R1, UC_ARM_REG_R2, UC_ARM_REG_R3, UC_ARM_REG_R4, UC_ARM_REG_R5,
        UC_ARM_REG_R6, UC_ARM_REG_R7, UC_ARM_REG_R8, UC_ARM_REG_R9, UC_ARM_REG_R10, UC_ARM_REG_R11,
        UC_ARM_REG_R12, UC_ARM_REG_SP, UC_ARM_REG_LR, UC_ARM_REG_PC]
QUIET = {"__aeabi_memcpy", "__aeabi_memcpy4", "__aeabi_memclr", "__aeabi_memclr4", "__aeabi_memset",
         "memcmp", "strlen", "os_mutex_take", "os_mutex_give", "trace_string", "trace_bdaddr",
         "os_mem_alloc_intern", "os_mem_zalloc_intern", "os_mem_free", "log_buffer", "log_direct",
         "platform_delay_us", "WDG_Restart", "btaon_fast_read_safe", "btaon_fast_write_safe", "btaon_fast_write",
         "vTaskSuspendAll", "xTaskResumeAll", "btaon_fast_read_safe_8b", "btaon_fast_write_8b", "btaon_fast_write_safe_8b",
         "btaon_fast_read", "btaon_fast_read_8b", "bt_pm_check", "log_pm_check", "LogUartDMAIdleHook", "flash_get_flash_exist",
         "os_timer_next_timeout_value_get", "os_sched_suspend", "os_sched_resume", "os_timer_pendcall", "os_sys_tick_increase",
         "os_task_dlps_return_idle_task", "PPB_Init_DLPS_Restore", "radio_restore", "LOGUARTDriverInit", "LogUartDMAInit", "os_systick_handler",
         "bt_done", "boot_next", "log_snoop", "trace_binary", "hci_if_write", "hci_if_rx_done"}
# guess: SDK default flash map; this ring's real map is unknown apart from the app address.  Used for the R09 image
# too: it asks only for bank 7, which has no answer here.
FLASH_BANKS = {0: (0x801000, 0x1000), 1: (0x802000, 0x55000), 3: (0x85B000, 0x25000), 6: (0x857000, 0x4000)}
# What runs although nothing models it, so that the stock images run as before; anything else stops the run (NotModelled).
# ROM functions that do nothing and return 0:
RETURNS_0 = {
    "update_ram_layout": "without the ROM dump: the heap is a Python one of its own",
    "reset_reason_get": "without the ROM dump: 0 = a cold start, after every reset",
    "LOGUARTDriverInit": "log UART: the log calls are shown instead",
    "LogUartDMAIdleHook": "log UART: nothing is ever waiting to be sent",
    "log_snoop": "logging of Bluetooth packets",
    "trace_binary": "logging",
    "DumpRawMemory": "logging of memory before a reset the image asks for",
    "dump_raw_memory_all": "logging of memory before a ROM assert hangs",
    "setlocale": "C library start-up, result unused",
    "exit": "C library start-up, never reached: main starts the scheduler",
    "check_hci_mode_flag": "0 = normal start, not Realtek's download mode",
    "flash_get_flash_exist": "0 = the ROM's code copies from flash with the CPU and does no flash power-down",
    "flash_set_block_protect_locked": "write protection of the flash chip is not modelled",
    "flash_sw_protect_unlock_by_addr_locked": "write protection of the flash chip is not modelled",
    "platform_pm_register_callback_func": "modelled kernel: no deep sleep, the chip stays awake (the real kernel runs the ROM's)",
    "platform_pm_set_power_mode": "the same",
    "btmac_pm_set_power_mode": "the same",
    "ftl_init": "without a flash dump: settings live in a Python dict",
    "ftl_ioctl": "the same",
    "os_sched_is_start": "modelled kernel: asked by the ROM's FTL code; 0 = it takes no mutex, and nothing preempts it there",
    "RamVectorTableInit": "modelled kernel: interrupts are Python calls",
    "PPB_Init_DLPS_Restore": "deep sleep: sets the log UART up again",
    "LogUartDMAInit": "the same",
    "radio_restore": "deep sleep: sets the radio up again, below the emulator's Bluetooth boundary",
}
# Register blocks that are plain memory (a write is kept, a read returns it), as (first, end): reason
IO_MEMORY = {
    (0x40000000, 0x40000008): "deep sleep: the ROM patch's supply settings; the random number generator's start (0x12BDC)",
    (0x40000014, 0x40000018): "clock select written on the way to the RTC port",
    (0x4000001C, 0x40000020): "deep sleep: the ROM's power-off bit",
    (0x40000028, 0x4000002C): "deep sleep: the ROM patch's supply settings",
    (0x40000100, 0x40000164): "both RTCs, modelled (rtc_write, pm_rtc)",
    (0x40000200, 0x40000280): "clock gates, modelled (GATES); the rest is kept",
    (0x40000280, 0x40000300): "pin functions",
    (0x40000344, 0x40000348): "GPIO: its level-sync register (rtl876x_io_dlps.c)",
    (0x4000035C, 0x40000364): "clock dividers of the timers and the ADC",
    (0x40006004, 0x40006024): "the vendor block's interrupt enables",
    (0x40012000, 0x40013000): "data UART: only the SDK's deep-sleep callbacks touch it, to save its settings; nothing is connected",
    (0x40006200, 0x40006204): "start of the random number generator after deep sleep; platform_random is a stand-in",
    (0x40058000, 0x40058004): "deep sleep: two bits the ROM sets on the way out (0xE210)",
    (0x40058F00, 0x40058F04): "calibration of the low-speed oscillator (on_mmio: done)",
    (0x40058F08, 0x40058F28): "deep sleep: the ROM's supply settings for each power mode (0x3D40)",
    (0x40058F28, 0x40058F2C): "the ROM patch's entry sets the security block up once",
    (0x40080000, 0x40080134): "flash controller, set up by the ROM patch's entry: flash reads and writes are modelled above it",
}
# Blocks nothing here starts: the SDK's deep-sleep callbacks (rtl876x_io_dlps.c) save and restore them all the same.  They read 0; a
# write of anything else raises NotModelled.
IO_OFF = ((0x40000364, 0x40000388), (0x40008000, 0x40008150))      # enhanced timers
SCRATCH = 0x23C000      # from here to HEAP_END: the Bluetooth stand-in's code, Emu.call's stack, the tests' own code


# The power meter's coefficients (Emu.power): name -> (value, low, high, unit, source).  Every current it knows is here.  "NF3", "NF2": docs/newfw,
# with the datasheet pages.  Nothing was measured on a ring: a band is the datasheet's spread where it has one, else how wrong the guess may be.
POWER = {
    "dlps": (3.9, 3.0, 6.0, "uA", "datasheet: RTL8762EMF table 26, deep sleep with RAM and timer (NF3 3); band assumed"),
    "cpu": (3.0, 1.5, 6.0, "mA", "assumption: NF3 3, not published; its sensitivity table has 6"),
    "idle": (0.5, 0.25, 1.5, "mA", "assumption: wfi with the clocks on, not published"),
    "wake": (0.8, 0.0, 3.9, "uC", "derived: what the datasheet's 16.5 uA at 1 s of advertising leaves for the start of oscillator and radio, after the 0.60 ms "
             "running and 2.58 ms waiting that such a wake-up takes here; high: NF3 3's whole 3.9"),
    "tx": (5.9, 4.1, 6.8, "mA", "datasheet: table 27 at 0 dBm; band -20..+4 dBm"),
    "rx": (5.3, 4.8, 6.0, "mA", "datasheet: table 27; band assumed"),
    "turnaround": (5.0, 3.0, 5.9, "mA", "assumption: NF3 3, radio between two packets (150 us each)"),
    "adv listen": (200, 100, 350, "us", "assumption: NF3 3, reception after each advertising packet"),
    "drift": (550, 100, 1000, "ppm", "assumption: NF3 3, both sides' sleep clocks: how much earlier the ring listens"),
    "listen": (16, 16, 32, "us", "standard: a peripheral listens 16 us early beside the drift"),
    **{f"accel lp{m} {hz}": (ua, round(0.8 * ua, 2), 2 * ua, "uA", "datasheet: LIS2DW12 AN5038 (NF2 3.3) at 1.8 V; high: a clone, and the higher supply")
       for m, row in enumerate(((0.38, 1, 1.5, 3, 5, 10), (0.45, 1.6, 3, 5.5, 10.5, 20.5), (0.55, 2.5, 4.5, 9, 17.5, 34.5), (0.65, 4, 8.5, 16, 32, 63)), 1)
       for hz, ua in zip((1.6, 12.5, 25, 50, 100, 200), row)},
    "accel high": (90, 72, 180, "uA", "the same, high-performance mode at any rate"),
    "accel off": (0.05, 0.04, 0.5, "uA", "the same, power-down; high: SC7A20H"),
    "optic off": (0.4, 0.2, 2.0, "uA", "datasheet: VC30F p. 4"),
    "optic on": (15, 5, 25, "uA", "assumption: the front end without its LEDs; the older VC31B takes 25 with its LED"),
    "led step": (1.25, 1.25, 1.25, "mA", "guess, NF2 2.2: LED current = (code + 1) steps, which gives the datasheet's 1.25..160 mA"),
    "led green": (27.7, 13.9, 55.4, "us", "derived: light per sample so that stock's heart rate setting (code 40, 25 Hz) takes VC30F p. 4's typical 80 uA; band NF3 6.1's x 0.5 and x 2"),
    "led red": (117, 58, 234, "us", "derived: the same for red and infrared, blood oxygen, 500 uA"),
    "charger": (6.5, 6.0, 7.5, "uA", "datasheet: MP2662 p. 7, board over-temperature function off (register 07 bit 7)"),
    "charger otp": (14.5, 13.0, 21.0, "uA", "the same with it on, as after a reset of the chip"),
    "charger watchdog": (22.5, 20.0, 30.0, "uA", "the same with its watchdog running on battery too (05 bit 7 and bits 6:5)"),
    "regulator": (3.0, 0.5, 10.0, "uA", "assumption: NF3 2, part unknown"),
    "self-discharge": (0.6, 0.3, 1.9, "uA", "assumption: NF3 2, 3 % a month; high: a seller's 10 %"),
    "pull-ups": (0.7, 0.3, 1.5, "mA", "assumption: NF3 4, one of the bus's 4.7 kOhm lines low while it works"),
    "adc": (0.1, 0.02, 1.0, "uC", "assumption: a reading, divider included"),
    "flash program": (8, 3, 20, "mA", "assumption: usual for a serial flash, beside the CPU that waits for it"),
    "flash erase": (8, 3, 20, "mA", "the same"),
    "flash word": (40, 20, 700, "us", "assumption: programming one word, which takes no time in the emulator"),
}
CELL_UAH = 12600        # what we plan on of the 14 mAh cell (NF3 2)


def charge(n, c):
    """Counts and times (Emu.power_counts) with coefficients c (name -> value) -> uC by consumer."""
    ma = lambda name, us: c[name] * us / 1000           # mA for us -> uC
    ua = lambda name, us: c[name] * us / 1e6
    states = lambda what: sum(ua(k, us) for k, us in n.items() if k.startswith(what))
    led = lambda width, steps: c["led step"] * steps * c[width] / 1000
    return {"chip asleep": ua("dlps", n["dlps"]),
            "CPU running": ma("cpu", n["active"]),
            "CPU waiting": ma("idle", n["idle"]),
            "wake-ups": c["wake"] * n["wakes"],
            "advertising": ma("tx", n["adv sent"]) + ma("rx", n["adv packets"] * c["adv listen"]),
            "link": ma("tx", 80 * n["link events"]) + ma("turnaround", 300 * n["link events"])
                + ma("rx", (80 + c["listen"]) * n["link events"] + c["drift"] * n["link gaps"] / 1e6),
            "link data": ma("tx", 80 * n["link packets"] + 8 * n["bytes sent"]) + ma("rx", 80 * n["link packets"] + 8 * n["bytes heard"])
                + ma("turnaround", 300 * n["link packets"]),
            "accelerometer": states("accel "),
            "optical chip": ua("optic on", n["optic on"]) + ua("optic off", n["us"] - n["optic on"]),
            "green light": led("led green", n["led green"]),
            "red, infrared light": led("led red", n["led red"]),
            "proximity light": led("led red", n["led proximity"]),
            "sensor bus": ma("pull-ups", n["bus"]),
            "ADC": c["adc"] * n["adc readings"],
            "flash": ma("flash program", n["flash program"] + n["flash words"] * c["flash word"]) + ma("flash erase", n["flash erase"]),
            "charger chip": states("charger"),
            "regulator": ua("regulator", n["us"]),
            "self-discharge": ua("self-discharge", n["us"])}


def power_of(n):
    """Counts and times -> {"hours", "uAh": consumer -> (value, low, high), "uA": the average, "days" of the cell}.  low and high: every
    coefficient at that end of its band at once, so wider than is likely."""
    three = [charge(n, {k: v[i] for k, v in POWER.items()}) for i in range(3)]
    hours, total = n["us"] / 3.6e9, [sum(q.values()) / 3600 for q in three]
    average = tuple(t / hours for t in total)
    return {"hours": hours, "uAh": {k: tuple(q[k] / 3600 for q in three) for k in three[0]}, "uA": average,
            "days": tuple(CELL_UAH / 24 / average[i] for i in (0, 2, 1))}


class NotModelled(RuntimeError):
    """The firmware used something the emulator has no model of: going on would pass here and fail on the ring."""


class NotStarted(RuntimeError):
    """The ROM refuses the app at boot: on a sealed ring this is the end."""


class Task:
    def __init__(self, name, ctx, on_exit=None):
        self.name, self.ctx, self.on_exit, self.wait = name, ctx, on_exit, None


class Lis2dw12:
    """The R09's accelerometer, an ST LIS2DW12, register by register (datasheet DS11811 rev 9, application note AN5038
    rev 6).  Samples are made at the output rate the firmware set, in virtual time (whole microseconds), from Emu.accel_mg.
    INT1 is wired to GPIO 22 (Emu.accel_line); INT2 is not connected.  What has no model raises NotModelled.
    Read as 0 without one: the free-fall and 6D bits of the status registers.  Assumed, not in the documents: the order of
    the filters (first), that they start settled on the first sample, and what DRDY shows while the FIFO is on."""
    # CTRL1 ODR -> microseconds, high-performance mode; low-power mode has 1.6 Hz for 1 and stops at 200 Hz
    PERIOD = (None, 80000, 80000, 40000, 20000, 10000, 5000, 2500, 1250, 625)
    PULSE = (1200, 1700, 2300, 3550)                # us, the sleep-change pulse by low-power mode (AN5038 table 23)
    # register -> bits with no model, what they are
    NO_MODEL = {0x21: (0xA2, "reboot / reserved bit / I2C off"), 0x22: (0xE7, "self-test / open drain / single conversion"),
                0x23: (0xD8, "tap, 6D or free-fall on INT1"), 0x24: (0x30, "boot or temperature signal on INT2"),
                0x25: (0x0B, "high-pass filtered output"), 0x30: (0xE0, "4D / 6D detection"), 0x32: (0xE0, "tap detection"),
                0x35: (0x80, "free-fall"), 0x36: (0xFF, "free-fall"), 0x3F: (0x9B, "pulsed DRDY / user offset / HP reference / 6D filter")}
    PLAIN = (0x20, 0x2E, 0x31, 0x33, 0x34, 0x3C, 0x3D, 0x3E)
    READ_ONLY = (0x0D, 0x0E, 0x0F, *range(0x26, 0x2E), 0x2F, *range(0x37, 0x3C))

    def __init__(self, emu):
        self.emu, self.ptr, self.start, self.int1 = emu, 0, 0, False
        self.reset()

    def reset(self):
        self.regs = dict.fromkeys((*self.NO_MODEL, *self.PLAIN), 0) | {0x21: 0x04}
        self.fifo, self.out, self.ovr, self.drdy, self.next, self.asleep = collections.deque(), (0, 0, 0), False, False, None, False
        self.restart(0)

    def restart(self, now):
        """The sampling starts anew: the filters and the embedded functions with it; the first sample one period later."""
        self.x1 = self.lp = None                    # the filters' last input, the low-pass's last output
        self.hp, self.over, self.run, self.quiet, self.delay, self.wu, self.pulse_end = (0, 0, 0), 0, 0, 0, 0, 0, 0
        self.asleep = False
        self.next = now + self.period() if self.regs[0x20] >> 4 else None
        self.emu.tally("accel", self.draws())

    def draws(self):
        """Its line in POWER."""
        c = self.regs[0x20]
        if not c >> 4: return "accel off"
        return "accel high" if c & 0x0C and not (self.asleep and not self.regs[0x35] & 0x10) else f"accel lp{(c & 3) + 1} {1e6 / self.period():g}"

    def period(self):
        if self.asleep and not self.regs[0x35] & 0x10: return 80000         # inactivity: 12.5 Hz whatever CTRL1 says
        odr, high = self.regs[0x20] >> 4, self.regs[0x20] & 0x0C
        return self.PERIOD[odr] if high else 625000 if odr == 1 else self.PERIOD[min(odr, 6)]

    def embedded(self): return self.regs[0x3F] & 0x20               # CTRL7 INTERRUPTS_ENABLE: wake-up, sleep; not FIFO, DRDY
    def latched(self): return self.regs[0x22] & 0x10 and self.regs[0x23] & 0x20     # LIR works on a signal routed to a pin only
    def fth(self): return 0 < self.regs[0x2E] & 0x1F <= len(self.fifo)

    def sample(self, t):
        r, e = self.regs, self.emu
        x = e.accel_mg(t)
        c = math.tan(math.pi / (4, 4, 10, 20)[r[0x25] >> 6])        # first-order filters, cut-off ODR / 4, / 10, / 20
        a = (1 - c) / (1 + c)
        x1, lp = self.x1 or x, self.lp or x
        self.lp = tuple(c / (1 + c) * (p + q) + a * y for p, q, y in zip(x, x1, lp))
        self.hp = tuple((p - q) / (1 + c) + a * y for p, q, y in zip(x, x1, self.hp))
        self.x1, fs = x, 2000 << (r[0x25] >> 4 & 3)
        mg = self.lp if r[0x25] >> 6 and not e.recording else x     # a recording is what a chip put out, filtered already
        raw = [max(-8192, min(8191, round(v * 8192 / fs))) for v in mg]
        low1 = not r[0x20] & 3 and (self.asleep or not r[0x20] & 0x0C)      # low-power mode 1: 12 bits
        self.out, self.drdy = tuple((v & ~3 if low1 else v) << 2 for v in raw), True
        mode = r[0x2E] >> 5
        if mode:
            full = len(self.fifo) == 32
            self.ovr |= full
            if full and mode == 6: self.fifo.popleft()
            if not full or mode == 6: self.fifo.append(self.out)
        if self.embedded(): self.events(t, fs)

    def events(self, t, fs):
        """Wake-up and sleep.  Asleep, one sample over the threshold restores the rate at once and the wake-up follows WAKE_DUR
        samples later for one sample; awake, a wake-up is WAKE_DUR + 1 samples over the threshold in a row."""
        r, dur, sleep_dur = self.regs, self.regs[0x35] >> 5 & 3, self.regs[0x35] & 0xF
        self.over = sum(4 >> i for i, v in enumerate(self.hp) if abs(v) > (r[0x34] & 0x3F) * fs / 64)
        self.run = self.run + 1 if self.over else 0
        wu = self.over if self.run > dur else 0
        if self.delay:
            self.delay -= 1
            if not self.delay: wu = wu or self.woke
        if r[0x34] & 0x40:
            was, self.quiet = self.asleep, 0 if self.over else self.quiet + 1
            if self.over: self.asleep = False
            elif self.quiet >= (512 * sleep_dur or 16): self.asleep = True
            if was != self.asleep:
                pulse = self.PULSE[r[0x20] & 3]
                if r[0x20] & 0x0C: pulse = self.period() if was else 710 + pulse
                self.pulse_end = t + pulse
                self.emu.tally("accel", self.draws(), t)
                if was: self.delay, self.woke = dur, self.over
        if not (self.latched() and self.wu): self.wu = wu

    def constant(self, t): return self.emu.accel_constant(t)

    def sync(self):
        """Make the samples due by now."""
        now, n = self.emu.us(), 0
        while self.next is not None and self.next <= now:
            t, n = self.next, n + 1
            self.sample(t)
            self.next = t + self.period()
            self.drive(t)
            left = (now - self.next) // self.period() - 64
            if n >= 64 and left > 0 and (not self.embedded() or self.constant(t) and (self.asleep or not self.regs[0x34] & 0x40)):
                self.next += left * self.period()       # a long gap: the FIFO and the filters only remember the last 64
        self.drive(now)

    def drive(self, t):
        r, n = self.regs, len(self.fifo)
        flags = self.drdy | self.fth() << 1 | (n == 32) << 2                # INT1 and INT2 have these three in the same bits
        on = r[0x23] & flags or r[0x23] & 0x20 and self.wu
        if r[0x3F] & 0x40:                                                  # INT2_ON_INT1
            on = on or r[0x24] & (flags | self.ovr << 3) or r[0x24] & 0x40 and t < self.pulse_end or r[0x24] & 0xC0 == 0xC0 and self.asleep
        level = bool(on) != bool(r[0x22] & 8)                               # H_LACTIVE
        if level != self.int1:
            self.int1 = level
            self.emu.accel_line(level)

    def arm(self):
        """An event at the next moment INT1 can change by itself."""
        self.emu.hw.pop("accel", None)
        if self.next is None: return
        r, n, p, now = self.regs, len(self.fifo), self.period(), self.emu.us()
        out = r[0x23] | (r[0x24] if r[0x3F] & 0x40 else 0)
        still = self.constant(self.next) and self.x1 == self.emu.accel_mg(self.next) and not self.over and not self.delay
        due = []
        if out & 1 and not self.drdy: due.append(self.next)
        if r[0x2E] >> 5:
            goals = [(2, r[0x2E] & 0x1F), (4, 32)] + [(8, 33)] * bool(r[0x3F] & 0x40)
            due += [self.next + (goal - n - 1) * p for bit, goal in goals if out & bit and goal > n]
        if self.embedded():
            sleeps = r[0x34] & 0x40 and (out & 0x40 or out & 7)             # it changes the line or the rate the FIFO fills at
            if r[0x23] & 0x20 and (self.wu or not still) and not (self.wu and self.latched()): due.append(self.next)
            if sleeps and not (still and self.asleep): due.append(self.next)
            if out & 0x40 and self.pulse_end > now: due.append(self.pulse_end)
        if due: self.emu.hw["accel"] = {"at": -(-min(due) // 1000), "interval": None, "fire": self.wake}

    def wake(self):
        self.sync()
        self.arm()

    def select(self, reg):
        """First byte of a transfer.  The samples of a whole transfer are those of its start: no sample torn between bytes,
        as with BDU set and unlike a chip without it."""
        self.sync()
        self.ptr = self.start = reg & 0x7F

    def step(self):
        if self.regs[0x21] & 4: self.ptr = 0x28 if self.ptr == 0x2D and self.regs[0x2E] >> 5 else self.ptr + 1 & 0x7F

    def write(self, b):
        reg, r, now = self.ptr, self.regs, self.emu.us()
        self.sync()
        mask, what = self.NO_MODEL.get(reg, (0, ""))
        if reg == 0x20 and (b & 0x08 or b >> 4 > 9): mask, what = 0xFF, "single conversion or a reserved mode"
        if reg == 0x2E and b >> 5 not in (0, 1, 6): mask, what = 0xFF, "FIFO mode"
        if reg not in r and reg not in self.READ_ONLY: mask, what = 0x1FF, "reserved register"
        if b & mask or mask == 0x1FF: raise NotModelled(f"LIS2DW12: {b:#04x} to register {reg:#04x}: no model of {what}")
        if reg == 0x21 and b & 0x40: self.reset()
        elif reg in r:
            old, r[reg] = r[reg], b
            if reg == 0x20 and b != old: self.restart(now)
            if reg == 0x2E and not b >> 5: self.fifo.clear(); self.ovr = False
            if reg == 0x3F and not b & 0x20: self.wu = self.over = self.run = self.quiet = self.delay = self.pulse_end = 0; self.asleep = False
        if reg in (0x35, 0x3F): self.emu.tally("accel", self.draws())
        self.step()
        self.drive(now)
        self.arm()

    def read(self):
        reg, r = self.ptr, self.regs
        sleep, wu = bool(self.asleep), bool(self.wu)
        drdy = bool(self.fifo) if r[0x2E] >> 5 else self.drdy
        temp = self.emu.skin_c - 25
        if reg == 0x0F: v = 0x44
        elif reg == 0x26: v = round(temp)
        elif reg in (0x0D, 0x0E): v = round(temp * 16) << 4 >> 8 * (reg - 0x0D)
        elif reg == 0x27: v = self.fth() << 7 | wu << 6 | sleep << 5 | drdy
        elif 0x28 <= reg <= 0x2D:
            v = (self.fifo[0] if self.fifo else self.out)[(reg - 0x28) // 2] >> 8 * (reg & 1)
            if reg & 1: self.drdy = False
            if reg == 0x2D and self.fifo: self.out, self.ovr = self.fifo.popleft(), False
        elif reg == 0x2F: v = self.fth() << 7 | self.ovr << 6 | len(self.fifo)
        elif reg == 0x37: v = self.ovr << 7 | sleep << 5 | drdy | (self.next is not None) << 6
        elif reg == 0x38: v = sleep << 4 | wu << 3 | self.wu
        elif reg == 0x3B: v = (self.emu.us() < self.pulse_end) << 5 | wu << 1
        elif reg == 0x39 or reg == 0x3A and self.start != 0x3A: v = 0       # tap: cannot be enabled; 6D: in a burst over all sources
        elif reg in r: v = r[reg]
        elif reg == 0x70: v = 0         # not in the datasheet; stock's probe (0x8320C2) only looks for the acknowledge
        else: raise NotModelled(f"LIS2DW12: read of register {reg:#04x}")
        if reg in (0x38, 0x3B) and r[0x22] & 0x10: self.wu = 0
        self.step()
        self.drive(self.emu.us())
        self.arm()
        return v & 0xFF


def motion_input(name):
    """An input of the fake motion.  The R09's accelerometer first takes the samples due before the change."""
    def put(self, v):
        if self.lis: self.lis.sync()
        self.__dict__[name] = v
        if name == "recording": self.rec_from = self.us()
        if self.lis: self.lis.arm()
    return property(lambda self: self.__dict__[name], put)


class Emu:
    still, lie, turning, walk_hz, recording = map(motion_input, ("still", "lie", "turning", "walk_hz", "recording"))

    def __init__(self, quiet_mem=False, trace=False, image=IMAGE, rom=ROM_FILE, kernel=None, stack=None, flash=None):
        """flash: a whole-flash dump to start from (see flash_load); default firmware/flash_r09.bin for an R09 image, if there."""
        self.quiet_mem = quiet_mem
        app = Path(image).read_bytes()
        self.rt09, app = app[0x30:0x34] == b"RT09", bytearray(app[OTA_HDR:])      # the wrapper's hardware string: RY02_V3.0 or RT09_V3.1
        app[2] &= 0x7F      # "not ready", set in an update file: the ROM clears it on the copy it installs
        app = bytes(app)
        self.flash_file = flash or (FLASH_R09 if self.rt09 and FLASH_R09.exists() else None)
        self.rom = Path(rom).read_bytes() if rom and Path(rom).exists() else None
        self.kernel = kernel or KERNEL
        assert self.kernel in ("model", "real"), self.kernel
        if self.kernel == "real" and not self.rom:
            raise RuntimeError("the real kernel runs from the ROM dump: firmware/rom_rtl8762.bin missing or RINGEMU_NO_ROM set")
        self.real = self.kernel == "real"
        self.stack = stack or (STACK if self.real else "model")
        assert self.stack in ("model", "real"), self.stack
        if self.stack == "real" and not (self.real and (self.flash_file or FLASH_FILE and FLASH_FILE.exists())):
            raise RuntimeError("the real upper stack needs the real kernel and the ring's flash dump firmware/flash_ring.bin")
        self.upper = self.stack == "real"
        self.trace = [] if trace else None
        self.syms = {}
        for n, v in re.findall(r"(\w+)\s*=\s*(0x[0-9a-fA-F]+)", (SDK / "rom_symbol_gcc.axf").read_text()):
            self.syms.setdefault(int(v, 16) & ~1, n)
        real = {a for a, n in self.syms.items() if n in ROM_REAL}
        if self.real:
            real |= {a for a, n in self.syms.items() if any(lo <= a < hi for lo, hi in KERNEL_ROM)
                     or n.startswith(("platform_pm_", "power_manager_", "platform_rtc_get")) or n.startswith("btaon_fast_update") or n == "btmac_pm_set_power_mode"
                     or n in ("RamVectorTableInit", "RamVectorTableUpdate", "ulSetInterruptMaskFromISR", "vClearInterruptMaskFromISR")}
        if self.upper:      # the app's gate into the stack runs (it calls the stack's dispatcher at 0x2016AC); hci_if stops
            real.add(self.sym("SystemCall_Stack"))
            self.syms.update(HCI_IF)
        if self.real: self.syms[0x2ECF0] = "radio_restore"      # unnamed in the SDK
        self.syms.update({DELAY_US: "platform_delay_us", DELAY_MS: "platform_delay_ms", ROM_HARDFAULT: "HardFault_Handler",
                          CALL_RET: "call_ret", PM_BT: "bt_pm_check", BT_DONE: "bt_done", BOOT_NEXT: "boot_next"})
        if self.rom:
            self.syms.update({a: n for n, a in ROM_SPINS.items()})
            # ROM addresses where execution stops for a stand-in: every named entry not in ROM_REAL, and the spins
            self.stops = {a for a in self.syms if a < len(self.rom) and a not in real}
        self.hardfault_vec = 0x101 if self.rom else ROM_HARDFAULT | 1      # what the ROM leaves in vector slot 3
        self.hung = None            # set while the chip spins with interrupts off (assert, fault): only the watchdog runs
        self.ram_syms = sorted(a for a in self.syms if 0x200000 <= a < 0x300000)
        bases = {}
        for n, v in re.findall(r"#define\s+(\w+?)(?:_REG)?_BASE\s+0x(4\w{7})UL", (SDK / "rtl876x.h").read_text()):
            bases.setdefault(int(v, 16), n)
        bases[0x40006000] = "WDG"
        self.periph = sorted(bases.items())

        # The chip is a Cortex-M0+: of the 32-bit instructions it only has bl, msr and mrs.  UC_MODE_MCLASS would
        # force a Cortex-M33, which also runs the long jumps (b.w) that crash the real ring.
        self.uc = uc = Uc(UC_ARCH_ARM, UC_MODE_THUMB)
        uc.ctl_set_cpu_model(UC_CPU_ARM_CORTEX_M0)
        uc.mem_map(0, 0x100000)
        uc.mem_write(0, b"\x70\x47" * 0x80000)             # ROM = all "bx lr"; calls are intercepted anyway
        if self.rom: uc.mem_write(0, self.rom)               # past the dump's end it stays "bx lr", and stops (on_rom)
        uc.mem_protect(0, 0x100000, UC_PROT_READ | UC_PROT_EXEC)    # a store into ROM faults, as on the ring (FW17)
        uc.mem_map(0x200000, 0x40000)
        uc.mem_map(BUF_RAM, 0x10000)
        uc.mem_map(0x800000, 0x80000)
        uc.mem_write(0x800000, b"\xff" * 0x80000)
        self.app_base, slot = APP_SLOT_RT09 if self.rt09 else APP_SLOT      # where the ring's table has it, whatever the header says
        self.ota_tmp, self.ota_tmp_size = (OTA_TMP_RT09, OTA_TMP_SIZE_RT09) if self.rt09 else (OTA_TMP, OTA_TMP_SIZE)
        uc.mem_write(self.app_base, app)
        if self.upper and not self.flash_file:      # only the image table and the upper stack image are taken from the RY02's dump (no logs, no FTL)
            flash = FLASH_FILE.read_bytes()
            for a, n in STACK_SPANS: uc.mem_write(a, flash[a - 0x800000:a - 0x800000 + n])
            if self.rt09:       # the R09's app slot in that table, and its flag bit 9 (check the table's SHA) clear
                uc.mem_write(APP_ENTRY, struct.pack("<2I", self.app_base, slot))
                uc.mem_write(IMG_TABLE + 3, bytes([flash[0x2003] & ~2]))
        # Factory config block the firmware expects (signature, length, one item: Bluetooth address at offset 6).
        # Without it the firmware rewrites the block and resets on every boot. The address value is made up.
        mac_item = struct.pack("<HB", 6, 6) + bytes.fromhex("112233445566") + bytes([0xFF]) * 6
        if self.rt09: mac_item += struct.pack("<HB8I", 0x280, 32, *LAYOUT_RT09) + bytes([0xFF]) * 32    # and the flash layout, as a ring's block has it
        uc.mem_write(0x801400, struct.pack("<IH", 0x8721BEE2, len(mac_item)) + mac_item)
        self.ftl_rom, self.layout = False, None
        if self.flash_file: self.flash_load(app)
        elif self.rt09: self.layout = self.flash_layout()
        if self.r32(IMG_TABLE) == 0xFFFFFFFF:       # no dump: a table with the app's entry only; bit 9 (check it) clear, set on a ring
            uc.mem_write(IMG_TABLE, bytes.fromhex("0c007f199027"))
            uc.mem_write(IMG_TABLE + 0x30, bytes.fromhex("a5125a5a"))
            uc.mem_write(IMG_TABLE + 0x190, bytes(24) + struct.pack("<2I", self.app_base, slot) + bytes(56))     # size 0: no such slot
        uc.mem_map(0x40000000, 0x100000)
        uc.mem_map(0xE0000000, 0x100000)
        if self.real:       # a hook per stop address: the kernel's ROM code runs at full speed in between
            for a in self.stops | {0x29C, 0x208, 0x11124}: uc.hook_add(UC_HOOK_CODE, self.on_rom, begin=a, end=a)
            uc.hook_add(UC_HOOK_CODE, self.on_rom, begin=len(self.rom), end=0xFFFFF)
            uc.mem_map(EXC_PAGE, 0x1000)
            uc.hook_add(UC_HOOK_BLOCK, self.on_block)
            uc.hook_add(UC_HOOK_MEM_READ | UC_HOOK_MEM_WRITE, self.on_scs, begin=SCS, end=SCS + 0xFFF)
            uc.hook_add(UC_HOOK_INTR, self.on_intr)
            uc.hook_add(UC_HOOK_CODE, self.on_idle_pass, begin=IDLE_LOOP, end=IDLE_LOOP)
            for a, name in self.syms.items():      # the osif calls show in the log as the stand-ins' calls do
                if name.startswith("os_") and 0x12C30 <= a < 0x14000 and name not in QUIET:
                    uc.hook_add(UC_HOOK_CODE, lambda uc, addr, s, _: self.ev(f"{self.syms[addr]}({', '.join(f'{self.arg(i):#x}' for i in range(4))})", "rom", name=self.syms[addr]), begin=a, end=a)
        else: uc.hook_add(UC_HOOK_CODE, self.on_rom, begin=0, end=0xFFFFF)
        uc.hook_add(UC_HOOK_MEM_READ | UC_HOOK_MEM_WRITE, self.on_mmio, begin=0x40000000, end=0x400FFFFF)
        uc.hook_add(UC_HOOK_MEM_READ | UC_HOOK_MEM_WRITE, self.on_rom_ram, begin=0x200000, end=APP_GLOBALS - 1)
        # Without the ROM the app's own stacks and heap are in the emulator's heap: only the gap below it is watched.
        for lo, hi in ((RAM_END, HEAP_END if self.rom else HEAP), (BUF_RAM + 0x4000, BUF_RAM + 0x10000)):
            uc.hook_add(UC_HOOK_MEM_READ | UC_HOOK_MEM_WRITE, self.on_past_ram, begin=lo, end=hi - 1)

        self.now = self.cyc = 0     # virtual milliseconds; only advances when every task is waiting
        self.lis = None
        self.tasks, self.cur, self.romcall = [], None, False
        self.heap, self.free = HEAP, collections.defaultdict(list)
        self.sizes, self.handles = {}, 0x30000000
        self.queues, self.sems, self.timers = {}, {}, {}
        self.ftl, self.aon = {}, {}
        if self.rt09 and not self.ftl_rom:   # factory calibration record (FTL 0, byte 0 = 4): without its spans every 69 answers 02 and the
            rec = bytearray(0xE4)   # ring never reads as taken off.  Values made up: proximity 4 in the air, 24 worn.
            struct.pack_into("<B61x3H4x3I", rec, 0, 4, 0, 50, 50, 4, 24, 20)
            self.ftl.update(enumerate(rec))
        self.skin_c, self.on_finger, self.vc30_k, self.vc30_fifo = 33.0, True, 0, bytearray(0x80)   # the R09 chip's inputs and queue
        self.vc30_w = self.vc30_t0 = 0      # its write index; start of the measurement (us)
        # R09, what the light carries, as shares of the steady light (perfusion: the pulse; artefact: 1 g of motion) or of the pulse (breath);
        # ambient: counts added to every sample.  The defaults are a clean signal at rest.
        self.perfusion, self.rmssd_ms, self.breath, self.breath_rpm, self.artefact, self.ambient, self.spo2 = 0.03, 0, 0, 15, 0, 0, 97
        self.beats, self.beat_rng = [], random.Random(1)
        self.hw = {}                # hardware event sources: name -> {at, interval or None, fire}
        self.dlps, self.wakes = False, collections.Counter()    # in deep sleep; wake-ups by cause
        self.skipped, self.on_us = {"idle": 0, "dlps": 0}, collections.Counter()    # time_account, in us
        self.clk_on, self.clk_since = None, 0
        self.use, self.steady, self.power_from = collections.Counter(), {}, collections.Counter()      # power meter: counts and times; what draws all the time -> (its state, since when)
        self.adv_len, self.adv_ch = 31, 3       # advertising: bytes of payload and channels, for the stand-in stack stock's
        self.accel_drained = self.accel_k = 0
        self.still = False          # True: the fake accelerometer lies flat and motionless
        self.lie, self.turning = (0, 0, 1000), 0    # mg while still: where gravity points; turn() changes it and moves until then (ms)
        self.link_at = 0            # real kernel, stand-in Bluetooth stack: writes wait until then (ble_write)
        self.phone_link = LINK      # what the phone connects with
        self.phone_params = None    # what the phone says when the ring asks for other link parameters: None yes (its longest interval), False no, or its own three
        self.param_wishes = []      # what the ring asked for: (shortest, longest interval, latency, timeout)
        self.phone_len = 251        # longest link-layer packet the phone takes; 27: one without the data length extension, long packets come in pieces
        self.lose, self.lost = 0, []    # notifications to lose between the phone's radio and its app; those lost
        self.leave_after = None     # the phone is gone after so many more packets to the ring, a long write's pieces counted
        self.nth = itertools.count()
        self.phone_wait = None      # the phone wants a link and the ring does not advertise yet: (discover, [(uuid, data)])
        self.mtu = 23               # the phone's ATT MTU; above 23 the phone asks for it after connecting (the R09's dump was read at 247)
        self.charging = False       # R09 image: True: the charger chip reports power and a charging battery
        self.charged = False        # R09 image, on the charger: True: the chip reports "charge done" (the image then goes 99 -> 100 %)
        self.battery_mv = BATTERY_MV    # R09 image: the cell voltage the battery ADC channel reads (3000..4200)
        self.walk_hz = 0            # steps a second in the fake motion; 0: the ring spins on the finger, which no step counter counts
        self.recording = None       # [(x, y, z) in mg, ...]: replayed, looping, instead of the fake motion (load_motion)
        self.light = None           # [24-bit entry of the optical chip's queue, ...]: replayed, looping, instead of the fake pulse (load_light)
        self.ppg_gone = 0           # replay: queue entries that found the queue full
        self.click_src, self.last_tap = 0, None     # fake accelerometer's tap detector, see tap()
        self.ppg_drained = self.ppg_bytes = 0
        self.services, self.connected, self.subscribed, self.notified = [], False, set(), []
        self.notified_v2 = []       # every notification of the second service (de5bf729): update answers, V2 "big data"
        self.att_read = []          # real stack: the values the ring answered to the phone's att_req Read By Type requests
        self.ota, self.ota_writes, self.ota_chunk = None, 0, 200     # phone-side state of a firmware update in progress
        self.gpio_int = 0           # latched GPIO interrupt bits
        self.rtc_cnt = 0            # R09 image: the last RTC counter value read
        self.rtc_val = self.rtc_since = 0       # the RTC's counter at LOW_HZ tick rtc_since
        self.pm_next, self.pm_line = [None, None], False    # power manager's RTC: when its comparators match (LOW_HZ ticks); its NMI
        self.tim_ms = {}            # the periods of the running timers, as last printed
        self.tim_int = set()        # timers with an interrupt waiting (status register 0x10)
        self.bus, self.pending = {}, None    # fake I2C/SPI buses and the SPI one with an unprinted transfer
        self.absent, self.i2c_faults, self.i2c_stretch = set(), [], {}      # chips that do not answer; i2c_nack(); address -> us it holds SCL low after it
        self.sda_low = 0            # > 0: a chip holds SDA low, for that many more SCL pulses by hand on the pad (aon_write)
        self.i2c_cuts = []          # transfers the firmware cut off: (ms, address, bytes the chip took, bytes read, what was on the wire)
        self.i2c_polls = 0          # the longest wait for the bus, in polls the firmware would have made on the chip (i2c_skip)
        self.app_ram, self.seen_rom_ram = set(), set()
        self.last, self.repeat = None, 0
        self.sched_started = False
        self.stats = collections.Counter()
        self.resets = 0
        self.wdg_kick, self.in_call = 0, 0      # last watchdog kick (ms)
        self.aon_wdg, self.aon_kick = AON_WDG_OFF, 0
        self.power_up()
        if self.rt09: self.lis = Lis2dw12(self)
        self.exc_reset()
        self.rom_ram_init()

    def otp_bytes(self, off, default):
        """Bytes of the ROM's config struct ("OTP", RAM 0x200164) from offset off: the ROM's default with the items of the
        flash config block (0x801400: signature, u16 length, then u16 offset, u8 n, n data bytes, n mask bytes) laid over."""
        out, (sig, n) = bytearray(default), struct.unpack("<IH", self.uc.mem_read(0x801400, 6))
        blk, i = bytes(self.uc.mem_read(0x801406, n if sig == 0x8721BEE2 and n <= 0xBFA else 0)), 0
        while i + 3 <= len(blk):
            at, k = struct.unpack_from("<HB", blk, i)
            for j in range(k):
                if 0 <= at + j - off < len(out) and i + 3 + k + j < len(blk):
                    out[at + j - off] = out[at + j - off] & ~blk[i + 3 + k + j] | blk[i + 3 + j] & blk[i + 3 + k + j]
            i += 3 + 2 * k
        return bytes(out)

    def flash_layout(self): return struct.unpack("<16I", self.otp_bytes(0x280, struct.pack("<16I", *LAYOUT_ROM)))

    def flash_load(self, app):
        """Start from a whole-flash dump: everything outside the app slot is the dump's (config block, image table, ROM
        patch, upper stack, saved settings, history areas, an update left in the temp area); the app slot is the image
        under test.  The layout comes from the dump's config block over the ROM's defaults.  With the ROM, the ROM's own
        FTL code then runs over the dump's FTL area (ftl_start), so the image loads the settings and calibration the
        ring saved.  Without the ROM the FTL area is ignored: saved settings start empty, the factory record is made up.
        The dump's ROM patch runs under the real kernel (rom_patch)."""
        data = Path(self.flash_file).read_bytes()
        if len(data) != 0x80000: raise RuntimeError(f"{self.flash_file}: a flash dump is 0x80000 bytes (0x800000..0x880000), this is {len(data):#x}")
        self.uc.mem_write(0x800000, data)
        self.layout = lay = self.flash_layout()
        end = lay[4] if self.app_base < lay[4] <= 0x880000 else self.app_base + len(app)     # the slot ends where the FTL starts
        self.uc.mem_write(self.app_base, b"\xff" * (end - self.app_base))
        self.uc.mem_write(self.app_base, app)
        if lay[6]: self.ota_tmp, self.ota_tmp_size = lay[6], lay[7]
        self.ftl_rom = bool(self.rom)
        if self.ftl_rom: self.stops -= {self.sym(n) for n in FTL_ROM} | {0x7A92, 0x79BE}     # and the stack's ftl_*_intern entries

    def ftl_start(self):
        """The ROM's ftl_init (0x7C44) on the layout's FTL area.  On a ring the image's start code calls it (R09 image:
        after flash_get_bank_addr(7), and again here in a dump run); this call makes the area usable before that.  From
        the ROM's config it needs the mapping-table entry size (OTP 0x236), its flags, the app's offset and the logical
        size (0x260..0x270).
        shortcut: the mapping table (state 0x201214 + 0x10) is the emulator's memory, not the chip heap, and under the
        modelled kernel the mutex (+ 0xC) is a made-up handle, so this runs before the app has set the heap up; take
        both from the ROM heap when heap use to the byte matters in a dump run."""
        src, dst, _ = ROM_DATA
        for off, n in ((0x236, 2), (0x260, 16)):
            self.preset(0x200164 + off, self.otp_bytes(off, self.rom[src + 0x200164 + off - dst:][:n]))
        size = self.r32(0x2003D0) // 4 * (self.uc.mem_read(0x20039B, 1)[0] & 7) * 4 // 8
        self.preset(0x201224, struct.pack("<I", self.alloc(size + 8)))
        if not self.real: self.preset(0x201220, struct.pack("<I", self.handle()))
        self.quiet_call(self.sym("ftl_init"), self.layout[4], self.layout[5] >> 12)

    def quiet_call(self, addr, *args):
        self.ev = lambda *a, **k: None          # not shown: its flash reads, a line a word
        try: return self.call(addr, *args)
        finally: del self.ev

    def save_flash(self, path):
        """Write the whole flash (0x800000..0x880000) to a file an Emu(flash=path) starts from: app image, history areas,
        an update left in the temp area, and the saved settings.  Settings: in a dump run with the ROM they are in the
        FTL area already.  Otherwise they live in a Python dict; with the ROM its ftl_save writes them into the layout's
        FTL area for the file (RAM and time are put back after).  Without the ROM the file has no settings."""
        if self.rom and not self.ftl_rom and self.layout:
            keep = [(a, bytes(self.uc.mem_read(a, n))) for a, n in ((0x200000, 0x40000), (BUF_RAM, 0x10000))]
            state = self.stops, self.cyc, self.heap, self.app_ram
            self.stops, self.app_ram = self.stops - {self.sym(n) for n in FTL_ROM}, set(self.app_ram)
            self.uc.mem_write(self.layout[4], b"\xff" * self.layout[5])
            self.ftl_start()
            buf = self.alloc(4)
            for off in sorted({o & ~3 for o in self.ftl}):
                self.uc.mem_write(buf, bytes(self.ftl.get(off + i, 0xFF) for i in range(4)))
                assert self.quiet_call(self.sym("ftl_save"), buf, off, 4) == 0, f"ROM ftl_save refused offset {off:#x}"
            for a, b in keep: self.uc.mem_write(a, b)
            self.stops, self.cyc, self.heap, self.app_ram = state
        Path(path).write_bytes(bytes(self.uc.mem_read(0x800000, 0x80000)))

    def power_up(self):
        """What every reset does to the RAM the ROM does not set up (the app's, and the buffer RAM), and to the watchdog: noise,
        off.  Seeded, so that a run can be repeated.  Nothing of the app's survives a reset on the ring but the AON registers."""
        noise = random.Random(self.resets)
        for a, b in ((APP_GLOBALS, RAM_END), (BUF_RAM, BUF_RAM + 0x4000)): self.uc.mem_write(a, noise.randbytes(b - a))
        self.wdg, self.wdg_kick = 0, self.now
        self.clock_reset(ROM_CLOCKS)

    def rom_ram_init(self):
        """What the real ROM leaves in its own RAM before it starts the app."""
        if self.real:       # the reset handler's own steps (0x8D52, 0x8D74): .data, .bss, RAM vector table
            src, dst, n = ROM_DATA
            self.uc.mem_write(dst, self.rom[src:src + n])
            self.uc.mem_write(ROM_BSS[0], bytes(ROM_BSS[1]))
            self.uc.mem_write(0x200000, self.rom[0x42D84:0x42D84 + 0xE8])
            self.w32(SCS + 0xD08, 0x200000)             # VTOR, as RamVectorTableInit(0x200000) sets it
            self.w32(0x2011CC, 0x200000)                # and the table address RamVectorTableUpdate uses
            self.app_ram.update(range(0x2000E8, 0x203158))
        if self.flash_file:     # the ROM's boot leaves the config block's Bluetooth address here, reversed (the R09's RAM dump
            # shows it); the R09 image compares the two at boot (0x82D2FA) and on a difference rewrites the block and resets
            self.preset(0x202CF9, self.otp_bytes(0x33, bytes(6))[::-1])
        self.w32(self.sym("platform_delay_us"), DELAY_US | 1)
        self.w32(self.sym("platform_delay_ms"), DELAY_MS | 1)
        self.preset(0x2002DC, bytes([self.uc.mem_read(0x2002DC, 1)[0] | 1]))   # OTP->stack_en; SystemInit returns at once without it
        self.preset(0x2003C8, struct.pack("<I", LOW_HZ))
        self.preset(0x2001EC, bytes([LOW_HZ == 32000]))
        if self.real:       # 0x2003C2 keeps the ROM default 0x28 (the ring reads the same): a HardFault spins
            self.call(0x12B2D)
            self.call(0x12B55)
            return
        self.preset(0x200379, WDG_ROM)
        self.preset(0x20000C, struct.pack("<I", self.hardfault_vec))    # the ROM's vector table copy: its HardFault handler
        if not self.rom: return
        # Of the ROM's .data only what the real ROM code here depends on.  Its .bss (0x2011C8..0x203154) is zero.
        self.app_ram.update(range(0x2011C8, 0x203158))  # and the reset-reason word, read on purpose at every boot
        src, dst, _ = ROM_DATA                          # RAM layout: app base 0x207C00, app 0x6000, data heap 0x8400, buffer heap
        self.preset(0x200380, self.rom[src + 0x200380 - dst:][:16])     # 0x3870; the image's update_ram_layout changes it
        self.preset(0x2003C2, bytes([2]))   # assumption: a HardFault resets (WDG_SystemReset(3, 5)) instead of spinning
        self.preset(0x2000F4, struct.pack("<I", HDR_SIZE))      # image header size (the dump's .data has 0x400): check_image_chksum
        self.call(0x12B2D)                  # boot: reset reason from the magic at 0x203154 and AON register 0x15
        self.call(0x12B55)                  # boot: magic and reason 1 back in place for the next reset
        if self.ftl_rom: self.ftl_start()

    def reset(self, mode=None):
        """Chip reset: all RAM, peripherals and tasks are lost (power_up); flash, saved settings and the sensors' state stay.
        With the ROM: the reset-reason word 0x203154 survives (the ring shows it does); mode 3 (the watchdog's
        "reset all", per the SDK's names) also clears the always-on registers, other modes keep them, the AON watchdog too."""
        self.resets += 1
        self.ev(f"CHIP RESET #{self.resets}" + (f" (watchdog mode {mode})" if mode is not None else ""), "reset")
        magic = bytes(self.uc.mem_read(0x203154, 4))
        self.i2c_off("chip reset")
        self.clocks()
        for n in range(5): self.hw.pop(f"rtc{n}", None)
        self.tim_ms.clear()
        self.dlps, self.rtc_val, self.rtc_since, self.rtc_cnt, self.pm_next, self.pm_line = False, 0, self.low(), 0, [None, None], False
        for base, size in ((0x200000, APP_GLOBALS - 0x200000), (RAM_END, 0x240000 - RAM_END), (BUF_RAM, 0x10000),
                           (0x40000000, 0x100000), (0xE0000000, 0x100000)):
            self.uc.mem_write(base, bytes(size))
        if self.rom: self.uc.mem_write(0x203154, magic)
        if mode == 3:
            self.aon = {k: v for k, v in self.aon.items() if k in AON_LATCH or k in AON_WDG_LATCH}      # SDK: "partial AON" survives
            self.aon_wdg = AON_WDG_OFF
        self.hung = None
        self.tasks, self.cur = [], None
        self.heap, self.free, self.sizes = HEAP, collections.defaultdict(list), {}
        self.queues, self.sems, self.timers = {}, {}, {}
        self.hw = {k: h for k, h in self.hw.items() if h["interval"] is None or h.get("keep")}    # keep outside events, drop chip timers
        self.gpio_int, self.app_ram, self.tim_int = 0, set(), set()
        self.services, self.connected, self.subscribed = [], False, set()         # the phone's link drops
        self.exc_reset()
        self.power_up()
        self.rom_ram_init()
        self.boot()

    def rom_boot_copy(self):
        """The ROM's boot step after an update: a ready app image in the temp area replaces the app.

        The conditions are the ROM's (0x4C10, 0x3F162, 0x3EFAC): "not obsolete" (0x100) set, then rom_refuses.  The ROM
        patch cannot hook this step, it is started later.  shortcut: the copy itself is Python and takes no time, and
        only one app image (id 0x2793): the ROM also copies any other image of its table, up to 10 one after the other."""
        flags, image_id, _, length = struct.unpack("<HHHI", self.uc.mem_read(self.ota_tmp + 2, 10))
        if not flags & 0x100 or image_id == 0xFFFF: return
        why = self.rom_refuses(self.ota_tmp, image_id)
        if why: self.ev(f"ROM boot: staged image not installed: {why}", "reset")
        elif image_id != 0x2793: raise NotModelled(f"the staged image has id {image_id:#x}: the ROM would write it over that system image")
        else:
            new = bytes(self.uc.mem_read(self.ota_tmp, HDR_SIZE + length))
            self.uc.mem_write(self.app_base, new + b"\xff" * (-len(new) % 0x1000))      # whole 4 KB sectors are erased: no tail of a longer old image
            self.uc.mem_write(self.ota_tmp + 2, struct.pack("<H", flags & ~0x100))
            self.ev(f"ROM boot: installed new app image, {HDR_SIZE + length} bytes", "reset")

    def rom_patch(self):
        """The ROM's start of the patch (0x4B60 with id 0x2792): RAM part in place, then its entry, which fills the hook pointers.
        shortcut: the RAM part is as the ring's looked while running, so its variables do not have their start values."""
        self.uc.mem_write(0x803000, PATCH_FLASH.read_bytes()[:0xA000])
        ram = PATCH_RAM.read_bytes()
        self.preset(0x203800, ram[0x3800:0x3800 + 0x3510] + bytes(0x6F0))
        self.preset(0x202CE8, ram[0x2CE8:0x2CF8])       # chip data the ROM reads at boot, not found in flash: with zeros the entry resets the chip
        self.quiet_call(0x203801)

    def rom_refuses(self, a, image_id):
        """Why the ROM would not copy or start the image at a, or None: its own code (0x4BD4: header, and the integrity
        check when ctrl_flag bit 9 asks for it) or, without the dump, the stand-ins; then the size in the image table."""
        if not 0x278D <= image_id < 0x279B: return REFUSED[0x14]       # the ROM keeps a code for these ids only (0x4C7A)
        code = 0x200000 + image_id - 0x2730
        self.uc.mem_write(code, b"\0")
        if self.rom: ok = self.quiet_call(0x4BD4, a, image_id)
        else:
            self.uc.reg_write(UC_ARM_REG_R0, a); self.uc.reg_write(UC_ARM_REG_R1, image_id)
            ok = self.rom_check_header_valid()
            if ok and self.uc.mem_read(a + 3, 1)[0] & 2 and not self.rom_check_image_chksum(): ok = self.uc.mem_write(code, b"\x16")
        if not ok: return REFUSED[self.uc.mem_read(code, 1)[0]]
        if image_id != 0x2790 and self.r32(a + 8) + HDR_SIZE > self.r32(APP_ENTRY + 8 * (image_id - 0x2793) + 4): return REFUSED[0x19]

    def preset(self, addr, data):
        """Value the real ROM would have left in its own RAM before starting the app."""
        self.uc.mem_write(addr, data)
        self.app_ram.update(range(addr, addr + len(data)))

    def boot(self):
        """The ROM's way from a reset to the app: install a staged update, check the image table and the app (0x4B60), then
        call the app's entry, the header's exe_base (SystemInit), and later the hooks it registered.  Between the two it starts the watchdog, if the app asked for it."""
        ptr = lambda name: self.r32(self.sym(name))
        self.rom_boot_copy()
        self.uc.ctl_flush_tb()      # unicorn's translations of the old app, and of code a stand-in memcpy put in RAM before
        self.app_base = self.r32(APP_ENTRY)
        why = self.rom_refuses(IMG_TABLE, 0x2790) or self.rom_refuses(self.app_base, 0x2793)
        if why: raise NotStarted(f"the ROM does not start the app at {self.app_base:#x}: {why}")
        entry = self.r32(self.app_base + 0x1C) | 1
        if self.real:       # one CPU on the ROM's stack (MSP), thread mode; app_main starts the scheduler and never returns
            if PATCH_RAM.exists() and PATCH_FLASH.exists(): self.rom_patch()
            def kernel():       # ROM 0x4110: the heap starts here, on the RAM layout the image's SystemInit just set
                self.call(self.sym("os_init"))
                self.wdg_start()
                self.uc.mem_write(0x200000, self.rom[0x42D84:0x42D84 + 0xE8])      # 0x8D74: the vector table again; the image checks left their codes in it
                return ptr("app_pre_main")
            def services():     # ROM 0x550C
                self.call(self.sym("os_timer_init"))
                self.call(0xD244)           # the power manager: its RTC, the wake-up path, the platform's unit (0x30 bytes)
                self.call(0xE328)
                self.uc.mem_write(BT_UNIT, struct.pack("<6IHBBIB3xi2I", PM_BT | 1, 0, 0, 0, 0, 0, 0, 0, 0, 0x202, 0, -1, 0, 0))
                self.call(0xD06C, BT_UNIT)  # and the lower stack's (0x3EC20), here a stand-in
                if self.ftl_rom: self.ftl_start()
                self.bt_task()
                for heap, size in enumerate(LOWER_HEAP):    # block header (8) included
                    assert self.call(self.sym("pvPortMalloc"), heap, size + UPPER_HEAP[heap] * (not self.upper) - 8)
                return ptr("upperstack_entry" if self.upper else "app_main")      # ROM 0x55F6: set by SystemInit from the image table
            self.boot_chain = [lambda: entry, kernel, services] + [lambda: ptr("app_main")] * self.upper
            if self.upper: self.hci = {"cb": 0, "conn": None, "bufs": {}}
            self.uc.reg_write(UC_ARM_REG_SP, 0x203800)
            self.uc.reg_write(UC_ARM_REG_LR, BOOT_NEXT | 1)
            self.uc.reg_write(UC_ARM_REG_PC, BOOT_NEXT)
            return
        self.spawn("boot", entry, on_exit=lambda: (self.wdg_start(), self.spawn(
            "boot", ptr("app_pre_main"), on_exit=lambda: self.spawn("boot", ptr("app_main")))))

    def command(self, ms, payload, v2=False):
        """Schedule a Colmi command from the phone; pads to 15 bytes and appends the checksum.
        v2: the bytes as they are, to the second service (de5bf72a, "big data"); the answers land in notified_v2."""
        pkt = payload.ljust(15, bytes(1))
        pkt += bytes([sum(pkt) & 0xFF])
        fire = lambda: self.ble_write(pkt)
        if v2: fire = lambda: (self.ev(f"BLE V2 write from phone: {payload.hex(' ')}", "ble_rx", data=payload.hex()), self.ble_write(payload, OTA_UUID))
        self.hw[f"cmd{len(self.hw)}"] = {"at": ms, "interval": None, "fire": fire}

    # ---- small helpers
    def sym(self, name): return next(a for a, n in self.syms.items() if n == name)
    def r(self, reg): return self.uc.reg_read(reg)
    def r32(self, a): return struct.unpack("<I", self.uc.mem_read(a, 4))[0]
    def w32(self, a, v): self.uc.mem_write(a, struct.pack("<I", v & 0xFFFFFFFF))
    def arg(self, i): return self.r(REGS[i]) if i < 4 else self.r32(self.r(UC_ARM_REG_SP) + 4 * (i - 4))

    def cstr(self, a):
        try: return bytes(self.uc.mem_read(a, 128)).split(b"\0")[0].decode("latin1")
        except UcError: return f"<bad ptr {a:#x}>"

    def ev(self, text, kind="info", **data):
        """Print one event line; with tracing on, also keep it as a record for the viewer."""
        if self.trace is not None:
            self.trace.append({"t": self.now, "task": self.cur.name if self.cur else "-", "kind": kind, "text": text} | data)
        if text == self.last:
            self.repeat += 1
            return
        if self.repeat: print(f"{'':19}  (repeated {self.repeat} more times)")
        self.last, self.repeat = text, 0
        print(f"[{self.now:6}ms {self.cur.name if self.cur else '-':<9.9}] {text}")

    def alloc(self, size, zero=True):
        size = (size + 7) & ~7
        if self.free[size]: a = self.free[size].pop()
        else:
            a, self.heap = self.heap, self.heap + size
            assert self.heap <= HEAP_END, "emulator heap exhausted"
        self.sizes[a] = size
        if zero: self.uc.mem_write(a, bytes(size))
        return a

    def handle(self):
        self.handles += 0x10
        return self.handles

    def spawn(self, name, pc, args=(), stack=0x2000, on_exit=None, base=None):
        if self.real:       # an outside callback (Bluetooth stack, phone): the stack's stand-in task runs it
            self.bt_out.append(("call", pc | 1, args, on_exit))
            return
        ctx = dict.fromkeys(REGS, 0)
        ctx.update(zip(REGS, args[:4]))
        base = base or self.alloc(stack)
        top = base + stack - 4 * len(args[4:])           # arguments past the fourth go on the stack
        self.uc.mem_write(top, struct.pack(f"<{len(args[4:])}I", *args[4:]))
        ctx.update({UC_ARM_REG_SP: top, UC_ARM_REG_LR: EXIT | 1, UC_ARM_REG_PC: pc & ~1})
        self.tasks.append(Task(name, ctx, on_exit))
        self.tasks[-1].stack = base

    # ---- hooks
    def on_rom(self, uc, addr, size, _):
        if self.rom and addr < len(self.rom) and addr not in self.stops:
            if addr in (0x29C, 0x208): self.ev(f"{self.syms[addr]}({', '.join(f'{self.arg(i):#x}' for i in range(4))})", "rom", name=self.syms[addr])
            if addr == 0x11124 and not self.r32(0x2016C8):     # set = auto-type's first try; the buffer heap is next
                self.ev(f"HEAP: allocation failed, type {self.arg(0)}, {self.arg(1)} bytes, {self.arg(2)} free", "heap")
            return                                      # real ROM code runs
        self.romcall = True
        uc.emu_stop()

    def call(self, addr, *args, isr=False):
        """Run a real ROM function to its return, from Python, between slices; stand-ins it reaches run as usual.
        Arguments past the fourth go on the stack.  isr: run it as an interrupt handler would (IPSR set, so the
        osif wrappers take their FromISR paths); the caller makes sure interrupts are on."""
        saved = {reg: self.r(reg) for reg in REGS}
        banks = [self.r(r) for r in (UC_ARM_REG_XPSR, UC_ARM_REG_MSP, UC_ARM_REG_PSP)]
        if isr: self.uc.reg_write(UC_ARM_REG_IPSR, 16 + 31)     # a pseudo interrupt line nothing else uses
        for reg, v in zip(REGS, args[:4]): self.uc.reg_write(reg, v)
        if args[4:]: self.uc.mem_write(HEAP_END - 0x100, struct.pack(f"<{len(args[4:])}I", *args[4:]))
        self.uc.reg_write(UC_ARM_REG_SP, HEAP_END - 0x100)   # scratch stack at the top of the emulator's own heap
        self.uc.reg_write(UC_ARM_REG_LR, CALL_RET | 1)
        self.in_call += 1
        pc = addr
        while pc != CALL_RET:
            self.uc.emu_start(pc | 1, UNTIL, count=SLICE)
            pc = self.r(UC_ARM_REG_PC)
            if pc != CALL_RET:
                assert self.dispatch(pc) is not BLOCK, f"Emu.call({addr:#x}) reached a blocking stand-in"
                pc = self.r(UC_ARM_REG_PC)
        self.in_call -= 1
        ret = self.r(UC_ARM_REG_R0)
        self.uc.reg_write(UC_ARM_REG_XPSR, banks[0])        # IPSR first: it picks which bank SP below is written to
        self.uc.reg_write(UC_ARM_REG_MSP, banks[1]); self.uc.reg_write(UC_ARM_REG_PSP, banks[2])
        for reg, v in saved.items(): self.uc.reg_write(reg, v)
        return ret

    def latch(self, pc, lr, regs=AON_LATCH, psr=1 << 24):
        """A watchdog firing latches the CPU's pc (bit 0 dropped), lr and psr into AON 0x1C0..0x1CA (the AON watchdog: 0x1CC..), 16
        bits a register (SDK print_reset_reason).  psr is a model: Thumb bit only."""
        self.aon.update(zip(regs, (pc >> 1 & 0xFFFF, pc >> 17 & 0xFFFF, lr & 0xFFFF, lr >> 16, psr & 0xFFFF, psr >> 16)))

    def wdg_start(self):
        """ROM 0x4122, 0x40A8: the watchdog from the two config bytes, if the app's entry left bit 4 set."""
        div, cfg = self.uc.mem_read(0x200379, 2)
        if not cfg & 0x10: return
        self.wdg_clock()
        self.wdg_config(div, cfg & 0xF, cfg >> 6)
        self.wdg_enable(WDG_ON)
        if not cfg >> 6: self.nv_en |= 2        # interrupt mode: WDG_IRQn 1

    # The ROM's WDG_* on the register, operation by operation (0x12958..0x129FA).  A kick by any route goes through wdg_write.
    def wdg_clock(self):
        self.clocks()
        self.clk_on = None
        for reg, bits in ((0x40000230, 0x40), (0x40000360, 0x100), (0x40000210, 0x10000)): self.w32(reg, self.r32(reg) | bits)
    def wdg_config(self, div, limit, mode):
        self.wdg_write(self.wdg & 0x81FF0000 | (div & 0xFFFF or 1) | (limit & 0xF) << 25 | (mode & 3) << 29)
    def wdg_enable(self, key): self.wdg_write(self.wdg & ~0xFF0000 | key << 16 | 0x81000000)

    def wdg_write(self, v):
        old, was_on = self.wdg, self.wdg >> 16 & 0xFF == WDG_ON
        flag = self.wdg & ~v & 1 << 31
        self.wdg = v & 0x7EFFFFFF | flag
        # A new period starts over: the ring's latch after a reset it asked for shows it got from WDG_Config to the ROM's spin (pc 0x12B08).
        if v & 1 << 24 or not was_on or (v ^ old) & 0x1E00FFFF: self.wdg_kick = self.now

    def wdg_reg(self, name, off, w, value):
        if off: raise NotModelled(f"register {0x40006000 + off:#x}: only the watchdog's word is modelled there")
        if w: return self.wdg_write(value)
        return self.wdg

    def aon_wdg_reg(self, name, off, w, value):
        """The always-on watchdog (rtl876x.h AON_WDG_TypeDef): +0 control (1:0 = 10b off, 3 reset level, 25:8 the period in counts),
        +4 write 1 reloads, +8 write 1 opens +0 for writing.  Bit 2: it counts in deep sleep too; bit 4: leaving deep sleep reloads it."""
        if off > 8: raise NotModelled(f"AON watchdog register +{off:#x}")
        if not w: return self.aon_wdg if off == 0 else None
        if off == 4 and value & 1: self.aon_kick = self.now
        if off == 0:
            if not self.r32(0x40000198) & 1: self.ev("AON watchdog: write without write enable, ignored")
            else: self.aon_wdg, self.aon_kick = value, self.now

    def wdg_due(self):
        """When each watchdog fires, in ms: (the watchdog, the AON one)."""
        div, limit = self.wdg & 0xFFFF, min(self.wdg >> 25 & 0xF, 11)
        on = self.wdg >> 16 & 0xFF == WDG_ON and not self.wdg >> 31
        due = self.wdg_kick - (-(div + 1) * ((2 << limit) - 1) * 1000 // WDG_HZ) if on else FOREVER
        aon = self.aon_wdg & 3 != 2 and (self.aon_wdg & 4 or not self.dlps)
        return due, self.aon_kick - (-(self.aon_wdg >> 8 & 0x3FFFF) * 1000 // AON_WDG_HZ) if aon else FOREVER

    def wdg_fire(self):
        """The watchdog that is due latches where the CPU is, then does what its mode says."""
        due, aon = self.wdg_due()
        mode, kick, regs = (self.wdg >> 29 & 3, self.wdg_kick, AON_LATCH) if due <= self.now else (3 if self.aon_wdg & 8 else 1, self.aon_kick, AON_WDG_LATCH)
        pc, lr = self.r(UC_ARM_REG_PC), self.r(UC_ARM_REG_LR)
        self.latch(pc, lr, regs)
        if not mode:
            self.wdg |= 1 << 31
            return self.irq("WDG", 17)
        self.ev(f"{'AON ' * (regs is AON_WDG_LATCH)}WATCHDOG: no kick since {kick} ms, pc={pc:#x}" + (f" ({self.hung})" if self.hung else ""), "reset")
        self.aon_kick = self.now
        self.reset(mode)

    def rom_wdg_reset_spin(self):
        """The end of WDG_SystemReset: the watchdog is set to 62 us, in the mode it was called with."""
        mode = self.wdg >> 29 & 3
        if self.wdg >> 16 & 0xFF != WDG_ON or not mode: return self.hang("WDG_SystemReset without a watchdog that resets")
        self.latch(self.r(UC_ARM_REG_PC), self.r(UC_ARM_REG_LR))
        self.reset(mode)
        return BLOCK

    def hang(self, why):
        """Interrupts off, the CPU spinning: nothing runs and the phone hears nothing until a watchdog resets the chip."""
        due = min(self.wdg_due())
        self.ev(f"HANG ({why}): interrupts off, chip silent; " + ("no watchdog is on: for good" if due == FOREVER else f"watchdog reset in {due - self.now} ms"), "reset")
        self.hung = why
        return BLOCK if self.real else self.block(FOREVER)      # the CPU's registers stay as they are: the latch shows the spin

    def rom_assert_spin(self): return self.hang("ROM assert")
    def rom_hardfault_spin(self): return self.hang("HardFault")

    def on_mmio(self, uc, access, addr, size, value, _):
        i = bisect.bisect_right(self.periph, (addr, "~")) - 1
        base, name = self.periph[i]
        w = access == UC_MEM_WRITE
        if 0x400001F0 <= addr <= 0x400001F8:            # RTC registers are written through this data/address/strobe port
            if addr == 0x400001F8: self.rtc_write(self.r32(0x400001F4), self.r32(0x400001F0))
            return
        if 0x40000140 <= addr < 0x40000164:
            if addr == 0x40000158: self.w32(addr, self.low())
            elif w: raise NotModelled(f"write to register {addr:#x} past the RTC port")
            return
        if addr == 0x40000130:                          # RTC counter
            cnt = self.rtc_count()
            # R09 image: its clock (0x8279EE) takes "counter == the value the minute handler latched" as a wrapped
            # counter (+131071 s), and in the modelled kernel no time passes while code runs.  shortcut: every read is one count
            # (31 us) after the last there, R09 image only; count executed instructions when the RY02 runs move to rtc_arm.
            if self.rt09 and not self.real: cnt = self.rtc_cnt = max(cnt, self.rtc_cnt + 1)
            self.w32(addr, cnt)
            return
        if addr == 0x40006030:                          # vendor block: a free-running 40 MHz counter (the ROM's tick restore 0xDE5C)
            self.w32(addr, self.us() * 40)
            return
        if addr == 0x40058F00 and not w:    # calibration of the low-speed RC oscillator, register 21:16: number 0x11 bits 13:12 = done.
            v = self.r32(addr)              # The power manager asks it (0xC1CA, its "32k check") before every deep sleep
            self.w32(addr, v & 0xFFFF0000 | (0x1000 if v >> 16 & 0x3F == 0x11 else 0))
        if name[:3] == "TIM": self.gate("TIM")
        elif name in GATES: self.gate(name)
        elif w and 0x40000200 <= addr < 0x40000364:
            self.clocks()
            self.clk_on = None
        self.stats[("W " if w else "R ") + name] += 1
        if w and self.pending and self.pending != name: self.flush()    # e.g. chip-select released
        model = {"I2C0": self.i2c, "I2C1": self.i2c, "SPI0": self.spi, "SPI1": self.spi, "ADC": self.adc,
                 "GPIO": self.gpio, "WDG": self.wdg_reg, "AON_WDG": self.aon_wdg_reg}.get(name, self.hwtimer if name[:3] == "TIM" else None)
        if model:
            v = model(name, addr - base, w, value & 0xFFFFFFFF)
            if not w and v is not None: uc.mem_write(addr, v.to_bytes(4, "little")[:size])
            if not w or v is not None: return           # status polls and data bytes are shown as transfers
        elif not any(lo <= addr < hi for lo, hi in IO_MEMORY) and (w and value or not any(lo <= addr < hi for lo, hi in IO_OFF)):
            raise NotModelled(f"{'write to' if w else 'read of'} register {addr:#x} ({name}+{addr - base:#x}): no model of this block "
                              f"(ringemu.IO_MEMORY), pc={self.r(UC_ARM_REG_PC):#x} lr={self.r(UC_ARM_REG_LR):#x}")
        if not self.quiet_mem:
            val = value & 0xFFFFFFFF if w else int.from_bytes(uc.mem_read(addr, size), "little")
            self.ev(f"{'W' if w else 'R'} {name}+{addr - base:#05x} {'=' if w else '->'} {val:#x}  pc={self.r(UC_ARM_REG_PC):#x}", "mmio", periph=name)

    def on_past_ram(self, uc, access, addr, *_):
        if HEAP <= addr < self.heap or SCRATCH <= addr < HEAP_END: return      # handed out by the emulator itself
        raise NotModelled(f"{'write to' if access == UC_MEM_WRITE else 'read of'} {addr:#x}: no RAM there on the chip "
                          f"(it ends at {RAM_END:#x} and {BUF_RAM + 0x4000:#x}), pc={self.r(UC_ARM_REG_PC):#x} lr={self.r(UC_ARM_REG_LR):#x}")

    # ---- the two RTCs (always on), clock gates, deep sleep
    def low(self): return self.cyc * LOW_HZ // CPU_HZ if self.real else self.now * LOW_HZ // 1000      # ticks of the low-speed clock

    def rtc_count(self):
        cr = self.r32(0x40000100)
        return 0 if cr & 2 else self.rtc_val + (cr & 1) * ((self.low() - self.rtc_since) // (self.r32(0x4000010C) + 1)) & FOREVER

    def rtc_write(self, reg, data):
        """A write through the RTC port: the app's RTC (0x40000100, the SDK's rtl876x_rtc.c) or the power manager's (+0x40..0x60)."""
        if reg >= 0x40: return self.pm_write(reg, data)
        self.ev(f"RTC {RTC_REGS.get(reg, hex(reg))} = {data:#x}")
        if reg in (0x00, 0x0C):         # start, stop, counter reset (bit 1), prescale counter reset (bit 2), another divider
            if reg == 0 and data & 0xFD00: raise NotModelled(f"RTC CR0 = {data:#x}: the tick, prescale and COMPnGT events have no model")
            cr, part = self.r32(0x40000100), (self.low() - self.rtc_since) % (self.r32(0x4000010C) + 1)
            self.rtc_val = 0 if reg == 0 and data & 2 else self.rtc_count()
            self.rtc_since = self.low() - (part if cr & 1 and not (reg == 0 and data & 4) else 0)
            if reg == 0 and data & 2: self.rtc_cnt = 0
        self.w32(0x40000100 + reg, data)
        if reg == 0x04: self.w32(0x40000108, self.r32(0x40000108) & ~data)      # INT_CLR
        self.rtc_arm()

    def rtc_arm(self):
        """The RTC's next events, each when the counter comes to equal the value (one already passed waits for the counter's wrap):
        comparators 0..3 (interrupt CR0 16 + n, wake-up 20 + n; status 8 + n, 12 + n) and the overflow (9; status 1).  RTC_IRQn 13 =
        vector slot 29.  The R09 image's clock tick: it sets COMP0 to the next full minute, and nothing periodic runs without it.
        shortcut: R09 image only.  The RY02 tests, sweep.py and cmdmap.py raise this interrupt by hand on a fixed 60 s grid
        (cmdmap.minute_tick, hw["rtc"]); model it for both images when those are moved over."""
        cr, div, low = self.r32(0x40000100), self.r32(0x4000010C) + 1, self.low()
        for i in range(5):
            self.hw.pop(f"rtc{i}", None)
            if not self.rt09 or cr & 3 != 1 or not cr & (0x200 if i == 4 else 0x110000 << i): continue
            goal = 0 if i == 4 else self.r32(0x40000110 + 4 * i)
            at = low - (low - self.rtc_since) % div + ((goal - self.rtc_count() - 1 & FOREVER) + 1) * div
            self.hw[f"rtc{i}"] = {"at": -(-at * 1000 // LOW_HZ), "interval": None, "fire": lambda i=i: self.rtc_fire(i)}

    def rtc_fire(self, i):
        cr = self.r32(0x40000100)
        self.w32(0x40000108, self.r32(0x40000108) | (2 if i == 4 else (cr >> 16 & 1 << i) << 8 | (cr >> 20 & 1 << i) << 12))
        self.rtc_arm()
        self.rtc_irq()

    def rtc_irq(self):
        if not self.dlps and self.r32(0x40000108) & 0xF02: self.irq("RTC", 29)

    def pm_write(self, reg, data):
        """The power manager's RTC (ROM 0xE738..0xE870): +0x40 bit 0 runs, 15:14 comparator interrupts, 17:16 comparator wake-ups, 29 wakes
        the chip, 30 interrupts (the NMI, ROM 0xD6D6); +0x44, +0x48 comparators; +0x54 bits 31:30 the same events by software; +0x5C
        clears +0x60, status 3:2 and wake-up status 5:4.  The counter at +0x58 always runs."""
        if reg not in (0x40, 0x44, 0x48, 0x54, 0x5C): raise NotModelled(f"power manager's RTC, register +{reg:#x}")
        self.pm_due()
        self.w32(0x40000100 + reg, data)
        if reg == 0x5C: self.w32(0x40000160, self.r32(0x40000160) & ~data)
        cr, low = self.r32(0x40000140), self.low()
        self.pm_next = [low + (self.r32(0x40000144 + 4 * i) - low - 1 & FOREVER) + 1 if cr & 1 and cr & 0x14000 << i else None for i in (0, 1)]
        self.pm_check()

    def pm_due(self):
        for i, at in enumerate(self.pm_next):
            if at is not None and self.low() >= at:
                self.w32(0x40000160, self.r32(0x40000160) | (self.r32(0x40000140) >> 14 & 1 << i) << 2 | (self.r32(0x40000140) >> 16 & 1 << i) << 4)
                self.pm_next[i] = at + (1 << 32)
                self.pm_check()

    def pm_check(self):
        cr = self.r32(0x40000140)
        line = not self.dlps and cr >> 30 & 1 and (self.r32(0x40000160) >> 2 | self.r32(0x40000154) >> 30) & cr >> 14 & 3
        if line and not self.pm_line: self.pend(2)
        self.pm_line = bool(line)

    def clock_reset(self, more=0):
        """The clock block as after a reset."""
        for reg, v in CLOCKS.items(): self.w32(0x40000000 + reg, v)
        self.w32(0x40000230, CLOCKS[0x230] | more)
        self.clk_on = None

    def clocks(self):
        """The blocks whose clocks are on (GATES); adds up the time they were.  Called before anything changes the clock registers."""
        if self.clk_on is None:
            regs = struct.unpack("<89I", self.uc.mem_read(0x40000200, 356))
            self.clk_on = {n for n, need in GATES.items() if all(regs[r - 0x200 >> 2] & b for r, b in need)}
        us = self.us()
        for n in self.clk_on: self.on_us[n] += us - self.clk_since
        self.clk_since = us
        return self.clk_on

    def gate(self, name):
        """A block works only with its clock on.  The chip then ignores writes and reads something; here the run stops."""
        if self.clk_on is None: self.clocks()
        if name not in self.clk_on:
            raise NotModelled(f"{name} is used but its clock is not on (RCC_PeriphClockCmd; WDG_ClockEnable for the watchdog; lost in deep sleep), "
                              f"pc={self.r(UC_ARM_REG_PC):#x} lr={self.r(UC_ARM_REG_LR):#x}")

    def time_account(self):
        """Virtual time so far in microseconds: active (the CPU runs, busy waits included), idle (waiting for an interrupt), dlps (deep
        sleep), which add up to the elapsed time; wakes: ends of deep sleep by cause; on: per block, the time its clock was on.
        The modelled kernel has no deep sleep and its code takes no time: there active is only the busy waits."""
        self.clocks()
        return {"active": self.us() - sum(self.skipped.values()), **self.skipped, "wakes": dict(self.wakes), "on": dict(self.on_us)}

    def dlps_enter(self):
        """The wfi at the end of the power manager's way into deep sleep: what is not always on loses its state (DLPS_LOST; the block
        registers then read 0, the clock block its reset values), the CPU too.  The watchdog stops with its block."""
        if not self.aon.get(0, 0) & 2: raise NotModelled("PLATFORM_POWERDOWN: power off without the deep-sleep bit")
        self.i2c_off("deep sleep")
        self.flush()
        up, was = self.account() - self.woke if self.woke else None, self.nap_last
        if up and was and all(abs(up[k] - was[k]) < 100 for k in ("_up", "_idle")): self.nap_us, self.nap_until = up, self.now + 600_000
        elif up or self.nap_us and self.now > self.nap_until: self.nap_us = None        # a wake-up for something else does not make them unequal
        self.nap_last, self.woke = up, None
        for base, n in DLPS_LOST: self.uc.mem_write(base, bytes(n))
        self.clock_reset()
        self.wdg = self.gpio_int = 0
        self.tim_int.clear()
        for name in TIMER_VEC: self.hw.pop(name, None)
        self.cpu_reset()
        self.dlps, self.dlps_at, self.pm_line, self.wake_pads, self.pads_hit = True, self.now, False, {}, set()
        for pad, reg in enumerate(PAD_REG):
            v = self.aon.get(reg, 0)
            if not v & PAD_WAKE_EN or not PAD_WAKE[pad]: continue
            if v & PAD_DEBOUNCE: raise NotModelled(f"pad {pad:#x} wakes with debounce")
            if v & PAD_PINMUX: raise NotModelled(f"pad {pad:#x} is to wake the chip in pinmux mode, and the pin functions are lost in deep sleep (the SDK's samples use PAD_SW_MODE)")
            if pad_gpio(pad) not in (ACCEL_PIN, VC30_PIN) and (not v & PAD_PULL or pad_gpio(pad) == CHARGER_PIN and v & PAD_PULL_DOWN):
                raise NotModelled(f"pad {pad:#x} is to wake the chip and floats: no chip drives it high and it has no pull-up")
            self.wake_pads[pad_gpio(pad)] = pad, not v & PAD_WAKE_LOW
        if not self.quiet_mem: self.ev("deep sleep")

    def wake_cause(self):
        """What ends deep sleep now, as bits 4:0 of AON register 0x1C (platform_pm_get_wakeup_reason 0xD7B8), 0: nothing."""
        pm, cr = self.r32(0x40000140), self.r32(0x40000100)
        for gpio, (pad, high) in self.wake_pads.items():
            if gpio == ACCEL_PIN and self.lis and self.lis.int1 == high: self.pads_hit.add(pad)
        return (pm >> 29 & 1 and self.r32(0x40000160) >> 4 & pm >> 16 & 3 and 1) | (cr >> 29 & 1 and self.r32(0x40000108) & 0xF000 and 2) \
            | bool(self.bt_out) << 2 | bool(self.pads_hit) << 3

    def dlps_exit(self, why):
        """The chip comes up through the reset vector; the ROM sees the DLPS bit and restores (0xD22C)."""
        self.dlps = False
        self.use["wakes"] += 1
        planned = self.r32(0x200788) >> 16 == 3     # the power manager's note of what limited the sleep: 3 the radio's next event, 2 an RTOS timer or delay
        for name, hit in (("timer", why & 1 and not planned), ("radio", why & 1 and planned or why & 4), ("rtc", why & 2), ("pad", why & 8)):
            if hit: self.wakes[name] += 1
        self.woke = self.account() if why == 1 and planned and not self.r32(0x40000108) & 0xF02 else None       # radio_nap: no RTC interrupt waited for it
        self.aon[0x1C] = self.aon.get(0x1C, 0) & ~0x1F | why
        self.w32(0x4000001C, self.r32(0x4000001C) & ~1)
        for pad in self.pads_hit:
            reg, bit = PAD_WAKE[pad]
            self.aon[reg] = self.aon.get(reg, 0) | 1 << bit
        if self.pads_hit: self.pend(16)         # System_IRQn 0
        if self.aon_wdg & 0x10: self.aon_kick = self.now                        # reload on leaving deep sleep
        elif not self.aon_wdg & 4: self.aon_kick += self.now - self.dlps_at     # it stood still
        self.pm_check()
        self.rtc_irq()
        self.uc.reg_write(UC_ARM_REG_PC, RESET_ENTRY)

    # ---- the power meter: counts and times on the way, currents (POWER) only when asked.  R09, real kernel.
    def tally(self, what, state, t=None):
        """What draws all the time (the accelerometer, the charger chip) is in this state from t (us) on."""
        t = self.us() if t is None else t
        was, since = self.steady.get(what, (state, 0))
        self.use[was] += t - since
        self.steady[what] = state, t

    def charger_draws(self, regs):
        return "charger" if regs[7] & 0x80 else "charger watchdog" if regs[5] & 0x80 and regs[5] & 0x60 else "charger otp"

    def power_counts(self):
        """Everything the meter counts, since the start: times in us (states of POWER by name), events, bytes, LED steps x samples."""
        if not self.real or not self.rt09: raise NotModelled("the power meter: only the R09 under the real kernel, whose code takes time and sleeps")
        self.lis.wake()                     # its samples up to now: it may have gone to sleep by itself
        self.tally("accel", self.lis.draws())
        self.tally("charger", self.steady.get("charger", ("charger otp",))[0])
        a = self.time_account()
        return collections.Counter(self.use) + collections.Counter({"us": self.us(), **{k: a[k] for k in ("active", "idle", "dlps")}})

    def power_mark(self):
        """power() counts from here on."""
        self.power_from = self.power_counts()

    def power(self):
        """What the ring took from the cell since power_mark(), or the start: power_of.  On the charger the same load, though the cell does not carry it."""
        n = self.power_counts()
        return power_of(collections.Counter({k: v - self.power_from[k] for k, v in n.items()}))

    def on_link(self, gap_ms):
        """One connection event with nothing in it, so long after the last: the phone's empty packet and the ring's."""
        self.use["link events"] += 1
        self.use["link gaps"] += gap_ms * 1000

    def account(self):
        self.clocks()
        return collections.Counter(self.on_us) + collections.Counter({"_idle": self.skipped["idle"], "_up": self.us() - self.skipped["dlps"]})

    def radio_nap(self):
        """A wake-up for a radio event with nothing to say does the same work every time (the power manager's and the callbacks', 3 ms).
        Once two in a row took the same time, the next ones are only counted, with that time and their ticks, and the chip sleeps on; two
        are run again after 10 minutes and a wake-up for anything else.
        shortcut: what a firmware's own callbacks do at each is not repeated, and the ROM's rounding (a clock or two per wake-up, 0.1 % of the
        tick count) is left out; Emu.naps = False runs them all, ten times slower."""
        due = [self.hw[n] for n in ("adv", "conn") if n in self.hw]
        if not self.nap_us or self.r32(0x200788) >> 16 != 3 or not due or self.exc_pend or self.r32(0x40000108) & 0xF02: return False
        c = self.upper and self.hci["conn"]
        if "conn_event" in vars(self) or c and (c["down"] or c["up"]): return False     # a test does something at the connection events, or there is traffic: the chip is up for them
        event = min(due, key=lambda h: h["at"])
        if not self.now <= event["at"] < self.now + 10: return False
        on = (min([event["at"] + event["interval"]] + [h["at"] for h in due if h is not event]) - event["at"]) * LOW_HZ // 1000
        tick, slept, count = LOW_HZ // 100, self.r32(0x2007A0), self.r32(TICK_COUNT)
        n = (self.low() - slept & FOREVER) // tick
        if self.r32(0x2003C8) != LOW_HZ or self.r32(NEXT_UNBLOCK) < count + n + on // tick + 5: return False     # an RTOS timer or delay ends first
        # the ticks so far are counted and the start of the sleep moves by as many: the power manager adds the rest when it wakes
        for a, v in ((TICK_COUNT, count + n), (0x2007A0, slept + n * tick), (0x2007AC, self.r32(0x2007AC) + n * 10000 - self.nap_us["_up"]), (0x200794, self.r32(0x200794) + 1)):
            self.w32(a, v)
        self.w32(0x40000160, self.r32(0x40000160) & ~0x3C)
        for i in (0, 1):
            self.w32(0x40000144 + 4 * i, self.r32(0x40000144 + 4 * i) + on)
            self.pm_next[i] = self.low() + (self.r32(0x40000144 + 4 * i) - self.low() & FOREVER)
        self.w32(BT_UNIT + 0x24, self.r32(BT_UNIT + 0x24) + on)
        self.wakes["radio"] += 1
        self.use["wakes"] += 1
        if self.aon_wdg & 0x10: self.aon_kick = self.now        # as dlps_exit; without bit 2 it counted while the chip was up
        elif not self.aon_wdg & 4: self.aon_kick -= self.nap_us["_up"] // 1000
        self.skipped["idle"] += self.nap_us["_idle"]
        self.skipped["dlps"] -= self.nap_us["_up"]
        self.on_us.update({k: v for k, v in self.nap_us.items() if k[0] != "_"})
        return True

    def rom_bt_pm_check(self):
        """The Bluetooth unit's check(&now, &longest, &sleep), in the place of btmac_pm_check_rom 0x3E4A8 and the patch's 0x204A28, which need the
        link layer: yes if the mode set by btmac_pm_set_power_mode is deep sleep (0), until the next radio event that is known."""
        if self.uc.mem_read(0x2010D4, 1)[0] or self.bt_out: return 0
        radio = [self.hw[n]["at"] for n in ("adv", "conn") if n in self.hw]
        if radio: self.w32(self.arg(2), max(0, min(radio) * LOW_HZ // 1000 - self.low()))
        return 1

    def on_rom_ram(self, uc, access, addr, size, value, _):
        if access == UC_MEM_WRITE: self.app_ram.update(range(addr, addr + size))
        elif addr >= 0x200100 and addr not in self.app_ram and addr not in self.seen_rom_ram:   # below: vector table
            self.seen_rom_ram.add(addr)
            i = bisect.bisect_right(self.ram_syms, addr) - 1
            near = f"{self.syms[self.ram_syms[i]]}+{addr - self.ram_syms[i]:#x}" if i >= 0 else "?"
            self.ev(f"reads ROM-owned RAM {addr:#x} ({near}), never initialised  pc={self.r(UC_ARM_REG_PC):#x}")

    # ---- fake buses: DesignWare I2C and SPI blocks, each device a plain register file (reads give 0 until set)
    def busstate(self, name):
        """tar: address; tx, got: bytes of the open transfer the chip took and gave; rx: receive queue; ptr, rd: SPI register and direction.
        I2C: q: transmit queue; reg: the chips' register pointer; line: (end in cycles, "address" / "data" / "stop", value) on the bus now;
        t: when the last thing on the wire ended; dir: None no open transfer, 0 writing, 1 reading; stop: a stop is due; stuck: a start waits for the bus; abort, raw:
        IC_TX_ABRT_SOURCE, IC_RAW_INTR_STAT; seen: register -> (value, cycle) of the last poll."""
        return self.bus.setdefault(name, {"tar": 0, "tx": [], "got": [], "rx": collections.deque(), "ptr": 0, "rd": 0, "devs": {}, "q": collections.deque(), "reg": 0,
                                          "line": None, "t": 0, "bit": 0, "dir": None, "stop": False, "stuck": False, "abort": 0, "raw": 0, "seen": {}, "polls": 0})

    def flush(self):
        for name, st in self.bus.items():
            if (st["tx"] or st["got"]) and st["dir"] is None:
                dev = f" dev {st['tar']:#04x}" if name[:3] == "I2C" else ""
                self.ev(f"{name}{dev}: wrote [{bytes(st['tx']).hex(' ')}] read [{bytes(st['got']).hex(' ')}]",
                        "bus", bus=name, dev=st["tar"], tx=bytes(st["tx"]).hex(), rx=bytes(st["got"]).hex())
                st["tx"], st["got"] = [], []
        self.pending = None

    # The I2C controller as a master.  Real kernel: every bit takes bus time; what is due is done at the next look at the block, or by an event
    # in self.hw.  Modelled kernel: code takes no time and a transfer none.
    def i2c(self, name, off, w, value):
        st = self.busstate(name)
        self.i2c_sync(name)
        if w:
            st["seen"].clear()
            if off == 0x04:
                if st["line"] or st["q"] or st["dir"] is not None: raise NotModelled(f"{name}: another address (IC_TAR) while a transfer is open")
                st["tar"] = value & 0x3FF
                return 0
            if off == 0x10: return self.i2c_push(name, st, value)
            if off == 0x6C:
                if value & ~1: raise NotModelled(f"{name}: IC_ENABLE = {value:#x}")
                if not value: self.i2c_cut(name, "controller turned off")
            if off in (0x30, 0x88) and value: raise NotModelled(f"{name}: I2C {'interrupts' if off == 0x30 else 'DMA'} (register +{off:#x} = {value:#x})")
            if off in (0x00, 0x14, 0x18, 0x1C, 0x20) and self.i2c_on(name): raise NotModelled(f"{name}: register +{off:#x} is set while the controller is on: the block ignores it")
            return None
        if off == 0x10:
            st["seen"].clear()
            if st["rx"]: return st["rx"].popleft()
            st["raw"] |= RX_UNDER
            return 0
        if off in I2C_CLR:
            st["seen"].clear()
            if off in (0x40, 0x54): st["abort"] = 0
            st["raw"] &= I2C_CLR[off] if off != 0x40 else 0
            return 0
        v = self.i2c_look(name, st, off)
        if v is not None and self.real:
            was, st["seen"][off] = st["seen"].get(off), (v, self.cyc)
            if was and was[0] == v and st["line"]: v = self.i2c_skip(name, st, off, v, self.cyc - was[1])
        return v

    def i2c_on(self, name): return self.r32(I2C_BASE[name] + 0x6C) & 1

    def i2c_look(self, name, st, off):
        if off == 0x70:         # IC_STATUS: activity (5: as master), receive queue full, not empty, transmit queue empty, not full
            busy = st["line"] or st["q"] or st["dir"] is not None
            return (0x21 if busy else 0) | (len(st["q"]) < I2C_TX) << 1 | (not st["q"]) << 2 | bool(st["rx"]) << 3 | (len(st["rx"]) >= I2C_RX) << 4
        if off in (0x2C, 0x34):     # IC_INTR_STAT, IC_RAW_INTR_STAT
            if off == 0x2C: return 0        # no interrupt is let through (IC_INTR_MASK)
            rx, tx = (self.r32(I2C_BASE[name] + r) for r in (0x38, 0x3C))
            return st["raw"] | (len(st["rx"]) > rx) * RX_FULL | (len(st["q"]) <= tx) * TX_EMPTY
        return {0x74: len(st["q"]), 0x78: len(st["rx"]), 0x80: st["abort"]}.get(off, self.i2c_on(name) if off == 0x9C else None)

    skips = True        # False: every poll of a wait for the bus runs, for comparing
    def i2c_skip(self, name, st, off, v, period):
        """A register read again with the same answer and nothing done in between: a wait loop.  Time goes on to the end of what is on the wire
        (or to the next event) instead of running the polls; i2c_polls keeps how many there would have been: a bounded wait of fewer gives up
        on the chip and not here."""
        to = st["line"][0] if self.in_call else min(st["line"][0], self.stop_cyc)
        if not self.skips or to <= self.cyc: return v
        st["polls"] += (to - self.cyc) // max(period, 1)
        self.i2c_polls = max(self.i2c_polls, st["polls"])
        self.cyc = to
        self.i2c_sync(name)
        v = self.i2c_look(name, st, off)
        st["seen"][off] = v, self.cyc - period
        return v

    def i2c_push(self, name, st, value):
        """IC_DATA_CMD: a byte or (bit 8) a read, bit 9: a stop after it."""
        if not self.i2c_on(name): raise NotModelled(f"{name}: a byte for a controller that is off (IC_ENABLE), pc={self.r(UC_ARM_REG_PC):#x} lr={self.r(UC_ARM_REG_LR):#x}")
        if value >> 10: raise NotModelled(f"{name}: IC_DATA_CMD = {value:#x}")
        st["polls"] = 0
        if st["abort"]: return 0        # after an abort the queue takes nothing until IC_CLR_TX_ABRT is read
        if len(st["q"]) >= I2C_TX:
            st["raw"] |= TX_OVER
            self.ev(f"{name}: transmit queue full, byte lost")
            return 0
        if not st["line"] and not st["q"]: st["t"] = self.cyc if self.real else 0
        st["q"].append(value)
        self.i2c_sync(name)
        return 0

    def i2c_sync(self, name):
        """What the bus has done by now."""
        st, now = self.bus[name], self.cyc if self.real else math.inf
        if not st["line"] and not st["q"]: return
        while True:
            if st["line"]:
                if st["line"][0] > now: break
                self.use["bus"] += (st["line"][0] - st["t"]) / 40
                (st["t"], what, v), st["line"] = st["line"], None
                self.i2c_done(name, st, what, v)
            elif st["stop"]: st["line"] = st["t"] + st["bit"], "stop", 0
            elif not st["q"]: break             # an open transfer waits for more with SCL low
            elif st["dir"] != st["q"][0] >> 8 & 1:  # start or repeated start, the address, its acknowledge
                if st["dir"] is None:
                    if self.sda_low or st["stuck"] and not self.i2c_pads():     # no start condition: the bus is not free, or the pads are still
                        st["stuck"], st["t"] = True, self.cyc                   # in the firmware's hands.  Assumed: the block waits, active, without an error
                        break
                    st["stuck"] = False
                    self.i2c_ready(name, st)
                st["line"] = st["t"] + 10 * st["bit"] + self.i2c_stretch.get(st["tar"], 0) * CPU_HZ // 1_000_000, "address", st["q"][0] >> 8 & 1
            else: st["line"] = st["t"] + 9 * st["bit"], "data", st["q"].popleft()      # the queue is empty with its last byte still on the wire
        if st["line"]:      # nobody may look: done by then at the latest
            at = st["line"][0] + (10 * len(st["q"]) + 2) * st["bit"]
            self.hw[name] = {"at": -(-at * 1000 // CPU_HZ), "interval": None, "fire": lambda: self.i2c_sync(name)}
        else: self.hw.pop(name, None)

    def i2c_ready(self, name, st):
        """Before a start: the bus speed from the registers, and the pads."""
        base = I2C_BASE[name]
        speed = self.r32(base) >> 1 & 3
        st["raw"] |= START_DET
        if not self.real: return
        high, low = (self.r32(base + r) for r in ((0x14, 0x18) if speed == 1 else (0x1C, 0x20)))
        if speed not in (1, 2) or not high or not low or self.r32(0x4000035C) >> 15 & 3: raise NotModelled(f"{name}: speed {speed}, SCL counts {high:#x} {low:#x}, or its clock divided")
        st["bit"] = (high + low + I2C_EXTRA) * CPU_HZ // 40_000_000
        if not self.i2c_pads(): raise NotModelled(f"{name} starts a transfer, but a pad of {I2C_PADS} is not its (Pinmux_Config; Pad_Config: PAD_PINMUX_MODE, PAD_IS_PWRON, PAD_PULL_UP)")

    def i2c_pads(self):
        """Both pads lead to the controller, powered and with their pull-ups (R09; not looked at in the modelled kernel)."""
        return not self.real or not self.rt09 or all(self.uc.mem_read(0x40000280 + pad, 1)[0] == fn and
            self.aon.get(PAD_REG[pad], 0) & (PAD_POWER | PAD_PINMUX | PAD_PULL | PAD_PULL_DOWN) == PAD_POWER | PAD_PINMUX | PAD_PULL for pad, fn in I2C_PADS)

    def i2c_done(self, name, st, what, v):
        """The end of an address, a byte or a stop on the wire."""
        if what == "address":
            if self.i2c_refused(st, 0): return self.i2c_abort(name, st, 1)      # ABRT_7B_ADDR_NOACK
            st["dir"] = v
        elif what == "stop":
            st["dir"], st["stop"] = None, False
            st["raw"] |= STOP_DET
            self.flush()
        elif v & 0x100:
            b = self.i2c_give(name, st)
            st["got"].append(b)
            if len(st["rx"]) < I2C_RX: st["rx"].append(b)
            else:
                st["raw"] |= RX_OVER
                self.ev(f"{name}: receive queue full, byte lost")
        else:
            if self.i2c_refused(st, len(st["tx"]) + 1, v & 0xFF): return self.i2c_abort(name, st, 8)      # ABRT_TXDATA_NOACK
            self.i2c_take(name, st, v & 0xFF)
            st["tx"].append(v & 0xFF)
        if what == "data" and v & 0x200: st["stop"] = True

    def i2c_abort(self, name, st, source):
        """No acknowledge: the block empties its queue, makes the stop by itself and takes nothing more until the abort is cleared."""
        if st["dir"] is None: st["dir"] = 0
        st["abort"], st["stop"] = source, True
        st["raw"] |= TX_ABRT
        st["q"].clear()
        self.ev(f"{name} dev {st['tar']:#04x}: no acknowledge", "nack", bus=name, dev=st["tar"], tx=bytes(st["tx"]).hex(), rx=bytes(st["got"]).hex())

    def i2c_nack(self, addr, times=1, reg=None, byte=None):
        """Fault: the chip at addr refuses a byte of its next transfers.  byte: 0 the address, 1 the register number, 2.. the data; reg: only of
        transfers that start with this register number (byte then 1 if not given)."""
        self.i2c_faults.append([addr, times, reg, byte if byte is not None else int(reg is not None)])

    def i2c_refused(self, st, n, b=None):
        if not n and (st["tar"] in self.absent or self.rt09 and st["tar"] not in I2C_RT09): return True
        for f in self.i2c_faults:
            if f[0] == st["tar"] and f[3] == n and f[2] in (None, (st["tx"] + [b])[0]):
                f[1] -= 1
                if not f[1]: self.i2c_faults.remove(f)
                return True
        return False

    def i2c_cut(self, name, why):
        """The controller stops in the middle of whatever it does: both queues are lost, and the byte on the wire.  What the block does with that
        byte is not known: the SDK says nothing; the block's own manual, as far as remembered, lets it finish but forbids a new address and a
        restart until IC_ENABLE_STATUS says off, which no firmware here waits for.  Taken: the worst case."""
        st = self.busstate(name)
        self.i2c_sync(name)
        if st["line"] or st["q"] or st["dir"] is not None:
            what = st["line"][1] if st["line"] else "nothing"
            self.i2c_cuts.append((self.us() // 1000, st["tar"], bytes(st["tx"]), bytes(st["got"]), what))
            self.ev(f"{name} dev {st['tar']:#04x}: transfer CUT OFF ({why}) with {what} on the wire and {len(st['q'])} bytes waiting", "cut")
            st["dir"] = None
            self.flush()
        st["line"], st["dir"], st["stop"], st["stuck"] = None, None, False, False
        st["q"].clear(); st["rx"].clear(); st["seen"].clear()
        self.hw.pop(name, None)

    def i2c_off(self, why):
        """The controllers lose their state (reset, deep sleep).  SCL stops at once: a chip in the middle of a 0 bit, or of an acknowledge, goes on
        holding SDA low until it is clocked on (I2C specification 3.1.16)."""
        for name, st in self.bus.items():
            if name[:3] == "I2C":
                self.i2c_sync(name)
                if st["line"] and st["line"][1] != "stop":
                    end, what, v = st["line"]
                    left = min(8, (end - self.cyc - 1) // st["bit"])        # whole bits still to come; 0: the acknowledge
                    if what == "data" and v & 0x100:
                        ones = self.i2c_give(name, st) << 1 | 1             # the byte, then SDA free for our acknowledge
                        while left and not ones >> left & 1: self.sda_low, left = self.sda_low + 1, left - 1
                    elif not left: self.sda_low = 1
                self.i2c_cut(name, why)
                st["abort"] = st["raw"] = 0
            st["tar"] = 0
            st["rx"].clear()

    def i2c_regs(self, st):
        regs = st["devs"].setdefault(st["tar"], {})
        if self.rt09 and st["tar"] == MP2662 and not regs: regs.update(enumerate(MP2662_REGS))
        return regs

    def i2c_give(self, name, st):
        """The chip's next byte."""
        regs, at = self.i2c_regs(st), (st["tar"], st["reg"])
        v = regs.get(st["reg"], 0) | ID_BITS.get(at, 0)
        # R09 image, MP2662 status: revision; on the charger power good (the image: 0x8291B8) and charging or done (0x829270, 0x8294A4),
        # neither with charging disabled (register 01 bit 3)
        if at == (MP2662, 0x08) and self.rt09:
            v = 0x40 | (0x02 | (0 if regs[1] & 8 else 0x18 if self.charged else 0x10) if self.charging else 0)
        if st["tar"] == ACCEL: v = self.lis.read() if self.lis else self.accel_read(st, v)
        if st["tar"] == PPG: v = self.ppg_read(st, v)
        if st["tar"] == VC30 and self.rt09: v = self.vc30_read(st, v)
        st["reg"] += 1
        return v

    def i2c_take(self, name, st, b):
        """The chip takes a byte: the first of a transfer selects the register."""
        regs, lis = self.i2c_regs(st), self.lis if st["tar"] == ACCEL else None
        if lis: lis.write(b) if st["tx"] else lis.select(b)
        elif st["tx"]:
            if st["tar"] == VC30 and self.rt09: self.vc30_write(regs, st["reg"], b)
            elif st["tar"] == MP2662 and self.rt09: self.mp2662_write(regs, st["reg"], b)
            else: regs[st["reg"]] = b
            st["reg"] += 1
        else: st["reg"] = b

    def mp2662_write(self, regs, reg, b):
        """Register write as the datasheet has it: 08 and the fault bits of 09 are read-only, 02 bit 7 puts every register
        back to its reset value and clears itself, 02 bit 6 (watchdog kick) clears itself.  0A: the datasheet calls it not
        accessible, yet the image sets its bit 2 at boot (0x829182) and reads e4 back on a real part or not; stored here.
        shortcut: the chip's I2C watchdog (40 s at reset, then the registers reset) is not timed; the image turns it off
        201 ms after boot (05 = 1a).  Time it if an image ever leaves it on."""
        if reg == 0x02 and b & 0x80:
            regs.update(enumerate(MP2662_REGS))
            return self.tally("charger", self.charger_draws(regs))
        if reg == 0x02: b &= ~0x40
        if reg == 0x09: b = b & 0xC0 | regs[9] & 0x3F
        if reg != 0x08 and reg < len(MP2662_REGS): regs[reg] = b
        self.tally("charger", self.charger_draws(regs))

    def accel_read(self, st, v):
        """RY02.  Fake motion: 1 g of gravity turning around the ring's axis, as if the ring spins on a finger (or lying still)."""
        reg = st["reg"] & 0x7F
        if reg == 0x39:                                 # CLICK_SRC, cleared by reading it
            v, self.click_src = self.click_src, 0
            return v
        if reg == 0x2F:                                 # FIFO_SRC: samples waiting (max 31), bit 5 = empty
            n = min(31, (self.now - self.accel_drained) * ACCEL_HZ // 1000)
            self.accel_drained = self.now
            return n or 0x20
        if st["tx"] and st["tx"][0] & 0x80:             # auto-increment burst: status at 0x27, then X, Y, Z
            reg = (st["tx"][0] & 0x7F) + len(st["got"])
        if reg == 0x27: return 0x0F                     # new X, Y and Z data available
        if 0x28 <= reg <= 0x2D:
            i, k = reg - 0x28, self.accel_k
            if i == 5: self.accel_k += 1
            mg = (1000 * math.cos(k * 0.25), 1000 * math.sin(k * 0.25), 60 * math.sin(k * 1.7)) if self.moving() else self.lie
            if self.walk_hz and self.moving():         # made up: gravity along Y with a 0.4 g bounce per step, half that across
                w = 2 * math.pi * self.walk_hz * k / ACCEL_HZ
                mg = (200 * math.sin(w / 2), -1000 + 400 * math.sin(w), 100)
            if self.recording: mg = self.recording[k % len(self.recording)]
            mg = mg[i // 2]
            raw = (int(mg // 8) << 6) & 0xFFFF          # 10-bit left-justified, 8 mg per step at +-4 g
            return raw >> 8 if i % 2 else raw & 0xFF
        return v

    def us(self): return self.cyc * 1_000_000 // CPU_HZ if self.real else self.now * 1000

    def accel_mg(self, t):
        """R09: accel_read's motion in mg at t microseconds; a recording runs on in time whether or not it is read."""
        if self.recording: return self.recording[(t - self.rec_from) * ACCEL_HZ // 1_000_000 % len(self.recording)]
        if self.accel_constant(t): return self.lie
        s = t / 1e6
        if self.walk_hz:
            w = 2 * math.pi * self.walk_hz * s
            return 200 * math.sin(w / 2), -1000 + 400 * math.sin(w), 100
        return 1000 * math.cos(6.25 * s), 1000 * math.sin(6.25 * s), 60 * math.sin(42.5 * s)

    def accel_constant(self, t): return len(self.recording) == 1 if self.recording else self.still and t >= self.turning * 1000

    def accel_line(self, level):
        """The accelerometer's INT1 on its GPIO: the level shows in the input register, an edge the pin is set to latches.  With no
        pad on the pin the block sees low, and an edge when a pad of high level is connected (aon_write).  That is an assumption with
        a reason: stock's wake handler (0x831B04) only clears the pad's status, the motion comes by this interrupt."""
        bit = 1 << ACCEL_PIN
        if self.dlps or not self.pad_of(ACCEL_PIN): return      # in deep sleep the pad's wake-up looks at the level (wake_cause)
        inten, mask, edge, high, both = (self.r32(0x40001000 + off) & bit for off in (0x30, 0x34, 0x38, 0x3C, 0x68))
        if inten and not edge: raise NotModelled(f"GPIO {ACCEL_PIN} with a level interrupt: only edges are modelled")
        if not inten or not both and level != bool(high): return
        if mask: self.gpio_int |= bit       # waits for the mask to go (gpio)
        else: self.raise_pin(ACCEL_PIN)

    def accel_regs(self):
        return next((st["devs"][ACCEL] for st in self.bus.values() if ACCEL in st["devs"]), {})

    def click(self, mg=4000):
        """One jolt of mg.  Our model of a LIS3DH click detector, not the chip: a jolt above CLICK_THS (31 mg a step
        at +-4 g) sets the single-click bit if CLICK_CFG enables single clicks.  Jolts within TIME_LATENCY of that
        one are ignored; the next one up to TIME_WINDOW later also sets the double-click bit if double clicks are
        enabled then (1 step = 1/25 s).  Either raises the interrupt pin when CTRL_REG3 routes clicks to it.
        CLICK_SRC keeps its bits until it is read, latched or not.  R09: nothing, its accelerometer feels the motion itself."""
        if self.lis: return
        regs = self.accel_regs()
        cfg, step = regs.get(0x38, 0), 1000 // ACCEL_HZ
        gap = self.now - self.last_tap if self.last_tap is not None else None
        if mg <= (regs.get(0x3A, 0) & 0x7F) * 4000 // 128 or gap is not None and gap < regs.get(0x3C, 0) * step: return
        double = cfg & 0x2A and gap is not None and gap <= (regs.get(0x3C, 0) + regs.get(0x3D, 0)) * step
        src = (0x50 if cfg & 0x15 else 0) | (0x60 if double else 0)     # IA | SCLICK, IA | DCLICK
        self.last_tap, self.click_src = None if double else self.now, self.click_src | src
        self.ev(f"tap: CLICK_SRC {self.click_src:#04x}", "irq")
        if src and regs.get(0x22, 0) & 0x80: self.raise_pin(22)

    def tap(self, at_ms):
        """Schedule one tap on the ring."""
        if self.lis: raise NotModelled("a tap on the R09: its accelerometer's tap detection has no model")
        self.hw[f"tap{at_ms}"] = {"at": at_ms, "interval": None, "fire": self.click}

    def wear(self, from_ms):
        """The ring is on a moving finger from then on: the fake motion changes 250 mg between samples, which is
        a jolt above the stock CLICK_THS of 5 (156 mg) on every sample."""
        self.hw["wear"] = {"at": from_ms, "interval": 1000 // ACCEL_HZ, "fire": lambda: self.moving() and self.click(250), "keep": True}

    def moving(self): return not self.still or self.now < self.turning

    def turn(self, deg, ms=3000):
        """A sleeper turns over: the ring moves for ms (the spinning motion), then lies still again with gravity deg from
        the Z axis.  Made up; the firmware takes a ring with no motion at all for 150 minutes as taken off (0x84434C)."""
        self.lie = (0, round(1000 * math.sin(math.radians(deg))), round(1000 * math.cos(math.radians(deg))))
        self.turning = self.now + ms
        self.click(250)

    def ppg_read(self, st, v):
        """Fake pulse: every 24-bit light reading is a steady level with a 1% ripple at PULSE_BPM."""
        wave = lambda ms: int(PPG_DC * (1 + 0.01 * math.sin(2 * math.pi * PULSE_BPM / 60 * ms / 1000)))
        reg = st["reg"]
        if reg == 0x40 and self.light:
            # Replay: the queue as the ring's (recordings: 50 entries a second, each read entry leaves it; the drain
            # 0x8302C0 keeps one pair back).  shortcut: 32 deep as the fake, the chip holds 64 (the drain's overflow branch).
            made, read = self.now // 20, self.ppg_bytes // 3
            self.ppg_gone = max(self.ppg_gone, made - read - 32)
            return max(0, made - read - self.ppg_gone)
        if reg == 0x40:                                 # samples waiting in the 25 Hz queue
            n = min(32, (self.now - self.ppg_drained) * 25 // 1000)
            self.ppg_drained = self.now
            return n
        if st["tx"] and st["tx"][0] == 0x41:            # queue data, 3 bytes per sample, 40 ms apart
            self.ppg_bytes += 1
            if self.light: return self.light[(self.ppg_bytes - 1) // 3 % len(self.light)] >> 8 * ((self.ppg_bytes - 1) % 3) & 0xFF
            return wave(int((self.ppg_bytes - 1) // 3 * PPG_STEP_MS)) >> 8 * ((self.ppg_bytes - 1) % 3) & 0xFF
        for first, last in ((0x02, 0x0D), (0xBC, 0xCA)):
            if first <= reg <= last: return wave(self.now) >> 8 * ((reg - first) % 3) & 0xFF
        return v

    def vc30_read(self, st, v):
        reg, regs = st["reg"], st["devs"][VC30]
        if reg < 2: return (0x25, 0x10)[reg]            # the IDs of the variant whose result block has the NTC fields
        if reg >= 0xFF: return self.vc30_fifo[(regs.get(0xFE, 0) + reg - 0xFF) % 0x80]    # from the read index
        if not any(reg in r for r in VC30_REGS): raise NotModelled(f"optical chip: read of register {reg:#x}")
        if reg == 5:            # two counters of its oscillator, which the driver measures against an RTC it takes as 32000 Hz and wants at 19901..19999 Hz
            osc = int(self.us() * 0.01995 * LOW_HZ / 32000) & 0xFFFF
            regs.update(enumerate(struct.pack(">2H", osc, osc), 5))
        return regs.get(reg, 0)

    def vc30_write(self, regs, reg, b):
        if reg == 0x7B: self.vc30_work(regs, b)
        elif reg != 0xFE and reg not in VC30_REGS[1]: raise NotModelled(f"optical chip: register {reg:#x} = {b:#x}")
        regs[reg] = b

    def vc30_work(self, regs, b):
        """Register 7B: a5 then 5a starts the measurement, a5 then 00 stops it, empties the queue and
        puts the setting back to its reset values, taken as 0: stock's restart (0x83740C) reads 40..57, stops, and writes them all back, and it
        leaves slot 1 on after a blood oxygen measurement, which without a reset would spoil every heart rate after it."""
        if b not in (0xA5, 0x5A, 0x00): raise NotModelled(f"optical chip: register 0x7b = {b:#x}")
        if b == 0xA5: return
        self.hw.pop("vc30", None)
        self.vc30_k = self.vc30_w = 0
        if not b:
            for reg in VC30_REGS[1]: regs.pop(reg, None)
        if b == 0x5A:
            r = lambda i: regs.get(i, 0)
            if r(0x55) not in (0, 0xBE) or r(0x48) & 0x80 and r(0x4A) != 0x0B:
                raise NotModelled(f"optical chip: temperature gain {r(0x55):#x} or proximity LED {r(0x4a):#x}")
            self.vc30_t0 = self.us()
            self.vc30_arm(regs)

    def vc30_arm(self, regs):
        """The next frame: (4D:4E + 1) ticks of 20 kHz a sample, 4F + 1 samples a slot.  It runs on through a reset of the ring's chip."""
        at = self.vc30_t0 + (self.vc30_k + 1) * (regs.get(0x4F, 0) + 1) * (regs.get(0x4D, 0) * 256 + regs.get(0x4E, 0) + 1) * 50
        self.hw["vc30"] = {"at": -(-at // 1000), "interval": None, "fire": lambda: self.vc30_frame(regs)}

    def vc30_frame(self, regs):
        """One frame into the 128-byte circular queue: for each sample time one light sample of each slot that is on (40, 44, bit 7), then what
        53 asks for: two extra channels, proximity.  Then the registers the driver reads on the interrupt: status, queue write
        index and the 17-byte result block: light level of each slot at 4 and 5 (stock compares the top four bits with the window, 0x8374C6),
        proximity byte at 6, the NTC's resistance over 10 kOhm (B = 3380) at 13..16.  Its other bytes stay 0 and the extra channels 1000: what they are is not known."""
        r = lambda i: regs.get(i, 0)
        n, step, slots = r(0x4F) + 1, (r(0x4D) * 256 + r(0x4E) + 1) * 50, [a for a in (0x40, 0x44) if r(a) & 0x80]
        t = self.vc30_t0 + self.vc30_k * n * step
        light = [self.vc30_light(regs, a, t + (i + 1) * step) for i in range(n) for a in slots]
        prox = VC30_PROX[self.on_finger] if r(0x48) & 0x80 else 0
        self.use["optic on"] += n * step
        for a in slots: self.use["led red" if r(a + 1) >> 6 else "led green"] += n * ((r(a + 2) & 0x7F) + 1)
        if r(0x48) & 0x80: self.use["led proximity"] += (r(0x4A) & 0x7F) + 1       # assumed: once a frame, as it comes in the queue
        frame = light + [v for bit, v in ((0x80, 1000), (0x40, 1000), (0x20, prox)) if r(0x53) & bit]
        for b in struct.pack(f">{len(frame)}H", *frame):
            self.vc30_fifo[self.vc30_w] = b
            self.vc30_w = (self.vc30_w + 1) % 0x80
        self.vc30_k += 1
        # 50 + 1 frames an interrupt; 52: which there are.  Bit 0: a slot's newest sample is outside the window in 51 (top four bits, high and
        # low limit); the driver then steps LED current and gain.  Bits 1, 3, 4, 5 (ambient, overload, skip, extra data) never come here
        last = light[len(light) - len(slots):] + [0, 0]
        off = any(not r(0x51) & 15 <= v >> 12 <= r(0x51) >> 4 for v in last[:len(slots)])
        status = (4 if self.vc30_k % (r(0x50) + 1) == 0 else 0) | off
        ntc = round(10000 * math.exp(3380 * (1 / (self.skin_c + 273.2) - 1 / 298.15))) if r(0x55) else 0     # + 0.05: the firmware cuts to a tenth
        regs.update(enumerate(struct.pack(">BxB", status & r(0x52), self.vc30_w), 2))
        regs.update(enumerate(struct.pack(">4x3B6x2H", last[0] >> 8, last[1] >> 8, prox >> 8, ntc, 10000 if r(0x55) else 0), 9))
        self.vc30_arm(regs)
        if status & r(0x52) & 4 and (self.dlps or self.r32(0x40001030) >> VC30_PIN & 1): self.raise_pin(VC30_PIN)

    def vc30_light(self, regs, slot, t):
        """A light sample at t microseconds.  Assumed: proportional to the LED's current (code + 1) and to gain step and gain field; the shares of
        pulse, breath, motion and ambient light are Emu's attributes."""
        r = lambda i: regs.get(slot + i, 0)
        scale = (r(2) + 1) / 65 * max((r(0) >> 4 & 7) * ((r(3) >> 4) + 1), 0.5) / 10
        red = (110 - self.spo2) / 25 if r(1) >> 6 == 1 else 1       # the usual straight line: blood oxygen = 110 - 25 * (red's pulse / infrared's)
        v = 0.03
        if self.on_finger:
            breath = self.breath * math.sin(2 * math.pi * self.breath_rpm * t / 60e6)
            v = 1 + self.perfusion * red * self.pulse(t) * (1 + breath) + self.perfusion * breath
        if self.artefact: v += self.artefact * sum(a * b for a, b in zip(self.accel_mg(t), (0.5, 0.3, 0.8))) / 1000
        return max(0, min(0xFFFF, int(LIGHT_DC * scale * v + self.ambient)))

    def pulse(self, t):
        """The pulse wave at t microseconds, about -1..1.  self.beats: when each beat began, for comparing; the interval between two is 60 s /
        PULSE_BPM with a random part that gives successive ones a root mean square difference of rmssd_ms."""
        if not self.beats or t > self.beats[-1] + 10_000_000: self.beats.append(t)
        while self.beats[-1] <= t: self.beats.append(self.beats[-1] + 60e6 / PULSE_BPM + self.beat_rng.gauss(0, self.rmssd_ms * 1000 / math.sqrt(2)))
        i = bisect.bisect_right(self.beats, t)
        if not i: return 0.0
        x = 2 * math.pi * (t - self.beats[i - 1]) / (self.beats[i] - self.beats[i - 1])
        return (math.sin(x) + 0.35 * math.sin(2 * x + 0.5)) / 1.15       # a quick rise, a slow fall with a second bump

    def spi(self, name, off, w, value):
        st = self.busstate(name)
        regs = st["devs"].setdefault(0, {})
        if w:
            if off != 0x60: return None
            self.pending = name
            b, out = value & 0xFF, 0
            if not st["tx"]: st["ptr"], st["rd"] = b & 0x7F, b & 0x80       # first byte: register, top bit = read
            else:
                if st["rd"]: out = regs.get(st["ptr"], 0)
                else: regs[st["ptr"]] = b
                st["ptr"] += 1
            st["tx"].append(b); st["rx"].append(out); st["got"].append(out)
            return 0
        if off == 0x60: return st["rx"].popleft() if st["rx"] else 0
        if off == 0x28: return 0x6 | (0x8 if st["rx"] else 0)
        if off == 0x24: return len(st["rx"])
        return {0x20: 0}.get(off)

    def adc(self, name, off, w, value):
        if w: return None
        if off == 0x0C: return self.r32(0x4001000C) | 0x1F0000     # every "conversion done" flag is always set
        if 0x30 <= off < 0x50:
            # R09 image: the inverse of its own conversion (0x828896, no calibration: mV = (raw * 0.2511 - 32.7247) * 4.845161)
            raw = round((self.battery_mv / 4.845161 + 32.7247) / 0.2511) if self.rt09 else ADC_RAW
            self.use["adc readings"] += 1
            self.ev(f"ADC sample read -> {raw:#x}", "adc")
            return raw
        return None

    def irq(self, name, slot):
        if self.real:       # vector slot n is exception n; the NVIC decides when it runs
            if slot in SHARED_VEC: self.tim_int.add(name)
            self.pend(SHARED_VEC.get(slot, slot))
            return
        handler = self.r32(0x200000 + 4 * slot)
        if handler: self.spawn("irq:" + name, handler, stack=0x1000)
        else: self.ev(f"IRQ {name}: no handler in vector slot {slot}")

    def pad_of(self, pin):
        """The AON register of the pad that leads to the GPIO: powered, in pinmux mode, function GPIO; None: no pad does.  The open-drain
        charger line also needs its pull-up.  Not looked at in the modelled kernel: stock's optical pad (0x21) is in software mode until
        the first deep sleep's exit callback changes it."""
        if not self.real: return True
        for pad, reg in enumerate(PAD_REG):
            v = self.aon.get(reg, 0)
            if pad_gpio(pad) == pin and self.uc.mem_read(0x40000280 + pad, 1)[0] == DWGPIO and v & PAD_PINMUX and v & PAD_POWER:
                if pin == CHARGER_PIN and v & (PAD_PULL | PAD_PULL_DOWN) != PAD_PULL: raise NotModelled(f"GPIO {pin} floats: an open-drain line and no pull-up on its pad")
                return reg

    def raise_pin(self, pin):
        """A pulse on a pin's line, away from its level at rest."""
        if self.dlps:
            pad, high = self.wake_pads.get(pin, (0, None))
            if high == (pin != CHARGER_PIN): self.pads_hit.add(pad)
            return self.ev(f"GPIO pin {pin}: pulse in deep sleep, " + ("wakes the chip" if pad in self.pads_hit else "lost: its pad does not wake"), "irq", pin=pin)
        if self.r32(0x40001030) >> pin & 1 and not self.pad_of(pin):
            return self.ev(f"GPIO pin {pin}: pulse lost, no pad leads to the pin", "irq", pin=pin)
        self.ev(f"GPIO pin {pin} interrupt raised", "irq", pin=pin)
        self.gpio_int |= 1 << pin
        self.irq(f"GPIO{pin}", GPIO_GROUP_VEC[pin % 4])

    def gpio(self, name, off, w, value):
        if w:
            if off == 0x4C: self.gpio_int &= ~value     # end-of-interrupt
            if off in (0x00, 0x04) and value & 3 << 20 and self.rt09: raise NotModelled("the I2C pads driven as GPIO 20 / 21: only by hand through the pads (Pad_Config, PAD_SW_MODE)")
            if off == 0x34 and self.lis and self.gpio_int & self.r32(0x40001034) & ~value & 1 << ACCEL_PIN: self.irq(f"GPIO{ACCEL_PIN}", GPIO_GROUP_VEC[ACCEL_PIN % 4])
            return None
        if off == 0x40: return self.gpio_int & self.r32(0x40001030) & ~self.r32(0x40001034)
        if off == 0x44: return self.gpio_int
        if off == 0x50:
            for pin in (CHARGER_PIN, ACCEL_PIN, VC30_PIN):
                if self.rt09 and self.r32(0x40001030) >> pin & 1 and not self.pad_of(pin):
                    raise NotModelled(f"GPIO {pin} is read with its interrupt on, but no pad leads to it (Pad_Config: PAD_PINMUX_MODE, PAD_IS_PWRON; Pinmux_Config: DWGPIO)")
        if off == 0x50 and self.lis:        # pin levels; the charger's line rests high on its pull-up
            return self.r32(0x40001050) & ~(1 << ACCEL_PIN) | self.lis.int1 << ACCEL_PIN | bool(self.pad_of(CHARGER_PIN)) << CHARGER_PIN
        return None

    def hwtimer(self, name, off, w, value):
        if off == 0x10 and not w: return int(name in self.tim_int)     # interrupt status (the TIM4/5 dispatcher reads it)
        if off == 0x0C: self.tim_int.discard(name)                      # end of interrupt
        if w and off == 0x08 and value & 1 and name not in TIMER_VEC: raise NotModelled(f"{name} started: only {', '.join(TIMER_VEC)} are modelled")
        if w and off == 0x08:                           # control: bit0 enable, bit2 interrupt masked
            load = self.r32(next(b for b, n in self.periph if n == name))
            if value & 1 and not value & 4:
                ms = max(1, (load + 1) * 1000 // CPU_HZ)
                self.hw[name] = {"at": self.now + ms, "interval": ms, "fire": lambda: self.irq(name, TIMER_VEC[name])}
                if self.tim_ms.get(name) != ms: self.ev(f"{name} periodic interrupt every {ms}ms")      # not at every restore after deep sleep
                self.tim_ms[name] = ms
            else:
                self.hw.pop(name, None)
                self.tim_ms.pop(name, None)
        return None

    # ---- run loop
    def run(self, limit_ms):
        if self.real: return self.run_real(limit_ms)
        spins = 0
        while True:
            if self.now >= min(self.wdg_due()):
                self.wdg_fire()
                continue
            if self.cur is None:
                if not self.schedule(limit_ms): return
            self.romcall = False
            try:
                self.uc.emu_start(self.r(UC_ARM_REG_PC) | 1, UNTIL, count=SLICE)
            except UcError as e:
                self.ev(f"CRASH {e}: pc={self.r(UC_ARM_REG_PC):#x} lr={self.r(UC_ARM_REG_LR):#x} sp={self.r(UC_ARM_REG_SP):#x}")
                if not self.cur or self.cur.name == "HardFault": return     # a fault in the fault handler: lockup
                self.hardfault()
                continue
            if not self.romcall:
                if self.cur.name == "HardFault" and self.uc.mem_read(self.r(UC_ARM_REG_PC), 2) == SPIN:
                    self.hang("HardFault: b . in the handler")
                    self.cur = None
                    continue
                spins += 1
                if spins == 3:
                    self.ev(f"STUCK: {3 * SLICE} instructions without a ROM call, pc={self.r(UC_ARM_REG_PC):#x} lr={self.r(UC_ARM_REG_LR):#x}")
                    return
                continue
            spins = 0
            self.dispatch(self.r(UC_ARM_REG_PC))

    def hardfault(self):
        """Exception entry as on a Cortex-M0+ for a task (thread mode, PSP): r0-r3, r12, lr, pc, xpsr stacked below the
        task's sp, the handler from RAM vector slot 3 runs on its own stack with lr = EXC_RETURN 0xFFFFFFFD."""
        frame = self.r(UC_ARM_REG_SP) - 32
        regs = [self.r(r) for r in REGS[:4]] + [self.r(UC_ARM_REG_R12), self.r(UC_ARM_REG_LR), self.r(UC_ARM_REG_PC), 1 << 24]
        self.uc.mem_write(frame, struct.pack("<8I", *regs))
        self.uc.reg_write(UC_ARM_REG_PSP, frame)
        self.tasks.remove(self.cur)
        self.cur = None
        kept = {r: self.r(r) for r in REGS[4:12]}          # r4-r11: exception entry leaves them as they were
        self.spawn("HardFault", self.r32(0x20000C), stack=0x400)
        self.tasks[-1].ctx.update(kept | {UC_ARM_REG_LR: 0xFFFFFFFD})

    def rom_HardFault_Handler(self):
        """Model: the stock fault handling ends in a chip reset (the real ring restarts); the ROM's handler is not available."""
        self.reset()
        return BLOCK

    # ---- Cortex-M0+ exceptions (real-kernel mode).  Unicorn runs msr/mrs, cps and wfi but takes no exception: no
    # stacking, no EXC_RETURN, no NVIC, no SysTick.  This layer does what the core and the NVIC do, at translation-block
    # boundaries (cps, msr and isb end a block, so a pend or an unmask takes effect right after them).
    def exc_reset(self):
        self.bt_out, self.bt_exit = collections.deque(), collections.deque()
        self.sysreset, self.stop_cyc, self.idle_tcb = False, 0, None
        # radio_nap: account() at this wake-up for the radio; what the last one took; what the last two took, and when to look again
        self.woke = self.nap_last = self.nap_us = None
        self.nap_until = 0
        self.cpu_reset()

    def cpu_reset(self):
        self.exc_pend, self.exc_active, self.nv_en, self.exc_live = set(), [], 0, False
        self.st_next, self.st_flag, self.idle_passes = None, False, 0       # SysTick: cycle of its next wrap while it runs; COUNTFLAG
        self.no_sleep = False       # the last idle pass did not end in deep sleep
        self.st_left = 0            # its count while it is stopped; writing it clears it
        for reg, v in ((UC_ARM_REG_XPSR, 1 << 24), (UC_ARM_REG_CONTROL, 0), (UC_ARM_REG_PRIMASK, 0), (UC_ARM_REG_MSP, 0x203800)):
            self.uc.reg_write(reg, v)

    def pend(self, n, on=True):
        """Set or clear exception n pending (None: only recheck); exc_live = something pending is enabled, which the
        per-block check reads instead of the full rule."""
        if n is not None: (self.exc_pend.add if on else self.exc_pend.discard)(n)
        self.exc_live = any(n < 16 or self.nv_en >> (n - 16) & 1 for n in self.exc_pend)

    def exc_prio(self, n):
        """Priority of exception n, lower wins: NMI -2, HardFault -1, SVCall / PendSV / SysTick from SHPR2/3, IRQs
        from NVIC_IPR.  The M0+ keeps 2 bits."""
        if n <= 3: return n - 4
        return self.uc.mem_read(SCS + {11: 0xD1F, 14: 0xD22, 15: 0xD23}.get(n, 0x400 + n - 16), 1)[0] & 0xC0

    def exc_ready(self):
        """The pending exception the core takes now, or None: enabled, and above the running priority (PRIMASK = 0)."""
        if not self.exc_live: return None
        cur = min((self.exc_prio(a) for a in self.exc_active), default=256)
        if self.r(UC_ARM_REG_PRIMASK): cur = min(cur, 0)
        n = min((n for n in self.exc_pend if n < 16 or self.nv_en >> (n - 16) & 1), key=lambda n: (self.exc_prio(n), n), default=None)
        return n if n is not None and self.exc_prio(n) < cur else None

    def exc_enter(self, n):
        """Entry: r0-r3, r12, lr, pc, xPSR onto the active stack (8-byte aligned; xPSR bit 9 = one padding word), handler
        mode on MSP, lr = EXC_RETURN, pc = the vector at VTOR + 4n."""
        if n != 15: self.no_sleep = False
        handler, ctrl, sp = bool(self.exc_active), self.r(UC_ARM_REG_CONTROL), self.r(UC_ARM_REG_SP)
        frame = (sp - 32) & ~7
        regs = [self.r(r) for r in (UC_ARM_REG_R0, UC_ARM_REG_R1, UC_ARM_REG_R2, UC_ARM_REG_R3, UC_ARM_REG_R12, UC_ARM_REG_LR, UC_ARM_REG_PC)]
        self.uc.mem_write(frame, struct.pack("<8I", *regs, self.r(UC_ARM_REG_XPSR) & ~0x200 | 1 << 24 | (0x200 if sp & 4 else 0)))
        self.uc.reg_write(UC_ARM_REG_SP, frame)
        self.uc.reg_write(UC_ARM_REG_IPSR, n)               # handler mode: SP is MSP from here
        self.uc.reg_write(UC_ARM_REG_CONTROL, ctrl & ~2)
        self.uc.reg_write(UC_ARM_REG_LR, 0xFFFFFFF1 if handler else 0xFFFFFFFD if ctrl & 2 else 0xFFFFFFF9)
        self.pend(n, False); self.exc_active.append(n)
        self.stats[f"exception {n}"] += 1
        self.uc.reg_write(UC_ARM_REG_PC, self.r32(self.r32(SCS + 0xD08) + 4 * n) & ~1)

    def exc_return(self, excret):
        """A branch to EXC_RETURN in handler mode: unstack from MSP or PSP (bit 2), back to thread or handler mode."""
        n = self.exc_active.pop()
        assert self.r(UC_ARM_REG_IPSR) == n, f"exception return from {self.r(UC_ARM_REG_IPSR)}, active {n}"
        if excret & 4: self.uc.reg_write(UC_ARM_REG_CONTROL, self.r(UC_ARM_REG_CONTROL) | 2)
        sp = self.r(UC_ARM_REG_PSP if excret & 4 else UC_ARM_REG_MSP)
        *regs, xpsr = struct.unpack("<8I", self.uc.mem_read(sp, 32))
        self.uc.reg_write(UC_ARM_REG_XPSR, xpsr & ~0x200)  # flags and IPSR; IPSR 0 = thread mode, SP the bank CONTROL picks
        self.uc.reg_write(UC_ARM_REG_SP, sp + 32 + (4 if xpsr & 0x200 else 0))
        for reg, v in zip((UC_ARM_REG_R0, UC_ARM_REG_R1, UC_ARM_REG_R2, UC_ARM_REG_R3, UC_ARM_REG_R12, UC_ARM_REG_LR, UC_ARM_REG_PC), regs):
            self.uc.reg_write(reg, v)

    def on_block(self, uc, addr, size, _):
        if addr >= EXC_PAGE: return uc.emu_stop()          # EXC_RETURN 0xFFFFFFF9 / 0xFFFFFFFD (0xFFFFFFF1 is UNTIL)
        if size == 2 and 3 in self.exc_active and not self.hung and uc.mem_read(addr, 2) == SPIN:   # only NMI is above
            self.hang("HardFault: b . in the handler")
            return uc.emu_stop()
        self.cyc += size >> 1   # shortcut: one cycle per 16-bit instruction (the M0+ takes 2 for loads and taken branches); calibrate if timing gets close
        if not self.in_call and (self.cyc >= self.stop_cyc or self.exc_live and self.exc_ready() is not None): uc.emu_stop()

    def on_idle_pass(self, uc, *_):
        """The second time here since the CPU went idle, the idle task has made one whole pass: it has nothing left to do."""
        self.idle_passes += 1
        if self.idle_passes > 1: uc.emu_stop()

    def on_intr(self, uc, intno, _):
        if intno == 2: self.pend(11)                       # svc: SVCall, taken before the next instruction
        elif intno != 8: self.ev(f"CPU exception {intno} at pc={self.r(UC_ARM_REG_PC):#x}")    # 8: EXC_RETURN in handler mode
        uc.emu_stop()

    def on_scs(self, uc, access, addr, size, value, _):
        """SysTick (0x010..0x018), NVIC set/clear registers (0x100..0x280), ICSR (0xD04), AIRCR (0xD0C).  Writes change
        the state here; reads are answered from it.  Priorities and VTOR are plain memory."""
        off = addr - SCS
        csr = value if access == UC_MEM_WRITE and off == 0x010 else self.r32(SCS + 0x10)
        scale = 1 if csr & 4 else CPU_HZ // self.r32(0x2003C8)      # CLKSOURCE clear: the reference clock the ROM set LOAD from (32 kHz)
        period = (self.r32(SCS + 0x14) + 1) * scale
        if access == UC_MEM_WRITE:
            if off == 0x010 and value & 1: self.st_next = self.st_next or self.cyc + (self.st_left * scale or period)
            elif off == 0x010 and self.st_next is not None: self.st_left, self.st_next = (self.st_next - self.cyc) % period // scale, None
            elif off == 0x018:
                self.st_left = 0
                if self.st_next is not None: self.st_next = self.cyc + period
            elif off == 0x100: self.nv_en |= value
            elif off == 0x180: self.nv_en &= ~value
            elif off in (0x200, 0x280):
                for i in range(32):
                    if value >> i & 1: self.pend(16 + i, off == 0x200)
                if value & 1 and any(self.aon.get(r, 0) & b for r, b in AON_W1C.items()): self.pend(16)     # System_IRQn: a level, up until the pads' wake-up status is cleared
            elif off == 0xD04:
                for bit, n, on in ((31, 2, 1), (28, 14, 1), (27, 14, 0), (26, 15, 1), (25, 15, 0)):
                    if value >> bit & 1: self.pend(n, on)
            elif off == 0xD0C and value >> 16 == 0x05FA and value & 4: self.sysreset = True
            self.pend(None)
            return
        if off == 0x010: v, self.st_flag = self.r32(addr) & 7 | self.st_flag << 16, False
        elif off == 0x018: v = (self.st_next - self.cyc) % period // scale if self.st_next is not None else self.st_left
        elif off in (0x100, 0x180): v = self.nv_en
        elif off in (0x200, 0x280): v = sum(1 << n - 16 for n in self.exc_pend if n >= 16)
        elif off == 0xD04: v = (self.exc_active[-1] if self.exc_active else 0) | (14 in self.exc_pend) << 28 | (15 in self.exc_pend) << 26
        else: return
        uc.mem_write(addr, struct.pack("<I", v)[:size])

    def run_real(self, limit_ms):
        """Real kernel: one CPU, time from executed instructions (CPU_HZ); the idle task and hangs skip to the next event."""
        while True:
            self.now = self.cyc * 1000 // CPU_HZ
            if self.sysreset:
                self.sysreset = False
                self.reset()
                continue
            if self.st_next is not None and self.cyc >= self.st_next:
                period = self.st_period()                   # SysTick wrapped (once or more: one pend)
                self.st_next += ((self.cyc - self.st_next) // period + 1) * period
                self.st_flag = True
                if self.r32(SCS + 0x10) & 2: self.pend(15)
            for name, h in list(self.hw.items()):
                if h["at"] <= self.now:
                    if h["interval"]: h["at"] = self.now + h["interval"]
                    else: del self.hw[name]
                    self.no_sleep = False
                    h["fire"]()
            self.pm_due()
            wdg_at = min(self.wdg_due())
            if self.now >= wdg_at:
                self.wdg_fire()
                continue
            if self.now > limit_ms: return
            if self.dlps:
                why = self.wake_cause()
                if why == 1 and self.naps and self.radio_nap(): continue
                if why:
                    self.dlps_exit(why)
                    continue
            if not self.hung and not self.dlps:
                n = self.exc_ready()
                if n is not None:
                    self.exc_enter(n)
                    continue
                if self.bt_out and self.r32(BT_STUB + 0x40) and not self.exc_active and not self.r(UC_ARM_REG_PRIMASK):
                    self.bt_deliver()
                    continue
            nxt = min([(limit_ms + 1) * CPU_HZ // 1000, wdg_at * CPU_HZ // 1000] + [-(-h["at"] * CPU_HZ // 1000) for h in self.hw.values()]
                      + [-(-at * CPU_HZ // LOW_HZ) for at in self.pm_next if at is not None])
            if self.dlps:
                self.skipped["dlps"] += self.skip_to(nxt)
                continue
            if not self.is_idle(): self.idle_passes = 0
            idle = self.idle_passes > 1
            if idle and self.tickless and self.st_next is not None:
                if self.no_sleep: self.skip_ticks(nxt)
                self.no_sleep = True        # deep sleep refused: the idle task asks again at the next tick, and from the second no on nothing changes by itself
            nxt = min(nxt, self.st_next or nxt)
            if self.hung or idle:       # nothing runs until the next event: skip there
                us, self.idle_passes = self.skip_to(nxt), 0
                if not self.hung: self.skipped["idle"] += us
                continue
            self.stop_cyc = nxt
            self.romcall = False
            try:
                self.uc.emu_start(self.r(UC_ARM_REG_PC) | 1, UNTIL)
            except UcError as e:
                self.ev(f"FAULT {e}: pc={self.r(UC_ARM_REG_PC):#x} lr={self.r(UC_ARM_REG_LR):#x} sp={self.r(UC_ARM_REG_SP):#x}", "fault")
                if 3 in self.exc_active: self.hang("lockup: a fault in the HardFault handler")
                else: self.exc_enter(3)
                continue
            pc = self.r(UC_ARM_REG_PC)
            if pc >= EXC_PAGE: self.exc_return(pc | 1)
            elif self.romcall: self.dispatch(pc)
            elif (self.aon.get(0, 0) & 2 or self.r32(0x4000001C) & 1) and self.uc.mem_read(pc - 2, 2) == WFI: self.dlps_enter()

    def skip_to(self, cyc):
        """Time passes and nothing runs; returns how long, in microseconds."""
        was = self.us()
        self.cyc = max(self.cyc, cyc)
        return self.us() - was

    naps = True         # False: every wake-up for the radio runs, for comparing
    tickless = True     # False: every tick runs, for comparing
    def skip_ticks(self, until):
        """Idle: count the ticks before cycle `until` that wake no task, instead of running each (they do nothing else)."""
        period = self.st_period()
        n = min(self.r32(NEXT_UNBLOCK) - self.r32(TICK_COUNT) - 1, -((self.st_next - until) // period))
        if n <= 0 or not self.r32(SCS + 0x10) & 2: return
        self.w32(TICK_COUNT, self.r32(TICK_COUNT) + n)
        self.st_next += n * period
        self.stats["exception 15"] += n

    def st_period(self):
        """SysTick's period in cycles.  CLKSOURCE clear: the reference clock the ROM set LOAD from (32 kHz)."""
        return (self.r32(SCS + 0x14) + 1) * (1 if self.r32(SCS + 0x10) & 4 else CPU_HZ // self.r32(0x2003C8))

    def is_idle(self):
        """The idle task holds the CPU in thread mode and nothing is pending."""
        if self.idle_tcb is None:
            self.idle_tcb = self.r32(0x201340 + 0x2C) or None     # xIdleTaskHandle (read by xTaskGetIdleTaskHandle 0xFE84)
            self.sched_started = self.idle_tcb is not None
        return bool(self.idle_tcb) and not self.exc_active and not self.exc_live and not self.bt_out and self.r32(0x201340) == self.idle_tcb

    # The Bluetooth stack's task, as a stand-in: its callbacks into the app (writes, notification on, "sent") run in
    # a real FreeRTOS task, fed from a real queue by a pseudo interrupt.  Loop: xQueueReceive(q, buf, forever); then
    # fn(a0..a6) with a4..a6 on the stack; then bt_done (Python: the caller's on_exit).
    BT_CODE = (0xB08C, 0x480B, 0x6800, 0xA904, 0x2200, 0x43D2, 0x4B09, 0x4798, 0x9809, 0x9000, 0x980A, 0x9001, 0x980B,
               0x9002, 0x9805, 0x9906, 0x9A07, 0x9B08, 0x9C04, 0x47A0, 0x4C03, 0x47A0, 0xE7E9, 0xBF00)
    BT_PRIO = 6     # the ROM's low_stack_task (0x14628) and timer task; UpperStackTask is 5 (ROM config 0x2002E6)

    def bt_task(self):
        q = self.call(self.sym("xQueueGenericCreate"), 32, 32, 0)
        self.uc.mem_write(BT_STUB, struct.pack(f"<{len(self.BT_CODE)}H3I", *self.BT_CODE, BT_STUB + 0x40, self.sym("xQueueReceive") | 1, BT_DONE | 1))
        self.w32(BT_STUB + 0x40, q)
        self.uc.mem_write(BT_STUB + 0x50, b"bt_model\0")
        assert q and self.call(self.sym("xTaskCreate"), BT_STUB | 1, BT_STUB + 0x50, 256, 0, self.BT_PRIO, BT_STUB + 0x44) == 1

    def bt_deliver(self):
        """One Bluetooth-stack event from a pseudo interrupt (interrupts are on here): a message into one of the app's
        queues, or a callback for the stack's stand-in task."""
        kind, *item = self.bt_out.popleft()
        if kind == "send": q, msg = item
        else:
            q, msg = self.r32(BT_STUB + 0x40), struct.pack("<8I", item[0], *(list(item[1]) + [0] * 7)[:7])
        self.uc.mem_write(BT_STUB + 0x60, msg)
        self.w32(BT_STUB + 0x80, 0)
        if not self.call(self.sym("xQueueGenericSendFromISR"), q, BT_STUB + 0x60, BT_STUB + 0x80, 0, isr=True):
            self.ev(f"Bluetooth stand-in: queue {q:#x} full, {kind} dropped")
        elif kind == "call": self.bt_exit.append(item[2])
        if self.r32(BT_STUB + 0x80): self.pend(14)                # a higher-priority task woke: PendSV

    def rom_bt_done(self):
        on_exit = self.bt_exit.popleft() if self.bt_exit else None
        if on_exit: on_exit()

    def rom_boot_next(self):
        """Real kernel: the ROM's hand-over to the app, one entry after the other (SystemInit, app_pre_main, app_main)."""
        nxt = self.boot_chain.pop(0)()
        self.uc.reg_write(UC_ARM_REG_LR, (BOOT_NEXT if self.boot_chain else EXIT) | 1)
        self.uc.reg_write(UC_ARM_REG_PC, nxt & ~1)
        return BLOCK

    def dispatch(self, pc):
        lr = self.r(UC_ARM_REG_LR)
        if self.real:
            self.now = self.cyc * 1000 // CPU_HZ
            if pc == EXIT: return self.hang("app_main returned")
        if pc == EXIT:
            t, self.cur = self.cur, None
            self.tasks.remove(t)
            if t.stack in self.sizes: self.free[self.sizes.pop(t.stack)].append(t.stack)
            if t.on_exit: t.on_exit()
            return
        name = self.syms.get(pc, f"rom_{pc:x}")
        self.stats[name] += 1
        fn = getattr(self, "rom_" + name, None)
        if name not in QUIET:
            self.ev(f"{name}({', '.join(f'{self.arg(i):#x}' for i in range(4))})" + ("" if fn else "  [no stand-in, returns 0]"), "rom", name=name)
        if not fn and name not in RETURNS_0:
            raise NotModelled(f"ROM function {name} ({pc:#x}) called from {lr & ~1:#x}: no model, it would return 0 (ringemu.RETURNS_0)")
        ret = fn() if fn else 0
        if ret is BLOCK:
            if self.cur: self.cur.ctx = {reg: self.r(reg) for reg in REGS} | {UC_ARM_REG_PC: lr & ~1}
            self.cur = None
            return BLOCK
        if ret is not None: self.uc.reg_write(UC_ARM_REG_R0, int(ret) & 0xFFFFFFFF)
        self.uc.reg_write(UC_ARM_REG_PC, lr & ~1)

    def schedule(self, limit_ms):
        # shortcut: round-robin with no priorities or preemption; add them if task ordering starts to matter
        while True:
            ready = [t for t in self.tasks if t.wait is None and not self.hung]
            if ready:
                self.cur = t = ready[0]
                self.tasks.remove(t); self.tasks.append(t)
                for reg, v in t.ctx.items(): self.uc.reg_write(reg, v)
                return True
            due = [tm["at"] for tm in self.timers.values() if tm["at"] is not None and not self.hung]
            due += [t.wait["at"] for t in self.tasks if t.wait and t.wait.get("at") is not None]
            due += [h["at"] for h in self.hw.values()]
            wdg_at = min(self.wdg_due())
            if wdg_at != FOREVER: due.append(wdg_at)
            if not due:
                self.ev("idle: every task is waiting and no timer is armed")
                return False
            was, self.now = self.now, max(self.now, min(due))
            if not self.hung: self.skipped["idle"] += (self.now - was) * 1000
            if self.now > limit_ms: return False
            if self.now >= wdg_at:
                self.wdg_fire()
                continue
            for h, tm in self.timers.items():
                if tm["at"] is not None and tm["at"] <= self.now and not self.hung:
                    tm["at"] = self.now + tm["interval"] if tm["reload"] else None
                    self.spawn("tmr:" + tm["name"], tm["cb"], (h,), stack=0x1000)
            for name, h in list(self.hw.items()):
                if h["at"] <= self.now:
                    if h["interval"]: h["at"] = self.now + h["interval"]
                    else: del self.hw[name]
                    h["fire"]()
            for t in self.tasks:
                if t.wait and t.wait.get("at") is not None and t.wait["at"] <= self.now:
                    t.ctx[UC_ARM_REG_R0], t.wait = t.wait.get("timeout_ret", 0), None

    def block(self, ms, **wait):
        self.cur.wait = wait | {"at": None if ms == FOREVER else self.now + ms}
        return BLOCK

    # ---- ROM stand-ins: memory and strings
    def rom___aeabi_memcpy(self):
        d, s, n = self.arg(0), self.arg(1), self.arg(2)
        self.uc.mem_write(d, bytes(self.uc.mem_read(s, n)))
        return d
    rom___aeabi_memcpy4 = rom___aeabi_memcpy8 = rom___aeabi_memcpy

    def rom___aeabi_memclr(self): self.uc.mem_write(self.arg(0), bytes(self.arg(1)))
    rom___aeabi_memclr4 = rom___aeabi_memclr

    def rom___aeabi_memset(self): self.uc.mem_write(self.arg(0), bytes([self.arg(2) & 0xFF]) * self.arg(1))

    def rom_memcmp(self):
        a, b = bytes(self.uc.mem_read(self.arg(0), self.arg(2))), bytes(self.uc.mem_read(self.arg(1), self.arg(2)))
        return (a > b) - (a < b)

    def rom_strlen(self): return len(self.cstr(self.arg(0)))
    def rom_os_mem_alloc_intern(self): return self.alloc(self.arg(1), zero=False)
    def rom_os_mem_zalloc_intern(self): return self.alloc(self.arg(1))
    def rom_os_mem_free(self):
        a = self.arg(0)
        if a in self.sizes: self.free[self.sizes.pop(a)].append(a)

    # ---- logging
    def varargs(self, first):
        i = first
        while True:
            yield self.arg(i)
            i += 1

    def rom_log_direct(self):
        args = self.varargs(2)
        def rep(m):
            spec = m.group(0)
            if spec[-1] == "%": return "%"
            v = next(args)
            if spec[-1] == "s": return self.cstr(v)
            if spec[-1] == "c": return chr(v & 0xFF)
            if spec[-1] in "di" and v >> 31: v -= 1 << 32
            return (spec[:-1].replace("l", "") + {"i": "d", "u": "d", "p": "x"}.get(spec[-1], spec[-1])) % v
        self.ev("LOG " + re.sub(r"%[-0-9.l]*[sdiuxXcp%]", rep, self.cstr(self.arg(1))).rstrip(), "log")

    def rom_log_buffer(self):
        # the format strings live in a trace section that is not part of the image; only the index is known
        n = self.arg(2)
        self.ev(f"LOG #{self.arg(1):#x} args={[hex(self.arg(3 + i)) for i in range(min(n, 8))]}", "log")

    def rom_log_pm_check(self): return 1        # the power manager asks whether the log UART has sent everything
    def rom_trace_string(self): return self.arg(1)
    rom_trace_bdaddr = rom_trace_string

    # ---- tasks, queues, semaphores, timers
    def chip_alloc(self, size):
        """With the ROM: a kernel object's memory from the real heap, as xTaskCreate / xQueueGenericCreate take it
        (pvPortMalloc_auto_type: data heap, else buffer heap).  The kernel itself is still modelled."""
        if not self.rom: return 0
        a = self.call(self.sym("pvPortMalloc_auto_type"), size)
        assert a, f"chip heap: no room for a {size}-byte kernel object"
        return a

    def rom_os_task_create(self):
        name, h, size = self.cstr(self.arg(1)), self.handle(), self.arg(4)
        self.w32(self.arg(0), h)
        if self.rom:        # real sizes: the stack (bytes, whole words), then the 0x58-byte TCB
            stack = self.chip_alloc(size & ~3)
            self.chip_alloc(0x58)
            self.spawn(name or f"task{h:x}", self.arg(2), (self.arg(3),), stack=size & ~3, base=stack)
        else: self.spawn(name or f"task{h:x}", self.arg(2), (self.arg(3),), stack=max(size, 0x1000))
        return 1

    def rom_os_sched_start(self):
        self.sched_started = True
        self.tasks.remove(self.cur)         # main() never returns from here on real hardware
        self.cur = None
        return BLOCK

    def rom_os_sched_suspend(self): return 1
    rom_os_sched_resume = rom_os_sched_suspend

    def rom_os_delay(self): return self.block(self.arg(0))
    def busy(self, ms):
        """The CPU spends ms with nothing else running (a busy wait, or the flash lock with interrupts off).  Real
        kernel: time passes, interrupts that come due wait until it is over, SysTick pends once however many ticks."""
        if self.real: self.cyc += int(ms * CPU_HZ / 1000)
        else: self.now += int(ms)
    def rom_platform_delay_ms(self): self.busy(self.arg(0))
    def rom_platform_delay_us(self):
        if self.real: self.busy(self.arg(0) / 1000)

    def rom_os_msg_queue_create_intern(self):
        h = self.handle()
        self.chip_alloc(0x50 + self.arg(1) * self.arg(2))     # Queue_t, then the items
        self.queues[h] = {"size": self.arg(2), "items": collections.deque()}
        self.w32(self.arg(0), h)
        return 1

    def rom_os_msg_send_intern(self):
        return self.qsend(self.arg(0), bytes(self.uc.mem_read(self.arg(1), self.queues[self.arg(0)]["size"])))

    def qsend(self, h, msg):
        if self.real:       # into the app's real queue, from the same pseudo interrupt, in order with the callbacks
            self.bt_out.append(("send", h, msg))
            return 1
        for t in self.tasks:
            if t.wait and t.wait.get("queue") == h:
                self.uc.mem_write(t.wait["buf"], msg)
                t.ctx[UC_ARM_REG_R0], t.wait = 1, None
                return 1
        self.queues[h]["items"].append(msg)
        return 1

    def rom_os_msg_recv_intern(self):
        h, buf, ms = self.arg(0), self.arg(1), self.arg(2)
        if self.queues[h]["items"]:
            self.uc.mem_write(buf, self.queues[h]["items"].popleft())
            return 1
        return self.block(ms, queue=h, buf=buf) if ms else 0

    def rom_os_sem_create(self):
        h = self.handle()
        self.chip_alloc(0x50)                           # a queue with no item storage
        self.sems[h] = self.arg(1)
        self.w32(self.arg(0), h)
        return 1

    def rom_os_sem_take(self):
        h, ms = self.arg(0), self.arg(1)
        if self.sems[h]:
            self.sems[h] -= 1
            return 1
        return self.block(ms, sem=h) if ms else 0

    def rom_os_sem_give(self):
        h = self.arg(0)
        for t in self.tasks:
            if t.wait and t.wait.get("sem") == h:
                t.ctx[UC_ARM_REG_R0], t.wait = 1, None
                return 1
        self.sems[h] += 1
        return 1

    # shortcut: tasks never preempt each other here, so a mutex can never be contended
    def rom_os_mutex_create(self):
        self.chip_alloc(0x50)
        self.w32(self.arg(0), self.handle())
        return 1
    def rom_os_mutex_take(self): return 1
    rom_os_mutex_give = rom_os_mutex_take

    def rom_os_timer_create(self):
        h = self.handle()
        self.timers[h] = {"name": self.cstr(self.arg(1)), "interval": self.arg(3), "reload": self.arg(4) & 1,
                          "cb": self.arg(5), "at": None}
        self.w32(self.arg(0), h)
        self.ev(f"  timer '{self.timers[h]['name']}' every {self.arg(3)}ms reload={self.arg(4) & 1} cb={self.arg(5):#x}", "timer")
        return 1

    def timer(self): return self.timers.get(self.r32(self.arg(0)))

    def rom_os_timer_start(self):
        tm = self.timer()
        if not tm: return 0
        tm["at"] = self.now + tm["interval"]
        self.ev(f"  timer '{tm['name']}' armed for +{tm['interval']}ms", "timer")
        return 1

    def rom_os_timer_restart(self):
        tm = self.timer()
        if not tm: return 0
        tm["interval"] = self.arg(1)
        return self.rom_os_timer_start()

    def rom_os_timer_stop(self):
        tm = self.timer()
        if tm: tm["at"] = None
        return 1

    def rom_os_timer_delete(self):
        self.timers.pop(self.r32(self.arg(0)), None)
        self.w32(self.arg(0), 0)
        return 1

    def rom_os_timer_state_get(self):
        tm = self.timer()
        self.w32(self.arg(1), int(bool(tm and tm["at"] is not None)))
        return 1

    # ---- flash and settings storage
    def rom_flash_read_locked(self):
        self.uc.mem_write(self.arg(2), bytes(self.uc.mem_read(self.arg(0) & ~FLASH_ALIAS, self.arg(1))))
        return 1
    rom_flash_split_read_locked = rom_flash_read_locked

    def rom_flash_auto_read_locked(self):
        self.w32(self.arg(1), self.r32(self.arg(0) & ~FLASH_ALIAS))
        return 1

    def rom_flash_write_locked(self):
        a, n = self.arg(0) & ~FLASH_ALIAS, self.arg(1)
        old, new = self.uc.mem_read(a, n), self.uc.mem_read(self.arg(2), n)
        self.uc.mem_write(a, bytes(x & y for x, y in zip(old, new)))    # flash can only clear bits
        self.use["flash program"] += FLASH_PAGE_MS * 1000 * -(-n // 256)
        if self.real: self.busy(FLASH_PAGE_MS * -(-n // 256))
        return 1

    def rom_flash_auto_write_locked(self):
        a = self.arg(0) & ~FLASH_ALIAS
        self.w32(a, self.r32(a) & self.arg(1))
        self.use["flash words"] += 1
        return 1
    rom_flash_auto_write = rom_flash_auto_write_locked      # without the lock: before the OS runs

    def rom_flash_erase_locked(self):
        self.uc.mem_write(self.arg(1) & ~FLASH_ALIAS & ~0xFFF, b"\xff" * 0x1000)
        self.use["flash erase"] += self.flash_erase_ms * 1000
        if self.real:
            self.ev(f"flash erase {self.arg(1) & ~FLASH_ALIAS & ~0xFFF:#x}: interrupts off for {self.flash_erase_ms} ms", "flash")
            self.busy(self.flash_erase_ms)
        return 1
    flash_erase_ms = FLASH_ERASE_MS
    def rom_WDG_ClockEnable(self): self.wdg_clock()
    def rom_WDG_Config(self): self.gate("WDG"); self.wdg_config(self.arg(0), self.arg(1), self.arg(2))
    def rom_WDG_Enable(self): self.gate("WDG"); self.wdg_enable(WDG_ON)
    def rom_WDG_Disable(self): self.gate("WDG"); self.wdg_enable(0)
    def rom_WDG_Restart(self): self.gate("WDG"); self.wdg_write(self.wdg | 1 << 24)

    def flash_bank(self, i):
        """Flash dump: the ROM's answer (0x80B8: a switch over the layout words) without its alias bit, which the flash
        stand-ins drop anyway.  No dump: the old guess, for both images."""
        if not self.flash_file: return FLASH_BANKS.get(self.arg(0), (0, 0))[i]
        w = {2: 0, 3: 2, 4: 6, 5: 8, 6: 10, 7: 4}.get(self.arg(0))
        return 0 if w is None else self.layout[w + i]
    def rom_flash_get_bank_addr(self): return self.flash_bank(0)
    def rom_flash_get_bank_size(self): return self.flash_bank(1)
    def rom_get_header_addr_by_img_id(self):
        stack = 0x80E000 * self.upper       # the RY02's; in a flash dump, wherever an image header with that id starts a 4 KB block
        if self.upper and self.flash_file:  # shortcut: not the ROM's walk of the image table at 0x802000 (it gives the same address on both rings' dumps), upgrade if an image moves
            stack = next((a for a in range(0x803000, 0x880000, 0x1000) if self.uc.mem_read(a + 4, 2) == b"\x9a\x27"), 0)
        return {0x2793: self.app_base, 0x279A: stack}.get(self.arg(0), 0)
    def rom_get_active_ota_bank_addr(self): return FLASH_BANKS[1][0]
    def rom_get_temp_ota_bank_addr_by_img_id(self): return self.ota_tmp
    def rom_get_temp_ota_bank_size_by_img_id(self): return self.ota_tmp_size
    def rom_is_ota_support_bank_switch(self): return 0
    def rom_check_header_valid(self):
        """Without the ROM dump: 0x8A82 written out, with the code it leaves for the reason."""
        a, image_id = self.arg(0), self.arg(1)
        h = bytes(self.uc.mem_read(a, 0x34))
        why = 0x11 if h[0] != 0x0C else 0x13 if h[2] & 0x80 else 0x14 if struct.unpack_from("<H", h, 4)[0] != image_id else \
            0x12 if image_id == 0x2790 and h[0x30:] != bytes.fromhex("a5125a5a") else 0x15 if image_id != 0x2790 and h[0xC:0x1C] != ROM_UUID else 0
        if why: self.uc.mem_write(0x200000 + image_id - 0x2730, bytes([why]))
        return int(not why)

    def rom_check_image_chksum(self):
        # Only without the ROM dump: with it the ROM's own code runs (ROM_REAL).  This is that code's SHA-256 branch
        # (0x3EEE6) written out: the header from 0xC on without its digest (0x174..0x194) and without 0x2F0..0x3F0, then
        # the payload, against the digest.  ctrl_flag is outside the hash.  Both stock images pass, as in the ROM run.
        # shortcut: the CRC16 branch (header crc16 != 0, ROM 0x3EE20) fails here; no Colmi image uses it.
        crc, length = struct.unpack("<HI", self.uc.mem_read(self.arg(0) + 6, 6))
        img = bytes(self.uc.mem_read(self.arg(0), HDR_SIZE + length)) if length <= self.ota_tmp_size else b""
        ok = bool(img) and not crc and hashlib.sha256(img[0xC:0x174] + img[0x194:0x2F0] + img[0x3F0:]).digest() == img[0x174:0x194]
        self.ev(f"  ROM integrity check (SHA-256 as the ROM computes it): {'pass' if ok else 'FAIL'}", "reset")
        return int(ok)

    def rom_dfu_set_ready(self):
        flags = struct.unpack("<H", self.uc.mem_read(self.arg(0) + 2, 2))[0]
        self.uc.mem_write(self.arg(0) + 2, struct.pack("<H", flags & ~0x80))     # clear "not ready"

    def rom_WDG_SystemReset(self):
        """As the SDK documents it (system_rtl876x.c): the app's callback in app_cb_wdg_reset gets (mode, reason) first."""
        cb = self.r32(self.sym("app_cb_wdg_reset"))
        mode = self.arg(0)
        done = lambda: (self.latch(0x12B08, 0x12B09), self.reset(mode))     # the real one's spin, as the ROM run latches it
        if not cb:
            done()
            return BLOCK
        self.spawn("wdg_cb", cb, (self.arg(0), self.arg(1)), on_exit=done)
        return self.block(FOREVER)

    def rom_ftl_save(self):
        off, n = self.arg(1), self.arg(2)
        for i, b in enumerate(self.uc.mem_read(self.arg(0), n)): self.ftl[off + i] = b
        return 0

    def rom_ftl_load(self):
        off, n = self.arg(1), self.arg(2)
        if any(off + i not in self.ftl for i in range(n)): return 1    # nothing saved yet: app falls back to defaults
        self.uc.mem_write(self.arg(0), bytes(self.ftl[off + i] for i in range(n)))
        return 0
    rom_ftl_load_intern, rom_ftl_save_intern = rom_ftl_load, rom_ftl_save     # the stack's calls (ROM 0x7A92, 0x79BE)

    # ---- misc
    # AON: 16-bit registers at even offsets; the 8-bit accessors take the odd offset as the high byte (ROM 0x32FB0)
    def aon_write(self, reg, v, mask=0xFFFF):
        """The bits of mask take v; the pads' wake-up status bits are cleared by writing 1."""
        old, w1c = self.aon.get(reg, 0), AON_W1C.get(reg, 0)
        led = self.lis and self.lis.int1 and reg < 0x100 and reg in PAD_REG and not self.pad_of(ACCEL_PIN)
        self.aon[reg] = old & ~(mask & ~w1c) & ~(v & mask & w1c) | v & mask & ~w1c
        if led and self.pad_of(ACCEL_PIN): self.accel_line(True)
        if self.rt09 and reg == PAD_REG[I2C_PADS[0][0]] and self.sda_low and not self.pad_high(old) and self.pad_high(self.aon[reg]):
            self.sda_low -= 1       # an SCL pulse by hand
            if not self.sda_low: self.ev("I2C: the chip lets SDA go")
    @staticmethod
    def pad_high(v): return bool(v & 1 if v & 2 and not v & PAD_PINMUX else v & PAD_PULL and not v & PAD_PULL_DOWN)     # Pad_Config (stock 0x8389C0): bit 1 output on, bit 0 its level
    def rom_btaon_fast_read_safe(self): return self.aon.get(self.arg(0) & ~1, 0)
    rom_btaon_fast_read = rom_btaon_fast_read_safe
    def rom_btaon_fast_write_safe(self): self.aon_write(self.arg(0) & ~1, self.arg(1) & 0xFFFF)
    rom_btaon_fast_write = rom_btaon_fast_write_safe
    def rom_btaon_fast_read_safe_8b(self): return self.aon.get(self.arg(0) & ~1, 0) >> 8 * (self.arg(0) & 1) & 0xFF
    rom_btaon_fast_read_8b = rom_btaon_fast_read_safe_8b
    def rom_btaon_fast_write_8b(self):
        sh = 8 * (self.arg(0) & 1)
        self.aon_write(self.arg(0) & ~1, (self.arg(1) & 0xFF) << sh, 0xFF << sh)
    rom_btaon_fast_write_safe_8b = rom_btaon_fast_write_8b
    # the modelled kernel never preempts, so the real heap code's scheduler lock has nothing to do
    def rom_vTaskSuspendAll(self): pass
    def rom_xTaskResumeAll(self): return 0
    def rom_platform_random(self): return 0x1234 % (self.arg(0) or 1)
    def rom_SystemCall_Stack(self):
        """Bluetooth host gate. Only service registration is understood; every other call just returns success."""
        if self.arg(0) == 0x3108:                       # server_send_data(conn, service, attr, data, len, type)
            msg = bytes(self.uc.mem_read(self.arg(4), self.arg(5)))
            if self.services[self.arg(2) - 1]["uuid"].startswith(OTA_UUID): self.ota_ack(msg)
            else:
                self.notified.append(msg)
                self.ev(f"BLE notify to phone: {msg.hex(' ')}", "ble_tx", data=msg.hex())
            self.uc.mem_write(self.arg(7), bytes([1]))    # the veneer reads the result through this pointer, not r0
        if self.arg(0) == 0x100:                        # gap_start_bt_stack; from then on the ring advertises, here with stock's interval
            self.evt_q, self.io_q = self.arg(1), self.arg(2)
            if self.real: self.advertise(1005)
        if self.arg(0) == 0x3102:                       # server_add_service(p_id, table, length, callbacks)
            uuid = bytes(self.uc.mem_read(self.r32(self.arg(2) + 20), 16)) if self.r32(self.arg(2) + 20) else b""
            self.services.append({"uuid": uuid[::-1].hex(), "write": self.arg(5), "cccd": self.arg(6)})   # callbacks struct is passed by value
            self.uc.mem_write(self.arg(1), bytes([len(self.services)]))
            self.uc.mem_write(self.arg(7), bytes([1]))
            self.ev(f"  Bluetooth service {len(self.services)} registered, uuid={uuid[::-1].hex() or '16-bit'}")
        return 0

    # ---- stack="real": the ROM's hci_if API is the boundary.  Below it on the chip: low_stack_task (ROM 0x1460B, prio 6),
    # the link layer and the radio; here a Python controller and phone.  Calls into the stack's hci_if_callback
    # (evt 0 opened, 2 received, 3 sent) run in the stand-in task, which has low_stack_task's priority 6.
    link_rate, link_stalls = None, ()       # notifications/s the phone takes (None: EVENT_PDUS an event); windows without any traffic

    def lower(self, evt, buf=0, n=0, status=1):
        self.bt_out.append(("call", self.hci["cb"] | 1, (evt, status, buf, n), None))

    def later(self, fn, ms=CONN_MS):
        gen = self.resets
        self.hw[f"hci{next(self.nth)}"] = {"at": self.now + ms, "interval": None, "fire": lambda: gen == self.resets and fn()}

    def rom_hci_if_open(self):
        self.hci["cb"] = self.arg(0)
        self.lower(0)
        return 1

    def rom_hci_if_close(self): return 1
    def rom_hci_if_rx_done(self): return self.rom_os_mem_free() or 1

    def hci_rx(self, kind, data):
        """Controller -> stack: an event (H4 type 4) or ACL data (type 2; the stack wants it 0x13 bytes into the buffer)."""
        off = 0x13 if kind == 2 else 0
        buf = self.alloc(off + 1 + len(data))
        self.uc.mem_write(buf, bytes([kind]))
        self.uc.mem_write(buf + off, bytes([kind]) + data)
        self.lower(2, buf, off + 1 + len(data))

    def hci_event(self, code, params): self.hci_rx(4, bytes([code, len(params)]) + params)

    def rom_hci_if_write(self):
        """Stack -> controller (0x17805): a command (type 1, opcode at +1) or ACL data (type 2, header at +9: hci_write
        leaves 8 bytes in front).  The buffer goes back (evt 3) at once for a command; for ACL data when the packet has
        left over the air: the stack's ACL credit comes back only then (hci_handle_lower_data_rsp 0x81804E), it does
        not use Number Of Completed Packets.  Assumption: the lower stack holds the stack's buffer until then (zero copy)."""
        buf, n = self.arg(0), self.arg(1)
        pkt = bytes(self.uc.mem_read(buf, n))
        if pkt[0] == 2 and self.hci["conn"]:
            c = self.hci["conn"]
            c["down"].append((pkt[9:], buf, n))
            if len(c["down"]) > LE_ACL_BUFS: raise NotModelled(f"more than the controller's {LE_ACL_BUFS} buffers are given to it")
            self.conn_next(min(0, math.floor((self.now - c["t0"]) / c["iv"]) + 1 - c["k"]))      # the next event is not skipped now
        else: self.lower(3, buf, n)
        if pkt[0] == 1: self.hci_command(struct.unpack_from("<H", pkt, 1)[0], pkt[4:])
        return 1

    def hci_command(self, op, p):
        h = p[:2]
        if op == 0x2006: self.adv_ms = struct.unpack("<H", h)[0] * 5 // 8 + 5     # interval, plus the random 0..10 ms at its mean
        if op == 0x2006: self.adv_ch = bin(p[13]).count("1")
        if op == 0x2008: self.adv_len = p[0]
        if op == 0x200A: self.advertise(self.adv_ms if p[0] else 0)
        done = {0x2016: lambda: self.hci_event(0x3E, b"\x04\x00" + h + bytes(8)),                 # LE remote features
                0x041D: lambda: self.hci_event(0x0C, b"\x00" + h + struct.pack("<BHH", 9, 0x5D, 0)),  # remote version
                0x2013: lambda: self.link_asked(*struct.unpack_from("<4H", p, 2)) or self.hci_event(0x3E, b"\x03\x3B" + h + p[4:10]),   # conn update; refused
                0x2032: lambda: self.hci_event(0x3E, b"\x0C\x00" + h + b"\x01\x01"),             # PHY update
                0x0406: lambda: self.link_down(0x16)}
        if op in done:      # Command Status now, the completion one connection event later
            self.hci_event(0x0F, struct.pack("<BBH", 0, 1, op))
            return self.later(done[op])
        ret = {**ROM_HCI, 0x1009: bytes.fromhex("665544332211"),
               0x2018: bytes(range(8)), 0x202F: struct.pack("<4H", 251, 2120, 251, 2120),
               0x2023: struct.pack("<2H", 27, 328), 0x2022: h, 0x1405: h + b"\xc4", 0x2015: h + b"\xff" * 5,
               0x201A: h, 0x201B: h, 0xFD82: p}.get(op, b"")
        self.hci_event(0x0E, struct.pack("<BHB", 1, op, 0) + ret)    # Command Complete, status 0, one command credit
        if op == 0x2022: self.later(lambda: self.link_length(struct.unpack_from("<H", p, 2)[0]))

    def advertise(self, ms):
        """Advertising every ms, or not (0): here only a moment the chip has to be up for."""
        self.hw.pop("adv", None)
        if ms: self.hw["adv"] = {"at": self.now + ms, "interval": ms, "fire": self.adv_event}
        if ms and self.phone_wait: self.later(self.phone_in, 1)     # on the first packet: after the command's own answer, or the stack loses track

    def adv_event(self):
        """On every channel: preamble 1, access address 4, header 2, address 6, payload, checksum 3 bytes at 8 us each; then it listens."""
        self.use["adv packets"] += self.adv_ch
        self.use["adv sent"] += self.adv_ch * (16 + self.adv_len) * 8

    def phone_in(self):
        """The phone that waited for an advertisement connects."""
        if not self.phone_wait or "adv" not in self.hw: return
        (discover, writes), self.phone_wait = self.phone_wait, None
        self.link_up(discover)
        for w in writes: self.ble_write(*w)

    def link_up(self, discover=True):
        """A phone connects, at once if the ring advertises, else when it does.  discover False: and then says nothing at all."""
        if "adv" not in self.hw:
            self.phone_wait = self.phone_wait or (discover, [])
            return
        self.hw.pop("adv")
        units, latency, timeout = self.phone_link
        c = self.hci["conn"] = {"handle": 0x10, "down": collections.deque(), "up": collections.deque(), "tokens": 0.0, "left": 0, "len": 27, "part": b"",
                                "last": self.now, "seen": self.now, "wait": False, "reqs": [], "pending": [], "sub": set(), "found": False}
        self.services, self.connected = [], True
        self.ev("BLE phone connected", "ble_conn")
        self.hci_event(0x3E, struct.pack("<BBHBB6sHHHB", 1, 0, c["handle"], 1, 0, bytes(6), units, latency, timeout, 0))
        self.link_grid(*self.phone_link)
        if not discover: return
        if self.phone_len > 27: self.later(lambda: self.link_length(self.phone_len))
        if self.mtu > 23: self.att_req(struct.pack("<BH", 2, self.mtu))    # Exchange MTU
        self.att_req(struct.pack("<BHHH", 0x10, 1, 0xFFFF, 0x2800))     # discovery: primary services

    # Connection events are at t0 + k * iv ms.  The ring is there at the first, at the next one after any traffic or while it has something to
    # send, else at every (latency + 1)th; what the phone has for it waits until then.
    def link_grid(self, units, latency, timeout):
        self.hci["conn"].update(iv=units * 1.25, latency=latency, sup=timeout * 10, t0=self.now, k=0)
        self.conn_next(1)

    def conn_at(self, k): return round(self.hci["conn"]["t0"] + k * self.hci["conn"]["iv"])

    def conn_next(self, n):
        """The ring's next event is n events on from the one it had planned."""
        c = self.hci["conn"]
        at, c["k"] = self.conn_at(c["k"] + n), c["k"] + n
        self.hw["conn"] = {"at": at, "interval": self.conn_at(c["k"] + c["latency"] + 1) - at, "fire": self.conn_event}

    def link_change(self, units, latency, timeout):
        """The phone changes the link's parameters: they hold from an event at least six on, and the ring's stack is told."""
        c = self.hci["conn"]
        def now():
            if self.hci["conn"] is not c: return
            self.link_grid(units, latency, timeout)
            self.hci_event(0x3E, struct.pack("<BBHHHH", 3, 0, c["handle"], units, latency, timeout))
        self.later(now, round(6 * c["iv"] * (c["latency"] + 1)))

    def link_asked(self, low, high, latency, timeout):
        """The ring asks for other parameters; returns the phone's answer."""
        self.param_wishes.append((low, high, latency, timeout))
        if self.phone_params is not False: self.link_change(*(self.phone_params or (high, latency, timeout)))
        return self.phone_params is not False

    def link_length(self, octets):
        """The data length update: the shorter of what both take holds, and the stack is told if that changes something."""
        c, n = self.hci["conn"], min(octets, self.phone_len)
        if not c or n == c["len"]: return
        c["len"] = n
        self.hci_event(0x3E, struct.pack("<BHHHHH", 7, c["handle"], n, 8 * n + 112, n, 8 * n + 112))

    def link_down(self, reason):
        c, self.hci["conn"] = self.hci["conn"], None
        if not c: return
        self.hw.pop("conn", None)
        self.connected, self.subscribed = False, set()
        self.ev(f"BLE phone disconnected (reason {reason:#x}), {len(c['down'])} packets were waiting in the controller", "ble_conn")
        for acl, buf, n in c["down"]: self.lower(3, buf, n)        # the lower stack flushes them
        self.hci_event(0x05, struct.pack("<BHB", 0, c["handle"], reason))

    def conn_event(self):
        """One connection event: unless the link stalls, the ring sends what the phone takes (each packet's buffer and
        credit back to the stack), then the phone's packets come in."""
        c = self.hci["conn"]
        c["k"] = max(c["k"], math.floor((self.now - c["t0"]) / c["iv"]))      # those missed while something held the chip up
        self.on_link(self.now - c["last"])
        down = up = 0       # link-layer packets with data; the first each way is in the event anyway
        if any(a <= self.now < b for a, b in self.link_stalls):
            if self.now - c["last"] >= c["sup"]: self.link_down(0x08)      # supervision timeout
            else: self.conn_next(1)             # nothing heard: no event is skipped
            return
        c["tokens"] = min(c["tokens"] + (self.link_rate or 1000) * (self.now - c["seen"]) / 1000, EVENT_PDUS)
        c["last"] = c["seen"] = self.now
        room = EVENT_PDUS
        while c["down"] and c["tokens"] >= 1 and room:
            acl, buf, n = c["down"][0]
            left = c["left"] or -(-(len(acl) - 4) // c["len"])         # link-layer packets of this one still to go
            room, c["left"] = max(room - left, 0), max(left - room, 0)
            if c["left"]: break
            c["tokens"] -= 1
            c["down"].popleft()
            pieces = -(-(len(acl) - 4) // c["len"])
            self.use["link packets"] += pieces - (not down)
            self.use["bytes sent"] += len(acl) - 4
            down += pieces
            self.lower(3, buf, n)
            self.phone_rx(acl)
            if self.hci["conn"] is not c: return
        for _ in range(EVENT_PDUS):
            if not c["up"]: break
            pdu = c["up"].popleft()
            if type(pdu) is not list:           # ATT, or (channel, data); a list: the rest of one in pieces, each as the link carried it
                cid, data = pdu if type(pdu) is tuple else (4, pdu)
                pdu = [0x2000, struct.pack("<HH", len(data), cid) + data]
            flag, data = pdu
            if len(data) > c["len"]: c["up"].appendleft([0x1000, data[c["len"]:]])
            data = data[:c["len"]]
            up += 1
            self.use["link packets"] += up > max(down, 1)
            self.use["bytes heard"] += len(data)
            self.hci_rx(2, struct.pack("<HH", c["handle"] | flag, len(data)) + data)
            if self.leave_after is not None:
                self.leave_after -= 1
                if self.leave_after <= 0:
                    self.leave_after = None
                    return self.link_down(0x13)
        self.conn_next(1 if c["down"] or c["up"] else c["latency"] + 1)

    def att_req(self, pdu):
        """Phone -> ring ATT; requests one at a time, as ATT allows."""
        self.hci["conn"]["reqs"].append(pdu)
        self.att_next()

    def att_next(self):
        c = self.hci["conn"]
        if c and not c["wait"] and c["reqs"]:
            pdu = c["reqs"].pop(0)
            c["wait"] = True
            c["up"].append(pdu)

    def phone_rx(self, acl):
        """Ring -> phone: one ACL packet, whole or a piece (packet boundary flag 1: not the first)."""
        c = self.hci["conn"]
        c["part"] = (c["part"] if acl[1] >> 4 & 3 == 1 else b"") + acl[4:]
        if len(c["part"]) < 4 or len(c["part"]) < 4 + struct.unpack_from("<H", c["part"])[0]: return
        (_, cid), att, c["part"] = struct.unpack_from("<HH", c["part"]), c["part"][4:], b""
        if cid == 5 and att[0] == 0x12:                     # L2CAP: Connection Parameter Update Request
            yes = self.link_asked(*struct.unpack_from("<4H", att, 4))
            c["up"].append((5, struct.pack("<BBHH", 0x13, att[1], 2, not yes)))
        if cid != 4 or not att: return
        if att[0] == 0x1B:                                  # notification
            handle, msg = struct.unpack_from("<H", att, 1)[0], att[3:]
            if self.lose:
                self.lose -= 1
                return self.lost.append(msg)
            svc = next((s for s in self.services if s["start"] <= handle <= s["end"]), None)
            if svc and svc["uuid"].startswith(OTA_UUID): return self.ota_ack(msg)
            self.notified.append(msg)
            return self.ev(f"BLE notify to phone: {msg.hex(' ')}", "ble_tx", data=msg.hex())
        if att[0] == 0x1D: c["up"].append(b"\x1e")            # indication: confirm
        # the ring looks for the phone's GATT service (the R09 does, on connecting); left unanswered, its ATT gives up
        # after 30 s and answers nothing more.  This phone has none: attribute not found
        if att[0] == 0x06: c["up"].append(struct.pack("<BBHB", 1, 6, 1, 0x0A))
        if att[0] == 0x11:                                  # read by group type: (start, end, service uuid)...
            n = att[1]
            for i in range(2, len(att), n):
                s, e = struct.unpack_from("<HH", att, i)
                self.services.append({"uuid": att[i + 4:i + n][::-1].hex(), "start": s, "end": e})
            if self.services[-1]["end"] < 0xFFFF: c["reqs"].insert(0, struct.pack("<BHHH", 0x10, self.services[-1]["end"] + 1, 0xFFFF, 0x2800))
            else: c["found"] = True
        if att[0] == 0x01 and att[1] == 0x10: c["found"] = True   # attribute not found: discovery done
        if att[0] == 0x09: self.att_read.append(att[4:])      # read by type: the first attribute's value
        if att[0] in (0x01, 0x03, 0x09, 0x11, 0x13):
            c["wait"] = False
            if c["found"]: self.phone_flush()
            self.att_next()

    def phone_flush(self):
        """Writes the phone was asked for, once it knows the services: notifications on (CCCD = service start + 5), then
        the write to the value at start + 2, as the Realtek attribute tables lay them out."""
        c = self.hci["conn"]
        while c["pending"]:
            uuid, data = c["pending"].pop(0)
            svc = next((s for s in self.services if s["uuid"].startswith(uuid)), None)
            if not svc:
                self.ev(f"BLE write dropped, service {uuid} not found on the ring")
                continue
            if uuid not in c["sub"]:
                c["sub"].add(uuid)
                c["reqs"].append(struct.pack("<BH", 0x12, svc["start"] + 5) + b"\x01\x00")
            c["reqs"].append(struct.pack("<BH", 0x12, svc["start"] + 2) + data)

    def ble_write(self, data, uuid="6e40fff0"):
        """Phone -> ring: deliver one write to a service's write handler (default: the Colmi command service)."""
        if self.upper:
            if uuid == "6e40fff0": self.ev(f"BLE command from phone: {data.hex(' ')}", "ble_rx", data=data.hex())
            if not self.hci["conn"]: self.link_up()
            if not self.hci["conn"]: return self.phone_wait[1].append((data, uuid))
            self.hci["conn"]["pending"].append((uuid, data))
            if self.hci["conn"]["found"]: self.phone_flush()
            return self.att_next()
        found = [(i + 1, svc) for i, svc in enumerate(self.services) if svc["uuid"].startswith(uuid)]
        if not found: return self.ev(f"BLE write dropped, service {uuid} is not registered (chip just reset?)")
        sid, svc = found[0]
        if not self.connected:
            self.connected = True
            self.ev("BLE phone connected", "ble_conn")
            if self.real and self.rt09:         # an idle link's wake-ups instead of advertising's
                self.hw.pop("adv", None)
                ms = round(LINK_RT09[0] * 1.25 * (LINK_RT09[1] + 1))
                self.hw["conn"] = {"at": self.now + ms, "interval": ms, "fire": lambda: self.on_link(ms)}
            self.qsend(self.io_q, struct.pack("<HHBBH", 0, 2, 0, 2, 0))             # BT status: conn 0 is CONNECTED
            self.qsend(self.evt_q, bytes([2]))                                      # EVENT_IO_TO_APP
            if self.mtu > 23:
                self.qsend(self.io_q, struct.pack("<HHBxH", 0, 4, 0, self.mtu))     # BT status: conn 0's MTU
                self.qsend(self.evt_q, bytes([2]))
            if self.real and self.rt09:     # the app task must handle CONNECTED before a write callback runs (the callbacks'
                # task outranks it, and the reply was lost); on a ring the link is up long before the first write.  20 ms:
                # made up.  shortcut: R09 image only, the RY02 loses that reply too but its real-kernel tests are timed
                # to the millisecond on the old order; drop "and self.rt09" when those are re-timed.
                self.link_at, self.link_q = self.now + 20, []
                self.hw["link"] = {"at": self.link_at, "interval": None, "fire": lambda: [self.ble_write(*w) for w in self.link_q]}
        if self.now < self.link_at: return self.link_q.append((data, uuid))
        buf = self.alloc(len(data), zero=False)
        self.uc.mem_write(buf, data)
        if uuid == "6e40fff0": self.ev(f"BLE command from phone: {data.hex(' ')}", "ble_rx", data=data.hex())
        if uuid not in self.subscribed:                 # the phone turns notifications on before its first write
            self.subscribed.add(uuid)
            self.spawn("ble:sub", svc["cccd"], (0, sid, 5, 1))
        post = self.alloc(4)
        self.spawn("ble:write", svc["write"], (0, sid, 2, 1, len(data), buf, post),
                   on_exit=lambda: [self.free[self.sizes.pop(a)].append(a) for a in (buf, post) if a in self.sizes])

    def ble_disconnect(self):
        """The phone's link drops (walked out of range): conn 0 goes DISCONNECTED, cause remote user terminated."""
        if self.upper: return self.link_down(0x13)
        self.connected, self.subscribed = False, set()
        if self.hw.pop("conn", None): self.advertise(1005)
        self.ev("BLE phone disconnected", "ble_conn")
        self.qsend(self.io_q, struct.pack("<HHBBH", 0, 2, 0, 0, 0x113))
        self.qsend(self.evt_q, bytes([2]))

    # ---- phone side of a firmware update, as the public web flasher does it (sdk-ref/ota/ATC_RF03_Writer.html)
    def ota_send(self, kind, payload=b""):
        pkt = bytes([0xBC, kind]) + struct.pack("<HH", len(payload), crc16(payload)) + payload
        self.ev(f"UPDATE phone sends packet type {kind}, {len(payload)} payload bytes", "ble_rx", data=pkt[:8].hex())
        for n, i in enumerate(range(0, len(pkt), self.ota_chunk)):      # 200-byte writes by default, a few ms apart
            self.ota_writes += 1
            self.hw[f"ota{self.ota_writes}"] = {"at": self.now + 5 * (n + 1), "interval": None,
                                                "fire": lambda part=pkt[i:i + self.ota_chunk]: self.ble_write(part, OTA_UUID)}

    def ota_start(self, ms, image):
        def begin():
            self.ota = {"image": image, "state": 1, "part": 0}
            self.ota_send(1)
        self.hw["ota"] = {"at": ms, "interval": None, "fire": begin}

    def ota_ack(self, msg):
        o, kind = self.ota, msg[1] if len(msg) > 1 else 0     # a V2 answer's last piece can be one byte
        self.notified_v2.append(msg)
        self.ev((f"UPDATE ring answers type {kind}" if o else "BLE V2 notify to phone") + f": {msg.hex(' ')}", "ble_tx", data=msg.hex())
        if not o or kind != o["state"]: return
        if msg[6:7] != b"\0": return self.ev(f"UPDATE refused by the ring: packet type {kind}, error {msg[6:7].hex()}; the phone stops")
        img = o["image"]
        if kind == 1:
            self.ota_send(2, bytes([1]) + struct.pack("<IHH", len(img), crc16(img), sum(img) & 0xFFFF))
            o["state"] = 2
        elif kind in (2, 3):
            if kind == 3: o["part"] += 1
            chunk = img[o["part"] * 1024:o["part"] * 1024 + 1024]
            if chunk: self.ota_send(3, struct.pack("<H", o["part"] + 1) + chunk)
            else: self.ota_send(4)
            o["state"] = 3 if chunk else 4
        elif kind == 4:
            self.ota_send(5)
            o["state"] = 5


def crc16(data):
    """CRC-16/MODBUS; 0xFFFF for empty input, as the update protocol expects."""
    crc = 0xFFFF
    for byte in data:
        crc ^= byte
        for _ in range(8): crc = crc >> 1 ^ 0xA001 if crc & 1 else crc >> 1
    return crc


def load_light(path):
    """A Ring lab light recording (n,arrival_ms,value) -> Emu.light: every 3-byte read of the chip's queue (I2C 0x44
    register 0x41) in the order the firmware made it.  A value is the entry as read, little-endian: bits 0..20 the
    reading, bits 21..22 its channel (0 and 1 in turn, 25 pairs a second; the firmware takes channel 1 as signed)."""
    return [int(r[2]) for r in csv.reader(open(path)) if r and r[0].isdigit()]


def load_motion(path):
    """A Ring lab motion recording (n,arrival_ms,x_mg,y_mg,z_mg and, from FW12 on, seq) -> Emu.recording, one sample
    every 1 / ACCEL_HZ s.  Samples the seq column shows as lost are filled with the sample before the gap, so the
    recording keeps its length in time."""
    out, prev = [], 0
    for r in csv.reader(open(path)):
        if not r or not r[0].isdigit(): continue
        seq = int(r[5]) if len(r) > 5 else 0
        if prev and seq: out += out[-1:] * (seq - prev - 1)     # nothing at the counter's wrap (seq 1 after 0x3FFFF)
        out.append(tuple(int(v) for v in r[2:5]))
        prev = seq
    return out


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--ms", type=int, default=3000, help="virtual milliseconds to run")
    ap.add_argument("--quiet-mem", action="store_true", help="do not print each peripheral register access")
    ap.add_argument("--pin", action="append", default=[], metavar="MS:PIN", help="raise a GPIO interrupt, e.g. 3000:13")
    ap.add_argument("--image", default=IMAGE, help="update file to boot instead of the stock firmware")
    ap.add_argument("--trace", metavar="FILE", help="write the run as a .js file for viewer.html, e.g. trace.js")
    ap.add_argument("--bpm", type=int, default=PULSE_BPM, help="pulse rate of the fake heart-rate signal")
    ap.add_argument("--light", metavar="CSV", help="RY02 image: replay a Ring lab light recording instead of the fake pulse (README: Replay)")
    ap.add_argument("--motion", metavar="CSV", help="replay a Ring lab motion recording instead of the fake motion")
    ap.add_argument("--skin", type=float, default=33.0, metavar="C", help="R09 image: what the optical chip's NTC reads, in degrees C")
    ap.add_argument("--off-finger", action="store_true", help="R09 image: the optical chip's proximity channel sees no finger")
    ap.add_argument("--walk", type=float, default=0, metavar="HZ", help="the fake motion is a walk of HZ steps a second (step counters count it), not a spin")
    ap.add_argument("--charging", action="store_true", help="R09 image: on the charger from boot")
    ap.add_argument("--charged", action="store_true", help="R09 image, with --charging: the charger chip reports charge done")
    ap.add_argument("--battery", type=int, default=BATTERY_MV, metavar="MV", help="R09 image: cell voltage at the battery ADC channel, 3000..4200")
    ap.add_argument("--flash", metavar="FILE", help="start from this whole-flash dump (default for an R09 image: firmware/flash_r09.bin, if there)")
    ap.add_argument("--save-flash", metavar="FILE", help="write the whole flash to FILE at the end, for a later --flash")
    ap.add_argument("--ota", metavar="MS:FILE", help="have the phone install an update file over Bluetooth")
    ap.add_argument("--cmd", action="append", default=[], metavar="MS:HEX", help="send a Colmi command, e.g. 2000:03 (padded and checksummed to 16 bytes); 2000:v2:bc2501003e8102 sends raw bytes to the second service")
    a = ap.parse_args()
    globals()["PULSE_BPM"] = a.bpm
    e = Emu(a.quiet_mem, trace=bool(a.trace), image=a.image, flash=a.flash)
    e.skin_c, e.on_finger, e.walk_hz, e.charging, e.charged, e.battery_mv = a.skin, not a.off_finger, a.walk, a.charging, a.charged, a.battery
    if a.light: e.light = load_light(a.light) or ap.error(f"no samples in {a.light}")
    if a.motion: e.recording = load_motion(a.motion) or ap.error(f"no samples in {a.motion}")
    for i, spec in enumerate(a.pin):
        ms, pin = map(int, spec.split(":"))
        e.hw[f"pin{i}"] = {"at": ms, "interval": None, "fire": lambda pin=pin: e.raise_pin(pin)}
    for spec in a.cmd:
        ms, *v2, hx = spec.split(":")
        e.command(int(ms), bytes.fromhex(hx), v2=bool(v2))
    if a.ota:
        ms, _, path = a.ota.partition(":")
        e.ota_start(int(ms), Path(path).read_bytes())
    e.boot()
    e.run(a.ms)
    e.ev("stopped")
    if a.save_flash: e.save_flash(a.save_flash)
    if a.trace:     # a script, not JSON, so viewer.html can load it from disk without a web server
        Path(a.trace).write_text("window.TRACE = " + json.dumps({"args": sys.argv[1:], "events": e.trace}) + ";", encoding="utf-8")
    print("\ncall and register counts:")
    for k, v in e.stats.most_common(): print(f"  {v:6}  {k}")
    assert e.sched_started, "firmware never reached os_sched_start"


if __name__ == "__main__":
    sys.exit(main())
