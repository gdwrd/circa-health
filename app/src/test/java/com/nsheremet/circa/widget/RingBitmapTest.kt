package com.nsheremet.circa.widget

import android.graphics.Bitmap
import com.nsheremet.circa.ui.RingState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class RingBitmapTest {
    /** Whether anything is drawn [a] degrees along the track (from 1 o'clock, anticlockwise) of a 100 px ring. */
    private fun Bitmap.at(a: Double): Boolean {
        val r = 50 - 9 * 0.58 - 1
        val t = Math.toRadians(-60 - a)
        return getPixel((50 + r * cos(t)).toInt(), (50 + r * sin(t)).toInt()) ushr 24 != 0
    }

    @Test fun strokeThenGapThenDotThenTrack() {
        val (track, stroke) = ringBitmaps(100f, 1f, 0.5f, RingState.ROUGH, 14)
        assertEquals(listOf(true, true, false, true, false), listOf(20.0, 90.0, 132.0, 150.0, 200.0).map { stroke.at(it) })
        assertEquals(listOf(false, false, true, false), listOf(90.0, 150.0, 200.0, 330.0).map { track.at(it) })
    }

    @Test fun withoutAScoreOnlyTheOpenTrack() {
        val (track, stroke) = ringBitmaps(100f, 1f, 0f, RingState.EMPTY, 0)
        assertEquals(listOf(true, true, false), listOf(10.0, 200.0, 330.0).map { track.at(it) })
        assertEquals(false, (0 until 360 step 5).any { stroke.at(it.toDouble()) })
    }
}
