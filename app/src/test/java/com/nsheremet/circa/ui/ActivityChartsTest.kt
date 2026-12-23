package com.nsheremet.circa.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

/** The charts of Activity on invented data: pictures in captures/c3, the sentence each one says, and what stands there without data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = SHOT_PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActivityChartsTest {
    @get:Rule val rule = createComposeRule()

    @Before fun clock24() = clock("24")
    private fun clock(hours: String) {
        Settings.System.putString(ApplicationProvider.getApplicationContext<Context>().contentResolver, Settings.System.TIME_12_24, hours)
    }

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject
    private fun says(sentence: String) = rule.onNodeWithContentDescription(sentence).assertExists()
    private fun show(content: @Composable () -> Unit) = rule.setContent { AppTheme(dark = false) { content() } }

    private val steps = listOf(0, 0, 0, 0, 0, 0, 120, 640, 310, 30, 420, 900, 0, 0, 350, 2797, 500, 12, 760, 1240, 45, 180, 60, 0)
    private val day = steps.mapIndexed { h, v -> Hour(h, v.toDouble(), h !in 12..13) }
    private val daySaid = "Most steps at 15:00, 2,797; 3 inactive hours"

    @Test fun steps() = rule.shot("c3", "steps") { HourlySteps(day) }.also { says(daySaid) }
    @Test fun stepsLargeFont() = rule.shot("c3", "steps-font-1.3", 1.3f) { HourlySteps(day) }
    @Test fun stepsRead() = rule.shot("c3", "steps-read", act = {
        onNodeWithContentDescription(daySaid).performTouchInput { click(Offset(width * 0.47f, height * 0.6f)) }
        onNodeWithContentDescription(daySaid).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "09:00–10:00 · 30 steps, inactive"))
    }) { HourlySteps(day) }

    /** Today at 16: hours without a reading at the end may only wait for a sync, so nothing calls them "ring off". */
    @Test fun stepsToday() = rule.shot("c3", "steps-today") { HourlySteps(day.take(12) + (12..16).map { Hour(it, 0.0, false) }, now = 16) }
        .also { says("Most steps at 11:00, 900; 1 inactive hour") }

    @Test fun stepsOneOutlier() {
        clock("12")
        rule.shot("c3", "steps-outlier-12h") { HourlySteps(day.map { if (it.h == 22) it.copy(steps = 14210.0) else it }) }
        says("Most steps at 10 PM, 14,210; 3 inactive hours")
    }

    @Test fun noSteps() {
        show { HourlySteps(day.map { it.copy(steps = 0.0) }) }
        rule.onNodeWithText("No steps yet").assertExists()
    }

    @Test fun noReadings() {
        show { HourlySteps(emptyList()) }
        rule.onNodeWithText("No readings yet").assertExists()
    }

    @Test fun movement() = rule.shot("c3", "movement") { Movement(json("""{"still_min":504,"moving_min":261}""")) }
        .also { says("Still about 8 h 25 min, moving about 4 h 20 min") }
    @Test fun movementLargeFont() = rule.shot("c3", "movement-font-1.3", 1.3f) { Movement(json("""{"still_min":504,"moving_min":261}""")) }

    @Test fun noMovementIsHidden() {
        show { Movement(json("""{"still_min":0,"moving_min":0}""")) }
        rule.onNodeWithText("Movement").assertDoesNotExist()
    }

    private val start = LocalDate.of(2026, 12, 21).atTime(13, 10).atZone(ZoneId.systemDefault()).toEpochSecond().toDouble()
    private val walk = json("""{"start":$start,"end":${start + 3000},"minutes":50,"avg_bpm":111,"max_bpm":124,"load":6,"kind":"walk","confirmed":true}""")
    private val bpm = listOf(98, 104, 109, 115, null, 124, 118, 113, 110, 108).mapIndexedNotNull { i, v -> v?.let { start + i * 300 to it.toDouble() } }

    @Test fun workout() = rule.shot("c3", "workout") { WorkoutHr(walk, bpm, null, {}, {}) }
        .also { says("Heart rate during this walk, average 111, highest 124") }
    @Test fun workoutLargeFont() = rule.shot("c3", "workout-font-1.3", 1.3f) { WorkoutHr(walk, bpm, null, {}, {}) }

    @Test fun workoutOfTwoReadings() = rule.shot("c3", "workout-short") { WorkoutHr(json("""{"start":$start,"end":${start + 600},"kind":"ride","manual":true}"""), bpm, null, {}, {}) }
        .also { says("Heart rate during this ride, average 101, highest 104") }

    @Test fun workoutWithoutReadings() {
        show { WorkoutHr(json("""{"start":$start,"end":${start + 3000},"kind":"ride","manual":true}"""), emptyList(), null, {}, {}) }
        rule.onNodeWithText("The ring recorded no heart rate during this ride.").assertExists()
    }

    @Test fun aLineBreaksWhereAReadingIsMissing() {
        val line = workoutLine(bpm + (start + 3000 to 99.0), start, start + 3000)
        assertEquals(listOf(98.0, 104.0, 109.0, 115.0, null, 124.0, 118.0, 113.0, 110.0, 108.0), line.map { it.y }) // not the reading at the end
        assertEquals(0.5f, line[5].x)
    }

    private val cardio = json("""{"status":"ok","load":7.2,"minutes":[31,25,7,0,0],"target":{"lo":6,"hi":8,"band":"steady"}}""")

    @Test fun cardio() = rule.shot("c3", "cardio") { CardioLoad(cardio, true) }.also { says("Load 7, in your target of 6 to 8") }
    @Test fun zones() {
        // Each theme is a new composition, so each picture opens the card itself.
        rule.shot("c3", "zones", act = { onNodeWithText("Cardio load").performClick(); waitForIdle() }) { CardioLoad(cardio, true) }
        says("Load 7, in your target of 6 to 8") // the caption "target 6–8" is part of this sentence
        rule.onNodeWithText("Your target", substring = true).assertDoesNotExist()
        rule.onNodeWithText("63 min in heart-rate zones").assertExists()
        says("Zone 2, Light, 25 min")
        says("Zone 5, Max, 0 min")
    }

    @Test fun belowTheZonesNoRowOfZerosOpens() {
        val none = json("""{"status":"ok","load":0,"minutes":[0,0,0,0,0],"target":{"lo":6,"hi":8,"band":"steady"}}""")
        rule.shot("c3", "zones-below", act = { onNodeWithText("Cardio load").performClick(); waitForIdle() }) { CardioLoad(none, true) }
        says("Load 0, below your target of 6 to 8. Below your zones today")
        rule.onNodeWithText("Zones are estimated", substring = true).assertExists()
        rule.onNodeWithContentDescription("Zone 1", substring = true).assertDoesNotExist()
    }

    @Test fun cardioWithNothingToOpenHasAPlainTitle() {
        show { CardioLoad(json("""{"status":"ok","load":7,"target":{"lo":6,"hi":8,"band":"steady"}}"""), true) }
        says("Load 7, in your target of 6 to 8")
        rule.onNodeWithText("Cardio load").assertHasNoClickAction()
    }

    @Test fun noCardioYet() {
        show { CardioLoad(json("""{"status":"learning","load":null,"days":2}"""), true) }
        says("No load yet")
        rule.onNodeWithText("Learning · 2/5 days").assertExists()
    }

    @Test fun pattern() = rule.shot("c3", "pattern") { StepsPattern(List(30) { it.toDouble() to 5000.0 + it * 977 % 3600 }) {} }
        .also { says("Steps, 6,807 average, in your usual, 5,871 to 8,133") }

    @Test fun noPatternYet() {
        show { StepsPattern(emptyList()) {} }
        rule.onNodeWithText("Not enough data yet").assertExists()
    }
}
