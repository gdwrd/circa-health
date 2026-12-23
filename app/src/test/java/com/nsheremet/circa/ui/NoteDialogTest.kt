package com.nsheremet.circa.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NoteDialogTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aNoteThatWasNotSavedStaysOpen() {
        var open by mutableStateOf(true)
        val got = mutableListOf<String>()
        rule.setContent { AppTheme(dark = false) { if (open) NoteDialog("Drink water", { open = false }) { got += it; got.size > 1 } } }
        rule.onNodeWithText("Save").performClick()
        rule.waitFor { got.size == 1 }
        rule.onNodeWithText("Drink water").assertExists()
        rule.onNodeWithText("Save").performClick()
        rule.waitFor { got.size == 2 }
        rule.onNodeWithText("Drink water").assertDoesNotExist()
    }
}
