package io.github.madooroy.gpssignal

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.OnNmeaMessageListener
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

/** What the probe knows right now; shown on the status screen and behind the GPS Sats field. */
data class ProbeState(
    val running: Boolean = false,
    val permission: Boolean = false,
    val gnssStarted: Boolean = false,
    val summary: Summary? = null,
    /** Android's own fix accuracy (68 % radius), metres */
    val androidAccuracy: Float? = null,
    /** Karoo's LOC_ACCURACY from its LOCATION stream, as received (unit to be found out) */
    val karooAccuracy: Double? = null,
    /** Karoo's LOCATION stream state: Streaming, Searching, NotAvailable, Idle */
    val karooStream: String? = null,
    val ttffMs: Int? = null,
    val callbacks: Long = 0,
    val mode: ProbeMode = ProbeMode.OWN,
)

/**
 * How the probe gets satellite data.
 * - OWN: asks the GPS for a fix every second itself, so the GPS is on whenever the probe runs (home screen too).
 * - PASSIVE: asks only for fixes some other app already caused (Karoo's ride app). Never turns the GPS on. The
 *   question for the probe: does GnssStatus still arrive this way while a ride page is open or a ride recording?
 */
enum class ProbeMode(val label: String) { OWN("own 1 s request"), PASSIVE("passive (Karoo's GPS only)") }

/**
 * Plan step 1: log what the Karoo's GPS reports, to design the real fields around real numbers.
 *
 * GnssStatus (satellites, C/N0, constellations, used in fix) is only delivered while some app of ours asks for
 * location updates, so the probe asks the GPS provider for one fix a second while it runs. It runs while anyone
 * holds it ([acquire]/[release]): the extension service holds it as long as Karoo keeps the service, the status
 * screen while it is open.
 *
 * Logged (tag GpsSignal, and the daily file):
 * - `SAT ...` once a second: used/in view per constellation, C/N0 figures, Android and Karoo accuracy.
 * - `SATS ...` every 10 s: every satellite.
 * - `LOC ...` every 10 s: Android's fix (accuracy, speed, altitude, extras), never the position itself.
 * - `NMEA ...` every 10 s: the latest GGA and GSA sentences (fix quality, HDOP), position fields blanked.
 * - start/stop/first fix events, and Karoo's LOCATION stream (logged by the service).
 */
@SuppressLint("MissingPermission")
class GnssProbe private constructor(private val context: Context) {

