package com.nsheremet.circa.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** The day strip shows a week, a tap picks a day, and a day picked elsewhere comes into view. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w412dp-h640dp")
class DayPickerTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aWeekIsShownAndADayIsPicked() {
        val today = LocalDate.of(2026, 12, 22)
        var date by mutableStateOf(today)
        rule.setContent { AppTheme(dark = false) { DayPicker(date, mapOf(today to 92, today.minusDays(1) to 61), "sleep", today) { date = it } } }
        rule.onNodeWithContentDescription("Tuesday 22 December, sleep score about 92").assertIsSelected().assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        rule.onNodeWithContentDescription("Wednesday 16 December, no sleep score").assertIsDisplayed()
        rule.onNodeWithContentDescription("Tuesday 15 December, no sleep score").assertDoesNotExist()
        rule.onNodeWithContentDescription("Monday 21 December, sleep score about 61").assertIsNotSelected().performClick().assertIsSelected()
        assertEquals(LocalDate.of(2026, 12, 21), date)
        date = today.minusDays(90)
        rule.onNodeWithContentDescription("Wednesday 23 September, no sleep score").assertIsSelected().assertIsDisplayed()
    }
}
