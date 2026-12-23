package com.nsheremet.circa.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Prefs.vmUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth

/** The charts of Trends on invented data: their pictures in captures/c7, what they say to a screen reader, and their sums. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w412dp-h1160dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TrendsChartsTest {
    @get:Rule val rule = createComposeRule()

    private val today = LocalDate.now()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var view: View
    private var dark by mutableStateOf(false)

    /** What was logged, in days ago; alcohol costs the night after it 14 points. */
    private val drinks = setOf(3, 9, 12, 20, 26) + (40..360 step 11)

    private fun answer(path: String, json: String) {
        val name = MessageDigest.getInstance("SHA-1").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
        File(ctx.cacheDir, "api").apply { mkdirs() }.resolve(name).writeText(json)
    }

    private fun trend(metric: String, value: (Int) -> Double?) = listOf(30, 90, 365).forEach { n ->
        answer("/trends?metric=$metric&days=$n", """{"points":[${(n - 1 downTo 0).joinToString { """{"date":"${today.minusDays(it.toLong())}","value":${value(it)}}""" }}]}""")
    }

    private fun wave(ago: Int) = listOf(0, 3, -2, 4, 1, -4, 2, 5, -1, -3, 3, 0, -5)[ago % 13]

    private fun data() {
        ctx.vmUrl = "http://127.0.0.1:1" // refused at once, so the cache answers
        fun off(ago: Int) = ago in 14..16 || ago in 50..58 || ago in 200..240 // the ring lay in a drawer
        trend("sleep") { if (off(it)) null else 88.0 - it / 40 + wave(it) - if (it + 1 in drinks) 14 else 0 }
        trend("readiness") { if (off(it)) null else 80.0 + wave(it + 4) }
        trend("activity") { if (off(it)) null else if (it == 0) 21.0 else 66.0 + wave(it + 2) * 2 }
        trend("rhr") { if (off(it)) null else 54.0 + wave(it + 6) / 2 }
        trend("hrv") { if (off(it)) null else 45.0 + wave(it + 8) }
        trend("sleep_min") { if (off(it)) null else 430.0 + wave(it + 3) * 14 }
        trend("steps") { if (off(it)) null else if (it == 0) 1240.0 else if (it == 6) 19400.0 else 7600.0 + wave(it) * 720 }
        trend("breath_min") { 0.0 }
        trend("fitness") { if (it == 2) 44.0 else null }
        trend("cardio_load") { null }
        listOf(30, 90, 365).forEach { n ->
            val entries = drinks.map { it to "alcohol" } + (0..359 step 3).map { it to "workout" } + listOf(5 to "late_meal", 18 to "late_meal")
            answer("/journal?days=$n", """{"entries":[${entries.filter { it.first < n }.joinToString { (ago, kind) -> """{"date":"${today.minusDays(ago.toLong())}","kind":"$kind"}""" }}]}""")
        }
        answer("/week", """{"start":"${today.minusDays(6)}","scored_days":7,"means":{},"best_night":{"date":"${today.minusDays(5)}"},"worst_night":{"date":"${today.minusDays(2)}"},"steps_total":48560}""")
        answer("/month?month=${YearMonth.now()}", """{"scored_days":22,"means":{"sleep":86,"readiness":80,"activity":66},"previous":{"means":{"sleep":89,"readiness":80,"activity":64}}}""")
    }

    private fun show(metric: String?, font: Float = 1f) {
        data()
        rule.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) { key(dark) { AppTheme(dark) { TrendsScreen(true, false, openMetric = metric) {} } } }
        }
        atExplorer = metric != null
        if (atExplorer) scrolled() else appears("Resting heart rate, 5")
    }

    private var atExplorer = false

    /** The door has brought the explorer up; a click before that would miss. */
    private fun scrolled() {
        rule.waitUntil(20_000) { rule.waitForIdle(); rule.onAllNodesWithText("Insights").fetchSemanticsNodes().isEmpty() || runCatching { rule.onNodeWithText("Insights").assertIsNotDisplayed() }.isSuccess }
        rule.waitForIdle()
    }

    private fun appears(description: String) = rule.waitUntil(20_000) { rule.onAllNodesWithContentDescription(description, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun says(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun spoken(start: String) = rule.onNodeWithContentDescription(start, substring = true).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()

    /** The whole window, light and dark, after [act] has brought it to the state to look at. */
    private fun pictures(name: String, act: () -> Unit) = listOf("light", "dark").forEach { theme ->
        dark = theme == "dark"
        rule.waitForIdle()
        if (atExplorer) scrolled()
        act()
        if (atExplorer) rule.onAllNodes(hasScrollToNodeAction())[0].performTouchInput { swipeUp() }
        rule.waitForIdle()
        val picture = rule.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
        File("../captures/c7/$name-$theme.png").absoluteFile.apply { parentFile!!.mkdirs() }.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test @Config(qualifiers = "en-w412dp-h1300dp-420dpi") fun top() { show(null); pictures("top") { appears("Resting heart rate, 5"); appears("Sleep, about 86 of 100, down 3 on") } }

    @Test @Config(qualifiers = "en-w412dp-h1700dp-420dpi") fun topLargeFont() { show(null, 1.3f); pictures("top-font-1.3") { appears("Resting heart rate, 5"); appears("Sleep, about 86 of 100, down 3 on") } }

    @Test @Config(qualifiers = "en-w320dp-h4000dp-420dpi") fun theRingsOfTheMonthKeepTheirWordsAtALargeFont() {
        show(null, 2f)
        appears("Sleep, about 86 of 100, down 3 on")
        assertEquals(emptyList<String>(), rule.brokenWords())
    }

    @Test fun aRowOfTheWeekSaysItsChangeAndOpensItsDays() {
        show(null)
        assertTrue(spoken("Readiness, about 80, ").endsWith(", The same as the week before"))
        rule.onNodeWithContentDescription("Resting heart rate, 5", substring = true).performClick()
        appears("Resting heart rate, average 5")
    }

    @Test fun lineDays() {
        show("sleep")
        pictures("line-30d") { appears("Sleep score, average about") }
        assertTrue(spoken("Sleep score, average"), Regex("Sleep score, average about 8\\d, 30 days, steady, \\d days outside your usual").matches(spoken("Sleep score, average")))
    }

    @Test fun lineLargeFont() { show("sleep", 1.3f); pictures("line-30d-font-1.3") { appears("Sleep score, average about") } }

    @Test fun readout() {
        show("sleep")
        appears("Sleep score, average")
        val plot = rule.onNodeWithContentDescription("Sleep score, average", substring = true)
        fun at(x: Float) = plot.performTouchInput { down(Offset(width * x, height * 0.5f)); up() }.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertTrue(at(0.999f).startsWith("Today, 88, "))
        assertTrue(at(0.53f).endsWith(", no value"))
    }

    @Test fun compared() {
        show("sleep")
        pictures("line-compare") { says("Compare with"); rule.onNodeWithText("Alcohol").performScrollTo().performClick(); says("Sleep score in the last 30 days: c. 73 after alcohol (5 days), c. 88 otherwise (21 days).") }
        rule.onNodeWithText("Alcohol").performScrollTo().performClick()
        rule.onNodeWithText("after alcohol", substring = true).assertDoesNotExist()
    }

    @Test fun lineWeeks() { show("sleep"); pictures("line-90d") { says("90 D"); rule.onNodeWithText("90 D").performClick(); appears("weekly averages"); rule.onNodeWithText("Alcohol").performScrollTo().performClick() } }

    @Test fun lineMonths() { show("sleep"); pictures("line-1y") { says("1 Y"); rule.onNodeWithText("1 Y").performClick(); appears("monthly averages"); rule.onNodeWithText("Workout").performScrollTo().performClick() } }

    @Test fun columnDays() {
        show("steps")
        pictures("columns-30d") { appears("Steps, average") }
        assertTrue(spoken("Steps, average"), Regex("Steps, average 8,\\d{3} steps, 30 days, steady, \\d days outside your usual").matches(spoken("Steps, average")))
        rule.onNodeWithContentDescription("Latest · Yesterday, ", substring = true).assertExists() // today is still being counted
    }

    @Test fun columnNights() { show("sleep_min"); pictures("columns-asleep-30d") { appears("Time asleep, average about") } }

    @Test fun columnWeeks() { show("steps"); pictures("columns-90d") { says("90 D"); rule.onNodeWithText("90 D").performClick(); appears("weekly averages") } }

    @Test fun columnMonths() { show("steps"); pictures("columns-1y") { says("1 Y"); rule.onNodeWithText("1 Y").performClick(); appears("monthly averages") } }

    @Test fun activityToday() { show("activity"); pictures("line-today-unfinished") { appears("Activity score, average about") } }

    @Test fun allZero() { show("breath_min"); pictures("columns-zero") { says("0 min on every day shown.") } }

    @Test fun oneValueAndNone() {
        show("fitness")
        appears("Fitness estimate, average about 44, 3 days")
        rule.onNodeWithText("90 D").performClick()
        says("No week has the 4 days an average needs.")
        assertTrue(rule.onAllNodesWithContentDescription("Fitness estimate, average", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun nothing() { show("cardio_load"); says("Not enough data yet") }

    @Test fun weeksAndMonths() {
        val last = LocalDate.of(2026, 3, 5)
        val all = (0L..89).associate { last.minusDays(it) to 10.0 }
        val weeks = stretches(all - (0L..3).map { last.minusDays(it) }.toSet(), last.minusDays(89), last, 90)
        assertEquals(13, weeks.size)
        assertEquals(listOf(3, null), weeks.last().let { listOf(it.n, it.value) }) // three values are too few
        assertEquals(10.0, weeks.first().value!!, 0.0)
        val months = stretches((0L..63).associate { last.minusDays(it) to it.toDouble() }, last.minusDays(63), last, 365)
        assertEquals(listOf("2026-01-01/31", "2026-02-01/28", "2026-03-01/5"), months.map { "${it.from}/${it.n}" })
        assertNull(months.last().value)
        assertEquals((5 + 32) / 2.0, months[1].value!!, 1e-9) // 5 to 32 days ago
        assertEquals(0.5f, months.place(LocalDate.of(2026, 2, 14)), 0.02f)
        assertEquals(slot(0, 30), stretches(all, last.minusDays(29), last, 30).place(last.minusDays(29)), 1e-6f)
    }

    @Test fun directionNeedsAQuarterOfTheUsualWidth() {
        assertEquals("Steady", direction(listOf(80.0, null, 82.0), 78.0..86.0, 1))
        assertEquals("Going up", direction(listOf(80.0, null, 82.5), 78.0..86.0, 1))
        assertEquals("Going down", direction(listOf(null, 90.0, 80.0), 78.0..86.0, 1))
        assertNull(direction(listOf(80.0, 90.0), 78.0..86.0, 7))
        assertNull(direction(listOf(80.0, 90.0), null, 1))
    }

    @Test fun marksThatWouldTouchAreLeftOut() {
        fun every(n: Int) = (0L..60 step n.toLong()).map { today.minusDays(60 - it) }
        assertEquals(listOf(false, true, true), listOf(30, 90, 365).map { crowded(every(1), it) })
        assertEquals(listOf(false, false, true), listOf(30, 90, 365).map { crowded(every(3), it) })
        assertFalse(crowded(every(11) + today.plusDays(1), 365)) // one pair does not make a smear
        assertFalse(crowded(listOf(today), 365))
    }

    @Test fun daysWithAndWithoutAreSplitAsTheServerDoes() {
        val d = LocalDate.of(2026, 12, 23)
        val values = (0L..9).map { d.minusDays(it) }.toSet()
        val since = d.minusDays(9)
        val (with, without) = splitDays("alcohol", "hrv", setOf(d, d.minusDays(1), d.minusDays(4)), values, since, d)
        assertEquals(listOf(d.minusDays(3), d), with) // the night after; today's drink has no night yet
        assertEquals(7, without.size) // the oldest value has no day before it in the journal
        val steps = splitDays("alcohol", "steps", setOf(d, d.minusDays(4)), values, since, d)
        assertEquals(listOf(d.minusDays(4)), steps.first)
        assertFalse(d in steps.second)
        val sick = splitDays("sick", "hrv", setOf(d.minusDays(4)), values, since, d)
        assertEquals(listOf(d.minusDays(4)), sick.first)
        assertEquals(6, sick.second.size) // nine days without the sick one and its two neighbours
    }
}
