package com.nsheremet.circa.ui

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.core.app.ApplicationProvider
import com.nsheremet.circa.Prefs.vmUrl
import com.nsheremet.circa.SampleStore
import kotlinx.coroutines.launch
import org.robolectric.Shadows.shadowOf
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** The backend on a local port: [answer] gets "METHOD /path" and the body, and gives the JSON, or null for an error. [asked] keeps every request that is not a GET. */
internal class MethodServer(private val answer: (String, String) -> String?) : AutoCloseable {
    val asked = CopyOnWriteArrayList<Pair<String, String>>()
    private val socket = ServerSocket(0)

    init {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.vmUrl = "http://127.0.0.1:${socket.localPort}"
        freshStore()
        thread(isDaemon = true) { while (true) { val s = runCatching { socket.accept() }.getOrNull() ?: break; thread(isDaemon = true) { runCatching { s.use(::serve) } } } }
    }

    private fun serve(s: Socket) {
        val input = s.getInputStream()
        fun line(): String { val b = StringBuilder(); while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) return b.toString().trim(); b.append(c.toChar()) } }
        val (method, path) = line().split(' ')
        var length = 0
        while (true) { val h = line(); if (h.isEmpty()) break; if (h.startsWith("Content-Length:", true)) length = h.substringAfter(':').trim().toInt() }
        val body = String(input.readNBytes(length))
        if (method != "GET") asked += "$method $path" to body
        val out = answer("$method $path", body)
        val bytes = (out ?: "").toByteArray()
        s.getOutputStream().apply { write("HTTP/1.1 ${if (out == null) "500 No" else "200 OK"}\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(bytes); flush() }
    }

    override fun close() = socket.close()
}

/** Waits until every queued write is through: the queue is one per process, and a write left in it would hold the next test's. */
internal fun ComposeTestRule.drainWrites() = writeScope.launch { inOrder {} }.let { job -> waitFor { job.isCompleted } }

/** [waitUntil] that also lets the main looper run, where the queued writes live. The limit is for a loaded PC: the first test of a class took 48 s there, 6 s at rest. */
internal fun ComposeTestRule.waitFor(what: () -> Boolean) = waitUntil(60_000) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20); what() }

/** The store is one per process, and Robolectric takes its database away after every test. */
internal fun freshStore() = SampleStore::class.java.getDeclaredField("i").apply { isAccessible = true }.set(null, null)

/** Every sample of [name] on the phone: time to value. */
internal fun stored(name: String): Map<Long, Double> = SampleStore.get(ApplicationProvider.getApplicationContext()).readableDatabase
    .rawQuery("SELECT ts, value FROM samples WHERE name = ? ORDER BY ts", arrayOf(name)).use { q -> buildMap { while (q.moveToNext()) put(q.getLong(0), q.getDouble(1)) } }
