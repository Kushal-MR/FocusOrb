package com.kushal.focusorb

import android.content.Context
import android.util.Log
import com.kushal.focusorb.sync.core.Outcome
import com.kushal.focusorb.sync.db.SyncDatabase

/**
 * What the phone does when the watch starts or ends a session.
 *
 * Kept apart from [WatchListenerService] so it has no dependency on the
 * Wearable message types — which also lets the same code be driven without a
 * paired watch when testing.
 */
object SessionSignalHandler {

    private const val TAG = "SessionSignal"

    private val store = SessionStateStore

    internal enum class Transition { IGNORE, REPEAT, APPLY }

    internal fun transition(last: Int?, incoming: Int?): Transition = when {
        last == null -> Transition.APPLY // Legacy messages have no ordering information.
        incoming == null || incoming < last -> Transition.IGNORE
        incoming == last -> Transition.REPEAT
        else -> Transition.APPLY
    }

    @Synchronized
    fun onStarted(context: Context, started: SessionMessage.Started?) {
        expireIfNeeded(context)
        val now = System.currentTimeMillis()
        val current = store.currentSessionId(context)
        val id = started?.sessionId ?: now
        if (started != null) {
            // A closed session needn't have a smaller ID if the watch clock was corrected.
            val running = current.takeIf { store.isSessionActive(context) }
            if (!SessionMessage.isCurrent(started, now, running)) return
            if (id < current) {
                val recent = SyncDatabase.get(context).dao().session(current)
                // Without a row, a pause came in before the start it belongs to. That session is still the newer one.
                if (recent == null || recent.endedAt == null) return
            }
        }
        if (id == current) {
            when (transition(store.revision(context), started?.revision)) {
                Transition.IGNORE -> return
                Transition.REPEAT -> {
                    if (store.isSessionActive(context)) {
                        recover(context)
                        return
                    }
                    // A clock correction can make the same running revision current again.
                    val row = SyncDatabase.get(context).dao().session(id) ?: return
                    if (row.outcome?.let(Outcome::valueOf)?.isGuess != true) return
                }
                Transition.APPLY -> Unit
            }
        }
        val minutes = started?.plannedMinutes ?: 0
        val expiry = started?.let { SessionMessage.safeExpiry(it, now) } ?: (now + store.FALLBACK_LIFETIME_MS)
        // If interrupted here, the next live item can finish the start. Never arm without a row.
        if (!SessionHistoryStore.onSessionStarted(context, id, minutes, started?.offsetSeconds)) return
        store.record(context, id, expiry, minutes, started?.revision, active = true)
        startShield(context)
    }

    @Synchronized
    fun onDistraction(context: Context, sessionId: Long, packageName: String): Boolean {
        if (!store.monitoring(context, sessionId)) return false
        return SessionHistoryStore.onDistraction(context, sessionId, packageName)
    }

    @Synchronized
    fun onEnded(context: Context, ended: SessionMessage.Ended?, live: SessionMessage.Started? = null) {
        val current = store.currentSessionId(context)
        val id = ended?.sessionId ?: current
        val now = System.currentTimeMillis()
        val at = SessionMessage.endTime(id, ended?.endedAt, now)
        if (ended?.outcome == SessionMessage.Outcome.PAUSED) {
            if (id < current || (id != current && !SessionMessage.plausibleStart(id, now))) return
            val last = store.revision(context).takeIf { id == current }
            val decision = transition(last, ended.revision)
            if (decision == Transition.IGNORE) return
            // A pause can overtake the very first start. Remember its revision immediately.
            // The live item also has the length and offset needed to create the missing row.
            val missing = id != current || store.plannedMinutes(context) == 0
            if (decision == Transition.REPEAT && !(missing && live != null)) return
            if (missing && live != null) {
                if (!SessionHistoryStore.onSessionStarted(context, id, live.plannedMinutes, live.offsetSeconds, at)) return
                store.record(context, id, SessionMessage.safeExpiry(live, now), live.plannedMinutes, ended.revision, false)
            } else if (id != current) {
                SessionHistoryStore.closeOthers(context, id)
                if (ended.revision != null) store.record(context, id, 0, 0, ended.revision, false)
            } else {
                SessionHistoryStore.onPause(context, id, at)
                store.endSession(context, ended.revision)
            }
            return
        }
        if (id != current) return
        val outcome = when (ended?.outcome) {
            SessionMessage.Outcome.COMPLETED -> Outcome.COMPLETED
            SessionMessage.Outcome.SHATTERED -> Outcome.SHATTERED
            else -> Outcome.CANCELLED
        }
        SessionHistoryStore.onSessionEnded(context, id, outcome, at)
        store.endSession(context, ended?.revision)
    }

    /** Records first, then stands the shield down, so a crash in between loses nothing. */
    @Synchronized
    fun onResult(context: Context, result: SessionMessage.Result) {
        SessionHistoryStore.onResult(context, result)
        if (result.sessionId == store.currentSessionId(context)) store.endSession(context)
    }

    /** Check and close under the same lock as a new start. */
    @Synchronized
    fun expireIfNeeded(context: Context) {
        if (!store.hasExpired(context)) return
        SessionHistoryStore.onSessionEnded(context, store.currentSessionId(context), Outcome.EXPIRED, store.expiry(context))
        store.endSession(context)
    }

    @Synchronized
    fun recover(context: Context) {
        expireIfNeeded(context)
        if (!store.isSessionActive(context)) return
        val row = SyncDatabase.get(context).dao().session(store.currentSessionId(context))
        if (row == null || row.endedAt != null || row.pause != null) store.endSession(context)
        else startShield(context)
    }

    /**
     * This runs in the background, and Android 12+ only lets a background app
     * start a foreground service under specific exemptions. The one this app
     * relies on is the user exempting it from battery optimisation, which the
     * dashboard walks them through. Without it, the start is refused — so
     * catch that rather than crash, and leave a clear trail in the log.
     */
    private fun startShield(context: Context) {
        try {
            FocusShieldService.start(context)
        } catch (e: RuntimeException) {
            // ForegroundServiceStartNotAllowedException is a subclass.
            Log.e(TAG, "Could not start the shield from the background — is battery optimisation still on?", e)
        }
    }
}
