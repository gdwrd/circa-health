package com.nsheremet.circa.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.nsheremet.circa.Hold
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.time.LocalDate
import java.util.TimeZone
import kotlin.math.sin

/** The charts of Today: what they say, what a finger reads, their empty states, and a picture of each in captures/c1. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = SHOT_PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TodayChartsTest {
    @get:Rule val rule = createComposeRule()

    private val zone = TimeZone.getDefault()
    private val day = DaySpan(LocalDate.of(2026, 12, 23), java.time.ZoneId.of("Europe/London"))

    @Before fun london() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
        android.provider.Settings.System.putString(RuntimeEnvironment.getApplication().contentResolver, android.provider.Settings.System.TIME_12_24, "24")
        is24h = true
    }
    @After fun back() = TimeZone.setDefault(zone)

    private fun s(min: Int, on: DaySpan = day) = on.from + min * 60L
    private fun hm(h: Int, m: Int = 0) = h * 60 + m
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** Asleep until 06:21, the ring off from 13:15 to 13:55, a walk at 15:10 and a workout at 17:45. */
    private fun body(until: Int) = DayBody(
        listOf(s(0) to s(hm(6, 21))), s(hm(6, 21)),
        (0..until step 5).filter { it !in hm(13, 16)..hm(13, 54) }.map { m ->
            s(m) to if (m < hm(6, 21)) 58 + 2 * sin(m / 23.0) else 76 + 7 * sin(m / 41.0) + 5 * sin(m / 7.0) + (if (m in hm(17, 45)..hm(18, 20)) 58 else if (m in hm(15, 10)..hm(15, 35)) 22 else 0)
        },
        listOf(Triple(s(hm(15, 10)), s(hm(15, 35)), "Walk"), Triple(s(hm(17, 45)), s(hm(18, 20)), "Workout")).filter { it.first < s(until) }, s(-27),
    )
    private fun e(min: Int, metric: String, v: Int? = null) = DayEntry(s(min) * 1000, metric, v, if (metric == "dose") 1 else null)
    private val entries = listOf(
        e(hm(7, 5), "dose"), e(hm(7, 10), "moment_coffee"), e(hm(8), "moment_meal"), e(hm(9, 30), "mood_energy", 4), e(hm(9, 30), "mood_valence", 4), e(hm(12, 40), "moment_meal"),
        e(hm(14, 20), "moment_coffee"), e(hm(16), "moment_anxious"), e(hm(18), "mood_energy", 3), e(hm(18, 1), "mood_valence", 3), e(hm(18, 40), "moment_meal"),
    )
    private val spoken = "Asleep 23:33 to 06:21, now 19:40, 11 entries, Walk 15:10 to 15:35, Workout 17:45 to 18:20, ring off 13:15 to 13:55, heart rate 56 to 144"

    @Composable private fun Day(now: Int, es: List<DayEntry>, body: DayBody?, on: DaySpan = day, onEntry: (DayEntry) -> Unit = {}) =
        DayChart(on, now.toFloat(), es, body, listOf("Headache", "", ""), false, onEntry = onEntry)

    private fun show(content: @Composable () -> Unit) = rule.setContent { AppTheme(dark = false) { content() } }
    private fun ComposeContentTestRule.reading() = onNodeWithContentDescription(spoken).fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    @Test fun myDay() = rule.shot("c1", "my-day") { Day(hm(19, 40), entries, body(hm(19, 35))) }.also { rule.onNodeWithContentDescription(spoken).assertExists() }
    @Test fun myDayTouched() = rule.shot("c1", "my-day-touched", act = {
        onNodeWithContentDescription(spoken).performTouchInput { click(percentOffset(0.76f, 0.88f)) }; waitForIdle()
    }) { Day(hm(19, 40), entries, body(hm(19, 35))) }
    @Test fun myDayLargeFont() = rule.shot("c1", "my-day-font13", 1.3f) { Day(hm(19, 40), entries, body(hm(19, 35))) }
    @Test fun myDayLateSync() = rule.shot("c1", "my-day-morning") { Day(hm(8, 40), entries.take(3), body(hm(7, 50))) }

    @Test fun aFingerReadsTheDayAndTheNotches() {
        val opened = mutableListOf<DayEntry>()
        show { Day(hm(19, 40), entries, body(hm(19, 35))) { opened += it } }
        val chart = rule.onNodeWithContentDescription(spoken)
        chart.performTouchInput { swipe(percentOffset(0.3f, 0.5f), percentOffset(0.72f, 0.5f)) }
        assertTrue(rule.reading(), rule.reading().matches(Regex("""\d\d:\d\d · \d+ bpm( · Walk| · Workout)?""")))
        assertEquals(emptyList<DayEntry>(), opened)
        chart.performTouchInput { click(percentOffset(0.05f, 0.95f)) } // left of the first notch: the nearest one
        chart.assert(hasStateDescription("07:05 Dose · 07:10 Coffee"))
        assertEquals(listOf(entries[0]), opened)
        chart.performTouchInput { click(percentOffset(0.05f, 0.3f)) }
        assertTrue(rule.reading(), rule.reading().startsWith("00:00 · 58 bpm · asleep"))
        assertEquals(1, opened.size) // only a tap over the notches goes to the list
    }

    @Test fun whatADayHoldsAtAMinute() {
        val b = body(hm(19))
        val off = ringOff(b.hr.map { it.first }, b.sleep, day.from, s(hm(19, 40)))
        fun at(min: Int) = dayAt(min.toFloat(), day, b, off, s(hm(19, 40))).second
        assertEquals("13:30 · ring off 13:15–13:55", at(hm(13, 30)))
        assertEquals("19:40 · no readings since 19:00", at(hm(23))) // hours ahead read as now
        assertTrue(at(hm(15, 12)).endsWith(" · Walk"))
        val quiet = DayBody(emptyList(), null, listOf(s(600) to 61.0), emptyList())
        assertEquals("10:00 · 61 bpm", dayAt(605f, day, quiet, emptyList(), s(700)).second)
        assertEquals("11:00 · no reading", dayAt(660f, day, quiet, emptyList(), s(700)).second)
    }

    @Test fun neighboursAreReadTogether() {
        val word = { e: DayEntry -> e.metric.substringAfter('_') + (e.v ?: "") }
        assertEquals("18:00 energy3 · 18:01 valence3", loggedAt(entries, 8, word))
        assertEquals("09:30 energy4, valence4", loggedAt(entries, 3, word))
        assertEquals("16:00 anxious", loggedAt(entries, 7, word))
    }

    @Test fun anEmptyDaySaysSo() {
        show {
            Column {
                Day(hm(8), emptyList(), DayBody(emptyList(), null, emptyList(), emptyList()))
                Day(hm(9), emptyList(), DayBody(emptyList(), null, emptyList(), emptyList(), read = false))
            }
        }
        rule.onNodeWithText("No heart rate readings yet").assertExists()
        rule.onNodeWithText("The ring's readings could not be loaded").assertExists()
        rule.onNodeWithContentDescription("entries", substring = true).assertDoesNotExist()
    }

    @Test fun entriesShowWithoutReadings() = rule.shot("c1", "my-day-no-readings") { Day(hm(19, 40), entries, DayBody(emptyList(), null, emptyList(), emptyList())) }
        .also { rule.onNodeWithContentDescription("Now 19:40, 11 entries").assertExists() }

    @Test fun aSingleReadingAndALongDay() {
        val long = DaySpan(LocalDate.of(2026, 10, 25)) // 25 hours
        rule.shot("c1", "my-day-25h") { Day(1500, listOf(DayEntry(s(hm(13), long) * 1000, "moment_meal")), DayBody(emptyList(), null, listOf(s(hm(13), long) to 61.0), emptyList()), long) }
        rule.onNodeWithContentDescription("1 entry, ", substring = true).assert(hasContentDescription("heart rate 61 to 61", substring = true))
            .performTouchInput { click(percentOffset(0.5f, 0.95f)) }.assert(hasStateDescription("12:00 Meal")) // the thirteenth hour of that day
    }

    private val guesses = listOf(82 to 88, 75 to 79, 90 to 84, 70 to 81, 85 to 86, 80 to 91, 88 to 87, 78 to 74, 86 to 91).map { (a, b) -> a.toDouble() to b.toDouble() }
    @Test fun guess() = rule.shot("c1", "guess") { GuessChart(guesses, true, 6) }
        .also { rule.onNodeWithContentDescription("Your guess against the ring on 9 mornings, usually within 6 points. Latest: you said 86, the ring 91.").assertExists() }
    @Test fun oneGuessFarOff() = rule.shot("c1", "guess-one", 1.3f) { GuessChart(listOf(20.0 to 91.0), false, null) }
    @Test fun noGuess() { show { GuessChart(emptyList(), false, null) }; rule.onNodeWithText("The chart appears after your first guess.").assertExists() }

    @Test fun whatIf() = rule.shot("c1", "what-if") {
        InsetCard(color = androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer) {
            Column(Modifier.padding(AppSpace.l), verticalArrangement = Arrangement.spacedBy(AppSpace.s)) { WhatIf(json("""{"median":88,"lo":84,"hi":92,"n":23}"""), json("""{"median":81,"lo":76,"hi":86,"n":12}""")) }
        }
    }.also { rule.onNodeWithContentDescription("After rest, readiness is usually 84 to 92. After training, 76 to 86.").assertExists() }
    @Test fun whatIfAllTheSame() = rule.shot("c1", "what-if-same", 1.3f) { json("""{"median":100,"lo":100,"hi":100,"n":5}""").let { WhatIf(it, it) } }
        .also { rule.onNodeWithContentDescription("After rest, readiness is usually 100. After training, 100.").assertExists() }

    @Test fun nights() = rule.shot("c1", "nights") { Column(verticalArrangement = Arrangement.spacedBy(AppSpace.s)) { RaisedNights(2, 3, 3.0, 4) } }
        .also { rule.onNodeWithText("Raised for 2 nights, usually 3").assertExists() }
    @Test fun nightsInWords() {
        assertEquals("Raised for 1 night, usually 1.5", raisedText(1, 1.5, 2))
        assertEquals("Raised for 2 nights, last time 4", raisedText(2, null, 4))
        assertEquals("No raised nights so far, usually none", raisedText(0, 0.0, null))
        assertEquals("Raised for 2 nights", raisedText(2, null, null))
    }

    @Test fun tape() = rule.shot("c1", "fell-asleep") { Tape(Hold("p", "An hour of rain", 3_600_000, 22 * 60_000, 50 * 60_000, 28 * 60_000), "A 1 h item: you fell asleep about 22 min in.", Modifier.fillMaxWidth()) }
        .also { rule.onNodeWithContentDescription("A 1 h item: you fell asleep about 22 min in.").assertExists() }
}

