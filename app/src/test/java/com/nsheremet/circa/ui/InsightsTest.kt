package com.nsheremet.circa.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h1000dp")
class InsightsTest {
    @get:Rule val rule = createComposeRule()

    private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun anEffectIsSaidInWordsAndStandsOnItsSideOfZero() {
        assertEquals("Deep sleep c. 20 min less", effectWords("deep_min", -20.0, -25.0))
        assertEquals("Bedtime c. 25 min later", effectWords("bed_start", 25.0, null))
        assertEquals("HRV c. 6 % lower", effectWords("hrv", -3.2, -6.0))
        assertEquals("Deep sleep about the same", effectWords("deep_min", 0.2, 0.0))
        assertEquals(listOf(0f, 0.25f, 0.5f, 1f), listOf(-9.0, -1.0, 0.0, 2.0).map(::effectSpot))
        assertEquals(listOf("Strong", "Moderate"), listOf(-1.2, 0.6).map { effectStrength(true, it) })
        assertNull(effectStrength(false, 1.4))
    }

    @Test fun aFactorShowsItsEffectAndOpensOrOnlyItsCount() {
        val effect = """{"metric":"deep_min","delta":-20,"pct":-25,"z":-1.3,"strong":true,"with":52,"without":72}"""
        rule.setContent {
            AppTheme {
                WhatAffectsYou(
                    listOf(
                        "alcohol" to json("""{"status":"ok","n_with":6,"n_without":40,"top":[$effect],"all":[$effect]}"""),
                        "travel" to json("""{"status":"learning","need":1,"n_with":2,"n_without":60}"""),
                    ), null,
                )
            }
        }
        rule.onNodeWithText("2 of 3 days", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("6 with · 40 without", useUnmergedTree = true).assertIsDisplayed()
        val sentence = "On nights after alcohol your deep sleep averaged 52 min vs 72 min."
        rule.onNodeWithText(sentence, useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Expand", useUnmergedTree = true).performClick()
        rule.onNodeWithText(sentence, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun theExperimentStopsWhileItRunsAndRunsAgainWhenDone() {
        val calls = mutableListOf<String>()
        var x by mutableStateOf(json("""{"kind":"alcohol","metric":"hrv","status":"running","plan":"1010","day":2,"today":"off","kept":[0],"skipped":[]}"""))
        rule.setContent { AppTheme { ExperimentCard(x, { calls += "again" }, { calls += "done" }) } }
        rule.onNodeWithText("Today: no alcohol").assertIsDisplayed()
        rule.onNodeWithContentDescription("Day 2 of 4, today: no alcohol. 1 of 1 days counted, 0 skipped.").assertExists()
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
        says("Stop")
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
