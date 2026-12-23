package com.nsheremet.circa.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ChartsTest {
    @Test fun ticks() {
        assertEquals(Triple(34.0, 35.5, 0.5), roundTicks(listOf(34.1, 35.4), zero = false)) // skin temperature: within 3, so half steps
        assertEquals(Triple(54.0, 56.0, 1.0), roundTicks(listOf(55.0, 55.0), zero = false)) // whole numbers get no halves
        assertEquals(Triple(34.0, 37.0, 1.0), roundTicks(listOf(34.1, 36.6), zero = false)) // too wide for half steps
        assertEquals(Triple(50.0, 60.0, 5.0), roundTicks(listOf(52.0, 58.0), zero = false))
        assertEquals(Triple(0.0, 2.0, 1.0), roundTicks(listOf(0.5, 1.5), zero = true)) // counts keep whole steps
    }
}
