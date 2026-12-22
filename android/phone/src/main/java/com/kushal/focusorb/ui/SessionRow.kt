package com.kushal.focusorb.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kushal.focusorb.SessionHistoryStore
import com.kushal.focusorb.sync.core.Outcome

@Composable
internal fun SessionRow(
    entry: SessionHistoryStore.Entry,
    openSessionId: Long?,
    labelFor: (String) -> String
) {
    val (outcomeText, outcomeColor) = describeOutcome(entry, openSessionId)

    val distractionText = when (entry.distractions) {
        0 -> "No distractions"
        1 -> "1 distraction"
        else -> "${entry.distractions} distractions"
    } + (entry.topApp?.let { " · mostly ${labelFor(it)}" } ?: "")

    Column(modifier = Modifier.padding(vertical = 12.dp)) {
        Row {
            Text(text = outcomeText, color = outcomeColor, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.width(8.dp))
            if (entry.plannedMinutes > 0) {
                Text(text = "${entry.plannedMinutes} min", color = TextSecondary, fontSize = 15.sp)
            }
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = DateUtils.getRelativeTimeSpanString(
                    entry.sessionId,
                    System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS
                ).toString(),
                color = TextSecondary,
                fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(text = distractionText, color = TextSecondary, fontSize = 13.sp)
    }
}

private fun describeOutcome(entry: SessionHistoryStore.Entry, openSessionId: Long?): Pair<String, Color> =
    when (entry.outcome) {
        // Weight carries the meaning instead of colour: outcomes that count
        // (completed, shattered, live) read in full white, the rest recede.
        Outcome.COMPLETED -> "Completed" to TextPrimary
        Outcome.SHATTERED -> "Shattered" to TextPrimary
        Outcome.CANCELLED -> "Cancelled" to TextSecondary
        // The watch went quiet and the phone closed the session itself.
        Outcome.EXPIRED -> "Lost contact" to TextSecondary
        Outcome.UNFINISHED -> "Unfinished" to TextSecondary
        null -> if (entry.sessionId == openSessionId) "In progress" to TextPrimary else "Paused" to TextSecondary
    }
