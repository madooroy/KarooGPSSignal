package io.github.madooroy.gpssignal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SignalLevelTest {
    @Test
    fun thresholdsFromTheProbe() {
        assertEquals(SignalLevel.POOR, SignalLevel.of(18.0))
        assertEquals(SignalLevel.WEAK, SignalLevel.of(27.0))   // indoors by a window, 2026-12-08
        assertEquals(SignalLevel.FAIR, SignalLevel.of(32.0))
        assertEquals(SignalLevel.GOOD, SignalLevel.of(38.0))   // outside, Karoo 2
        assertEquals(SignalLevel.EXCELLENT, SignalLevel.of(40.0))
        assertEquals(SignalLevel.GOOD, SignalLevel.of(34.0))   // a lower bound belongs to the higher level
        assertEquals(SignalLevel.FAIR, SignalLevel.of(33.99))
    }

    @Test
    fun firstFixSetsTheLevelAtOnce() {
        val s = SignalSmoother()
        assertEquals(SignalLevel.SEARCHING, s.update(null, fix = false))
        assertEquals(SignalLevel.GOOD, s.update(38.0, fix = true))
    }

    @Test
    fun noFlickerOnAThreshold() {
        val s = SignalSmoother(alpha = 1.0) // no smoothing, to test the hysteresis alone
        s.update(33.0, true)
        assertEquals(SignalLevel.FAIR, s.level)
        assertEquals(SignalLevel.FAIR, s.update(34.5, true))   // above 34, not by 1 dB
        assertEquals(SignalLevel.GOOD, s.update(35.0, true))
        assertEquals(SignalLevel.GOOD, s.update(33.5, true))   // below 34, not by 1 dB
        assertEquals(SignalLevel.FAIR, s.update(32.9, true))
        assertEquals(SignalLevel.POOR, s.update(20.0, true))
        assertEquals(SignalLevel.WEAK, s.update(27.0, true))
    }

    @Test
    fun aBigJumpMovesSeveralLevels() {
        val s = SignalSmoother(alpha = 1.0)
        s.update(20.0, true)
        assertEquals(SignalLevel.EXCELLENT, s.update(42.0, true))
        assertEquals(SignalLevel.POOR, s.update(15.0, true))
    }

    @Test
    fun searchingOnlyAfterThreeReportsWithoutFix() {
        val s = SignalSmoother()
        s.update(38.0, true)
        assertEquals(SignalLevel.GOOD, s.update(null, false))
        assertEquals(SignalLevel.GOOD, s.update(null, false))
        assertEquals(SignalLevel.SEARCHING, s.update(null, false))
        assertNull(s.smoothed)
    }

    @Test
    fun smoothingFollowsSlowly() {
        val s = SignalSmoother(alpha = 0.3)
        s.update(30.0, true)
        s.update(40.0, true)
        assertEquals(33.0, s.smoothed!!, 1e-9)
    }
}
