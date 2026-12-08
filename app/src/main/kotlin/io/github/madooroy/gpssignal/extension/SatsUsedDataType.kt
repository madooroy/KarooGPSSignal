package io.github.madooroy.gpssignal.extension

import io.github.madooroy.gpssignal.GnssProbe
import io.github.madooroy.gpssignal.ProbeState
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.StreamState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Probe field "GPS Sats": satellites used in the fix, a plain numeric field drawn by Karoo. Searching until the
 * first satellites are used; not available without the location permission.
 */
class SatsUsedDataType(private val probe: GnssProbe, extension: String) : DataTypeImpl(extension, TYPE_ID) {

    override fun startStream(emitter: Emitter<StreamState>) {
        Timber.d("Start $typeId stream")
        probe.restartIfNeeded()
        val job = CoroutineScope(Dispatchers.IO).launch {
            probe.state
                .map { it.toStreamState() }
                .distinctUntilChanged()
                .collect { emitter.onNext(it) }
        }
        emitter.setCancellable {
            Timber.d("Stop $typeId stream")
            job.cancel()
        }
    }

    private fun ProbeState.toStreamState(): StreamState {
        if (!permission) return StreamState.NotAvailable
        val used = summary?.used ?: 0
        return if (running && used > 0) {
            StreamState.Streaming(DataPoint(dataTypeId, mapOf(DataType.Field.SINGLE to used.toDouble())))
        } else {
            StreamState.Searching
        }
    }

    companion object {
        /** Must match the typeId in res/xml/extension_info.xml */
        const val TYPE_ID = "sats_used"
    }
}
