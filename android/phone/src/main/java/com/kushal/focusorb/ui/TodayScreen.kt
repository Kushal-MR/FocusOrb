package com.kushal.focusorb.ui

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kushal.focusorb.R
import com.kushal.focusorb.insights.FocusInsights
import com.kushal.focusorb.insights.SleepBlock
import com.kushal.focusorb.insights.SleepDay
import com.kushal.focusorb.insights.SleepResult
import com.kushal.focusorb.ui.orb.FocusOrb
import com.kushal.focusorb.ui.orb.GalaxyState
import com.kushal.focusorb.ui.orb.ORB_RADIUS_FRACTION
import com.kushal.focusorb.ui.orb.OrbState
import com.kushal.focusorb.ui.orb.RollingCounter
import com.kushal.focusorb.ui.theme.Coral
import com.kushal.focusorb.ui.time.clockPattern
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ORB_AREA = 290.dp

/** @param insights Today only. Null while loading. */
@Composable
internal fun TodayScreen(
    today: LocalDate,
    live: LiveSession?,
    insights: FocusInsights?,
    usual: Long?,
    sleep: SleepResult<List<SleepDay>>?,
    setupComplete: Boolean,
    galaxy: GalaxyState,
    labelFor: (String) -> String,
    onSettings: () -> Unit
) {
    val now = rememberNow(live)
    val ball = with(LocalDensity.current) { (ORB_AREA / 2 * ORB_RADIUS_FRACTION).toPx() }
    val stars = insights?.stars
    val focused = insights?.days?.sumOf { it.focusedMinutes }?.toLong() ?: 0L

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(today.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium)
            IconButton(onSettings) {
                Icon(painterResource(R.drawable.ic_settings), "Settings", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Box(Modifier.fillMaxWidth().height(350.dp), contentAlignment = Alignment.Center) {
            FocusOrb(
                state = when { live == null -> OrbState.READY; live.pausedAt != null -> OrbState.PAUSED; else -> OrbState.FOCUSING },
                fill = live?.progress(now) ?: 0f,
                distractions = live?.distractions ?: 0,
                // The stars behind part around the orb, so the sky has to know where it is.
                modifier = Modifier.size(ORB_AREA).onGloballyPositioned {
                    galaxy.orbRadius = ball
                    galaxy.orb = it.boundsInRoot().center
                },
                galaxy = galaxy
            )
        }

        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val remaining = live?.remainingMs(now)
            // The countdown is taller than the daily total. One height for both
            // keeps everything below from jumping when a session starts.
            Box(Modifier.heightIn(min = 76.dp), contentAlignment = Alignment.Center) { when {
                remaining != null -> RollingCounter(clock(remaining), spokenTime(remaining),
                    MaterialTheme.typography.displayLarge, MaterialTheme.colorScheme.onBackground)
                live != null -> Text(if (live.pausedAt != null) "Paused" else "Focusing", style = MaterialTheme.typography.displaySmall)
                else -> RollingCounter(duration(focused), "${duration(focused)} focused today",
                    MaterialTheme.typography.displaySmall, MaterialTheme.colorScheme.onBackground)
            } }
            Spacer(Modifier.height(4.dp))
            Text(
                if (live != null) liveSentence(live, remaining, now) else restSentence(stars?.size, usual),
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
            )
        }

        Spacer(Modifier.height(20.dp))
        if (!setupComplete) SetupNotice(onSettings)
        LastNight(sleep, today)
        val distractions = insights?.days?.sumOf { it.distractions } ?: 0
        val top = insights?.mostDistractingApps?.firstOrNull()
        Fact("Distractions today", distractions.toString(), top?.let { "Mostly ${labelFor(it.packageName)}" })
    }
}

internal fun skyDescription(stars: Int?) = when (stars) {
    null -> "Loading your sky"
    0 -> "A clear sky, no stars yet today"
    else -> "${count(stars, "star")} in today's sky"
}

private fun spokenTime(ms: Long): String {
    val seconds = (ms + 999) / 1000
    return "${count((seconds / 60).toInt(), "minute")} ${count((seconds % 60).toInt(), "second")} left"
}

