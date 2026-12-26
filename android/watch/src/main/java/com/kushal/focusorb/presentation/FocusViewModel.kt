package com.kushal.focusorb.presentation

import android.app.Application
import android.app.AlarmManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kushal.focusorb.insights.starTier
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId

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
        const val SAVED = "saved_session"
    }

    private val prefs = application.getSharedPreferences("galaxy_prefs", Context.MODE_PRIVATE)

    // Not private, so the demo app can begin halfway through a session.
    internal val state = MutableStateFlow(FocusUiState())
    val uiState: StateFlow<FocusUiState> = state.asStateFlow()

    private val _timerEvent = Channel<TimerEvent>(capacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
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

    private val boot = runCatching {
        Settings.Global.getInt(application.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)
    private fun clock() = SessionClock(SystemClock.elapsedRealtime(), System.currentTimeMillis(), boot)
    private var session: SavedSession? = null

    init {
        val stars = StarStorage.read(prefs.getString("earned_stars_v3", null), prefs.getString("star_sessions_v1", null))
        state.update { it.copy(earnedStars = stars) }
        chooseMinutes(prefs.getInt("chosen_minutes", FIRST_CHOICE))
        val saved = SavedSession.decode(prefs.all[SAVED] as? String)
        PhoneBridgeManager.flush(application, prefs, idle = saved == null)
        if (saved == null) {
            OngoingActivityManager.stopOngoingActivity(application)
        } else {
            val now = clock()
            val restored = saved.restored(now)
            session = restored
            if (!settleIfDue(now)) activate(restored.republished(), now, restored = true)
        }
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
        val ui = state.value
        val now = clock()
        val next = when (ui.sessionState) {
            SessionState.IDLE -> {
                val offset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(now.wall))
                SavedSession.start(now, ui.currentDuration.minutes, ui.timeRemainingMs, offset.totalSeconds)
            }
            SessionState.PAUSED -> session?.resume(now) ?: return
            else -> return
        }
        activate(next, now)
    }

    private fun save(next: SavedSession) {
        session = next
        if (!prefs.edit().putString(SAVED, next.encode()).commit()) Log.e(TAG, "Could not save timer")
    }

    private fun activate(next: SavedSession, now: SessionClock, restored: Boolean = false) {
        save(next)
        val left = next.remaining(now.elapsed)
        state.update {
            it.copy(currentDuration = SessionDuration(next.minutes), timeRemainingMs = left,
                sessionState = if (next.paused) SessionState.PAUSED else SessionState.RUNNING,
                orbHealth = next.health)
        }
        if (restored || next.revision == 1) FocusTimerService.start(getApplication())
        PhoneBridgeManager.publish(getApplication(), next, now.wall, restored)
        if (!next.paused) countdown(next, left)
    }

    private fun countdown(running: SavedSession, left: Long) {
        timerJob = viewModelScope.launch {
            var threshold = firstPulseThresholdMs(running.plannedMs - left)
            fun setAlarm() = wakeAt(minOf(running.deadline, running.deadline - running.plannedMs + threshold))
            setAlarm()
            while (true) {
                withTimeoutOrNull(1000) { alarmRang.receive() }
                val now = clock()
                if (settleIfDue(now)) break
                val remaining = running.remaining(now.elapsed)
                state.update { it.copy(timeRemainingMs = remaining) }
                val elapsed = running.plannedMs - remaining
                if (elapsed >= threshold) {
                    threshold = firstPulseThresholdMs(elapsed)
                    setAlarm()
                    _timerEvent.trySend(TimerEvent.PULSE)
                }
            }
        }
    }

    /** Refresh the ambient face when the watch wakes between countdown ticks. */
    fun refresh() {
        val now = clock()
        if (settleIfDue(now)) return
        val running = session?.takeUnless { it.paused } ?: return
        state.update { it.copy(timeRemainingMs = running.remaining(now.elapsed)) }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        alarms.cancel(alarm)
    }

    fun pauseSession() {
        val now = clock()
        if (settleIfDue(now)) return
        val running = session?.takeUnless { it.paused } ?: return
        stopTimer()
        activate(running.pause(now.elapsed), now)
    }

    fun takeDamage(signal: ByteArray): Boolean {
        val now = clock()
        if (settleIfDue(now)) return false
        val running = session?.takeUnless { it.paused } ?: return false
        if (!SessionMessage.isForSession(signal, running.id)) return false

        val health = running.health - 1
        if (health == 0) {
            finish(running, SessionMessage.Outcome.SHATTERED, now.wall)
            state.update { it.copy(orbHealth = 0, sessionState = SessionState.SHATTERED) }
            _timerEvent.trySend(TimerEvent.SHATTER)
        } else {
            save(running.copy(health = health, wallDeadline = now.wall + running.remaining(now.elapsed)))
            state.update { it.copy(orbHealth = health) }
            _timerEvent.trySend(if (health == 2) TimerEvent.CRACK else TimerEvent.DEEP_CRACK)
        }
        return true
    }

    fun resetSession() {
        val now = clock()
        if (settleIfDue(now)) return
        session?.let { finish(it, SessionMessage.Outcome.CANCELLED, now.wall) }
        state.update { it.copy(sessionState = SessionState.IDLE, timeRemainingMs = it.currentDuration.ms, orbHealth = 3) }
    }

    /** All timer callbacks and gestures run on main. Clearing session makes a second call harmless. */
    private fun settleIfDue(now: SessionClock): Boolean {
        val running = session ?: return false
        val endedAt = running.completedAt(now) ?: return false
        val done = SessionDuration(running.minutes)
        val stars = state.value.earnedStars + EarnedStar(done.starSize, running.id, 3 - running.health, done.minutes)
        finish(running, SessionMessage.Outcome.COMPLETED, endedAt, stars)
        state.update {
            it.copy(currentDuration = done, sessionState = SessionState.COMPLETED, timeRemainingMs = 0,
                orbHealth = running.health, earnedStars = stars, lastFinished = running.id)
        }
        _timerEvent.trySend(TimerEvent.COMPLETED)
        return true
    }

    private fun finish(open: SavedSession, outcome: SessionMessage.Outcome, end: Long, stars: List<EarnedStar>? = null) {
        stopTimer()
        val endedAt = maxOf(open.id, end)
        val result = SessionMessage.result(open.id, outcome, open.minutes, endedAt, open.offsetSeconds)
        val edit = prefs.edit().remove(SAVED)
        if (stars != null) {
            edit.putString("earned_stars_v3", StarStorage.sizes(stars))
                .putString("star_sessions_v1", StarStorage.sessions(stars))
        }
        PhoneBridgeManager.enqueue(prefs, edit, result)
        if (!edit.commit()) Log.e(TAG, "Could not save session outcome")
        session = null
        val ended = SessionMessage.ended(open.id, outcome, open.revision + 1, endedAt)
        // Android may freeze the app soon after the service is gone, so it stays until the phone's copy is stored.
        PhoneBridgeManager.flush(getApplication(), prefs, idle = true, ended = ended) {
            if (session == null) FocusTimerService.stop(getApplication())
        }
    }

    override fun onCleared() {
        val now = clock()
        if (!settleIfDue(now)) session?.let { finish(it, SessionMessage.Outcome.CANCELLED, now.wall) }
        super.onCleared()
    }
}
