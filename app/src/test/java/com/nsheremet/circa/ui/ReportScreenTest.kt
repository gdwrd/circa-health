package com.nsheremet.circa.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** The figures the week graphs of Reports and the Breathe progress are drawn from. */
class ReportScreenTest {
    @Test fun sleepIsRoundedToFiveMinutes() {
        assertEquals("7:10", hoursMinutes(431.0))
        assertEquals("8:00", hoursMinutes(478.0))
        assertEquals("0:05", hoursMinutes(3.0))
    }

    @Test fun aSessionFillsOnceOverItsRounds() {
        assertEquals(0f, sessionProgress(1, 5, "In", 0f), 0f)
        assertEquals(4 / 95f, sessionProgress(1, 5, "Hold", 0f), 1e-6f)
        assertEquals(sessionProgress(2, 5, "Out", 1f), sessionProgress(3, 5, "In", 0f), 1e-6f)
        assertEquals(1f, sessionProgress(5, 5, "Out", 1f), 0f)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReportWeekTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aWeekWithMoodButNoEnergyIsDrawn() {
        val monday = LocalDate.of(2026, 12, 14)
        val days = (0L..6L).joinToString { """{"date":"${monday.plusDays(it)}","energy":null,"valence":${if (it == 2L) 4 else null}}""" }
        val card = ReportCard("week_mind", null, emptyList(), "You logged your mood once.", null, false, monday.plusDays(7))
        rule.setContent { AppTheme(dark = false) { ReportCardView(card, week = Json.parseToJsonElement("""{"days":[$days]}""").jsonObject) } }
        rule.onNodeWithText("1 low to 5 high", substring = true).assertExists()
    }
}
