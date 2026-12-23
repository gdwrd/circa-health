package com.nsheremet.circa.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sin

class DayTapeTest {
    @Test fun settlesOnTheHalfHour() {
        assertEquals(600f, settle(611f, null))
        assertEquals(630f, settle(616f, null))
        assertEquals(1410f, settle(1500f, null)) // yesterday ends at 23:30
        assertEquals(0f, settle(-40f, null))
    }

    @Test fun settlesOnNowWithinFifteenMinutes() {
        assertEquals(700.5f, settle(690f, 700.5f))
        assertEquals(700.5f, settle(900f, 700.5f)) // never past now
        assertEquals(660f, settle(670f, 700.5f))
        assertEquals(700.5f, settle(settle(684f, 700.5f), 700.5f)) // 11:30 is within 15 minutes of now: resting there is resting on now
        assertEquals(690f, settle(690f, 705f))
    }

    @Test fun partOfDay() {
        assertEquals("night", partOfDay(300))
        assertEquals("morning", partOfDay(360))
        assertEquals("midday", partOfDay(720))
        assertEquals("afternoon", partOfDay(1000))
        assertEquals("evening", partOfDay(1200))
        assertEquals("late evening", partOfDay(1300))
    }

    @Test fun inTheLens() {
        assertEquals(true, inLens(585f, 600f, false))
        assertEquals(false, inLens(615f, 600f, false)) // each entry in one slot: 10:15 belongs to 10:30
        assertEquals(true, inLens(615f, 630f, false))
        assertEquals(true, inLens(675f, 700f, true)) // at now: back to where the last half hour to rest on (11:00) ends
        assertEquals(false, inLens(674f, 700f, true))
        assertEquals(true, inLens(691f, 705f, true)) // and always the last 15 minutes
        assertEquals(false, inLens(689f, 705f, true))
    }

    @Test fun closeNotchesStandApartInOrder() {
        assertEquals(listOf(100f, 104f, 108f), notchXs(listOf(100f, 100.2f, 100.4f), 4f, 288f)) // a minute apart
        val hour = notchXs(List(20) { 276f + it * 0.6f }, 4f, 288f) // twenty in the last hour: pushed back, never past the end
        assertEquals(288f, hour.last())
        hour.zipWithNext().forEach { (a, b) -> assertEquals(4f, b - a, 0.01f) }
        assertEquals(listOf(0f, 5f, 10f), notchXs(listOf(9f, 9f, 9f), 8f, 10f)) // no room for the step: it shrinks
        assertEquals(emptyList<Float>(), notchXs(emptyList(), 4f, 288f))
    }

    @Test fun labelsOfNeighboursTakeTheirOwnLevel() {
        assertEquals(listOf(2, 1, 0, 0), labelLevels(listOf(0f, 4f, 50f, 200f), List(4) { 60f }, 5))
        assertEquals(listOf(null, 1, 0), labelLevels(listOf(0f, 4f, 8f), List(3) { 60f }, 2))
    }

    @Test fun ringOffIsAHoleWhileAwake() {
        val hr = (0L..36_000L step 300).filter { it !in 3_601..7_199 && it !in 20_001..23_999 }
        assertEquals(listOf(19_800L to 24_000L), ringOff(hr, listOf(0L to 10_000L), 0, 36_300))
        assertEquals(listOf(5_000L to 7_200L), ringOff(hr.filter { it < 15_000 }, listOf(0L to 5_000L), 0, 14_700))
        assertEquals(listOf(36_000L to 40_000L), ringOff(hr.filter { it > 25_000 }, listOf(0L to 27_000L), 0, 40_000))
        assertEquals(emptyList<Pair<Long, Long>>(), ringOff(emptyList(), emptyList(), 0, 36_000)) // nothing read is not "ring off"
    }

