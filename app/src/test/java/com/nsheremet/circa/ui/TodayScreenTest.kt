package com.nsheremet.circa.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

class TodayScreenTest {
    @Test fun myDayComesFirstFromSix() {
        assertEquals(false, myDayFirst(LocalTime.of(7, 30)))
        assertEquals(false, myDayFirst(LocalTime.of(17, 59)))
        assertEquals(true, myDayFirst(LocalTime.of(18, 0)))
        assertEquals(true, myDayFirst(LocalTime.of(23, 59)))
        assertEquals(false, myDayFirst(LocalTime.of(0, 10)))
    }

    @Test fun theDialReadsTheRingsScale() {
        fun at(clock: Double) = Math.toRadians(clock * 30).let { guessAt(Math.sin(it).toFloat(), Math.cos(it).toFloat()) }
        assertEquals(0, at(1.0))
        assertEquals(10, at(12.0)) // over the top, 3° a point
        assertEquals(40, at(9.0))
        assertEquals(70, at(6.0))
        assertEquals(100, at(3.0))
        assertEquals(100, at(2.1)) // the opening: the nearer end
        assertEquals(0, at(1.9))
    }
}
