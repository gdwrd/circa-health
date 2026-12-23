package com.nsheremet.circa.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Metric
import com.nsheremet.circa.SampleStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/** What the user says on Today and in the Fill in sheet, against a server on a local port. */
@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE) // the store's upsert is too new for the legacy one
@Config(sdk = [34], qualifiers = "en-w412dp-h2600dp")
class TodayLogTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = LocalDate.now()
    @Volatile private var date = now
    @Volatile private var extra = ""
    @Volatile private var journal = ""
    @Volatile private var saves = true
    @Volatile private var slow = 0L
    private var shown by mutableStateOf(true)
    private val server = MethodServer { what, _ ->
        when {
            what.startsWith("GET /today") -> """{"date":"$date","baseline_days":"14/14","readiness":{"score":77,"contributors":{}}$extra}"""
            what.startsWith("GET /journal?") -> """{"entries":[$journal]}"""
            what.startsWith("GET /settings") -> """{"medication_time":"08:00"}"""
            what.startsWith("GET") -> null
            else -> { Thread.sleep(slow); if (!saves) null else if (what == "POST /journal") { journal = """{"id":7,"date":"$now","kind":"sick"}"""; """{"id":7}""" } else "{}" }
        }
    }
    private val zone = TimeZone.getDefault()

    @After fun close() { slow = 0; rule.drainWrites(); server.close(); TimeZone.setDefault(zone) }

    private fun wait(what: () -> Boolean) = rule.waitFor(what)
    private fun there(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun show() {
        rule.setContent { AppTheme(dark = false) { if (shown) TodayScreen(true, {}) } }
        wait { there("Vitals") }
    }

    private fun openSheet() {
        rule.onNodeWithText("Fill in").performScrollTo().performClick()
        wait { there("The whole day") }
    }

    private fun tap(text: String) = rule.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)

    @Test fun aNewDayIsLoadedWhenTheAppComesBack() {
        date = now.minusDays(1)
        extra = ""","inputs":{"steps":411}"""
        show()
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        date = now
        extra = ""","inputs":{"steps":911}"""
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        wait { there("911") }
    }

    @Test fun aDoseIsWrittenToTheDayTheSheetNames() {
        date = now.minusDays(1) // the server's answer is an old one
        show()
        openSheet()
        tap("Dose")
        wait { server.asked.any { it.first == "POST /journal" } }
        assertTrue(server.asked.first { it.first == "POST /journal" }.second.contains("\"date\":\"$now\""))
    }

    @Test fun tapsAreKeptWhenTodayLeavesTheScreen() {
        show()
        openSheet()
        slow = 3_000
        tap("Coffee")
        tap("Meal")
        shown = false
        rule.waitForIdle()
        wait { stored("moment_coffee").isNotEmpty() && stored("moment_meal").isNotEmpty() }
    }

    @Test fun aSwitchGoesBackWhenItsSaveFails() {
        show()
        openSheet()
        saves = false
        slow = 500
        val sick = rule.onNode(isToggleable() and hasText("Felt sick"))
        sick.performSemanticsAction(SemanticsActions.OnClick)
        sick.assertIsOn()
        wait { runCatching { sick.assertIsOff() }.isSuccess }
    }

    @Test fun aQuickUndoReachesTheServer() {
        show()
        openSheet()
        slow = 500
        val sick = rule.onNode(isToggleable() and hasText("Felt sick"))
        sick.performSemanticsAction(SemanticsActions.OnClick)
        sick.performSemanticsAction(SemanticsActions.OnClick)
        wait { server.asked.any { it.first == "DELETE /journal/7" } }
    }

    private val closed = ""","signals":{"level":"calm","status":"ok"},"last_time":{"why":"closed","key":"alcohol","kinds":["alcohol"],"nights":2,"last":"$now","before":null}"""

    @Test fun theCardSaysThatYouAreBackInYourUsualRange() {
        extra = closed
        show()
        rule.onNodeWithText("Back in your usual range.").assertExists()
    }

    @Test fun theReasonsOpenOnATap() {
        extra = ""","signals":{"level":"elevated","status":"ok","nights":9,"flags":{"rhr":1},"deltas":{"rhr":5.0},"usual":{"rhr":50.0}},"last_time":{"why":"closed","key":"alcohol","kinds":["alcohol"],"nights":2,"last":"$now","before":null}"""
        show()
        val reason = "Resting heart rate +5 bpm above your usual"
        rule.onNodeWithText(reason).assertDoesNotExist()
        rule.onNodeWithContentDescription("Some signs of strain. $reason.").performScrollTo().performClick()
        rule.onNodeWithText(reason).assertExists()
        rule.onNodeWithText("Based on 9 nights. Not medical advice.").assertExists()
        rule.onNodeWithText("Back in your usual range.").performScrollTo().performClick()
        rule.onNodeWithText("After alcohol on", substring = true).assertExists()
    }

    @Test fun theSentenceOfTheDayIsUnderWhyThisScore() {
        show()
        rule.onNodeWithText("Recovered enough. Keep it steady.").assertDoesNotExist()
        rule.onNodeWithContentDescription("Recovered enough. Keep it steady.", substring = true).assertExists() // the ring says it
        tap("Why this score")
        rule.onNodeWithText("Recovered enough. Keep it steady.").assertExists()
    }

    @Test fun theTextFieldsHaveNames() {
        show()
        openSheet()
        listOf("Note about the day", "Systolic, upper number", "Diastolic, lower number").forEach { rule.onNodeWithContentDescription(it).assertExists() }
    }

    @Test fun momentsLoggedOfflineAreShownAndACancelWins() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val at = now.atTime(0, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        SampleStore.get(ctx).add(listOf(
            Metric("moment_coffee", value = 1.0, timestampMs = (at + 60) * 1000), // only here
            Metric("moment_meal", value = 1.0, timestampMs = (at + 120) * 1000), // here and on the server
            Metric("moment_nap", value = 2.0, timestampMs = (at + 180) * 1000), // cancelled, the server does not know yet
        ))
        val d = Json.parseToJsonElement("""{"moments":[{"ts":${at + 120}.0,"kind":"meal"},{"ts":${at + 180}.0,"kind":"nap"},{"ts":${at + 240}.0,"kind":"snack"}]}""").jsonObject
        assertEquals(listOf("moment_coffee", "moment_meal", "moment_snack"), runBlocking { dayEntries(ctx, now, d, emptyList()) }.map { it.metric })
    }

    @Test fun aDayEndsWhereTheNextBegins() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        fun ms(at: String) = LocalDateTime.parse(at).atZone(ZoneId.of("Europe/London")).toEpochSecond() * 1000
        SampleStore.get(ctx).add(listOf("2026-10-25T23:30", "2026-03-30T00:30").map { Metric("mark_1", value = 1.0, timestampMs = ms(it)) })
        fun count(date: String) = runBlocking { dayEntries(ctx, LocalDate.parse(date), null, emptyList()) }.size
        assertEquals(1, count("2026-10-25")) // 25 hours
        assertEquals(0, count("2026-03-29")) // 23 hours
    }
}
