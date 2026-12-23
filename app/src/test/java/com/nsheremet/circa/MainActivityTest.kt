package com.nsheremet.circa

import android.app.UiModeManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.nsheremet.circa.Prefs.ownColors
import com.nsheremet.circa.Prefs.pureBlack
import com.nsheremet.circa.Prefs.themeMode
import com.nsheremet.circa.ui.CircaDark
import com.nsheremet.circa.ui.CircaLight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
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

    /** The window behind the page has the page's colour, also after a change in Appearance, and the system is told the theme for the next start. */
    @Test fun theWindowFollowsTheAppsTheme() {
        val ctx = RuntimeEnvironment.getApplication()
        SampleStore::class.java.getDeclaredField("i").run { isAccessible = true; set(null, null) }
        ctx.ownColors = true
        ctx.themeMode = "dark"
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        fun page() = (activity.window.decorView.background as ColorDrawable).color
        val night = shadowOf(activity.getSystemService(UiModeManager::class.java))
        rule.runOnIdle { assertEquals(CircaDark.surface.toArgb(), page()); assertEquals(UiModeManager.MODE_NIGHT_YES, night.applicationNightMode) }
        rule.runOnIdle { ctx.pureBlack = true }
        rule.runOnIdle { assertEquals(android.graphics.Color.BLACK, page()); ctx.themeMode = "light" }
        rule.runOnIdle { assertEquals(CircaLight.surface.toArgb(), page()); assertEquals(UiModeManager.MODE_NIGHT_NO, night.applicationNightMode); ctx.themeMode = "system" }
        rule.runOnIdle { assertEquals(UiModeManager.MODE_NIGHT_AUTO, night.applicationNightMode) }
    }
}
