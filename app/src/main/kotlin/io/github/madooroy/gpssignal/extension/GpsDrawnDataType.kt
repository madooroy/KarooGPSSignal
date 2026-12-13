package io.github.madooroy.gpssignal.extension

import android.content.Context
import android.content.res.Configuration
import android.os.SystemClock
import android.widget.RemoteViews
import io.github.madooroy.gpssignal.GpsState
import io.github.madooroy.gpssignal.R
import io.github.madooroy.gpssignal.Sat
import io.github.madooroy.gpssignal.SatSummary
import io.github.madooroy.gpssignal.SignalHistory
import io.github.madooroy.gpssignal.SignalLevel
import io.github.madooroy.gpssignal.Units
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.UpdateGraphicConfig
import io.hammerhead.karooext.models.UserProfile
import io.hammerhead.karooext.models.ViewConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Locale
import java.util.UUID

/** The drawn GPS fields. `typeId`s must match res/xml/extension_info.xml. */
enum class GpsField(val typeId: String) {
    SIGNAL("gps_signal"),
    SATELLITES("satellites"),
    ACCURACY("gps_accuracy"),
    SKY("sky_view"),
    STRIP("signal_ride"),
}

/**
 * One drawn (graphical) GPS field. While it is on screen it holds the [GnssMonitor][io.github.madooroy.gpssignal.GnssMonitor]
 * (passive, so this costs no GPS time), and redraws at most once a second: Karoo drops view updates that come less
 * than about 0.9 s apart. In the profile editor it draws sample values.
 */
class GpsDrawnDataType(
    private val state: StateFlow<GpsState>,
    private val history: SignalHistory,
    private val historyTick: StateFlow<Long>,
    private val karooSystem: KarooSystemService,
    extension: String,
    private val field: GpsField,
    private val hold: (String) -> Unit,
    private val release: (String) -> Unit,
) : DataTypeImpl(extension, field.typeId) {

    private data class Frame(val state: GpsState, val imperial: Boolean, val tick: Long)

    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        Timber.d("Start $typeId view: ${config.viewSize.first}x${config.viewSize.second} px, preview=${config.preview}")
        emitter.onNext(UpdateGraphicConfig(showHeader = false))
        val holder = "$typeId ${UUID.randomUUID().toString().take(8)}"
        if (!config.preview) hold(holder)

        val states: Flow<GpsState> = if (config.preview) flowOf(Samples.state) else state
        val imperial: Flow<Boolean> = karooSystem.consumerFlow<UserProfile>()
            .map { it.preferredUnit.distance == UserProfile.PreferredUnit.UnitType.IMPERIAL }
            .onStart { emit(false) }
        val ticks: Flow<Long> = if (config.preview) flowOf(0L) else historyTick

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch {
            combine(states, imperial, ticks) { s, i, t -> Frame(s, i, t) }
                .conflate()
                .collect { frame ->
                    try {
                        emitter.updateView(draw(context, config, frame))
                    } catch (e: Exception) {
                        Timber.e(e, "Drawing $typeId failed")
                    }
                    delay(1_000)
                }
        }
        emitter.setCancellable {
            Timber.d("Stop $typeId view")
            scope.cancel()
            if (!config.preview) release(holder)
        }
    }

    private fun draw(context: Context, config: ViewConfig, frame: Frame): RemoteViews {
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val r = GpsFieldRenderer(
            config.viewSize.first, config.viewSize.second, context.resources.displayMetrics.density,
            config.textSize, night, config.alignment,
        )
        val s = frame.state
        when (field) {
            GpsField.SIGNAL -> {
                val detail = when {
                    !s.permission -> "needs location permission"
                    // Android 10+ with "while in use" only: nothing arrives during a ride (Karoo 3, 2026-12-13)
                    s.level == SignalLevel.SEARCHING && s.needsBackground -> "open GPS Signal: allow location all the time"
                    s.level == SignalLevel.SEARCHING -> s.searchingSince?.let {
                        "searching ${Units.duration((SystemClock.elapsedRealtime() - it) / 1000)}"
                    }
                    else -> s.signal?.let { String.format(Locale.US, "%.0f dB-Hz, top 4", it) }
                }
                r.signal(s.level, detail)
            }
            GpsField.SATELLITES -> {
                val sum = s.summary
                val detail = sum?.byConstellation?.filter { it.second > 0 }
                    ?.joinToString(" · ") { (name, used, _) -> "$name $used" }
                    ?.takeIf { it.isNotEmpty() }
                r.satellites(sum?.used, sum?.inView, detail)
            }
            GpsField.ACCURACY -> {
                val m = s.accuracy
                if (m == null) {
                    r.accuracy(null, null, if (s.fix) null else "no position yet", null)
                } else {
                    val (main, unit, other) = Units.accuracy(m, frame.imperial)
                    val dot = when {
                        m <= 5.0 -> r.levelColor(SignalLevel.GOOD)
                        m <= 15.0 -> r.levelColor(SignalLevel.FAIR)
                        else -> r.levelColor(SignalLevel.WEAK)
                    }
                    r.accuracy(main, unit, other, dot)
                }
            }
            GpsField.SKY -> r.sky(s.sats)
            GpsField.STRIP -> {
                val maxColumns = ((r.width - 8f * context.resources.displayMetrics.density) /
                    (4f * context.resources.displayMetrics.density)).toInt().coerceIn(10, 150)
                if (config.preview) {
                    r.strip("Signal on this ride", "1:12 h", Samples.strip.takeLast(maxColumns), maxColumns)
                } else {
                    val ride = history.showsRide()
                    r.strip(
                        when {
                            history.rideActive -> "Signal on this ride"
                            ride -> "Signal on last ride"
                            else -> "Signal, last 10 min"
                        },
                        if (ride) Units.rideLength(history.seconds()) else null,
                        history.columns(maxColumns),
                        maxColumns,
                    )
                }
            }
        }
        return RemoteViews(context.packageName, R.layout.field_image).apply {
            setImageViewBitmap(R.id.field_image, r.bitmap)
        }
    }
}

