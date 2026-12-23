package com.nsheremet.circa.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h1000dp")
class InsightsTest {
    @get:Rule val rule = createComposeRule()

    private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun anEffectIsSaidInWordsAndItsDotsStandInOrder() {
        assertEquals("Deep sleep 20 min shorter", effectWords("deep_min", -20.0, -25.0))
        assertEquals("Bedtime 25 min later", effectWords("bed_start", 25.0, null))
        assertEquals("HRV 6 % lower", effectWords("hrv", -3.2, -6.0))
        assertEquals("Deep sleep about the same", effectWords("deep_min", 0.2, 0.0))
        assertEquals(0.25f to 0.75f, effectSpots("rem_min", 80.0, 110.0))
        assertEquals(0.9f to 0.1f, effectSpots("rem_min", 900.0, 100.0)) // an outlier stays on the line
        assertEquals(0.5f to 0.5f, effectSpots("hrv", 50.0, 50.0))
        assertEquals("1 h 23 min" to "1 h 50 min", effectValues("rem_min", 83.0, 110.0))
        assertEquals("57.4 bpm" to "56.6 bpm", effectValues("rhr", 57.4, 56.6))
        assertEquals("58 bpm" to "56 bpm", effectValues("rhr", 58.0, 56.0))
        assertEquals(listOf("Large difference", "Moderate difference"), listOf(-1.2, 0.6).map { effectStrength(true, it, 5, 34) })
        assertEquals(listOf("Early, few days", "Early, few days"), listOf(effectStrength(true, 3.0, 4, 37), effectStrength(true, 3.0, 37, 4)))
        assertNull(effectStrength(false, 1.4, 3, 37))
    }