    private val lm = context.getSystemService(LocationManager::class.java)
    private val prefs = context.getSharedPreferences("probe", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(
        ProbeState(mode = runCatching { ProbeMode.valueOf(prefs.getString("mode", null) ?: "OWN") }.getOrDefault(ProbeMode.OWN))
    )
    val state: StateFlow<ProbeState> = _state.asStateFlow()

    private val holders = mutableSetOf<String>()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    private var lastSummaryLog = 0L
    private var lastDetailLog = 0L
    private var lastLocLog = 0L
    private var lastNmeaLog = 0L
    private var lastGga: String? = null
    private var lastGsa: String? = null
    private var startedAt = 0L
    private var firstFixLogged = false

    @Synchronized
    fun acquire(holder: String) {
        val wasEmpty = holders.isEmpty()
        holders += holder
        Timber.i("Probe acquired by $holder (holders: $holders)")
        if (wasEmpty || !_state.value.running) start()
    }

    @Synchronized
    fun release(holder: String) {
        holders -= holder
        Timber.i("Probe released by $holder (holders: $holders)")
        if (holders.isEmpty()) stop()
    }

    /** Called again by the status screen after the permission is granted. */
    @Synchronized
    fun restartIfNeeded() {
        if (holders.isNotEmpty() && !_state.value.running) start()
    }

    /** Switch between own request and passive; kept across restarts. Restarts the listeners if running. */
    @Synchronized
    fun setMode(mode: ProbeMode) {
        if (mode == _state.value.mode) return
        prefs.edit().putString("mode", mode.name).apply()
        Timber.i("Probe mode: ${mode.label}")
        val wasRunning = _state.value.running
        if (wasRunning) stop()
        _state.update { it.copy(mode = mode, summary = null, androidAccuracy = null, ttffMs = null) }
        if (wasRunning || holders.isNotEmpty()) start()
    }

    fun hasPermission() =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Set by the service from Karoo's LOCATION stream. */
    fun setKaroo(stream: String, accuracy: Double?) {
        _state.update { it.copy(karooStream = stream, karooAccuracy = accuracy ?: it.karooAccuracy) }
    }

    private fun start() {
        val permitted = hasPermission()
        _state.update { it.copy(permission = permitted) }
        if (!permitted) {
            Timber.w("No ACCESS_FINE_LOCATION: satellite data unavailable. Grant it with adb or on the status screen")
            return
        }
        val providerOn = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        Timber.i("Starting probe: GPS provider enabled=$providerOn, all providers=${lm.allProviders}")
        val t = HandlerThread("gnss-probe").also { it.start() }
        val h = Handler(t.looper)
        thread = t
        handler = h
        startedAt = SystemClock.elapsedRealtime()
        firstFixLogged = false
        try {
            val provider = if (_state.value.mode == ProbeMode.PASSIVE) LocationManager.PASSIVE_PROVIDER else LocationManager.GPS_PROVIDER
            Timber.i("Probe mode: ${_state.value.mode.label}; requesting $provider")
            lm.requestLocationUpdates(provider, 1000L, 0f, locationListener, t.looper)
            val gnssOk = lm.registerGnssStatusCallback(gnssCallback, h)
            val nmeaOk = lm.addNmeaListener(nmeaListener, h)
            Timber.i("Registered: GnssStatus callback=$gnssOk, NMEA listener=$nmeaOk")
            _state.update { it.copy(running = true) }
        } catch (e: Exception) {
            Timber.e(e, "Could not start the probe")
            stopListeners()
        }
    }

    private fun stop() {
        Timber.i("Stopping probe")
        stopListeners()
        _state.update { it.copy(running = false, gnssStarted = false) }
    }

    private fun stopListeners() {
        runCatching { lm.removeUpdates(locationListener) }
        runCatching { lm.unregisterGnssStatusCallback(gnssCallback) }
        runCatching { lm.removeNmeaListener(nmeaListener) }
        thread?.quitSafely()
        thread = null
        handler = null
    }

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onStarted() {
            Timber.i("GNSS started")
            _state.update { it.copy(gnssStarted = true) }
        }

        override fun onStopped() {
            Timber.i("GNSS stopped")
            _state.update { it.copy(gnssStarted = false) }
        }

        override fun onFirstFix(ttffMillis: Int) {
            val since = SystemClock.elapsedRealtime() - startedAt
            Timber.i("First fix: TTFF ${ttffMillis} ms reported by Android, ${since} ms since the probe started")
            _state.update { it.copy(ttffMs = ttffMillis) }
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
                    hasEphemeris = status.hasEphemerisData(i),
                    hasAlmanac = status.hasAlmanacData(i),
                )
            }
            val summary = SatSummary.summarize(sats)
            // A satellite report means GNSS is running, even if its "started" event came before we registered
            // (seen 2026-12-08: Karoo's GPS was already on, so onStarted never reached us)
            _state.update { it.copy(summary = summary, callbacks = it.callbacks + 1, gnssStarted = true) }
            val now = SystemClock.elapsedRealtime()
            if (now - lastSummaryLog >= 1000) {
                lastSummaryLog = now
                val s = _state.value
                Timber.d(
                    "SAT ${if (s.mode == ProbeMode.PASSIVE) "P" else "O"} ${SatSummary.summaryLine(summary)} | acc android ${fmt(s.androidAccuracy?.toDouble())}" +
                        " karoo ${fmt(s.karooAccuracy)} (${s.karooStream ?: "-"})"
                )
            }
            if (now - lastDetailLog >= 10_000) {
                lastDetailLog = now
                Timber.d("SATS ${sats.size}: ${SatSummary.detailLine(sats)}")
            }
            if (!firstFixLogged && summary.used > 0) {
                firstFixLogged = true
                Timber.i("First satellites used in a fix ${now - startedAt} ms after start: ${SatSummary.summaryLine(summary)}")
            }
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            _state.update { it.copy(androidAccuracy = if (location.hasAccuracy()) location.accuracy else null) }
            val now = SystemClock.elapsedRealtime()
            if (now - lastLocLog >= 10_000) {
                lastLocLog = now
                val extras = location.extras?.let { b -> b.keySet().joinToString(",") { k -> "$k=${b.get(k)}" } }
                Timber.d(
                    "LOC provider ${location.provider} acc ${if (location.hasAccuracy()) location.accuracy else "-"} m" +
                        " speed ${if (location.hasSpeed()) location.speed else "-"} m/s" +
                        " alt ${if (location.hasAltitude()) location.altitude.toInt() else "-"} m" +
                        " vacc ${if (location.hasVerticalAccuracy()) location.verticalAccuracyMeters else "-"}" +
                        " age ${(SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000} ms" +
                        " extras {${extras ?: ""}}"
                )
            }
        }

        override fun onProviderEnabled(provider: String) = Timber.i("Provider enabled: $provider")
        override fun onProviderDisabled(provider: String) = Timber.w("Provider disabled: $provider")
        @Deprecated("Android 8 still calls it")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private val nmeaListener = OnNmeaMessageListener { message, _ ->
        val m = message.trim()
        when {
            m.length > 6 && m.substring(3, 6) == "GGA" -> lastGga = Nmea.blankPosition(m)
            m.length > 6 && m.substring(3, 6) == "GSA" -> lastGsa = m
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastNmeaLog >= 10_000 && (lastGga != null || lastGsa != null)) {
            lastNmeaLog = now
            Timber.d("NMEA ${lastGga ?: "-"} | ${lastGsa ?: "-"}")
        }
    }

    companion object {
        @Volatile
        private var instance: GnssProbe? = null

        fun get(context: Context): GnssProbe =
            instance ?: synchronized(this) {
                instance ?: GnssProbe(context.applicationContext).also { instance = it }
            }

        private fun fmt(v: Double?) = if (v == null) "-" else String.format(Locale.US, "%.1f", v)
    }
}
