package com.nsheremet.circa.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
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
import org.robolectric.annotation.GraphicsMode

/** Each of the five tabs is reached by its name on the floating toolbar, on a narrow phone with a large font too. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp", fontScale = 1.3f)
class TabBarTest {
    @get:Rule val rule = createComposeRule()

    @Test fun eachTabIsReachedByItsName() {
        var route by mutableStateOf("trends")
        var got: TabItem? = null
        rule.setContent { AppTheme(dark = false) { TabBar(route) { got = it; route = it.route } } }
        listOf("Today", "Sleep", "Activity", "Body", "Trends").forEach { name ->
            val tab = rule.onNodeWithContentDescription(name)
            tab.assertIsNotSelected().performClick()
            assertEquals(name, got?.label)
            tab.assertIsSelected().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                .assert(SemanticsMatcher.expectValue(SemanticsActions.CustomActions, emptyList()))
            TabItem.entries.forEach { rule.onNodeWithContentDescription(it.label).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp) }
        }
    }

    private fun eachChosen(check: (SemanticsNodeInteraction) -> Unit) {
        var route by mutableStateOf("today")
        rule.setContent { AppTheme(dark = false) { TabBar(route) {} } }
        TabItem.entries.forEach { t -> rule.runOnIdle { route = t.route }; check(rule.onNodeWithContentDescription(t.label)) }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "en-w320dp-h640dp-420dpi", fontScale = 2f)
    fun aNameThatDoesNotFitLeavesTheIconAlone() = eachChosen { it.assertWidthIsEqualTo(60.dp) } // the icon and the space at its sides

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "en-w412dp-h640dp-420dpi", fontScale = 2f)
    fun aNameThatFitsStandsBesideTheIcon() = eachChosen { it.assertWidthIsAtLeast(90.dp) }
}
