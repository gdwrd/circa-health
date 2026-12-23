package com.nsheremet.circa.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sin

/** Every chart of Sleep on invented nights: its picture in captures/c2, what a screen reader says, and what stands there without data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = SHOT_PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SleepChartsTest {
    @get:Rule val rule = createComposeRule()

    private fun clock(hours: String) = Settings.System.putString(ApplicationProvider.getApplicationContext<Context>().contentResolver, Settings.System.TIME_12_24, hours)
    @Before fun clock24() { clock("24") }
    @After fun clockAsItWas() { is24h = false }

    private val day = LocalDate.of(2026, 12, 22)
    private fun at(day: LocalDate, min: Int) = day.atStartOfDay(ZoneId.systemDefault()).toEpochSecond() + min * 60.0
    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject
    private fun spoken(text: String) = rule.onNodeWithContentDescription(text, substring = true).assertExists()

    /** [text] is not on the surface until a tap on [title]. */
    private fun opens(title: String, text: String) {
        rule.onNodeWithText(text, substring = true).assertDoesNotExist()
        rule.onNodeWithText(title).performClick()
        rule.onNodeWithText(text, substring = true).assertExists()
    }

    // 23:33 to 06:21, the ring off from 04:13 to 04:43.
    private val start = at(day.minusDays(1), 1413)
    private val end = at(day, 381)
    private val segs = listOf(0 to 1, 25 to 2, 62 to 1, 95 to 2, 130 to 1, 160 to 3, 184 to 1, 230 to 4, 238 to 1, 262 to 2, 280 to 0, 310 to 1, 345 to 3, 380 to 1, 408 to 0)
        .zipWithNext().filter { it.first.second > 0 }.map { (a, b) -> Seg(start + a.first * 60, start + b.first * 60, a.second) }
    private val hr = (0..405 step 15).filter { it !in 280..309 }.map { HrPt(start + it * 60, 55.0 + (16.0 / (1 + it / 40.0)).toInt() + (3 * sin(it / 19.0)).toInt()) }

    @Composable private fun Stages() = Hypnogram(segs, start, end, hr, hr.first { it.bpm <= hr.minOf { p -> p.bpm } * 1.05 })

    @Test fun stages() {
        rule.shot("c2", "stages") { Stages() }
        spoken("Asleep 23:33 to 06:21, awake once, most deep sleep before 02:00. Heart rate settled by ")
    }
    @Test fun stagesLargeFont() { clock("12"); rule.shot("c2", "stages-font-1.3", 1.3f) { Stages() } }
    @Test fun stagesRead() {
        rule.shot("c2", "stages-read", act = { onNodeWithContentDescription("Asleep", substring = true).performTouchInput { down(Offset(width * 0.55f, height * 0.4f)); up() } }) { Stages() }
        rule.onNodeWithContentDescription("Asleep", substring = true).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
    }
    @Test fun aNightWithoutStagesShowsOnlyTheHeart() {
        rule.shot("c2", "heart-only") { Hypnogram(emptyList(), start, end, listOf(HrPt(start + 9000, 56.0)), null) }
        spoken("Asleep 23:33 to 06:21. Heart rate lowest 56")
    }

    @Test fun timeInStages() {
        rule.shot("c2", "time-in-stages") { StageRows(listOf(12.0, 98.0, 220.0, 65.0), listOf(8.0..20.0, 80.0..95.0, 200.0..240.0, 55.0..80.0)) }
        spoken("Deep, about 1 h 05, in your usual, 55 min to 1 h 20".replace("55 min", "55\u00A0min").replace("1 h 20", "1\u00A0h\u00A020"))
        rule.onNodeWithContentDescription("Deep, about", substring = true).performClick()
        rule.onNodeWithText("Your usual · 55\u00A0min–1\u00A0h\u00A020. 16 % of this night.", substring = true).assertExists()
    }
    @Test fun timeInStagesWhileLearning() {
        rule.shot("c2", "time-in-stages-learning", 1.3f) { StageRows(listOf(0.0, null, 380.0, 65.0), List(4) { null }) }
        spoken("Awake, 0 min, learning your usual")
        spoken("REM, —, learning your usual")
        spoken("Deep, about 1 h 05, learning your usual")
    }

    private fun session(day: LocalDate, bed: Int, up: Int, total: Int) = json("""{"start":${at(day.minusDays(1), bed)},"end":${at(day, up)},"total_min":$total}""")
    private val week = listOf(
        session(day.minusDays(6), 1430, 415, 390), session(day.minusDays(5), 1425, 430, 432), session(day.minusDays(4), 1455, 470, 354), null,
        session(day.minusDays(2), 1510, 520, 468), session(day.minusDays(1), 1420, 425, 455), session(day, 1413, 381, 395),
    ).mapIndexed { i, s -> day.minusDays(6L - i) to s }
    private val reg = json("""{"sd_min":31,"nights":6,"bed_start_median":707.5,"bed_end_median":1147.5}""")

    @Test fun regularity() {
        rule.shot("c2", "regularity") { Regularity(82.0, week, reg) }
        spoken("Sat 19 Dec no sleep recorded, Sun 20 Dec 01:10 to 08:40")
        spoken("Bed within 30 min of 23:48 on 5 of 6 nights.")
        opens("Regularity", "Bed within 30 min of the usual time on 5 of 6 nights.")
    }
    @Test fun regularityLargeFont() { clock("12"); rule.shot("c2", "regularity-font-1.3", 1.3f) { Regularity(82.0, week, reg) } }
    @Test fun regularityWhileLearning() {
        rule.shot("c2", "regularity-learning") { Regularity(null, week.takeLast(2), json("""{"sd_min":null,"nights":2,"bed_start_median":696,"bed_end_median":1123}""")) }
        rule.onNodeWithText("2 of 4 nights").assertExists()
        spoken("Learning your rhythm · 2/4 nights. Regularity needs 4 of the last 7. So far bed around ")
        opens("Regularity", "Learning your rhythm. Regularity needs 4 of the last 7 nights. So far bed around ")
    }
    @Test fun regularityWithoutNights() {
        rule.setContent { AppTheme(false) { Regularity(null, listOf(day to null), null) } }
        rule.onNodeWithText("Needs 4 of the last 7 nights").assertExists()
    }

    private val nights = week.map { (d, s) -> d to s?.let { json("""{"session":$it}""") } }

    @Test fun lastNights() {
        rule.shot("c2", "last-nights") { LastNights(nights, 7.5f, json("""{"debt_min":200,"suggest_min":60,"nights":6}"""), true) }
        opens("Last 7 nights", "2 of 6 nights reached your need. An extra 60 min tonight clears about a third.")
        spoken("2 of 6 nights reached your need of 7 h 30 min. An extra 60 min tonight clears about a third.")
        spoken("Hours asleep: Wed 16 Dec 6 h 30 min")
        spoken("Sat 19 Dec not loaded")
    }
    @Test fun lastNightsLargeFont() = rule.shot("c2", "last-nights-font-1.3", 1.3f) { LastNights(nights, 7.5f, null, true) }
    @Test fun lastNightsWithoutSleep() {
        rule.setContent { AppTheme(false) { LastNights(nights.map { it.first to null }, 7.5f, null, true) } }
        rule.onNodeWithText("No sleep recorded in these 7 nights").assertExists()
    }

    private val best = json("""{"status":"ok","start_min":660,"end_min":720,"score_in":84,"score_out":76,"nights":31}""")
    private val plan = json("""{"in_bed_by_min":615,"wake_min":1125}""")

    @Test fun tonight() {
        rule.shot("c2", "tonight") { Bedtime(best, week, plan) }
        rule.onNodeWithContentDescription("Tonight. In bed by about 22:15").assertExists()
        opens("Tonight · in bed by c. 22:15", "Your best nights started between 23:00 and 00:00: sleep quality 84, against 76 at other times, over 31 nights.")
        rule.onNodeWithText("Up at 06:45.").assertExists()
        rule.onNodeWithContentDescription("Earlier than every night this week, this week in bed 23:33 to 01:10").assertExists() // the strip does not repeat the title
    }
    @Test fun tonightWithoutAPlanNamesTheWindow() {
        rule.setContent { AppTheme(false) { Bedtime(best, week, null) } }
        opens("Tonight · c. 23:00–00:00", "Your best nights started in this window: sleep quality 84, against 76 at other times, over 31 nights.")
    }
    @Test fun tonightWithoutABestBedtime() {
        rule.setContent { AppTheme(false) { Bedtime(json("""{"status":"flat","nights":31}"""), week, null) } }
        opens("No clear best bedtime yet", "Similar at every bedtime over 31 nights.")
    }
    @Test fun tonightLargeFont() { clock("12"); rule.shot("c2", "tonight-font-1.3", 1.3f) { Bedtime(best, week, plan) } }
    @Test fun tonightWhileLearning() {
        rule.setContent { AppTheme(false) { Bedtime(json("""{"status":"learning","nights":9}"""), emptyList(), null) } }
        opens("Best bedtime · 9 of 14 nights", "Learning your best bedtime.")
    }
    @Test fun tonightInAReportNamesTheWindow() {
        rule.shot("c2", "tonight-report") { Bedtime(best, week, plan, framed = false) }
        spoken("best window 23:00 to 00:00")
    }

    @Test fun bodyClock() {
        rule.shot("c2", "body-clock") { BodyClock(json("""{"delta_min":62,"weekday_min":900,"weekend_min":962}""")) }
        opens("1 h 2 min later at weekends", "Like flying to Athens every Friday.")
        spoken("Middle of your sleep: 03:00 on weekdays, 04:02 at weekends")
    }
    @Test fun bodyClockLargeFont() { clock("12"); rule.shot("c2", "body-clock-font-1.3", 1.3f) { BodyClock(json("""{"delta_min":-35,"weekday_min":935,"weekend_min":900}""")) } }

    private val temp = (0..13).filter { it !in 8..10 }.map { start + it * 1800 to 34.6 + 0.4 * sin(it / 3.0) }

    @Test fun temperature() {
        rule.shot("c2", "temperature") { SkinTemp(34.7, temp, start, end) }
        spoken("Skin temperature from 34.2 to 35.0 °C, your usual 34.7")
    }
    @Test fun temperatureWithTooLittle() {
        rule.setContent { AppTheme(false) { SkinTemp(34.7, temp.take(1), start, end) } }
        rule.onNodeWithText("Too few readings").assertExists()
    }
}
