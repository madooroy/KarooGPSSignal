package io.github.madooroy.gpssignal

/**
 * How good the GPS signal is, from the mean C/N0 of the four strongest satellites (dB-Hz). Thresholds from the
 * probe on a Karoo 2 (2026-12-08): indoors by a window the top four were about 21-33 dB-Hz, outside about 38-40
 * (peak 42.6). Not tied to accuracy, which lags (see CLAUDE.md). Bars and words carry the meaning, not colour alone.
 */
enum class SignalLevel(val bars: Int) {
    SEARCHING(0), POOR(1), WEAK(2), FAIR(3), GOOD(4), EXCELLENT(5);

    companion object {
        /** Lower bound (dB-Hz) of POOR, WEAK, FAIR, GOOD, EXCELLENT */
        val LOWER_BOUNDS = doubleArrayOf(0.0, 24.0, 29.0, 34.0, 39.0)

        fun of(top4: Double): SignalLevel {
            var level = POOR
            for (i in LOWER_BOUNDS.indices) if (top4 >= LOWER_BOUNDS[i]) level = values()[i + 1]
            return level
        }

        fun lowerBound(level: SignalLevel): Double = if (level == SEARCHING) 0.0 else LOWER_BOUNDS[level.bars - 1]
    }
}

/**
 * Turns one report a second into a steady level: the top-4 C/N0 is smoothed (exponential, [alpha]), a level is only
 * left when the smoothed value is [hysteresis] dB beyond its edge, so a value sitting on a threshold does not make the
 * bars flicker, and "Searching" needs [lostAfter] reports in a row without a fix (a bridge does not blank the field).
 */
class SignalSmoother(
    private val alpha: Double = 0.3,
    private val hysteresis: Double = 1.0,
    private val lostAfter: Int = 3,
) {
    var smoothed: Double? = null
        private set
    var level: SignalLevel = SignalLevel.SEARCHING
        private set
    private var noFix = 0

    /** [top4]: mean C/N0 of the four strongest satellites, or null; [fix]: satellites used in a fix. */
    fun update(top4: Double?, fix: Boolean): SignalLevel {
        if (!fix || top4 == null) {
            noFix++
            if (noFix >= lostAfter || level == SignalLevel.SEARCHING) {
                level = SignalLevel.SEARCHING
                smoothed = null
            }
            return level
        }
        noFix = 0
        val s = smoothed?.let { it + alpha * (top4 - it) } ?: top4
        smoothed = s
        if (level == SignalLevel.SEARCHING) {
            level = SignalLevel.of(s)
            return level
        }
        // Step up while clearly above the next level's edge, down while clearly below this level's edge
        val all = SignalLevel.values()
        var l = level
        while (l != SignalLevel.EXCELLENT && s >= SignalLevel.lowerBound(all[l.ordinal + 1]) + hysteresis) l = all[l.ordinal + 1]
        while (l != SignalLevel.POOR && s < SignalLevel.lowerBound(l) - hysteresis) l = all[l.ordinal - 1]
        level = l
        return level
    }

    fun reset() {
        smoothed = null
        level = SignalLevel.SEARCHING
        noFix = 0
    }
}
