# Systidal changelog

Each release goes up by 0.01 (1.11, 1.12, …). The version is shown at the top of README.md
and at the bottom of "What Systidal does and doesn't do" in Devices.

## 1.28 (Dec 23, 2026)

- Shows when the band was charging: the hours are blue with a charging symbol on the steps chart,
  and charging time is shaded on the 24-hour heart rate and estimate charts
- Activity today shows how long the band charged

## 1.27 (Dec 23, 2026)

- New app ID, com.systidal, ready for publishing
- Release builds are signed only with your own release key; without one they come out unsigned

## 1.26 (Dec 23, 2026)

- Pulseline is now called Systidal. It updates in place: everything on your phone is kept
- New icon: a rolling tide with a heartbeat rising out of it, also in the notification and themed icons
- New downloads and weekly backups go to Downloads/Systidal. Backups in Downloads/Pulseline can still be
  restored, and old weekly ones are tidied up as before

## 1.25 (Dec 23, 2026)

- Light and dark modes: Devices > Appearance lets you choose Light, Dark, or follow the phone
- Cards stand out more from the background: white with a soft shadow on light grey in light mode, and
  lighter cards with a thin outline on a near-black background in dark mode
- Band firmware card: a warning that connecting to the Hilo app may update the firmware, and that
  uninstalling Hilo is the only sure way to prevent it

## 1.24 (Dec 23, 2026)

- Medication reminders come back every hour until you mark the dose taken or skipped. They stop when the
  next dose is due, or 12 hours after the missed one

## 1.23 (Dec 23, 2026)

- Press and hold a card on Today to put the cards in any order
- Sleep: see every night under All nights, and correct a night's bedtime and wake time when the band got
  them wrong. Time asleep, resting heart rate and HRV then use your times
- Sleep corrections are saved in backups and restored with them

## 1.22 (Dec 21, 2026)

- Heart rate fix: the smaller second wave in each pulse is no longer counted as a heartbeat. At slower heart
  rates this could double the reading, or mark a good recording as poor
- Heart rates, HRV and pulse shapes are worked out again for every stored recording the first time you open the
  app, so past values and blood pressure estimates may change
- Measurements restored from a weekly backup without their waveforms are kept, but can't be worked out again

## 1.21 (Dec 21, 2026)

- Code tidy-up: storage and syncing no longer depend on the screens. Nothing should look or work differently
- README brought up to date

## 1.20 (Dec 21, 2026)

- Insights and the Sleep card say which night they show, instead of calling an older night "last night"
- If Android has stopped asking for the Bluetooth permission, there's now a button to open its settings
- Cancelling the Bluetooth permission question no longer counts as allowing it
- Unsaved changes to a medication are kept if Android closes the app in the background

## 1.19 (Dec 21, 2026)

- Built with current tools and libraries (Android Gradle plugin 9.5.3, Gradle 9.9.4, Kotlin 2.5.0, SDK 37.2, Compose 2026.12.00). Nothing should look or work differently
- The log no longer says interrupted activity data was saved when it wasn't

## 1.18 (Dec 21, 2026)

- Blood pressure estimates are hidden when a pulse is too different from your paired readings, or the result would be far outside your cuff readings
- If the phone was off when a dose was due, a "Missed reminder" notification appears when it's back on
- Snoozed medication reminders survive a restart
- Restore from a backup (Devices > Your data), for backups made with this version or later
- Delete all data can also delete the backups in Downloads/Systidal, and says what it leaves behind
- Turning on Weekly backup takes effect right away, even if background sync is off

## 1.17 (Dec 21, 2026)

- If the band or cuff disconnects during a measurement, Systidal says so right away instead of waiting up to two minutes
- Stopping while it is still connecting closes the connection, so the next attempt starts clean
- A late Bluetooth reply is no longer mistaken for the answer to a newer request
- If the band or cuff stops answering, Systidal reconnects before the next sync or reading
- Today screen order: Band first, then blood pressure, activity, sleep and pulse, with Medication last
- Tests for the new connection handling

## 1.16 (Dec 21, 2026)

- Code cleanup: fixed code analysis warnings. Nothing should look or work differently
- Build uses Gradle 8.14.9

## 1.15 (Dec 21, 2026)

- Faster and lighter with a long history: each recording's measurements are saved to an index,
  screens no longer read every waveform, and a recording's samples load only when it is shown
- The model test reruns only when paired readings change
- The Bluetooth capture is kept for 14 days instead of forever
- Weekly automatic backups are light (no raw waveforms or Bluetooth capture); Download still saves everything
- Crash reports are saved, shown in Devices > Diagnostics and included in the download
- More unit tests, run on real band and cuff captures (this public copy uses made-up data instead)

## 1.14 (Dec 21, 2026)

- Paired readings and signal checks only use a recording made during that measurement, never an older one the band re-sent
- A sync that stops partway now says so, and no longer counts as a sync
- A stored file that can't be read is kept and reported instead of being overwritten
- Recordings are compared byte for byte on the phone before the band is cleared
- Cuff readings are saved as soon as they arrive, even if you stop the measurement
- First automated tests (run with `gradlew testDebugUnitTest`)

## 1.13 (Dec 21, 2026)

- Next calibration counts calendar days: a session due tomorrow morning now says "tomorrow", not "in 2 days"
- Band card shows how many recordings the last sync brought in, instead of how many are left on the band

## 1.12 (Dec 20, 2026)

- Version number shown next to the app name on the Today screen

## 1.11 (Dec 20, 2026)

- Version numbering starts at 1.11
- Medication reminders: daily, weekly, every few days, monthly or as needed, with a list of 95
  blood pressure medicines; Taken, Snooze and Skip from the notification; dose log in the export
- Band firmware checker: alerts when the version changes; clearing the band pauses on untested firmware
- Faster calibration: 2 readings a day until the model passes (first estimate after about a week),
  fully calibrated after about two weeks, then monthly
- Tap points on the blood pressure and heart rate charts to see each reading
- Hilo advice hidden when the Hilo app isn't installed
- Find devices moved to the top of Devices
