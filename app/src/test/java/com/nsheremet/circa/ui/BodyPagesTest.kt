package com.nsheremet.circa.ui

import android.content.ContentValues
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Prefs.lastSyncMs
import com.nsheremet.circa.Prefs.vmUrl
import com.nsheremet.circa.SampleStore
import kotlinx.serialization.json.Json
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
import java.net.InetAddress
import java.net.ServerSocket
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Heart, Stress and Mind on invented answers of a small server on this machine. A path without an answer is a 404. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w412dp-h2600dp")
class BodyPagesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val zone = TimeZone.getDefault()
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val answers = ConcurrentHashMap<String, String>()
    private val asked = CopyOnWriteArrayList<String>()

    /** Runs before a request ("GET /mind?days=90") is answered; false drops the connection without a reply. */
    @Volatile private var before: (String) -> Boolean = { true }

    private val long = LocalDate.of(2026, 10, 25) // 25 hours in London

    @Before fun start() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        Api.clearCache(ctx)
        Api.unreachable.value = false
        ctx.vmUrl = "http://127.0.0.1:${server.localPort}"
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        s.use {
                            val lines = s.getInputStream().bufferedReader()
                            val request = lines.readLine().substringBeforeLast(' ')
                            while (lines.readLine().isNotEmpty()) Unit
                            asked += request
                            if (!before(request)) return@use
                            val body = answers[request.substringAfter(' ')].takeIf { request.startsWith("GET ") }
                            val bytes = body.orEmpty().toByteArray()
                            s.getOutputStream().write("HTTP/1.1 ${if (body == null) "404 Not Found" else "200 OK"}\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray() + bytes)
                        }
                    }
                }
            }
        }
    }

    @After fun stop() {
        server.close()
        TimeZone.setDefault(zone)
    }

    private fun midnightOf(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    private fun show(content: @Composable () -> Unit) = rule.setContent { AppTheme(dark = false) { content() } }
    private fun count(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
    private fun await(text: String) = rule.waitUntil(15_000) { count(text) > 0 }
    private fun spoken(text: String) = rule.waitUntil(15_000) { rule.onAllNodes(hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun stressDay(d: LocalDate, points: List<Pair<Long, Int>>) {
        answers["/today?date=$d"] = """{"stress":{"restored":4,"relaxed":3,"engaged":2,"stressed":1}}"""
        listOf(d, d.plusDays(1)).forEach { answers["/sleep?date=$it"] = """{"session":null,"naps":[]}""" }
        answers["/stress?date=$d"] = """{"points":[${points.joinToString { """{"t":${it.first},"v":${it.second}}""" }}]}"""
    }

    private fun heartDay(d: LocalDate, vararg points: Pair<Long, Int>) {
        answers["/hr?date=$d"] = """{"points":[${points.joinToString { """{"t":${it.first},"bpm":${it.second}}""" }}]}"""
    }

    @Test fun stressLeavesOutTheNextMidnight() {
        val d = LocalDate.now().minusDays(2)
        val t0 = midnightOf(d)
        stressDay(d, listOf(t0 + 36_000 to 40, t0 + 84_600 to 60, midnightOf(d.plusDays(1)) to 90))
        show { StressScreen(true, d, {}) {} }
        spoken("highest 60 of 100 at 11:30 PM")
    }

    @Test fun stressShowsTheLastHourOfALongDay() {
        val t0 = midnightOf(long)
        stressDay(long, listOf(t0 + 36_000 to 40, t0 + 49 * 1800 to 80, midnightOf(long.plusDays(1)) to 90))
        show { StressScreen(true, long, {}) {} }
        spoken("highest 80 of 100 at 11:30 PM")
    }

    @Test fun theStressChartTakesAnySlot() {
        val d = LocalDate.of(2026, 11, 27)
        fun day(vararg slots: Pair<Int, Double>) = StressDay(d, slots.map { midnight(d) + it.first * 1800 to it.second }, emptyList(), emptyList(), Double.MAX_VALUE)
        show {
            DayZones(d, day(2 to 10.0, 48 to 90.0, 49 to 95.0), emptyList())
            DayZones(d, day(48 to 90.0), emptyList())
        }
        rule.onNodeWithContentDescription("highest 10 of 100 at 1:00 AM", substring = true).assertExists()
        assertEquals(1, count("No readings on this day."))
    }

    @Test fun heartLeavesOutTheNextMidnight() {
        val d = LocalDate.now().minusDays(2)
        val end = midnightOf(d.plusDays(1))
        heartDay(d, end - 600 to 61, end - 300 to 62, end to 99)
        show { HeartScreen(true, d, {}) {} }
        await("Last, 11:55 PM")
        assertEquals(0, count("99"))
    }

    @Test fun heartCountsALongDayFromItsOwnMidnightAndNoon() {
        val end = midnightOf(long.plusDays(1))
        heartDay(long, end - 600 to 61, end - 300 to 62)
        answers["/today?date=${long.plusDays(1)}"] = """{"inputs":{"wind_down":600,"bed_start":660}}""" // 10 and 11 PM on the clock
        show { HeartScreen(true, long, {}) {} }
        spoken("Heart rate through the day")
        rule.onNodeWithText("Through the day").performClick()
        await("Settling 10:00 PM · asleep 11:00 PM")
    }

    @Test fun anAnswerForTheDayBeforeDoesNotLandOnTheNewOne() {
        val a = LocalDate.now().minusDays(3)
        val b = a.plusDays(1)
        heartDay(a, midnightOf(a) + 36_000 to 71)
        heartDay(b, midnightOf(b) + 36_000 to 82)
        var date by mutableStateOf(a)
        show { HeartScreen(true, date, { date = it }) {} }
        spoken("lowest 71 bpm")
        rule.waitForIdle()
        val held = CountDownLatch(1)
        val answered = CountDownLatch(1)
        before = { if (it == "GET /hr?date=$a") { held.await(15, TimeUnit.SECONDS); answered.countDown() }; true }
        asked.clear()
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performTouchInput { swipeDown(startY = centerY) }
        rule.waitUntil(15_000) { "GET /hr?date=$a" in asked }
        date = b
        spoken("lowest 82 bpm")
        held.countDown()
        answered.await(15, TimeUnit.SECONDS)
        Thread.sleep(300) // the old answer has come by then
        rule.waitForIdle()
        rule.onNodeWithContentDescription("lowest 82 bpm", substring = true).assertExists()
        rule.onNodeWithContentDescription("lowest 71 bpm", substring = true).assertDoesNotExist()
    }

    @Test fun aFailedJournalIsNotAnEmptyOne() {
        val d = LocalDate.now().minusDays(1)
        heartDay(d, midnightOf(d) + 36_000 to 71)
        answers["/trends?metric=hrv&days=30"] = """{"points":[]}"""
        show { HeartScreen(true, d, {}) {} }
        spoken("lowest 71 bpm")
        await("Last 30 days")
        assertEquals(0, count("Blood pressure"))
        assertEquals(1, count("Could not load. Pull down to try again.")) // resting heart rate failed, HRV is empty
        assertEquals(1, count("Not enough data yet"))
    }

    /** Thirty nights up to today, at 55 and 57 bpm in turn, today at 57; [without] has no value. */
    private fun restingNights(without: LocalDate? = null) {
        val days = (29 downTo 0).map { LocalDate.now().minusDays(it.toLong()) to if (it % 2 == 0) 57 else 55 }
        answers["/trends?metric=rhr&days=105"] = """{"points":[${days.joinToString { (d, v) -> """{"date":"$d","value":${v.takeIf { d != without }},"baseline":55}""" }}]}"""
        answers["/trends?metric=hrv&days=30"] = """{"points":[]}"""
    }
    private fun restingRows() = rule.onAllNodes(hasContentDescription("Resting", substring = true))

    @Test fun theRestingHeartRateIsOnThePageOnceAndLeadsToItsTrend() {
        val yesterday = LocalDate.now().minusDays(1)
        listOf(yesterday, LocalDate.now()).forEach { heartDay(it, midnightOf(it) to 71) }
        restingNights()
        val opened = mutableListOf<String>()
        var date by mutableStateOf(LocalDate.now())
        show { CompositionLocalProvider(LocalOpenTrend provides { opened += it }) { HeartScreen(true, date, { date = it }) {} } }
        spoken("Resting heart rate, 57 bpm, in your usual, 55 to 57, 2 bpm above your baseline of 55")
        await("Last 30 days")
        assertEquals(0, count("Resting heart rate")) // it is only said
        restingRows().assertCountEquals(1).onFirst().performClick()
        assertEquals(listOf("rhr"), opened)
        date = yesterday
        spoken("Resting heart rate, 55 bpm")
        restingRows().assertCountEquals(1).onFirst().assertContentDescriptionEquals("Resting heart rate, 55 bpm, in your usual, 55 to 57").performClick()
        assertEquals(listOf("rhr", "rhr"), opened)
    }

    @Test fun theRestingHeartRateIsInTheMonthWhenTheHeroHasNone() {
        val noValue = LocalDate.now().minusDays(1)
        val noReadings = LocalDate.now().minusDays(2)
        heartDay(noValue, midnightOf(noValue) to 71)
        heartDay(noReadings)
        restingNights(without = noValue)
        var date by mutableStateOf(noValue)
        show { HeartScreen(true, date, { date = it }) {} }
        spoken("lowest 71 bpm")
        spoken("Resting heart rate, 57 bpm")
        restingRows().assertCountEquals(1)
        date = noReadings
        await("Not synced yet")
        spoken("Resting heart rate, 57 bpm")
        restingRows().assertCountEquals(1)
    }

    @Test fun heartSaysThatItCouldNotLoad() {
        show { HeartScreen(true, LocalDate.now(), {}) {} }
        await("Could not load this page")
        rule.onNodeWithText("Measure now").assertExists() // needs the ring only
    }

    @Test fun stressSaysThatItCouldNotLoad() {
        show { StressScreen(true, LocalDate.now(), {}) {} }
        await("Could not load this page")
    }

    @Test fun mindSaysThatItCouldNotLoad() {
        show { MindScreen(true) {} }
        await("Could not load this page")
        assertEquals(0, count("Nothing here yet"))
    }

    @Test fun aResultRemovedWithALostReplyIsGoneOnThePhoneToo() {
        val ts = System.currentTimeMillis() / 1000 - 86_400
        val db = SampleStore.get(ApplicationProvider.getApplicationContext()).writableDatabase
        listOf("phq9_total", "phq9_item9").forEach { n ->
            db.insert("samples", null, ContentValues().apply { put("name", n); put("ts", ts * 1000); put("value", 9.0); put("sent", 1) })
        }
        answers["/settings"] = """{"phq":"1"}"""
        answers["/mind?days=90"] = """{"days":[],"phq":[{"ts":$ts.0,"total":9}]}"""
        before = { r -> (!r.startsWith("DELETE")).also { if (!it) answers["/mind?days=90"] = """{"days":[],"phq":[]}""" } }
        show { MindScreen(true) {} }
        await("9 of 27")
        rule.onNode(hasContentDescription("More for", substring = true)).performClick()
        rule.onNodeWithText("Remove").performClick()
        rule.waitUntil(5_000) { count("Remove this result?") > 0 }
        rule.onNode(hasText("Remove")).performClick()
        rule.waitUntil(15_000) { count("9 of 27") == 0 }
        assertTrue(asked.any { it.startsWith("DELETE /mind/phq") })
        db.rawQuery("SELECT COUNT(*) FROM samples WHERE name LIKE 'phq9%'", null).use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
    }

    @Test fun oldMedicationIsCountedOverTheLast90Days() {
        val med = Json.parseToJsonElement("""{"status":"ok","n_with":60,"n_without":30,"all":[{"metric":"rhr","with":60,"without":58,"delta":2}]}""").jsonObject
        var started by mutableStateOf(LocalDate.now().minusDays(100))
        show { MedicationCard(med, started.toString(), emptyList()) }
        rule.onNodeWithText("With and without a dose").performClick()
        await("60 days with a dose, 30 without, in the last 90 days.")
        started = LocalDate.now().minusDays(80)
        await("60 days with a dose, 30 without, since ")
    }

    @Test fun theHeaderNamesTheSyncOnlyWhenItIsOld() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val day = LocalDate.of(2026, 3, 11)
        fun ms(date: LocalDate, h: Int, m: Int) = date.atTime(h, m).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val noon = ms(day, 12, 0)
        fun header(sync: Long, now: Long = noon) = bodySubtitle(ctx.also { it.lastSyncMs = sync }, day, now)
        val date = header(0) // never synced
        assertEquals(false, "synced" in date)
        assertEquals(date, header(ms(day, 11, 10)))
        assertEquals("$date · synced ${clock(ms(day, 10, 50) / 1000.0)}", header(ms(day, 10, 50)))
        assertEquals("$date · synced 9 Mar", header(ms(day.minusDays(2), 23, 0)))
        // Shortly after midnight an evening sync is one of the day before.
        assertEquals("$date · synced 10 Mar", header(ms(day.minusDays(1), 22, 50), ms(day, 0, 5)))
        assertEquals(date, header(ms(day.minusDays(1), 23, 50), ms(day, 0, 5)))
    }
}
