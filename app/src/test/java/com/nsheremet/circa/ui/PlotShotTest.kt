package com.nsheremet.circa.ui

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime

/** Every piece of the chart kit with invented data, saved to captures/c0, and what a finger does on a plot. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = SHOT_PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlotShotTest {
    @get:Rule val rule = createComposeRule()

    private fun hour(h: Double) = (h / 24).toFloat()
    private val nights = listOf(6.5, 7.2, 5.9, null, 7.8, 7.6, 6.8)
    private val week = listOf("Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed").mapIndexed { i, d -> Tick(slot(i, 7), d) }
    private val scores = List(30) { i -> if (i in 9..14) null else 84.0 + listOf(3, -2, 5, 1, -13, 4, 7, -3, 0, 6)[i % 10] }

    @androidx.compose.runtime.Composable
    private fun Nights() = Plot(
        "Two of seven nights reached your need",
        listOf(Panel(96.dp, Scale(0.0, 9.0, refs = listOf(YLabel(7.5, "need\n7:30")), under = false)) {
            columns(nights, chosen = 6) { i -> nights[i]!!.let { "%d:%02d".format(it.toInt(), (it % 1 * 60).toInt()) } }
        }),
        week,
    )

    @Test fun columns() = rule.shot("c0", "columns") { Nights() }
    @Test fun columnsLargeFont() = rule.shot("c0", "columns-font-1.3", 1.3f) { Nights() }

    @Test fun hours() = rule.shot("c0", "columns-hours") {
        val steps = listOf<Double?>(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 120.0, 640.0, 310.0, 80.0, 420.0, 900.0, null, null, 350.0, 2797.0, 500.0, 210.0)
        Plot("Most steps at 15:00", listOf(Panel(96.dp, valueScale(steps, zero = true)) { columns(steps, 15, 24) { if (it == 15) "2,797" else null } }), DayTicks)
    }

    @androidx.compose.runtime.Composable
    private fun Explore() {
        val usual = 81.0..91.0
        val points = slots(scores)
        Text("Average 85, latest 90, in your usual", style = AppType.headline)
        Plot(
            "Sleep score, 30 days",
            listOf(Panel(160.dp, valueScale(scores)) {
                days(points, usual, today = 29)
                line(slots(average7(scores)))
                highLow(points, today = 29) { whole(it.y!!) }
            }),
            dateTicks(LocalDate.of(2026, 11, 24), 30), rest = "Line: 7-day average. ● outside your usual",
            read = { x, _ -> nearest(points, x)?.let { Reading(points[it].x, "Day ${it + 1}, ${whole(scores[it]!!)}, ${usualWord(scores[it]!!, usual)}") } },
        )
    }

    @Test fun line() = rule.shot("c0", "line") { Explore() }
    @Test fun lineLargeFont() = rule.shot("c0", "line-font-1.3", 1.3f) { Explore() }

    @Test fun readout() = rule.shot(
        "c0", "readout", act = { onNodeWithContentDescription("Sleep score, 30 days").performTouchInput { down(Offset(width * 0.2f, height * 0.6f)); up() } },
    ) { Explore() }

    @Test fun stages() = rule.shot("c0", "lanes-stages") {
        val minutes = listOf(3 to 20, 2 to 95, 3 to 50, 2 to 40, 1 to 24, 0 to 9, 2 to 80, 1 to 40, 2 to 30, 1 to 20) // lane to length
        val tones = listOf(Tone.OUTLINE, Tone.TERTIARY, Tone.PALE, Tone.PRIMARY)
        var at = 0
        val night = minutes.map { (lane, long) -> Block(at / 408f, (at + long) / 408f, tones[lane], lane = lane).also { at += long } }
        Plot(
            "Asleep 23:33 to 06:21",
            listOf(Panel(112.dp, laneScale(listOf("Awake", "REM", "Light", "Deep"))) { blocks(night, 14.dp, joined = true) }),
            nightTicks(LocalTime.of(23, 33), 408),
        )
    }

    @Test fun stress() = rule.shot("c0", "lanes-stress") {
        val half = listOf(2, 2, 1, 1, 2, 3, 2, 1, 1, 1, null, null, 1, 2, 2, 0, 1, 2, 2, 2, 3, 2)
        val awake = half.mapIndexedNotNull { i, lane ->
            lane?.let { Block(hour(7 + i / 2.0), hour(7.5 + i / 2.0) - 0.002f, if (it == 0) Tone.PRIMARY else Tone.PALE, lane = it) }
        }
        Plot(
            "Stressed for 30 minutes at 14:30",
            listOf(Panel(112.dp, laneScale(listOf("Stressed", "Engaged", "Relaxed", "Restored"), listOf("30 min", "3 h", "5 h 30", "1 h"))) {
                blocks(listOf(Block(0f, hour(6.4), Tone.NIGHT, "asleep", 0, 4)))
                blocks(awake, 20.dp)
            }),
            DayTicks,
        )
    }

    @androidx.compose.runtime.Composable
    private fun MyDay() {
        val pulse = List(80) { i -> At(hour(i / 4.0), if (i in 53..55) null else 62.0 + (i % 7) * 4 + if (i in 71..73) 60 else 0) }
        Plot(
            "Asleep until 06:21, walk 15:10, workout 17:45",
            listOf(
                Panel(56.dp, Scale(55.0, 150.0, left = listOf(YLabel(102.0, "Heart")))) { line(pulse, width = 1.5.dp); highLow(pulse) { whole(it.y!!) } },
                Panel(20.dp, laneScale(listOf("Day"), under = true)) {
                    blocks(listOf(
                        Block(0f, hour(6.35), Tone.PALE, "Asleep"), Block(hour(13.25), hour(13.92), Tone.OFF, "ring off"),
                        Block(hour(15.2), hour(15.6), Tone.TERTIARY, "Walk"), Block(hour(17.75), hour(18.5), Tone.TERTIARY, "Workout"),
                    ))
                },
                Panel(20.dp, laneScale(listOf("You logged"), listOf("11"))) {
                    notches(listOf(7.5, 8.7, 9.0, 9.01, 12.5, 14.0, 16.0, 18.0, 18.02, 18.03, 19.5).map(::hour))
                },
            ),
            DayTicks, lines = listOf(VLine(hour(19.9), "now", now = true)), rest = "Tap or drag to see what happened", read = { x, _ -> Reading(x, "") },
        )
    }

    @Test fun day() = rule.shot("c0", "lanes-day") { MyDay() }
    @Test fun dayLargeFont() = rule.shot("c0", "lanes-day-font-1.3", 1.3f) { MyDay() }

    @Test fun capsules() = rule.shot("c0", "capsules") {
        val spans = List(38) { i -> Span(slot(i, 48), 56.0 + i % 5 * 2, if (i == 36) 147.0 else if (i < 13) 64.0 + i % 4 * 2 else 80.0 + i % 6 * 6, if (i < 13) Tone.PALE else Tone.PRIMARY) }
        val ends = listOf(At(spans[36].x, 147.0), At(spans[10].x, 56.0))
        Plot(
            "Lowest 56 at 05:00, highest 147 at 18:05",
            listOf(
                Panel(128.dp, Scale(50.0, 150.0, listOf(50, 100, 150).map { YLabel(it.toDouble(), "$it") }, grid = true)) {
                    capsules(spans); highLow(ends) { whole(it.y!!) }
                },
                Panel(16.dp, laneScale(listOf(""), under = true)) {
                    blocks(listOf(Block(0f, hour(6.35), Tone.PALE, "Asleep"), Block(hour(15.2), hour(15.6), Tone.TERTIARY, "Walk"), Block(hour(17.75), hour(18.5), Tone.TERTIARY, "Workout")))
                },
            ),
            DayTicks,
        )
    }

    @Test fun mood() = rule.shot("c0", "panels-mood") {
        val mood = List(30) { i -> if (i % 4 == 3) null else 1.0 + (i * 7 % 5) }
        fun words(low: String, high: String) = Scale(1.0, 5.0, listOf(YLabel(5.0, high), YLabel(1.0, low)), grid = true, above = false, under = false)
        Plot(
            "Mood averaged 3.5 this week",
            listOf(
                Panel(72.dp, words("low", "good")) { days(slots(mood), tone = Tone.TERTIARY) },
                Panel(72.dp, words("flat", "wired")) { days(slots(mood.reversed()), tone = Tone.PRIMARY) },
                Panel(20.dp, laneScale(listOf("Dose"))) { blocks(listOf(Block(0f, 0.3f, Tone.OFF, "no dose"), Block(0.3f, 0.66f, Tone.NIGHT, "10 mg"), Block(0.66f, 1f, Tone.PRIMARY, "20 mg"))) },
            ),
            dateTicks(LocalDate.of(2026, 11, 24), 30),
        )
    }

    @Test fun rails() = rule.shot("c0", "rail") {
        val rail = Scale()
        Plot("Tonight", listOf(Panel(28.dp, rail) { rail(listOf(Mark(0.2f, "tonight 22:15")), bracket = Block(0.42f, 0.7f, Tone.OUTLINE, "this week 23:30–00:40")) }), listOf(Tick(0f, "21"), Tick(0.5f, "00"), Tick(1f, "03")))
        Plot("Body clock", listOf(Panel(20.dp, rail) { rail(listOf(Mark(0.4f, "Weekdays 03:00"), Mark(0.57f, "Weekends 04:02")), join = true) }), listOf(Tick(0f, "00"), Tick(1f, "06")))
        Plot("REM", listOf(Panel(20.dp, rail) { rail(listOf(Mark(0.7f, "without 1 h 50", Tone.OUTLINE, hollow = true), Mark(0.5f, "with 1 h 23"))) }), emptyList())
        Plot("Rest", listOf(Panel(20.dp, rail) { rail(listOf(Mark(0.8f, "88")), thick = 0.7f..0.88f) }), emptyList())
    }

    @Test fun usualLines() = rule.shot("c0", "usual-lines") {
        val nights = List(7) { listOf(23.5, 23.9, 24.3, 23.7, 24.6, 23.8, 23.9)[it] to listOf(30.9, 31.0, 31.8, 30.6, 32.2, 31.0, 30.5)[it] }
        fun at(h: Double) = ((h - 22) / 12).toFloat()
        Plot(
            "Bed within 40 minutes of 23:52",
            listOf(Panel(154.dp, laneScale(week.map { it.text })) {
                blocks(nights.mapIndexed { i, (a, b) -> Block(at(a), at(b), if (i == 6) Tone.PRIMARY else Tone.PALE, if (i == 6) "23:54–06:30" else "", i) })
            }),
            listOf(Tick(0f, "22"), Tick(1 / 3f, "02"), Tick(2 / 3f, "06"), Tick(1f, "10")), lines = listOf(VLine(at(23.87), "usually 23:52"), VLine(at(30.95), "06:57")),
        )
    }

    @Test fun rows() = rule.shot("c0", "rows") {
        BandRow("Resting heart rate", 54.0, "54", "bpm", 52.0..57.0) {}
        BandRow("Steps", 6340.0, "6,340", "", 5100.0..8200.0) {}
        BandRow("Sleep", 86.0, "86", "", 81.0..85.0, remark = changeRemark(2.0, "2", "Up 2 on last week"))
        EmptyPlot("Not enough data yet")
    }

    @Test fun dayStrip() = rule.shot("c0", "day-strip") {
        val today = LocalDate.of(2026, 12, 23)
        DayPicker(today.minusDays(1), listOf(92, 71, 100, 7, null, 64, 85).mapIndexedNotNull { i, v -> v?.let { today.minusDays(i.toLong()) to it } }.toMap(), "sleep", today) {}
    }

    @Test fun aSidewaysDragReadsAndAnUprightOneScrolls() {
        lateinit var scroll: ScrollState
        rule.setContent {
            AppTheme(false) { scroll = rememberScrollState(); Column(Modifier.verticalScroll(scroll)) { Explore(); Spacer(Modifier.height(3000.dp)) } }
        }
        val plot = rule.onNodeWithContentDescription("Sleep score, 30 days")
        fun says(text: String) = plot.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text))
        plot.performTouchInput { swipeUp() }
        rule.runOnIdle { assertTrue("scrolled ${scroll.value}", scroll.value > 0) }
        plot.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        rule.runOnIdle { kotlinx.coroutines.runBlocking { scroll.scrollTo(0) } }
        val before = scroll.value
        plot.performTouchInput { swipeRight() }
        says("Day 30, 90, in your usual")
        assertEquals(before, scroll.value)
        // The same place tapped twice shows and clears its reading.
        plot.performTouchInput { down(Offset(width * 0.15f, height * 0.5f)); up() }
        plot.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
        plot.performTouchInput { down(Offset(width * 0.15f, height * 0.5f)); up() }
        plot.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    /** From the title of a card down to its plot, and to the line of a reading, in dp; first at rest, then with a value read. */
    private fun distances(fontScale: Float): List<Pair<Float, Float>> {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AppTheme(false) {
                    InsetCard {
                        Opening("Title", face = {
                            Plot("chart", listOf(Panel(100.dp, Scale(above = false, under = false)) {}), emptyList(), read = { x, _ -> Reading(x, "Mon 14 Dec, 54") })
                        }) { Note("How to read it") }
                    }
                }
            }
        }
        val plot = rule.onNodeWithContentDescription("chart")
        fun now() = with(rule.density) {
            val title = rule.onNodeWithText("Title", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val chart = plot.fetchSemanticsNode().boundsInRoot
            (chart.bottom - title.bottom).toDp().value - 100 to (chart.top - title.bottom).toDp().value
        }
        val rest = now()
        plot.performTouchInput { down(Offset(width * 0.5f, height * 0.8f)); up() }
        plot.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
        val read = now()
        // Under an opened part the line is as far from the last words as it is from the title.
        rule.onNodeWithText("Title").performClick()
        rule.waitForIdle()
        val note = rule.onNodeWithText("How to read it").fetchSemanticsNode().boundsInRoot
        assertEquals(rest.second, with(rule.density) { (plot.fetchSemanticsNode().boundsInRoot.top - note.bottom).toDp().value }, 0.5f)
        return listOf(rest, read)
    }

    @Test fun aReadingIsTheOnlySpaceUnderTheTitleAndMovesNothing() {
        val (rest, read) = distances(1f)
        assertEquals(rest, read)
        assertEquals(24f, rest.first, 0.5f) // one line of 16 dp with 4 dp on each side
    }

    @Test fun aReadingStaysClearOfTheTitleAtFontScale2() {
        val (rest, read) = distances(2f)
        assertEquals(rest, read)
        assertEquals(4f, read.second, 0.5f)
    }

    @Test fun nothingAndOneValueDraw() = rule.shot("c0", "edge-cases") {
        for (values in listOf(emptyList(), listOf(null, null), listOf(55.0), listOf(55.0, 55.0, 55.0))) Plot(
            "$values",
            listOf(Panel(80.dp, valueScale(values)) { line(slots(values)); days(slots(values), today = values.lastIndex); highLow(slots(values)) { whole(it.y!!) }; columns(values) }),
            dateTicks(LocalDate.of(2026, 12, 1), maxOf(1, values.size)), read = { x, _ -> nearest(slots(values), x)?.let { Reading(x, "$it") } },
        )
    }
}
