package com.nsheremet.circa.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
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
        x = json("""{"kind":"alcohol","metric":"hrv","status":"done","plan":"1010","kept":[0,1,2,3],"skipped":[],"result":{"status":"learning"}}""")
        rule.onNodeWithText("No clear difference in this test.").assertIsDisplayed()
        rule.onNodeWithText("Run again").performClick()
        rule.onNodeWithText("Done").performClick()
        assertEquals(listOf("done", "again", "done"), calls)
    }
}
