package com.kushal.focusorb.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kushal.focusorb.SessionHistoryStore
import com.kushal.focusorb.insights.FocusInsights
import com.kushal.focusorb.ui.orb.Sky
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** The month's sky, then what is behind it. [month] is null while loading. */
@Composable
internal fun FocusScreen(
    today: LocalDate,
    month: FocusInsights?,
    sessions: List<SessionHistoryStore.Entry>,
    openSessionId: Long?,
    labelFor: (String) -> String
) {
    val stars = month?.stars
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text(today.format(DateTimeFormatter.ofPattern("MMMM")), Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                style = MaterialTheme.typography.titleMedium)
            Box(Modifier.fillMaxWidth().height(300.dp)) {
                Sky(stars, if (stars.isNullOrEmpty()) "A clear sky" else "${count(stars.size, "star")} this month")
            }
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(duration(month?.days?.sumOf { it.focusedMinutes }?.toLong() ?: 0L), style = MaterialTheme.typography.displaySmall)
                Text(
                    when {
                        stars == null -> ""
                        stars.isEmpty() -> "Sessions you finish become stars here."
                        else -> "${count(stars.size, "star")} this month. Bigger stars are longer sessions."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
                )
            }
        }
        val apps = month?.mostDistractingApps.orEmpty().take(3)
        if (apps.isNotEmpty()) {
            item { SectionTitle("What distracts you") }
            items(apps, key = { it.packageName }) { Fact(labelFor(it.packageName), it.count.toString(), null) }
        }
        item { SectionTitle("Sessions") }
        if (sessions.isEmpty()) item {
            Text("Sessions you run on your watch show up here.", Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(sessions, key = { it.sessionId }) { entry ->
            Box(Modifier.padding(horizontal = 24.dp)) { SessionRow(entry, openSessionId, labelFor) }
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleLarge)
}
