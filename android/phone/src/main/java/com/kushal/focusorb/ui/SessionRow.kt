package com.kushal.focusorb.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kushal.focusorb.SessionHistoryStore.Entry
import com.kushal.focusorb.insights.HeartRateLine
import com.kushal.focusorb.insights.SleepResult
import com.kushal.focusorb.insights.isFlawless
import com.kushal.focusorb.insights.starTier
import com.kushal.focusorb.sync.core.Outcome
import com.kushal.focusorb.sync.core.sessionUuid
import com.kushal.focusorb.ui.orb.Star
import com.kushal.focusorb.ui.orb.scale
import com.kushal.focusorb.ui.theme.Coral
import com.kushal.focusorb.ui.time.clockPattern
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.sqrt

/** One session. Tapping it opens its heart rate in place, so the sessions around it stay in view. */
@Composable
internal fun SessionRow(
    entry: Entry,
    running: Boolean,
    open: Boolean,
    is24Hour: Boolean,
    labelFor: (String) -> String,
    heartRate: suspend (Instant, Instant) -> SleepResult<HeartRateLine>,
    onClick: () -> Unit
) {
    val card = MaterialTheme.colorScheme.surfaceContainer
    val background by animateColorAsState(if (open) card.copy(alpha = 0.95f) else card.copy(alpha = 0f), label = "row")
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = RoundedCornerShape(24.dp), color = background) {
        Column(Modifier.clickable(onClick = onClick).semantics { stateDescription = if (open) "Open" else "Closed" }
            .padding(horizontal = 12.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (entry.outcome == Outcome.COMPLETED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val tier = starTier(entry.plannedMinutes)
                    Box(Modifier.size(40.dp), Alignment.Center) {
                        // Sizes are closer together than in the sky, because a tiny star would be hard to see here.
                        // The faint ends of its light may reach out of the box.
                        Star(entry.uuid, tier.ordinal, entry.flawless, false, Modifier.requiredSize(64.dp * sqrt(tier.scale)))
                    }
                } else Box(Modifier.size(40.dp), Alignment.Center) { StarMark(entry) }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(if (entry.plannedMinutes > 0) count(entry.plannedMinutes, "minute") else "Session",
                        style = MaterialTheme.typography.bodyLarge)
                    val result = resultName(entry, running)
                    Text(listOfNotNull(result, distractionText(entry, labelFor)).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (entry.distractions > 0) Coral else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(sessionTime(entry, is24Hour), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
            }
            AnimatedVisibility(open) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (entry.outcome == Outcome.COMPLETED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val tier = starTier(entry.plannedMinutes)
                        Star(entry.uuid, tier.ordinal, entry.flawless, true, Modifier.padding(top = 8.dp).size(300.dp * tier.scale))
                    }
                    SessionHeartRate(entry, heartRate)
                }
            }
        }
    }
}

/** The same star as in the sky: larger for a longer session. One that wasn't finished is an empty ring. */
@Composable
private fun StarMark(entry: Entry) {
    val bright = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(28.dp)) {
        if (entry.outcome != Outcome.COMPLETED) {
            drawCircle(muted.copy(alpha = 0.6f), 3.5.dp.toPx(), style = Stroke(1.5.dp.toPx()))
            return@Canvas
        }
        val long = (6 + 2.5f * starTier(entry.plannedMinutes).ordinal).dp.toPx()
        drawPath(Path().apply {
            // Four points, joined by lines that curve in towards the middle.
            moveTo(center.x, center.y - long)
            quadraticTo(center.x, center.y, center.x + long, center.y)
            quadraticTo(center.x, center.y, center.x, center.y + long)
            quadraticTo(center.x, center.y, center.x - long, center.y)
            quadraticTo(center.x, center.y, center.x, center.y - long)
            close()
        }, bright)
        if (entry.flawless) drawCircle(bright, 1.8.dp.toPx(), center + Offset(8.5.dp.toPx(), -7.5.dp.toPx()))
    }
}

@Composable
private fun SessionHeartRate(entry: Entry, heartRate: suspend (Instant, Instant) -> SleepResult<HeartRateLine>) {
    val start = Instant.ofEpochMilli(entry.sessionId)
    val end = Instant.ofEpochMilli(entry.endedAt ?: (entry.sessionId + entry.plannedMinutes * 60_000L))
    val reading by produceState<SleepResult<HeartRateLine>?>(null, entry.sessionId, entry.endedAt) {
        value = heartRate(start, end)
    }
    // Leave room for the chart while loading, but let messages wrap at large text sizes.
    Box(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 16.dp, bottom = 4.dp).heightIn(min = 116.dp),
        contentAlignment = Alignment.CenterStart) {
        val line = (reading as? SleepResult.Available)?.value
        val message = heartRateMessage(reading)
        if (line != null && message == null) HeartRateChart(line, start, end, Modifier.height(116.dp))
        else Text(message.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun heartRateMessage(reading: SleepResult<HeartRateLine>?): String? = when (reading) {
    null -> ""
    is SleepResult.Available -> {
        val line = reading.value
        val average = line.averageBpm
        when {
            average == null -> "No heart rate was saved for this session. It can take a while to arrive from OnePlus Health."
            line.count >= 3 -> null
            line.count == 1 -> "One reading: ${Math.round(average)} beats a minute. Too few to draw a line."
            else -> "Two readings: ${Math.round(average)} beats a minute on average. Too few to draw a line."
        }
    }
    is SleepResult.PermissionMissing -> "Allow heart rate in Settings, under Sync, to see it here."
    SleepResult.Unavailable -> "This phone has no Health Connect, so there is no heart rate."
    is SleepResult.Failed -> "Couldn't read your heart rate. Close the session and open it again to retry."
}

internal fun sessionTime(entry: Entry, is24Hour: Boolean, locale: Locale = Locale.getDefault()): String =
    entry.began.format(DateTimeFormatter.ofPattern(clockPattern(is24Hour), locale))

private val Entry.uuid get() = UUID.fromString(sessionUuid(sessionId))
private val Entry.flawless get() = outcome == Outcome.COMPLETED && isFlawless(plannedMinutes, distractions)

private fun distractionText(entry: Entry, labelFor: (String) -> String) =
    if (entry.flawless) "No distractions, flawless"
    else if (entry.distractions == 0) "No distractions"
    else count(entry.distractions, "distraction") + (entry.topApp?.let { ", mostly ${labelFor(it)}" } ?: "")

/** Null for a finished session: that is the normal case, and its star already says so. */
private fun resultName(entry: Entry, running: Boolean): String? = when (entry.outcome) {
    Outcome.COMPLETED -> null
    Outcome.SHATTERED -> "Shattered"
    Outcome.CANCELLED -> "Cancelled"
    // The watch went quiet and the phone closed the session itself.
    Outcome.EXPIRED -> "Lost contact"
    Outcome.UNFINISHED -> "Unfinished"
    null -> if (running) "In progress" else "Paused"
}
