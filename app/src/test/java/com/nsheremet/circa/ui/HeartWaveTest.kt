package com.nsheremet.circa.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeartWaveTest {
    @get:Rule val rule = createComposeRule()

    // Synthetic: two beats a second at 25.1 readings a second.
    private fun beat(n: Int) = List(n) { i ->
        val p = 2 * PI * 2.0 * i / 25.1
        (70_000 + 3_000 * sin(p) + 1_000 * sin(2 * p + 1)).toInt()
    }

    private lateinit var view: View

    private fun show(light: List<Int>, dark: Boolean = false) = rule.setContent {
        view = LocalView.current
        AppTheme(dark) {
            val c = AppTheme.colors
            Box(Modifier.width(360.dp).background(c.background).padding(AppSpace.l)) {
                Box(Modifier.fillMaxWidth().clip(AppShape.card).background(c.card).padding(AppSpace.l)) {
                    MeasureRing(0.4f, 1f, 64, light)
                }
            }
        }
    }

    @Test fun noWaveBeforeReadings() {
        show(emptyList())
        rule.onNodeWithContentDescription("Pulse wave").assertDoesNotExist()
    }

    @Test fun holesInTheDay() {
        assertEquals(listOf(12.0 to 20.0), heartHoles(listOf(8.0, 9.0, 10.0, 11.0, 12.0, 20.0, 21.0)))
        assertEquals(emptyList<Pair<Double, Double>>(), heartHoles(listOf(0.0, 12.0, 24.0, 36.0))) // a ring that reads once an hour has none
        assertEquals(emptyList<Pair<Double, Double>>(), heartHoles(listOf(5.0)))
    }

    @Test fun changeFromTheBaseline() {
        assertEquals("2 bpm below your baseline of 56", changeText(54, 56, "bpm"))
        assertEquals("At your baseline of 56", changeText(56, 56, "bpm"))
    }

    @Test fun usualUpToTheChosenDay() {
        val first = LocalDate.of(2026, 12, 1)
        val t = Trend(first, List(10) { it.toDouble() to 50.0 + it }, emptyList())
        assertEquals(57.0 to 52.0..55.0, usualOn(t, first.plusDays(7)))
        assertEquals(57.0 to 52.0..54.0, usualOn(t, first.plusDays(7), today = false)) // the day itself stays out
        assertEquals(53.0 to null, usualOn(t, first.plusDays(3)))
        assertEquals(null to null, usualOn(null, first))
    }

    @Test fun readingIsCheckedBeforeItIsSaved() {
        val saved = mutableListOf<String>()
        rule.setContent { AppTheme(false) { AddReading(LocalDate.now(), null) { saved += it; false } } }
        rule.onNodeWithText("Save").assertIsNotEnabled()
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("118")
        rule.onAllNodes(hasSetTextAction())[1].performTextInput("7")
        rule.onNodeWithText("Save").assertIsNotEnabled()
        rule.onAllNodes(hasSetTextAction())[1].performTextReplacement("76")
        rule.onNodeWithText("Save").performClick()
        assertEquals(listOf("118/76"), saved)
        rule.onNodeWithText("Not saved. Check the connection and try again.").assertExists()
    }

    @Test fun emptyBloodPressureStillOffersToAdd() {
        var adds = 0
        rule.setContent { AppTheme(false) { BloodPressureCard(emptyList()) { adds++ } } }
        rule.onNodeWithText("Add reading").performClick()
        assertEquals(1, adds)
    }

    @Test fun light() = render(false)
    @Test fun dark() = render(true)

    // Saved for a look, not compared: build/reports/pulse-wave/measure-<light|dark>.png
    private fun render(dark: Boolean) {
        // the wave's frame loop never idles; drive the clock so the strip has played out
        rule.mainClock.autoAdvance = false
        show(beat(200), dark)
        rule.mainClock.advanceTimeBy(6_000)
        rule.onNodeWithContentDescription("Pulse wave").assertExists()
        val out = File("build/reports/pulse-wave/measure-${if (dark) "dark" else "light"}.png").absoluteFile
        out.parentFile!!.mkdirs()
        // captureToImage waits for a frame Robolectric never draws; draw the view into a bitmap instead
        val bmp = rule.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
