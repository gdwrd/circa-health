package com.nsheremet.circa

import android.content.res.Configuration
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "port-notnight")
class MainActivityTest {
    @get:Rule val rule = createEmptyComposeRule()

    /** Turning the phone at dusk: the activity stays, remembered state with it, and the composition sees the new configuration. */
    @Test fun rememberedStateSurvivesRotationAndNight() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        activity.setContent {
            var round by remember { mutableIntStateOf(1) }
            val land = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
            BasicText("round $round land $land dark ${isSystemInDarkTheme()}", Modifier.clickable { round++ })
        }
        rule.onNodeWithText("round 1 land false dark false").performClick()
        rule.onNodeWithText("round 2 land false dark false").assertExists()
        controller.configurationChange(Configuration(activity.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_LANDSCAPE
            uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or Configuration.UI_MODE_NIGHT_YES
        })
        assertSame(activity, controller.get())
        rule.onNodeWithText("round 2 land true dark true").assertExists()
    }
}
