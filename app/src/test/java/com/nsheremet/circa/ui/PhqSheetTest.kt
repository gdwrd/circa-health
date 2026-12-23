package com.nsheremet.circa.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE) // the store's upsert is too new for the legacy one
@Config(sdk = [34], qualifiers = "en-w412dp-h1200dp")
class PhqSheetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var mind: String? = null
    private val server = MethodServer { what, _ -> if (what.startsWith("GET /mind")) mind else if (what.startsWith("GET")) null else "{}" }

    @After fun close() { rule.drainWrites(); server.close() }

    @Test fun anUnchangedResultNamesTheEarlierDay() {
        val before = LocalDate.now().minusDays(14)
        mind = """{"phq":[{"ts":${before.atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()},"total":9}]}"""
        rule.setContent { AppTheme(dark = false) { PhqSheet {} } }
        repeat(9) { i ->
            rule.onNodeWithText("${i + 1} of 9").assertExists()
            rule.onNodeWithText("Several days").performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
        }
        val day = before.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
        rule.waitFor { rule.onAllNodesWithText("Same as on $day").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Same as on $day").assertContentDescriptionEquals("The same as on $day")
    }

    @Test fun aDoubleTapAnswersOneQuestion() {
        rule.setContent { AppTheme(dark = false) { PhqSheet {} } }
        rule.waitForIdle()
        repeat(9) { i ->
            rule.onNodeWithText("${i + 1} of 9").assertExists()
            rule.mainClock.autoAdvance = false
            val answer = rule.onAllNodesWithText("Several days").onFirst()
            answer.performSemanticsAction(SemanticsActions.OnClick)
            // The page that was tapped is still there while it leaves.
            repeat(3) {
                rule.mainClock.advanceTimeByFrame()
                rule.onAllNodesWithText("Several days").fetchSemanticsNodes().indices.forEach { k -> rule.onAllNodesWithText("Several days")[k].performSemanticsAction(SemanticsActions.OnClick) }
            }
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
        }
        rule.waitFor { stored("phq9_item9").isNotEmpty() }
        assertEquals(listOf(9.0), stored("phq9_total").values.toList())
        assertEquals(stored("phq9_total").keys, stored("phq9_item9").keys)
        // No browser: the safety card says the address instead of a crash.
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true)
        rule.onNodeWithText("findahelpline.com").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText("No browser on this phone", substring = true).assertExists()
    }
}