private fun liveSentence(live: LiveSession, remaining: Long?, now: Long): String {
    val hits = if (live.distractions > 0) " · " + count(live.distractions, "distraction") else ""
    return when {
        live.pausedAt != null -> "Paused. Resume on your watch."
        remaining == 0L -> "Finishing on your watch"
        live.endsAt != null -> minutesDone(live, now) + hits
        else -> "Session running on your watch$hits"
    }
}

/** Says in words what the light in the orb shows. */
internal fun minutesDone(live: LiveSession, now: Long): String {
    val planned = live.plannedMs / 60_000
    return "${(live.progress(now).toDouble() * planned + 0.001).toLong()} of $planned minutes done"
}

private fun restSentence(stars: Int?, usual: Long?): String {
    val habit = usual?.let { " Your usual is ${duration(it)}." } ?: ""
    return when (stars) {
        null -> ""
        0 -> "Your sky is clear.\nStart a session on your watch."
        else -> "${count(stars, "star")} today.$habit"
    }
}

/** The current time, moving only while a countdown is running and on screen. */
@Composable
private fun rememberNow(live: LiveSession?): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(live, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            now = System.currentTimeMillis()
            while (live?.endsAt != null && live.pausedAt == null && now < live.endsAt) {
                // Sleep until the shown second changes. A plain one-second delay
                // drifts and would now and then skip a number.
                delay((live.endsAt - now).mod(1000L) + 1)
                now = System.currentTimeMillis()
            }
        }
    }
    return now
}

@Composable
private fun LastNight(sleep: SleepResult<List<SleepDay>>?, today: LocalDate) {
    when (sleep) {
        null -> Fact("Last night", "", "Reading")
        is SleepResult.Available -> {
            val day = sleep.value.lastOrNull { it.date == today }
            val night = day?.night
            val short = shortSleepMinutes(day)
            when {
                night != null -> Fact("Last night", duration(night.asleepMinutes),
                    bedToWake(night, DateFormat.is24HourFormat(LocalContext.current)))
                short != null -> Fact("Last night", "Short sleep", "${duration(short)} in all, no stretch of 3 hours")
                else -> Fact("Last night", "Not here yet", "It appears after OnePlus Health saves your sleep")
            }
        }
        is SleepResult.PermissionMissing -> Fact("Last night", "No access", "Allow sleep in Settings, under Sync")
        SleepResult.Unavailable -> Fact("Last night", "Unavailable", "This phone has no Health Connect")
        is SleepResult.Failed -> Fact("Last night", "Couldn't read", "It tries again when you reopen the app")
    }
}

/** Total sleep on a day whose sleep was too short to count as a night, or null if there was none.
 * Without this the app would claim the data is missing when it is there. */
internal fun shortSleepMinutes(day: SleepDay?): Long? =
    day?.takeIf { it.night == null && it.naps.isNotEmpty() }?.naps?.sumOf { it.asleepMinutes }

internal fun bedToWake(night: SleepBlock, is24Hour: Boolean, locale: Locale = Locale.getDefault()): String {
    val time = DateTimeFormatter.ofPattern(clockPattern(is24Hour), locale)
    return time.format(night.start.atOffset(ZoneOffset.ofTotalSeconds(night.startOffsetSeconds))) + " to " +
        time.format(night.end.atOffset(ZoneOffset.ofTotalSeconds(night.endOffsetSeconds)))
}

/** One line of information, straight on the background. */
@Composable
internal fun Fact(label: String, value: String, detail: String?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(16.dp))
        Text(value, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun SetupNotice(onClick: () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 24.dp).clip(RoundedCornerShape(24.dp)).clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(20.dp)) {
            Text("Finish setting up", style = MaterialTheme.typography.titleMedium, color = Coral)
            Text("Focus Orb can't notice blocked apps yet.", style = MaterialTheme.typography.bodyMedium, color = Color.Unspecified)
        }
    }
    Spacer(Modifier.height(16.dp))
}
