# Roadmap

Updated 2026-12-23. Sizes: **S** one evening, **M** two to four, **L** one to three weeks. Run at most two things at once: your ML and one app or server task.

## Done
Health Connect spike, server and ingestion API, phone sync, home server, first web page, the redesigned Today, Focus and Settings screens, the security review, and encrypted backups with a tested restore (23 December).

## Next, in order

### 1. One real watch session (S)
Everything is installed on the phone and laptop. Still to see with the real watch: a 20-minute session with its countdown, blocking and star.

### 2. Keep a backup off the laptop (S, repeats)
The first one is on the PC. Copy a new one over about once a month, because the laptop's hard drive is old.

### 3. Machine learning (L, you write it, from 23 December)
Follow `ml/notes/walch-dataset.md`:
1. Plot one person's heart rate against their sleep stages.
2. Measure the simplest guess (always the most common stage).
3. Logistic regression in NumPy, by hand.
4. Cohen's kappa from the confusion matrix.
5. Leave-one-person-out over all 31 people.

Decide what counts as good enough **before** the first full run. Heart rate alone is a weak signal, so a clear negative result is a valid result, and the app then shows no stages. If it is good enough, export the model's numbers as JSON and run it on the phone, tested against Python's answers with a shared file, as the night rule already is.

### 4. Watch app update (M)
Reliability, built 23 December, **not yet tried on the real watch**:
- A finished session waits on the watch until the phone has saved it, and replaces the phone's "Lost contact" guess.
- Tapping the running session on the watch face returns to it instead of restarting the app.
- Closing the watch app mid-session tells the phone at once.
- The countdown no longer follows the wall clock, and a late distraction can't hit the next session.

**Install order matters:** laptop, then phone, then watch. An older server refuses a corrected session.

Try on the watch: finish a session with the phone's Bluetooth off, turn it on again, and check that it shows as completed with a star.

Still to do: the watch's new look, to match the phone. It waits for the owner's design changes.

### 5. Sleep screen (M to L, Claude builds)
Last night with its heart-rate line, 14, 30 and 90 nights, bed and wake times, regularity, naps. The data code exists and is tested. Move the Health Connect permission out of Sync details, where it is hard to find.
**Done when** it works in airplane mode and matches the server's numbers.

### 6. Release 1.1 (M)
**On hold, decided 2026-12-23.** Two things come first: the owner's second round of changes to the phone design, and the watch app brought up to the same look and features. Phone and watch are then released together.
- Rotate the signing key with `apksigner rotate`. **Do not simply create a new key:** the apps would have to be uninstalled, and the stars live only on the watch.
- "Restore focus history" from the server, because a new phone starts with an empty sky.
- Font, icon, watch colours, README screenshots.

### New Year focus goal (from 1 January 2027)
The owner starts using focus sessions daily, and wants to look back at the end of the year.
- **By 1 January:** the design is settled, and phone and watch are updated. Real sessions count from the first day, so no later update may lose them.
- **During the year:** a year view with all 12 months of stars, total hours, best month and longest streak. The data is already stored, so it can be built later without losing anything.

### 7. Server care (M)
Separate database roles, a port below 1024, split rejected batches, and a warning in the app when nothing has been uploaded or backed up for a week.

### On hold: NFC (L, when the tags arrive)
First give the running session one source of truth. Today the shield reads `SessionStateStore` and the history reads Room, and NFC would add a third writer. Also pass the real session ID and `startedBy` in `Wire.focus`, which always says "watch". Then follow `nfc-design.md`.

### Later
Habits and sleep, after about 60 nights with taps. Watch extras, after splitting its 1,900-line `MainActivity`.

## Structure
The overall layout is sound: one phone app, raw data kept apart from calculated data, pure logic tested without Android, and one shared set of example nights for phone and server. Worth improving, in this order:
1. Phone database and outbox tests run only on a real phone. Run them in CI too, before the next database change.
2. The watch message format is copied into both apps. Move it to one shared module with the watch reliability work.
3. `FocusOrbDashboard` does loading, navigation and side effects. Split it when the Sleep screen is added.
4. `DeviceAuthentication` guards the whole API but lives in `ingest`. Move it to `web`.

## Dependabot
Close the Gradle wrapper pull request, which is already done here. Merge small updates when CI is green. Take the Android Gradle plugin, Kotlin and Compose one at a time and try each on the phone.

## If time runs short
Drop from the bottom: watch extras, habits, NFC mirroring on the watch, 30 and 90 night views, the web page. **Never drop** backups off the laptop, key rotation instead of a new key, or a migration test before a phone database change.