/** The whole page on a phone, for a day that is over: a picture of its top, and the way from a notch to its row. */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-w412dp-h900dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TodayPageTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val date = LocalDate.now().minusDays(1)
    private val from = DaySpan(date).from
    private val moments = listOf("coffee" to 430, "meal" to 480, "snack" to 640, "meal" to 760, "coffee" to 860, "nap" to 960)
    private var calm = false
    private var said = 86
    private val server = MethodServer { what, _ ->
        when {
            what.startsWith("GET /today") -> """{"date":"$date","baseline_days":"14/14","calm":"$calm","readiness":{"score":91,"contributors":{}},"sleep":{"score":86},"activity":{"score":80},
                "guess":{"on":"true","value":$said,"days":[]},"inputs":{"rhr":54,"hrv":44,"steps":7420,"sleep_min":405},"vitals":{"spo2":97,"hr":72},
                "workouts":[{"start":${from + 910 * 60},"end":${from + 935 * 60},"minutes":25,"kind":"walk","confirmed":"true"}],
                "moments":[${moments.joinToString { (k, m) -> """{"kind":"$k","ts":${from + m * 60}}""" }}]}"""
            what.startsWith("GET /hr") -> """{"points":[${(0..1435 step 5).filter { it !in 796..834 }.joinToString { m -> """{"t":${from + m * 60},"bpm":${if (m < 381) 57 + m % 4 else 72 + m % 13 + (if (m in 910..935) 25 else 0)}}""" }}]}"""
            what.startsWith("GET /sleep?date=$date") -> """{"session":{"start":${from - 27 * 60},"end":${from + 381 * 60}}}"""
            what.startsWith("GET /trends") -> """{"points":[${(1..20).joinToString { """{"date":"${date.minusDays(21L - it)}","value":${(if ("hrv" in what) 42 else if ("rhr" in what) 53 else 86) + it % 5}}""" }}]}"""
            what.startsWith("GET /journal") -> """{"entries":[]}"""
            else -> null
        }
    }

    @After fun close() { rule.drainWrites(); server.close() }

    @Test fun calmModeSaysTheGuessInsideItsSentence() {
        calm = true; said = 40
        rule.setContent { AppTheme(dark = false) { TodayScreen(true, {}) } }
        rule.waitFor { rule.onAllNodesWithText("You said take it easy.").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aTappedNotchBringsItsRowIntoView() {
        rule.setContent { AppTheme(dark = false) { TodayScreen(true, {}) } }
        rule.waitFor { rule.onAllNodesWithText("You said 86.").fetchSemanticsNodes().isNotEmpty() }
        save("today-top")
        rule.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("entries", substring = true))
        rule.onNodeWithText("Show all 7").assertExists()
        save("today-my-day")
        rule.onNodeWithContentDescription("6 entries", substring = true).performTouchInput { click(percentOffset(0.05f, 0.97f)) }
            .assert(hasStateDescription("${clock(from + 430 * 60.0)} Coffee"))
        rule.onNodeWithText("Show the last 3").assertExists()
        rule.onNodeWithText(clock(from + 430 * 60.0)).assertIsDisplayed()
        save("today-tapped")
    }

    private fun save(name: String) {
        val view = rule.activity.window.decorView
        val picture = rule.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
        File("../captures/c1/$name.png").absoluteFile.apply { parentFile!!.mkdirs() }.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
