package com.nsheremet.circa.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Prefs.vmUrl
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.util.TimeZone

/** The charts of Stress and Resilience on invented data: what they count, what they say, and their pictures in captures/c5. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = SHOT_PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StressScreenTest {
    @get:Rule val rule = createComposeRule()

    private val zone = TimeZone.getDefault()
    @Before fun london() { TimeZone.setDefault(TimeZone.getTimeZone("Europe/London")); is24h = true; clockSetting("24") }
    /** The phone's own setting, which AppTheme reads. */
    private fun clockSetting(hours: String) = Settings.System.putString(ApplicationProvider.getApplicationContext<Context>().contentResolver, Settings.System.TIME_12_24, hours)
    @After fun back() { TimeZone.setDefault(zone); is24h = false }

    private val friday = LocalDate.of(2026, 11, 27)
    private fun at(d: LocalDate, h: Double) = midnight(d) + h * 3600

    /** A reading every half hour from [from] to [to] o'clock, without those of 10:30 to 12:00. */
    private fun readings(d: LocalDate, from: Double = 0.0, to: Double = 24.0) = generateSequence(from) { it + 0.5 }.takeWhile { it < to }.filter { it !in 10.5..11.5 }.map { h ->
        at(d, h) to when {
            h < 7 -> 18.0 + h
            h == 14.5 || h == 15.0 || h == 18.0 -> 78.0 + h / 10
            h in 9.0..10.0 || h in 15.5..17.0 -> 60.0
            h == 21.0 -> 22.0
            else -> 38.0
        }
    }.toList()

    /** Asleep until 06:57 and again from 23:12. */
    private fun nights(d: LocalDate) = listOf(at(d, -0.5) to at(d, 6.95), at(d, 23.2) to at(d, 31.0))
    private fun day(d: LocalDate, points: List<Pair<Double, Double>> = readings(d), now: Double = Double.MAX_VALUE) = StressDay(d, points, nights(d), listOf(at(d, 19.6)), now)

    @Test fun lanesTotalsAndNightAgree() {
        val s = day(friday)
        // 07:00 to 23:00 are 33 half hours, three of them without a reading.
        assertEquals(30 * 30, s.minutes.sum())
        assertEquals(90, s.minutes[3])
        assertEquals(s.minutes[3] / 30, s.blocks.filter { it.tone == Tone.PRIMARY }.sumOf { ((it.to - it.from) * 48 + 0.5).toInt() })
        assertEquals("Longest stressed: 14:30 to 15:30", s.answer)
        assertEquals("14:30, Stressed, 79 of 100", s.at(slot(29, 48))!!.text)
        assertEquals("Asleep 23:30 to 06:57, not counted", s.at(0.1f)!!.text)
        assertEquals("11:00, no reading", s.at(slot(22, 48))!!.text)
        assertEquals(listOf("asleep, not counted", "no reading"), s.blocks.map { it.word }.filter { it.isNotEmpty() }.sorted())
        assertTrue(s.spoken, s.spoken.startsWith("Stress through the day, stressed 1 h 30 min, engaged 3 h 30 min, relaxed 9 h 30 min, restored 30 min, longest stressed: 14:30 to 15:30, highest 80 of 100 at 18:00"))
        assertTrue(s.spoken, s.spoken.endsWith("asleep 23:12 to 07:00, not counted, breathing at 19:36"))
    }

    @Test fun theHoursAheadStayEmpty() {
        val d = LocalDate.now()
        val s = StressDay(d, readings(d, to = 14.0), nights(d).take(1), emptyList(), at(d, 14.9))
        assertNull(s.at(0.9f))
        assertEquals("14:00, no reading yet", s.at(slot(28, 48))!!.text)
        assertEquals("Never stressed while awake", s.answer)
        assertTrue(s.blocks.all { it.to <= 28 / 48f + 0.001f })
        assertEquals("now", s.lines.single().text)
    }

    @Test fun aLongDayAndAShortDayKeepTheirClock() {
        val long = StressDay(LocalDate.of(2026, 10, 25), listOf(at(LocalDate.of(2026, 10, 25), 24.5) to 80.0), emptyList(), emptyList(), Double.MAX_VALUE)
        assertEquals("Stressed from 23:30 to 00:00", long.answer)
        assertEquals(7 / 25f, long.ticks[1].x, 0.001f) // 06:00 is seven hours after midnight
        val short = StressDay(LocalDate.of(2026, 3, 29), listOf(at(LocalDate.of(2026, 3, 29), 22.5) to 80.0), emptyList(), emptyList(), Double.MAX_VALUE)
        assertEquals("Stressed from 23:30 to 00:00", short.answer)
        assertEquals(5 / 23f, short.ticks[1].x, 0.001f)
    }

    @Test fun daysCountOnlyWhatWasMeasured() {
        val d = Days(listOf(friday to 80.0, friday.plusDays(1) to null, friday.plusDays(3) to 91.0))
        assertEquals(listOf(80.0, null, null, 91.0), d.values)
        assertEquals("Average 86, 2 of 4 days measured", d.answer(::whole))
        assertEquals("Readiness, average 86, 2 of 4 days measured, lowest 80, highest 91", d.spoken("Readiness", ::whole))
        assertEquals("Fri 27 Nov, 80", d.at(0f, ::whole).text)
        assertEquals("Sat 28 Nov, nothing measured", d.at(0.3f, ::whole).text)
    }

    @Test fun oneValueAndNoValue() {
        rule.setContent { AppTheme(false) { Column {
            MiniChart("Readiness", listOf(friday to 80.0), AppTheme.colors.tint, false)
            MiniChart("Load", List(14) { friday.plusDays(it.toLong()) to 0.0 }, AppTheme.colors.tint, true)
            MiniChart("Nothing", listOf(friday to null), AppTheme.colors.tint, true)
        } } }
        rule.onNodeWithContentDescription("Readiness, average 80, 1 days", substring = true).assertExists()
        rule.onNodeWithContentDescription("Load, average 0 min, 14 days", substring = true).assertExists()
        rule.onNodeWithText("No readings yet").assertExists()
    }

    @Test fun withoutReadingsTheChartSaysWhy() {
        rule.setContent { AppTheme(false) { Column {
            DayZones(LocalDate.now(), day(LocalDate.now(), emptyList()), listOf(0, 0, 0, 0))
            DayZones(friday, day(friday, readings(friday, to = 6.0)), listOf(0, 0, 0, 0))
            DayZones(friday, null, listOf(0, 60, 0, 30))
        } } }
        rule.onNodeWithText("No readings yet. Stress is read every 30 minutes while you wear the ring.").assertExists()
        rule.onNodeWithText("Read only while you were asleep, which is not counted.").assertExists()
        rule.onNodeWithText("Could not load the readings. Pull down to try again.").assertExists()
        rule.onNodeWithText("Mostly relaxed").assertExists() // the server's totals are still there
    }

    @Test fun theLevelIsSpokenAsAStep() {
        rule.setContent { AppTheme(false) { Resilience(level("exceptional")) {} } }
        rule.onNode(hasContentDescription("Exceptional, level 5 of 5.", substring = true)).assertExists()
    }

    private fun level(name: String) = JsonObject(mapOf("resilience" to JsonPrimitive(name)))

    @Test fun stressDay() = rule.shot("c5", "stress-day") { DayZones(friday, day(friday), emptyList()) }
    @Test fun stressLargeFont() = rule.shot("c5", "stress-font-1.3", 1.3f) { DayZones(friday, day(friday), emptyList()) }
    @Test fun stressReading() = rule.shot("c5", "stress-reading", act = {
        onNodeWithContentDescription("Stress through the day", substring = true).performClick()
    }) { DayZones(friday, day(friday), emptyList()) }
    @Test fun stressToday() {
        clockSetting("12")
        val d = LocalDate.now()
        rule.shot("c5", "stress-today") { DayZones(d, StressDay(d, readings(d, to = 14.0), nights(d).take(1), emptyList(), at(d, 14.9)), emptyList()) }
    }
    @Test fun report() = rule.shot("c5", "report-stress") { ThroughTheDay(readings(friday).map { ((it.first - midnight(friday)) / 1800).toInt() to it.second }, emptyList(), height = 120.dp) }
    @Test fun resilienceLevel() = rule.shot("c5", "resilience-level") { Resilience(level("solid")) {} }

    private fun screen(name: String, date: LocalDate, open: Boolean) {
        val today = LocalDate.now()
        fun json(v: List<Pair<LocalDate, Any?>>) = """{"points":[${v.joinToString { """{"date":"${it.first}","value":${it.second}}""" }}]}"""
        val server = TinyServer { _, path ->
            when {
                path == "/today" -> """{"resilience":"exceptional"}"""
                path.startsWith("/today") -> """{"stress":{"restored":1,"relaxed":19,"engaged":7,"stressed":3,"stressed_hours":1.5},"inputs":{"restorative_min":95}}"""
                path.startsWith("/stress") -> """{"points":[${readings(date).joinToString { """{"t":${it.first},"v":${it.second}}""" }}]}"""
                path.startsWith("/sleep") -> nights(date)[if (path.endsWith("$date")) 0 else 1].let { """{"session":{"start":${it.first},"end":${it.second}},"naps":[]}""" }
                path.startsWith("/hr") -> """{"breaths":[]}"""
                path.startsWith("/trends?metric=stress_load&days=105") -> json(List(20) { today.minusDays(19L - it) to listOf(0.5, 0.0, 1.0, 0.5, 0.0)[it % 5] })
                path.startsWith("/trends?metric=stress_load") -> json(List(14) { today.minusDays(13L - it) to if (it == 6) null else listOf(0.5, 0.0, 1.5, 0.5, 0.0)[it % 5] })
                path.startsWith("/trends?metric=readiness&days=14") -> json(List(14) { today.minusDays(13L - it) to if (it == 6) null else listOf(88, 91, 84, 80, 95, 90)[it % 6] })
                else -> """{"points":[]}"""
            }
        }
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        Api.clearCache(ctx)
        ctx.vmUrl = server.url
        val spoken = if (open) "Readiness, average" else "Stress through the day"
        rule.shot("c5", name, act = {
            waitUntil(15_000) { onAllNodes(hasContentDescription("Exceptional, level", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            if (open) onNode(hasClickAction() and hasText("Resilience")).performScrollTo().performClick()
            waitUntil(15_000) { onAllNodes(hasContentDescription(spoken, substring = true)).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
        }) { StressScreen(true, date, {}) {} }
        val said = rule.onNodeWithContentDescription(spoken, substring = true).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription).toString()
        assertTrue(said, (if (open) "average 88, 13 of 14 days measured" else "stressed 1 h 30 min") in said)
        server.close()
    }

    @Test fun wholeScreen() = screen("screen", LocalDate.now().minusDays(1), false)
    @Test fun resilienceDetail() = screen("resilience-detail", LocalDate.now().minusDays(1), true)
}