/** What the profile editor shows: the "Good, open road, Karoo 2" column of the mockups. */
object Samples {
    val sats: List<Sat> = listOf(
        Sat(1, 32, 41f, 73f, 351f, true), Sat(1, 28, 38f, 55f, 237f, true), Sat(1, 10, 37f, 57f, 167f, true),
        Sat(1, 13, 34f, 35f, 63f, true), Sat(1, 12, 31f, 28f, 56f, true), Sat(1, 25, 33f, 46f, 109f, true),
        Sat(1, 31, 26f, 24f, 232f, true), Sat(1, 23, 22f, 22f, 153f, false), Sat(1, 1, 0f, 16f, 309f, false),
        Sat(3, 8, 36f, 66f, 46f, true), Sat(3, 1, 30f, 30f, 313f, true), Sat(3, 7, 28f, 33f, 98f, true),
        Sat(3, 9, 21f, 34f, 37f, false), Sat(3, 11, 0f, 27f, 182f, false),
        Sat(5, 14, 32f, 45f, 115f, true), Sat(5, 26, 29f, 12f, 280f, true),
    )
    val state: GpsState = SatSummary.summarize(sats).let { sum ->
        GpsState(
            running = true, sats = sats, summary = sum, signal = 38.0, level = SignalLevel.GOOD, accuracy = 4.0,
        )
    }

    /** Steady with a dip under trees, like the mockup */
    val strip: List<Double?> = listOf(
        38, 38, 39, 38, 39, 38, 38, 37, 36, 35, 31, 27, 23, 21, 22, 26, 30, 34, 37, 38, 39, 40, 39, 38, 38, 39,
        38, 37, 37, 38, 39, 39, 38, 37, 38, 39, 40, 39, 38, 39, 38, 38, 37, 38, 39, 38, 38, 39, 40, 39,
    ).map { it.toDouble() }
}
