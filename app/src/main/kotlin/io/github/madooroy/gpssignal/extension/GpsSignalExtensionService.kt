package io.github.madooroy.gpssignal.extension

import io.github.madooroy.gpssignal.BuildConfig
import io.github.madooroy.gpssignal.GnssMonitor
import io.github.madooroy.gpssignal.SignalHistory
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.DeveloperField
import io.hammerhead.karooext.models.FieldValue
import io.hammerhead.karooext.models.FitEffect
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.WriteToRecordMesg
import io.hammerhead.karooext.models.WriteToSessionMesg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.math.roundToInt

/**
 * Entry point bound by the Karoo system. Owns the ride side: while a ride runs it holds the [GnssMonitor] (so the
 * ride file and the "Signal on this ride" strip get every second even with no GPS field on screen), keeps the
 * [SignalHistory], and writes the signal into the ride file. Fields hold the monitor while they are shown.
 * Everything is passive: the extension never turns the GPS on.
 */
class GpsSignalExtensionService : KarooExtension(EXTENSION_ID, BuildConfig.VERSION_NAME) {
    private lateinit var karooSystem: KarooSystemService
    private lateinit var monitor: GnssMonitor
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val history = SignalHistory()
    private val tick = MutableStateFlow(0L)
    private val ride = MutableStateFlow<RideState>(RideState.Idle)

    private val hold: (String) -> Unit = { monitor.acquire(it) }
    private val release: (String) -> Unit = { monitor.release(it) }

    override val types by lazy {
        listOf<DataTypeImpl>(SatsUsedDataType(monitor.state, extension, hold, release)) +
            GpsField.values().map { field ->
                GpsDrawnDataType(monitor.state, history, tick.asStateFlow(), karooSystem, extension, field, hold, release)
            }
    }

    override fun onCreate() {
        super.onCreate()
        Timber.i("Extension service created")
        monitor = GnssMonitor.get(this)
        karooSystem = KarooSystemService(this)
        karooSystem.connect { connected -> Timber.i("Karoo system connected=$connected") }
        // Once: the consumer registers itself when the Karoo system connects (Pinion does the same). Launching it
        // from the connect callback started another one on every reconnect (review, 2026-12-08).
        scope.launch { watchRide() }
        scope.launch { everySecond() }
        // The "last 10 min" strip starts afresh whenever the monitor starts, so it never joins readings from
        // hours apart (review, 2026-12-08)
        scope.launch {
            monitor.state.map { it.running }.distinctUntilChanged().collect { running -> if (running) history.clearRolling() }
        }
        // After an adb grant: the monitor may have been wanted before the permission existed
        scope.launch {
            while (true) {
                delay(15_000)
                // Pick up a permission changed in Settings ("Allow all the time"), so the fields' hint updates
                monitor.refreshPermissions()
                if (!monitor.state.value.running && monitor.hasPermission()) monitor.restartIfNeeded()
            }
        }
    }

    private suspend fun watchRide() {
        karooSystem.consumerFlow<RideState>().collect { state ->
            ride.value = state
            if (state !is RideState.Idle && !history.rideActive) {
                Timber.i("Ride started: recording the signal")
                history.startRide()
                monitor.acquire(RIDE_HOLDER)
            } else if (state is RideState.Idle && history.rideActive) {
                history.endRide()
                Timber.i("Ride ended: ${history.rideStats()}")
                monitor.release(RIDE_HOLDER)
            }
        }
    }

    /**
     * Once a second: Searching if the GPS has gone quiet, and one value into the history (only while the monitor
     * runs, i.e. something wants the signal).
     */
    private suspend fun everySecond() {
        while (true) {
            delay(1_000)
            monitor.checkStale()
            val s = monitor.state.value
            if (s.running) {
                history.addSecond(s.signal, recording = ride.value is RideState.Recording)
                tick.value++
            }
        }
    }

