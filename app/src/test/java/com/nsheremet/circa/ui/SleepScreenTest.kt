package com.nsheremet.circa.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Prefs.vmUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.math.sin

class SleepTextTest {
    @Test fun aNightIsNamedByItsTwoDates() {
        assertEquals("Night of 21 to 22 December", nightLabel(LocalDate.of(2026, 12, 22)))
        assertEquals("Night of 30 November to 1 December", nightLabel(LocalDate.of(2026, 12, 1)))
    }

    @Test fun estimatesGoToFiveMinutesButAShortWakeStays() {
        assertEquals(listOf(0, 3, 5, 430, 435), listOf(0.2, 3.0, 6.0, 432.0, 433.0).map(::rough))
    }
}

/** The screen on invented nights from a tiny local server: no backend, no real data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2900dp")
class SleepScreenTest {
    @get:Rule val rule = createComposeRule()

    private val today = LocalDate.now()
    private val asked = CopyOnWriteArrayList<String>()
    @Volatile private var edited = false
    private val server = TinyServer()

    private fun at(day: LocalDate, min: Int) = day.atStartOfDay(ZoneId.systemDefault()).toEpochSecond() + min * 60L

    private fun sleep(day: LocalDate): String {
        val back = (today.toEpochDay() - day.toEpochDay()).toInt()
        if (back == 3) return """{"session":null,"score":null,"contributors":null,"stages":[],"naps":[],"hr":[],"temp":[],"sleep_extra":null}"""
        val s = at(day.minusDays(1), 1398 + back * 7)
        val e = at(day, 412 - back * 4)
        val marks = listOf(0 to 1, 28 to 2, 60 to 1, 92 to 3, 106 to 1, 138 to 2, 162 to 1, 198 to 3, 218 to 4, 224 to 1, 262 to 2, 276 to 1, 312 to 3, 340 to 4, 348 to 1, 390 to 3, 428 to 1, 448 to 4)
        val stages = marks.joinToString { (m, st) -> """{"t":${s + m * 60},"stage":$st}""" }
        val hr = (0..450 step 10).joinToString { """{"t":${s + it * 60},"bpm":${(56 + 4 * sin(it / 23.0) + 12.0 / (1 + it / 20.0)).toInt()}}""" }
        val temp = (0..14).joinToString { """{"t":${s + it * 1800},"c":${35.1 + 0.4 * sin(it / 4.0)}}""" }
        val total = if (edited && back == 0) 433 else 432 - back * 9
        return """{"session":{"start":$s,"end":$e,"total_min":$total,"awake_min":21,"rem_min":98,"deep_min":71},"score":82,"contributors":{"regularity":82},
            "stages":[$stages],"naps":[{"start":${at(day, 800)},"end":${at(day, 825)},"total_min":25}],"hr":[$hr],"temp":[$temp],"hr_low":{"t":${s + 294 * 60},"bpm":52},
            "sleep_extra":{"spo2":{"mean":96.2,"min":88,"low_count":2,"n":8},"temp":{"median":35.4,"usual":35.3,"status":"ok","nights":14,"need":7},
            "regularity":{"sd_min":24,"nights":6,"bed_start_median":690,"bed_end_median":1130}},"debt":{"debt_min":131,"suggest_min":45,"nights":6},
            "bedtime":{"status":"ok","start_min":600,"end_min":660,"score_in":84,"score_out":76,"nights":31},"plan":{"in_bed_by_min":645,"wake_min":1140},
            "jetlag":{"delta_min":62,"weekday_min":850,"weekend_min":912},"edited":${edited && back == 0},"phone_min":14,"off_gap":null}"""
    }

    private fun trends(metric: String): String {
        val base = mapOf("sleep" to 80.0, "sleep_min" to 440.0, "rhr" to 54.0, "hrv" to 55.0, "temp" to 35.3).getValue(metric)
        val points = (30 downTo 0).joinToString { """{"date":"${today.minusDays(it.toLong())}","value":${base * (1 + 0.04 * sin(it * 2.1) * if (metric == "temp") 0.1 else 1.0)}}""" }
        return """{"points":[$points]}"""
    }

    @Before fun serve() {
        ApplicationProvider.getApplicationContext<android.content.Context>().vmUrl = server.url
        server.answer = { method, path ->
            asked += "$method $path"
            if (method == "PATCH") edited = true
            if (method == "DELETE") edited = false
            if (path.startsWith("/trends")) trends(path.substringAfter("metric=").substringBefore('&'))
            else sleep(if ("date=" in path) LocalDate.parse(path.substringAfter("date=")) else today)
        }
    }

    @After fun stop() = server.close()

    private fun show(date: LocalDate) = rule.setContent { AppTheme(dark = false) { SleepScreen(true, date) } }
    private fun wait(description: String) = rule.waitUntil(20_000) { rule.onAllNodesWithContentDescription(description, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun anEditedNightLosesItsCircaAndTheStripIsReadAgain() {
        show(today)
        wait("Time asleep, about 7 h 10 min")
        rule.onNodeWithText("Tonight").assertExists()
        rule.waitUntil(20_000) { asked.count { "metric=sleep&" in it } == 1 }
        rule.onNodeWithContentDescription("Edit this night").performClick()
        rule.onNodeWithText("Save").performClick()
        wait("Time asleep, 7 h 13 min")
        rule.waitUntil(20_000) { asked.count { "metric=sleep&" in it } == 2 }
        rule.onNodeWithText("Use the ring's times").performClick()
        wait("Time asleep, about 7 h 10 min")
        assertTrue(asked.any { it.startsWith("DELETE /sleep") })
    }

    @Test fun aNightWithoutDataSaysSoAndHasNoTonight() {
        show(today.minusDays(3))
        wait("Bed and wake times")
        rule.onNodeWithText("No sleep recorded for this night").assertExists()
        rule.onNodeWithText("Tonight").assertDoesNotExist()
    }

    @Test fun aSlowRefreshDoesNotPutItsNightUnderAnotherDay() {
        val yesterday = today.minusDays(1)
        var date by mutableStateOf(today)
        rule.setContent { AppTheme(dark = false) { SleepScreen(true, date) } }
        wait("Time asleep, about 7 h 10 min")
        val answer = server.answer
        val hold = CountDownLatch(1)
        val asked = CountDownLatch(1)
        // Only today's own night waits, which yesterday's week does not ask for.
        server.answer = { method, path ->
            if (path == "/sleep?date=$today") { asked.countDown(); hold.await() }
            answer(method, path)
        }
        rule.onAllNodes(hasScrollToIndexAction()).onFirst().performTouchInput { swipeDown() }
        rule.waitUntil(20_000) { asked.count == 0L }
        date = yesterday
        wait("Time asleep, about 7 h 5 min")
        hold.countDown()
        repeat(20) { Thread.sleep(50); rule.waitForIdle() }
        rule.onNodeWithContentDescription("Time asleep, about 7 h 5 min").assertExists()
    }

    @Test fun aNightCanBeEditedOnlyOnceItIsThere() {
        val answer = server.answer
        val hold = CountDownLatch(1)
        server.answer = { method, path -> hold.await(); answer(method, path) }
        show(today)
        rule.onNodeWithContentDescription("Edit this night").assertIsNotEnabled()
        hold.countDown()
        wait("Time asleep")
        rule.onNodeWithContentDescription("Edit this night").assertIsEnabled()
    }

    @Test fun aNightThatDidNotLoadSaysSo() {
        server.answer = { _, _ -> null }
        show(today)
        rule.waitUntil(20_000) { rule.onAllNodesWithText("Could not load this page").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Edit this night").assertIsNotEnabled()
    }

    @Test fun ringTimesThatWereNotSavedSaySo() {
        edited = true
        val answer = server.answer
        server.answer = { method, path -> if (method == "DELETE") null else answer(method, path) }
        show(today)
        wait("Time asleep, 7 h 13 min")
        rule.onNodeWithText("Use the ring's times").performClick()
        rule.waitUntil(20_000) { ShadowToast.getTextOfLatestToast() == "Could not go back to the ring's times" }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(sdk = [34], qualifiers = "en-w240dp-h6000dp", fontScale = 2f)
    fun theChartsDrawOnANarrowScreenWithLargeText() {
        val segs = listOf(Seg(0.0, 9000.0, 1), Seg(9000.0, 18000.0, 2))
        val hr = (0..18000 step 600).map { HrPt(it.toDouble(), 50.0 + it % 7) }
        lateinit var view: View
        rule.setContent {
            view = LocalView.current
            AppTheme(dark = false) { Box(Modifier.width(150.dp)) { Hypnogram(segs, 0.0, 18000.0, hr, hr[3]) } }
        }
        rule.waitForIdle()
        fun draw() = rule.runOnUiThread { view.draw(Canvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888))) }
        draw()
        rule.onRoot().performTouchInput { down(Offset(100f, 20f)) }
        rule.waitForIdle()
        draw()
    }
}
