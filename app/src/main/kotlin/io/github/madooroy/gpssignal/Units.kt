package io.github.madooroy.gpssignal

import kotlin.math.roundToInt

/** Accuracy shown as "±4 m" with "±13 ft" below, or the other way round for riders using imperial units. */
object Units {
    const val FEET_PER_METRE = 3.28084

    /** Rounded to a whole number; at least 1 */
    fun metres(m: Double): Int = m.roundToInt().coerceAtLeast(1)
    fun feet(m: Double): Int = (m * FEET_PER_METRE).roundToInt().coerceAtLeast(1)

    /** (main, unit, secondary) e.g. ("±4", "m", "±13 ft") */
    fun accuracy(m: Double, imperial: Boolean): Triple<String, String, String> =
        if (imperial) Triple("±${feet(m)}", "ft", "±${metres(m)} m") else Triple("±${metres(m)}", "m", "±${feet(m)} ft")

    /** Searching time as m:ss, or h:mm:ss from an hour */
    fun duration(seconds: Long): String =
        if (seconds >= 3600) String.format(java.util.Locale.US, "%d:%02d:%02d", seconds / 3600, seconds % 3600 / 60, seconds % 60)
        else String.format(java.util.Locale.US, "%d:%02d", seconds / 60, seconds % 60)

    /** Ride length as h:mm (or m:ss under an hour) */
    fun rideLength(seconds: Int): String =
        if (seconds >= 3600) String.format(java.util.Locale.US, "%d:%02d h", seconds / 3600, seconds % 3600 / 60)
        else String.format(java.util.Locale.US, "%d:%02d", seconds / 60, seconds % 60)
}
