package com.nsheremet.circa.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Prefs.vmUrl
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

/** The Activity screen on invented answers of the backend, read from the client's own cache; no network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w412dp-h2600dp")
class ActivityScreenTest {
    @get:Rule val rule = createComposeRule()

    private val day = LocalDate.now().minusDays(1)
    private val mid = day.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    private val opened = mutableListOf<String>()

    private fun answer(path: String, json: String) {
        val name = MessageDigest.getInstance("SHA-1").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
        File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "api").apply { mkdirs() }.resolve(name).writeText(json)
    }

    private fun answers(workouts: String) {
        ApplicationProvider.getApplicationContext<Context>().vmUrl = "http://127.0.0.1:1" // refused at once, so the cache answers
        val steps = mapOf(8 to 480, 9 to 690, 10 to 40, 13 to 1720, 14 to 30, 17 to 520, 18 to 410)
        answer("/activity?date=$day", """{"hours":[${(0..23).joinToString { """{"h":$it,"steps":${steps[it] ?: 0},"calories":12.5,"distance_m":${(steps[it] ?: 0) * 0.7},"worn":${it !in 15..16}}""" }}]}""")
        answer("/today?date=$day", """{"activity":{"score":64},"confidence":{"activity":"high"},"workouts":[$workouts],
            "cardio":{"status":"ok","load":42.2,"minutes":[18,11,7,2,0],"target":{"lo":35,"hi":60,"band":"recovered"}},
            "motion":{"still_min":611,"moving_min":124,"strip":"${"-".repeat(42) + "s".repeat(10) + "mm" + "s".repeat(24) + "mmm" + "s".repeat(14) + "----" + "s".repeat(12) + "mm" + "s".repeat(31)}"}}""")
        answer("/hr?date=$day", """{"points":[${(0..287).joinToString { """{"t":${mid + it * 300},"bpm":${70 + it * 7 % 40}}""" }}]}""")
        answer("/trends?metric=steps&days=30", """{"points":[${(0..29).joinToString { """{"date":"${day.minusDays(28L - it)}","value":${5000 + it * 977 % 3600},"baseline":7000}""" }}]}""")
        answer("/journal?days=2", """{"entries":[{"date":"$day","kind":"workout"}]}""")
    }

    private fun ready() = rule.waitUntil(10_000) { rule.onAllNodesWithText("Movement").fetchSemanticsNodes().isNotEmpty() && rule.onAllNodesWithContentDescription("average", substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun show(workouts: String, link: String? = null) {
        answers(workouts)
        rule.setContent {
            AppTheme(dark = false) { CompositionLocalProvider(LocalOpenTrend provides { opened += it }) { ActivityScreen(true, day, linkDate = link) } }
        }
        ready()
    }

    /** The whole page in captures/c3. */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [34], qualifiers = "en-w412dp-h1900dp-420dpi")
    fun picture() {
        answers("$walk,$ride")
        rule.shot("c3", "screen", act = { ready() }) { ActivityScreen(true, day) }
    }

    private val walk get() = """{"start":${mid + 47400},"end":${mid + 48840},"minutes":24,"avg_bpm":102,"max_bpm":121,"load":6,"kind":"walk","confirmed":false}"""
    private val ride get() = """{"start":${mid + 61200},"end":${mid + 63000},"minutes":30,"avg_bpm":null,"max_bpm":null,"load":null,"kind":"ride","confirmed":true,"manual":true}"""

    @Test fun aWorkoutOpensInPlace() {
        show("$walk,$ride")
        rule.onNodeWithText("Ride · 30 min").performScrollTo().performClick()
        rule.onNodeWithText("Ride").assertIsSelected()
        rule.onNodeWithText("Edit").assertIsDisplayed()
        rule.onNodeWithText("Walk · 24 min").performClick()
        rule.onNodeWithText("Walk").assertIsNotSelected() // a guess is not an answer yet
        rule.onNodeWithText("Edit").assertDoesNotExist()
        rule.onNodeWithText("Not a workout").performClick()
        rule.onNodeWithText("Not a workout?").assertIsDisplayed() // asks before it drops one
    }

    @Test fun theNotificationOpensTheGuess() {
        show("$walk,$ride", link = day.toString())
        rule.waitUntil(5_000) { rule.onAllNodesWithText("What was this?").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Not a workout").assertExists()
    }

    @Test fun aDayWithoutAWorkoutSaysSoAndThePatternOpensTrends() {
        show("")
        rule.onNodeWithText("No workouts on this day").assertExists()
        rule.onNodeWithContentDescription("Load 42, in your target of 35 to 60").assertExists()
        rule.onNodeWithContentDescription("average", substring = true).performScrollTo().performClick()
        assertEquals(listOf("steps"), opened)
    }

    @Test fun inactiveHoursCountOnlyWornFinishedWakingHours() {
        val rows = listOf(Hour(7, 0.0, true), Hour(8, 49.0, true), Hour(9, 50.0, true), Hour(10, 0.0, false), Hour(21, 0.0, true), Hour(22, 0.0, true))
        assertEquals(2, inactiveHours(rows, 24))
        assertEquals(1, inactiveHours(rows, 21))
        assertNull(inactiveHours(rows, 8))
    }

    private val guess get() = """{"start":${mid + 47400},"end":${mid + 48300},"minutes":15,"avg_bpm":102,"max_bpm":121,"load":3,"kind":"walk","confirmed":false}"""

    /** [day] with a 15-minute guess, every other day with nothing; [hold] stops the answer to a PATCH. */
    private fun serve(asked: MutableList<String>, hold: CountDownLatch) = TinyServer { method, path ->
        asked += "$method $path"
        if (method == "PATCH") hold.await()
        val mine = "date=$day" in path
        when {
            method == "PATCH" -> """{"workouts":[${guess.replace("walk", "ride").replace("false", "true")}]}"""
            path.startsWith("/activity") -> """{"hours":[{"h":8,"steps":500,"worn":true}]}"""
            path.startsWith("/today") -> """{"workouts":[${if (mine) guess else ""}]}"""
            path.startsWith("/journal") -> """{"entries":[],"id":1}"""
            else -> """{"points":[]}"""
        }
    }.also { ApplicationProvider.getApplicationContext<Context>().vmUrl = it.url }

    private fun waitText(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    private fun settle() = repeat(20) { Thread.sleep(50); rule.waitForIdle() }

    @Test fun aGuessIsNotWrittenToTheJournalByTheApp() {
        val asked = CopyOnWriteArrayList<String>()
        val server = serve(asked, CountDownLatch(0))
        rule.setContent { AppTheme(dark = false) { ActivityScreen(true, day) } }
        waitText("Walk · 15 min")
        settle()
        server.close()
        assertEquals(emptyList<String>(), asked.filter { "/journal" in it })
    }

    @Test fun aSlowRelabelStaysOnItsOwnDay() {
        val asked = CopyOnWriteArrayList<String>()
        val hold = CountDownLatch(1)
        val server = serve(asked, hold)
        var date by mutableStateOf(day)
        rule.setContent { AppTheme(dark = false) { ActivityScreen(true, date) } }
        waitText("Walk · 15 min")
        rule.onNodeWithText("Walk · 15 min").performScrollTo().performClick()
        rule.onNodeWithText("Ride").performClick()
        rule.waitUntil(20_000) { asked.any { it.startsWith("PATCH") } }
        date = day.minusDays(1)
        waitText("No workouts on this day")
        hold.countDown()
        settle()
        server.close()
        rule.onNodeWithText("Ride · 15 min").assertDoesNotExist()
        rule.onNodeWithText("No workouts on this day").assertExists()
    }

    @Test fun aKindThatWasNotSavedSaysSo() {
        show(walk)
        rule.onNodeWithText("Walk · 24 min").performScrollTo().performClick()
        rule.onNodeWithText("Ride").performClick()
        rule.waitUntil(20_000) { ShadowToast.getTextOfLatestToast() == "Could not save the workout" }
    }

    @Test fun aDayThatDidNotLoadSaysSo() {
        ApplicationProvider.getApplicationContext<Context>().vmUrl = "http://127.0.0.1:1"
        rule.setContent { AppTheme(dark = false) { ActivityScreen(true, day) } }
        waitText("Could not load this page")
    }

    @Test fun aPartThatDidNotLoadIsNotCalledEmpty() {
        ApplicationProvider.getApplicationContext<Context>().vmUrl = "http://127.0.0.1:1"
        answer("/activity?date=$day", """{"hours":[{"h":8,"steps":500,"worn":true}]}""")
        rule.setContent { AppTheme(dark = false) { ActivityScreen(true, day) } }
        waitText("Could not load the workouts")
        rule.onNodeWithText("Could not load the last 30 days. Pull down to try again.").assertExists()
    }

    @Test fun theReadingAtTheNextMidnightIsLeftOut() {
        val next = day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        val json = Json.parseToJsonElement("""{"points":[{"t":${next - 300},"bpm":61},{"t":$next,"bpm":99},{"t":$mid,"bpm":55}]}""") as JsonObject
        assertEquals(listOf(mid.toDouble() to 55.0, next - 300.0 to 61.0), hrOf(json, day))
    }
}
