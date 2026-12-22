package com.nsheremet.circa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** No A1 packet goes to an R09 unless this connection read our build's version (stock R09: A1 01 / 06 wipe calibration). */
class R09GateTest {
    @Test fun build() {
        assertNull(r09Build("RT09_3.10.22_260420"))
        assertEquals(1, r09Build("RT09_3.10.22_ca0001"))
        assertEquals(4, r09Build("RT09_3.10.22_ca0004"))
        assertNull(r09Build("RT09_3.10.21_ca0004"))
        assertNull(r09Build("RY02_3.00.33_ca0009"))
        assertNull(r09Build("RT09_3.10.22_ca0004x"))
        assertNull(r09Build("RY09_3.10.22_ca0004"))
        assertNull(r09Build(null))
    }

    @Test fun tempMetricByBuild() {
        assertEquals("biometric_skin_temp_c", tempMetric(r09Build("RT09_3.10.22_260420")))
        assertEquals("biometric_skin_temp_c", tempMetric(r09Build("RT09_3.10.22_ca0004")))
        assertEquals("biometric_skin_temp_raw_c", tempMetric(r09Build("RT09_3.10.22_ca0005")))
        assertEquals("biometric_skin_temp_raw_c", tempMetric(r09Build("RT09_3.10.22_ca0012")))
        assertEquals("biometric_skin_temp_c", tempMetric(r09Build("RY02_3.00.33_ca0010")))
        assertEquals("biometric_skin_temp_c", tempMetric(null))
    }

    @Test fun motionWatermarkPerRing() {
        assertEquals(500L, Prefs.motionSeqOf(null, 500L, ry02 = true))     // RY02: the value kept before per-ring watermarks
        assertEquals(0L, Prefs.motionSeqOf(null, 500L, ry02 = false))      // R09: its own log from the start, never the RY02's
        assertEquals(7L, Prefs.motionSeqOf(7L, 500L, ry02 = true))
        assertEquals(7L, Prefs.motionSeqOf(7L, 500L, ry02 = false))
    }

    @Test fun r09WearStateZeroIsNoVerdict() {
        // emu/test_r09_full.py test_wear_state_and_when_it_changed: (0, 0) in the first second of the first measurement
        val p = ColmiProtocol.buildPacket(byteArrayOf(0xA1.toByte(), 0x0F, 0, 0, 0, 0, 0))
        assertEquals(ColmiProtocol.WearState(null, null), ColmiProtocol.parseWearPacket(p))
    }
}
