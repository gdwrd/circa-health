package com.nsheremet.circa

import android.content.Context
import com.nsheremet.circa.Prefs.apiToken
import com.nsheremet.circa.Prefs.rings
import com.nsheremet.circa.Prefs.setTapeState
import com.nsheremet.circa.Prefs.tapeState
import com.nsheremet.circa.Prefs.vmUrl
import com.nsheremet.circa.RingProtocol.Command
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.TimeZone

// A ring on our own main firmware: reads its log ("tape") to files and posts them (docs/newfw/PROTOCOL.md, sections 6 and 7).

/**
 * What the phone keeps per ring. [ring]: a random id for the server, never the Bluetooth address. [tape] counts this ring's tapes on this
 * phone. [read] = P: all below is on this phone's disk or posted. [acked] = A: safe to acknowledge, null = nothing yet.
 * [oldest]: the ring's oldest position at the last HELLO. [unconfirmed]: installed here and not confirmed healthy yet.
 */
data class TapeState(
    val ring: String, val tape: Int = 0, val boot: Long = 0, val read: Long = 0, val acked: Long? = null, val oldest: Long = 0,
    val unconfirmed: Boolean = false,
)

/** Raw tape bytes from position [start] on, not posted yet: `<tape>-<start>.bin`. */
class TapePiece(val tape: Int, val start: Long, val file: File)

fun tapePieces(dir: File): List<TapePiece> = dir.listFiles().orEmpty().mapNotNull { f ->
    Regex("(\\d+)-(\\d+)\\.bin").matchEntire(f.name)?.destructured?.let { (tape, start) -> TapePiece(tape.toInt(), start.toLong(), f) }
}.sortedWith(compareBy({ it.tape }, { it.start }))

/** Writes downloaded bytes at their positions: on in the piece that reaches there, a new piece after a gap. */
class TapeWriter(private val dir: File, private val tape: Int) : Closeable {
    private var out: RandomAccessFile? = null
    private var end = -1L

    fun write(position: Long, data: ByteArray) {
        if (position != end) {
            close()
            dir.mkdirs()
            val piece = tapePieces(dir).lastOrNull { it.tape == tape && position in it.start..it.start + it.file.length() }
            val at = position - (piece?.start ?: position)
            // bytes past `position` are from a run that was killed before it saved P: the ring sends them again
            out = RandomAccessFile(piece?.file ?: File(dir, "$tape-$position.bin"), "rw").apply { setLength(at); seek(at) }
        }
        out!!.write(data)
        end = position + data.size
    }

    override fun close() {
        out?.use { it.fd.sync() }
        out = null
        end = -1
    }
}

/** What the server says to a piece it will never take (HTTP 400). */
const val TAPE_REFUSED = -1L
private const val TAPE_BODY = 14 * 4096 // the server's limit for one post

/**
 * Posts every piece in [dir], oldest first, and deletes what the server holds. [send] returns the server's `end`, [TAPE_REFUSED], or null
 * when it did not get through: then the rest waits. Returns [state] with the new A, and whether nothing is left waiting.
 */
fun postPieces(dir: File, state: TapeState, send: (Long, ByteArray) -> Long?): Pair<TapeState, Boolean> {
    var s = state
    for (p in tapePieces(dir)) {
        val data = p.file.readBytes()
        var at = 0
        var refused = false
        while (at < data.size && !refused) {
            val part = data.copyOfRange(at, minOf(data.size, at + TAPE_BODY))
            val end = send(p.start + at, part) ?: return s to false
            if (end == TAPE_REFUSED) refused = true
            else {
                at += part.size
                // an `end` under the ring's oldest position is a hole that can never be filled: it must not hold A back
                if (p.tape == s.tape) s = s.copy(acked = if (end < s.oldest) p.start + at else minOf(end, s.read))
            }
        }
        // a refused piece is kept, out of the way of the ones after it
        if (refused) p.file.renameTo(File(dir, "${p.file.name}.${System.currentTimeMillis()}.refused")) else p.file.delete()
    }
    return s to true
}

