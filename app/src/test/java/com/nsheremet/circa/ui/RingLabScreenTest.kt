package com.nsheremet.circa.ui

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Prefs.rememberRing
import com.nsheremet.circa.Prefs.ringAddress
import com.nsheremet.circa.Prefs.setTapeState
import com.nsheremet.circa.Prefs.tapeState
import com.nsheremet.circa.TapeState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What Ring lab offers for a ring on stock, on our main and in its rescue. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RingLabScreenTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val ring = "00:00:00:00:00:01"

    private fun show(firmware: String, unconfirmed: Boolean = false) {
        ctx.ringAddress = ring
        ctx.rememberRing(ring, null, firmware)
        if (unconfirmed) ctx.setTapeState(ring, TapeState("id", unconfirmed = true))
        rule.setContent { AppTheme(dark = false) { RingLabScreen {} } }
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Check ring"))
    }
    private fun absent(vararg texts: String) = texts.forEach { rule.onNodeWithText(it).assertDoesNotExist() }

    @Test fun main() {
        show("RT09_NF_main_1")
        absent("Unconfirmed build: sync within 15 min", "Restore R09 stock firmware", "Start recording", "Dump")
        rule.onNodeWithText("Install on ring").assertExists()
        rule.onNodeWithText("Go to rescue").performClick()
        rule.onNodeWithText("Go to rescue?").assertExists() // asks first
    }

    @Test fun unconfirmedUntilASyncConfirmsIt() {
        show("RT09_NF_first_1", unconfirmed = true)
        rule.onNodeWithText("Unconfirmed build: sync within 15 min").assertExists()
        ctx.setTapeState(ring, ctx.tapeState(ring).copy(unconfirmed = false))
        rule.mainClock.advanceTimeBy(3_000)
        rule.waitForIdle()
        absent("Unconfirmed build: sync within 15 min", "Sync now")
    }

    @Test fun rescue() {
        show("RT09_NF_rescue_1")
        absent("Go to rescue", "Start recording", "Dump")
        rule.onNodeWithText("Choose update file").assertIsEnabled()
        rule.onNodeWithText("Restore R09 stock firmware").assertIsEnabled()
    }

    @Test fun stockR09KeepsItsRowsAndTakesAFile() {
        show("RT09_3.10.22_260420")
        absent("Go to rescue")
        rule.onNodeWithText("Use built-in R09 build ca0001").assertExists()
        rule.onNodeWithText("Restore R09 stock firmware").assertExists()
        rule.onNodeWithText("Choose update file").assertExists()
    }

    @Test fun tapeStateSurvivesItsPreference() {
        val s = TapeState("id", 2, 41, 123_456, null, 69_632, true)
        ctx.setTapeState(ring, s)
        assertEquals(s, ctx.tapeState(ring))
        ctx.setTapeState(ring, s.copy(acked = 5, unconfirmed = false))
        assertEquals(s.copy(acked = 5, unconfirmed = false), ctx.tapeState(ring))
    }
}
