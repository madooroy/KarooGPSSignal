package io.github.madooroy.gpssignal

import java.util.Locale
import kotlin.math.roundToInt

/** One satellite as Android's GnssStatus reports it, copied out so the summary is plain Kotlin (and testable). */
data class Sat(
    /** GnssStatus.CONSTELLATION_* value */
    val constellation: Int,
    val svid: Int,
    /** Carrier-to-noise density, dB-Hz; 0 when not tracked */
    val cn0: Float,
    val elevation: Float,
    val azimuth: Float,
    val usedInFix: Boolean,
    /** Carrier frequency, when the chip reports it (tells L1 from L5) */
    val carrierHz: Float? = null,
    /** The satellite's own orbit data (ephemeris) has been received: it can be used for a fix */
    val hasEphemeris: Boolean = false,
    /** Almanac (rough orbits of the whole constellation) known for it */
    val hasAlmanac: Boolean = false,
)

/**
 * The stages of Garmin's classic satellite page: no bar while searching, a hollow bar while the receiver is collecting
 * the satellite's data, a solid bar once it can be used.
 */
enum class SatStage(val mark: Char) {
    /** In view (from the almanac) but not tracked: C/N0 0 */
    SEARCHING(' '),
    /** Tracked, orbit data not yet received */
    COLLECTING('-'),
    /** Tracked with orbit data, not used in the fix */
    READY('+'),
    /** Used in the fix */
    USED('*'),
}

/** What one GnssStatus callback adds up to. */
data class Summary(
    val inView: Int,
    val used: Int,
    /** Constellation name to (used, in view), in a fixed order, only constellations that were seen */
    val byConstellation: List<Triple<String, Int, Int>>,
    /** Mean C/N0 of the satellites used in the fix, dB-Hz; null if none used */
    val meanCn0Used: Double?,
    /** Mean C/N0 of the four strongest satellites (the figure GPS chips are often judged by); null if none */
    val top4Cn0: Double?,
    val maxCn0: Double?,
    /** Satellites reported on the lower band (L5 / E5a / B2a), Karoo 3 only */
    val lowBand: Int,
    /** Satellites whose orbit data (ephemeris) has been received */
    val withEphemeris: Int = 0,
)

object SatSummary {
    // GnssStatus.CONSTELLATION_* values (stable across Android versions)
    private val NAMES = linkedMapOf(
        1 to "GPS", 3 to "GLO", 6 to "GAL", 5 to "BDS", 4 to "QZS", 2 to "SBAS", 7 to "IRN", 0 to "UNK",
    )

    fun constellationName(c: Int): String = NAMES[c] ?: "C$c"

    /** "L5" for the 1.1-1.3 GHz band, "L1" for 1.5-1.6 GHz, null if the frequency is not reported */
    fun band(carrierHz: Float?): String? = when {
        carrierHz == null || carrierHz <= 0f -> null
        carrierHz < 1.3e9f -> "L5"
        else -> "L1"
    }

    fun stage(sat: Sat): SatStage = when {
        sat.usedInFix -> SatStage.USED
        sat.cn0 <= 0f -> SatStage.SEARCHING
        sat.hasEphemeris -> SatStage.READY
        else -> SatStage.COLLECTING
    }

    fun summarize(sats: List<Sat>): Summary {
        val tracked = sats.filter { it.cn0 > 0f }.map { it.cn0.toDouble() }.sortedDescending()
        val usedCn0 = sats.filter { it.usedInFix }.map { it.cn0.toDouble() }
        val order = NAMES.keys.toList()
        val byC = sats.groupBy { it.constellation }
            .toList()
            .sortedBy { (c, _) -> order.indexOf(c).let { if (it < 0) 99 else it } }
            .map { (c, list) -> Triple(constellationName(c), list.count { it.usedInFix }, list.size) }
        return Summary(
            inView = sats.size,
            used = sats.count { it.usedInFix },
            byConstellation = byC,
            meanCn0Used = usedCn0.takeIf { it.isNotEmpty() }?.average(),
            top4Cn0 = tracked.take(4).takeIf { it.isNotEmpty() }?.average(),
            maxCn0 = tracked.firstOrNull(),
            lowBand = sats.count { band(it.carrierHz) == "L5" },
            withEphemeris = sats.count { it.hasEphemeris },
        )
    }

    /** One short log line per second, e.g. `used 9/14 [GPS 6/8 GLO 3/5 QZS 0/1] cn0 used 31.2 top4 38.5 max 41.0` */
    fun summaryLine(s: Summary): String = buildString {
        append("used ").append(s.used).append('/').append(s.inView)
        if (s.byConstellation.isNotEmpty()) {
            append(" [")
            append(s.byConstellation.joinToString(" ") { (n, u, v) -> "$n $u/$v" })
            append(']')
        }
        append(" cn0 used ").append(fmt(s.meanCn0Used))
        append(" top4 ").append(fmt(s.top4Cn0))
        append(" max ").append(fmt(s.maxCn0))
        if (s.lowBand > 0) append(" L5 ").append(s.lowBand)
        append(" eph ").append(s.withEphemeris)
    }

    /**
     * Every satellite, for the detailed line every 10 s: `GPS12*41 e45 a120 L1`. The mark after the number is the
     * [SatStage]: `*` used, `+` ready (orbit data, not used), `-` collecting, space searching; `A` after the azimuth
     * when the almanac is known.
     */
    fun detailLine(sats: List<Sat>): String =
        sats.sortedWith(compareByDescending<Sat> { stage(it).ordinal }.thenByDescending { it.cn0 })
            .joinToString("; ") { sat ->
                buildString {
                    append(constellationName(sat.constellation)).append(sat.svid)
                    append(stage(sat).mark)
                    append(sat.cn0.roundToInt())
                    append(" e").append(sat.elevation.roundToInt())
                    append(" a").append(sat.azimuth.roundToInt())
                    if (sat.hasAlmanac) append('A')
                    band(sat.carrierHz)?.let { append(' ').append(it) }
                }
            }

    private fun fmt(v: Double?) = if (v == null) "-" else String.format(Locale.US, "%.1f", v)
}

object Nmea {
    /**
     * GGA fields 2-5 are latitude and longitude: blank them so logs can be shared without the position.
     * (The checksum is left as it was, so it no longer matches; these lines are only for reading.)
     */
    fun blankPosition(gga: String): String {
        val parts = gga.split(',').toMutableList()
        for (i in 2..5) if (i < parts.size) parts[i] = ""
        return parts.joinToString(",")
    }
}
