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
    /** Android 10+ only: location is allowed while in use but not "all the time", so nothing comes during a ride */
    val needsBackground: Boolean = false,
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
 * screen. While the GPS is off the fields show Searching (GNSS stopped, or no report for [STALE_MS]).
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
    private var listeners: Listeners? = null
    private val smoother = SignalSmoother()
    private var lastLocationAt = 0L
    private var lastStatusAt = 0L
    private var lastSummaryLog = 0L

    /**
     * Each start registers fresh listeners with their own generation. A report still queued on a stopped thread
     * belongs to an old generation and is dropped, so it cannot write into a fresh state (review, 2026-12-08).
     */
    private var generation = 0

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

    /** When the service goes, every holder it gave out goes with it, even if Karoo never stopped those views. */
    @Synchronized
    fun releaseAllExcept(keep: String) {
        val gone = holders.filter { it != keep }
        if (gone.isEmpty()) return
        holders.removeAll(gone.toSet())
        Timber.i("Released ${gone.size} holder(s) with the service")
        if (holders.isEmpty()) stop()
    }

    /** Started again by the service once a permission arrives (adb grant or the prompt), and by field streams. */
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

    /**
     * Called once a second by the service. With the Karoo's GPS off no reports come at all, so without this the
     * fields would keep the last reading (review, 2026-12-08): after [STALE_MS] without a report, show Searching.
     */
    @Synchronized
    fun checkStale(now: Long = SystemClock.elapsedRealtime()) {
        val s = _state.value
        if (s.running && s.level != SignalLevel.SEARCHING && now - lastStatusAt > STALE_MS) {
            Timber.i("No satellite report for ${(now - lastStatusAt) / 1000} s: GPS off? Searching")
            toSearching(now)
        }
    }

    fun hasPermission() =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** True on Android 10+ when "Allow all the time" is missing; never on Android 8/9 (Karoo 2), which has no such split */
    fun needsBackgroundPermission() =
        android.os.Build.VERSION.SDK_INT >= 29 &&
            context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED

    /** Re-read the permissions (after the status screen asked, or a settings change) so the fields show the right hint */
    @Synchronized
    fun refreshPermissions() {
        _state.update { it.copy(permission = hasPermission(), needsBackground = needsBackgroundPermission()) }
    }

    private fun start() {
        val permitted = hasPermission()
        val needsBackground = needsBackgroundPermission()
        _state.update { it.copy(permission = permitted, needsBackground = needsBackground) }
        if (permitted && needsBackground) {
            Timber.w("Location allowed only while in use: on Android 10+ nothing arrives during a ride; open GPS Signal and choose Allow all the time")
        }
        if (!permitted) {
            Timber.w("No ACCESS_FINE_LOCATION: open GPS Signal once and allow precise location (or grant it with adb)")
            return
        }
        val gen = ++generation
        val t = HandlerThread("gnss-monitor").also { it.start() }
        val l = Listeners(gen)
        thread = t
        listeners = l
        smoother.reset()
        val now = SystemClock.elapsedRealtime()
        lastStatusAt = now
        lastLocationAt = 0L
        // A fresh state: nothing from an earlier run carries over
        _state.value = GpsState(
            running = true, permission = true, needsBackground = needsBackground, ownRequest = _state.value.ownRequest,
            searchingSince = now,
        )
        try {
            val provider = if (_state.value.ownRequest) LocationManager.GPS_PROVIDER else LocationManager.PASSIVE_PROVIDER
            lm.requestLocationUpdates(provider, 1000L, 0f, l.location, t.looper)
            lm.registerGnssStatusCallback(l.gnss, Handler(t.looper))
            Timber.i("Monitor started ($provider)")
        } catch (e: Exception) {
            Timber.e(e, "Could not start the monitor")
            stopListeners()
            _state.update { it.copy(running = false, searchingSince = null) }
        }
    }

    private fun stop() {
        stopListeners()
        _state.value = GpsState(
            permission = _state.value.permission, needsBackground = _state.value.needsBackground,
            ownRequest = _state.value.ownRequest,
        )
        Timber.i("Monitor stopped")
    }

    private fun stopListeners() {
        generation++
        listeners?.let { l ->
            runCatching { lm.removeUpdates(l.location) }
            runCatching { lm.unregisterGnssStatusCallback(l.gnss) }
        }
        listeners = null
        thread?.quitSafely()
        thread = null
    }

    /** Back to Searching: no satellites, no accuracy, the search timer running. Caller holds the lock. */
    private fun toSearching(now: Long) {
        smoother.reset()
        _state.update {
            it.copy(
                sats = emptyList(), summary = null, signal = null, level = SignalLevel.SEARCHING, accuracy = null,
                searchingSince = it.searchingSince ?: now,
            )
        }
    }

    private inner class Listeners(private val gen: Int) {
        val gnss = object : GnssStatus.Callback() {
            override fun onStopped() {
                synchronized(this@GnssMonitor) {
                    if (gen != generation) return
                    Timber.i("GNSS stopped: Searching")
                    toSearching(SystemClock.elapsedRealtime())
                }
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
                synchronized(this@GnssMonitor) {
                    if (gen != generation) return
                    onReport(sats)
                }
            }
        }

        val location = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                // Passive: fixes from the network provider (no satellites) must not count
                if (location.provider != LocationManager.GPS_PROVIDER) return
                synchronized(this@GnssMonitor) {
                    if (gen != generation) return
                    lastLocationAt = SystemClock.elapsedRealtime()
                    // Not beside "Searching": the next satellite report brings it back once there is a fix again
                    if (location.hasAccuracy() && _state.value.level != SignalLevel.SEARCHING) {
                        _state.update { it.copy(accuracy = location.accuracy.toDouble()) }
                    }
                }
            }

            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("Android 8 still calls it")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
    }

    /** One satellite report. Caller holds the lock and has checked the generation. */
    private fun onReport(sats: List<Sat>) {
        val summary = SatSummary.summarize(sats)
        val before = smoother.level
        val level = smoother.update(summary.top4Cn0, fix = summary.used > 0)
        val now = SystemClock.elapsedRealtime()
        lastStatusAt = now
        // Android keeps the last accuracy; only show it while fixes are recent
        val accuracyFresh = now - lastLocationAt < ACCURACY_STALE_MS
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

    companion object {
        /** A satellite report older than this counts as gone */
        const val STALE_MS = 3_000L

        /** A fix older than this: accuracy no longer shown (looser, in case Karoo's GPS ever fixes less often) */
        const val ACCURACY_STALE_MS = 5_000L

        @Volatile
        private var instance: GnssMonitor? = null

        fun get(context: Context): GnssMonitor =
            instance ?: synchronized(this) {
                instance ?: GnssMonitor(context.applicationContext).also { instance = it }
            }
    }
}
