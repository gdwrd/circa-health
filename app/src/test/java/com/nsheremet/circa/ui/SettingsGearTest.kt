package com.nsheremet.circa.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.nsheremet.circa.SampleStore
import com.nsheremet.circa.Prefs.ownColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Every tab shows the Settings gear; screens with a back link (Settings, Breathe, sub-screens) do not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsGearTest {
    @get:Rule val rule = createComposeRule()

    private var opened = 0

    /** Robolectric closes the database after each test, while the store's one helper lives as long as the process. */
    @Before fun freshStore() = SampleStore::class.java.getDeclaredField("i").run { isAccessible = true; set(null, null) }

    private fun show(screen: @Composable () -> Unit) = rule.setContent {
        AppTheme(dark = false) { CompositionLocalProvider(LocalOpenSettings provides { opened++ }) { screen() } }
    }

    // backend = false: each tab renders its no-backend state, no network.
    private fun assertGearOpensSettings(screen: @Composable () -> Unit) {
        show(screen)
        // One bar that collapses, so one gear; onNode fails on two.
        rule.onNodeWithContentDescription("Settings").performClick()
        assertEquals(1, opened)
    }

    @Test fun today() = assertGearOpensSettings { TodayScreen(false, onBreathe = {}) }
    @Test fun sleep() = assertGearOpensSettings { SleepScreen(false) }
    @Test fun activity() = assertGearOpensSettings { ActivityScreen(false) }
    @Test fun body() = assertGearOpensSettings { BodyScreen(false) }
    @Test fun trends() = assertGearOpensSettings { TrendsScreen(false, false) {} }

    @Test fun noGearWithBackLink() {
        var back = 0
        show { LargeTitleScaffold("Settings", back = { back++ }) {} }
        rule.onNodeWithContentDescription("Settings").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, back)
    }

    @Test fun noGearWithoutProvider() {
        rule.setContent { AppTheme(dark = false) { LargeTitleScaffold("Today") {} } }
        rule.onNodeWithContentDescription("Settings").assertDoesNotExist()
    }

    @Test fun everyGroupOpensItsPageAndBackReturns() {
        show { SettingsScreen({ true }, {}, "Today") {} }
        listOf("Ring", "Phone sensors", "You", "Today and logging", "Reports", "Notifications", "Appearance", "Server and data", "About").forEach { page ->
            rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(page) and hasClickAction())
            rule.onNode(hasText(page) and hasClickAction()).performClick()
            rule.onNodeWithText("Sync now").assertDoesNotExist() // only the root has it
            rule.onNodeWithContentDescription("Back").performClick()
            rule.onNodeWithText("Sync now").assertExists()
        }
        // Without the server there is nothing to set there.
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Medication and mind"))
        rule.onNodeWithText("Medication and mind").assertIsNotEnabled()
    }

    @Test fun appearanceChangesTheAppAtOnce() {
        val ctx = RuntimeEnvironment.getApplication()
        var page = Color.Unspecified
        show { page = AppTheme.colors.background; SettingsScreen({ true }, {}, "Today", "Appearance") {} }
        rule.onNodeWithText("Circa").performClick()
        rule.runOnIdle { assertEquals(CircaLight.surface, page); assertTrue(ctx.ownColors) }
        rule.onNodeWithText("Dark").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(CircaDark.surface, page) }
        val black = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch) and isEnabled() // Calm mode's waits for the server
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(black)
        rule.onNode(black).performClick()
        rule.runOnIdle { assertEquals(Color.Black, page) }
    }

    @Test fun firstPageFindsWhatTheOldNamesMeant() {
        assertEquals("Ring", firstPage("Ring", "Today", ringSet = false, serverSet = false))
        assertEquals("Server and data", firstPage("Ring", "Today", ringSet = true, serverSet = false))
        assertEquals("You", firstPage("You", "Today", ringSet = true, serverSet = true))
        assertEquals("Reports", firstPage(null, "Reports", ringSet = true, serverSet = true))
        assertEquals(null, firstPage(null, "Sleep", ringSet = true, serverSet = true))
    }
}
