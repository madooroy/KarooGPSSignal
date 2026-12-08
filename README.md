# GPS Signal for Hammerhead Karoo

A Karoo extension (`io.hammerhead:karoo-ext`) that will add GPS signal data fields to ride pages: signal bars,
satellites used / in view, GPS accuracy, a sky view and a "signal on this ride" strip, with the signal recorded in the
ride file.

**Status: probe build.** This first version only logs what the Karoo's GPS reports (satellites, signal strength per
satellite, constellations, accuracy, time to first fix) and has one plain field, **GPS Sats** (satellites used in the
fix). The real fields will be designed around those numbers. Unofficial: not affiliated with Hammerhead.

## Install the probe (Karoo 2, adb)

```
adb install -r app-debug.apk
adb shell pm grant io.github.madooroy.gpssignal android.permission.ACCESS_FINE_LOCATION
```

On a Karoo 3, open **GPS Signal** from the app list once and allow location.

In its default mode the probe keeps the GPS on (one fix a second), also on the home screen; uninstall it after
testing. The status screen's **Mode** button switches to passive, which never turns the GPS on itself.

## Logs

```
adb logcat -s GpsSignal
adb pull /sdcard/Android/data/io.github.madooroy.gpssignal/files/logs
```

Positions are never logged (latitude and longitude are left out, and blanked in NMEA lines), so logs can be shared.

## Build

See [CLAUDE.md](CLAUDE.md). karoo-ext needs a GitHub token with `read:packages` as `gpr.user` / `gpr.key` in
`~/.gradle/gradle.properties`.

## License

GPL-3.0
