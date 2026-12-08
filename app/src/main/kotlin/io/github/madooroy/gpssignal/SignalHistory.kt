package io.github.madooroy.gpssignal

/**
 * One value a second (smoothed top-4 C/N0, or null without a fix) for the "Signal on this ride" strip and the
 * ride file: the whole ride while one is recording, and a rolling window otherwise, so the strip shows something
 * before the ride starts. Thread-safe.
 */
class SignalHistory(private val rollingSeconds: Int = 600) {
    private val rolling = ArrayDeque<Double?>()
    private val ride = ArrayList<Double?>()
    @Volatile
    var rideActive = false
        private set

    @Synchronized
    fun startRide() {
        ride.clear()
        rideActive = true
    }

    /** Forget the rolling window (the monitor starts again after a break: old readings must not join new ones). */
    @Synchronized
    fun clearRolling() {
        rolling.clear()
    }

    /** The ride's values stay (shown as the last ride until the next ride starts). */
    @Synchronized
    fun endRide() {
        rideActive = false
    }

    /** [recording]: the ride is recording (not paused); only then does a second count for the ride. */
    @Synchronized
    fun addSecond(value: Double?, recording: Boolean) {
        rolling.addLast(value)
        while (rolling.size > rollingSeconds) rolling.removeFirst()
        if (rideActive && recording) ride.add(value)
    }

    /** True if the strip shows the ride (a ride is running or has run), false for the rolling window. */
    @Synchronized
    fun showsRide(): Boolean = rideActive || ride.isNotEmpty()

    @Synchronized
    fun seconds(): Int = if (showsRide()) ride.size else rolling.size

    /**
     * The values spread over [n] columns, each the mean of its seconds (null where none had a fix). Fewer seconds
     * than columns: one column a second, the rest left out (the strip fills from the left).
     */
    @Synchronized
    fun columns(n: Int): List<Double?> = Companion.columns(if (showsRide()) ride else rolling.toList(), n)

    @Synchronized
    fun rideStats(): RideSignalStats = RideSignalStats.of(ride)

    companion object {
        fun columns(values: List<Double?>, n: Int): List<Double?> {
            if (n <= 0 || values.isEmpty()) return emptyList()
            if (values.size <= n) return values.toList()
            return (0 until n).map { c ->
                val from = (c.toLong() * values.size / n).toInt()
                val to = ((c + 1).toLong() * values.size / n).toInt().coerceAtLeast(from + 1)
                values.subList(from, to).filterNotNull().takeIf { it.isNotEmpty() }?.average()
            }
        }
    }
}

/** For the ride file's session: mean signal over seconds with a fix, and seconds weak (below Fair) or without a fix. */
data class RideSignalStats(val seconds: Int, val averageSignal: Double?, val weakSeconds: Int) {
    companion object {
        fun of(values: List<Double?>): RideSignalStats {
            val withFix = values.filterNotNull()
            val fair = SignalLevel.lowerBound(SignalLevel.FAIR)
            return RideSignalStats(
                seconds = values.size,
                averageSignal = withFix.takeIf { it.isNotEmpty() }?.average(),
                weakSeconds = values.count { it == null || it < fair },
            )
        }
    }
}
