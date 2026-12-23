package com.nsheremet.circa

import com.nsheremet.circa.RingProtocol.Command
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** The phone's side of docs/newfw/PROTOCOL.md, sections 6 and 7, against a small ring that answers as its section 3 says. */
class MainRingTest {
    private val dir = kotlin.io.path.createTempDirectory().toFile()
    @After fun clean() { dir.deleteRecursively() }

    private companion object { fun byteAt(position: Long, seed: Int) = (position * 31 + (position shr 8) + seed).toByte() }

    private inner class Ring(var head: Long, val oldest: Long = 0, val boot: Long = 5, val bits: Long = 1, val protocol: Long = 1, val seed: Int = 0) {
        val rx = Channel<ByteArray>(Channel.UNLIMITED)
        val asked = mutableListOf<Command>()
        var acked: Long? = null
        val lose = mutableSetOf<Int>() // LOG_DATA packets, counted over all reads, that do not arrive
        var closeAt = -1               // the link drops at this packet
        var overwrittenAt = -1         // the read stops here with LOG_END status 4
        var packets = 0
        private fun le(v: Long, n: Int) = ByteArray(n) { (v shr (8 * it)).toByte() }

        private suspend fun reply(op: Int, tag: Byte, data: ByteArray = ByteArray(0), status: Int = 0) =
            rx.send(byteArrayOf((op or 0x80).toByte(), tag, status.toByte()) + data)

        val write: suspend (ByteArray) -> Boolean = write@{ r ->
            val command = Command.entries.first { it.op == r[0].toInt() }
            fun arg(at: Int) = (0..3).sumOf { (r[at + it].toLong() and 0xff) shl (8 * it) }
            asked += command
            when (command) {
                Command.HELLO -> reply(1, r[1], le(protocol, 1) + le(258, 2) + le(1, 1) + le(boot, 2) + le(1, 1) + le(bits, 1) + le(100, 4) + le(head, 4) + le(head / 4096 - oldest / 4096, 1))
                Command.TIME_SET -> reply(2, r[1], ByteArray(6))
                Command.STATUS -> reply(3, r[1], byteArrayOf(2, 1) + le(3801, 2) + byteArrayOf(64, 0) + ByteArray(8))
                Command.LOG_ACK -> { acked = arg(2); reply(0x11, r[1], le(arg(2), 4)) }
                Command.LOG_READ -> {
                    val start = maxOf(arg(2), oldest)
                    reply(0x10, r[1], le(start, 4) + le(head, 4))
                    var at = start
                    while (at < head) {
                        val n = minOf(15L, head - at, 4096 - at % 4096).toInt()
                        val k = packets++
                        if (k == closeAt) { rx.close(); return@write false }
                        if (k == overwrittenAt) break
                        if (k !in lose) rx.send(byteArrayOf(1) + le(at, 4) + ByteArray(n) { byteAt(at + it, seed) })
                        at += n
                    }
                    rx.send(byteArrayOf(2, if (at < head) 4 else 0) + le(at, 4))
                }
                else -> reply(command.op, r[1])
            }
            true
        }
    }

    private val lines = mutableListOf<String>()
    private var state = TapeState("id")
    private fun sync(ring: Ring) = runBlocking { MainRing(ring.rx, { lines += it }, ring.write).sync(dir, state) { state = it } }
    private fun held(tape: Int) = tapePieces(dir).filter { it.tape == tape }.associate { it.start to it.file.readBytes() }
    private fun bytes(from: Long, to: Long, seed: Int = 0) = ByteArray((to - from).toInt()) { byteAt(from + it, seed) }

