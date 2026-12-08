package io.github.madooroy.gpssignal

import android.app.Application
import timber.log.Timber

class GpsSignalApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Everything is logged under the single tag "GpsSignal": adb logcat -s GpsSignal
        Timber.plant(object : Timber.DebugTree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                super.log(priority, TAG, message, t)
            }
        })
        // And to a file per day on the Karoo, for looking at a ride afterwards (see FileLogTree)
        Timber.plant(FileLogTree(this))
        Timber.i(
            "Process started (${BuildConfig.VERSION_NAME}) on ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}," +
                " Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})"
        )
    }

    companion object {
        const val TAG = "GpsSignal"
    }
}
