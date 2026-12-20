# BodyTempGage

**English** · [Русский](README.ru.md) · [What's new](CHANGELOG.md)

A free, open-source app for the **Xiaomi Miaomiaoce MMC-T201-2 / MMC-T201-1** wearable
body thermometer, for **Android phones** and **Wear OS watches**. Put the gauge on, open
the app, and see body temperature right away. You don't need an account, a sign-in,
pairing or an internet connection.

<p align="center">
  <img src="docs/screenshots/phone-main.png" width="240" alt="Main screen: body and gauge temperature with a history chart">
  <img src="docs/screenshots/phone-main-dark.png" width="240" alt="Main screen in dark theme">
  <img src="docs/screenshots/phone-settings.png" width="240" alt="Settings: alert thresholds">
</p>
<p align="center">
  <img src="docs/screenshots/wear-main.png" width="200" alt="Watch: current temperature">
  <img src="docs/screenshots/wear-settings.png" width="200" alt="Watch: settings">
</p>

## Why use it instead of the official app

- **No account or sign-in.** You don't have to register or sign in anywhere. Install
  the app and it works.
- **Works offline, and your data stays on your device.** Your temperature readings never
  leave the phone or watch. The phone app goes online for one thing only: checking
  GitHub for a new version, which you can turn off. The watch app never goes online.
- **No pairing.** The app reads the thermometer's Bluetooth broadcasts, so the **phone
  and the watch can read the same gauge at the same time**.
- **A real Wear OS app.** It runs on the watch without the phone, and adds a tile and a
  watch-face complication.
- **More flexible alerts.** You can be alerted about both high and low temperature, each
  with a warning and an alarm level. You are also told when the gauge has come off the
  body or its battery is low.
- **Free, no ads or tracking, open source.**

## Features

**Phone**

- **Body temperature** estimated from the gauge's two sensors, plus the raw **skin
  (gauge) temperature**. Show one of them or both.
- **12-hour history chart** with your alert thresholds drawn on it. The history is kept
  when the app is restarted.
- **Background monitoring** keeps measuring with the app closed and shows the current
  temperature in a notification.
- **Notifications:**
  - high temperature (warning and alarm levels)
  - low temperature (warning and alarm levels)
  - gauge has come off the body
  - gauge battery is low (below 15%)
- **Gauge battery level**, signal strength, and when the last reading arrived.
- **Updates from GitHub:** when a new version is released, the app offers it when you open
  it. You can install it right away, postpone it for a day, or skip that version.
- °C or °F, English and Russian, light and dark theme.

**Wear OS watch**

- A **standalone app**: the watch reads the thermometer itself, so it keeps working
  when the phone is away.
- The same temperatures and alerts as on the phone.
- **"Temperature" tile** and **"Body temperature" complication** for any watch face.
- **Settings sync with the phone**: alert thresholds, selected gauge, display mode,
  °C/°F. Change them on either device and the other follows.
- **Updates from the phone:** when the phone finds a newer version for the watch, it
  offers to send it over Bluetooth; you then confirm the installation on the watch.
- To save the watch battery, background monitoring **turns itself off when the gauge
  sends no data** for a set time (5 minutes by default). You can change that time, or
  turn this off, in the watch settings ("Stop after no data").

## Installation

Requirements: a phone with **Android 8.0+** with Bluetooth LE; for the watch, **Wear OS 3+**.

### Phone

1. Open the **[Releases](https://github.com/AlekseyKapustyanenko/BodyTempGauge/releases/latest)**
   page and download `BodyTempGage-phone-<version>.apk` (under *Assets*).
2. Open the downloaded file. If Android asks, allow your browser or file manager to
   **install unknown apps**, then tap **Install**.
3. Google Play Protect may warn about an app from an unknown developer. Tap
   *More details → Install anyway*.

**Updates.** When a new version comes out, the app offers it the next time you open it:
tap **Install**, and the app downloads the APK, checks it and opens the Android
installer. The first time, Android asks you to allow the app to install apps. You can
also tap **Later** (the offer comes back in a day) or **Skip this version**. To check by
hand, or to turn the check off, open *Settings → Updates*. You can also install a newer
APK over the old one yourself, as above; your settings and history are kept.

If Android says the package conflicts with an existing one, the new version is signed
with a different key than yours. Uninstall the app first (settings and history are
lost), then install the new version. Versions up to 1.0.0 were signed with a temporary
key, so moving from them needs this once.

### Watch (Wear OS)

Wear OS has no file manager, so you install the APK over ADB:

1. Download `BodyTempGage-wear-<version>.apk` from the same release to your computer,
   and install [Android platform-tools](https://developer.android.com/tools/releases/platform-tools)
   (`adb`).
2. On the watch, go to *Settings → System → About → Versions* and tap **Build number**
   7 times. This turns on *Developer options*.
3. In *Settings → Developer options*, turn on **ADB debugging** and **Wireless debugging**.
   The watch and the computer must be on the same Wi-Fi network.
4. In *Wireless debugging*, tap **Pair new device**, then run on the computer:
   ```
   adb pair <IP>:<pairing-port>       # enter the code shown on the watch
   adb connect <IP>:<port>            # the address shown on the Wireless debugging screen
   adb install BodyTempGage-wear-<version>.apk
   ```

Any Wear OS sideloading app on your phone will also work instead of a computer.

**Updating the watch.** You only need ADB for the first installation. After that, when
a new version comes out, the phone app offers to update the watch too (after it has
offered its own update): tap **Update watch**. The phone downloads the watch APK, sends it
to the watch over Bluetooth, and the watch asks you to confirm the installation. The
first time, the watch also asks you to allow the app to install updates. *Settings →
Updates* on the phone shows the version installed on each connected watch. This works
for watches that already run a version newer than 1.0.0: from 1.0.0, update once more over ADB.

## How to use

1. Insert the battery into the thermometer and put it in your armpit.
2. Open the app and accept the terms, then allow **Bluetooth** access (on Android 13+,
   also allow **notifications** so you get alerts).
3. Pick your thermometer from the list of nearby gauges. They show up within a few seconds.
4. The main screen shows the temperature. After you put the gauge on, the readings take
   about **5 minutes** to settle while it warms up to your body.
5. Turn on **Background monitoring** to keep measuring and get alerts with the app closed.
   Set the alert thresholds in **Settings** (⚙).

## Troubleshooting

- **No thermometer in the list:** check that the battery is in and Bluetooth is on, and
  bring the phone closer. The gauge only broadcasts; it never shows up in the system
  Bluetooth settings, and that is normal.
- **Background monitoring stops by itself on the watch:** the watch turns monitoring off
  after a set time with no data from the gauge (see *Features*). Increase this time, or
  choose *Off*, in the watch settings. Check that the watch is within Bluetooth range of
  the gauge.
- **Monitoring stops on the phone:** some phones (Xiaomi, Huawei, Samsung and others)
  close background apps to save battery. In the system settings, allow the app to run
  in the background, or set its battery mode to *Unrestricted*.

## Privacy

The app collects nothing. Temperature readings stay on the device that took them. The
phone app only goes online to check GitHub for updates (you can turn this off), and
the request carries no data about you. Only settings are synced between your own phone and watch,
through Google Play services. The full text is in the
[privacy policy](docs/privacy-policy.md).

## Disclaimer

BodyTempGage is **not a medical device**. The body temperature is an estimate calculated
from the gauge's sensors and may differ from a clinical thermometer. Do not base medical
decisions on it, and see a doctor if in doubt. BodyTempGage is not affiliated with Xiaomi
or Miaomiaoce.

## For developers

Building, the project structure, how it works inside, and the release process are
described in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).
