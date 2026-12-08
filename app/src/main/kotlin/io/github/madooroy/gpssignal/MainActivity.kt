package io.github.madooroy.gpssignal

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Opened from the Karoo app list. Asks for the location permission (the Karoo 3 path; on a Karoo 2 grant it with
 * adb), holds the probe while open, and shows what it sees, for checking at the desk.
 */
class MainActivity : Activity() {
    private val scope: CoroutineScope = MainScope()
    private var job: Job? = null
    private lateinit var probe: GnssProbe
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        probe = GnssProbe.get(this)
        val padding = (16 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply { textSize = 18f }
        // Test switch: own 1 s GPS request, or passive (only fixes the Karoo's ride app already causes). Each tap
        // switches; kept across restarts, and the extension service uses it too.
        val mode = Button(this).apply {
            text = "Mode: ${probe.state.value.mode.label}"
            setOnClickListener {
                val next = if (probe.state.value.mode == ProbeMode.OWN) ProbeMode.PASSIVE else ProbeMode.OWN
                probe.setMode(next)
                text = "Mode: ${next.label}"
            }
        }
        val help = TextView(this).apply {
            textSize = 14f
            setPadding(0, padding, 0, 0)
            text = "Probe build ${BuildConfig.VERSION_NAME}. Logs: adb logcat -s GpsSignal, and\n" +
                "/sdcard/Android/data/$packageName/files/logs/gpssignal-YYYY-MM-DD.log"
        }
        setContentView(
            ScrollView(this).apply {
                addView(
                    LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(padding, padding, padding, padding)
                        addView(mode)
                        addView(status)
                        addView(help)
                    }
                )
            }
        )
        if (!probe.hasPermission()) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 0)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            probe.restartIfNeeded()
        }
    }

    override fun onResume() {
        super.onResume()
        probe.acquire(HOLDER)
        job = scope.launch { probe.state.collect { status.text = render(it) } }
    }

    override fun onPause() {
        job?.cancel()
        probe.release(HOLDER)
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun render(s: ProbeState): String = buildString {
        if (!s.permission) {
            append("No location permission.\n\nKaroo 2: run\nadb shell pm grant $packageName android.permission.ACCESS_FINE_LOCATION\nthen reopen this screen.")
            return@buildString
        }
        append(if (s.gnssStarted) "GNSS running" else if (s.running) "Waiting for GNSS..." else "Probe stopped")
        s.ttffMs?.let { append("  ·  TTFF ${it / 1000.0} s") }
        append('\n')
        val sum = s.summary
        if (sum == null) {
            append("No satellite report yet\n")
        } else {
            append("Satellites used ${sum.used} of ${sum.inView} in view, orbit data ${sum.withEphemeris}\n")
            sum.byConstellation.forEach { (n, u, v) -> append("  $n  $u / $v\n") }
            append("C/N0 used avg ${f(sum.meanCn0Used)}  top4 ${f(sum.top4Cn0)}  max ${f(sum.maxCn0)} dB-Hz\n")
            if (sum.lowBand > 0) append("L5 band satellites: ${sum.lowBand}\n")
        }
        val ft = s.androidAccuracy?.let { String.format(Locale.US, " (%.0f ft)", it * 3.28084) } ?: ""
        append("Accuracy (Android) ${f(s.androidAccuracy?.toDouble())} m$ft\n")
        append("LOC_ACCURACY (Karoo) ${f(s.karooAccuracy)}  [${s.karooStream ?: "service not connected"}]\n")
        append("Reports: ${s.callbacks}")
    }

    private fun f(v: Double?) = if (v == null) "-" else String.format(Locale.US, "%.1f", v)

    companion object {
        private const val HOLDER = "status screen"
    }
}
