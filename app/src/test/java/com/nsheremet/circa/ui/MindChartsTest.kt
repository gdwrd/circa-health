package com.nsheremet.circa.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Prefs.vmUrl
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** The charts of Mind with invented data, saved to captures/c6, what they say, and their sums. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = SHOT_PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MindChartsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val today = LocalDate.of(2026, 12, 23)
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun days(mood: (Int) -> Number?, energy: (Int) -> Number?, mg: (Int) -> Number?): List<JsonObject> = List(30) { i ->
        json("""{"date":"${today.minusDays(29L - i)}","valence":${mood(i)},"energy":${energy(i)},"mg":${mg(i)}}""")
    }

    private val gaps = setOf(3, 8, 9, 10, 17, 24)
    private val month = days(
        { i -> if (i in gaps) null else listOf(3.0, 2.0, 3.0, 4.0, 2.5, 3.0, 3.0)[i % 7] + if (i > 20) 1 else 0 },
        { i -> if (i in gaps) null else listOf(3.0, 4.0, 2.0, 3.0, 3.5, 4.0, 3.0)[i % 7] },
        { i -> if (i < 9) null else if (i < 20) 10 else 20 },
    )
    private val spoken = "Mood and energy, 30 days, averages from 1 to 5. Last 7 days: mood 3.8, energy 3.3. The 7 before: mood 3.1, energy 3.3. " +
        "10 mg from 3 December. 20 mg from 14 December"

    private fun reads(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    @Test fun mood() = rule.shot("c6", "mood") { MoodCard(month) }
    @Test fun moodLargeFont() = rule.shot("c6", "mood-font-1.3", 1.3f) { MoodCard(month) }
    @Test fun moodWithoutEnergyOrDose() = rule.shot("c6", "mood-only") { MoodCard(days({ 4 }, { null }, { null })) }
    @Test fun moodManyDoses() = rule.shot("c6", "mood-doses") { MoodCard(days({ if (it == 29) 5 else null }, { if (it == 29) 1 else null }, { if (it < 12) 5 else if (it < 14) 10 else if (it < 27) 15.5 else 20 })) }
    @Test fun moodEmpty() = rule.shot("c6", "mood-empty") { MoodCard(days({ null }, { null }, { null })) }
    @Test fun moodReadout() = rule.shot("c6", "mood-readout", 1.3f, {
        rule.onNodeWithContentDescription(spoken).performTouchInput { click(percentOffset(0.6f, 0.5f)) }
    }) { MoodCard(month) }

    @Test fun questionnaire() = rule.shot("c6", "questionnaire", act = { onNodeWithText("7 of 27", substring = true).performTouchInput { click() } }) {
        Questionnaire(listOf(midnight(today) + 40000 to 7.0), {}) {}
    }

    @Test fun moodSaysItsWeeksAndTheChosenDay() {
        rule.setContent { AppTheme { MoodCard(month) } }
        val plot = rule.onNodeWithContentDescription(spoken)
        plot.performTouchInput { click(percentOffset(0.999f, 0.5f)) }
        plot.assert(reads("Wed 23 Dec, mood 3, energy 4, 20 mg"))
        plot.performTouchInput { click(percentOffset(0.01f, 0.5f)) }
        plot.assert(reads("Tue 24 Nov, mood 3, energy 3, no dose"))
    }

    @Test fun moodWithoutEntriesIsASentence() {
        rule.setContent { AppTheme { MoodCard(days({ null }, { null }, { 10 })) } }
        rule.onNodeWithText("No mood or energy logged in these 30 days. Log mood in Fill in.").assertIsDisplayed()
    }

    @Test fun theThirtyDaysEndTodayAlsoWithAnOldAnswer() {
        val old = moodDays(month, today.plusDays(2))
        assertEquals(30, old.size)
        assertEquals(month[2], old[0])
        assertEquals(json("""{"date":"2026-12-25"}"""), old[29])
        assertEquals(20 to 27, doseRuns(old).last().let { it.first + 2 to it.second }) // nothing is claimed for the two days it lacks
        assertEquals(emptyList<JsonObject>(), moodDays(emptyList(), today))
    }

    @Test fun dosesAreStretchesOfDays() {
        assertEquals(listOf(Triple(0, 8, null), Triple(9, 19, 10.0), Triple(20, 29, 20.0)), doseRuns(month))
    }

    @Test fun aWeekNeedsThreeDays() {
        val values = listOf(5.0, 5.0) + listOf(1.0, null, null, null, null, null, 2.0) + listOf(null, 2.0, 3.0, null, null, 4.0, null)
        assertEquals(listOf(Triple(9, 15, 3.0)), weekMeans(values))
    }

    @Test fun theWeekLinesSayOnlyWhatIsKnown() {
        assertEquals(listOf("Last 7 days: mood 4.0", "The 7 before: mood 2.0, energy 3.0"), weekLines(days({ if (it > 22) 4 else 2 }, { if (it > 22) null else 3 }, { null })))
        assertEquals(listOf("Last 7 days: nothing logged", "The 7 before: nothing logged"), weekLines(days({ if (it > 15) null else 2 }, { null }, { null })))
    }

    /** The whole page on the answers of a small server; what the last 30 days hold ends today. */
    @Test fun screen() {
        val now = LocalDate.now()
        val answer = JsonObject(mapOf(
            "days" to JsonArray(month.mapIndexed { i, d -> JsonObject(d + ("date" to JsonPrimitive(now.minusDays(29L - i).toString()))) }),
            "phq" to json("""{"a":[{"ts":${midnight(now.minusDays(9)) + 40000},"total":7}]}""")["a"]!!,
        )).toString()
        val server = TinyServer { _, path -> if (path.startsWith("/mind")) answer else if (path == "/settings") """{"phq":"1"}""" else null }
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        Api.clearCache(ctx)
        Api.unreachable.value = false
        ctx.vmUrl = server.url
        try {
            lateinit var view: View
            rule.setContent { view = LocalView.current; AppTheme(false) { MindScreen(true) {} } }
            rule.waitUntil(15_000) { rule.onAllNodesWithText("Last 7 days:", substring = true).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Answer now").assertExists()
            val picture = rule.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
            File("../captures/c6/screen-light.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            server.close()
        }
    }
}
