package com.nsheremet.circa.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.nsheremet.circa.Prefs.goalsPushed
import com.nsheremet.circa.Prefs.sleepNeedHours
import com.nsheremet.circa.Prefs.stepGoal
import com.nsheremet.circa.Prefs.vmUrl
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.time.LocalDate

private const val W360 = "en-w360dp-h800dp-420dpi"
private const val TALL360 = "en-w360dp-h2600dp-420dpi"

/** The small faults of 6.1.0: whole days in the strip, a line that wraps, large fonts, goals saved during the start, answers that did not come. Pictures in captures/s1. */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = W360)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolishTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var server: MethodServer? = null
    @After fun close() { server?.let { rule.drainWrites(); it.close() } }

    private fun show(content: @Composable () -> Unit) = rule.setContent { AppTheme(dark = false) { content() } }
    private fun save(name: String) {
        val view = rule.activity.window.decorView
        val picture = rule.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
        File("../captures/s1/$name.png").absoluteFile.apply { parentFile!!.mkdirs() }.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ---- The strip of days ----

    private val today = LocalDate.of(2026, 12, 23)
    private fun strip(name: String) {
        var scores by mutableStateOf(emptyMap<LocalDate, Int>())
        show { Column(Modifier.padding(AppSpace.l)) { DayPicker(today, scores, "sleep", today) {} } }
        val row = rule.onNode(hasScrollAction())
        /** The days on the screen, oldest first, each with all of its width inside the row. */
        fun days(): List<Pair<Float, String>> {
            val edge = row.fetchSemanticsNode().boundsInRoot
            return rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes().mapNotNull { n ->
                val left = n.positionInRoot.x
                val right = left + n.size.width
                if (right <= edge.left + 1 || left >= edge.right - 1) return@mapNotNull null // a snap may end a pixel short
                assertTrue("$left to $right in $edge", left >= edge.left - 1 && right <= edge.right + 1)
                left to n.config[SemanticsProperties.ContentDescription].single().substringBefore(',')
            }.sortedBy { it.first }
        }
        val first = days()
        assertEquals(7, first.size)
        assertEquals("Thursday 17 December" to "Wednesday 23 December", first.first().second to first.last().second)
        rule.runOnIdle { scores = (0L..90).associate { today.minusDays(it) to 60 + (it * 7 % 40).toInt() } }
        assertEquals(first, days())
        save("strip-$name")
        row.performTouchInput { down(center); repeat(9) { moveBy(androidx.compose.ui.geometry.Offset(17f, 0f)) }; advanceEventTime(500); up() }
        rule.waitForIdle()
        assertEquals(7, days().size)
        row.performTouchInput { swipeRight() }
        rule.waitForIdle()
        assertEquals(7, days().size)
        assertTrue(days().last().second != "Wednesday 23 December")
        save("strip-$name-back")
    }
    @Test fun wholeDaysAt360() = strip("360")
    @Test @Config(qualifiers = "en-w412dp-h640dp-420dpi") fun wholeDaysAt412() = strip("412")
    @Test @Config(qualifiers = "en-w800dp-h640dp-420dpi") fun wholeDaysAt800() = strip("800")

    // ---- Last week's workouts ----

    @Test fun theWorkoutsLineWraps() {
        val monday = LocalDate.of(2026, 12, 14)
        val line = "9 workouts, 2 h 42 min in all: a walk and a workout"
        val week = Json.parseToJsonElement("""{"days":[${(0..6).joinToString { """{"date":"${monday.plusDays(it.toLong())}","steps":${4000 + it * 500}}""" }}]}""") as JsonObject
        val card = ReportCard("week_activity", null, emptyList(), "Walked 38,500 steps this week.", null, false, monday, listOf(line))
        show { Box(Modifier.padding(AppSpace.l)) { ReportCardView(card, week = week) } }
        rule.waitFor { rule.onAllNodesWithText(line).fetchSemanticsNodes().isNotEmpty() }
        val laid = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(line).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
        save("week-workouts-360")
        assertEquals(2, laid.single().lineCount)
        assertFalse(laid.single().hasVisualOverflow)
    }

    // ---- Today ----

    private val now = LocalDate.now()
    private fun today(nights: Int = 14, trends: Boolean = true) {
        server = MethodServer { what, _ ->
            when {
                what.startsWith("GET /today") -> """{"date":"$now","baseline_days":"$nights/14","readiness":{"score":91,"contributors":{"resting_hr":80}},"sleep":{"score":86},"activity":{"score":80},
                    "inputs":{"rhr":54,"hrv":44,"steps":7420,"sleep_min":405},"vitals":{"spo2":97,"hr":72},"temp":{"median":34.6}}"""
                what.startsWith("GET /trends") && trends -> """{"points":[${(1..20).joinToString { """{"date":"${now.minusDays(21L - it)}","value":${(if ("temp" in what) 34 else if ("hrv" in what) 42 else if ("rhr" in what) 53 else 86) + it % 5}}""" }}]}"""
                what.startsWith("GET /journal") -> """{"entries":[]}"""
                else -> null
            }
        }
        Api.clearCache(rule.activity)
        show { TodayScreen(true, {}) }
        rule.waitFor { rule.onAllNodesWithText("Why this score").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test @Config(qualifiers = TALL360, fontScale = 2f) fun aLargeFont() { today(); save("today-font-2") }
    @Test @Config(qualifiers = TALL360, fontScale = 2f) fun aLargeFontWhileLearning() { today(nights = 9); save("today-font-2-learning") }
    @Test @Config(qualifiers = TALL360, fontScale = 1.3f) fun aLargerFont() { today(nights = 9); save("today-font-1.3-learning") }
    @Test @Config(qualifiers = TALL360) fun aNormalFont() { today(nights = 9); save("today-font-1-learning") }

    @Test @Config(qualifiers = "en-w412dp-h2600dp-420dpi") fun withoutTrendsNoWordAboutTheUsual() {
        today(trends = false)
        rule.onNodeWithText("54 bpm").assertExists()
        rule.onNodeWithText("34.6 °C").assertExists()
        save("today-no-trends")
        rule.onNodeWithText("usual", substring = true, ignoreCase = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("usual", substring = true, ignoreCase = true).assertDoesNotExist()
    }
    @Test @Config(qualifiers = "en-w412dp-h2600dp-420dpi") fun withTrendsTheUsualIsThere() {
        today()
        rule.onNodeWithContentDescription("HRV, 44 ms, in your usual", substring = true).assertExists()
        rule.onNodeWithContentDescription("Resting heart rate, 54 bpm, in your usual", substring = true).assertExists()
    }

    // ---- Lines that wrap ----

    @Test fun aFindingAboutYesterdayTakesTwoLines() {
        val effects = listOf("bed_start" to 120, "bed_start" to -120, "sleep_score" to 20, "sleep_score" to -20).map { (m, d) -> Json.parseToJsonElement("""{"metric":"$m","delta":$d}""") as JsonObject }
        val all = BECAUSE_WORDS.keys.flatMap { k -> effects.map { yesterdayText(k, it)!! } }
        // As wide as the text of a card: the page's margin and the card's own on both sides.
        show { Column(Modifier.padding(horizontal = AppSpace.l * 2).verticalScroll(rememberScrollState())) { all.forEach { Text(it, style = AppType.subhead) } } }
        val lines = all.associateWith { text ->
            val laid = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
            laid.single().lineCount
        }
        save("yesterday-360")
        assertTrue("$lines", lines.values.all { it <= 2 })
        assertEquals("Yesterday: feeling unwell. After it your sleep score is about 20 points higher.", all.maxBy { it.length })
    }

    @Test fun aWrappedRangeHasNoDot() {
        show { Column { BandRow("Light", 265.0, "4 h 25", "", 235.0..305.0, format = { duration(it.toInt()) }); BandRow("HRV", 44.0, "44", "ms", 42.0..46.0) } }
        save("band-360")
        rule.onNodeWithContentDescription("Light, 4 h 25, in your usual, 3 h 55 min to 5 h 5 min").assertExists()
    }
    @Test @Config(qualifiers = W360, fontScale = 1.3f) fun theLineAboveAPlotIsNotCut() {
        val values = List(30) { 20.0 + it % 7 }
        show {
            Box(Modifier.padding(AppSpace.l)) {
                Plot("chart", listOf(Panel(96.dp, valueScale(values)) { days(slots(values)) }), emptyList(), rest = "Line: 7 days. Today so far: 21. ● outside your usual", read = { x, _ -> Reading(x, "Mon 14 Dec, 21") })
            }
        }
        save("plot-line-1.3")
        val before = rule.onNodeWithContentDescription("chart").fetchSemanticsNode().size
        rule.onNodeWithContentDescription("chart").performTouchInput { click(percentOffset(0.5f, 0.8f)) }
        rule.waitForIdle()
        save("plot-line-1.3-touched")
        assertEquals(before, rule.onNodeWithContentDescription("chart").fetchSemanticsNode().size)
    }

    // ---- Goals ----

    /** [atGet] runs while the server's answer with the old goals is on its way. */
    private fun load(atGet: (Context) -> Unit): Context {
        val ctx = rule.activity
        val old = """{"step_goal":8000,"sleep_need_min":450}"""
        val s = TinyServer { method, _ -> if (method == "GET") atGet(ctx); old }
        ctx.vmUrl = s.url
        ctx.stepGoal = 9000
        ctx.sleepNeedHours = 7f
        ctx.goalsPushed = true
        runBlocking { loadGoals(ctx) }
        s.close()
        return ctx
    }
    @Test fun aGoalSavedDuringTheStartIsNotOverwritten() {
        val ctx = load { it.stepGoal = 12000 }
        assertEquals(12000, ctx.stepGoal)
        assertEquals(7f, ctx.sleepNeedHours)
    }
    @Test fun theStartCopiesTheServersGoals() {
        val ctx = load {}
        assertEquals(8000, ctx.stepGoal)
        assertEquals(7.5f, ctx.sleepNeedHours)
    }
}
