package com.nsheremet.circa.ui

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.PixelCopy
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nsheremet.circa.Prefs.backdrop
import com.nsheremet.circa.Prefs.ownColors
import com.nsheremet.circa.Prefs.pureBlack
import com.nsheremet.circa.Prefs.themeMode
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The five backgrounds: readable in every theme, and moving only while somebody looks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackdropTest {
    @get:Rule val rule = createComposeRule()

    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val clock = mutableFloatStateOf(0f)
    private var clicks = 0

    private val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this) }

    @Before fun resumed() { owner.lifecycle.currentState = Lifecycle.State.RESUMED }

    private fun show(kind: BackdropKind) {
        ctx.backdrop = kind.key
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                AppTheme(dark = true) { Backdrop(clock) { Button({ clicks++ }) { Text("Tap") } } }
            }
        }
    }

    /** How far the clock runs in the next [ms]. */
    private fun runs(ms: Long): Float {
        val from = rule.runOnIdle { clock.floatValue }
        rule.mainClock.advanceTimeBy(ms)
        return rule.runOnIdle { clock.floatValue } - from
    }

    private fun assertStill() = assertEquals(0f, runs(2_000), 0f)
    private fun assertRuns() = assertEquals(2f, runs(2_000), 0.1f)

    @Test fun noneAndHorizonHaveNoLoop() {
        show(BackdropKind.None)
        assertStill()
        rule.runOnIdle { ctx.backdrop = BackdropKind.Horizon.key }
        assertStill()
        rule.runOnIdle { ctx.backdrop = BackdropKind.Tide.key } // a change shows, and moves, at once
        assertRuns()
    }

    @Test fun motionRecomposesNothing() {
        show(BackdropKind.Drift)
        assertRuns()
        fun changes() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }
        val before = rule.runOnIdle { changes() }
        assertRuns()
        assertEquals(before, rule.runOnIdle { changes() })
        // The count does see a recomposition.
        rule.runOnIdle { ctx.backdrop = BackdropKind.None.key }
        assertTrue(rule.runOnIdle { changes() } > before)
    }

    @Test fun stopsAfterHalfAMinuteAndATouchStartsIt() {
        show(BackdropKind.Drift)
        assertEquals(30f, runs(40_000), 0.2f)
        assertStill()
        rule.onNodeWithText("Tap").performClick()
        assertEquals(1, clicks) // the page got the touch too
        assertRuns()
    }

    @Test fun stopsBehindOtherApps() {
        show(BackdropKind.Contours)
        assertRuns()
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        assertStill()
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        assertRuns()
    }

    @Test fun stopsInBatterySaverAndWithoutAnimations() {
        show(BackdropKind.Drift)
        val power = shadowOf(ctx.getSystemService(PowerManager::class.java))
        assertRuns()
        power.setIsPowerSaveMode(true)
        runs(1_100) // seen within a second
        assertStill()
        rule.onNodeWithText("Tap").performClick()
        assertStill()
        power.setIsPowerSaveMode(false)
        rule.onNodeWithText("Tap").performClick()
        assertRuns()
        Settings.Global.putFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        runs(1_100)
        assertStill()
    }

    @Test @Config(sdk = [32]) fun auroraIsDriftBeforeAndroid13() = assertEquals(BackdropKind.Drift, BackdropKind.Aurora.drawn)

    @Test fun anUnknownNameIsTheDefault() = assertEquals(BackdropKind.Drift, BackdropKind.of("plasma"))

    @Test fun theSunCrossesThePage() {
        assertEquals(0f, sun(6f).x, 0.01f)
        assertEquals(0.5f, sun(12f).x, 0.01f)
        assertEquals(1f, sun(18f).x, 0.01f)
        assertTrue(sun(12f).y < sun(8f).y && sun(8f).y < sun(6f).y && sun(0f).y > 1.4f)
    }

    @Test fun appearanceMarksTheChosenOne() {
        rule.setContent { AppTheme(dark = false) { SettingsScreen({ true }, {}, "Appearance") {} } }
        rule.onNodeWithText("Drift").performScrollTo().assertIsSelected()
        rule.onNodeWithText("Aurora").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithText("Drift").assertIsNotSelected()
        rule.runOnIdle { assertEquals("aurora", ctx.backdrop) }
    }

    private fun contrast(a: Color, b: Color): Float {
        val (x, y) = (a.luminance() + 0.05f) to (b.luminance() + 0.05f)
        return maxOf(x, y) / minOf(x, y)
    }

    /** Drawn as on a phone: on a software canvas Compose cuts a layer that is scaled up to its own small size. */
    private fun picture(view: View): Bitmap {
        System.setProperty("robolectric.pixelCopyRenderMode", "hardware")
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnIdle { PixelCopy.request((view.context as Activity).window, bmp, { assertEquals(PixelCopy.SUCCESS, it) }, Handler(Looper.getMainLooper())) }
        rule.waitForIdle()
        return bmp
    }

    /** Every background in every theme and both colour sources: `primary` and `onSurfaceVariant` keep 4.5:1 on its strongest pixel, on the page and on a card. */
    @Test fun textOnThePageStaysReadable() {
        var kind by mutableStateOf(BackdropKind.None)
        lateinit var view: View
        lateinit var s: ColorScheme
        var card = Color.Unspecified
        rule.setContent {
            view = LocalView.current
            AppTheme(dark = false) { s = MaterialTheme.colorScheme; card = AppTheme.colors.cardFill; key(kind) { BackdropLayers(kind, Modifier.fillMaxSize()) { clock.floatValue } } }
        }
        val dir = File("build/backdrop").apply { mkdirs() }
        val table = StringBuilder()
        val bad = mutableListOf<String>()
        for (own in listOf(true, false)) for (theme in listOf("light", "dark", "black")) for (k in BackdropKind.entries) {
            rule.runOnIdle { ctx.ownColors = own; ctx.themeMode = if (theme == "light") "light" else "dark"; ctx.pureBlack = theme == "black"; kind = k }
            rule.runOnIdle { assertTrue(card.alpha < 1f) }
            var tint = 99f; var text = 99f; var cardTint = 99f; var cardText = 99f
            fun on(c: Color) {
                tint = minOf(tint, contrast(s.primary, c)); text = minOf(text, contrast(s.onSurfaceVariant, c))
                val pane = card.compositeOver(c)
                cardTint = minOf(cardTint, contrast(s.primary, pane)); cardText = minOf(cardText, contrast(s.onSurfaceVariant, pane))
            }
            if (k == BackdropKind.Aurora) rule.runOnIdle {
                // Robolectric composes it but leaves the shader blank; this is the most it can mix at any moment.
                val (one, two) = s.auroraLights
                on(one.compositeOver(s.surface)); on(two.compositeOver(s.surface)); on(two.compositeOver(one.compositeOver(s.surface)))
            } else for (t in listOf(0f, 9.5f, 18f)) {
                rule.runOnIdle { clock.floatValue = t }
                val bmp = picture(view)
                val px = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }.toHashSet()
                px.forEach { on(Color(it)) }
                if (k != BackdropKind.None) assertTrue("$k $theme drew nothing", px.size > 8)
                if (t == 9.5f) File(dir, "${k.key}-$theme-${if (own) "circa" else "wallpaper"}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            table.append("%-9s %-9s %-9s primary %.2f  onSurfaceVariant %.2f  on a card: primary %.2f  onSurfaceVariant %.2f\n".format(if (own) "circa" else "wallpaper", theme, k, tint, text, cardTint, cardText))
            if (minOf(tint, text, cardTint, cardText) < 4.5f) bad += "$k $theme own=$own: $tint, $text, on a card $cardTint, $cardText"
        }
        File(dir, "contrast.txt").writeText(table.toString())
        assertTrue("$bad", bad.isEmpty())
    }

    /** Glass over a red page, solid on None; and the gap round the dot of a usual band shows the page, not a ring in the card's colour. */
    @Test fun cardsAreGlassAndABandIsCutAtItsDot() {
        ctx.backdrop = BackdropKind.Drift.key
        lateinit var view: View
        lateinit var s: ColorScheme
        rule.setContent {
            view = LocalView.current
            AppTheme(dark = false) {
                s = MaterialTheme.colorScheme
                Column(Modifier.fillMaxSize().background(Color.Red)) {
                    InsetCard { Box(Modifier.height(100.dp)) }
                    Group { Box(Modifier.height(100.dp)) }
                    UsualBand(54.0, 52.0..56.0, Modifier.size(104.dp, 20.dp)) // the dot in the middle, on the thick part
                }
            }
        }
        fun at(bmp: Bitmap, x: Float, y: Float) = Color(bmp.getPixel((x * 2).toInt(), (y * 2).toInt())) // xhdpi: 2 px a dp
        fun near(a: Color, b: Color) = listOf(a.red - b.red, a.green - b.green, a.blue - b.blue).all { kotlin.math.abs(it) < 0.02f }
        var bmp = picture(view)
        listOf(50f, 150f).forEach { assertTrue(near(s.surfaceContainer.copy(alpha = 0.7f).compositeOver(Color.Red), at(bmp, 180f, it))) }
        assertTrue(near(s.outlineVariant, at(bmp, 180f, 0.5f)))
        assertTrue(near(s.primary, at(bmp, 52f, 210f)))
        assertTrue(near(Color.Red, at(bmp, 52f + 5.75f, 210f)))
        assertTrue(near(s.outline, at(bmp, 52f + 8.5f, 210f)))
        rule.runOnIdle { ctx.backdrop = BackdropKind.None.key }
        bmp = picture(view)
        listOf(0.5f, 50f, 100.5f, 150f).forEach { assertEquals(s.surfaceContainer, at(bmp, 180f, it)) }
    }
}
