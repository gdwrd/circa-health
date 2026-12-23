package com.nsheremet.circa.ui

import android.Manifest
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Prefs.goalsPushed
import com.nsheremet.circa.Prefs.sleepNeedHours
import com.nsheremet.circa.Prefs.stepGoal
import com.nsheremet.circa.Prefs.vmUrl
import com.nsheremet.circa.SampleStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** What the user types or taps in Settings against a tiny local server that can be slow, refuse or fail. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2900dp")
class SettingsSaveTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    @Volatile private var held = JsonObject(Json.parseToJsonElement("""{"step_goal":8000.0,"sleep_need_min":450.0,"medication_started":"2026-01-01",
        "medication_time":"08:00","medication_window_h":8,"medication_doses":[{"from":"2026-01-01","mg":10.0},{"from":"2026-02-01","mg":20.0},{"from":"2026-03-01","mg":30.0}],
        "medication_name":"","muted":"","mark_1":"Migraine","mark_2":"","mark_3":""}""").jsonObject)
    private val patches = CopyOnWriteArrayList<JsonObject>()
    @Volatile private var getStatus = 200 // 0: the connection closes without an answer
    @Volatile private var patchStatus = 200
    @Volatile private var getGate = CountDownLatch(0)
    @Volatile private var patchGate = CountDownLatch(0)

    private fun held(key: String) = held.getValue(key).jsonPrimitive.content

    @Before fun serve() {
        // Statics that outlive a test: the closed database, and a lock whose holder ended with its activity.
        SampleStore::class.java.getDeclaredField("i").run { isAccessible = true; set(null, null) }
        Class.forName("com.nsheremet.circa.ui.SettingsScreenKt").getDeclaredField("saves").run { isAccessible = true; (get(null) as Mutex).run { if (isLocked) unlock() } }
        ctx.vmUrl = "http://127.0.0.1:${server.localPort}"
        ctx.stepGoal = 8000
        ctx.sleepNeedHours = 7.5f
        ctx.goalsPushed = true
        shadowOf(ctx as android.app.Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        thread(isDaemon = true) {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { socket.use {
                    val input = it.getInputStream().bufferedReader()
                    val method = input.readLine().substringBefore(' ')
                    val length = generateSequence { input.readLine() }.takeWhile { h -> h.isNotEmpty() }.toList()
                        .firstOrNull { h -> h.startsWith("Content-Length:", true) }?.substringAfter(':')?.trim()?.toInt() ?: 0
                    val sent = String(CharArray(length) { input.read().toChar() })
                    val status = if (method == "PATCH") {
                        val status = patchStatus
                        patches += Json.parseToJsonElement(sent).jsonObject
                        patchGate.await()
                        if (status == 200) held = JsonObject(held + Json.parseToJsonElement(sent).jsonObject)
                        status
                    } else { getGate.await(); getStatus }
                    val body = held.toString()
                    if (status != 0) it.getOutputStream().write("HTTP/1.1 $status X\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray())
                } } }
            }
        }
    }

    @After fun stop() { getGate.countDown(); patchGate.countDown(); server.close() }

    private fun show(page: String) = rule.setContent { AppTheme(dark = false) { SettingsScreen({ true }, {}, page) {} } }
    private fun until(what: () -> Boolean) = rule.waitUntil(20_000) { shadowOf(Looper.getMainLooper()).idle(); what() }
    private fun shown(description: String) = rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
    private fun type(field: String, text: String) { rule.onNodeWithContentDescription(field).performTextReplacement(text); rule.waitForIdle() }
    private fun pause() { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(900)); rule.waitForIdle() }

    @Test fun aGoalTypedWhileTheServerIsDownIsNotReplacedByTheCachedOne() {
        runBlocking { Api.settings(ctx) } // the cached answer with 8000
        getStatus = 0; patchStatus = 0; getGate = CountDownLatch(1)
        show("You")
        type("Step goal", "12000")
        pause()
        assertEquals(12000, ctx.stepGoal)
        assertFalse(ctx.goalsPushed)
        getGate.countDown()
        until { shown("Birth year") }
        assertEquals(12000, ctx.stepGoal)
        rule.onNodeWithContentDescription("Step goal").assertTextContains("12000")
        until { ShadowToast.getTextOfLatestToast() == "Could not save to the server" }
        assertFalse(ctx.goalsPushed)
    }

    @Test fun aLoadLeavesTheGoalThatIsBeingTyped() {
        getGate = CountDownLatch(1)
        show("You")
        type("Step goal", "12000")
        getGate.countDown()
        until { shown("Birth year") }
        rule.onNodeWithContentDescription("Step goal").assertTextContains("12000")
        pause()
        until { held("step_goal") == "12000" && ctx.goalsPushed }
        assertEquals(12000, ctx.stepGoal)
    }

    @Test fun aSavedSleepNeedCarriesTheStepGoalThatFailed() {
        show("You")
        until { shown("Birth year") }
        patchStatus = 500
        type("Step goal", "12000")
        pause()
        until { patches.size == 1 && ShadowToast.getTextOfLatestToast() != null }
        assertFalse(ctx.goalsPushed)
        patchStatus = 200
        type("Sleep need (h)", "8")
        pause()
        until { ctx.goalsPushed }
        assertEquals("12000", held("step_goal"))
        assertEquals("480", held("sleep_need_min"))
    }

    @Test fun twoQuickDoseChangesBothStay() {
        patchGate = CountDownLatch(1)
        show("Medication and mind")
        until { shown("Delete") }
        listOf(0, 1).forEach { i ->
            rule.onAllNodesWithContentDescription("Delete")[i].performClick()
            rule.onNodeWithText("Delete").performClick()
            until { patches.isNotEmpty() }
        }
        patchGate.countDown()
        until { patches.size == 2 && rule.onAllNodesWithContentDescription("Delete").fetchSemanticsNodes().size == 1 }
        assertEquals(listOf(30.0), Api.doseSteps(held).map { it.mg })
        // Offline, the next page starts from that list and not from the one read first.
        server.close()
        assertEquals(listOf(30.0), Api.doseSteps(runBlocking { Api.settings(ctx) }).map { it.mg })
    }

    @Test fun renamingAThingNeverSendsAnEmptyName() {
        show("Today and logging")
        until { shown("Thing 1") }
        type("Thing 1", "")
        pause()
        type("Thing 1", "Crash")
        pause()
        until { held("mark_1") == "Crash" }
        assertEquals(listOf("Crash"), patches.map { it.getValue("mark_1").jsonPrimitive.content })
    }

    @Test fun aThingLeftEmptyIsCleared() {
        show("Today and logging")
        until { shown("Thing 1") }
        type("Thing 1", "")
        pause()
        assertTrue(patches.isEmpty())
        rule.onNodeWithContentDescription("Back").performClick()
        until { held("mark_1") == "" }
    }

    @Test fun twoQuickNotificationSwitchesBothStay() {
        patchGate = CountDownLatch(1)
        show("Notifications")
        until { rule.onAllNodesWithText("Morning sleep").fetchSemanticsNodes().isNotEmpty() }
        listOf("Morning sleep", "Journal check-in").forEach {
            rule.onNode(hasText(it) and hasClickAction()).performClick()
            until { patches.isNotEmpty() }
        }
        patchGate.countDown()
        until { patches.size == 2 && held("muted") == patches[1].getValue("muted").jsonPrimitive.content }
        assertEquals("morning,checkin", held("muted"))
    }

    @Test fun aRefusedTokenIsNotAnUnreachableServer() {
        getStatus = 401
        show("Server and data")
        until { rule.onAllNodesWithText("The server refused the token").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aServerErrorIsNamed() {
        getStatus = 500
        show("Server and data")
        until { rule.onAllNodesWithText("Server error").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aFailingProbeIsNotRemembered() = runBlocking {
        getStatus = 500
        assertFalse(Api.hasBackend(ctx))
        getStatus = 200
        assertTrue(Api.hasBackend(ctx))
        getStatus = 404 // an answer about the address: remembered
        assertTrue(Api.hasBackend(ctx))
    }
}
