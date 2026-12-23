package com.nsheremet.circa.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** The arithmetic of the chart kit; PlotShotTest draws it. */
class PlotTest {
    private val bounds = Rect(0f, 0f, 300f, 100f)
    private val word = Size(40f, 12f)

    @Test fun averageNeedsFourOfSevenDays() {
        assertEquals(listOf(null, null, null, 2.5, 3.0), average7(listOf(1.0, 2.0, 3.0, 4.0, 5.0)))
        // Days 4 to 7 are missing: the line stops once fewer than four of the last seven days have a value.
        assertEquals(listOf(null, null, null, 1.0, 1.0, 1.0, 1.0, null), average7(listOf(1.0, 1.0, 1.0, 1.0, null, null, null, null)))
        assertEquals(emptyList<Double?>(), average7(emptyList()))
    }

    @Test fun wordsNeverTouchOrLeaveThePlot() {
        val taken = mutableListOf<Rect>()
        // Five points close together at the right edge.
        repeat(5) { i -> place(word, Offset(280f + i * 4, 50f), 5f, bounds, taken)?.let { taken += it } }
        assertTrue(taken.size >= 2)
        taken.forEachIndexed { i, a ->
            assertTrue("$a", a.left >= 0 && a.right <= 300.5f && a.top >= 0 && a.bottom <= 100.5f)
            taken.drop(i + 1).forEach { assertTrue("$a $it", !a.overlaps(it)) }
        }
        assertEquals(33f, place(word, Offset(100f, 50f), 5f, bounds, emptyList())!!.top, 0f) // above the point
        assertTrue(place(word, Offset(100f, 4f), 5f, bounds, emptyList())!!.top > 4f) // no room above, so under it
        assertNull(place(Size(400f, 12f), Offset(100f, 50f), 5f, bounds, emptyList())) // wider than the plot
    }

    @Test fun aRowKeepsItsEnds() {
        // The second word would touch the first, the third fits, the last is pushed back inside.
        assertEquals(listOf(0f, null, 130f, 260f), fitRow(listOf(0f to 40f, 30f to 40f, 150f to 40f, 300f to 40f), 300f, 6f))
        assertEquals(emptyList<Float?>(), fitRow(emptyList(), 300f, 6f))
    }

    @Test fun wordsUnderBlocksKeepTheirOrder() {
        assertEquals(listOf(30f, 100f), spread(listOf(50f to 40f, 120f to 40f), 0f, 300f, 8f)) // room for both: centred
        assertEquals(listOf(76f, 124f), spread(listOf(110f to 40f, 130f to 40f), 0f, 300f, 8f)) // both give way alike
        assertEquals(listOf(212f, 260f), spread(listOf(290f to 40f, 299f to 40f), 0f, 300f, 8f)) // pushed back inside
        assertNull(spread(listOf(50f to 200f, 60f to 200f), 0f, 300f, 8f))
    }

    @Test fun aLineStopsAtWords() {
        assertEquals(listOf(0f to 10f, 30f to 100f), pieces(0f, 100f, listOf(15f to 30f, 10f to 20f)))
        assertEquals(listOf(20f to 100f), pieces(0f, 100f, listOf(0f to 20f)))
        assertEquals(listOf(0f to 100f), pieces(0f, 100f, emptyList()))
    }

    @Test fun aPlaceFindsItsPoint() {
        val points = slots(listOf(1.0, null, 3.0, 4.0))
        assertEquals(0, nearest(points, 0f))
        assertEquals(2, nearest(points, 0.45f)) // the second day has no value
        assertEquals(3, nearest(points, 1f))
        assertNull(nearest(slots(listOf(null, null)), 0.5f))
        assertNull(nearest(emptyList(), 0.5f))
    }

    @Test fun scales() {
        fun marks(values: List<Double?>, zero: Boolean = false) = valueScale(values, zero).left.map { it.text }
        assertEquals(emptyList<String>(), marks(emptyList()))
        assertEquals(emptyList<String>(), marks(listOf(null)))
        assertEquals(listOf("54", "55", "56"), marks(listOf(55.0, 55.0))) // all values equal
        assertEquals(listOf("0", "4,000", "8,000"), marks(listOf(7_000.0), zero = true)) // one value
        listOf(listOf(56.0, 147.0), listOf(0.0), listOf(34.1, 34.2), listOf(12.0, 1_900.0)).forEach { assertTrue("$it", marks(it).distinct().size in 3..4) }
        val lanes = laneScale(listOf("Awake", "Deep"), listOf("10 min", "1 h"))
        assertEquals(listOf(1.5, 0.5), lanes.left.map { it.y })
    }

    @Test fun ticks() {
        is24h = false
        assertEquals(listOf("12 AM", "6 AM", "12 PM", "6 PM", "12 AM"), DayTicks.map { it.text.replace('\u202f', ' ') })
        is24h = true
        assertEquals(listOf("00", "06", "12", "18", "24"), DayTicks.map { it.text })
        assertEquals(listOf("24 Nov", "3 Dec", "13 Dec", "23 Dec"), dateTicks(LocalDate.of(2026, 11, 24), 30).map { it.text })
        assertEquals(1, dateTicks(LocalDate.of(2026, 11, 24), 1).size)
        val night = nightTicks(LocalTime.of(23, 33), 408)
        assertEquals(listOf("00", "02", "04", "06"), night.drop(1).dropLast(1).map { it.text })
        assertEquals(27 / 408f, night[1].x, 1e-6f)
    }
}