    @Test fun firstSyncThenTheHourlyOne() {
        state = state.copy(unconfirmed = true)
        val first = Ring(head = 5000)
        val r = sync(first)
        assertEquals(listOf(Command.HELLO, Command.TIME_SET, Command.LOG_READ, Command.STATUS, Command.CONFIRM_HEALTHY), first.asked) // no LOG_ACK yet
        assertEquals(TapeState("id", boot = 5, read = 5000), state)
        assertArrayEquals(bytes(0, 5000), held(0)[0])
        assertEquals(ColmiProtocol.BatteryStatus(64, false), mainBattery(r.status!!))
        assertEquals("day", mainState(r.status))

        val sent = mutableListOf<Pair<Long, Int>>()
        postPieces(dir, state) { start, data -> sent += start to data.size; start + data.size }.let { state = it.first; assertTrue(it.second) }
        assertEquals(listOf(0L to 5000), sent)
        assertEquals(5000L, state.acked)
        assertTrue(tapePieces(dir).isEmpty())

        val second = Ring(head = 7000, bits = 0)
        sync(second)
        assertEquals(listOf(Command.HELLO, Command.TIME_SET, Command.LOG_ACK, Command.LOG_READ, Command.STATUS), second.asked) // healthy already
        assertEquals(5000L, second.acked)
        assertArrayEquals(bytes(5000, 7000), held(0)[5000])
    }

    /** The end of a sync: posts what [sync] read and acknowledges; [send] as in [postPieces]. */
    private fun post(ring: Ring, send: (Long, ByteArray) -> Long?) = runBlocking {
        MainRing(ring.rx, { lines += it }, ring.write).postThenAck({ state.acked }) { postPieces(dir, state, send).let { state = it.first; it.second } }
    }

    @Test fun aPostedSyncEndsWithItsAcknowledgement() {
        state = TapeState("id", boot = 5, read = 100, acked = 100)
        val ring = Ring(head = 5000)
        sync(ring)
        assertEquals(100L, ring.acked)
        assertTrue(post(ring) { start, data -> start + data.size })
        assertEquals(Command.LOG_ACK, ring.asked.last())
        assertEquals(5000L, ring.acked)
    }

    @Test fun aFailedPostAcknowledgesNothing() {
        val ring = Ring(head = 5000)
        sync(ring)
        assertFalse(post(ring) { _, _ -> null })
        assertFalse(Command.LOG_ACK in ring.asked)
    }

    @Test fun aRingThatHungUpIsAcknowledgedByTheNextSync() {
        val ring = Ring(head = 5000)
        sync(ring)
        val gone = Ring(head = 5000).apply { rx.close() }
        val deaf = MainRing(gone.rx, { lines += it }) { false }
        assertTrue(runBlocking { deaf.postThenAck({ state.acked }) { state = postPieces(dir, state) { start, data -> start + data.size }.first; true } })
        val next = Ring(head = 5000)
        sync(next)
        assertEquals(5000L, next.acked)
    }

    @Test fun aLostPacketIsReadAgain() {
        val ring = Ring(head = 5000).apply { lose += listOf(3, 400) } // in the first read and in the second
        sync(ring)
        assertEquals(3, ring.asked.count { it == Command.LOG_READ })
        assertArrayEquals(bytes(0, 5000), held(0)[0])
        assertEquals(5000L, state.read)
    }

    @Test fun threeReadsWithoutANewByteGiveUpAndDoNotConfirm() {
        val ring = Ring(head = 60).apply { lose += 0..100 }
        try { sync(ring); fail() } catch (_: IOException) {}
        assertEquals(3, ring.asked.count { it == Command.LOG_READ })
        assertFalse(Command.CONFIRM_HEALTHY in ring.asked)
        assertEquals(0L, state.read)
    }

    @Test fun aDroppedLinkKeepsWhatCame() {
        try { sync(Ring(head = 5000).apply { closeAt = 100 }); fail() } catch (_: ClosedReceiveChannelException) {}
        assertEquals(1500L, state.read)
        sync(Ring(head = 5000))
        assertArrayEquals(bytes(0, 5000), held(0)[0]) // one piece, joined
        assertEquals(1, tapePieces(dir).size)
    }

    @Test fun bytesPastPAreWrittenAgain() {
        // the app was killed after bytes reached the file and before P was saved
        dir.resolve("0-0.bin").writeBytes(bytes(0, 300) + ByteArray(50))
        state = state.copy(boot = 5, read = 300)
        sync(Ring(head = 1000))
        assertArrayEquals(bytes(0, 1000), held(0)[0])
    }

