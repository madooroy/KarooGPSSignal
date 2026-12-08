# GPS Signal for Hammerhead Karoo

A Karoo extension (`io.hammerhead:karoo-ext`) that will add GPS signal data fields to ride pages: signal bars,
satellites used / in view, GPS accuracy, a sky view and a "signal on this ride" strip, with the signal recorded in the
ride file.

Fields (add them to a ride page in a profile):

- **GPS Signal**: five bars and a word (Searching, Poor, Weak, Fair, Good, Excellent) from the four strongest
  satellites, with the signal in dB-Hz, or how long it has been searching.
- **Satellites**: used / in view, and which constellations are used.
- **GPS Accuracy**: estimated accuracy in your units, the other unit below.
- **Sky View**: where the satellites are, like the satellite page of classic Garmin units; filled = used,
  hollow = tracked, one shape per constellation. Best in a big cell.
- **Signal on Ride**: the signal over the whole ride. Best full width.
- **GPS Sats**: satellites used, as a plain Karoo number.

The signal is also saved in the ride file (GPS Signal, GPS Sats Used, GPS Accuracy; average signal and weak time for
the ride), shown by intervals.icu when the ride comes from Hammerhead directly.

The extension only reads what the Karoo's GPS is already doing: it never switches the GPS on, so it costs next to no
battery. Unofficial: not affiliated with Hammerhead.

## Install (Karoo 2, adb)

```
adb install -r app-debug.apk
adb shell pm grant io.github.madooroy.gpssignal android.permission.ACCESS_FINE_LOCATION
```

On a Karoo 3, open **GPS Signal** from the app list once and allow location.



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
