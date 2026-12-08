package io.github.madooroy.gpssignal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalHistoryTest {
    @Test
    fun rollingWindowBeforeARide() {
        val h = SignalHistory(rollingSeconds = 3)
        listOf(30.0, 31.0, null, 33.0).forEach { h.addSecond(it, recording = false) }
        assertFalse(h.showsRide())
        assertEquals(listOf(31.0, null, 33.0), h.columns(10))
    }

    @Test
    fun rollingWindowStartsAfresh() {
        val h = SignalHistory()
        h.addSecond(30.0, false)
        h.clearRolling()
        h.addSecond(35.0, false)
        assertEquals(listOf(35.0), h.columns(10))
    }

    @Test
    fun rideCountsOnlyRecordingSeconds() {
        val h = SignalHistory()
        h.addSecond(20.0, false)
        h.startRide()
        h.addSecond(30.0, true)
        h.addSecond(31.0, false) // paused
        h.addSecond(null, true)
        assertTrue(h.showsRide())
        assertEquals(listOf(30.0, null), h.columns(10))
        h.endRide()
        assertTrue(h.showsRide()) // last ride stays shown
        assertEquals(2, h.seconds())
    }

    @Test
    fun columnsAverageTheirSeconds() {
        val cols = SignalHistory.columns(listOf(10.0, 20.0, null, null, 30.0, 50.0), 3)
        assertEquals(15.0, cols[0]!!, 1e-9)
        assertNull(cols[1])
        assertEquals(40.0, cols[2]!!, 1e-9)
        assertEquals(100, SignalHistory.columns(List(3600) { 35.0 }, 100).size)
    }

    @Test
    fun rideStats() {
        val s = RideSignalStats.of(listOf(40.0, 30.0, null, 20.0))
        assertEquals(4, s.seconds)
        assertEquals(30.0, s.averageSignal!!, 1e-9)
        assertEquals(2, s.weakSeconds) // no fix and 20 dB-Hz; Fair starts at 29
    }

    @Test
    fun units() {
        assertEquals(Triple("±4", "m", "±13 ft"), Units.accuracy(3.9, imperial = false))
        assertEquals(Triple("±13", "ft", "±4 m"), Units.accuracy(3.9, imperial = true))
        assertEquals(Triple("±1", "m", "±1 ft"), Units.accuracy(0.4, imperial = false))
        assertEquals("0:41", Units.duration(41))
        assertEquals("2:05", Units.duration(125))
        assertEquals("1:15:12", Units.duration(4512))
    }
}
