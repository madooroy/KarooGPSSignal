# GPS Signal extension for Hammerhead Karoo

Karoo extension (`io.hammerhead:karoo-ext`) for GPS signal data fields. Structure copied from the author's
PinionKarooExtension (<https://github.com/madooroy/PinionKarooExtension>): same SDK use, Timber to one tag and a daily
file, `KarooExtension` service with `DataTypeImpl` fields.

- Repo `madooroy/KarooGPSSignal`, package / applicationId `io.github.madooroy.gpssignal`, extension id `gpssignal`.
- Author's Karoo: Karoo 2 (Android 8.1, GPS + GLONASS + QZSS, single band). Karoo 3: Android 13, L1 + L5, also Galileo
  and BeiDou.

## Status

**Probe build 0.0.1-probe (plan step 1).** Logs what the Karoo's GPS reports; one numeric field "GPS Sats". Questions
it should answer: does `GnssStatus` work on the Karoo after the adb grant, what C/N0 values come in open sky and under
trees, is Karoo's `LOC_ACCURACY` meaningful (and in what unit) next to Android's own accuracy, and (battery) does GnssStatus
still arrive in **passive** mode, i.e. without our own GPS request, while Karoo's ride app has the GPS on.

Next (step 2): the real fields (GPS Signal bars, Satellites, GPS Accuracy in m and ft, Sky view, Signal on this ride)
and FIT developer fields, designed around the probe's numbers.

## Layout

- `SatSummary.kt`: `Sat`, `Summary`, log line formatting, constellation names, L1/L5 band from carrier frequency;
  `Nmea.blankPosition`. Pure Kotlin, covered by `SatSummaryTest`.
- `GnssProbe.kt`: process-wide singleton. While held (`acquire`/`release`) it requests GPS location updates (1 s;
  GnssStatus is only delivered while location is requested), registers a `GnssStatus.Callback` and an NMEA listener on
  its own HandlerThread, and publishes `StateFlow<ProbeState>`. `ProbeMode` (button on the status screen, kept in
  prefs): OWN = GPS provider 1 s (turns the GPS on, also on the home screen), PASSIVE = passive provider (never turns
  it on; only what Karoo's ride app causes). The real build should use passive if it works, and listen only while a
  GPS field or a ride is running.
- `SatStage` (in `SatSummary.kt`): Garmin's classic satellite page stages, searching (C/N0 0), collecting (tracked, no
  ephemeris), ready (ephemeris, not used), used.
- `extension/GpsSignalExtensionService.kt`: holds the probe while Karoo keeps the service; logs Karoo's `LOCATION`
  stream (state changes, values every 10 s without lat/lon) and ride state.
- `extension/SatsUsedDataType.kt`: field `sats_used`. Searching until satellites are used, NotAvailable without the
  permission.
- `MainActivity.kt`: asks for location (Karoo 3 path), holds the probe while open, live status text.
- `res/xml/extension_info.xml`: extension id `gpssignal`, type id `sats_used`; `fitFile="false"` for now.

## Probe log lines (tag `GpsSignal`)

- `SAT O used 9/14 [GPS 6/8 GLO 3/5 QZS 0/1] cn0 used 31.2 top4 38.5 max 41.0 eph 11 | acc android 4.0 karoo 3.8
  (Streaming)` once a second (`O` own request, `P` passive; `eph` = satellites with orbit data).
- `SATS n: GPS12*41 e45 a120A L1; ...` every 10 s. Mark after the number: `*` used, `+` ready, `-` collecting, space
  searching; then C/N0, elevation, azimuth (`A` = almanac known), band if reported.
- `LOC ...` every 10 s: Android fix accuracy, speed, altitude, vertical accuracy, age, extras.
- `NMEA <GGA> | <GSA>` every 10 s, position blanked.
- `KLOC ...` every 10 s: Karoo LOCATION fields except lat/lon; the first one lists the field ids.
- Events: `GNSS started/stopped`, `First fix: TTFF ...`, `First satellites used ...`, `Karoo LOCATION stream: ...`,
  `Ride state: ...`, `Probe acquired/released by ...`.

File: `/sdcard/Android/data/io.github.madooroy.gpssignal/files/logs/gpssignal-YYYY-MM-DD.log` (cap 16 MB a day,
kept 14 days).

## Build and install (author's laptop)

- Folder `C:\dev\KarooGPSSignal`; copy `local.properties` from `C:\dev\PinionKarooExtension`.
- Run gradlew in **Android Studio's Terminal tab** (regular PowerShell lacks its JDK).
- karoo-ext token: `gpr.user` / `gpr.key` in `%USERPROFILE%\.gradle\gradle.properties`.
- `lint { checkReleaseBuilds = false }`: older AGP lint crashed on JDK 25 in release builds.
- Release APKs signed with the laptop's debug key; keep it that way so updates install over earlier versions.
- CI (`.github/workflows/build.yml`) runs `testDebugUnitTest assembleDebug` on every push, reading karoo-ext with
  the workflow's `GITHUB_TOKEN`, and keeps the debug APK as an artifact.

## Lessons carried over from Pinion

- Karoo caches a field's title in the profile: a changed `displayName` shows only after re-adding the field.
- In the profile editor Karoo draws its own sample (42) for numeric fields.
- `ViewEmitter.updateView` drops updates faster than about 1 Hz (graphical fields, step 2).
- RemoteViews on Android 8 rejects some setters; draw graphical fields into one bitmap (Pinion's `SplitFieldRenderer`).
- After a reinstall Karoo may not bind the extension again; restart the Karoo.
- Notes kept outside the repo (`C:\dev\notes\KarooLive\HandoffGpsSignal.md`); never commit them.
