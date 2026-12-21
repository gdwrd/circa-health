package com.nsheremet.circa

import com.nsheremet.circa.ColmiProtocol.BatteryStatus
import com.nsheremet.circa.ColmiProtocol.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RingChoiceTest {
    private val now = 10 * 3_600_000L
    private val ok = BatteryStatus(80, false)
    private val charging = BatteryStatus(80, true)
    private val recent = listOf(HrSample(now - 10 * 60_000L, 62))

    @Test fun oneRing() {
        assertEquals(listOf("A"), ringOrder("A", emptyList()))
        assertEquals(listOf("A"), ringOrder("A", listOf("A")))
    }

    @Test fun activeFirstThenListOrder() = assertEquals(listOf("B", "A", "C"), ringOrder("B", listOf("A", "B", "C")))

    @Test fun activeRingWorn() {
        assertTrue(ringWorn(ok, true, emptyList(), now))
        assertEquals("A" to false, activeAfter("A", false, "A"))
    }

    @Test fun activeChargingOtherWorn() {
        assertFalse(ringWorn(charging, true, recent, now))
        assertTrue(ringWorn(ok, null, recent, now))
        assertEquals("B" to false, activeAfter("A", false, "B"))
    }

    // Unreachable active ring: the run reads the next ring in order, which is worn.
    @Test fun activeUnreachableOtherWorn() {
        assertEquals("B", ringOrder("A", listOf("A", "B"))[1])
        assertTrue(ringWorn(null, null, recent, now))   // no battery reply counts as not charging
        assertEquals("B" to false, activeAfter("A", false, "B"))
    }

    // No ring worn: the loop never stops early, so every ring is read and activeAfter is never called.
    @Test fun noRingWorn() {
        assertFalse(ringWorn(ok, false, recent, now))                                  // wear state wins over pulse
        assertFalse(ringWorn(ok, null, emptyList(), now))
        assertFalse(ringWorn(ok, null, listOf(HrSample(now - 31 * 60_000L, 60)), now)) // too old
        assertFalse(ringWorn(ok, null, listOf(HrSample(now - 5 * 60_000L, 0)), now))   // pulse 0 = no reading
        assertEquals(listOf("A", "B"), ringOrder("A", listOf("B", "A")))
    }

    @Test fun handPickedNotWornStaysActive() = assertEquals("A" to true, activeAfter("A", true, "B"))

    @Test fun handPickedOnceWornClearsFlag() = assertEquals("A" to false, activeAfter("A", true, "A"))
}
