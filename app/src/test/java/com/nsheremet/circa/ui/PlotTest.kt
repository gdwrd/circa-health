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
        repeat(5) { i -> place(word, Offset(280f + i * 4, 50f), 5f, 4f, bounds, taken)?.let { taken += it } }
        assertTrue(taken.size >= 2)
        taken.forEachIndexed { i, a ->
            assertTrue("$a", a.left >= 0 && a.right <= 300.5f && a.top >= 0 && a.bottom <= 100.5f)
            taken.drop(i + 1).forEach { assertTrue("$a $it", !a.overlaps(it)) }
        }
        assertEquals(33f, place(word, Offset(100f, 50f), 5f, 4f, bounds, emptyList())!!.top, 0f) // above the point
        assertTrue(place(word, Offset(100f, 4f), 5f, 4f, bounds, emptyList())!!.top > 4f) // no room above, so under it
        assertNull(place(Size(400f, 12f), Offset(100f, 50f), 5f, 4f, bounds, emptyList())) // wider than the plot
    }

    /** Places [word] for the mark [at], a ring of 5 px, and checks that it is clear of all that is drawn. */
    private fun marked(at: Offset, line: List<Offset>, boxes: List<Rect> = emptyList(), below: Boolean = false): Rect? =
        place(word, at, 9f, 4f, bounds, boxes, listOf(Trace(line, 1f)), below)?.also { r ->
            assertTrue("$r", r.left >= 0 && r.right <= 300 && r.top >= 0 && r.bottom <= 100)
            boxes.forEach { assertTrue("$r $it", !r.inflate(3.4f).overlaps(it)) }
            // Along the line in steps of a tenth of each piece, so that a steep piece between two points counts too.
            line.zipWithNext { a, b -> (0..10).forEach { i -> assertTrue("$r $a $b", !r.inflate(4.4f).contains(a + (b - a) * (i / 10f))) } }
        }

    private fun noisy(middle: Float) = List(301) { i -> Offset(i.toFloat(), middle + (i * 7 % 5) - 2f) }

    @Test fun theLowestOfANoisyStretch() {
        val line = noisy(50f).toMutableList().also { it[150] = Offset(150f, 54f) }
        val r = marked(line[150], line, below = true)!!
        assertEquals(63f, r.top, 0f) // under it, centred
        assertEquals(150f, r.center.x, 0f)
    }

    @Test fun aGridlineStopsForTheLowest() {
        val line = noisy(50f).toMutableList().also { it[150] = Offset(150f, 54f) }
        val grid = 68f // through the word under the lowest
        val r = marked(line[150], line, below = true)!!
        assertTrue("$r", r.top == 63f && r.center.x == 150f && grid in r.top..r.bottom)
        assertEquals(listOf(0f to r.left - 4f, r.right + 4f to 300f), besideWords(grid, 0f, 300f, listOf(r), 4f))
        assertEquals(listOf(0f to 300f), besideWords(r.bottom + 1, 0f, 300f, listOf(r), 4f)) // a line that misses the word is whole
    }

    @Test fun theHighestBesideNow() {
        val line = noisy(60f).take(200).toMutableList().also { it[195] = Offset(195f, 40f) }
        val now = Rect(199.5f, 0f, 200.5f, 100f)
        val r = marked(line[195], line, listOf(now))!!
        assertTrue("$r", r.right <= 195.6f && r.bottom <= 40f) // left of the line at now, still over its mark
    }

    @Test fun twoMarksCloseTogether() {
        val line = List(301) { Offset(it.toFloat(), 50f) }
        val first = marked(Offset(140f, 50f), line)!!
        val second = marked(Offset(150f, 50f), line, listOf(first))!!
        assertTrue("$first $second", first.bottom < 50f && second.top > 50f) // one over the line, the other under it
        assertEquals(150f, second.center.x, 0f)
    }

    @Test fun aMarkAtEachEdge() {
        val flat = List(301) { Offset(it.toFloat(), 50f) }
        assertEquals(0f, marked(Offset(0f, 50f), flat)!!.left, 0f)
        assertEquals(300f, marked(Offset(300f, 50f), flat)!!.right, 0f)
        assertTrue(marked(Offset(150f, 3f), List(301) { Offset(it.toFloat(), 3f) })!!.top > 3f) // no room over the top edge
        assertTrue(marked(Offset(150f, 97f), List(301) { Offset(it.toFloat(), 97f) }, below = true)!!.bottom < 97f)
    }

    @Test fun noFreePlaceNoWord() {
        assertNull(marked(Offset(150f, 50f), List(301) { Offset(it.toFloat(), if (it % 2 == 0) 0f else 100f) })) // up and down over the whole height
        assertNull(marked(Offset(150f, 50f), listOf(Offset(0f, 50f), Offset(300f, 50f)), listOf(Rect(0f, 0f, 300f, 45f), Rect(0f, 55f, 300f, 100f))))
    }

    @Test fun aStripKeepsWordsUnderTheirBlocks() {
        // Two blocks side by side: the longer asked first. The shorter one's word would have to leave its block, so it has none.
        val row = Rect(0f, 20f, 300f, 40f)
        fun under(from: Float, to: Float, taken: List<Rect>) = place(word, Offset((from + to) / 2, 20f), 4f, 4f, row, taken, below = true, reach = maxOf(word.width, to - from) / 2)
        val long = under(20f, 120f, emptyList())!!
        assertEquals(70f, long.center.x, 0f)
        assertNull(under(80f, 90f, listOf(long)))
        assertEquals(200f, under(195f, 205f, listOf(long))!!.center.x, 0f)
        // A long block makes room for the line at now.
        val now = Rect(69.5f, 0f, 70.5f, 100f)
        val moved = under(20f, 120f, listOf(now))!!
        assertTrue("$moved", !moved.inflate(3.4f).overlaps(now) && moved.left < 120f && moved.right > 20f)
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

    @Test fun aWordBesideThePlotStaysOffTheAxisWords() {
        // A plot 100 px high over axis words that begin at 104, and a name of two lines, 32 px high.
        assertEquals(34f, besideTop(50f, 32f, 104f), 0f) // in the middle of its line
        assertEquals(72f, besideTop(100f, 32f, 104f), 0f) // at the bottom it ends where the axis words begin
        assertEquals(0f, besideTop(0f, 32f, 104f), 0f)
        assertEquals(0f, besideTop(5f, 32f, 20f), 0f) // no room at all: from the top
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
