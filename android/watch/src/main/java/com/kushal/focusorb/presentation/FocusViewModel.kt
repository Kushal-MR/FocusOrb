package com.kushal.focusorb.presentation

import android.app.Application
import android.app.AlarmManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kushal.focusorb.insights.starTier
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val PULSE_INTERVAL_MS = 10 * 60 * 1000L

internal fun firstPulseThresholdMs(elapsedMs: Long, intervalMs: Long = PULSE_INTERVAL_MS): Long =
    (elapsedMs / intervalMs + 1) * intervalMs

enum class SessionState {
    IDLE, RUNNING, PAUSED, COMPLETED, SHATTERED
}

enum class TimerEvent {
    PULSE, CRACK, DEEP_CRACK, SHATTER, COMPLETED
}

/** In the same order as the phone's StarTier. The names are saved with every star, so they must never change. */
enum class StarSize { SMALL, MEDIUM, LARGE, EPIC }

data class SessionDuration(val minutes: Int) {
    val ms: Long get() = minutes * 60 * 1000L
    val starSize get() = StarSize.entries[starTier(minutes).ordinal]
}

internal const val FIRST_CHOICE = 20

data class FocusUiState(
    val currentDuration: SessionDuration = SessionDuration(FIRST_CHOICE),
    val timeRemainingMs: Long = currentDuration.ms,
    val sessionState: SessionState = SessionState.IDLE,
    val orbHealth: Int = 3,
    val earnedStars: List<EarnedStar> = emptyList(),
    /** The session that was finished last. Its star gets its shape from this. */
    val lastFinished: Long = 0
) {
    val progress: Float
        get() = if (currentDuration.ms > 0) 1f - (timeRemainingMs.toFloat() / currentDuration.ms.toFloat()) else 0f
}

class FocusViewModel(application: Application) : AndroidViewModel(application) {
    private companion object {
        const val TAG = "FocusSession"
    }

    private val prefs = application.getSharedPreferences("galaxy_prefs", Context.MODE_PRIVATE)

    // Not private, so the demo app can begin halfway through a session.
    internal val state = MutableStateFlow(FocusUiState())
    val uiState: StateFlow<FocusUiState> = state.asStateFlow()

    private val _timerEvent = Channel<TimerEvent>()
    val timerEvent = _timerEvent.receiveAsFlow()

    private var timerJob: Job? = null

    private val alarms = application.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val awake = (application.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FocusOrb:timer")
    private val alarmRang = Channel<Unit>(Channel.CONFLATED)
    private val alarm = AlarmManager.OnAlarmListener {
        // Long enough for the countdown to notice and for the wrist to be told.
        awake.acquire(5_000)
        alarmRang.trySend(Unit)
    }

    /**
     * The countdown sleeps with the watch, so the end could be felt minutes late. An alarm wakes both.
     * One with a listener needs no permission.
     */
    private fun wakeAt(elapsedRealtime: Long) =
        alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, elapsedRealtime, "FocusOrb timer", alarm, Handler(Looper.getMainLooper()))

    /** When the running session ends, in time since boot. */
    private var endTime = 0L

    /**
     * Identifies the current session to the phone: its original start time.
     * Kept across pause/resume so the phone can treat the pieces as one
     * session; cleared once the session reaches an outcome.
     */
    private var sessionId: Long? = null

    /** Grace period the phone allows past the planned end before giving up. */
    private val expiryGraceMs = 60_000L

    init {
        loadStars()
        chooseMinutes(prefs.getInt("chosen_minutes", FIRST_CHOICE))
    }

    private fun loadStars() {
        val stars = StarStorage.read(prefs.getString("earned_stars_v3", null), prefs.getString("star_sessions_v1", null))
        state.update { it.copy(earnedStars = stars) }
    }

    private fun saveStars(stars: List<EarnedStar>) {
        prefs.edit().putString("earned_stars_v3", StarStorage.sizes(stars))
            .putString("star_sessions_v1", StarStorage.sessions(stars)).apply()
    }

    /** Also remembered for the next time. */
    fun chooseMinutes(minutes: Int) {
        if (state.value.sessionState != SessionState.IDLE || minutes !in Ring.LEAST..Ring.MOST) return
        prefs.edit().putInt("chosen_minutes", minutes).apply()
        val duration = SessionDuration(minutes)
        state.update { it.copy(currentDuration = duration, timeRemainingMs = duration.ms) }
    }

    fun toggleSession() {
        when (state.value.sessionState) {
            SessionState.RUNNING -> pauseSession()
            SessionState.IDLE, SessionState.PAUSED -> startSession()
            SessionState.COMPLETED, SessionState.SHATTERED -> resetSession()
        }
    }

