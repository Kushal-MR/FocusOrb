# Roadmap

Updated 2026-12-25. Sizes: **S** one evening, **M** two to four, **L** one to three weeks. Run at most two things at once: your ML and one app or server task.

## Done
Health Connect spike, server and ingestion API, phone sync, home server, first web page, the redesigned Today, Focus and Settings screens, the security review, and encrypted backups with a tested restore (23 December).

## Next, in order

### 1. One real watch session (S): done 24 December
A 20-minute session finished with the watch in airplane mode. The phone first showed that it had lost contact, then corrected the session and added its star once the watch was back.
Still to see on the real devices: blocking a distracting app during a session.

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
Reliability, on the watch since 24 December. The first point is proven with a real session, the others are not tried yet:
- A finished session waits on the watch until the phone has saved it, and replaces the phone's "Lost contact" guess.
- Tapping the running session on the watch face returns to it instead of restarting the app.
- Closing the watch app mid-session tells the phone at once.
- The countdown no longer follows the wall clock, and a late distraction can't hit the next session.

**Install order matters:** laptop, then phone, then watch. An older server refuses a corrected session.

The new look, one part at a time, in the watch's demo app first:
- [x] The phone's liquid orb, themes and rolling timer (24 December)
- [x] The crack after a distraction (24 December)
- [x] The orb breaking when a session fails (24 December; ending redone the same day)
- [x] The finish, when the orb becomes a star (24 December)
- [x] The galaxy with the phone's stars, one sky a month (24 December)
- [x] The time picker: a ring, 5 to 60 minutes (24 December)
- [x] The theme choice: hold the orb, then swipe (24 December)
- [x] The vibrations, and an alarm so the end is on time while the watch sleeps (25 December)
- [x] Installed on the owner's real watch app, 15 stars kept (25 December)
- [x] One real 10-minute session (26 December): raising the wrist showed the orb with the time left, the end buzzed, and the star appeared on both. Its heart rate had not arrived yet.

After the audit of 25 December, installed on both real devices the same day. Tried in the demo apps on the real watch and phone: ending behind a dark screen, the app killed mid-session, a missed start, pause and closing. The first real session passed on 26 December; a blocked app, a lost connection, a phone restart and battery are still to do (see `device-testing.md`):
- A foreground service keeps the timer running behind the watch face, and a session survives the app being killed.
- The watch also leaves the *running* session as a data item, so the phone puts its shield up after a missed message or a restart.
- Nothing counts after the planned end, and a finish always beats a late distraction.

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
First give the running session one source of truth. Today the shield reads `SessionStateStore` and the history reads Room (written first since 25 December), and NFC would add a third writer. Also pass the real session ID and `startedBy` in `Wire.focus`, which always says "watch". Then follow `nfc-design.md`.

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
