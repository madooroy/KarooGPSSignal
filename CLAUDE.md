# GPS Signal extension for Hammerhead Karoo

Karoo extension (`io.hammerhead:karoo-ext`) for GPS signal data fields. Structure copied from the author's
PinionKarooExtension (<https://github.com/madooroy/PinionKarooExtension>): same SDK use, Timber to one tag and a daily
file, `KarooExtension` service with `DataTypeImpl` fields.

- Repo `madooroy/KarooGPSSignal`, package / applicationId `io.github.madooroy.gpssignal`, extension id `gpssignal`.
- Author's Karoo: Karoo 2 (Android 8.1, single band; reports GPS, GLONASS and BeiDou). Karoo 3: Android 13, L1 + L5, also Galileo
  and BeiDou.

## Status

**0.1.0 (plan step 2, 2026-12-08):** the real fields. Running on the author's Karoo 2 since 2026-12-08 07:50
(previews and live values checked; Sky View key added after the first look). **Ride file checked** on a recorded
13-minute walk in leafless winter woods (2026-12-08 08:40, build 2b00046): intervals.icu (Hammerhead's own
connection, custom streams with record fields `GPS Signal`, `GPS Sats Used`, `GPS Accuracy`) showed all three for
the whole walk: signal mostly 30-34 dB-Hz (Fair), sats 11-15, accuracy about 3.2 m with two 9.6 m spikes. The strip
then read "Signal on last ride 13:33", mostly Fair with short Good stretches; in the open the same morning it was
Good to Excellent. A Coros Pace 3 recorded alongside as a reference track (1194 m against the Karoo's 1229 m).

Step 1, the probe (0.0.1-probe), answered (Karoo 2, 2026-12-08): GnssStatus works after the adb grant; the Karoo 2
reports GPS, GLONASS and BeiDou; top-4 C/N0 about 21-33 dB-Hz indoors by a window, 38-40 outside (peak 42.6); Karoo's
`LOC_ACCURACY` is exactly Android's accuracy (metres), steps and lags; GnssStatus arrives with a **passive** request
while Karoo's GPS runs, on the ride page and the home screen; the ephemeris flag is unreliable (fewer than used);
BeiDou satellites can report elevation 0 / azimuth 0 (position unknown).

## Fields (extension id `gpssignal`)

| typeId | Name | Kind | Shows |
|---|---|---|---|
| `gps_signal` | GPS Signal | drawn | 5 bars + level word; below: "38 dB-Hz, top 4" or "searching 0:41" |
| `sats_used` | GPS Sats | numeric (Karoo draws it) | satellites used |
| `satellites` | Satellites | drawn | used/in view; below: used per constellation |
| `gps_accuracy` | GPS Accuracy | drawn | coloured dot (<=5 m green, <=15 amber, else red), profile unit big, other below |
| `sky_view` | Sky View | drawn | horizon + 45 deg rings, north up; GPS circle, GLONASS diamond, Galileo square, BeiDou triangle, QZSS triangle down, others hexagon; filled = used, hollow = tracked; size = C/N0; key of the constellations seen: beside the circle in a wide cell (with used/tracked counts), below it in a tall one, else in the title row |
| `signal_ride` | Signal on Ride | drawn | bars over the ride (mean per column), colour = level; "Signal on last ride" after it until the next; "Signal, last 10 min" before any ride (cleared each time the monitor starts); ride length top left |

Levels (`SignalLevel`, top-4 C/N0 smoothed by `SignalSmoother`, alpha 0.3): Poor < 24 <= Weak < 29 <= Fair < 34 <= Good
< 39 <= Excellent; a level is left only 1 dB past its edge; Searching after 3 reports without a fix.

Ride file (`fitFile="true"`): records "GPS Signal" (dB-Hz, uint8), "GPS Sats Used" (uint8), "GPS Accuracy" (m,
float32), each second while recording with satellites used (paced by Karoo's ELAPSED_TIME stream, as Pinion); session "GPS Avg Signal" (uint8) and "GPS Weak Time" (s below Fair
or without a fix, uint32), written every 10 s when changed. Developer field numbers 0-4.

## Layout

- `SatSummary.kt`: `Sat`, `Summary`, constellation names, L1/L5 band, log lines. `SignalLevel.kt`: levels and
  smoothing. `SignalHistory.kt`: per-second values for the strip and ride stats. `Units.kt`: m/ft, durations. All pure
  Kotlin with unit tests.
- `GnssMonitor.kt`: singleton. **Passive provider only** (desk-test switch on the status screen asks the GPS
  provider, never kept). GnssStatus + location (accuracy, GPS provider fixes only) on its own HandlerThread;
  `StateFlow<GpsState>`. Runs while held: each field view/stream (holder per view), the ride, the status screen.
  Logs a `SAT` line every 10 s and each level change. Searching when GNSS stops or no report comes for 3 s
  (`checkStale`, called each second by the service), so the fields never freeze on the last reading. Each start uses
  fresh listeners with a generation number; late reports from a stopped run are dropped. `releaseAllExcept` lets the
  service drop every holder it gave out when it is destroyed.
- `extension/GpsSignalExtensionService.kt`: ride state (one RideState consumer, registered once in `onCreate`; holds
  the monitor during a ride), stale check and history tick each second, `startFit`. Retries the monitor every 15 s
  after a permission grant.
- `extension/GpsDrawnDataType.kt` (`GpsField` enum, `Samples` for the profile editor) + `GpsFieldRenderer.kt`:
  one bitmap per field in Karoo's fonts (`relative`, `ibm-plex-sans-condensed`), label top right, transparent
  background, redraw at most once a second. `res/layout/field_image.xml`.
- `extension/SatsUsedDataType.kt`: the numeric GPS Sats field.
- `MainActivity.kt`: asks for location (Android's prompt works on the Karoo 2 too). Precise location is needed:
  with "approximate" only (Android 12+) or a refusal it says so and shows a button to ask again, or to open the
  app's settings once Android stops showing its prompt. Live status, desk test switch.

## Build and install (author's laptop)

- Folder `C:\dev\KarooGPSSignal`; copy `local.properties` from `C:\dev\PinionKarooExtension`.
- Run gradlew in **Android Studio's Terminal tab** (regular PowerShell lacks its JDK).
- karoo-ext token: `gpr.user` / `gpr.key` in `%USERPROFILE%\.gradle\gradle.properties`.
- `lint { checkReleaseBuilds = false }`: older AGP lint crashed on JDK 25 in release builds.
- Release APKs signed with the laptop's debug key; keep it that way so updates install over earlier versions.
- CI (`.github/workflows/build.yml`) runs `testDebugUnitTest assembleDebug` on every push, reading karoo-ext with
  the workflow's `GITHUB_TOKEN`, and keeps the debug APK as an artifact.

## Review (2026-12-08, before 0.1.0)

An independent review agent read the code. Fixed: fields froze on the last reading when the GPS stopped; the ride
file was written on a free-running 1 s loop; a ride watcher started on every Karoo reconnect; holders could outlive
the service; stale reports after a restart; the rolling strip joined runs hours apart; shared SimpleDateFormat in
FileLogTree (Pinion has the same code); Sky View key counted untracked satellites and could overflow; QZSS looked
like GPS; probe leftovers removed. **Open, needs a Karoo 3:** Android 10+ delivers location only while the app counts
as in use, unless it has background location; whether Karoo's binding of the extension service passes that on is
unknown. If a Karoo 3 rider sees Searching with the status screen closed, add ACCESS_BACKGROUND_LOCATION ("Allow all
the time").
**Karoo 3, confirmed (2026-12-13):** Chris Heck on Facebook: on his K3 (latest firmware, also Ki2 and myWindsock
extensions) the status screen's desk test worked but on the ride every field stayed on Searching. That is the
while-in-use restriction. 0.1.1 adds ACCESS_BACKGROUND_LOCATION: the status screen asks for "Allow all the time"
after precise location (Android 11+ answers by opening the app's location settings; after a refusal the button opens
app settings), `GpsState.needsBackground` makes GPS Signal's detail line say "open GPS Signal: allow location all the
time" while searching, and the service re-reads the permissions every 15 s. Karoo 2 (Android 8.1) is unaffected.
**First Karoo 3 report (2026-12-08, about 10:25):** Lee A Dorney, who asked for the extension on the Hammerhead Karoo
Facebook group, replied to the release post that 0.1.0 "works fine on a k3". No screenshot yet; whether the fields
showed values with the GPS Signal app closed was not stated, but riders do not keep it open, so likely yes.

## Releases

- The version lives in `app/build.gradle.kts` (`versionName`, `versionCode`; the `KarooExtension` constructor takes
  `BuildConfig.VERSION_NAME`) and in `app/manifest.json` (`latestVersion`, `latestVersionCode`, `latestApkUrl`,
  `releaseNotes`). `ReleaseVersionTest` fails unless they agree and the APK URL names the release's APK.
- The app points Karoo at `releases/latest/download/manifest.json` (meta-data `io.hammerhead.karooext.MANIFEST_URL`),
  so the release must be marked Latest and carry two assets: `karoo-gps-signal-<version>.apk` (the release APK,
  renamed) and `manifest.json` (copied from `app/`). Forgetting the manifest gives a 404; check both download.
- Steps: bump the version in both places, `testDebugUnitTest assembleRelease` on the laptop (its debug key signs
  release builds, so updates install over earlier ones), then a GitHub release tagged `v<version>` on the website
  (the cloud session cannot create releases or push tags).
- awesome-karoo (<https://github.com/timklge/awesome-karoo>): entries now live in `extensions.json` (validated by
  `extensions.schema.json`), not the README. Pull request from the author's fork, branched from upstream `master`.
- **0.1.0 released 2026-12-08** (tag v0.1.0 on main after PR #1, versionCode 2): assets `karoo-gps-signal-0.1.0.apk`
  (2.9 MB, release build from the laptop, installed on the Karoo 2 first) and `manifest.json`; both download, the
  latest-release manifest URL answers. Reviews before it: two passes by an independent agent and `codex review` on
  the laptop (no findings). **0.1.1 released 2026-12-13** (tag v0.1.1 on main b84f6c0, versionCode 3) for the Karoo 3 background location fix: assets `karoo-gps-signal-0.1.1.apk` (2.9 MB, includes ACCESS_BACKGROUND_LOCATION) and `manifest.json`; the latest-release manifest URL serves 0.1.1. 0.1.0 had 64 APK downloads by then.
- awesome-karoo pull request #111 (<https://github.com/timklge/awesome-karoo/pull/111>, 2026-12-08) from the fork's
  branch `karoo-gps-signal` (one commit on upstream `master` d514059): entry "KarooGPSSignal", compatibility "both",
  tags data-fields, gps, satellites, fit-recording. The fork's own `master` lags upstream (14 commits behind then).
  **Merged by timklge 2026-12-09 07:42.** (The "Deploy site to GitHub Pages" run on the PR showed "No jobs were run":
  that workflow skips fork PRs; harmless.)

## Lessons carried over from Pinion

- Karoo caches a field's title in the profile: a changed `displayName` shows only after re-adding the field.
- In the profile editor Karoo draws its own sample (42) for numeric fields.
- `ViewEmitter.updateView` drops updates faster than about 1 Hz (graphical fields, step 2).
- RemoteViews on Android 8 rejects some setters; draw graphical fields into one bitmap (Pinion's `SplitFieldRenderer`).
- After an uninstall and reinstall Karoo may not bind the extension again; restart the Karoo. An `adb install -r` over
  the installed app needed no restart (2026-12-08: the fields redrew in the new version while on screen).
- Notes kept outside the repo (`C:\dev\notes\KarooLive\HandoffGpsSignal.md`); never commit them.
