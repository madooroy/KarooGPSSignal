package io.github.madooroy.gpssignal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SatSummaryTest {
    private fun sat(c: Int, id: Int, cn0: Float, used: Boolean, hz: Float? = null, eph: Boolean = used, alm: Boolean = false) =
        Sat(
            constellation = c, svid = id, cn0 = cn0, elevation = 40f, azimuth = 100f, usedInFix = used, carrierHz = hz,
            hasEphemeris = eph, hasAlmanac = alm,
        )

    @Test
    fun emptyReportIsSearching() {
        val s = SatSummary.summarize(emptyList())
        assertEquals(0, s.inView)
        assertEquals(0, s.used)
        assertNull(s.meanCn0Used)
        assertNull(s.top4Cn0)
        assertEquals("used 0/0 cn0 used - top4 - max - eph 0", SatSummary.summaryLine(s))
    }

    @Test
    fun countsAndAveragesPerConstellation() {
        val sats = listOf(
            sat(3, 7, 30f, true),   // GLONASS listed after GPS whatever the order
            sat(1, 12, 40f, true),
            sat(1, 15, 36f, true),
            sat(1, 2, 20f, false),
            sat(1, 30, 0f, false),  // in view, not tracked
            sat(4, 193, 25f, false),
        )
        val s = SatSummary.summarize(sats)
        assertEquals(6, s.inView)
        assertEquals(3, s.used)
        assertEquals(listOf(Triple("GPS", 2, 4), Triple("GLO", 1, 1), Triple("QZS", 0, 1)), s.byConstellation)
        assertEquals((30 + 40 + 36) / 3.0, s.meanCn0Used!!, 1e-9)
        assertEquals((40 + 36 + 30 + 25) / 4.0, s.top4Cn0!!, 1e-9) // untracked 0 dB-Hz never counts
        assertEquals(40.0, s.maxCn0!!, 1e-9)
        assertEquals(
            "used 3/6 [GPS 2/4 GLO 1/1 QZS 0/1] cn0 used 35.3 top4 32.8 max 40.0 eph 3",
            SatSummary.summaryLine(s),
        )
    }

    @Test
    fun bandFromCarrierFrequency() {
        assertEquals("L1", SatSummary.band(1575.42e6f))
        assertEquals("L1", SatSummary.band(1602.0e6f))  // GLONASS L1
        assertEquals("L5", SatSummary.band(1176.45e6f))
        assertNull(SatSummary.band(null))
        assertNull(SatSummary.band(0f))
        val s = SatSummary.summarize(listOf(sat(1, 3, 38f, true, 1575.42e6f), sat(1, 3, 35f, true, 1176.45e6f)))
        assertEquals(1, s.lowBand)
    }

    @Test
    fun detailLineListsUsedFirst() {
        val line = SatSummary.detailLine(listOf(sat(1, 2, 20f, false), sat(6, 11, 33.4f, true, 1575.42e6f)))
        assertEquals("GAL11*33 e40 a100 L1; GPS2-20 e40 a100", line)
    }

    @Test
    fun garminStages() {
        assertEquals(SatStage.SEARCHING, SatSummary.stage(sat(1, 1, 0f, false)))
        assertEquals(SatStage.COLLECTING, SatSummary.stage(sat(1, 2, 25f, false, eph = false)))
        assertEquals(SatStage.READY, SatSummary.stage(sat(1, 3, 25f, false, eph = true)))
        assertEquals(SatStage.USED, SatSummary.stage(sat(1, 4, 35f, true)))
        val line = SatSummary.detailLine(
            listOf(sat(1, 1, 0f, false, alm = true), sat(1, 2, 25f, false), sat(1, 3, 28f, false, eph = true), sat(1, 4, 35f, true)),
        )
        assertEquals("GPS4*35 e40 a100; GPS3+28 e40 a100; GPS2-25 e40 a100; GPS1 0 e40 a100A", line)
    }

    @Test
    fun ggaPositionIsBlanked() {
        val gga = "\$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47"
        assertEquals("\$GPGGA,123519,,,,,1,08,0.9,545.4,M,46.9,M,,*47", Nmea.blankPosition(gga))
    }
}
