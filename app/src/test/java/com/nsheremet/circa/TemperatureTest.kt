package com.nsheremet.circa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** BC 25 temperature history in the documented layout (Gadgetbridge; not yet seen from a ring). */
class TemperatureTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val today = Calendar.getInstance(utc).apply { clear(); set(2026, Calendar.DECEMBER, 19) }
    private fun reply(payload: ByteArray) =
        byteArrayOf(0xBC.toByte(), 0x25, (payload.size and 0xff).toByte(), (payload.size shr 8).toByte(), 0, 0) + payload
    private fun record(daysAgo: Int, slots: Map<Int, Int>) =
        byteArrayOf(daysAgo.toByte(), 0x1E) + ByteArray(48) { (slots[it] ?: 0).toByte() }

    @Test fun twoDays() {
        val got = ColmiProtocol.parseTemperaturePacket(reply(record(1, mapOf(0 to 150, 47 to 155)) + record(0, mapOf(3 to 160))), today)!!
        val day = today.timeInMillis
        assertEquals(
            listOf(
                ColmiProtocol.TempSample(day - 86_400_000L, 35.0),
                ColmiProtocol.TempSample(day - 86_400_000L + 47 * 1_800_000L, 35.5),
                ColmiProtocol.TempSample(day + 3 * 1_800_000L, 36.0),
            ),
            got,
        )
    }

    /** The R09 (RT09_3.10.22) on 2026-12-20: one complete reply per day, yesterday first; the sync parses each. */
    @Test fun realRepliesOnePerDay() {
        fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val replies = listOf(
            "bc253200493b011e00000000000000000000000000000000000000000000000000000000000000a6a09da3a2a7a6a7a8a39fa0a59ea7a8a1",
            "bc253200a337001ea6a8a7a2a7a6a7a8a8a9a9a8a9a9a9a9a9a9a7a09ba7a5a29fa6c4000000000000000000000000000000000000000000",
        ).map(::hex)
        val day = Calendar.getInstance(utc).apply { clear(); set(2026, Calendar.DECEMBER, 20) }
        val (yesterday, today) = replies.map { ColmiProtocol.parseTemperaturePacket(it, day)!! }
        val midnight = day.timeInMillis
        assertEquals(17, yesterday.size)
        assertEquals(midnight - 86_400_000L + 31 * 1_800_000L, yesterday.first().timestampMs)
        assertEquals(36.6, yesterday.first().celsius, 1e-9)
        assertEquals(midnight - 86_400_000L + 47 * 1_800_000L, yesterday.last().timestampMs)
        assertEquals(27, today.size)
        assertEquals(midnight, today.first().timestampMs)
        assertEquals(midnight + 26 * 1_800_000L, today.last().timestampMs)
        assertEquals(39.6, today.last().celsius, 1e-9)
    }

    @Test fun shortPayloadIsNoData() {
        assertTrue(ColmiProtocol.parseTemperaturePacket(reply(byteArrayOf(0x00, 0x1E)), today)!!.isEmpty())
    }

    @Test fun badMarker() {
        val r = record(0, mapOf(1 to 150)).also { it[1] = 0x20 }
        assertNull(ColmiProtocol.parseTemperaturePacket(reply(r), today))
    }

    @Test fun requests() {
        assertEquals(listOf(0xBC, 0x25, 0x01, 0x00, 0x3E, 0x81, 0x02), ColmiProtocol.temperatureRequest().map { it.toInt() and 0xff })
        assertEquals(listOf(0x2C, 0x02, 0x01, 0x1E), ColmiProtocol.autoLogOnRequest(0x2C, 0x1E).take(4).map { it.toInt() and 0xff })
        assertEquals(listOf(0x3A, 0x03, 0x02, 0x01), ColmiProtocol.tempLogOnRequest().take(4).map { it.toInt() and 0xff })
    }
}
