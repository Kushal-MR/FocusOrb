package com.kushal.focusorb.ui

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kushal.focusorb.R
import com.kushal.focusorb.insights.FocusInsights
import com.kushal.focusorb.insights.HeartRateLine
import com.kushal.focusorb.insights.SleepResult
import com.kushal.focusorb.ui.orb.GalaxyState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** What comes before the first line of the list: the sky and the title. */
private const val ABOVE_LIST = 2

/**
 * One page: this month's sky fills the screen, and every session is below it. Tapping a star
 * goes down to its session. The stars themselves are drawn behind the page, by Galaxy.
 */
@Composable
internal fun GalaxyScreen(
    today: LocalDate,
    month: FocusInsights?,
    lines: List<SessionLine>,
    openSessionId: Long?,
    galaxy: GalaxyState,
    list: LazyListState,
    labelFor: (String) -> String,
    heartRate: suspend (Instant, Instant) -> SleepResult<HeartRateLine>
) {
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    var opened by rememberSaveable { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()
    val besideTarget = with(LocalDensity.current) { 120.dp.roundToPx() }

    fun goTo(star: java.util.UUID) {
        val id = month?.completed?.firstOrNull { it.id == star }?.start?.toEpochMilli() ?: return
        val line = lines.indexOfFirst { it is SessionLine.Session && it.entry.sessionId == id }
        if (line < 0) return
        opened = id
        galaxy.selected = star
        scope.launch {
            try {
                // Long enough to see which star it was.
                delay(250)
                // Not quite at the top, so the day and the session before it are in view as well.
                list.animateScrollToItem(ABOVE_LIST + line, -besideTarget)
            } finally {
                galaxy.selected = null
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
        val skyHeight = maxHeight
        val skyPixels = constraints.maxHeight.toFloat()
        DisposableEffect(skyPixels) {
            // Past the title the sky is far out of view, so there is no need to measure further.
            galaxy.scroll = {
                val offset = list.firstVisibleItemScrollOffset
                when (list.firstVisibleItemIndex) { 0 -> offset.toFloat(); 1 -> skyPixels + offset; else -> skyPixels * 1.5f }
            }
            onDispose {
                galaxy.scroll = { 0f }
                galaxy.selected = null
            }
        }
        val below by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > skyPixels / 4 } }
        BackHandler(below) { scope.launch { list.animateScrollToItem(0) } }

        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "sky") {
                var corner by remember { mutableStateOf(Offset.Zero) }
                val tapped by rememberUpdatedState(::goTo)
                Box(Modifier.fillMaxWidth().height(skyHeight).onGloballyPositioned { corner = it.positionInRoot() }.pointerInput(galaxy) {
                    detectTapGestures { at -> galaxy.starAt(corner + at, 36.dp.toPx())?.let { tapped(it) } }
                }) {
                    Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp)) {
                        Text(today.format(DateTimeFormatter.ofPattern("MMMM")), style = MaterialTheme.typography.titleMedium)
                        if (month != null && month.stars.isNotEmpty()) Text(
                            listOfNotNull(duration(month.days.sumOf { it.focusedMinutes }.toLong()), count(month.stars.size, "star"),
                                month.stars.count { it.flawless }.takeIf { it > 0 }?.let { "$it flawless" }).joinToString(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (month != null && month.stars.isEmpty()) Text("Your sky is clear.\nSessions you finish become stars here.",
                        Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    if (lines.isNotEmpty()) TextButton({ scope.launch { list.animateScrollToItem(1) } },
                        Modifier.align(Alignment.BottomCenter),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
                        Text("Sessions")
                        Icon(painterResource(R.drawable.ic_down), null, Modifier.padding(start = 4.dp).size(20.dp))
                    }
                }
            }
            if (lines.isNotEmpty()) {
                item(key = "title") {
                    Column(Modifier.padding(horizontal = 24.dp).padding(top = 16.dp)) {
                        Text("Sessions", style = MaterialTheme.typography.titleLarge)
                        val apps = month?.mostDistractingApps.orEmpty().take(3)
                        if (apps.isNotEmpty()) Text("Distracted this month by " + apps.joinToString { "${labelFor(it.packageName)} (${it.count})" },
                            Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
                items(lines, key = { if (it is SessionLine.Session) it.entry.sessionId else (it as SessionLine.Day).date.toString() },
                    contentType = { it is SessionLine.Day }) { line ->
                    when (line) {
                        is SessionLine.Day -> Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 4.dp),
                            Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text(dayName(line.date, today), style = MaterialTheme.typography.titleMedium)
                            if (line.focused > 0) Text(duration(line.focused.toLong()), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        is SessionLine.Session -> SessionRow(line.entry, line.entry.sessionId == openSessionId,
                            opened == line.entry.sessionId, is24Hour, labelFor, heartRate) {
                            opened = line.entry.sessionId.takeIf { it != opened }
                        }
                    }
                }
            }
        }
    }
}
