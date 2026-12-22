package com.nsheremet.circa.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import com.nsheremet.circa.Prefs.ownColors
import com.nsheremet.circa.Prefs.themeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The three theme settings (theme, own colours, pure black) choose the scheme they name. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeChoiceTest {
    @get:Rule val rule = createComposeRule()

    private val wallLight = lightColorScheme()
    private val wallDark = darkColorScheme()

    private fun choose(systemDark: Boolean, theme: String = "system", own: Boolean = false, black: Boolean = false): ColorScheme =
        chooseScheme(systemDark, theme, own, black) { if (it) wallDark else wallLight }

    @Test fun themeWinsOverTheSystem() {
        for (systemDark in listOf(false, true)) {
            assertSame(if (systemDark) wallDark else wallLight, choose(systemDark))
            assertSame(wallLight, choose(systemDark, "light"))
            assertSame(wallDark, choose(systemDark, "dark"))
        }
    }

    @Test fun ownColoursGiveCircasPalette() {
        assertSame(CircaLight, choose(false, own = true))
        assertSame(CircaDark, choose(true, own = true))
        assertSame(CircaDark, choose(false, "dark", own = true))
    }

    @Test fun pureBlackChangesOnlyTheDarkPage() {
        for (own in listOf(false, true)) {
            val s = choose(true, own = own, black = true)
            assertEquals(Color.Black, s.surface)
            assertEquals(Color.Black, s.background)
            assertNotEquals(Color.Black, s.surfaceContainerLow)
            assertEquals(choose(true, own = own).surfaceContainer, s.surfaceContainer)
            assertSame(choose(false, own = own), choose(false, own = own, black = true))
        }
        assertSame(wallLight, choose(true, "light", black = true))
    }

    @Test fun aChangedSettingShowsAtOnce() {
        val ctx = RuntimeEnvironment.getApplication()
        var page = Color.Unspecified
        rule.setContent { AppTheme(dark = false) { page = AppTheme.colors.background } }
        rule.runOnIdle { ctx.ownColors = true }
        rule.runOnIdle { assertEquals(CircaLight.surface, page); ctx.themeMode = "dark" }
        rule.runOnIdle { assertEquals(CircaDark.surface, page) }
    }
}
