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

    @Synchronized
    fun onStarted(context: Context, started: SessionMessage.Started?) {
        // A delayed duplicate start must not re-arm the shield for a closed session.
        expireIfNeeded(context)
        if (started != null && SyncDatabase.get(context).dao().session(started.sessionId)?.endedAt != null) return
        SessionStateStore.startSession(context, started)
        SessionHistoryStore.onSessionStarted(
            context,
            sessionId = SessionStateStore.currentSessionId(context),
            plannedMinutes = SessionStateStore.plannedMinutes(context)
        )
        startShield(context)
    }

    @Synchronized
    fun onDistraction(context: Context, sessionId: Long, packageName: String) {
        if (sessionId == SessionStateStore.currentSessionId(context) && SessionStateStore.isSessionActive(context)) {
            SessionHistoryStore.onDistraction(context, sessionId, packageName)
        }
    }

    @Synchronized
    fun onEnded(context: Context, ended: SessionMessage.Ended?) {
        // An "ended" for some earlier session — say, one delayed in transit
        // past the start of the next — must not cut short the one running now.
        if (ended != null && ended.sessionId != SessionStateStore.currentSessionId(context)) {
            Log.w(TAG, "Ignoring stale end for session ${ended.sessionId}")
            return
        }
        recordOutcome(context, ended)
        // The shield sees this on its next poll and stops itself.
        SessionStateStore.endSession(context)
    }

    /** Records first, then stands the shield down, so a crash in between loses nothing. */
    @Synchronized
    fun onResult(context: Context, result: SessionMessage.Result) {
        SessionHistoryStore.onResult(context, result)
        if (result.sessionId == SessionStateStore.currentSessionId(context)) SessionStateStore.endSession(context)
    }

    /**
     * Closes the history entry. A pause leaves it open — the session isn't
     * over, and resuming continues the same entry. An empty payload from an
     * older watch build carries no outcome, so it is recorded as cancelled.
     */
    private fun recordOutcome(context: Context, ended: SessionMessage.Ended?) {
        val outcome = when (ended?.outcome) {
            SessionMessage.Outcome.PAUSED -> return SessionHistoryStore.onPause(context, SessionStateStore.currentSessionId(context))
            SessionMessage.Outcome.COMPLETED -> Outcome.COMPLETED
            SessionMessage.Outcome.SHATTERED -> Outcome.SHATTERED
            SessionMessage.Outcome.CANCELLED, null -> Outcome.CANCELLED
        }
        SessionHistoryStore.onSessionEnded(context, SessionStateStore.currentSessionId(context), outcome)
    }

    /** Check and close under the same lock as a new start. Otherwise a slow
     * shield poll could expire the replacement session using the previous deadline. */
    @Synchronized
    fun expireIfNeeded(context: Context) {
        if (!SessionStateStore.hasExpired(context)) return
        SessionHistoryStore.onSessionEnded(context, SessionStateStore.currentSessionId(context),
            Outcome.EXPIRED, SessionStateStore.expiry(context))
        SessionStateStore.endSession(context)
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
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException is a subclass.
            Log.e(TAG, "Could not start the shield from the background — is battery optimisation still on?", e)
        }
    }
}
