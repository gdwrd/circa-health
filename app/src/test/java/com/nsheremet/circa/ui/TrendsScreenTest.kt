package com.nsheremet.circa.ui

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Prefs.vmUrl
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Trends, Charts on invented answers of the backend, read from the client's own cache; no network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w412dp-h915dp")
class TrendsScreenTest {
    @get:Rule val rule = createComposeRule()

    private val today = LocalDate.now()
    private val opened = mutableListOf<Boolean>()

    private fun answer(path: String, json: String) {
        val name = MessageDigest.getInstance("SHA-1").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
        File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "api").apply { mkdirs() }.resolve(name).writeText(json)
    }

    private fun show(metric: String? = null, month: Boolean = false, scored: Int = 7) {
        ApplicationProvider.getApplicationContext<Context>().vmUrl = "http://127.0.0.1:1" // refused at once, so the cache answers
        val base = mapOf(
            "sleep" to 80.0, "readiness" to 76.0, "activity" to 66.0, "rhr" to 54.0, "hrv" to 52.0, "sleep_min" to 430.0, "steps" to 7000.0,
            "temp" to 35.1, "cardio_load" to 40.0, "fitness" to 44.0, "restorative_min" to 95.0, "breath_min" to 6.0,
        )
        base.forEach { (k, v) ->
            listOf(30, 90, 365).forEach { n ->
                answer("/trends?metric=$k&days=$n", """{"points":[${(0 until n).joinToString { i ->
                    val value = if (i % 30 == 14) "null" else "${v * (1 + ((i * 7 % 11) - 5) / 60.0)}"
                    """{"date":"${today.minusDays(n - 1L - i)}","value":$value,"baseline":$v}"""
                }}]}""")
                answer("/journal?days=$n", """{"entries":[${listOf(3 to "alcohol", 12 to "alcohol", 24 to "alcohol", 5 to "late_meal", 6 to "late_meal", 6 to "late_meal")
                    .joinToString { (ago, kind) -> """{"date":"${today.minusDays(ago.toLong())}","kind":"$kind"}""" }}]}""")
            }
        }
        answer("/week", """{"start":"${today.minusDays(6)}","end":"$today","days":[],"scored_days":$scored,"means":{"sleep":80.4,"readiness":76,"activity":66},
            "previous":{"means":{"sleep":78,"readiness":77,"activity":66}},"best_night":{"date":"${today.minusDays(2)}"},"worst_night":{"date":"${today.minusDays(4)}"},"steps_total":48560}""")
        answer("/month?month=${YearMonth.now()}", """{"scored_days":22,"means":{"sleep":78,"readiness":74,"activity":69},"previous":{"means":{"sleep":76,"readiness":74,"activity":71}},
            "best_week":{"start":"${today.minusDays(14)}","end":"${today.minusDays(8)}","readiness":77},"steps_total":152600,"sleep_avg_min":425,"restorative_avg_min":95,
            "workouts":{"count":9,"minutes":460,"load":120,"by_kind":{"ride":1,"walk":8}},"effects":[{"kind":"alcohol","metric":"sleep_score","delta":-6,"n_with":9}]}""")
        rule.setContent {
            AppTheme(dark = false) { CompositionLocalProvider(LocalOpenReports provides { opened += it }) { TrendsScreen(true, month, openMetric = metric) {} } }
        }
        // The list builds only what is on the screen: the explorer's rows are there once the door has scrolled to them.
        rule.waitUntil(20_000) { listOf(if (metric == null) "Read the week" else "Compare with").all { rule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() } }
        rule.waitForIdle()
    }

    @Test fun aMetricFromAnotherTabIsChosenAndScrolledTo() {
        show("steps")
        rule.waitUntil(10_000) { runCatching { rule.onNodeWithText("30 D").assertIsDisplayed() }.isSuccess }
        rule.onNodeWithText("Explore").assertIsDisplayed()
        rule.onNodeWithText("30 D").assertIsDisplayed().assertIsSelected()
        val few = rule.onNodeWithText("Too few days to compare yet: Late meal (2 days with, 26 without).") // two entries on one day are one day
        few.assertDoesNotExist()
        rule.onNode(hasText("Steps") and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Closed")).performScrollTo().performClick()
        few.assertExists()
        rule.onNodeWithText("Your usual · ", substring = true).assertExists() // the range that the rows of the week only say
        rule.onNodeWithText("your baseline of 7,000.", substring = true).assertExists()
        rule.onNodeWithText("with a value", substring = true).assertDoesNotExist() // the count stands by the average
        rule.onNodeWithContentDescription("Steps, average", substring = true).assertExists()
    }

    @Test fun theWeekComesFirstAndOpensItsReport() {
        show()
        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription("Resting heart rate, 5", substring = true).fetchSemanticsNodes().isNotEmpty() } // the rows come last
        rule.onNodeWithText("30 D").assertIsNotDisplayed()
        rule.onNodeWithContentDescription("Resting heart rate, 5", substring = true).assertIsDisplayed()
        listOf("Sleep, about", "Readiness, about", "Activity, about").forEach { rule.onNodeWithContentDescription(it, substring = true).assert(hasContentDescription("the week before", substring = true)) }
        rule.onNodeWithText("Read the week").performScrollTo().performClick()
        assertEquals(listOf(true), opened)
    }

    @Test fun aWeekWithoutThreeScoredDaysIsLearning() {
        show(scored = 2)
        rule.onNodeWithText("Learning your week · 2 of 3 days").assertExists()
        rule.onNodeWithText("Best night", substring = true).assertDoesNotExist()
    }

    @Test fun theMonthOpensInPlace() {
        show(month = true)
        rule.waitUntil(20_000) { runCatching { rule.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasText("What held up")) }.isSuccess }
        rule.onNodeWithContentDescription("Previous month").assertExists()
        rule.onNodeWithText("Alcohol: sleep score −6 over 9 nights").assertExists()
        val head = rule.onNodeWithText("averages · vs ", substring = true).performScrollTo()
        fun top(description: String) = rule.onNodeWithContentDescription(description, substring = true, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        assertTrue(top("Sleep, about 78") < top("Previous month")) // the rings stay with their title
        head.performClick()
        rule.onNodeWithContentDescription("Previous month").assertDoesNotExist()
    }

    @Test fun figures() {
        assertEquals("7 h 10", hoursText(7.2))
        assertEquals("7 h 00", hoursText(6.98))
        assertNull(change(Json.parseToJsonElement("""{"means":{"sleep":80},"previous":{"means":{"sleep":null}}}""").jsonObject, "sleep"))
        val w = Json.parseToJsonElement("""{"means":{"sleep":80.4,"readiness":76,"activity":66},"previous":{"means":{"sleep":78,"readiness":77,"activity":66}}}""").jsonObject
        assertEquals(listOf("up 2", "down 1", "the same"), listOf("sleep", "readiness", "activity").map { change(w, it) })
    }
}