/** The phone's side of the protocol on one open link: [rx] gets every notification, [write] sends one command. */
class MainRing(private val rx: ReceiveChannel<ByteArray>, private val log: (String) -> Unit, private val write: suspend (ByteArray) -> Boolean) {
    private var tag = 0
    private fun nextTag(): Int { tag = (tag + 1) and 0xff; return tag }

    /** [status] is null when the ring speaks another protocol version: nothing was read then. */
    class Synced(val hello: Map<String, Long>, val status: Map<String, Long>?, val bytes: Long)

    /** One command and its reply; null when none came. The write's own result does not matter: the reply may come before it. */
    suspend fun ask(command: Command, vararg fields: Pair<String, Long>, tries: Int = 2): RingProtocol.Message? {
        repeat(tries) {
            val tag = nextTag()
            write(RingProtocol.request(command, tag, mapOf(*fields)))
            withTimeoutOrNull(3_000) {
                var m: RingProtocol.Message?
                do m = RingProtocol.decode(rx.receive()) while (m == null || m.command != command || m.tag != tag)
                m
            }?.let { return it }
        }
        return null
    }

    suspend fun hello(): Map<String, Long> =
        ask(Command.HELLO)?.takeIf { it.status == 0 }?.fields ?: throw IOException("the ring did not answer HELLO")

    private suspend fun setTime(): Boolean {
        val now = System.currentTimeMillis()
        return ask(
            Command.TIME_SET, "utc" to now / 1000, "utc_ms" to now % 1000, "offset_min" to TimeZone.getDefault().getOffset(now) / 60_000L,
            tries = 1, // the ring pairs the time with the write's arrival: a second try needs a new time
        )?.status == 0
    }

    /** Reads the tape from [from] to the head; [onNext] gets the first position not stored yet, after every notification. */
    private suspend fun download(from: Long, onData: (Long, ByteArray) -> Unit, onNext: (Long) -> Unit) {
        var next = from
        var stuck = 0
        while (true) {
            var got = false
            val d = RingProtocol.Download(next, nextTag()) { at, data -> onData(at, data); got = true }
            write(d.request)
            while (!d.over) {
                val had = d.start
                d.feed(withTimeoutOrNull(if (had == null) 3_000 else 5_000) { rx.receive() } ?: break)
                val start = d.start
                if (had == null && start != null && start > next) log("Ring: ${start - next} bytes of its log were overwritten before they were read")
                next = d.next
                onNext(next)
            }
            if (d.complete) return
            if (d.over && d.start == null) throw IOException("the ring refused the log read (${RingProtocol.STATUS.getOrNull(d.status) ?: d.status})")
            stuck = if (got) 0 else stuck + 1
            if (stuck == 3) throw IOException("the log read stopped at $next")
        }
    }

    /** PROTOCOL.md section 7, hourly: the tape from P on goes to files in [dir], the new state to [save]; [postThenAck] comes next. */
    suspend fun sync(dir: File, before: TapeState, save: (TapeState) -> Unit): Synced {
        val h = hello()
        val unhealthy = h.getValue("bits") and 1L != 0L
        suspend fun confirm() = !unhealthy || ask(Command.CONFIRM_HEALTHY)?.status == 0
        if (h["protocol"] != RingProtocol.VERSION) {
            if (confirm()) save(before.copy(unconfirmed = false))
            return Synced(h, null, 0)
        }
        val boot = h.getValue("boot")
        val head = h.getValue("head")
        var s = before
        if (boot < s.boot || head < s.read) {
            log("Ring: its log starts anew")
            s = s.copy(tape = s.tape + 1, read = 0, acked = null)
        }
        s = s.copy(boot = boot, oldest = (head / 4096 - h.getValue("sectors")) * 4096)
        save(s)
        if (!setTime() && !setTime()) log("Ring: clock not set")
        s.acked?.let { ask(Command.LOG_ACK, "position" to it) }
        var bytes = 0L
        val writer = TapeWriter(dir, s.tape)
        try {
            download(s.read, { at, data -> writer.write(at, data); bytes += data.size }) { s = s.copy(read = it) }
        } finally {
            writer.close() // on disk first, then P
            save(s)
        }
        val status = ask(Command.STATUS)?.takeIf { it.status == 0 }?.fields
        if (confirm()) save(s.copy(unconfirmed = false)) else log("Ring: the build could not be confirmed")
        return Synced(h, status ?: emptyMap(), bytes)
    }

