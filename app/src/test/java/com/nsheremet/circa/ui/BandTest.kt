package com.nsheremet.circa.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BandTest {
    private fun range(vararg v: Int) = usualRange(v.map { it.toDouble() })

    @Test fun rangeDropsTwoAtEachEnd() {
        assertNull(range(1, 2, 3, 4, 5, 6))
        assertEquals(3.0..5.0, range(7, 1, 6, 2, 5, 3, 4)) // 7 values: the middle three
        assertEquals(3.0..11.0, range(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13)) // 13
        assertEquals(3.0..12.0, range(99, 99, 99, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14)) // only the last 14
        assertEquals(54.0..54.0, range(54, 54, 54, 54, 54, 54, 54))
    }

    @Test fun word() {
        val u = 52.0..56.0
        assertEquals("below your usual", usualWord(51.9, u))
        assertEquals("in your usual", usualWord(52.0, u))
        assertEquals("in your usual", usualWord(56.0, u))
        assertEquals("a little above", usualWord(58.0, u)) // half the band's width over it
        assertEquals("above your usual", usualWord(58.1, u))
        assertEquals("in your usual", usualWord(54.0, 54.0..54.0))
        assertEquals("above your usual", usualWord(55.0, 54.0..54.0))
    }

    @Test fun position() {
        val u = 52.0..56.0
        assertEquals(1 / 3f, bandPosition(52.0, u), 1e-6f)
        assertEquals(0.5f, bandPosition(54.0, u), 1e-6f)
        assertEquals(1f, bandPosition(200.0, u), 0f)
        assertEquals(0f, bandPosition(0.0, u), 0f)
        assertEquals(0.5f, bandPosition(54.0, 54.0..54.0), 0f)
        assertEquals(1f, bandPosition(55.0, 54.0..54.0), 0f)
    }

    @Test fun news() {
        val u = 52.0..56.0
        assertNull(usualNews(54.0, u))
        assertNull(usualNews(null, u))
        assertEquals("Below usual", usualNews(51.9, u))
        assertEquals("Above usual", usualNews(56.5, u)) // "a little above" has the same two words
        assertNull(usualNews(54.0, null))
        assertEquals(Remark("↑ 2", "Up 2"), changeRemark(2.0, "2", "Up 2"))
        assertEquals(Remark("↓ 146", "Down 146"), changeRemark(-146.0, "146", "Down 146"))
        assertEquals("", changeRemark(0.0, "0", "The same").text)
    }

    @Test fun minutesAfterHoursHaveTwoDigitsWithoutTheirWord() =
        assertEquals(listOf("5 h 03", "9 h 30", "2 h", "45 min", "57 bpm"), listOf("5 h 3 min", "9 h 30 min", "2 h", "45 min", "57 bpm").map(::shortHours))

    @Test fun texts() {
        assertEquals("In your usual · 52–57", usualText(54.0, 52.0..57.0))
        assertEquals("Learning your usual", usualText(54.0, null))
        assertEquals("Your usual · 52–57", usualText(null, 52.0..57.0)) // an opened part: the closed row shows where the value is
        assertEquals("Resting heart rate, 62 bpm, above your usual, 52 to 57", usualSpoken("Resting heart rate", "62 bpm", 62.0, 52.0..57.0))
        val time = { v: Double -> duration(v.toInt()) }
        assertEquals("0–30 min", rangeText(0.0..30.0, time))
        assertEquals("45 min–1 h 20", rangeText(45.0..80.0, time))
        assertEquals("5 h 05–6 h 40", rangeText(305.0..400.0, time))
        assertEquals("5–30 min", rangeText(5.0..30.0, time))
        assertEquals("Resting heart rate, 54 bpm, in your usual, 52 to 57", usualSpoken("Resting heart rate", "54 bpm", 54.0, 52.0..57.0))
    }
}