/** A tiny local server: [reply] gets "GET /week" and gives the body, or null for an error; it may wait, as every request has its own thread. */
internal class FakeServer(private val reply: (String) -> String?) {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    init {
        ApplicationProvider.getApplicationContext<Context>().vmUrl = "http://127.0.0.1:${socket.localPort}"
        thread(isDaemon = true) {
            while (true) {
                val s = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { s.use(::answer) } }
            }
        }
    }

    private fun answer(s: Socket) {
        val input = s.getInputStream().bufferedReader()
        val line = input.readLine() ?: return
        val length = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.toList()
            .firstOrNull { it.startsWith("Content-Length:", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
        repeat(length) { input.read() }
        val body = reply(line.substringBeforeLast(' '))
        s.getOutputStream().write("HTTP/1.1 ${if (body == null) "500 Error" else "200 OK"}\r\nContent-Length: ${body.orEmpty().toByteArray().size}\r\nConnection: close\r\n\r\n${body.orEmpty()}".toByteArray())
    }

    fun close() = socket.close()
}

/** How Trends loads: slow, failing and overtaken answers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-w412dp-h2900dp")
class TrendsLoadingTest {
    @get:Rule val rule = createComposeRule()

    private val today = LocalDate.now()
    private val gate = CountDownLatch(1)
    private val asked = CopyOnWriteArrayList<String>()
    private var server: FakeServer? = null

    /** [special] answers first; its null means the usual answer, "" an error. */
    private fun show(month: Boolean = false, special: (String) -> String?) {
        server = FakeServer { line ->
            asked += line
            val body = special(line) ?: when {
                "/trends" in line -> trend(50)
                "/week" in line -> """{"start":"${today.minusDays(6)}","scored_days":7,"means":{},"previous":{}}"""
                "/month" in line -> """{"scored_days":22,"means":{"sleep":78,"readiness":74,"activity":69}}"""
                else -> """{"entries":[]}"""
            }
            body.ifEmpty { null }
        }
        rule.setContent { AppTheme(dark = false) { TrendsScreen(true, month) {} } }
        appears("Sleep score, average about 50")
    }

    private fun trend(v: Int) = """{"points":[${(29 downTo 0).joinToString { """{"date":"${today.minusDays(it.toLong())}","value":$v}""" }}]}"""
    private fun has(description: String) = rule.onAllNodesWithContentDescription(description, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun appears(description: String) = rule.waitUntil(20_000) { has(description) }
    private fun says(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    private fun pick(chip: String) { // the chips are a row of their own that scrolls sideways
        rule.onAllNodes(hasScrollToNodeAction())[1].performScrollToNode(hasText(chip))
        rule.onNodeWithText(chip).performClick()
    }
    private fun asked(part: String, times: Int = 1) = rule.waitUntil(20_000) { asked.count { part in it } >= times }

    @After fun stop() { gate.countDown(); server?.close() }

    @Test fun aMonthShowsOnlyItsOwnFiguresAndKeepsItsPicker() {
        val now = YearMonth.now()
        show(month = true) { if ("/month" in it && "$now" !in it) { gate.await(); "" } else null }
        appears("Sleep, about 78")
        rule.onNodeWithContentDescription("Previous month").performClick()
        asked("month=${now.minusMonths(1)}")
        rule.waitForIdle()
        assertFalse(has("Sleep, about 78"))
        gate.countDown()
        says("Could not load this month. Pull down to try again.")
        rule.onNodeWithContentDescription("Next month").performClick()
        appears("Sleep, about 78")
    }

    @Test fun anAnswerThatIsLateIsNotDrawnAsTheNextMetric() {
        show { line -> if ("cardio_load" in line) { if (asked.count { "cardio_load" in it } > 1) gate.await(); trend(33) } else null }
        pick("Load")
        appears("Cardio load, average 33")
        rule.onAllNodes(hasScrollToNodeAction())[0].performTouchInput { swipeDown(startY = 600f, endY = 1500f) }
        asked("cardio_load", 2)
        pick("Mindful minutes")
        appears("Mindful minutes, average 50")
        gate.countDown()
        repeat(10) { Thread.sleep(50); rule.waitForIdle(); assertFalse(has("Mindful minutes, average 33")) }
        appears("Mindful minutes, average 50")
    }

    @Test fun aMetricOnItsWayIsNotCalledEmpty() {
        val first = CountDownLatch(1)
        show { line -> if ("cardio_load" in line) { first.await(); null } else if ("breath_min" in line) { gate.await(); null } else null }
        pick("Load")
        asked("cardio_load")
        pick("Mindful minutes")
        rule.waitForIdle()
        first.countDown()
        repeat(10) { Thread.sleep(50); rule.waitForIdle(); rule.onNodeWithText("Not enough data yet").assertDoesNotExist() }
        gate.countDown()
        appears("Mindful minutes, average 50")
    }

    @Test fun aFailedMetricSaysSoAndAnEmptyOneIsEmpty() {
        show { if ("cardio_load" in it) "" else if ("breath_min" in it) """{"points":[]}""" else null }
        pick("Load")
        says("Could not load this metric. Pull down to try again.")
        pick("Mindful minutes")
        says("Not enough data yet")
    }

    /** The client writes what it knows of the server from its own threads, so also in the middle of a measure of the list. */
    @Test fun theServerLineMayComeAndGoWhileTheListIsMeasured() {
        val list = LazyListState()
        rule.setContent { AppTheme(dark = false) { LargeTitleScaffold("Trends", listState = list) { loading(); repeat(3) { item { Text("Card") } } } } }
        rule.waitForIdle()
        val client = thread { var i = 0; while (!Thread.interrupted()) { i++; Api.stale.value = if (i % 2 == 0) null else 1L; Api.unreachable.value = i % 3 == 0 } }
        try {
            rule.runOnUiThread { repeat(3000) { runBlocking { list.scrollToItem(it % 5) } } }
        } finally {
            client.interrupt(); client.join()
            Api.stale.value = null; Api.unreachable.value = false
        }
    }

    @Test fun theServerLineLeavesATextFieldItsFocusAndText() {
        rule.setContent {
            AppTheme(dark = false) { LargeTitleScaffold("Settings") { item { Text("Card") }; item { var typed by remember { mutableStateOf("") }; TextField(typed, { typed = it }, Modifier.testTag("field")) } } }
        }
        val field = rule.onNodeWithTag("field")
        field.performClick().performTextInput("http://ring")
        try {
            listOf(true, false).forEach { down ->
                rule.runOnIdle { Api.unreachable.value = down }
                rule.onNodeWithText("Server", substring = true).run { if (down) assertIsDisplayed() else assertDoesNotExist() }
                field.assertIsFocused().assertTextContains("http://ring")
            }
        } finally { Api.unreachable.value = false }
    }

    /** Everything that changes the page at once: the server fails and comes back, the week and the temperature come and go, the metric and range change and the door opens during loads. */
    @Test fun thePageMayChangeWhileItIsShownAndScrolled() {
        val round = AtomicInteger()
        var metric by mutableStateOf<String?>(null)
        server = FakeServer { line ->
            val n = round.get()
            Thread.sleep((asked.size % 5) * 7L)
            asked += line
            when {
                n % 3 == 1 -> null
                "metric=temp" in line && n % 2 == 0 -> """{"points":[]}"""
                "/trends" in line -> trend(50)
                "/week" in line -> if (n % 4 == 2) "{}" else """{"start":"${today.minusDays(6)}","scored_days":7,"means":{},"previous":{}}"""
                "/month" in line -> """{"scored_days":22,"means":{"sleep":78,"readiness":74,"activity":69}}"""
                else -> """{"entries":[]}"""
            }
        }
        rule.setContent { AppTheme(dark = false) { TrendsScreen(true, false, openMetric = metric, onMetricOpened = { metric = null }) {} } }
        val page = rule.onAllNodes(hasScrollToNodeAction())[0]
        repeat(12) { n ->
            round.set(n)
            page.performTouchInput { swipeDown(startY = 10f, endY = height * 0.9f) } // to the top, or a refresh
            rule.onAllNodesWithText(listOf("90 D", "1 Y", "30 D")[n % 3]).run { if (fetchSemanticsNodes().isNotEmpty()) get(0).performClick() }
            metric = listOf("hrv", "steps", "temp", "activity")[n % 4]
            page.performTouchInput { swipeUp() }
            Thread.sleep(n * 5L)
        }
        round.set(3)
        metric = "steps"
        rule.waitUntil(20_000) { metric == null }
        page.performTouchInput { swipeDown(startY = 10f, endY = height * 0.9f) }
        appears("Steps, average 50")
    }

    @Test fun aThingLoggedInTheDayStandsOnTheNightAfterIt() {
        val d = LocalDate.of(2026, 12, 20)
        assertEquals(d.plusDays(1), tagDay(d, "alcohol", "hrv"))
        assertEquals(d, tagDay(d, "alcohol", "steps"))
        assertEquals(d, tagDay(d, "sick", "hrv"))
    }
}
