# Systidal

**Version 1.28** · see [CHANGELOG.md](CHANGELOG.md) for what changed in each release.
Until version 1.26 the app was called Pulseline.

An Android app for the Hilo (Aktiia) band and cuff. It downloads the band's 30-second pulse
recordings, shows heart rate, signal quality and movement, takes paired band-and-cuff readings,
and tests whether your pulse shape can predict your blood pressure.

Systidal is not affiliated with Hilo or Aktiia and is not a medical device.

## Build and install

1. Install a recent Android Studio.
2. **File > Open** and choose this project's folder. Let Gradle sync finish. If Studio offers to
   install Android SDK Platform 37.2, accept.
3. On your phone, turn on **Developer options > USB debugging** and connect it by USB.
4. Choose your phone in the device menu and press **Run**.

From a terminal instead: `./gradlew installDebug` (Windows: `gradlew.bat installDebug`).

Requires Android 12 or newer.

## Publishing

Published builds must be signed with your own release key, not the debug key. See
[Signing keys](#signing-keys). Without the release key, release builds come out unsigned.

## Signing keys

Signing keys go in a folder named `keystore` inside the project. Create it if it isn't there. Git
ignores the whole folder: never commit keys, and keep backups somewhere private.

**Debug key (everyday builds from Android Studio).** Put your Android debug signing key in the
folder as `debug.keystore`. Android only lets an app be updated by a build signed with the same key.
Copy the same key to each computer you build from, and every build updates Systidal on your phone
and keeps its data. Without it, the build uses that computer's own debug key. The build expects a
standard Android debug key (password `android`, alias `androiddebugkey`). Don't use it to publish
the app.

**Release key (published builds).** Put your own release key in the folder (for example
`release.jks`) with a file named `release.properties` next to it:

```
storeFile=release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Losing the release key means you can never publish an update to the same app again, so back up both
files somewhere safe and private (for example an encrypted drive or password manager).

## First run

1. Allow Bluetooth when asked.
2. Tap the gear icon (**Devices**), then **Scan**.
3. Next to your band (usually named `AKTIIA…`), tap **Use as band**.
4. Press the cuff's button to wake it, scan again, and tap **Use as cuff** next to it.

## Band storage and clock

The band keeps recordings and activity until it is told to delete them. Hilo does that after each
sync (`CA FE` on the waveform channel, `07` on the activity channel).

- **Using Hilo too:** leave **Devices > Clear band after sync** off (the default). Systidal then
  leaves everything on the band for Hilo.
- **Not using Hilo:** turn it on, or the band will fill up. Systidal deletes only when every
  recording and activity packet is confirmed saved on the phone, the download had no gaps, and the
  band's waiting count didn't change during the sync (a change means a recording finished
  mid-sync). Otherwise it waits for the next sync. Data cleared by Systidal won't reach Hilo.

Each sync also sets the band's clock to the phone's time in UTC, using the same message as Hilo
(checked against Hilo's own clock writes).

## Check that Hilo still gets your data (only if you use Hilo)

With clearing off, Hilo should still receive everything. Confirm it before relying on that:

1. Let Hilo sync, then **force stop** Hilo.
2. Wear the band for an hour or two so it records something new.
3. In Systidal, tap **Sync now**. Note how many recordings it saved.
4. Open Hilo and let it sync. Its readings for that period should appear as normal.

## Taking paired readings

Calibrate tab:

1. Force stop Hilo. Sit quietly for 5 minutes, cuff on the arm *without* the band, at heart level,
   band arm resting on a table.
2. **Signal check**: the band records for 30 seconds. Continue only if the signal looks good.
3. **Paired reading**: the cuff inflates while the band records. The reading and the recording are
   saved together. Wait a minute between readings (the button counts down).

Press the cuff's own button to release it at any time.

**When to calibrate.** The model needs readings on 7 different days, and spreading readings
over days matters far more than taking many at once. So the app front-loads short sessions,
then tapers off. The Today screen and the Calibrate tab show when the next one is due, and the
Calibrate tab gets a dot when it is:

- Building: 2 readings a day until the model passes its test. With no days missed, it can
  first be tested after 7 days.
- Confirming: once it passes, 2 readings every 3 days until you have 14 days of readings
  (fully calibrated in about two weeks).
- Maintaining: 2 readings about every 4 weeks, like Hilo.
- Rechecking: if it hasn't passed after 14 days, or stops passing, 2 readings every 3 days
  until it passes again.

Sessions fall due at 7 AM on their day, so reminders never arrive overnight. Missing a day only
pushes things back a day.
It also suggests the time of day (morning, afternoon or evening) you've covered least.

The model needs at least 12 clean pairs over 7 different days before it is tested. It is tested
leave-one-day-out: each day is predicted by a model fitted on the other days only, because
readings minutes apart are nearly identical and would flatter it. To pass, it must beat guessing
your average by at least 10% for both numbers, and beat 95% of 199 shuffles where each day's cuff
readings are moved onto another day's recordings. In simulations this test falsely passes about
5% of the time or less, and catches a real relationship 89% of the time with 7 days and 97%+
with 10 or more.

Estimates are left out when a pulse shape is far from the ones in your paired readings (over 4
standard deviations), or when the result would be more than 15 mmHg outside your cuff readings.

## What has been verified

- Decoding of recordings, activity and cuff readings was tested against private Bluetooth captures
  from a real band and cuff, and matched Hilo. The captures are health data, so they aren't included.
- Heart rates from the band matched the cuff's pulse within a few beats.
- Syncing and paired readings have been run on a phone with a real band and cuff.
- Missed-dose notifications, restoring on a new phone and behaviour on other phones haven't been
  confirmed yet.

## What is inferred, not confirmed

- Activity values (time not worn, asleep, moving, still) are inferred from the data's patterns.
  Steps are confirmed: they come from the first value of each 10-minute `0x81` entry, and daily
  totals match Hilo's. Charging is confirmed too: the band logs event `0x40` when it goes on the
  charger and `0x41` when it comes off, and records nothing in between.
- Band status codes 04 and 05 during a recording probably mean movement or poor contact.
- Signal-check recordings stay on the band until Hilo next syncs. It is not known how Hilo treats
  them.

## In the background

- **Sync** runs about every 3 hours, even with Systidal closed, whenever the band is near the
  phone with Bluetooth on. It waits if you're using the band in the app.
- **Notifications** (allow them when asked): calibration due, band battery at 20% or lower, and
  no sync for a day. Each is sent once per occasion.
- **Weekly backup**: a light copy is saved to `Downloads/Systidal/systidal-auto-DATE.zip`:
  every reading, recording measurement, activity, sleep and medication record, but not the
  Bluetooth capture, and waveforms only for paired recordings, so backups stay small. The two newest automatic
  backups are kept. Downloads you make yourself (full, with everything) are never deleted.

All three can be turned off in Devices > In the background.

## Arranging the Today screen

Press and hold any card on Today to arrange them. Drag a card by its handle, or use the arrows,
then tap **Done**. **Reset to default** puts them back in the original order.

## Light and dark

Devices > Appearance: **Phone** follows your phone's dark theme setting, or choose **Light** or
**Dark** for Systidal only.

## Sleep, resting heart rate and HRV

- **Sleep** comes from the band's own detection: the second value of each 10-minute summary is
  seconds asleep, and is only ever non-zero at night. A night runs from the first to the last
  asleep minute, joining gaps of up to 90 minutes; at least an hour asleep counts as a night.
- **Correcting a night**: if the band got your bedtime or wake time wrong, tap **Edit times** on the
  Sleep card, or **All nights** and then any night. Time asleep is then everything between your
  times, except stretches the band saw you awake while wearing it. Resting heart rate and HRV use
  your times too. **Use the band's times** undoes it. Corrections are in backups and in
  `sleep_and_overnight.csv`.
- **Resting heart rate**: the average of the three lowest clean heart rates recorded while
  asleep.
- **HRV**: the median RMSSD of clean recordings while asleep. Beats are timed at the midpoint of
  each upstroke, interpolated between samples. Treat it as a trend, not an exact figure.

## Medication reminders

Add medications from the Medications card on Today (or Manage). Type a generic or brand name
and pick from the list, or type any medicine by hand. Each medication has a type, an optional
dose and notes, and one of these schedules:

- Daily, at one or more times
- Weekly, on the days you choose
- Every few days (2 to 30), starting today or tomorrow
- Monthly, on a day of the month (the last day in shorter months)
- As needed: no reminders; log doses when you take them

Reminders arrive as notifications with Taken, Snooze 10 min and Skip buttons, and today's
doses can be marked on the Today screen. Until you mark a dose taken or skipped, the reminder
comes back every hour; it stops when the next dose is due or 12 hours after this one was. Reminders are on time if you allow "Alarms &
reminders" for Systidal (the Medications screen offers a button); otherwise they can be up
to 10 minutes late. They are set again after the phone restarts or the clock changes, including
snoozed ones. If the phone was off when a dose was due, a "Missed reminder" notification appears once
it is back on. Every
dose you mark goes into `medication_log.csv` in the data download.

The list (`app/src/main/assets/bp_medications.csv`) has 95 common US blood pressure
medicines and combination pills, with brand names and type. It was compiled by hand, because
the workspace that built this couldn't reach NLM's RxNorm service. Edit the file to add
entries. Systidal doesn't check doses or interactions.

## Band firmware

Systidal reads the band's firmware version on every sync. Everything was worked out on
`G1-3.0.0-g634d2e05`. If the band reports a different version (for example, after the Hilo
app updates it), you get a notification and Devices shows a "Band firmware" card. Until you
tap "Readings look right", Systidal won't clear data from the band, so nothing is lost if
the new firmware sends data differently. Systidal can't look up or install updates and
never touches the band's firmware-update service.

**If you connect the band to the Hilo app, Hilo may update its firmware, and there's no
guarantee Systidal will still work afterwards.** To be completely sure the firmware isn't
updated, uninstall the Hilo app.

## Data saved for export

Everything read from the band and cuff is written to the phone the moment it arrives, before it
is decoded, so nothing is lost if decoding fails, a transfer is cut short or the app closes:

- complete recordings, plus incomplete ones as raw bytes
- every cuff message, including errors and readings not used for the model
- activity packets exactly as received, plus the decoded entries
- a raw capture of every notification, read, write, subscription and connection event, with
  millisecond timestamps, plus the app's log. This is kept for 14 days: it is only needed to
  check recent transfers, and the decoded data is kept for good
- a report of any crash, with the app version and where it happened (shown in Devices >
  Diagnostics)

**Devices > Your data > Download** (also on Insights) saves all of it as one zip in
`Downloads/Systidal` on the phone; **Share** sends it to another app instead. `README.txt`
inside explains each file.
Devices shows how much space it uses. Only **Delete all Systidal data** removes it; it can also
delete the backups in `Downloads/Systidal` if you tick the box.

**Devices > Your data > Restore from a backup** reads a download or weekly backup made with version
1.18 or later, including those from before the rename, in `Downloads/Pulseline`. It only adds what's missing and never changes what is already on the phone. A
download restores everything except the Bluetooth capture, damaged recordings and crash reports. A
weekly backup restores the same, but only paired recordings keep their waveforms.

With clearing off, the band keeps recordings, so each sync re-reads ones Systidal already
has. Duplicates are dropped from the decoded data.

Each recording's measurements are saved in an index (`record_index.tsv`) when it first arrives,
so screens open quickly however long the history gets; a recording's samples are read only to
draw it or for a full download.

## Tests

`app/src/test` has unit tests for the decoding, signal analysis, steps, sleep, the model test,
the calibration schedule, medications, firmware checks, stored files, backup and restore, Bluetooth
replies and disconnects, sync checks, matching and crash reports. They run on made-up
data in the devices' format, generated by `TestData.kt`.
In Android Studio, right-click `app/src/test/java` and choose **Run 'Tests in…'**.

## Safety

Use your cuff, not these estimates, for anything that matters. Don't use Systidal to diagnose
anything, change medication or ignore symptoms.

## Project layout

- `core/`: protocol constants, decoders, signal processing and the model (no Android code)
- `ble/`: Bluetooth connection, band and cuff clients, scanner
- `data/`: on-device storage, export, and restoring backups
- `engine/`: syncing, analysis, background work, reminders and notifications
- `ui/`: Jetpack Compose screens

## License

Copyright (C) 2026 thefudd

Systidal is free software, licensed under the GNU General Public License, version 3 or later
(GPL-3.0-or-later).
You may use, change and share it, but if you distribute it or a modified version, you must provide
the source code under the same license. It comes with no warranty. See [LICENSE](LICENSE).