    /**
     * The ride file (extension_info.xml has fitFile="true"): developer fields in every record while recording with
     * satellites in the fix, "GPS Signal" (smoothed top-4 C/N0, dB-Hz), "GPS Sats Used" and "GPS Accuracy" (m); in the
     * session "GPS Avg Signal" and "GPS Weak Time" (seconds weak, poor or without a fix), written when they change. A
     * gap in the records means no fix. Paced by Karoo's elapsed-time stream, as in Pinion and the karoo-ext sample,
     * so each record second gets one write (a free-running 1 s loop drifted against it; review, 2026-12-08).
     */
    override fun startFit(emitter: Emitter<FitEffect>) {
        Timber.i("Ride file: recording the GPS signal")
        val job = scope.launch {
            var lastSession: Pair<Int?, Int>? = null
            // Whole seconds of recording time: one write per second, whatever the stream's own rate (second review)
            karooSystem.streamDataFlow(DataType.Type.ELAPSED_TIME)
                .mapNotNull { (it as? StreamState.Streaming)?.dataPoint?.singleValue?.let { ms -> (ms / 1000).toLong() } }
                .distinctUntilChanged()
                .collect { second ->
                if (ride.value !is RideState.Recording) return@collect
                val s = monitor.state.value
                val signal = s.signal
                val used = s.summary?.used ?: 0
                if (s.fix && signal != null && used > 0) {
                    emitter.onNext(
                        WriteToRecordMesg(
                            listOfNotNull(
                                FieldValue(FIT_SIGNAL, signal.roundToInt().toDouble()),
                                FieldValue(FIT_SATS, used.toDouble()),
                                s.accuracy?.let { FieldValue(FIT_ACCURACY, Math.round(it * 10) / 10.0) },
                            ),
                        ),
                    )
                }
                if (second % 10 == 0L) {
                    val stats = history.rideStats()
                    val now = stats.averageSignal?.roundToInt() to stats.weakSeconds
                    if (now != lastSession) {
                        lastSession = now
                        emitter.onNext(
                            WriteToSessionMesg(
                                listOfNotNull(
                                    now.first?.let { FieldValue(FIT_AVG_SIGNAL, it.toDouble()) },
                                    FieldValue(FIT_WEAK_TIME, now.second.toDouble()),
                                ),
                            ),
                        )
                    }
                }
            }
        }
        emitter.setCancellable {
            Timber.i("Ride file: done, ${history.rideStats()}")
            job.cancel()
        }
    }

    override fun onDestroy() {
        Timber.i("Extension service destroyed")
        scope.cancel()
        // Every holder this service gave out (ride and field views), even if Karoo never stopped a view
        monitor.releaseAllExcept(MainActivityHolder)
        karooSystem.disconnect()
        super.onDestroy()
    }

    companion object {
        /** Must match `id` in res/xml/extension_info.xml */
        const val EXTENSION_ID = "gpssignal"
        private const val RIDE_HOLDER = "ride"
        /** The status screen's holder, which is not the service's to release */
        private const val MainActivityHolder = io.github.madooroy.gpssignal.MainActivity.HOLDER

        // FIT developer fields, numbered from 0 for this extension; base types from the FIT SDK
        // (2 = uint8, 134 = uint32, 136 = float32)
        private val FIT_SIGNAL = DeveloperField(fieldDefinitionNumber = 0, fitBaseTypeId = 2, fieldName = "GPS Signal", units = "dB-Hz")
        private val FIT_SATS = DeveloperField(fieldDefinitionNumber = 1, fitBaseTypeId = 2, fieldName = "GPS Sats Used", units = "sats")
        private val FIT_ACCURACY = DeveloperField(fieldDefinitionNumber = 2, fitBaseTypeId = 136, fieldName = "GPS Accuracy", units = "m")
        private val FIT_AVG_SIGNAL = DeveloperField(fieldDefinitionNumber = 3, fitBaseTypeId = 2, fieldName = "GPS Avg Signal", units = "dB-Hz")
        private val FIT_WEAK_TIME = DeveloperField(fieldDefinitionNumber = 4, fitBaseTypeId = 134, fieldName = "GPS Weak Time", units = "s")
    }
}
