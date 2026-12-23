package com.nsheremet.circa.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Prefs.lastSyncMs
import com.nsheremet.circa.Prefs.vmUrl
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlin.math.sin

/** The charts of Heart on invented data: pictures in captures/c4, their empty states, their spoken sentences and their sums. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = SHOT_PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeartChartsTest {
    @get:Rule val rule = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val zone = TimeZone.getDefault()
    private val day = LocalDate.now().minusDays(1)
    private val never = Double.MAX_VALUE // synced after everything

    @Before fun clockOf24Hours() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
        Settings.System.putString(ctx.contentResolver, Settings.System.TIME_12_24, "24")
    }

    @After fun zoneBack() = TimeZone.setDefault(zone)

    private fun LocalDate.at(hhmm: String) = atTime(LocalTime.parse(hhmm)).atZone(ZoneId.systemDefault()).toEpochSecond()
    private fun noon(hhmm: String) = LocalTime.parse(hhmm).let { (it.hour * 60 + it.minute + 720) % 1440 }

    /** A reading every five minutes: calm at night, a walk at 15:00, a workout at 18:00, the ring off from 13:20 to 14:10. */
    private fun readings(d: LocalDate, until: String = "24:00") = (0 until 288).filter { it !in 160..169 && it * 5 < until.take(2).toInt() * 60 + until.takeLast(2).toInt() }.map { i ->
        val m = i * 5
        val bpm = when {
            m < 410 || m >= 1410 -> 58 + 3 * sin(i / 9.0) + i % 3
            m in 900..935 -> 98 + 9 * sin(i / 2.0)
            m in 1080..1125 -> 128 + 19 * sin((m - 1080) / 15.0)
            else -> 76 + 7 * sin(i / 7.0) + i * 7 % 11
        }
        d.at("00:00") + m * 60 to bpm.roundToInt()
    }

    private fun hr(points: List<Pair<Long, Int>>, breaths: String = "") = """{"points":[${points.joinToString { """{"t":${it.first},"bpm":${it.second}}""" }}],"breaths":[$breaths]}"""

    private fun session(from: Long) = """{"start":$from,"end":${from + 300},"rounds":6,"hr_start":76,"hr_end":68,"stress_before":61,"stress_after":44,"feel_before":3,"feel_after":4,
        "points":[${(0..60).filter { it !in 30..36 }.joinToString { """{"t":${from + it * 5},"bpm":${if (it == 0) 76 else if (it == 60) 68 else (75 - it * 0.13 + 3 * sin(it / 2.0)).roundToInt()}}""" }}]}"""

    private fun today(d: LocalDate, down: String, bed: String, up: String, workouts: String = "") =
        """{"inputs":{"wind_down":${noon(down)},"bed_start":${noon(bed)},"bed_end":${noon(up)}},"workouts":[$workouts]}"""

    private fun moves(d: LocalDate) = """{"start":${d.at("15:00")},"end":${d.at("15:38")},"kind":"walk"},{"start":${d.at("18:00")},"end":${d.at("18:48")},"kind":"workout"}"""

    private fun page(
        d: LocalDate = day, hr: String = hr(readings(d), session(d.at("21:30"))), own: String = today(d, "22:40", "23:20", "06:50", moves(d)),
        next: String? = today(d, "22:50", "23:30", "07:00"), journal: String = """{"entries":[{"kind":"medication","date":"$d","value":"08:10"}]}""", synced: Double = never,
    ) = HeartPage(d, listOf(hr, own, next, null, null, null, journal).map { it?.let(Json::parseToJsonElement) }, synced)

    // ---- Heart rate through the day ----

    @Test fun dayPicture() = page().let { p -> rule.shot("c4", "heart-day") { HeartDay(p) } }
    @Test fun dayPictureLargeFont() = page().let { p -> rule.shot("c4", "heart-day-font-1.3", 1.3f) { HeartDay(p) } }
    @Test fun dayPictureTouched() = page().let { p ->
        rule.shot("c4", "heart-day-touched", act = { onNodeWithContentDescription("Heart rate through", substring = true).performTouchInput { click(Offset(width * 0.65f, height * 0.5f)) } }) { HeartDay(p) }
    }

    @Test fun dayPictureUnsynced() = page(hr = hr(readings(day, "17:00")), synced = day.at("17:00").toDouble()).let { p -> rule.shot("c4", "heart-day-not-synced") { HeartDay(p) } }

    @Test fun dayPictureTwelveHours() {
        Settings.System.putString(ctx.contentResolver, Settings.System.TIME_12_24, "12")
        val p = page(hr = hr(readings(day) + (day.at("16:00") to 214)))
        rule.shot("c4", "heart-day-12h-outlier") { HeartDay(p) }
    }

    @Test fun dayPictureOneValue() = page(hr = hr(listOf(day.at("10:05") to 64)), own = "{}", next = null, journal = "{}").let { p -> rule.shot("c4", "heart-day-one-value") { HeartDay(p) } }

    private fun describe(content: @Composable () -> Unit) {
        rule.setContent { AppTheme(false) { content() } }
        rule.waitForIdle()
    }

    @Test fun dayIsSpokenAndRead() {
        val p = page()
        describe { HeartDay(p) }
        rule.onNodeWithContentDescription("Heart rate through the day, lowest 55 bpm at ", substring = true).assertExists()
        rule.onNodeWithContentDescription("highest 147 bpm at 18:25 during a workout", substring = true).assertExists()
        val far = never
        assertTrue(p.read(30, far), p.read(30, far).matches(Regex("15:00–15:30, \\d+–\\d+ bpm, walk")))
        assertEquals("13:30–14:00, ring off, dose active", p.read(27, far))
        assertTrue(p.read(4, far), p.read(4, far).endsWith(" bpm, asleep"))
        assertTrue(p.read(43, far), p.read(43, far).endsWith("breathing"))
    }

    @Test fun dayWithoutReadingsSaysWhy() {
        val none = hr(emptyList())
        val pages = listOf(page(LocalDate.now(), none), page(hr = none), page(hr = none, synced = day.at("09:00").toDouble()))
        describe { pages.forEach { HeartDay(it) } }
        listOf("No readings yet", "No readings: the ring was off this day.", "Not synced yet").forEach { rule.onNodeWithText(it).assertExists() }
    }

    @Test fun halfHoursOfTheDay() {
        val p = page()
        assertEquals(48, p.count)
        assertEquals(null, p.halves[27]) // 13:30, ring off: missing, not zero
        assertTrue(p.halves[4]!!.asleep)
        assertTrue(!p.halves[20]!!.asleep)
        assertEquals(listOf("13:15" to "14:10"), p.off.map { clock(it.from) to clock(it.until) })
        // A day of 25 hours has 50 half hours, and 06:00 is not a quarter of it.
        val long = LocalDate.of(2026, 10, 25)
        val l = page(long, hr(listOf(long.at("23:45") to 61)), "{}", null, "{}")
        assertEquals(50, l.count)
        assertEquals(61, l.halves[49]!!.low)
        assertEquals(7f / 25, l.x(long.at("06:00").toDouble()), 0.0001f)
    }

    @Test fun offIsKnownOnlyUpToTheLastSync() {
        val some = hr(readings(day, "17:00"))
        fun off(synced: Double) = page(hr = some, next = null, synced = synced).off.map { clock(it.from) to clock(it.until) }
        assertEquals(listOf("13:15" to "14:10", "16:55" to "00:00"), off(never))
        assertEquals(listOf("13:15" to "14:10", "16:55" to "20:00"), off(day.at("20:00").toDouble()))
        assertEquals(listOf("13:15" to "14:10"), off(0.0))
        val p = page(hr = some, next = null, synced = day.at("20:00").toDouble())
        assertEquals("20:30–21:00, not synced yet", p.read(41, never))
        assertEquals("20:30–21:00, still ahead", p.read(41, day.at("20:10").toDouble()))
    }

    // ---- Last 30 days ----

    private fun month(base: Double, end: Long = 0) = Trend(LocalDate.now().minusDays(29 + end), List(30) { it.toDouble() to base + listOf(0, 2, -1, 3, 1, -2, 1)[it % 7] }, listOf(29.0 to base))

    @Test fun monthPicture() = rule.shot("c4", "month-rows") {
        MonthRow("Resting heart rate", month(55.0), false, "bpm", "rhr")
        MonthRow("Heart rate variability", month(44.0, end = 3), false, "ms", "hrv")
    }

    @Test fun monthRowsAreSpoken() {
        describe {
            MonthRow("Resting heart rate", month(55.0), false, "bpm", "rhr")
            MonthRow("HRV", month(44.0, end = 1), false, "ms", "hrv")
            MonthRow("No values", null, false, "ms", "hrv")
        }
        rule.onNodeWithContentDescription("Resting heart rate, 57 bpm, in your usual, 54 to 57, 2 bpm above your baseline of 55").assertExists()
        rule.onNode(hasContentDescription("HRV · Yesterday, ", substring = true)).assertExists()
        rule.onNodeWithText("Not enough data yet", substring = true).assertExists()
    }

    // ---- Blood pressure ----

    private fun cuff(vararg r: Triple<Long, Int, Int>) = r.map { Triple(LocalDate.now().minusDays(it.first), it.second, it.third) }
    private val five = cuff(Triple(26, 128, 82), Triple(19, 124, 80), Triple(12, 131, 84), Triple(10, 119, 77), Triple(1, 122, 78))

    @Test fun pressurePicture() = rule.shot("c4", "blood-pressure") { BloodPressureCard(five) {} }
    @Test fun pressurePictureLargeFont() = rule.shot("c4", "blood-pressure-font-1.3", 1.3f) { BloodPressureCard(five) {} }
    @Test fun pressurePictureOfTwo() = rule.shot("c4", "blood-pressure-two") { BloodPressureCard(five.takeLast(2)) {} }
    @Test fun pressurePictureEmpty() = rule.shot("c4", "blood-pressure-empty") { BloodPressureCard(emptyList()) {} }

    @Test fun pressureIsSpoken() {
        val d = LocalDate.of(2026, 12, 22)
        val two = listOf(Triple(d.minusDays(7), 128, 82), Triple(d, 122, 78))
        assertEquals("Blood pressure, 122 over 78 on 22 December, 128 over 82 on 15 December before it", bpSpoken(two))
        assertEquals("Blood pressure, 122 over 78 on 22 December", bpSpoken(two.takeLast(1)))
        describe { BloodPressureCard(five) {} }
        rule.onNodeWithText("Blood pressure").performClick()
        rule.onNodeWithText("5 days with a reading in the last 30: 119–131 over 77–84.").assertExists()
        rule.onNodeWithContentDescription(bpSpoken(five)).performTouchInput { click(Offset(width * 0.98f, height * 0.6f)) }
        assertEquals("Yesterday, 122/78 mmHg", rule.onNodeWithContentDescription(bpSpoken(five)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
    }

    // ---- Breathing ----

    private fun breath(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    @Test fun breathPicture() = rule.shot("c4", "breathing", act = {
        if (onAllNodes(hasContentDescription("Heart rate while", substring = true)).fetchSemanticsNodes().isEmpty()) onNodeWithText("6 rounds", substring = true).performClick()
    }) { BreathingCard(listOf(breath(session(day.at("21:30"))))) }

    @Test fun breathIsSpokenAndEmptyWithoutPulse() {
        describe {
            BreathingCard(listOf(breath(session(day.at("21:30")))))
            BreathingCard(listOf(breath("""{"start":${day.at("22:30")},"end":${day.at("22:31")},"rounds":1,"points":[]}""")))
        }
        rule.onNodeWithText("No heart rate").assertExists()
        rule.onNodeWithText("6 rounds", substring = true).performClick()
        rule.onNodeWithContentDescription("Heart rate while breathing, 76 at the start, 68 at the end, over 5:00 minutes").assertExists()
    }

    // ---- The whole screen ----

    @Test @Config(qualifiers = "en-w412dp-h1900dp-420dpi") fun screenPicture() {
        val trend = { base: Int -> """{"points":[${(29 downTo 0).joinToString { """{"date":"${LocalDate.now().minusDays(it.toLong())}","value":${base + it % 5},"baseline":${base + 2}}""" }}]}""" }
        val server = TinyServer { _, path ->
            when {
                path == "/hr?date=$day" -> hr(readings(day), session(day.at("21:30")))
                path == "/today?date=$day" -> today(day, "22:40", "23:20", "06:50", moves(day))
                path.startsWith("/today") -> today(day, "22:50", "23:30", "07:00")
                "metric=rhr" in path -> trend(54)
                "metric=hrv" in path -> trend(42)
                path.startsWith("/trends") -> trend(80)
                path.startsWith("/journal") -> """{"entries":[${(five.reversed().map { """{"kind":"bp","date":"${it.first}","value":"${it.second}/${it.third}"}""" } + """{"kind":"medication","date":"$day","value":"08:10"}""").joinToString()}]}"""
                else -> "{}"
            }
        }
        Api.clearCache(ctx)
        ctx.vmUrl = server.url
        ctx.lastSyncMs = System.currentTimeMillis()
        rule.shot("c4", "screen", act = {
            waitUntil(15_000) { onAllNodes(hasContentDescription("Resting heart rate, ", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        }) { HeartScreen(true, day, {}) {} }
        server.close()
    }
}
