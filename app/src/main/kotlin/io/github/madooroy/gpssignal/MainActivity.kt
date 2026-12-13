package io.github.madooroy.gpssignal

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.os.Bundle
import android.os.SystemClock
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
 * Opened from the Karoo app list. Asks for the location permission (Android's prompt, Karoo 2 and 3; adb also works),
 * and shows what the fields would show. Passive like the fields, so with the Karoo's GPS off it shows Searching; the
 * desk-test button asks the GPS for fixes itself while this screen is open (never kept).
 */
class MainActivity : Activity() {
    private val scope: CoroutineScope = MainScope()
    private var job: Job? = null
    private lateinit var monitor: GnssMonitor
    private lateinit var status: TextView
    private lateinit var test: Button
    private lateinit var allow: Button

    /** Android stops showing its prompt after a firm "no"; then the button opens the app's settings instead */
    private var askedAndRefused = false

    /** Asked once for "Allow all the time" in this visit to the screen */
    private var backgroundAsked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        monitor = GnssMonitor.get(this)
        val padding = (16 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply { textSize = 18f }
        test = Button(this).apply {
            setOnClickListener { monitor.setOwnRequest(!monitor.state.value.ownRequest) }
        }
        allow = Button(this).apply {
            text = "Allow precise location"
            setOnClickListener {
                if (monitor.hasPermission() && monitor.needsBackgroundPermission()) {
                    askForBackground()
                } else if (askedAndRefused) {
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
                    )
                } else {
                    askForLocation()
                }
            }
        }
        val help = TextView(this).apply {
            textSize = 14f
            setPadding(0, padding, 0, 0)
            text = "Add the GPS Signal fields to a ride page in your profile: GPS Signal, Satellites, GPS Accuracy, " +
                "Sky View, Signal on Ride and GPS Sats. They read the Karoo's own GPS and never switch it on.\n\n" +
                "Version ${BuildConfig.VERSION_NAME}. Logs: adb logcat -s GpsSignal"
        }
        setContentView(
            ScrollView(this).apply {
                addView(
                    LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(padding, padding, padding, padding)
                        addView(status)
                        addView(allow)
                        addView(test)
                        addView(help)
                    },
                )
            },
        )
        if (!monitor.hasPermission()) askForLocation()
    }

    /**
     * Android 10+: "Allow all the time", needed because GPS Signal is in the background during a ride. Android 10 shows
     * it in its prompt; Android 11+ (Karoo 3) answers this request by opening the app's location settings, where the
     * rider picks "Allow all the time". If Android refuses to show either, open the app's settings ourselves.
     */
    private fun askForBackground() {
        if (backgroundAsked && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } else {
            backgroundAsked = true
            requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 1)
        }
    }

    private fun askForLocation() {
        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 0)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Only precise (fine) location gives satellite data; "approximate" alone is not enough (Android 12+)
        monitor.refreshPermissions()
        if (monitor.hasPermission()) {
            monitor.restartIfNeeded()
            refreshAdvice()
        } else {
            askedAndRefused = !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
            monitor.restartIfNeeded()
            // The state may not change (still no permission), so redraw the advice and the button here
            status.text = render(monitor.state.value)
            refreshAdvice()
        }
    }

    /** The permission button: precise location first, then (Android 10+) "Allow all the time"; hidden when both are there */
    private fun refreshAdvice() {
        val needsFine = !monitor.hasPermission()
        val needsBackground = !needsFine && monitor.needsBackgroundPermission()
        allow.visibility = if (needsFine || needsBackground) View.VISIBLE else View.GONE
        allow.text = when {
            needsBackground -> "Allow location all the time"
            askedAndRefused -> "Open settings to allow location"
            else -> "Allow precise location"
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from the settings page: pick up a change made there
        monitor.refreshPermissions()
        monitor.acquire(HOLDER)
        job = scope.launch {
            monitor.state.collect {
                status.text = render(it)
                refreshAdvice()
                test.text = if (it.ownRequest) "Desk test: GPS on (tap to stop)" else "Desk test: switch the GPS on"
            }
        }
    }

    override fun onPause() {
        job?.cancel()
        monitor.setOwnRequest(false)
        monitor.release(HOLDER)
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun render(s: GpsState): String = buildString {
        if (!monitor.hasPermission()) {
            append("GPS Signal needs precise location to read the satellites (approximate location is not enough).\n\n")
            append(
                if (askedAndRefused) "Open the settings below, choose Permissions, Location, and allow it with precise location on.\n"
                else "Tap the button below and allow it.\n",
            )
            append("\nOr with adb:\nadb shell pm grant $packageName android.permission.ACCESS_FINE_LOCATION\n")
            return@buildString
        }
        if (monitor.needsBackgroundPermission()) {
            append("During a ride GPS Signal runs in the background, and Android only lets it read the GPS there with ")
            append("location set to \"Allow all the time\". Tap the button below and choose \"Allow all the time\" ")
            append("(on a Karoo 3 it opens the location settings for GPS Signal).\n\n")
        }
        val word = s.level.name.lowercase().replaceFirstChar { it.uppercase() }
        append("GPS Signal: $word (${s.level.bars}/5)")
        s.signal?.let { append(String.format(Locale.US, ", %.0f dB-Hz", it)) }
        append('\n')
        s.searchingSince?.let { append("Searching for ${Units.duration((SystemClock.elapsedRealtime() - it) / 1000)}\n") }
        s.summary?.let { sum ->
            append("Satellites ${sum.used} / ${sum.inView}\n")
            sum.byConstellation.forEach { (n, u, v) -> append("  $n  $u / $v\n") }
        }
        s.accuracy?.let { append("Accuracy ±${Units.metres(it)} m (±${Units.feet(it)} ft)\n") }
        if (s.summary == null) append("\nThe Karoo's GPS seems off. Open a ride page, or use the desk test below.\n")
    }

    companion object {
        /** Also used by the service, which releases every other holder when it goes */
        const val HOLDER = "status screen"
    }
}
