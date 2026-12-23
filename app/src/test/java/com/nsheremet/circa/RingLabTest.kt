package com.nsheremet.circa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.launch
import org.junit.Test

class RingLabTest {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test fun r09MotionPacketIsTheRy02LayoutAsA114() {
        // emu/test_r09_full.py: A1 14, n[2] 6 or 12, seq in the low 6 bits of bytes 3, 5, 7, as the RY02's A1 05
        val samples = listOf(ColmiProtocol.MotionSample(1000, 0, 0), ColmiProtocol.MotionSample(968, 240, 56))
        assertEquals(ColmiProtocol.MotionPacket(0x3FFC2, samples), parseR09MotionPacket(hex("a1 14 0c 42 1f 3f 00 3f 00 40 1e 80 07 c0 01 46")))
        assertNull(parseR09MotionPacket(hex("a1 05 0c 42 1f 3f 00 3f 00 40 1e 80 07 c0 01 37"))) // a stock R09's A1 05 is not ours
        assertNull(parseR09MotionPacket(hex("a1 ff 00 00 00 00 00 00 00 00 00 00 00 00 00 a0")))
    }

    @Test fun r09LightPackets() {
        // heart-rate read shape from emu/test_r09_full.py: 16 bytes, 5 samples a frame, 1 slot, 3 extras
        assertEquals(true, r09LightHead(hex("a1 0c 00 00 10 05 01 03 00 00 00 00 00 00 00 c6")))
        assertEquals(false, r09LightHead(hex("a1 0c 0c 4e 20 4f 80 50 10 51 a0 03 e8 03 e8 4a")))
        assertNull(r09LightHead(hex("69 0a 00 00 00 00 d5 03 00 00 00 00 00 00 00 4b")))
        assertNull(r09LightHead(hex("a1 0c 00 00")))
        assertEquals("circa-light-r09-20261221-0905.csv", lightR09File(java.io.File("nowhere"), java.time.LocalDateTime.of(2026, 12, 21, 9, 5)).name)
    }

    @Test fun beatReplies() {
        assertEquals(BeatReply(0, 0, 981), parseBeatReply(hex("69 0a 00 00 00 00 d5 03 00 00 00 00 00 00 00 48")))
        assertEquals(1, parseBeatReply(hex("69 0a 01 00 00 00 00 00 00 00 00 00 00 00 00 74"))!!.error)
        assertNull(parseBeatReply(hex("69 01 00 00 00 00 d5 03 00 00 00 00 00 00 00 42")))
        assertNull(parseBeatReply(hex("69 0a 00 00")))
    }

    @Test fun crcIsModbus() {
        assertEquals(0x4B37, crc16("123456789".toByteArray()))
        assertEquals(0xFFFF, crc16(ByteArray(0)))
    }

    @Test fun updatePacketsMatchTheFlasher() {
        assertArrayEquals(hex("bc 01 00 00 ff ff"), updatePacket(1))
        assertArrayEquals(hex("bc 03 01 00 bf 40 00"), updatePacket(3, byteArrayOf(0))) // the ring's own "part accepted" answer, seen in the emulator
    }

    @Test fun motionPacketFromPatchedFirmware() {
        // captured from the emulated patched firmware
        val old = ColmiProtocol.parseMotionPacket(hex("a1 05 0c 40 1f 00 00 00 00 40 1e 80 07 c0 01 b7"))!!
        val samples = listOf(ColmiProtocol.MotionSample(1000, 0, 0), ColmiProtocol.MotionSample(968, 240, 56))
        assertEquals(ColmiProtocol.MotionPacket(0, samples), old) // circa7 and older: 0 = not numbered
        assertEquals(-1000, ColmiProtocol.parseMotionPacket(hex("a1 05 06 c0 e0 00 00 00 00 00 00 00 00 00 00 00"))!!.samples.single().x)
        assertNull(ColmiProtocol.parseMotionPacket(hex("a1 03 0a c0 1d 40 01 40 00 00 00 00 00 00 00 0c"))) // stock 1-a-second packet
        // circa8: the same samples numbered 0x3FFC2 (bits 0-5 = 02 in x, 6-11 = 3F in y, 12-17 = 3F in z)
        assertEquals(ColmiProtocol.MotionPacket(0x3FFC2, samples), ColmiProtocol.parseMotionPacket(hex("a1 05 0c 42 1f 3f 00 3f 00 40 1e 80 07 c0 01 37")))
    }

