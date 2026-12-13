# GPS Signal for Hammerhead Karoo

GPS signal data fields for the Hammerhead Karoo: how good the signal is, how many satellites are used, how accurate
the position is, where the satellites are in the sky, and how the signal held up over the ride.

![Ride page with the GPS fields, from Excellent outside to Weak indoors](docs/ride-page-levels.png)

## Fields

Add them to a ride page in a profile, like any other field (they are under **GPS Signal** in the field list).

| Field | Shows |
|---|---|
| **GPS Signal** | Five bars and a word: Searching, Poor, Weak, Fair, Good or Excellent, from the four strongest satellites. In a taller cell, the signal in dB-Hz below it, or how long it has been searching. |
| **Satellites** | Satellites used / in view; in a taller cell, the satellites used per constellation. |
| **GPS Accuracy** | The estimated accuracy in your profile's units, with a coloured dot (green within 5 m, amber within 15 m, red beyond); the other unit below in a taller cell. |
| **Sky View** | Where the satellites are, like the satellite page of classic Garmin units: horizon and 45° rings, north up, one shape per constellation, filled = used in the fix, hollow = tracked, bigger = stronger. Best in a big cell. |
| **Signal on Ride** | The signal over the whole ride as coloured bars; before a ride, the last 10 minutes. Best full width. |
| **GPS Sats** | Satellites used, as a plain Karoo number. |

<img src="docs/sky-view.png" alt="Sky View field with GPS, GLONASS and BeiDou satellites" width="300">

Levels from the mean signal of the four strongest satellites: Poor under 24 dB-Hz, Weak 24, Fair 29, Good 34,
Excellent 39 and up. Bars and words carry the level, so colour is never the only cue.

The signal is also saved in the ride file: GPS Signal, GPS Sats Used and GPS Accuracy every second, and the ride's
average signal and time spent weak (below Fair or without a fix). intervals.icu shows them when the ride comes from
Hammerhead's own connection; Strava drops them.

**Battery:** the extension only reads what the Karoo's GPS is already doing and never switches the GPS on. It listens
only while one of its fields is on screen or a ride is recording.

## Install

1. Download `karoo-gps-signal-<version>.apk` from the [latest release](https://github.com/madooroy/KarooGPSSignal/releases/latest).
2. Install it:
   - **Karoo 3:** share the APK link to the Karoo through the Hammerhead Companion app.
   - **Karoo 2:** sideload with adb (developer options and USB debugging on):
     ```
     adb install -r karoo-gps-signal-<version>.apk
     ```
3. On the Karoo open **GPS Signal** once and allow location.
   - **Karoo 3:** then tap **Allow location all the time** and choose **Allow all the time** in the settings page that
     opens. During a ride GPS Signal runs in the background behind Karoo's ride screen. The Karoo 3 runs Android 13,
     and since Android 10 an app in the background gets location only with that setting; without it the fields stay
     on Searching (the GPS Signal field says so). The Karoo 2 runs Android 8.1, which has no such setting, so there
     the first allow is all it takes.
   - Or, with adb: `adb shell pm grant io.github.madooroy.gpssignal android.permission.ACCESS_FINE_LOCATION`, and on a
     Karoo 3 also `adb shell pm grant io.github.madooroy.gpssignal android.permission.ACCESS_BACKGROUND_LOCATION`.
4. Add the fields to a ride page.

Later versions are offered by the Karoo itself (Extensions), from the update manifest attached to each release.

Tested on a Karoo 2. On a Karoo 3, 0.1.0 showed Searching during rides (location was only allowed while the app was
open, an Android 10+ rule the Karoo 2's Android 8.1 does not have); 0.1.1 asks for "Allow all the time" to fix that. Karoo 3 reports welcome as GitHub issues.

## Logs

```
adb logcat -s GpsSignal
adb pull /sdcard/Android/data/io.github.madooroy.gpssignal/files/logs
```

Positions are never logged, so logs can be shared.

## Build

See [CLAUDE.md](CLAUDE.md). karoo-ext needs a GitHub token with `read:packages` as `gpr.user` / `gpr.key` in
`~/.gradle/gradle.properties`.

Unofficial: not affiliated with Hammerhead.

## License

GPL-3.0