    /** Runs [post] on the open link, then acknowledges the A it moved ([acked] reads it). A link that is gone costs nothing: the next [sync] acknowledges. */
    suspend fun postThenAck(acked: () -> Long?, post: suspend () -> Boolean): Boolean {
        val before = acked()
        val done = post()
        val now = acked()
        if (now != null && now != before) try {
            if (ask(Command.LOG_ACK, "position" to now)?.status != 0) log("Ring: its log was not acknowledged, the next sync does it")
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            log("Ring: gone before its log was acknowledged, the next sync does it")
        }
        return done
    }
}

/** STATUS as the app's battery: on power counts as charging, as with the stock ring; null when STATUS was not read. */
fun mainBattery(status: Map<String, Long>): ColmiProtocol.BatteryStatus? {
    val charger = status["charger"] ?: return null
    return ColmiProtocol.BatteryStatus(level = if (charger and 4L != 0L) 100 else status.getValue("percent").toInt(), charging = charger and 1L != 0L)
}

fun mainState(status: Map<String, Long>): String? =
    status["state"]?.let { listOf("on the charger", "off the finger", "day", "sleep", "workout", "battery low").getOrNull(it.toInt()) ?: "state $it" }

/** The firmware text the app keeps for a ring on main, which has no version characteristic; the build is HELLO's. */
fun mainVersion(hello: Map<String, Long>) = "${MAIN_FW}_${hello["build"]}"

private val tapeLock = Mutex() // the sync and Ring lab must not write one ring's files at the same time

private fun tapeDir(ctx: Context, s: TapeState) = File(ctx.filesDir, "ringlog/${s.ring}")

/** Reads the tape of the ring on [conn], connected and on main, into files. */
suspend fun readTape(ctx: Context, address: String, conn: ColmiConnection, log: (String) -> Unit): MainRing.Synced = tapeLock.withLock {
    conn.requestHighPriority()
    conn.requestMtu(247)
    val s = ctx.tapeState(address)
    MainRing(conn.notifyMain, log, conn::writeMain).sync(tapeDir(ctx, s), s) { ctx.setTapeState(address, it) }
}

/** Posts the tape files of every known ring; true when none is left waiting. Does nothing for a ring that never ran our main. */
suspend fun postTapes(ctx: Context, log: (String) -> Unit): Boolean = tapeLock.withLock {
    var all = true
    for (r in ctx.rings) {
        val s = ctx.tapeState(r.address)
        val dir = tapeDir(ctx, s)
        val waiting = tapePieces(dir).sumOf { it.file.length() }
        if (waiting == 0L) continue
        val pusher = MetricsPusher(ctx.vmUrl, ctx.apiToken)
        val (after, done) = postPieces(dir, s) { start, data ->
            pusher.pushTape(s.ring, start, data).also { if (it == TAPE_REFUSED) log("Server: refused ${data.size} bytes of ring log (${pusher.lastResult}), kept on the phone") }
        }
        ctx.setTapeState(r.address, after)
        log(if (done) "Server: ring log sent, $waiting bytes" else "Server: ring log NOT sent (${pusher.lastResult}), it waits on the phone")
        all = all && done
    }
    all
}
