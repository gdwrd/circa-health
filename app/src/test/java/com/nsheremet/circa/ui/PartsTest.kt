package com.nsheremet.circa.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTopPositionInRootIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
}
