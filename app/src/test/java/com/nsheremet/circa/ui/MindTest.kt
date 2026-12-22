package com.nsheremet.circa.ui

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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h1000dp")
class MindTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aNotchLabelStandsRightOfItsNotchOrLeftOrNotAtAll() {
        assertEquals(listOf(15f, 55f), labelSpots(listOf(10f, 50f), listOf(20f, 20f), 5f, 0f, 100f))
        assertEquals(listOf<Float?>(65f), labelSpots(listOf(90f), listOf(20f), 5f, 0f, 100f)) // no room before the edge
        assertEquals(listOf(null, 25f), labelSpots(listOf(10f, 20f), listOf(20f, 20f), 5f, 0f, 100f)) // the next notch and the edge are too near
    }

    @Test fun theWeekMeanTakesTheLastSevenDays() {
        val days = listOf(1, null, 4, 4, null, 4, 5, null).map { Json.parseToJsonElement("""{"valence": $it}""").jsonObject }
        assertEquals(4.3, weekMean(days, "valence")!!, 1e-9) // 4, 4, 4, 5
        assertNull(weekMean(days, "energy"))
    }

    @Test fun aRowOpensItsResultAndOnlyItsMenuRemoves() {
        val zone = ZoneId.systemDefault()
        fun at(month: Int, day: Int) = LocalDate.of(LocalDate.now(zone).year, month, day).atTime(12, 0).atZone(zone).toEpochSecond().toDouble()
        val phq = listOf(at(1, 5) to 9.0, at(1, 19) to 7.0)
        fun title(i: Int) = Instant.ofEpochSecond(phq[i].first.toLong()).atZone(zone).toLocalDate()
            .format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.getDefault()))
        val removed = mutableListOf<Pair<Double, Double>>()
        rule.setContent { AppTheme { Questionnaire(phq, { removed += it }) {} } }
        rule.onNodeWithText("${title(1)} · 7 of 27").performClick()
        rule.onNodeWithText("Down 2 from 9 on ${title(0)}").assertIsDisplayed()
        rule.onNodeWithContentDescription("7 of 27, Mild").assertIsDisplayed()
        assertEquals(emptyList<Any>(), removed)
        rule.onNodeWithContentDescription("More for ${title(0)} · 9 of 27").performClick()
        rule.onNodeWithText("Remove").performClick()
        assertEquals(listOf(phq[0]), removed)
    }
}
