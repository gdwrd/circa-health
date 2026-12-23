package com.nsheremet.circa.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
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
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth

/** Trends, Charts on invented answers of the backend, read from the client's own cache; no network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w412dp-h915dp")
class TrendsScreenTest {
    @get:Rule val rule = createComposeRule()

    private val today = LocalDate.now()
    private val opened = mutableListOf<Boolean>()

    private fun answer(path: String, json: String) {
        val name = MessageDigest.getInstance("SHA-1").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
        File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "api").apply { mkdirs() }.resolve(name).writeText(json)
    }

    private fun show(metric: String? = null, month: Boolean = false, scored: Int = 7) {
        ApplicationProvider.getApplicationContext<Context>().vmUrl = "http://127.0.0.1:1" // refused at once, so the cache answers
        val base = mapOf(
            "sleep" to 80.0, "readiness" to 76.0, "activity" to 66.0, "rhr" to 54.0, "hrv" to 52.0, "sleep_min" to 430.0, "steps" to 7000.0,
            "temp" to 35.1, "cardio_load" to 40.0, "fitness" to 44.0, "restorative_min" to 95.0, "breath_min" to 6.0,
        )
        base.forEach { (k, v) ->
            listOf(30, 90, 365).forEach { n ->
                answer("/trends?metric=$k&days=$n", """{"points":[${(0 until n).joinToString { i ->
                    val value = if (i % 30 == 14) "null" else "${v * (1 + ((i * 7 % 11) - 5) / 60.0)}"
                    """{"date":"${today.minusDays(n - 1L - i)}","value":$value,"baseline":$v}"""
                }}]}""")
                answer("/journal?days=$n", """{"entries":[${listOf(3 to "alcohol", 12 to "alcohol", 24 to "alcohol", 5 to "late_meal", 6 to "late_meal", 6 to "late_meal")
                    .joinToString { (ago, kind) -> """{"date":"${today.minusDays(ago.toLong())}","kind":"$kind"}""" }}]}""")
            }
        }
        answer("/week", """{"start":"${today.minusDays(6)}","end":"$today","days":[],"scored_days":$scored,"means":{"sleep":80.4,"readiness":76,"activity":66},
            "previous":{"means":{"sleep":78,"readiness":77,"activity":66}},"best_night":{"date":"${today.minusDays(2)}"},"worst_night":{"date":"${today.minusDays(4)}"},"steps_total":48560}""")
        answer("/month?month=${YearMonth.now()}", """{"scored_days":22,"means":{"sleep":78,"readiness":74,"activity":69},"previous":{"means":{"sleep":76,"readiness":74,"activity":71}},
            "best_week":{"start":"${today.minusDays(14)}","end":"${today.minusDays(8)}","readiness":77},"steps_total":152600,"sleep_avg_min":425,"restorative_avg_min":95,
            "workouts":{"count":9,"minutes":460,"load":120,"by_kind":{"ride":1,"walk":8}},"effects":[{"kind":"alcohol","metric":"sleep_score","delta":-6,"n_with":9}]}""")
        rule.setContent {
            AppTheme(dark = false) { CompositionLocalProvider(LocalOpenReports provides { opened += it }) { TrendsScreen(true, month, openMetric = metric) {} } }
        }
        rule.waitUntil(20_000) { listOf("Read the week", "averages so far", "Late meal").all { rule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() } }
        rule.waitForIdle()
    }

    @Test fun aMetricFromAnotherTabIsChosenAndScrolledTo() {
        show("steps")
        // The week's rows come last and push the explorer down; the page scrolls to it only after them.
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Resting heart rate, last 7 days", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitUntil(10_000) { runCatching { rule.onNodeWithText("30 D").assertIsDisplayed() }.isSuccess }
        rule.onNodeWithText("one metric over time").assertIsDisplayed()
        rule.onNodeWithText("30 D").assertIsDisplayed().assertIsSelected()
        rule.onNodeWithText("Late meal").assertExists()
        rule.onNodeWithText("2 days").assertExists() // two entries on one day are one notch
        rule.onNodeWithContentDescription("Steps, average", substring = true).assertExists()
    }

    @Test fun theWeekComesFirstAndOpensItsReport() {
        show()
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Resting heart rate, last 7 days", substring = true).fetchSemanticsNodes().isNotEmpty() } // the rows come last
        rule.onNodeWithText("one metric over time").assertIsNotDisplayed()
        rule.onNodeWithContentDescription("Resting heart rate, last 7 days, average", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Against the week before: Sleep up 2 · Readiness down 1 · Activity the same").assertExists()
        rule.onNodeWithText("Read the week").performScrollTo().performClick()
        assertEquals(listOf(true), opened)
    }

    @Test fun aWeekWithoutThreeScoredDaysIsLearning() {
        show(scored = 2)
        rule.onNodeWithText("Learning your week · 2/3 days scored. Your summary appears after 3.").assertExists()
        rule.onNodeWithText("Against the week before", substring = true).assertDoesNotExist()
    }

    @Test fun theMonthOpensInPlace() {
        show(month = true)
        rule.onNodeWithContentDescription("Previous month").assertExists()
        rule.onNodeWithText("Alcohol: sleep score −6 over 9 nights").assertExists()
        rule.onNodeWithText("averages so far").performScrollTo().performClick()
        rule.onNodeWithContentDescription("Previous month").assertDoesNotExist()
    }

    @Test fun figures() {
        assertEquals("7 h 10", hoursText(7.2))
        assertEquals("7 h 00", hoursText(6.98))
        assertNull(changes(Json.parseToJsonElement("""{"means":{"sleep":80},"previous":{"means":{"sleep":null}}}""").jsonObject))
    }
}
