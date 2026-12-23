# Changelog

What's new in each version of BodyTempGage. [Русская версия](CHANGELOG.ru.md)

The section for a version is published in its GitHub release and shown in the app when
it offers the update. Add the next version's section here (and in `CHANGELOG.ru.md`)
before pushing its tag.

## 1.4.0

- **New setting: alert only when crossing a threshold.** Turn on **Only when crossing a
  threshold** in Settings to stop the low-temperature alert that comes right after you put
  the gauge on. A low alert then needs the temperature to have been above the threshold
  first, and a high alert needs it to have been below. The setting is off by default and
  syncs between the phone and the watch. While it is on, a temperature that is already
  past a threshold when measuring starts does not raise an alert.

## 1.3.0

- **Alarms you have to switch off.** When the body temperature reaches the high (HH) or
  low (LL) alert threshold, when the gauge comes off the body, or when there has been no
  signal from it for 5 minutes, the phone and the watch now ring like an alarm clock: the
  alarm sound repeats (also in silent mode) and the device vibrates until you tap
  **Dismiss** on the notification (on the watch, swiping it away also dismisses it).
  Warnings for the inner thresholds stay ordinary notifications.
- On the watch, monitoring no longer turns itself off while an alarm is ringing; it
  turns off after you dismiss it if the gauge is still silent.

## 1.2.1

- Fixed: on the watch, background monitoring again turns itself off when the gauge is
  switched off. Old signals the system repeated after a scan restart no longer count as
  fresh data.

## 1.2.0

- **History chart: ranges, scrolling and zoom.** Buttons above the chart show the last
  15 minutes, 1, 3, 12 or 24 hours. Drag the chart sideways to look back in time and
  pinch to zoom in or out; scroll back to the right edge (or tap a range) to follow new
  readings again. The time axis now has labels along its whole length.
- The phone now keeps 24 hours of history instead of 12.

## 1.1.1

- Maintenance release to check updates: the app now updates itself from version 1.1.0,
  and the watch app is updated from the phone. Nothing else changes.

## 1.1.0

**Important:** releases are now signed with a permanent key. Version 1.0.0 was signed
with a temporary one, so this version can't be installed over it: uninstall 1.0.0 first
(on the phone and on the watch; settings and history are lost), then install 1.1.0.
Later updates install over the previous version as usual.

- **Updates from GitHub.** When a new version comes out, the phone app offers it when you
  open the app, with the list of changes. You can install it right away, postpone it for
  a day, or skip that version. *Settings → Updates* lets you check by hand or turn
  the check off.
- **Watch updates from the phone.** The phone offers to update the watch app too, and
  sends the new version over Bluetooth. You confirm the installation on the watch.
- **Fixed:** background monitoring could stop receiving data while the gauge was still
  on the body. On the watch it then turned itself off after the "Stop after no data"
  time. Monitoring now also resumes by itself when Bluetooth is turned back on.
- The phone app now has internet access, used only for the update check. You can turn
  the check off.

## 1.0.0

First release.

- Body temperature estimated from the gauge's two sensors, and the skin (gauge)
  temperature.
- 12-hour history chart with the alert thresholds.
- Background monitoring with high and low temperature alerts, and notifications when
  the gauge comes off the body or its battery is low.
- Wear OS app that works without the phone, with a tile and a watch-face complication,
  and settings synced with the phone.
- °C / °F, English and Russian.