    fun startSession() {
        if (state.value.sessionState == SessionState.RUNNING || 
            state.value.sessionState == SessionState.COMPLETED ||
            state.value.sessionState == SessionState.SHATTERED) return
        
        state.update { it.copy(sessionState = SessionState.RUNNING) }

        // Signal the phone to start monitoring. The expiry lets the phone stand
        // down on its own if this app dies mid-session and never says "ended".
        val now = System.currentTimeMillis()
        val id = sessionId ?: now.also { sessionId = it }
        val payload = SessionMessage.started(
            sessionId = id,
            expiresAt = now + state.value.timeRemainingMs + expiryGraceMs,
            plannedMinutes = state.value.currentDuration.minutes
        )
        Log.d(TAG, "Session $id started (${state.value.timeRemainingMs / 1000}s remaining)")
        PhoneBridgeManager.launch { sendSessionStarted(getApplication(), payload) }
        
        timerJob = viewModelScope.launch {
            val startState = state.value
            // Time since boot, not the clock on the wall: that one jumps when the watch syncs
            // its time or changes time zone, and the session would grow or shrink with it.
            endTime = SystemClock.elapsedRealtime() + startState.timeRemainingMs
            var nextPulseThreshold = firstPulseThresholdMs(startState.currentDuration.ms - startState.timeRemainingMs)
            
            // For the end or the next ten minutes, whichever comes first.
            fun setAlarm() = wakeAt(minOf(endTime, endTime - startState.currentDuration.ms + nextPulseThreshold))
            setAlarm()

            while (state.value.timeRemainingMs > 0) {
                withTimeoutOrNull(1000) { alarmRang.receive() }
                val remaining = kotlin.math.max(0L, endTime - SystemClock.elapsedRealtime())
                state.update { 
                    it.copy(timeRemainingMs = remaining)
                }
                
                val elapsed = state.value.currentDuration.ms - remaining
                if (elapsed >= nextPulseThreshold && remaining > 0) {
                    _timerEvent.send(TimerEvent.PULSE)
                    nextPulseThreshold += PULSE_INTERVAL_MS
                    setAlarm()
                }
            }
            if (state.value.timeRemainingMs <= 0) {
                val done = state.value.currentDuration
                val newStars = state.value.earnedStars + EarnedStar(done.starSize, sessionId, 3 - state.value.orbHealth, done.minutes)
                saveStars(newStars)
                
                state.update { it.copy(sessionState = SessionState.COMPLETED, timeRemainingMs = 0, earnedStars = newStars, lastFinished = sessionId ?: 0) }

                // Before the celebration, which waits until the screen is there to show it.
                // A sleeping watch can notice the end late, so report when it was really due.
                val late = SystemClock.elapsedRealtime() - endTime
                Log.d(TAG, "Noticed the end $late ms late")
                endPhoneSession(SessionMessage.Outcome.COMPLETED, System.currentTimeMillis() - late)
                _timerEvent.send(TimerEvent.COMPLETED)
            }
        }
    }

    /**
     * The countdown sleeps with the watch. In ambient mode the system wakes the app about once a
     * minute to redraw, and without this it would redraw the time from before it fell asleep.
     */
    fun refresh() {
        if (state.value.sessionState != SessionState.RUNNING) return
        // Never 0 here: only the countdown itself may finish the session.
        state.update { it.copy(timeRemainingMs = (endTime - SystemClock.elapsedRealtime()).coerceAtLeast(1)) }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        alarms.cancel(alarm)
    }

    fun pauseSession() {
        stopTimer()
        state.update { it.copy(sessionState = SessionState.PAUSED) }

        // Stand the phone down too. Previously a paused orb kept taking hits,
        // because the phone was never told the clock had stopped.
        endPhoneSession(SessionMessage.Outcome.PAUSED)
    }

    /**
     * Applies one hit. Returns false, and changes nothing, unless a session is
     * running: a distraction message still in flight after a pause or cancel
     * must not cost the orb anything. Nor may one from the session before.
     */
    fun takeDamage(signal: ByteArray): Boolean {
        if (state.value.sessionState != SessionState.RUNNING) return false
        if (!SessionMessage.isForSession(signal, sessionId)) return false
        
        val newHealth = state.value.orbHealth - 1
        if (newHealth <= 0) {
            stopTimer()
            state.update { it.copy(orbHealth = 0, sessionState = SessionState.SHATTERED) }
            // Signal the phone to stop monitoring — session shattered
            endPhoneSession(SessionMessage.Outcome.SHATTERED)
            viewModelScope.launch {
                _timerEvent.send(TimerEvent.SHATTER)
            }
        } else {
            state.update { it.copy(orbHealth = newHealth) }
            viewModelScope.launch { _timerEvent.send(if (newHealth == 2) TimerEvent.CRACK else TimerEvent.DEEP_CRACK) }
        }
        return true
    }

    fun resetSession() {
        val wasActive = state.value.sessionState == SessionState.RUNNING ||
                        state.value.sessionState == SessionState.PAUSED
        stopTimer()
        state.update { 
            it.copy(
                sessionState = SessionState.IDLE, 
                timeRemainingMs = it.currentDuration.ms,
                orbHealth = 3
            )
        }

        // Signal the phone to stop monitoring if session was active
        if (wasActive) {
            endPhoneSession(SessionMessage.Outcome.CANCELLED)
        }
    }

    /**
     * Tells the phone the session has stopped, and why. Every outcome except
     * a pause closes the session out, so the next start gets a fresh ID.
     */
    private fun endPhoneSession(outcome: SessionMessage.Outcome, endedAt: Long = System.currentTimeMillis()) {
        val id = sessionId ?: return
        if (outcome != SessionMessage.Outcome.PAUSED) sessionId = null
        val payload = SessionMessage.ended(id, outcome)
        Log.d(TAG, "Session $id ended: $outcome")
        val minutes = state.value.currentDuration.minutes
        PhoneBridgeManager.launch {
            // The message is quick but gets lost when the phone is out of reach. The result is kept.
            if (outcome != SessionMessage.Outcome.PAUSED) {
                saveResult(getApplication(), id, SessionMessage.result(id, outcome, minutes, maxOf(id, endedAt)))
            }
            sendSessionEnded(getApplication(), payload)
        }
    }

    /** The screen is gone for good, and the timer with it. Without this the phone would keep
     * watching your apps until the planned end. Does nothing when no session is open. */
    override fun onCleared() {
        super.onCleared()
        stopTimer()
        endPhoneSession(SessionMessage.Outcome.CANCELLED)
        OngoingActivityManager.stopOngoingActivity(getApplication())
    }
}
