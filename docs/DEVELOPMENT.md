# BodyTempGage — developer notes

Technical documentation for building and releasing the apps. For what the apps do and
how to install them, see the [README](../README.md).

## How it works

The thermometer continuously broadcasts Xiaomi **MiBeacon** service data (UUID `0xFE95`).
Each frame carries object `0x2000` with two raw thermistor readings (skin side and
environment side) plus a battery byte. Body temperature is not transmitted by the device;
it is estimated from both sensors by `BodyTempPredictor` (`:core`): a second-order
polynomial in the skin temperature plus a correction proportional to the skin-to-outer
gradient, engaged once the skin sensor reaches body range (≈31.3 °C), floored at the skin
temperature and rate-limited:

```
core = A + B·Tskin + C·Tskin² + D·clamp(Tskin − Touter, 0, maxDelta)
```

The MMC-T201-2 uses a lighter gradient weight `D` than the T201(-1). An earlier community
formula is discussed in [ble_monitor issue #264](https://github.com/custom-components/ble_monitor/issues/264).

The gauge never transmits a computed body temperature: the official app calculates it
on the phone from this same sensor pair. Both apps read the gauge purely from its BLE
advertisements — no pairing or GATT connection is required.

The parsers and decoders live in the pure-Kotlin `:core` module and are covered by unit
tests with real captures (advertisement from issue #264).

### Keeping the background scan alive

`BleEngine` (in `:common-android`) owns one filtered scan shared by the UI and the
monitoring service. Android silently ignores a scan start once an app has started 5 scans
within 30 s, so the engine only restarts the scan when the scan mode really changes
(on the watch, opening or closing the UI never restarts it) and defers starts that would
exceed that budget (`ScanStartLimiter` in `:core`). A watchdog restarts a scan that has
delivered nothing for 90 s, failed scans are retried, and the scan resumes by itself
when Bluetooth is turned back on.

### Update check (phone app)

`app/update/` checks `releases/latest` of this repository on the GitHub API when the app
comes to the foreground (at most hourly, `UpdatePolicy` in `:core`), and offers a newer
version in a dialog: *Install*, *Later* (24 h) or *Skip this version*. *Install*
downloads the `BodyTempGage-phone-*.apk` asset into the cache, verifies it against the
release's `SHA256SUMS` and its signing certificate against the installed app's, then
opens the system installer through a `FileProvider`. This relies on the asset names
written by the release workflow, and on every release being signed with the same key:
set the signing secrets below, or each release gets a new throwaway key and cannot be
installed over the previous one.

The watch is updated from the phone, the same way as in To GIS with love: the watch app
advertises its versionCode as a Data Layer capability (`WearUpdateContract`), the phone
(`WatchUpdater`) offers the release's `BodyTempGage-wear-*.apk` to a watch with an older
version, downloads and verifies it, and streams it over a `ChannelClient` channel
(`/update/wear-apk`). On the watch, `WearUpdateReceiver` stores it and `InstallActivity`
installs it through a `PackageInstaller` session, which the user confirms. The check can be turned off in Settings; it is the
only network access the apps make (the Wear app has no `INTERNET` permission).

## Project structure

| Module            | Contents |
|-------------------|----------|
| `:core`           | Pure JVM Kotlin: MiBeacon parser, T201 decoder, threshold state machine, settings-sync snapshot/merge policy, models. No Android dependencies. |
| `:common-android` | Shared Android library used by both apps: BLE scan (`BleEngine`), in-memory reading hub, DataStore settings, and phone↔watch settings sync over the Wearable Data Layer. |
| `:app`            | Phone app: Jetpack Compose UI, BLE scanning, foreground monitoring service, fever alerts. |
| `:wear`           | **Wear OS companion**: Compose-for-Wear UI, its own BLE advertisement scan and monitoring service, local alerts, and settings sync with the phone. |

### Wear OS companion

The watch app reads the thermometer **directly** over BLE advertisements (it does not proxy
through the phone), shows the same temperatures, and raises the same fever / low-temperature
alerts. Alarm thresholds, the selected gauge, display mode, °F, alerts-on/off and crossing-only alerts are **synced
both ways** with the phone over the Wearable Data Layer — change them on either device and the
other follows (last-write-wins). To spare the watch battery, background monitoring
**auto-disables** after a configurable number of minutes with no reading from the gauge
(default 5 minutes, or *Off* to never auto-disable) — set it in the watch's Settings. The Wear app installs and runs standalone (declared
`com.google.android.wearable.standalone`); it shares the phone's `applicationId`
(`com.bodytempgage`) and signing key, which the Data Layer requires for pairing. Build it with
`./gradlew :wear:assembleDebug` (APK at `wear/build/outputs/apk/debug/`).

It also provides a **"Temperature" tile** (long-press the watch face → add tile) showing the
current body temperature — coloured by the warning/alert bands — with the gauge temperature and
battery below, and a **"Body temperature" watch-face complication** that can be assigned to any
short- or long-text slot on the clock screen (long-press the watch face → customize →
complications). Tapping either opens the app.

## Building

Requirements: JDK 17+, Android SDK (compileSdk 35). Open in Android Studio, or:

```
./gradlew :app:assembleDebug     # APK at app/build/outputs/apk/debug/
./gradlew :core:test             # protocol unit tests, no Android SDK needed
```

In environments without the Android SDK / access to `dl.google.com`, set `SKIP_ANDROID=1`
to work with `:core` alone (`SKIP_ANDROID=1 ./gradlew :core:test`).

### Screenshots

The README screenshots in [`screenshots/`](screenshots/) are rendered from the real
Compose screens with synthetic readings (Paparazzi / layoutlib), not captured on a device.

### Release / Play Store builds

```
scripts/build-release.sh          # release APKs (adb-installable)
scripts/build-release.sh bundle   # .aab bundles for Play Console upload
```

Release builds are minified (R8). With a `keystore.properties` in the repo root (copy
`keystore.properties.example` and point it at your upload keystore) they are signed with
the real upload key; without it they fall back to the debug key, which is fine for
sideloading but not for Play. Both apps must share one key — the Wearable Data Layer
only pairs identically-signed packages. The wear module uses version codes 100000+ so
both bundles can live in one Play listing.

### GitHub Releases (CI)

The release workflow ([`.github/workflows/release.yml`](../.github/workflows/release.yml))
builds both release APKs and publishes them, with `SHA256SUMS`, as a GitHub Release.
Start it either way:

- **From the web:** *Actions → Release → Run workflow*, enter the version (`1.2.3`).
  If tag `v1.2.3` exists it is built; otherwise the workflow creates it on the branch
  chosen there (normally `main`). Running it again for the same version rebuilds the
  release and replaces its files and notes.
- **With git:** `git tag v1.2.3 && git push origin v1.2.3`.

Don't create the release by hand on the Releases page: the workflow creates it (if one
exists, it uploads the files into it and replaces its notes).

