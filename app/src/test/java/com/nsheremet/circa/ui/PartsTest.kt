package com.nsheremet.circa.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material3.Text
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** The shared pieces: what is chosen is said, and a group closes up when a row goes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PartsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun segmentedSaysWhichIsChosen() {
        var sel by mutableIntStateOf(0)
        rule.setContent { AppTheme(dark = false) { Segmented(listOf("Heart", "Stress", "Mind"), sel) { sel = it } } }
        rule.onNodeWithText("Heart").assertIsSelected()
        rule.onNodeWithText("Mind").assertIsNotSelected().performClick().assertIsSelected()
        rule.onNodeWithText("Heart").assertIsNotSelected()
    }

    @Test fun theWholeRowIsTheSwitch() {
        var ring by mutableStateOf(false)
        var travel by mutableStateOf(false)
        rule.setContent {
            AppTheme(dark = false) {
                Group {
                    GroupRow("Ring battery", checked = ring, onCheck = { ring = it })
                    WholeDayRow("Travelled", "travel", Icons.Rounded.Flight, travel, { travel = it })
                }
            }
        }
        rule.onNodeWithText("Ring battery").assertIsOff().performClick().assertIsOn()
        rule.onNodeWithText("Travelled").assertIsOff().performClick().assertIsOn()
        rule.onAllNodes(isToggleable()).assertCountEquals(2) // the switch inside is not a second one
        assertEquals(listOf(true, true), listOf(ring, travel))
    }

    @Test fun groupRowsStandTwoDpApart() {
        var middle by mutableStateOf(true)
        rule.setContent {
            AppTheme(dark = false) {
                Column(Modifier.width(300.dp)) {
                    Group(Modifier.testTag("group")) {
                        Box(Modifier.fillMaxWidth().height(40.dp))
                        Hairline() // no row and no gap of its own
                        if (middle) Box(Modifier.fillMaxWidth().height(30.dp))
                        Box(Modifier.fillMaxWidth().height(50.dp).testTag("last"))
                    }
                }
            }
        }
        rule.onNodeWithTag("last").assertTopPositionInRootIsEqualTo(74.dp)
        rule.onNodeWithTag("group").assertHeightIsEqualTo(124.dp)
        middle = false
        rule.onNodeWithTag("last").assertTopPositionInRootIsEqualTo(42.dp)
        rule.onNodeWithTag("group").assertHeightIsEqualTo(92.dp)
    }

    @Test fun aPartOpensInAGroupOfATab() {
        var open by mutableStateOf(false)
        rule.setContent {
            AppTheme(dark = false) {
                // As App and the Sleep page nest them: the shared transition lays the tabs out ahead, where an opening part has its height
                // at once, while the pass that is shown still gives it none.
                SharedTransitionLayout {
                    TabHost(TabItem.Sleep, 0, {}) {
                        LargeTitleScaffold("Sleep") {
                            item {
                                Group {
                                    GroupRow("Skin temperature")
                                    AnimatedVisibility(open) { Box(Modifier.testTag("part").fillMaxWidth().height(100.dp)) }
                                    GroupRow("Blood oxygen")
                                }
                            }
                        }
                    }
                }
            }
        }
        rule.runOnIdle { open = true }
        rule.onNodeWithTag("part").assertHeightIsEqualTo(100.dp)
        rule.runOnIdle { open = false }
        rule.onNodeWithTag("part").assertDoesNotExist()
        rule.onNodeWithText("Blood oxygen").assertExists()
    }

    @Test fun aTitleRowOpensItsPart() {
        rule.setContent {
            AppTheme(dark = false) {
                InsetCard { Opening("The night", face = { Text("chart") }) { Note("How to read it") } }
            }
        }
        rule.onNodeWithText("chart").assertHasNoClickAction()
        rule.onNodeWithText("How to read it").assertDoesNotExist()
        val row = rule.onNodeWithText("The night").assertHeightIsAtLeast(48.dp).assert(hasStateDescription("Closed"))
        row.performClick().assert(hasStateDescription("Open"))
        rule.onNodeWithText("How to read it").assertExists()
        row.performClick().assert(hasStateDescription("Closed"))
        rule.onNodeWithText("How to read it").assertDoesNotExist()
    }

    @Test fun aPartOpensAboveTheChart() {
        rule.setContent { AppTheme(dark = false) { InsetCard { Opening("The night", face = { Text("chart") }) { Note("How to read it") } } } }
        fun top(text: String) = rule.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y
        val closed = top("chart")
        rule.onNodeWithText("The night").performClick()
        assertTrue(top("The night") < top("How to read it"))
        assertTrue(top("How to read it") < top("chart"))
        assertTrue(closed < top("chart"))
    }

    @Test fun theChevronIsLevelWithTheTitleAndCentredWithoutAFigure() {
        rule.setContent {
            AppTheme(dark = false) {
                Column(Modifier.width(300.dp)) {
                    Opening({ Column { Box(Modifier.height(60.dp)); Box(Modifier.underTitle().testTag("figure").fillMaxWidth().height(100.dp)) } }) {}
                    Opening({ Box(Modifier.height(80.dp)) }) {}
                    Opening({ Box(Modifier.height(20.dp)) }) {}
                }
            }
        }
        rule.onNodeWithTag("figure", useUnmergedTree = true).assertWidthIsEqualTo(300.dp)
        // Each row begins where the one before ends: 160 dp with the figure, 80 dp, and the least height of 48 dp.
        val middles = rule.onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes().map { with(rule.density) { it.children.last().boundsInRoot.center.y.toDp().value } }
        assertEquals(listOf(30f, 200f, 264f), middles)
    }

    @Test fun anOpenPartStaysOpen() {
        val saved = StateRestorationTester(rule)
        saved.setContent { AppTheme(dark = false) { Opening("The night") { Note("How to read it") } } }
        rule.onNodeWithText("The night").performClick()
        saved.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("How to read it").assertExists()
    }

    @Test fun aPartIsClosedOnAnotherDayAndStaysOpenBehindAnotherTab() {
        var day by mutableStateOf(LocalDate.of(2026, 12, 22))
        var loaded by mutableStateOf(true)
        var tab by mutableStateOf(TabItem.Sleep)
        rule.setContent {
            AppTheme(dark = false) {
                TabHost(tab, 0, {}) { t ->
                    if (t == TabItem.Sleep) LargeTitleScaffold("Sleep", day = day) { if (loaded) item { Opening("The night") { Note("How to read it") } } }
                }
            }
        }
        fun reload() { rule.runOnIdle { loaded = false }; rule.waitForIdle(); rule.runOnIdle { loaded = true } }
        rule.onNodeWithText("The night").performClick()
        rule.runOnIdle { tab = TabItem.Body }
        rule.waitForIdle()
        rule.runOnIdle { tab = TabItem.Sleep }
        rule.onNodeWithText("How to read it").assertExists()
        reload() // the list gives the state back by the place of the item
        rule.onNodeWithText("How to read it").assertExists()
        rule.runOnIdle { day = day.minusDays(1) }
        reload()
        rule.onNodeWithText("The night").assert(hasStateDescription("Closed"))
        rule.onNodeWithText("How to read it").assertDoesNotExist()
    }

    @Test fun aBandRowShowsNoRangeAndSaysIt() {
        rule.setContent {
            AppTheme(dark = false) {
                Group {
                    BandRow("Resting heart rate", 54.0, "54", "bpm", 52.0..57.0, remark = changeRemark(2.0, "2", "Up 2 on the week before"))
                    BandRow("HRV", 60.0, "60", "ms", 40.0..50.0)
                    BandRow("Breathing rate", 14.0, "14", "/min", null, Modifier.testTag("learning"))
                }
            }
        }
        rule.onNodeWithContentDescription("Resting heart rate, 54 bpm, in your usual, 52 to 57, Up 2 on the week before").assertExists()
        rule.onNodeWithContentDescription("HRV, 60 ms, above your usual, 40 to 50").assertExists()
        // Without a usual the row is one line: the name and the figure.
        val learning = rule.onNodeWithTag("learning").assertContentDescriptionEquals("Breathing rate, 14 /min, learning your usual").fetchSemanticsNode()
        assertTrue(learning.size.height < rule.onNodeWithContentDescription("HRV", substring = true).fetchSemanticsNode().size.height)
    }
}
