package com.nsheremet.circa.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** The narrowest phone with the largest font, on invented data: a figure gives way to the words of its title, and nothing that is read is cut. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w320dp-h4000dp-420dpi", fontScale = 2f)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargeFontTest {
    @get:Rule val rule = createComposeRule()

    private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

    private fun show(content: @Composable ColumnScope.() -> Unit) =
        rule.setContent { AppTheme(dark = false) { Column(Modifier.padding(horizontal = AppSpace.l), Arrangement.spacedBy(AppSpace.l), content = content) } }

    private fun whole() = assertEquals(emptyList<String>(), rule.brokenWords())

    private fun rows() = show {
        SectionTitle("Things you mark", "last 90 days")
        Group {
            BandRow("Skin temperature", 34.9, "34.9", "°C", 34.5..34.7, format = { "%.1f".format(it) }) {}
            BandRow("Resting heart rate", 54.0, "54", "bpm", 52.0..57.0, remark = changeRemark(2.0, "2", "Up 2")) {}
            GroupRow("Stress load", value = circa("1 h 30 min")) {}
            GroupRow("Mindful minutes", "24 min this week", value = "12 min")
        }
    }
    @Test fun rowsKeepTheirWords() { rows(); whole() }
    @Test @Config(fontScale = 1.3f) fun rowsKeepTheirWordsAt13() { rows(); whole() }

    @Test fun theHeadOfACardKeepsItsWords() {
        val day = LocalDate.of(2026, 12, 22)
        show { LastNights(List(7) { day.minusDays(6L - it) to json("""{"session":{"total_min":${390 + it * 9}}}""") }, 7.5f, json("""{"debt_min":200,"suggest_min":60,"nights":7}"""), true) }
        rule.onNodeWithText("behind", substring = true, useUnmergedTree = true).assertExists()
        whole()
    }

    private fun effect(metric: String, with: Int, without: Int) = """{"metric":"$metric","delta":${with - without},"pct":-10,"z":-1.1,"strong":true,"with":$with,"without":$without}"""
    private val alcohol = "${effect("deep_min", 52, 72)},${effect("bed_start", 70, 15)},${effect("rem_min", 83, 110)}"
    private fun factor() = listOf("alcohol" to json("""{"status":"ok","n_with":6,"n_without":40,"top":[$alcohol],"all":[$alcohol]}"""))

    @Test fun aTableKeepsItsWords() {
        show {
            WhatAffectsYou(factor(), null)
            MedicationCard(json("""{"status":"ok","n_with":20,"n_without":9,"all":[$alcohol,${effect("total_min", 425, 443)},${effect("day_hr", 82, 75)}]}"""), "2026-12-01", emptyList())
        }
        rule.onNode(hasText("Alcohol") and hasClickAction()).performClick()
        rule.onNodeWithContentDescription("your bedtime", substring = true).assertDoesNotExist()
        assertTrue(rule.onAllNodesWithContentDescription("On nights after alcohol", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size == 2)
        whole()
    }

    @Test fun aThingYouMarkKeepsItsWords() {
        show { MarkInsight(json("""{"name":"Headache","n":12,"n_with":5,"status":"ok","marks":[1795180000],"top":[${effect("temp", 35, 34)}]}""")) }
        rule.onNodeWithText("12 times · Before: Skin temperature", substring = true).assertExists()
        whole()
    }

    @Test
    @Config(qualifiers = "en-w412dp-h2000dp-420dpi", fontScale = 1.3f)
    fun anEffectKeepsRoomUnderItsLineOnlyForAWordThatStandsThere() {
        show { listOf(380.dp, 200.dp).forEach { Column(Modifier.width(it)) { WhatAffectsYou(factor(), null) } } }
        val (wide, narrow) = rule.onAllNodesWithContentDescription("After alcohol", substring = true, useUnmergedTree = true).fetchSemanticsNodes().map { with(rule.density) { it.size.height.toDp() } }
        assertTrue("$wide, $narrow", narrow - wide > 20.dp)
    }

    private fun laid(text: String) = mutableListOf<TextLayoutResult>().also { rule.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get -> get(it) } }.single()

    @Test fun aWordOnAButtonShrinksInsteadOfLosingItsEnd() {
        val names = listOf("Readiness", "Sleep", "Activity")
        show { Segmented(names, 0) {} }
        names.forEach { assertFalse(it, laid(it).hasVisualOverflow) }
        assertTrue(with(rule.density) { laid("Readiness").layoutInput.style.fontSize.toDp() } >= 10.dp)
    }

    @Test fun theRowsOfTheWholeDayKeepTheirWords() {
        show { Group {
            WholeDayRow("Travelled", "travel", Icons.Rounded.Flight, false)
            WholeDayRow("Medication", "medication", Icons.Rounded.Flight, true)
            WholeDayRow("Stressful day", "stress", Icons.Rounded.Flight, false)
        } }
        whole()
    }

    @Test fun theNamesOfTheStagesDoNotTouch() {
        show { listOf(1f, 2f).forEach { font ->
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font)) { Hypnogram(listOf(Seg(0.0, 3600.0, 1), Seg(3600.0, 7200.0, 2)), 0.0, 7200.0, emptyList(), null, 19.dp) }
        } }
        val (plain, large) = rule.onAllNodesWithContentDescription("Asleep", substring = true).fetchSemanticsNodes().map { with(rule.density) { it.size.height.toDp() } }
        assertTrue("$plain, $large", large - plain >= 76.dp) // four lanes, each twice as high
    }

    @Test fun aLongReadingIsWholeAndMovesNothing() {
        val said = "Asleep 23:33 to 06:21, not counted"
        show { InsetCard { Opening("Stress through the day", face = { Plot("chart", listOf(Panel(100.dp, Scale(above = false, under = false)) {}), emptyList(), read = { x, _ -> Reading(x, said) }) }) {} } }
        val plot = rule.onNodeWithContentDescription("chart")
        val rest = plot.fetchSemanticsNode().boundsInRoot
        plot.performTouchInput { down(Offset(width * 0.5f, height * 0.8f)); up() }
        assertFalse(laid(said).hasVisualOverflow)
        assertEquals(rest, plot.fetchSemanticsNode().boundsInRoot)
    }
}
