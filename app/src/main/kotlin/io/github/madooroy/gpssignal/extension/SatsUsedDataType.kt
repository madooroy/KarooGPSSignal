package io.github.madooroy.gpssignal.extension

import io.github.madooroy.gpssignal.GpsState
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.StreamState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.UUID

/**
 * "GPS Sats": satellites used in the fix, a plain numeric field drawn by Karoo itself (its font, its sizes).
 * Searching without a fix, not available without the location permission.
 */
class SatsUsedDataType(
    private val state: StateFlow<GpsState>,
    extension: String,
    private val hold: (String) -> Unit,
    private val release: (String) -> Unit,
) : DataTypeImpl(extension, TYPE_ID) {

    override fun startStream(emitter: Emitter<StreamState>) {
        val holder = "$typeId ${UUID.randomUUID().toString().take(8)}"
        Timber.d("Start $typeId stream")
        hold(holder)
        val job = CoroutineScope(Dispatchers.IO).launch {
            state.map { it.toStreamState() }.distinctUntilChanged().collect { emitter.onNext(it) }
        }
        emitter.setCancellable {
            Timber.d("Stop $typeId stream")
            job.cancel()
            release(holder)
        }
    }

    private fun GpsState.toStreamState(): StreamState {
        if (!permission) return StreamState.NotAvailable
        val used = summary?.used ?: 0
        return if (fix && used > 0) {
            StreamState.Streaming(DataPoint(dataTypeId, mapOf(DataType.Field.SINGLE to used.toDouble())))
        } else {
            StreamState.Searching
        }
    }

    companion object {
        /** Must match the typeId in res/xml/extension_info.xml (kept from the probe, so pages keep the field) */
        const val TYPE_ID = "sats_used"
    }
}
