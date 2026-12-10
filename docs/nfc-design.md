# Milestone 4 draft — bottle and desk tags

## What to write

Buy rewritable, NDEF-formatted NTAG213 stickers. Their 144 bytes of user memory fit both records below, including framing. NTAG215 and NTAG216 offer 504 and 888 bytes respectively. Choose an on-metal sticker for a steel bottle. [NXP capacities](https://www.nxp.com/products/NTAG213_215_216)

Write one NDEF message. Record one is a well-known URI record (`NdefRecord.createUri`) containing exactly `focusorb://water?tag=bottle-1` or `focusorb://focus_toggle?tag=desk-1`, substituting a name matching `[a-z0-9][a-z0-9-]{0,31}`. Match the whole raw string, including the literal underscore in `focus_toggle`. The name becomes `tag_id`. Two stickers with the same name share an identity. Renaming affects future taps only.

Append an Android Application Record with `createApplicationRecord("com.kushal.focusorb")`. Android uses record one for URI dispatch. The AAR favors FocusOrb if another installed app claims the URI. It costs space, binds the sticker to a package and can direct an uninstalled user to Play, of limited value for a sideloaded app. Foreground NFC dispatch can take priority. [Android NFC dispatch and AARs](https://developer.android.com/develop/connectivity/nfc/nfc)

## Tap with the phone app closed

Declare `android.permission.NFC` and optional feature `android.hardware.nfc`. Give an exported, translucent, UI-less `NfcTapActivity` two intent filters, each with action `android.nfc.action.NDEF_DISCOVERED`, category `android.intent.category.DEFAULT`, and data scheme `focusorb`. Set one host to `water`, the other to `focus_toggle`. Validate the action and first NDEF URI before recording. After commit, toast “Water logged”, “Focus started” or “Focus ended”, then finish. Ignore double-reads silently.

With NFC enabled, wake and unlock the phone. Android can start a cold process. On Android 16 check **Launch via NFC** if taps stop arriving. On Android 17 launch once after installation or force-stop. When targeting API 37+, protect the activity with `android.permission.DISPATCH_NFC_MESSAGE`. [Android NFC requirements](https://developer.android.com/develop/connectivity/nfc/nfc)

## Write or rename

In phone setup, choose action and name, then arm **Write tag**. While resumed, call `enableReaderMode` with `FLAG_READER_NFC_A` and leave NDEF checking enabled. Route discovery exclusively to the writer. Connect off the UI thread, check `Ndef.isWritable` and serialized size against `maxSize`, write, read back, compare and close. Report removal or failure and allow retry. Disable reader mode on pause. Keep tags rewritable by default. Offer permanent locking only after verification, explicit confirmation and a successful `canMakeReadOnly()` check. Locking prevents overwrites and sacrifices renaming. [Reader mode](https://developer.android.com/reference/android/nfc/NfcAdapter) · [NDEF operations](https://developer.android.com/reference/android/nfc/tech/Ndef)

## Record locally, then upload

In one Room transaction, compare elapsed realtime with the last accepted reading for this name and boot. Ignore deltas below 3,000 ms. Otherwise update the marker and enqueue an immutable `tap_event` with fresh `event_id` UUID, action, name, tap instant, offset seconds and `source=phone`. Every accepted tap counts. After commit request expedited, network-connected `outbox-send` with KEEP and ordinary-work quota fallback. The Milestone 3 sweep covers interrupted scheduling. Retries reuse the frozen batch bytes and IDs.

## Desk toggle and watch display

In the tap transaction, an idle phone creates a Room session UUID with `started_by=nfc`, start offset and planned minutes. The next accepted desk tap closes it once and queues its final snapshot with outcome and distraction counts. Drive the existing phone shield from committed state. If a watch-origin session is open, record the tap and toast “Watch session active”.

Keep watch-origin `/session_started`, `/session_ended` and phone-origin `/distraction_triggered` for the existing timer. Add phone→watch `/v1/focus/state` carrying JSON fields `sessionId` (UUID), persistent increasing revision, phase, start/end epoch milliseconds and planned minutes. A watch listener mirrors newer revisions without echoing timer commands. On reconnect send `/v1/focus/query` with the last UUID and revision for a current snapshot. The phone works offline.

For optional DND, declare `ACCESS_NOTIFICATION_POLICY`, open policy-access settings during setup and check `isNotificationPolicyAccessGranted`. Use `NotificationManager.setInterruptionFilter(PRIORITY)` on start. On Android 15+ with target 36, ALL releases FocusOrb’s implicit rule. On older systems restore the prior filter only if ours still applies. A denied grant leaves the timer usable. [NotificationManager](https://developer.android.com/reference/android/app/NotificationManager#setInterruptionFilter(int))

## Acceptance checks

- JVM-test both literal URIs, missing/duplicate names, extra paths, mixed case, and interleaved tags A/B/A at 2,999 and 3,000 ms.
- On the phone, write, rename, interrupt a write and try a locked sticker. Verify zero writer events. Test cold launch, screen off, locked, competing URI handler, rapid double-read and two deliberate taps.
- Toggle offline, restart, reconnect watch and backend. Verify two tap UUIDs, one finished session, correct shield/DND cleanup and no duplicate archive rows.
- Optional Watch 2R spike: check adapter availability, try foreground reader mode and cold dispatch with wrist awake, ambient and locked. Payment support alone establishes no third-party reader capability. Keep phone taps available on unsupported firmware.

## Owner decision

What planned duration and early-stop outcome should desk sessions use?

## Decisions (Kushal, 2026-12-10)
1. **Desk-tag session length is a phone setting**, not hardcoded. A "Desk tag session length" setting in the phone app is changeable any time, and a tap starts a session of whatever length is set. The only built-in value is the starting default (50 min) before it's first changed.
2. **The desk tag is an on/off toggle.** A tap with no session running starts one. A tap while *any* session is running stops it, whether the watch or the tag started it. This replaces the draft's "record and leave running" rule.
3. **An early stop counts as completed at ≥ 80 %.** Stopping by tap at 80 % or more of the planned time records `completed` (and earns the galaxy star). Earlier stops record `cancelled`.