    @Test fun lostSamplesFromTheSeqGap() {
        fun packet(seq: Int, n: Int) = ColmiProtocol.MotionPacket(seq, List(n) { ColmiProtocol.MotionSample(0, 0, 0) })
        assertEquals(0, lostSamples(0, packet(7, 2)))            // first packet of a recording
        assertEquals(0, lostSamples(7, packet(9, 2)))
        assertEquals(0, lostSamples(9, packet(10, 1)))
        assertEquals(4, lostSamples(10, packet(16, 2)))          // two 2-sample packets missing
        assertEquals(0, lostSamples(ColmiProtocol.SEQ_MAX, packet(2, 2)))   // wrap skips 0
        assertEquals(3, lostSamples(ColmiProtocol.SEQ_MAX - 1, packet(4, 2)))
        assertEquals(0, lostSamples(0, packet(0, 2)))            // not numbered
    }

    @Test fun motionOnlyRequests() {
        assertArrayEquals(hex("a1 07 00 00 00 00 00 00 00 00 00 00 00 00 00 a8"), ColmiProtocol.motionOnlyStartRequest())
        assertArrayEquals(hex("a1 08 00 00 00 00 00 00 00 00 00 00 00 00 00 a9"), ColmiProtocol.motionOnlyStopRequest())
    }

    @Test fun tapPacketFromPatchedFirmware() {
        assertEquals(2, ColmiProtocol.parseTapPacket(hex("a1 09 02 00 00 00 00 00 00 00 00 00 00 00 00 ac"))) // captured from the emulated patched firmware
        assertNull(ColmiProtocol.parseTapPacket(hex("a1 05 06 c0 e0 00 00 00 00 00 00 00 00 00 00 00")))
        assertNull(ColmiProtocol.parseTapPacket(hex("a1 ff 00 00 00 00 00 00 00 00 00 00 00 00 00 a0")))
    }

    @Test fun lightPacketFromPatchedFirmware() {
        // captured from the emulated patched firmware (circa9): four samples, 3 bytes little-endian each
        assertEquals(listOf(0x0306C9, 0x03065B, 0x030601, 0x0305BB), ColmiProtocol.parseLightPacket(hex("a1 0c 0c c9 06 03 5b 06 03 01 06 03 bb 05 03 bc")))
        assertEquals(listOf(0x030572), ColmiProtocol.parseLightPacket(hex("a1 0c 03 72 05 03 00 00 00 00 00 00 00 00 00 2a")))
        assertNull(ColmiProtocol.parseLightPacket(hex("a1 05 06 c0 e0 00 00 00 00 00 00 00 00 00 00 00")))
        assertArrayEquals(hex("a1 0a 00 00 00 00 00 00 00 00 00 00 00 00 00 ab"), ColmiProtocol.lightOnRequest())
        assertArrayEquals(hex("a1 0b 00 00 00 00 00 00 00 00 00 00 00 00 00 ac"), ColmiProtocol.lightOffRequest())
        assertEquals("circa-light-20261113-0905.csv", lightFile(java.io.File("nowhere"), java.time.LocalDateTime.of(2026, 11, 13, 9, 5)).name)
    }

    @Test fun lightRestartAfterOneSecondOfSilence() {
        assertTrue(lightRestartDue(11_000, 10_000, false))
        assertTrue(lightRestartDue(15_000, 10_000, false))
    }

    @Test fun lightRestartNotBeforeOneSecond() {
        assertFalse(lightRestartDue(10_999, 10_000, false))
        assertFalse(lightRestartDue(50_000, 0, false)) // no sample yet: the 30 s rule handles it
    }

    @Test fun lightRestartNotRepeatedWhileSilent() {
        assertFalse(lightRestartDue(12_000, 10_000, true))
        assertFalse(lightRestartDue(25_000, 10_000, true))
    }