**Changelog first.** Before tagging, add a `## 1.2.3` section to both
[`CHANGELOG.md`](../CHANGELOG.md) and [`CHANGELOG.ru.md`](../CHANGELOG.ru.md). The
workflow builds the release notes from them with `scripts/release-notes.sh` (run it
locally to preview) and fails before building if either section is missing; a
pre-release tag such as `v1.3.0-beta1` may use the `## 1.3.0` section. The notes carry
both languages between `<!-- notes:en/ru/end -->` markers; the phone app shows the
user's language (`ReleaseNotes` in `:core`), for every version newer than the installed
one, when it offers the update.

The `:core` tests run first; a failure stops the release. The tag sets the version:
`vX.Y.Z` (X ≤ 9, Y and Z ≤ 99) gives versionName `X.Y.Z` and versionCode
`X*10000 + Y*100 + Z` (watch: `100000 +` that); a suffix such as `v1.3.0-beta1` makes a
pre-release with the same versionCode. Locally the same is
`-PappVersionName=1.2.3 -PappVersionCode=10203`; without them builds are `1.0` / 1.

Releases are signed with the key in these repository **secrets** (*Settings → Secrets
and variables → Actions → Secrets*; repository *variables* are not read, and would
expose the key):

| Secret              | Value                                              |
|---------------------|----------------------------------------------------|
| `KEYSTORE_BASE64`   | the keystore file, `base64 -w0 upload-keystore.jks` |
| `KEYSTORE_PASSWORD` | `storePassword`                                    |
| `KEY_ALIAS`         | `keyAlias`                                         |
| `KEY_PASSWORD`      | `keyPassword`                                      |

They are required: without them the workflow fails before building. Every release must
be signed with the same key, or it can't be installed over the previous one and the
in-app updates (phone and watch) stop working. Keep a backup of the keystore and its
password.

The privacy policy served to users lives in [`docs/privacy-policy.md`](privacy-policy.md)
([русская версия](privacy-policy.ru.md)) — publish `docs/` with GitHub Pages so the
in-app link and the Play listing can point at it.