    @Test fun partButtons() {
        assertEquals(540f, partTarget(0, null))
        assertEquals(1320f, partTarget(4, null))
        assertNull(partTarget(3, 700f)) // evening has not begun at 11:40
        assertEquals(540f, partTarget(0, 700f))
        assertEquals(750f, partTarget(1, 765f)) // midday under way, 13:00 still ahead: the last half hour not after now
        assertEquals(700f, partTarget(4, 700f))
        assertEquals(2, partOn(900f, false, true))
        assertNull(partOn(1300f, false, true)) // late evening on today: only Now lights the last button
        assertEquals(4, partOn(1300f, false, false))
        assertEquals(4, partOn(1300f, true, true))
    }
}

/** The Fill-in sheet's content with fixed entries and no network; the Today card and the sheet saved as PNGs for a look. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h1700dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DayFillTest {
    @get:Rule val rule = createComposeRule()

    private val today = LocalDate.now()
    private fun at(date: LocalDate, min: Int) = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + min * 60_000L

    private fun body(date: LocalDate, until: Int): DayBody {
        val mid = date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        val hr = (0 until until step 5).map { m -> mid + m * 60L to if (m < 430) 54 + 2 * sin(m / 23.0) else 70 + 6 * sin(m / 41.0) + if (m in 1090..1135) 50.0 else 0.0 }
        return DayBody(listOf(mid to mid + 430 * 60L), mid + 430 * 60L, hr, listOf(Triple(mid + 520 * 60L, mid + 545 * 60L, "Walk")))
    }

    private fun show(dark: Boolean = false, content: @Composable () -> Unit): View {
        lateinit var view: View
        rule.setContent {
            view = LocalView.current
            AppTheme(dark = dark) {
                Column(
                    Modifier.background(AppTheme.colors.background).verticalScroll(rememberScrollState()).padding(AppSpace.l),
                    verticalArrangement = Arrangement.spacedBy(AppSpace.m),
                ) { content() }
            }
        }
        return view
    }

    @Composable private fun fill(
        date: LocalDate, isToday: Boolean, entries: List<DayEntry>, body: DayBody?,
        onAdd: (String, Int?, Long) -> Unit = { _, _, _ -> }, onRemove: (DayEntry) -> Unit = {},
    ) = DayFill(date, isToday, entries, body, listOf("Headache", "", ""), emptySet(), onAdd, onRemove, { _, _ -> })

    @Test fun todayOpensAtNowAndAChipShowsWhenItWasLogged() {
        val now = System.currentTimeMillis()
        show { fill(today, true, listOf(DayEntry(now - 5 * 60_000, "moment_coffee"), DayEntry(now - 3 * 3_600_000, "moment_meal")), null) }
        rule.onNodeWithTag("lens").assertTextContains("Now")
        rule.onNodeWithText("Coffee").assertIsSelected().assertTextContains(clock((now - 5 * 60_000) / 1000.0))
        rule.onNodeWithText("Meal").assertIsSelected().assertTextContains(clock((now - 3 * 3_600_000) / 1000.0))
        rule.onNodeWithText("Snack").assertIsNotSelected()
        // The lens says the time to the eye; a screen reader hears it with the two titles.
        rule.onNodeWithText("right now", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("I felt, right now").assertExists()
        rule.onNodeWithContentDescription("I had, right now").assertExists()
    }

    @Test fun aChipRemovesOnlyTheEntryInTheLens() {
        val y = today.minusDays(1)
        val es = mutableStateListOf(DayEntry(at(y, 540), "moment_coffee"), DayEntry(at(y, 930), "moment_coffee"))
        show { fill(y, false, es, null, { m, v, t -> es += DayEntry(t, m, v) }, { es -= it }) }
        fun minutes() = es.map { ((it.ts - at(y, 0)) / 60_000).toInt() }.sorted()
        rule.onNodeWithText("Coffee").assertTextContains(clock(at(y, 930) / 1000.0)).performClick() // the lens is at 12:00: one more, there
        assertEquals(listOf(540, 720, 930), minutes())
        rule.onNodeWithText("Coffee").assertTextContains(clock(at(y, 720) / 1000.0)).performClick()
        assertEquals(listOf(540, 930), minutes())
        rule.onNodeWithText("Morning").performClick() // 09:00
        rule.onNodeWithText("Coffee").assertTextContains(clock(at(y, 540) / 1000.0)).performClick()
        assertEquals(listOf(930), minutes())
    }

    @Test fun theSliderWritesOnReleaseAndClears() {
        var v by mutableStateOf<Int?>(null)
        val picks = mutableListOf<Int>()
        show { StopSlider("Energy", "flat to wired", v) { picks += it; v = if (it == v) null else it } }
        val slider = rule.onNodeWithContentDescription("Energy, flat to wired")
        slider.assert(hasStateDescription("Not set")).performTouchInput { click() } // the middle stop, where the unset handle rests
        slider.assert(hasStateDescription("3 of 5")).performTouchInput { down(center); moveTo(centerRight) }
        assertEquals(listOf(3), picks) // nothing is written while the finger is down
        slider.performTouchInput { up() }
        slider.assert(hasStateDescription("5 of 5")).performTouchInput { click(centerRight) } // the same stop again changes nothing
        assertEquals(listOf(3, 5), picks)
        rule.onNodeWithContentDescription("Clear Energy").performClick()
        slider.assert(hasStateDescription("Not set"))
    }

    @Test fun aSwitchGoesOnlyWhereItsChipLogsTheSame() {
        val rest = listOf("sick", "travel", "stress", "workout", "late_meal")
        assertEquals(rest, asked(emptyList(), emptySet()))
        assertEquals(rest + "alcohol", asked(emptyList(), setOf("alcohol"))) // its chip is hidden in Settings
        assertEquals(rest, asked(listOf(Entry(1, "", "alcohol", null, "auto")), emptySet())) // made from the chip's entry
        assertEquals(rest + "caffeine_late", asked(listOf(Entry(1, "", "caffeine_late", null, null)), emptySet())) // made by hand: can be taken back
    }

    @Test fun partButtonMovesTheLens() {
        show { fill(today.minusDays(1), false, emptyList(), null) }
        rule.onNodeWithTag("lens").assertTextContains("midday") // no wake known: 12:00
        rule.onNodeWithText("Morning").performClick()
        rule.onNodeWithTag("lens").assertTextContains("morning")
    }

    // Saved for a look, not compared: <java.io.tmpdir>/circa-my-day.png and circa-my-day-today.png (outside the build folder)
    @Test fun render() = save("circa-my-day.png", today.minusDays(1), false)
    @Test fun renderTodayDark() = save("circa-my-day-today.png", today, true)

    private fun save(name: String, y: LocalDate, isToday: Boolean) {
        val es = listOf(
            DayEntry(at(y, 480), "dose", id = 1), DayEntry(at(y, 480), "moment_coffee"), DayEntry(at(y, 510), "moment_meal"),
            DayEntry(at(y, 570), "mood_energy", 4), DayEntry(at(y, 570), "mood_valence", 4), DayEntry(at(y, 570), "moment_focused"),
            DayEntry(at(y, 780), "moment_meal"), DayEntry(at(y, 930), "moment_coffee"), DayEntry(at(y, 930), "moment_anxious"), DayEntry(at(y, 931), "mood_energy", 2),
        )
        val until = if (isToday) ((System.currentTimeMillis() - at(y, 0)) / 60_000).toInt() else 1440
        val view = show(dark = isToday) {
            fill(y, isToday, es, body(y, until))
        }
        if (!isToday) { rule.onNodeWithText("Morning").performClick(); rule.onNodeWithText("Afternoon").performClick() }
        val out = File(System.getProperty("java.io.tmpdir"), name)
        // captureToImage waits for a frame Robolectric never draws; draw the view into a bitmap instead
        val bmp = rule.runOnIdle { Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