    @Test fun wearPacketFromPatchedFirmware() {
        // captured from the emulated patched firmware (circaA), clock set to 2025-01-20 06:00
        fun at(h: Int, m: Int) = java.time.LocalDateTime.of(2025, 1, 20, h, m).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(ColmiProtocol.WearState(null, null), ColmiProtocol.parseWearPacket(hex("a1 0f 00 00 00 00 00 00 00 00 00 00 00 00 00 b0")))
        assertEquals(ColmiProtocol.WearState(true, at(6, 5)), ColmiProtocol.parseWearPacket(hex("a1 0f 01 0c a4 20 2f 00 00 00 00 00 00 00 00 b0")))
        assertEquals(ColmiProtocol.WearState(false, at(6, 10)), ColmiProtocol.parseWearPacket(hex("a1 0f 02 38 a5 20 2f 00 00 00 00 00 00 00 00 de")))
        assertNull(ColmiProtocol.parseWearPacket(hex("a1 ff 00 00 00 00 00 00 00 00 00 00 00 00 00 a0")))   // older firmware
        assertArrayEquals(hex("a1 0f 00 00 00 00 00 00 00 00 00 00 00 00 00 b0"), ColmiProtocol.wearRequest())
    }

    @Test fun motionFileNamesNeverOverwrite() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val t = java.time.LocalDateTime.of(2026, 11, 13, 9, 5)
        val first = motionFile(dir, "walk", t)
        assertEquals("circa-motion-walk-20261113-0905.csv", first.name)
        first.writeText("x")
        assertEquals("circa-motion-walk-20261113-0905-2.csv", motionFile(dir, "walk", t).also { it.writeText("x") }.name)
        assertEquals("circa-motion-walk-20261113-0905-3.csv", motionFile(dir, "walk", t).name)
        assertEquals("circa-motion-run-20261113-0905.csv", motionFile(dir, "run", t).name)
        dir.deleteRecursively()
    }

    /** A minimal well-formed update file: wrapper, Realtek header with [flags], [payload] bytes of code. */
    private fun image(flags: Int, payload: Int = 64, tag: String = "250117"): ByteArray {
        val b = ByteArray(0x50 + 0x400 + payload) { (it * 7).toByte() }
        fun le(o: Int, v: Long, n: Int) { for (i in 0 until n) b[o + i] = (v shr (8 * i)).toByte() }
        "RY02_3.00.33_$tag".toByteArray().copyInto(b, 0x10); b.fill(0, 0x10 + 19, 0x30)
        "RY02_V3.0".toByteArray().copyInto(b, 0x30); b.fill(0, 0x30 + 9, 0x50)
        le(0x52, flags.toLong(), 2); le(0x54, 0x2793, 2); le(0x58, payload.toLong(), 4)
        le(4, (b.size - 0x50).toLong(), 4); le(8, (b.size - 0x50).toLong(), 4)
        le(0x0C, b.drop(0x50).sumOf { (it.toInt() and 0xff).toLong() }, 4)
        return b
    }

    @Test fun bundledPatchIsInstallable() {
        val fw = FirmwareFile(java.io.File("src/main/assets/RY02_3.00.33_ca0010.bin").readBytes())
        assertNull(fw.problem)
        assertTrue(fw.modified)
        assertFalse(fw.unchecked) // from ca0009: flag as the vendor's, the ring's own check decides
        assertEquals("RY02_3.00.33_ca0010", fw.version) // the part before the last _ must match the ring's
        assertEquals("fffe687fff7292fd11b4ffdaf42e2cd119ad6488a31236d9c8a231517ec92515", sha256Hex(fw.bytes))
        assertEquals("RY02_V3.0", fw.hardware)
    }

    @Test fun bundledStockIsInstallable() {
        val fw = FirmwareFile(java.io.File("src/main/assets/RY02_3.00.33_250117.bin").readBytes())
        assertNull(fw.problem)
        assertFalse(fw.modified)
        assertEquals("RY02_3.00.33_250117", fw.version)
        assertEquals("RY02_V3.0", fw.hardware)
    }

    private fun asset(version: String) = java.io.File("src/main/assets/$version.bin").readBytes()

    @Test fun bundledR09FilesAreInstallableAndAreTheGatedOnes() {
        val hashes = listOf(R09_STOCK_SHA256, R09_CA0001_SHA256, R09_CA0002_SHA256, R09_CA0003_SHA256, R09_CA0004_SHA256, R09_CA0005_SHA256)
        for ((version, hash) in R09_CHAIN.zip(hashes)) {
            val bytes = asset(version)
            FirmwareFile(bytes).let { assertNull(it.problem); assertEquals("RT09_V3.1", it.hardware); assertEquals(version, it.version); assertEquals(version != R09_CHAIN[0], it.modified) }
            assertEquals(version, hash, sha256Hex(bytes))
        }
    }

    @Test fun installGateOnAnR09() {
        val files = R09_CHAIN.map { FirmwareFile(asset(it)) }
        val other = FirmwareFile(image(0x0981))
        for ((i, ring) in R09_CHAIN.withIndex()) {
            // the stock file always, a build only right after the one before it
            for ((j, f) in files.withIndex()) assertEquals("$ring <- ${f.version}", j == 0 || j == i + 1, installRefusal(ring, f) == null)
            assertNotNull(installRefusal(ring, other))
            assertNotNull(installRefusal(ring, FirmwareFile(files.last().bytes.copyOf().also { it[0x1000]++ })))
        }
        assertNotNull(installRefusal("RT09_3.10.21_250101", files[1]))
        assertNotNull(installRefusal("RT09_3.10.21_250101", files[0]))
        assertNotNull(installRefusal(null, files[0]))
        assertNull(installRefusal("RY02_3.00.33_250117", other)) // RY02 as before: the hardware and base checks decide
        assertNull(installRefusal("RY02_3.00.33_ca0009", files[1]))
    }

    @Test fun theProbeGoesOnAnR09AndComesOffAgain() {
        val probe = FirmwareFile(java.io.File("../emu/firmware/$R09_PROBE.bin").readBytes())
        assertNull(probe.problem)
        assertEquals(R09_PROBE, probe.version)
        for (ring in R09_CHAIN) assertNull(ring, installRefusal(ring, probe))
        val changed = FirmwareFile(probe.bytes.copyOf().also { it[0x1000]++ })
        assertEquals(R09_PROBE, changed.version)
        assertNotNull(installRefusal(R09_CHAIN[0], changed))
        assertNotNull(installRefusal("RT09_3.10.22_ca0006", probe))
        for (v in R09_CHAIN) assertEquals("probe <- $v", v == R09_CHAIN.first() || v == R09_CHAIN.last(), installRefusal(R09_PROBE, FirmwareFile(asset(v))) == null)
    }

    @Test fun nextR09BuildFollowsTheChain() {
        assertEquals("RT09_3.10.22_ca0001", nextR09Build("RT09_3.10.22_260420"))
        assertEquals("RT09_3.10.22_ca0002", nextR09Build("RT09_3.10.22_ca0001"))
        assertEquals("RT09_3.10.22_ca0003", nextR09Build("RT09_3.10.22_ca0002"))
        assertEquals("RT09_3.10.22_ca0004", nextR09Build("RT09_3.10.22_ca0003"))
        assertEquals("RT09_3.10.22_ca0005", nextR09Build("RT09_3.10.22_ca0004"))
        assertNull(nextR09Build("RT09_3.10.22_ca0005"))
        assertNull(nextR09Build("RT09_3.10.22_ca0006"))
        assertNull(nextR09Build("RT09_3.10.22_260101"))
        assertNull(nextR09Build("RY02_3.00.33_250117"))
        assertNull(nextR09Build(null))
    }

    // Made with a Python one-off: emu/ringemu.Emu(image=emu/firmware/RT09_3.10.22_ca0001.bin, kernel="model"), ringprobe.peek_request sent at 3 s.
    private val peekFlash = "a1 10 00 60 82 00 0c 00 00 00 00 00 00 00 00 9f" to "a1 10 0c 0c 00 81 09 93 27 00 00 4c 16 02 00 71"
    private val peekRam = "a1 10 40 00 20 00 05 00 00 00 00 00 00 00 00 16" to "a1 10 05 21 05 83 00 00 00 00 00 00 00 00 00 5f"
    private val peekRefused = "a1 10 00 00 88 00 01 00 00 00 00 00 00 00 00 3a" to "a1 10 ff 00 00 00 00 00 00 00 00 00 00 00 00 b0"

    @Test fun peekMatchesTheEmulator() = kotlinx.coroutines.runBlocking<Unit> {
        assertArrayEquals(hex(peekFlash.first), peekRequest(0x826000, 12))
        assertArrayEquals(hex(peekRam.first), peekRequest(0x200040, 5))
        assertArrayEquals(hex(peekRefused.first), peekRequest(0x880000, 1))
        suspend fun read(addr: Long, n: Int, reply: String): Pair<String?, ByteArray> {
            val got = java.io.ByteArrayOutputStream()
            val err = readMemory(addr, n, mutableListOf(), { hex(reply) }) { got.write(it) }
            return err to got.toByteArray()
        }
        read(0x826000, 12, peekFlash.second).let { assertNull(it.first); assertArrayEquals(hex("0c 00 81 09 93 27 00 00 4c 16 02 00"), it.second) }
        read(0x200040, 5, peekRam.second).let { assertNull(it.first); assertArrayEquals(hex("21 05 83 00 00"), it.second) }
        read(0x880000, 1, peekRefused.second).let { assertNotNull(it.first); assertEquals(0, it.second.size) }
    }

    @Test fun dumpRangesStayInsideWhatTheFirmwareAllows() {
        val allowed = listOf(0x0L until 0x43F4C, 0x200000L until 0x216000, 0x800000L until 0x880000)
        for ((a, n) in DUMP_RANGES) assertTrue("%x".format(a), allowed.any { a in it && a + n - 1 in it })
        var at = 0x800000L
        for ((a, n) in DUMP_RANGES.filter { it.first >= 0x800000 }.sortedBy { it.first }) { assertEquals("%x".format(a), at, a); at += n }
        assertEquals(0x880000L, at)
    }

    private companion object { fun mem(a: Long) = (a * 31 + (a shr 9)).toByte() }

    /**
     * A ring backed by [mem]: answers each request on one channel, as notifyV1, emptied before each request as writePacket does;
     * [fault] for the n-th request (from 0) or null. "late": the reply arrives only after the next request was written.
     */
    private inner class FakeRing(val fault: (Int) -> String?, val refuseFrom: Long = Long.MAX_VALUE) {
        var asks = 0
        val ch = kotlinx.coroutines.channels.Channel<ByteArray>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        var held: ByteArray? = null
        val ask: suspend (ByteArray) -> ByteArray? = { req ->
            while (ch.tryReceive().isSuccess) Unit
            held?.let { ch.send(it); held = null }
            val addr = (0..3).sumOf { (req[2 + it].toLong() and 0xff) shl (8 * it) }
            val n = req[6].toInt()
            fun reply(k: Int) = ColmiProtocol.buildPacket(byteArrayOf(0xA1.toByte(), 0x10, k.toByte()) + ByteArray(minOf(k, 12)) { i -> mem(addr + i) })
            when (if (addr >= refuseFrom) "refuse" else fault(asks++)) {
                "missing" -> Unit
                "late" -> held = reply(n)
                "checksum" -> ch.send(reply(n).also { it[15]++ })
                "length" -> ch.send(reply(n - 1))
                "other" -> { ch.send(hex("a1 05 06 c0 e0 00 00 00 00 00 00 00 00 00 00 00")); ch.send(reply(n)) }
                "refuse" -> ch.send(ColmiProtocol.buildPacket(byteArrayOf(0xA1.toByte(), 0x10, 0xFF.toByte())))
                else -> ch.send(reply(n))
            }
            awaitPeekReply(ch, n, 5)
        }
    }

    private fun entries(zip: java.io.File) = java.util.zip.ZipFile(zip).use { z -> z.entries().toList().associate { it.name to z.getInputStream(it).readBytes() } }
    private fun expected(a: Long, n: Int) = ByteArray(n) { mem(a + it) }

    @Test fun dumpReadsEveryRangeThroughFaults() = kotlinx.coroutines.runBlocking<Unit> {
        val out = java.io.File.createTempFile("dump", ".zip")
        val faults = mapOf(3 to "missing", 10 to "checksum", 20 to "length", 30 to "other", 40 to "missing", 41 to "missing")
        val ring = FakeRing({ faults[it] })
        assertNull(dumpMemory(out, "header\n", ring.ask) { _, _, _ -> })
        val z = entries(out)
        for ((a, n) in DUMP_RANGES) assertArrayEquals("%x".format(a), expected(a, n), z["%08X.bin".format(a)])
        val info = String(z.getValue("info.txt"))
        assertTrue(info, info.startsWith("header\n") && info.contains(": complete"))
        // asks 3, 10, 20, 40, 41 failed ("other" is skipped, its real reply follows); a retry asks one byte less, so the next chunk
        // starts 11 (or 10) bytes on: 36, 36 + 11 + 5 * 12 = 107, 107 + 11 + 8 * 12 = 214, 214 + 11 + 18 * 12 = 441 twice
        assertTrue(info, info.contains("range 0x00000000  asked 4096  read 4096  retries 0x00000024 0x0000006B 0x000000D6 0x000001B9 0x000001B9\n"))
        out.delete()
    }

    @Test fun lateRepliesDoNotShiftTheDump() = kotlinx.coroutines.runBlocking<Unit> {
        // A radio stall: the replies to asks 3 and 4 each come only after the next request, then all is on time again.
        // Asking the same length again would take ask 3's reply for ask 4 and every later chunk would get the one before's bytes.
        val ring = FakeRing({ if (it == 3 || it == 4) "late" else null })
        val got = java.io.ByteArrayOutputStream()
        val retries = mutableListOf<Long>()
        assertNull(readMemory(0x1000, 120, retries, ring.ask) { got.write(it) })
        assertArrayEquals(expected(0x1000, 120), got.toByteArray())
        assertEquals(listOf(0x1024L, 0x1024L), retries) // the chunk at 36 asked 12, 11 (both timed out on the stale reply), then 10
        assertEquals(13, ring.asks) // 3 + 3 tries at 36 + 7 more: 46 + 6 * 12 + 2 = 120, the tail asks 2 bytes
    }

    @Test fun fiveMissingRepliesEndTheDumpWithWhatWasRead() = kotlinx.coroutines.runBlocking<Unit> {
        val out = java.io.File.createTempFile("dump", ".zip")
        val ring = FakeRing({ if (it in 500..504) "missing" else null })
        val err = dumpMemory(out, "", ring.ask) { _, _, _ -> }
        assertNotNull(err)
        val z = entries(out)
        assertArrayEquals(expected(0, 0x1000), z["00000000.bin"])
        assertArrayEquals(expected(0x800000, (500 - 342) * 12), z["00800000.bin"]) // 4096 / 12 = 342 asks for the first range
        assertEquals(setOf("00000000.bin", "00800000.bin", "info.txt"), z.keys)
        assertTrue(String(z.getValue("info.txt")).contains("retries 0x0080" + "%04X".format((500 - 342) * 12)))
        assertEquals(505, ring.asks)
        out.delete()
    }

    @Test fun refusalEndsTheDumpWithoutRetries() = kotlinx.coroutines.runBlocking<Unit> {
        val out = java.io.File.createTempFile("dump", ".zip")
        val ring = FakeRing({ null }, refuseFrom = 0x8000F0)
        assertNotNull(dumpMemory(out, "", ring.ask) { _, _, _ -> })
        val z = entries(out)
        assertEquals(0xF0, z.getValue("00800000.bin").size)
        assertTrue(String(z.getValue("info.txt")).contains("asked 12288  read 240  retries none"))
        out.delete()
    }

    @Test fun cancelLeavesAValidZip() = kotlinx.coroutines.runBlocking<Unit> {
        val out = java.io.File.createTempFile("dump", ".zip")
        val ring = FakeRing({ null })
        lateinit var job: kotlinx.coroutines.Job
        job = launch { dumpMemory(out, "", ring.ask) { _, done, _ -> if (done == 600) job.cancel() } }
        job.join()
        val z = entries(out)
        assertEquals(600, z.getValue("00000000.bin").size)
        assertTrue(String(z.getValue("info.txt")).contains("stopped by the user"))
        out.delete()
    }

    @Test fun dumpFileName() {
        assertEquals("circa-ringdump-RT09_3.10.22_ca0001-20261221-0930.zip", dumpFile(java.io.File("nowhere"), "RT09_3.10.22_ca0001", java.time.LocalDateTime.of(2026, 12, 21, 9, 30)).name)
        assertTrue(DUMP_FIRMWARE.matches("RT09_3.10.22_ca0001") && DUMP_FIRMWARE.matches("RY02_3.00.33_ca0012"))
        assertFalse(DUMP_FIRMWARE.matches("RT09_3.10.22_260420") || DUMP_FIRMWARE.matches("RT09_3.10.21_ca0001") || DUMP_FIRMWARE.matches("RY02_3.00.33_circa9"))
    }

    /** Our files as docs/newfw/RESCUE.md sections 4 and 5 lay them out; [edit] gets the image before the wrapper's lengths and sum are made. */
    private fun ours(kind: FirmwareKind, version: String = "RT09_NF_x_1", board: String = "RT09_V3.1", cut: Int = 0, edit: (ByteArray) -> Unit = {}): FirmwareFile {
        fun ByteArray.le(o: Int, v: Long) { for (i in 0..3) this[o + i] = (v shr (8 * i)).toByte() }
        fun main(size: Int) = ByteArray(size) { (it * 5).toByte() }.also { it.le(0, 0x00804D43); it.le(4, size.toLong()); it.le(8, 0x830101); it.le(12, 0x39305452) }
        val slot = ByteArray(if (kind == FirmwareKind.FIRST) 0xA000 + 2048 else 0xA000) { (it * 7).toByte() }.also {
            hex("0c 00 81 09 93 27 00 00").copyInto(it)
            it.le(8, it.size - 0x400L)
            hex("f9 4c 6b 7e 11 c5 eb 11 82 82 f7 4a 0c 0c ef 5b").copyInto(it, 0x0C)
            it.le(0x1C, 0x826401); it.le(0x28, 0x826000)
            if (kind == FirmwareKind.FIRST) main(2048).copyInto(it, 0xA000)
        }
        val image = (if (kind == FirmwareKind.MAIN) main(2048) else slot).also(edit).let { it.copyOf(it.size - cut) }
        val wrap = ByteArray(0x50).also {
            hex("e5 c3 bd 81").copyInto(it); it.le(4, image.size.toLong()); it.le(8, image.size.toLong())
            it.le(12, image.sumOf { b -> (b.toInt() and 0xff).toLong() })
            version.toByteArray().copyInto(it, 0x10); board.toByteArray().copyInto(it, 0x30)
        }
        return FirmwareFile(wrap + image)
    }
    private val rescueFile = ours(FirmwareKind.RESCUE, "RT09_NF_rescue_1")
    private val firstFile = ours(FirmwareKind.FIRST, "RT09_NF_first_1")
    private val mainFile = ours(FirmwareKind.MAIN, "RT09_NF_main_1")

    @Test fun theFourKindsOfFile() {
        for ((f, kind) in listOf(rescueFile to FirmwareKind.RESCUE, firstFile to FirmwareKind.FIRST, mainFile to FirmwareKind.MAIN, FirmwareFile(asset(R09_CHAIN[0])) to FirmwareKind.STOCK)) {
            assertNull("$kind", f.problem)
            assertEquals(kind, f.kind)
            assertEquals("RT09_V3.1", f.hardware)
            assertFalse(f.modified)
        }
    }

    @Test fun badFilesOfOurs() {
        val slots = listOf(FirmwareKind.RESCUE, FirmwareKind.FIRST)
        for (kind in slots + FirmwareKind.MAIN) {
            assertNull(ours(kind, "RT09_NF_x_1").problem)
            assertNotNull("$kind board", ours(kind, "RT09_NF_x_1", board = "RT09_V3.0").problem)
            assertNotNull("$kind cut", ours(kind, "RT09_NF_x_1", cut = 4).problem) // the image's own length no longer fits
            for (cut in 1..3) assertTrue("$kind $cut", ours(kind, "RT09_NF_x_1", cut = cut) { b -> // every length agrees, but no multiple of 4
                val n = b.size - cut - if (kind == FirmwareKind.MAIN) 0 else 0x400
                for (i in 0..3) b[(if (kind == FirmwareKind.MAIN) 4 else 8) + i] = (n shr (8 * i)).toByte()
            }.problem!!.contains("multiple of 4"))
            val bytes = ours(kind, "RT09_NF_x_1").bytes
            assertNotNull("$kind damaged", FirmwareFile(bytes.copyOf().also { it[0x450]++ }).problem)
            assertNotNull("$kind start", FirmwareFile(bytes.copyOf().also { it[0]++ }).problem)
            assertNotNull("$kind short", FirmwareFile(bytes.copyOf(bytes.size - 1)).problem)
        }
        for (kind in slots) for (at in listOf(0x02, 0x04, 0x06, 0x0C, 0x1E, 0x2A)) assertNotNull("$kind %x".format(at), ours(kind, "RT09_NF_x_1") { it[at]++ }.problem)
        assertNotNull(ours(FirmwareKind.MAIN, "RT09_NF_main_1") { it[0x0C]++ }.problem)
        assertNotNull(ours(FirmwareKind.MAIN, "HELLO_0.01").problem)
    }

    @Test fun whatGoesOnWhichFirmware() {
        val stock = FirmwareFile(asset(R09_CHAIN[0]))
        fun allowed(running: String) = listOf(stock, rescueFile, firstFile, mainFile).map { installRefusal(running, it) == null }
        assertEquals(listOf(true, true, true, false), allowed("RT09_3.10.22_260420"))
        assertEquals(listOf(true, true, true, false), allowed("RT09_3.10.22_ca0005"))
        assertEquals(listOf(true, true, true, true), allowed("RT09_NF_rescue_1"))
        assertEquals(listOf(false, false, false, false), allowed("RT09_NF_main_1"))
        assertNotNull(installRefusal("RT09_NF_rescue_1", FirmwareFile(asset(R09_CHAIN[1])))) // our patches of stock never ran from the rescue
    }

    @Test fun warningsWhereOurFirmwareIsInvolved() {
        val stock = FirmwareFile(asset(R09_CHAIN[0]))
        for (f in listOf(rescueFile, firstFile)) {
            assertTrue(installWarning("RT09_3.10.22_260420", f)!!.contains("no way back except through the rescue"))
            assertTrue(installWarning("RT09_NF_rescue_1", f)!!.contains("replaces the rescue itself"))
        }
        assertTrue(installWarning("RT09_NF_rescue_1", stock)!!.contains("replaces the rescue itself"))
        assertTrue(installWarning("RT09_NF_rescue_1", mainFile)!!.contains("within 15 minutes"))
        assertNull(installWarning("RT09_3.10.22_ca0001", stock)) // the usual text
        assertEquals(5, (1..5).map(::rescueRefusal).toSet().size)
    }

    @Test fun ourVersionTexts() {
        assertTrue(isRescue("RT09_NF_rescue_1") && !isMainFw("RT09_NF_rescue_1"))
        assertTrue(isMainFw("RT09_NF_main_258") && isMainFw("RT09_NF_first_1"))
        assertFalse(isOurs("RT09_3.10.22_260420") || isOurs("RY02_3.00.33_ca0010") || isOurs(null))
        assertEquals("RT09_NF_main_258", mainVersion(mapOf("build" to 258L)))
    }

    @Test fun firmwareFileChecks() {
        val vendor = FirmwareFile(image(0x0981))
        assertNull(vendor.problem)
        assertEquals("RY02_3.00.33_250117", vendor.version)
        assertEquals("RY02_V3.0", vendor.hardware)
        assertFalse(vendor.modified)
        assertFalse(vendor.unchecked)
        FirmwareFile(image(0x0901)).let { assertTrue(it.modified); assertTrue(it.unchecked) } // our builds up to ca0008
        FirmwareFile(image(0x0981, tag = "ca0009")).let { assertNull(it.problem); assertTrue(it.modified); assertFalse(it.unchecked) }

        val damaged = image(0x0981).also { it[0x460] = (it[0x460] + 1).toByte() }
        assertNotNull(FirmwareFile(damaged).problem)
        assertNotNull(FirmwareFile(ByteArray(100)).problem)
        assertNotNull(FirmwareFile(image(0x0981).copyOf(0x50 + 0x400 + 32)).problem) // cut short
    }
}