    @Test fun theTapeWrappedPastP() {
        state = state.copy(boot = 5, read = 100)
        dir.resolve("0-0.bin").writeBytes(bytes(0, 100))
        sync(Ring(head = 14000, oldest = 8192))
        assertArrayEquals(bytes(0, 100), held(0)[0])
        assertArrayEquals(bytes(8192, 14000), held(0)[8192])
        assertEquals(14000L, state.read)
        assertEquals(8192L, state.oldest)
        assertTrue(lines.any { "8092 bytes" in it })
        // the server cannot join across the gap: its end lies under the ring's oldest position, so A = the end of what was posted
        val (after, all) = postPieces(dir, state) { _, _ -> 100 }
        assertTrue(all)
        assertEquals(14000L, after.acked)
    }

    @Test fun overwrittenWhileItWasRead() {
        val ring = Ring(head = 5000).apply { overwrittenAt = 50 }
        sync(ring)
        assertEquals(2, ring.asked.count { it == Command.LOG_READ })
        assertArrayEquals(bytes(0, 5000), held(0)[0])
    }

    @Test fun anotherTape() {
        for (ring in listOf(Ring(head = 9000, boot = 1, seed = 9), Ring(head = 400, boot = 6, seed = 9))) { // boot dropped; head under P
            dir.listFiles()!!.forEach { it.delete() }
            state = TapeState("id", boot = 5, read = 5000, acked = 4000)
            dir.resolve("0-4000.bin").writeBytes(bytes(4000, 5000))
            sync(ring)
            assertFalse(Command.LOG_ACK in ring.asked)
            assertArrayEquals(bytes(4000, 5000), held(0)[4000])
            assertArrayEquals(bytes(0, ring.head, 9), held(1)[0])
            assertEquals(TapeState("id", tape = 1, boot = ring.boot, read = ring.head), state)
            val order = mutableListOf<Long>()
            val (after, _) = postPieces(dir, state) { start, data -> order += start; start + data.size }
            assertEquals(listOf(4000L, 0L), order) // what is left of the old one first
            assertEquals(ring.head, after.acked)
        }
    }

    @Test fun aRestartedRingKeepsItsTape() {
        state = TapeState("id", boot = 5, read = 100, acked = 60)
        val ring = Ring(head = 200, boot = 6)
        sync(ring)
        assertEquals(60L, ring.acked)
        assertArrayEquals(bytes(100, 200), held(0)[100])
    }

    @Test fun anUnknownProtocolGetsOnlyTheFrozenCommands() {
        state = state.copy(unconfirmed = true)
        val ring = Ring(head = 5000, protocol = 2)
        assertNull(sync(ring).status)
        assertEquals(listOf(Command.HELLO, Command.CONFIRM_HEALTHY), ring.asked)
        assertEquals(TapeState("id"), state)
    }

    @Test fun nothingIsDeletedThatTheServerDoesNotHold() {
        state = TapeState("id", boot = 5, read = 200_000, acked = 7)
        dir.resolve("0-0.bin").writeBytes(bytes(0, 100_000))
        dir.resolve("0-150000.bin").writeBytes(bytes(150_000, 200_000))
        // offline
        assertEquals(state to false, postPieces(dir, state) { _, _ -> null })
        assertEquals(2, tapePieces(dir).size)
        // the first piece goes in two posts, the second is refused for good: kept beside the queue
        val sizes = mutableListOf<Int>()
        val (after, all) = postPieces(dir, state) { start, data -> sizes += data.size; if (start < 150_000) start + data.size else TAPE_REFUSED }
        assertTrue(all)
        assertEquals(listOf(57344, 100_000 - 57344, 50_000), sizes)
        assertEquals(100_000L, after.acked)
        assertEquals(50_000L, dir.listFiles()!!.single().also { assertTrue(it.name.endsWith(".refused")) }.length())
        assertTrue(tapePieces(dir).isEmpty())
    }

    @Test fun onPowerCountsAsCharging() {
        fun battery(charger: Long) = mainBattery(mapOf("charger" to charger, "percent" to 97L))
        assertEquals(ColmiProtocol.BatteryStatus(97, true), battery(3))
        assertEquals(ColmiProtocol.BatteryStatus(100, true), battery(5)) // full
        assertEquals(ColmiProtocol.BatteryStatus(97, false), battery(8)) // the charger chip does not answer
        assertNull(mainBattery(emptyMap()))
    }
}