    @Test fun aFactorShowsItsEffectAndOpensOrOnlyItsCount() {
        val effect = """{"metric":"deep_min","delta":-20,"pct":-25,"z":-1.3,"strong":true,"with":52,"without":72}"""
        val other = """{"metric":"hrv","delta":-3,"pct":-6,"z":-0.2,"strong":false,"with":47,"without":50}"""
        rule.setContent {
            AppTheme {
                WhatAffectsYou(
                    listOf(
                        "alcohol" to json("""{"status":"ok","n_with":6,"n_without":40,"top":[$effect],"all":[$effect,$other]}"""),
                        "travel" to json("""{"status":"learning","need":1,"n_with":2,"n_without":60}"""),
                    ), null,
                )
            }
        }
        rule.onNodeWithText("2 of 3 days", useUnmergedTree = true).assertIsDisplayed()
        val basis = rule.onNodeWithText("Large difference · 6 nights with, 40 without", useUnmergedTree = true)
        basis.assertDoesNotExist()
        rule.onNodeWithContentDescription("After alcohol, deep sleep 52 min instead of 1 h 12 min. Large difference, 6 nights with, 40 without.", useUnmergedTree = true).assertExists()
        val sentence = "On nights after alcohol your HRV averaged 47 ms vs 50 ms."
        rule.onNodeWithContentDescription(sentence, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Alcohol").performClick()
        basis.assertIsDisplayed()
        rule.onNodeWithContentDescription(sentence, useUnmergedTree = true).assertIsDisplayed() // the row speaks it
        rule.onNodeWithContentDescription("your deep sleep averaged", substring = true, useUnmergedTree = true).assertDoesNotExist() // the two dots have these averages
    }

    @Test fun whatIsKnownBeforeAnEffectOpens() {
        rule.setContent {
            AppTheme {
                WhatAffectsYou(
                    listOf(
                        "sick" to json("""{"status":"learning","n_with":2,"n_without":60,"lead":{"days":2,"n":2}}"""),
                        "breathe" to json("""{"status":"learning","n_with":1,"n_without":60,"stress":{"delta":-9,"n":4}}"""),
                        "alcohol" to json("""{"status":"learning","n_with":9,"n_without":2,"cost":{"status":"ok","nights":0,"n":3}}"""),
                        "travel" to json("""{"status":"learning","n_with":2,"n_without":60,"cost":{"status":"learning"}}"""),
                    ), null,
                )
            }
        }
        listOf(
            "Feeling unwell" to "Your body signals rose about 2 days before you felt sick.", KIND_LABEL.getValue("breathe") to "Stress −9 in the hour after · 4 sessions",
            "Alcohol" to "Usually no extra nights · 3 times",
        ).forEach { (name, note) ->
            rule.onNodeWithText(note, useUnmergedTree = true).assertDoesNotExist()
            rule.onNodeWithText(name).performClick()
            rule.onNodeWithText(note, useUnmergedTree = true).assertIsDisplayed()
        }
        rule.onNodeWithText("Travel").assertHasNoClickAction()
        rule.onNodeWithText("Averages from your own nights", substring = true).assertDoesNotExist()
    }

    @Test fun anEarlyEffectSaysSoWhileClosedAndOnlyThere() {
        val effect = """{"metric":"bed_start","delta":20,"pct":null,"z":1.3,"strong":true,"n_with":4,"n_without":40,"with":15,"without":-5}"""
        rule.setContent { AppTheme { WhatAffectsYou(listOf("workout" to json("""{"status":"ok","n_with":4,"n_without":40,"top":[$effect],"all":[$effect]}""")), null) } }
        rule.onNodeWithText("Bedtime 20 min later ·\u00A0early", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Early, few days, 4 nights with, 40 without.", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Workout").performClick()
        rule.onNodeWithText("4 nights with, 40 without", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Early, few days", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun theClearEffectsComeFirstAndAFeelingSaysWhatItIsOf() {
        fun effect(metric: String, with: Int, without: Int, strong: Boolean) = """{"metric":"$metric","delta":${with - without},"pct":-10,"z":-1.1,"strong":$strong,"with":$with,"without":$without}"""
        val felt = effect("felt", 60, 72, true)
        val rem = effect("rem_min", 83, 110, true)
        val hrv = effect("hrv", 47, 50, false)
        rule.setContent { AppTheme { WhatAffectsYou(listOf("alcohol" to json("""{"status":"ok","n_with":6,"n_without":40,"top":[$felt,$rem],"all":[$hrv,$rem,$felt]}""")), null) } }
        rule.onNodeWithText("Alcohol").performClick()
        val tops = listOf(
            "The morning after alcohol you felt 60 vs 72 out of 100.",
            "On nights after alcohol your REM sleep averaged 1 h 23 min vs 1 h 50 min.",
            "On nights after alcohol your HRV averaged 47 ms vs 50 ms.",
        ).map { rule.onNodeWithContentDescription(it, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted(), tops)
        rule.onNodeWithText("Also", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aThingYouMarkOpensToWhatItsCardDoesNotShow() {
        fun effect(metric: String, d: Int) = """{"metric":"$metric","delta":$d,"pct":-10,"z":-1.1,"strong":true,"with":400,"without":430}"""
        rule.setContent {
            AppTheme {
                MarkInsight(json("""{"name":"Headache","n":1,"n_with":5,"status":"ok","marks":[1795180000],"top":[${effect("total_min", -52)},${effect("deep_min", -15)}],
                    "pattern":{"metric":"total_min","hits":4,"marked":5,"alike":9}}"""))
            }
        }
        rule.onNodeWithText("1 time · Before: Time asleep 52 min shorter").performClick()
        rule.onNodeWithText("Nights like that came before 4 of your 5 marks. 5 others passed without one.").assertExists()
        rule.onNodeWithText("The night before, you got 15 min less deep sleep than usual.").assertExists()
        rule.onNodeWithText("you slept 52 min less", substring = true).assertDoesNotExist()
    }

    @Test fun theExperimentStopsWhileItRunsAndRunsAgainWhenDone() {
        val calls = mutableListOf<String>()
        var x by mutableStateOf(json("""{"kind":"alcohol","metric":"hrv","status":"running","plan":"1010","day":2,"today":"off","kept":[0],"skipped":[]}"""))
        rule.setContent { AppTheme { ExperimentCard(x, { calls += "again" }, { calls += "done" }) } }
        rule.onNodeWithText("Today: no alcohol").assertIsDisplayed()
        rule.onNodeWithContentDescription("Day 2 of 4, today: no alcohol. 1 of 1 days counted, 0 skipped.").assertExists()
        rule.onNodeWithText("Stop").assertDoesNotExist()
        rule.onNodeWithText("Today: no alcohol").performClick()
        rule.onNodeWithText("Stop").performClick()
        x = json("""{"kind":"alcohol","metric":"hrv","status":"done","plan":"1010","kept":[0,1,2,3],"skipped":[],"result":{"status":"ok","all":[{"metric":"hrv","delta":1,"pct":2,"z":0.1,"strong":false,"with":51,"without":50}]}}""")
        rule.onNodeWithText("No clear difference in this test.").assertIsDisplayed()
        rule.onNodeWithText("Run again").performClick()
        rule.onNodeWithText("Done").performClick()
        assertEquals(listOf("done", "again", "done"), calls)
    }

    @Test fun aTestWithTooFewDaysIsNotCalledNoDifference() {
        rule.setContent { AppTheme { ExperimentCard(json("""{"kind":"alcohol","metric":"hrv","status":"done","plan":"1010","kept":[0],"skipped":[1,2,3],"result":{"status":"learning","need":3}}"""), {}, {}) } }
        rule.onNodeWithText("Too few days counted to compare.").assertIsDisplayed()
        rule.onNodeWithText("No clear difference in this test.").assertDoesNotExist()
    }

    @Test fun aFactorWithoutAClearEffectSaysOnlyThat() {
        val effect = """{"metric":"deep_min","delta":-2,"pct":-3,"z":-0.1,"strong":false,"with":70,"without":72}"""
        rule.setContent { AppTheme { WhatAffectsYou(listOf("travel" to json("""{"status":"ok","n_with":6,"n_without":40,"top":[],"all":[$effect]}""")), null) } }
        rule.onNodeWithText("No clear difference so far", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Travel").performClick()
        rule.onNodeWithText("6 nights with, 40 without", useUnmergedTree = true).assertIsDisplayed()
        rule.onAllNodesWithContentDescription("instead of", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun anExperimentWithoutAPlanSaysSo() {
        rule.setContent { AppTheme { ExperimentCard(json("""{"kind":"alcohol","metric":"hrv","status":"running","plan":""}"""), {}, {}) } }
        rule.onNodeWithText("No days planned yet").assertIsDisplayed()
    }

    @Test fun aTouchedPlanDayIsNamedByItsDate() {
        rule.setContent { AppTheme { ExperimentCard(json("""{"kind":"alcohol","metric":"hrv","status":"done","start":"2026-11-26","plan":"10","kept":[0],"skipped":[1]}"""), {}, {}) } }
        val plan = rule.onNodeWithContentDescription("2-day plan. 1 of 2 days counted, 1 skipped.")
        plan.performTouchInput { click(Offset(width * 0.8f, height * 0.6f)) }
        plan.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Fri 27 Nov, without it, not counted"))
    }

    @Test fun marksAreSaidByPartOfTheDay() {
        assertEquals("Once, at night", marksWhen(listOf(1, 0, 0, 0)))
        assertEquals("Both in the evening", marksWhen(listOf(0, 0, 0, 2)))
        assertEquals("All 5 in the afternoon", marksWhen(listOf(0, 0, 5, 0)))
        assertEquals("3 of 5 in the morning", marksWhen(listOf(1, 3, 1, 0)))
        assertEquals("15 of the last 20 in the afternoon", marksWhen(listOf(1, 2, 15, 2), last = true))
        assertEquals("All of the last 20 in the morning", marksWhen(listOf(0, 20, 0, 0), last = true))
        assertEquals("At different times of day", marksWhen(listOf(2, 2, 0, 0)))
    }

    /** Marks at these local times of 20 November, as the server sends them. */
    private fun marks(n: Int, vararg times: String) = json("""{"name":"Headache","n":$n,"n_with":2,"status":"learning","marks":[${
        times.joinToString { LocalDate.of(2026, 11, 20).atTime(LocalTime.parse(it)).atZone(ZoneId.systemDefault()).toEpochSecond().toString() }}]}""")

    @Test fun marksStandInTheirPartOfTheDay() {
        rule.setContent { AppTheme { MarkInsight(marks(2, "13:10", "17:59")) } }
        rule.onNodeWithContentDescription("Both in the afternoon. The latest at ${clock("17:59")}.").assertExists()
    }

    @Test fun onlyTheMarksTheServerSentAreCounted() {
        rule.setContent { AppTheme { MarkInsight(marks(24, "00:00", "06:00", "12:00")) } }
        rule.onNodeWithContentDescription("At different times of day: night 1, morning 1, afternoon 1. The latest at ${clock("12:00")}.").assertExists()
    }

    @Test fun aThingWithoutMarksSaysSo() {
        rule.setContent { AppTheme { MarkInsight(marks(0)) } }
        rule.onNodeWithText("No marks yet").assertIsDisplayed()
    }

    private fun page(vararg answers: Pair<String, String>) = FakeServer { line -> answers.firstOrNull { it.first == line }?.second }
        .also { rule.setContent { AppTheme { InsightsScreen {} } } }

    private fun says(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun aStartThatFailsSaysSoAndKeepsTheDialog() {
        val server = page(
            "GET /journal/insights" to """{"kinds":{"travel":{"status":"learning","n_with":2,"n_without":60}}}""",
            "GET /experiments" to """{"active":null,"past":[]}""", "GET /today" to "{}", "GET /marks" to """{"things":[]}""",
        )
        says("Test it yourself")
        rule.waitForIdle()
        rule.onNodeWithText("Test it yourself").performClick()
        rule.onNodeWithText("Phone in bed").performClick()
        rule.onNodeWithText("Start").performClick()
        rule.waitUntil(20_000) { ShadowToast.showedToast("Could not start the test") }
        rule.onNodeWithText("What to watch").assertExists()
        server.close()
    }

    @Test fun aStopThatFailsSaysSoAndKeepsTheCard() {
        val server = page(
            "GET /journal/insights" to """{"kinds":{}}""",
            "GET /experiments" to """{"active":{"id":4,"kind":"alcohol","metric":"hrv","status":"running","plan":"1010","day":2,"today":"off","kept":[0],"skipped":[]}}""",
        )
        says("Today: no alcohol")
        rule.onNodeWithText("Today: no alcohol").performClick()
        rule.onNodeWithText("Stop").performClick()
        rule.waitUntil(20_000) { ShadowToast.showedToast("Could not end the test") }
        rule.onNodeWithText("Today: no alcohol").assertIsDisplayed()
        server.close()
    }

    @Test fun aPageThatCouldNotLoadSaysSo() {
        val server = page()
        says("Could not load this page")
        server.close()
    }
}
