@ Interrupt vectors, in the order the ROM and the SDK number them (RTL8762E: 16 + IRQ, then the second level).  pre_main copies the ones that are not
@ Default_Handler into the ROM's RAM table; the image's entry is SystemInit, so entries 0 and 1 are never used.
    .syntax unified
    .cpu cortex-m0plus
    .thumb

    .section .text.Default_Handler, "ax", %progbits
    .global Default_Handler
    .thumb_func
Default_Handler:
    b .                                 @ until the watchdog resets the chip

.macro fallback name
    .weak \name
    .thumb_set \name, Default_Handler
.endm
.macro vector name
    fallback \name
    .word \name
.endm

    .section VECTOR, "a", %progbits
    .word 0, 0
    .irp n, NMI, HardFault, MemManage, BusFault, UsageFault
    vector \n\()_Handler
    .endr
    .word 0, 0, 0, 0
    vector SVC_Handler
    .word 0, 0
    .irp n, PendSV, SysTick
    vector \n\()_Handler
    .endr
    .irp n, System, WDG, BTMAC, Timer3, Timer2
    vector \n\()_Handler
    .endr
    .word HardFault_Handler             @ 5: platform error
    .irp n, I2S0_TX, I2S0_RX, Timer4_5, GPIO4, GPIO5, UART1, UART0, RTC, SPI0, SPI1, I2C0, I2C1, ADC, Peripheral
    vector \n\()_Handler
    .endr
    .irp n, GDMA0_Channel0, GDMA0_Channel1, GDMA0_Channel2, GDMA0_Channel3, Enhanced_Timer0, Enhanced_Timer1
    vector \n\()_Handler
    .endr
    .irp n, GPIO_Group3, GPIO_Group2, IR, GPIO_Group1, GPIO_Group0
    vector \n\()_Handler
    .endr
    .word 0                             @ 31: the log UART
    @ second level, behind 8 (timers) and 19 (peripherals)
    .irp n, Timer4, Timer5, SPI_Flash, Qdecode, Keyscan, SPI2W, LPCOMP, PTA_Mailbox, CAP_Touch, TRNG
    vector \n\()_Handler
    .endr

    @ per-pin handlers the SDK's GPIO group handlers call
    .irp n, 0, 1, 2, 3, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31
    fallback GPIO\n\()_Handler
    .endr
