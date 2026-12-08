package io.github.madooroy.gpssignal

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import timber.log.Timber
import java.util.Locale

/** What the fields show. */
data class GpsState(
    val running: Boolean = false,
    val permission: Boolean = true,
    /** Latest satellites (for the sky view); empty until the first report */
    val sats: List<Sat> = emptyList(),
    val summary: Summary? = null,
    /** Smoothed top-4 C/N0 (dB-Hz); null while searching */
    val signal: Double? = null,
    val level: SignalLevel = SignalLevel.SEARCHING,
    /** Android's fix accuracy (68 % radius), metres; null without a recent fix */
    val accuracy: Double? = null,
    /** elapsedRealtime when the current search began (monitor start or fix lost); null with a fix */
    val searchingSince: Long? = null,
    /** True while the status screen asks the GPS for fixes itself (desk test); otherwise passive only */
    val ownRequest: Boolean = false,
) {
    val fix: Boolean get() = level != SignalLevel.SEARCHING
}

/**
 * Reads the satellite data the Karoo's GPS already produces. **Passive only**: it never turns the GPS on (the probe
 * of 2026-12-08 showed GnssStatus arrives with a passive request while Karoo's GPS runs), so it costs next to no
 * battery. Runs while someone holds it ([acquire]/[release]): each GPS field on screen, a running ride, the status
 * screen. While the GPS is off the fields show Searching.
 *
 * Logs (tag GpsSignal): start/stop, level changes, and every 10 s a `SAT` summary line.
 */
@SuppressLint("MissingPermission")
class GnssMonitor private constructor(private val context: Context) {

    private val lm = context.getSystemService(LocationManager::class.java)
    private val _state = MutableStateFlow(GpsState())
    val state: StateFlow<GpsState> = _state.asStateFlow()

    private val holders = mutableSetOf<String>()
    private var thread: HandlerThread? = null
    private val smoother = SignalSmoother()
    private var lastLocationAt = 0L
    private var lastSummaryLog = 0L

    @Synchronized
    fun acquire(holder: String) {
        val wasEmpty = holders.isEmpty()
        holders += holder
        if (wasEmpty) {
            Timber.i("Monitor wanted by $holder")
            start()
        }
    }

    @Synchronized
    fun release(holder: String) {
        if (!holders.remove(holder)) return
        if (holders.isEmpty()) {
            Timber.i("Monitor no longer wanted (last: $holder)")
            stop()
        }
    }

    /** Started again by the service once a permission arrives (adb grant), and by field streams. */
    @Synchronized
    fun restartIfNeeded() {
        if (holders.isNotEmpty() && !_state.value.running) start()
    }

    /** Desk test from the status screen: ask the GPS for fixes ourselves (turns the GPS on). Not kept. */
    @Synchronized
    fun setOwnRequest(on: Boolean) {
        if (on == _state.value.ownRequest) return
        _state.update { it.copy(ownRequest = on) }
        Timber.i("Own GPS request ${if (on) "on (status screen test)" else "off: passive only"}")
        if (_state.value.running) {
            stop()
            start()
        }
    }

    fun hasPermission() =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun start() {
        val permitted = hasPermission()
        _state.update { it.copy(permission = permitted) }
        if (!permitted) {
            Timber.w("No ACCESS_FINE_LOCATION: open GPS Signal once and allow location (or grant it with adb)")
            return
        }
        val t = HandlerThread("gnss-monitor").also { it.start() }
        thread = t
        smoother.reset()
        try {
            val provider = if (_state.value.ownRequest) LocationManager.GPS_PROVIDER else LocationManager.PASSIVE_PROVIDER
            lm.requestLocationUpdates(provider, 1000L, 0f, locationListener, t.looper)
            lm.registerGnssStatusCallback(gnssCallback, Handler(t.looper))
            Timber.i("Monitor started ($provider)")
            _state.update {
                it.copy(running = true, searchingSince = SystemClock.elapsedRealtime(), level = SignalLevel.SEARCHING, signal = null)
            }
        } catch (e: Exception) {
            Timber.e(e, "Could not start the monitor")
            stopListeners()
        }
    }

    private fun stop() {
        stopListeners()
        _state.update { GpsState(permission = it.permission, ownRequest = it.ownRequest) }
        Timber.i("Monitor stopped")
    }

    private fun stopListeners() {
        runCatching { lm.removeUpdates(locationListener) }
        runCatching { lm.unregisterGnssStatusCallback(gnssCallback) }
        thread?.quitSafely()
        thread = null
    }

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onStopped() {
            Timber.i("GNSS stopped")
        }

        override fun onSatelliteStatusChanged(status: GnssStatus) {
            val sats = (0 until status.satelliteCount).map { i ->
                Sat(
                    constellation = status.getConstellationType(i),
                    svid = status.getSvid(i),
                    cn0 = status.getCn0DbHz(i),
                    elevation = status.getElevationDegrees(i),
                    azimuth = status.getAzimuthDegrees(i),
                    usedInFix = status.usedInFix(i),
                    carrierHz = if (status.hasCarrierFrequencyHz(i)) status.getCarrierFrequencyHz(i) else null,
                )
            }
            val summary = SatSummary.summarize(sats)
            val before = smoother.level
            val level = smoother.update(summary.top4Cn0, fix = summary.used > 0)
            val now = SystemClock.elapsedRealtime()
            // Android keeps the last accuracy; only show it while fixes are recent
            val accuracyFresh = now - lastLocationAt < 5_000
            _state.update {
                it.copy(
                    sats = sats,
                    summary = summary,
                    signal = smoother.smoothed,
                    level = level,
                    accuracy = if (level != SignalLevel.SEARCHING && accuracyFresh) it.accuracy else null,
                    searchingSince = if (level == SignalLevel.SEARCHING) (it.searchingSince ?: now) else null,
                )
            }
            if (level != before) Timber.i("Signal $before -> $level (${SatSummary.summaryLine(summary)})")
            if (now - lastSummaryLog >= 10_000) {
                lastSummaryLog = now
                val s = _state.value
                Timber.d(
                    "SAT ${SatSummary.summaryLine(summary)} | ${s.level} " +
                        "${s.signal?.let { String.format(Locale.US, "%.1f", it) } ?: "-"} acc ${s.accuracy ?: "-"}"
                )
            }
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            // Passive: fixes from the network provider (no satellites) must not count
            if (location.provider != LocationManager.GPS_PROVIDER) return
            lastLocationAt = SystemClock.elapsedRealtime()
            if (location.hasAccuracy()) _state.update { it.copy(accuracy = location.accuracy.toDouble()) }
        }

        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Android 8 still calls it")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    companion object {
        @Volatile
        private var instance: GnssMonitor? = null

        fun get(context: Context): GnssMonitor =
            instance ?: synchronized(this) {
                instance ?: GnssMonitor(context.applicationContext).also { instance = it }
            }
    }
}
