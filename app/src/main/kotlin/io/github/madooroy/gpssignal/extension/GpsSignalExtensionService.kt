package io.github.madooroy.gpssignal.extension

import io.github.madooroy.gpssignal.BuildConfig
import io.github.madooroy.gpssignal.GnssProbe
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Locale

/**
 * Entry point bound by the Karoo system. In the probe build it holds the GNSS probe for as long as Karoo keeps
 * the service, and logs Karoo's own LOCATION stream next to it, so `LOC_ACCURACY` can be compared with Android's
 * accuracy and the satellite data.
 */
class GpsSignalExtensionService : KarooExtension(EXTENSION_ID, BuildConfig.VERSION_NAME) {
    private lateinit var karooSystem: KarooSystemService
    private lateinit var probe: GnssProbe
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var streamJobs: List<Job> = emptyList()

    override val types by lazy {
        listOf<DataTypeImpl>(SatsUsedDataType(probe, extension))
    }

    override fun onCreate() {
        super.onCreate()
        Timber.i("Extension service created")
        probe = GnssProbe.get(this)
        probe.acquire(HOLDER)
        // The service starts before an adb permission grant (seen 2026-12-08: it stayed stopped until the status
        // screen was opened). Check again every 15 s, so the grant alone is enough.
        scope.launch {
            while (true) {
                delay(15_000)
                if (!probe.state.value.running && probe.hasPermission()) {
                    Timber.i("Location permission now granted: starting the probe")
                    probe.restartIfNeeded()
                }
            }
        }
        karooSystem = KarooSystemService(this)
        karooSystem.connect { connected ->
            Timber.i("Karoo system connected=$connected")
            if (connected) startKarooStreams()
        }
    }

    private fun startKarooStreams() {
        streamJobs.forEach { it.cancel() }
        streamJobs = listOf(
            scope.launch { logLocationStream() },
            scope.launch {
                karooSystem.consumerFlow<RideState>().collect { Timber.i("Ride state: $it") }
            },
        )
    }

    /**
     * Karoo's LOCATION stream: state changes always, values every 10 s. Latitude and longitude are not logged,
     * so the logs can be shared.
     */
    private suspend fun logLocationStream() {
        var lastState: String? = null
        var lastValuesLog = 0L
        var firstValues = true
        karooSystem.streamDataFlow(DataType.Type.LOCATION).collect { state ->
            val name = state::class.simpleName ?: state.toString()
            if (name != lastState) {
                Timber.i("Karoo LOCATION stream: $name")
                lastState = name
            }
            val accuracy = (state as? StreamState.Streaming)?.dataPoint?.values?.get(DataType.Field.LOC_ACCURACY)
            probe.setKaroo(name, accuracy)
            if (state is StreamState.Streaming) {
                val now = System.currentTimeMillis()
                if (firstValues || now - lastValuesLog >= 10_000) {
                    lastValuesLog = now
                    val shown = state.dataPoint.values
                        .filterKeys { it != DataType.Field.LOC_LATITUDE && it != DataType.Field.LOC_LONGITUDE }
                        .entries.joinToString(" ") { (k, v) ->
                            "${k.removePrefix("FIELD_").removeSuffix("_ID")}=${String.format(Locale.US, "%.2f", v)}"
                        }
                    val keys = if (firstValues) " (fields: ${state.dataPoint.values.keys})" else ""
                    Timber.d("KLOC $shown$keys")
                    firstValues = false
                }
            }
        }
    }

    override fun onDestroy() {
        Timber.i("Extension service destroyed")
        scope.cancel()
        probe.release(HOLDER)
        karooSystem.disconnect()
        super.onDestroy()
    }

    companion object {
        /** Must match `id` in res/xml/extension_info.xml */
        const val EXTENSION_ID = "gpssignal"
        private const val HOLDER = "service"
    }
}
