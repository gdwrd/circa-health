package com.nsheremet.circa.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeTest {
    private val radius = 5f // stroke widths, about that of every size
    private val sure = listOf(RingState.SOLID, RingState.FAIR, RingState.ROUGH)

    @Test fun ringKeepsItsOpeningAndTheStrokeStopsShortOfTheDot() {
        for (state in sure) for (score in listOf(0, 50, 100)) {
            val a = ringArc(score / 100f, state, 0, radius)
            assertEquals(score * 3f, a.dot, 0.001f)
            assertTrue("$state $score: $a", a.end in 0f..300f && a.end <= a.dot)
            if (score == 0) assertEquals(0f, a.end, 0f)
            else { // the free space between the round cap and the dot is the state's gap
                val free = Math.toRadians((a.dot - a.end).toDouble()) * radius - 0.5 - RING_DOT
                assertEquals(state.gap.toDouble(), free, 0.001)
            }
        }
        assertEquals(300f, ringArc(1.4f, RingState.SOLID, 0, radius).dot, 0f)
        assertEquals(RingArc(300f, 300f), ringArc(1f, RingState.PROGRESS, 0, radius))
    }

    @Test fun sizesGrowWithTheRingAndNeverGetTooThin() {
        val small = RingSizes(28f, 1f)
        val large = RingSizes(300f, 2f)
        assertArrayEquals(floatArrayOf(3f, 1.5f, 14 - 3 * RING_DOT - 1), floatArrayOf(small.stroke, small.hair, small.radius), 0.001f)
        assertArrayEquals(floatArrayOf(27f, 4f, 150 - 27 * RING_DOT - 2), floatArrayOf(large.stroke, large.hair, large.radius), 0.001f)
        assertTrue(large.clear() > large.clear(0.5f)) // the dot is wider than the round end of a stroke
    }

    @Test fun lessSureIsAWiderGap() {
        val ends = sure.map { ringArc(0.78f, it, 0, radius).end } + ringArc(0.78f, RingState.LEARNING, 9, radius).end + ringArc(0.78f, RingState.LEARNING, 2, radius).end
        assertEquals(ends.sortedDescending(), ends)
        assertEquals(5, ends.distinct().size)
    }

    @Test fun confidenceWords() {
        assertEquals(sure, listOf("high", "medium", "low").map(::ringState))
        assertNull(ringState(null))
        assertEquals("about 78 of 100, fair confidence", spokenScore(78, RingState.FAIR))
        assertEquals("about 78 of 100", spokenScore(78))
        assertEquals("no score", spokenScore(null))
    }
}
