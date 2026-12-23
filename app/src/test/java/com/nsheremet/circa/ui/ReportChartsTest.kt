package com.nsheremet.circa.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** The charts of Reports and of the week on invented data: what they say, and their pictures in captures/c9. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = SHOT_PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReportChartsTest {
    @get:Rule val rule = createComposeRule()

    private fun clock(hours: String) = Settings.System.putString(ApplicationProvider.getApplicationContext<Context>().contentResolver, Settings.System.TIME_12_24, hours)
    @Before fun clock24() { clock("24") }
    @After fun clockAsItWas() { is24h = false }

    private val monday = LocalDate.of(2026, 12, 14)
    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject
    private fun spoken(text: String) = rule.onNodeWithContentDescription(text, substring = true).assertExists()
    private fun show(content: @Composable () -> Unit) = rule.setContent { AppTheme(false) { Column { content() } } }

    private fun week(first: LocalDate = monday) = listOf(
        """"sleep_min":431,"steps":6340,"workout_min":0,"rhr":54,"hrv":44,"stressed_min":30,"valence":4,"energy":3""",
        """"sleep_min":388,"steps":4120,"workout_min":45,"rhr":55,"hrv":41,"stressed_min":0,"valence":3,"energy":null""",
        """"sleep_min":452,"steps":null,"workout_min":0,"rhr":null,"hrv":null,"stressed_min":null,"valence":null,"energy":null""",
        """"sleep_min":null,"steps":7512,"workout_min":30,"rhr":61,"hrv":36,"stressed_min":0,"valence":2,"energy":2""",
        """"sleep_min":467,"steps":7737,"workout_min":62,"rhr":56,"hrv":43,"stressed_min":30,"valence":4,"energy":4""",
        """"sleep_min":405,"steps":510,"workout_min":0,"rhr":53,"hrv":47,"stressed_min":0,"valence":5,"energy":3""",
        """"sleep_min":498,"steps":5984,"workout_min":25,"rhr":54,"hrv":45,"stressed_min":30,"valence":4,"energy":4""",
    ).mapIndexed { i, d -> json("""{"date":"${first.plusDays(i.toLong())}","need_min":450,$d}""") }
    private val days = week()
    private val empty = List(7) { json("""{"date":"${monday.plusDays(it.toLong())}","need_min":450,"workout_min":0}""") }
    private fun past(end: LocalDate, vararg v: Int) = v.mapIndexed { i, x -> end.minusDays(v.size - 1L - i) to x.toDouble() }.toMap()
    private val sunday = monday.plusDays(6)
    private val rhr = past(sunday, 53, 55, 52, 56, 54, 57, 55, 54, 55, 61, 56, 53, 54)
    private val hrv = past(sunday, 42, 40, 44, 38, 46, 49, 43, 44, 41, 36, 43, 47, 45)

    @Test fun weekSleep() {
        rule.shot("c9", "week-sleep") { WeekSleep(monday, days) }
        spoken("Time asleep. 3 of 6 nights reached your need of 7 h 30 min. Mon 14 Dec 7 h 10 min")
        spoken("Thu 17 Dec no sleep recorded")
    }
    @Test fun weekSleepLargeFont() = rule.shot("c9", "week-sleep-font-1.3", 1.3f) { WeekSleep(monday, days) }

    @Test fun weekSteps() {
        rule.shot("c9", "week-steps") { WeekSteps(monday, days, "9 workouts, 2 h 42 min in all: a walk and a workout") }
        spoken("Steps. Most on Friday, 7,737. Mon 14 Dec 6,340, Tue 15 Dec 4,120, workouts 45 min, Wed 16 Dec no reading")
    }
    @Test fun weekStepsLargeFont() = rule.shot("c9", "week-steps-font-1.3", 1.3f, { onNodeWithContentDescription("Steps.", substring = true).performClick() }) {
        WeekSteps(monday, days.map { JsonObject(it + ("steps" to json("""{"a":12345}""")["a"]!!)) }, null)
    }

    @Test fun weekBody() {
        rule.shot("c9", "week-body") { WeekBody(monday, days, rhr, hrv) }
        spoken("Resting heart rate, 6 of 7 days measured, average 56 bpm, outside your usual: Thu 17 Dec 61")
        spoken("HRV, 43 ms, in your usual, 40 to 46")
        rule.onNodeWithText("About 30 min on Monday, Friday and Sunday, none on the other days with readings.").assertExists()
    }
    @Test fun weekBodyLargeFont() = rule.shot("c9", "week-body-font-1.3", 1.3f) { WeekBody(monday, days, rhr, null) }

    @Test fun weekStress() {
        rule.shot("c9", "week-stress") { WeekStress(monday, listOf(30.0, 0.0, null, 90.0, 150.0, 0.0, 60.0)) }
        spoken("Minutes stressed a day. Most on Friday, about 2 h 30 min. Mon 14 Dec 30 min")
    }

    @Test fun weekMind() {
        rule.shot("c9", "week-mind") { WeekMind(monday, days) }
        spoken("Mood and energy from 1 to 5. Mood 3.7 over 6 days, energy 3.2 over 5 days.")
    }

    @Test fun weekWithoutValuesSaysSo() {
        show { WeekSleep(monday, empty); WeekSteps(monday, empty, null); WeekBody(monday, empty, null, null); WeekMind(monday, empty) }
        listOf("No sleep recorded in this week.", "No steps recorded in this week.", "No readings in this week.", "No mood or energy logged in this week.")
            .forEach { rule.onNodeWithText(it).assertExists() }
    }

    /** What the chart no longer writes on the surface is one tap on its title away. */
    @Test fun aChartOpensItsNotes() {
        show { DayDots("Resting heart rate", "bpm", monday, week().map { d -> d["rhr"].toString().toDoubleOrNull() }, rhr) }
        listOf("Your usual · 53–56", "Average of 6 days", "Coloured dot: a day outside your usual").let { notes ->
            notes.forEach { rule.onNodeWithText(it).assertDoesNotExist() }
            rule.onNodeWithContentDescription("Resting heart rate, 56 bpm, in your usual, 53 to 56, average of 6 days").performClick()
            notes.forEach { rule.onNodeWithText(it).assertExists() }
        }
    }

    @Test fun oneValueAndEqualValues() {
        val one = listOf(null, null, 54.0, null, null, null, null)
        show { DayDots("One", "bpm", monday, one, null); DayDots("Same", "bpm", monday, List(7) { 54.0 }, past(sunday, *IntArray(14) { 54 })); DayDots("None", "bpm", monday, List(7) { null }, rhr) }
        spoken("One, 1 of 7 days measured, average 54 bpm, highest 54, lowest 54")
        spoken("Same, 7 of 7 days measured, average 54 bpm, no day outside your usual")
        rule.onNodeWithText("None: no readings in these days.").assertExists()
    }

    @Test fun stressInASentence() {
        assertEquals("None on any day.", stressSentence(monday, List(7) { 0.0 }))
        assertEquals("No readings in this week.", stressSentence(monday, List(7) { null }))
        assertEquals("About 1 h on Tuesday; 30 min on Monday and Wednesday.", stressSentence(monday, listOf(30.0, 60.0, 30.0)))
        assertEquals("About 30 min on Monday, none on the other days.", stressSentence(monday, listOf(30.0, 0.0, 0.0)))
    }

    @Test fun shortStepFigures() {
        assertEquals(listOf("0", "510", "7.7k", "12.3k"), listOf(0.0, 510.0, 7737.0, 12345.0).map(::thousands))
    }

    @Test fun readinessIsOneFigure() {
        rule.shot("c9", "today-readiness") { ReadinessWeek(past(sunday, 80, 84, 91, 77, 88, 86, 90, 85, 84, 92, 88, 87, 90, 86), sunday) }
        spoken("7-day readiness, about 87, in your usual, 84 to 90, average of 7 days")
    }
    @Test fun readinessNeedsThreeDays() {
        show { ReadinessWeek(past(sunday, 80, 84), sunday) }
        rule.onNodeWithText("The average readiness of a week needs 3 days with a score.").assertExists()
    }

    private val today = LocalDate.now()
    private val signals = past(today, 6, 9, 0, 4, 12, 8, 5, 10, 7, 3, 9, 14, 11, 6, 8, 10, 22, 38, 31, 9)
    @Test fun bodySignals() {
        rule.shot("c9", "body-signals") { BodySignals14(signals, today) }
        spoken("Body signals, 14 of 14 days measured, average 13 of 100, above your usual: ")
        spoken("Body signals, 13 average, ")
        rule.onNodeWithContentDescription("${dayName(today.minusDays(10))} 3", substring = true).assertDoesNotExist() // low is good: no mark
    }
    @Test fun bodySignalsLargeFont() = rule.shot("c9", "body-signals-font-1.3", 1.3f) { BodySignals14(signals.filterKeys { it != today.minusDays(6) }, today) }
    @Test fun bodySignalsWithoutReadings() {
        show { BodySignals14(emptyMap(), today) }
        rule.onNodeWithText("Body signals: no readings in these days.").assertExists()
    }

    // ---- The day's cards ----

    private val day = today.minusDays(1)
    private fun at(d: LocalDate, min: Int) = midnight(d) + min * 60
    private fun night(d: LocalDate, bed: Int = -27, up: Int = 381) = """{"session":{"start":${at(d, bed)},"end":${at(d, up)},"total_min":395},"naps":[],
        "contributors":{"regularity":82},"sleep_extra":{"regularity":{"sd_min":31,"nights":7,"bed_start_median":690,"bed_end_median":1101}},
        "bedtime":{"status":"ok","start_min":660,"end_min":720,"nights":31},"plan":{"in_bed_by_min":615,"wake_min":1125},
        "stages":[${listOf(0 to 1, 25 to 2, 62 to 1, 95 to 2, 130 to 1, 160 to 3, 184 to 1, 230 to 4, 238 to 1, 262 to 2, 310 to 1, 345 to 3, 380 to 1).joinToString { (m, s) -> """{"t":${at(d, bed + m)},"stage":$s}""" }}]}"""
    private val stress = "{\"points\":[" + (0 until 48).filter { it !in 21..23 }.joinToString { i ->
        """{"t":${at(day, i * 30)},"v":${if (i < 13) 20 else if (i in 29..30 || i == 36) 80 else if (i in 18..20) 60 else 38}}"""
    } + "]}"

    @Test fun nightWithoutStages() {
        show { NightStages(emptyList(), 0.0, 3600.0); YesterdaySteps(listOf(Hour(0, 0.0, false))); YesterdaySteps(listOf(Hour(0, 0.0, true))) }
        listOf("No stages were measured for this night.", "The ring was off on this day.", "No steps on this day.").forEach { rule.onNodeWithText(it).assertExists() }
    }

    @Test fun nightReadingsAreNotStress() {
        val nights = listOf(json(night(day)), json(night(today)))
        val known = stressDay(day, Json.parseToJsonElement(stress), nights)
        assertEquals(0, known.minutes[0]) // the calm readings of the night
        assertEquals(90, known.minutes[3])
        assertTrue(known.blocks.any { it.word == "asleep" })
        // One night did not come: sleep is not known, so no block claims it.
        assertTrue(stressDay(day, Json.parseToJsonElement(stress), listOf(nights[0], null)).blocks.none { it.tone == Tone.NIGHT })
    }

    @Test fun yesterdaySteps() = rule.shot("c9", "yesterday-steps") { YesterdaySteps((0..23).map { Hour(it, if (it in 7..22 && it != 13) 90.0 + (it * 397 % 900) else 0.0, it != 13) }) }

    private fun server() = MethodServer { asked, _ ->
        val path = asked.substringAfter(' ')
        fun trend(v: Map<LocalDate, Double>) = """{"points":[${v.entries.joinToString { """{"date":"${it.key}","value":${it.value}}""" }}]}"""
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1)
        when {
            path.startsWith("/sleep?date=") -> night(LocalDate.parse(path.substringAfter("=")))
            path.startsWith("/stress") -> stress
            path.startsWith("/trends?metric=rhr") -> trend(past(monday.plusDays(6), 53, 55, 52, 56, 54, 57, 55, 54, 55, 61, 56, 53, 54))
            path.startsWith("/trends?metric=hrv") -> trend(past(monday.plusDays(6), 42, 40, 44, 38, 46, 49, 43, 44, 41, 36, 43, 47, 45))
            path.startsWith("/trends?metric=strain") -> trend(signals)
            path.startsWith("/trends?metric=readiness") -> trend(past(today, 80, 84, 91, 77, 88, 86, 90, 85, 84, 92, 88, 87, 90, 86))
            path.startsWith("/report/week") -> """{"start":"$monday","days":${week(monday)},"cards":[${
                listOf("week_overview" to "A calm week with one restless night.", "week_sleep" to "Slept 7 h 20 min a night.", "week_activity" to "Walked 32,203 steps this week.",
                    "week_body" to "HRV about the same as your usual.", "week_mind" to "Mood brighter than the week before.").joinToString { (k, t) -> """{"kind":"$k","facts":["9 workouts, 2 h 42 min in all: a walk"],"advice":[],"fallback":"$t"}""" }}]}"""
            path.startsWith("/report") -> """{"date":"$today","cards":[${
                listOf("today" to "Ready for a normal day.", "night" to "Slept 6 h 35 min.", "yesterday" to "Stressed for 1 h 30 min.", "tonight" to "Be in bed by 22:15.", "body" to "Signals were raised for 3 nights.")
                    .joinToString { (k, t) -> """{"kind":"$k","verdict":${if (k == "today") "\"steady\"" else "null"},"facts":[],"advice":[],"fallback":"$t"}""" }}]}"""
            else -> """{"points":[]}"""
        }
    }

    private fun screen(name: String, week: Boolean, vararg said: String) {
        Api.clearCache(ApplicationProvider.getApplicationContext())
        server().use {
            rule.shot("c9", name, act = {
                said.forEach { s -> waitFor { onAllNodes(hasContentDescription(s, substring = true)).fetchSemanticsNodes().isNotEmpty() } }
                waitForIdle()
            }) { ReportScreen(true, onWeek = week) {} }
        }
    }

    @Test @Config(qualifiers = "en-w412dp-h3400dp-420dpi")
    fun reportsScreen() = screen("screen-reports", false, "7-day readiness", "Asleep 23:33 to 06:21", "not counted", "In bed by about 22:15", "Body signals, 14 of 14")

    @Test @Config(qualifiers = "en-w412dp-h3400dp-420dpi")
    fun weekScreen() = screen("screen-week", true, "Time asleep.", "Bed and wake times", "Steps. Most on Friday", "HRV, 6 of 7", "Mood and energy from 1")
}
