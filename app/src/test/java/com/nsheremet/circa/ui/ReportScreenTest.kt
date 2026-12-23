package com.nsheremet.circa.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import com.nsheremet.circa.noteCards
import com.nsheremet.circa.updateEntry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    /** The card as the page shows it after [provider] answered [reply]. */
    private fun card(provider: String, reply: String = "You slept well. Keep it easy."): ReportCard = runBlocking {
        val c = Json.parseToJsonElement("""{"kind":"night","facts":["Slept well"],"advice":[],"fallback":"Slept well."}""").jsonObject
        val saved = mutableMapOf<String, JsonElement>()
        noteCards("", "2026-12-22", listOf(c), saved, emptyMap(), { _, _ -> reply }, {}, provider)
        cardsOf(JsonObject(mapOf("cards" to JsonArray(listOf(c)))), "2026-12-22", JsonObject(saved)).single()
    }

    @Test fun onlyNotesOfThePhoneNeverLeftIt() {
        val phone = card("phone")
        assertTrue(writtenOnPhone(listOf(phone, card("phone", "Rejected.")), listOf(updateEntry(1, "Update.", emptyList(), false, "phone"))))
        assertFalse(writtenOnPhone(listOf(phone, card("openai")), emptyList()))
        assertFalse(writtenOnPhone(listOf(phone, card("openai", "Rejected.")), emptyList())) // the facts were sent all the same
        assertFalse(writtenOnPhone(listOf(phone, phone.copy(writer = null)), emptyList())) // an entry of 6.0.0
        assertFalse(writtenOnPhone(listOf(phone), listOf(updateEntry(1, "Update.", emptyList(), false, "openai"))))
        assertFalse(writtenOnPhone(listOf(card("phone", "Rejected.")), emptyList())) // no model wrote what is shown
        assertTrue(writtenOnPhone(listOf(phone, phone.copy(written = null, pending = true, writer = null)), emptyList())) // not written yet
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
        rule.waitUntil(15_000) { rule.onAllNodesWithText("No energy logged in this week.").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Mood and energy from 1 to 5. Mood 4.0 over 1 day.").assertExists()
    }
}
