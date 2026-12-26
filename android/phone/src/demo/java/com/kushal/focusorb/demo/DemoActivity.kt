package com.kushal.focusorb.demo

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kushal.focusorb.MainActivity
import com.kushal.focusorb.SessionMessage
import com.kushal.focusorb.SessionSignalHandler
import com.kushal.focusorb.SessionStateStore
import com.kushal.focusorb.sync.core.Outcome
import com.kushal.focusorb.sync.core.sessionUuid
import com.kushal.focusorb.sync.db.Session
import com.kushal.focusorb.sync.db.SyncDatabase
import com.kushal.focusorb.ui.WATCH_GRACE_MS
import com.kushal.focusorb.ui.theme.FocusOrbTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** Plays the part of the watch, so every state of the app can be seen without one. */
class DemoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always dark, so the clock and battery must be light, also when the phone is in light mode.
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT).let { enableEdgeToEdge(it, it) }
        setContent {
            FocusOrbTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.verticalScroll(rememberScrollState()).systemBarsPadding().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Demo controls", style = MaterialTheme.typography.titleLarge)
                        Text("Each button changes the demo and opens it. Your real app is not touched.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Action("Fill with 20 sessions") { Demo.fill(it) }
                        Action("Empty, like a new phone") { Demo.empty(it) }
                        Action("Start a 20 minute session") { Demo.start(it, 0) }
                        Action("Start one that ends in 30 seconds") { Demo.start(it, 20 * 60_000L - 30_000L) }
                        Action("Open a blocked app") { Demo.distract(it) }
                        Action("Pause") { Demo.end(it, SessionMessage.Outcome.PAUSED) }
                        Action("Resume") { Demo.resume(it) }
                        Action("Finish after 3 seconds", watch = true) { Demo.end(it, SessionMessage.Outcome.COMPLETED) }
                        Action("Shatter") { Demo.end(it, SessionMessage.Outcome.SHATTERED) }
                        Action("Cancel") { Demo.end(it, SessionMessage.Outcome.CANCELLED) }
                    }
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Action(label: String, watch: Boolean = false, block: suspend (Context) -> Unit) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        FilledTonalButton(modifier = Modifier.fillMaxWidth(), onClick = {
            scope.launch {
                val open = { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                // Opens the app first when the change itself is worth seeing.
                if (watch) {
                    open()
                    delay(3000)
                }
                withContext(Dispatchers.IO) { block(context.applicationContext) }
                if (!watch) open()
            }
        }) { Text(label) }
    }
}

private val today = listOf(190L to 40, 130L to 20, 75L to 60)

internal fun todaySessionStarts(now: Instant, zone: ZoneId): List<Instant> {
    val midnight = now.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()
    if (now < midnight.plusMillis(today.lastIndex.toLong())) return emptyList()
    // The database uses millisecond starts as session IDs, so give each star its own time.
    return today.mapIndexed { index, (ago, _) -> maxOf(now.minusSeconds(ago * 60), midnight.plusMillis(index.toLong())) }
}

private object Demo {
    private const val INSTAGRAM = "com.instagram.android"
    private const val YOUTUBE = "com.google.android.youtube"
    private const val WHATSAPP = "com.whatsapp"

    private class Fake(val daysAgo: Long, val time: String, val minutes: Int,
        val outcome: Outcome = Outcome.COMPLETED, val apps: Map<String, Int> = emptyMap())

    private val month = listOf(
        Fake(1, "21:10", 60),
        Fake(1, "18:30", 30, apps = mapOf(WHATSAPP to 1)),
        Fake(2, "20:00", 40),
        Fake(3, "19:15", 20, Outcome.SHATTERED, mapOf(INSTAGRAM to 3)),
        Fake(3, "20:05", 30),
        Fake(4, "10:20", 60, apps = mapOf(YOUTUBE to 1)),
        Fake(4, "16:45", 20),
        Fake(6, "21:30", 40, apps = mapOf(INSTAGRAM to 1, WHATSAPP to 1)),
        Fake(7, "17:00", 30, Outcome.CANCELLED),
        Fake(8, "19:40", 60),
        Fake(9, "20:15", 20),
        Fake(11, "18:05", 30, apps = mapOf(INSTAGRAM to 2)),
        Fake(12, "21:00", 40),
        Fake(13, "15:30", 60, Outcome.EXPIRED),
        Fake(15, "19:00", 20),
        Fake(16, "20:45", 60, apps = mapOf(YOUTUBE to 2)),
        Fake(18, "18:20", 30)
    )
    suspend fun fill(context: Context) {
        empty(context)
        val zone = ZoneId.systemDefault()
        var now = Instant.now()
        var starts = todaySessionStarts(now, zone)
        // At the first instant of the day there may not yet be three distinct millisecond starts.
        while (starts.isEmpty()) {
            delay(2)
            now = Instant.now()
            starts = todaySessionStarts(now, zone)
        }
        val date = now.atZone(zone).toLocalDate()
        month.forEach {
            save(context, date.minusDays(it.daysAgo).atTime(LocalTime.parse(it.time)).atZone(zone).toInstant(),
                it.minutes, it.outcome, it.apps, zone, now)
        }
        today.forEachIndexed { index, (_, minutes) ->
            save(context, starts[index], minutes, Outcome.COMPLETED,
                if (index == 1) mapOf(INSTAGRAM to 1) else emptyMap(), zone, now)
        }
    }

    private fun save(context: Context, start: Instant, minutes: Int, outcome: Outcome, apps: Map<String, Int>,
        zone: ZoneId, now: Instant) {
        val id = start.toEpochMilli()
        val length = if (outcome == Outcome.COMPLETED || outcome == Outcome.EXPIRED) minutes else minutes / 2
        val end = minOf(now.toEpochMilli(), id + length * 60_000L)
        SyncDatabase.get(context).dao().save(Session(sessionUuid(id), id,
            zone.rules.getOffset(start).totalSeconds, minutes, end, outcome.name,
            apps.values.sum(), JSONObject(apps).toString()))
    }

    fun empty(context: Context) {
        SessionStateStore.endSession(context)
        SyncDatabase.get(context).clearAllTables()
    }

    fun start(context: Context, alreadyRunMs: Long) {
        val now = System.currentTimeMillis()
        val id = now - alreadyRunMs
        // The app shows the newest session. One that began in the past must not hide behind a later try.
        SessionStateStore.record(context, 0, 0, 0, null, active = false)
        SyncDatabase.get(context).openHelper.writableDatabase.execSQL("DELETE FROM focus_session WHERE startedAt > $id")
        SessionSignalHandler.onStarted(context, SessionMessage.Started(id, id + 20 * 60_000L + WATCH_GRACE_MS, 20))
    }

    fun distract(context: Context) =
        SessionSignalHandler.onDistraction(context, SessionStateStore.currentSessionId(context), INSTAGRAM)

    fun resume(context: Context) {
        val id = SessionStateStore.currentSessionId(context)
        val row = SyncDatabase.get(context).dao().session(id) ?: return
        val paused = row.pause ?: return
        val expiry = SessionStateStore.expiry(context) + System.currentTimeMillis() - paused
        SessionSignalHandler.onStarted(context, SessionMessage.Started(id, expiry, row.minutes))
    }

    fun end(context: Context, outcome: SessionMessage.Outcome) =
        SessionSignalHandler.onEnded(context, SessionMessage.Ended(SessionStateStore.currentSessionId(context), outcome))
}
