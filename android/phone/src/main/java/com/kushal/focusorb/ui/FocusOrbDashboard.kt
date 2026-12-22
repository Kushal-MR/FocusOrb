package com.kushal.focusorb.ui

import androidx.compose.runtime.mutableLongStateOf
import kotlinx.coroutines.delay
import java.time.ZoneId
import java.time.Instant
import java.time.Duration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kushal.focusorb.BlocklistStore
import com.kushal.focusorb.FocusShieldService
import com.kushal.focusorb.InstalledApp
import com.kushal.focusorb.InstalledAppsRepository
import com.kushal.focusorb.R
import com.kushal.focusorb.SessionHistoryStore
import com.kushal.focusorb.SessionSignalHandler
import com.kushal.focusorb.SessionStateStore
import com.kushal.focusorb.insights.FocusRepository
import com.kushal.focusorb.insights.SleepDay
import com.kushal.focusorb.insights.SleepRepository
import com.kushal.focusorb.insights.SleepResult
import com.kushal.focusorb.sync.db.SyncDatabase
import com.kushal.focusorb.ui.theme.Ink
import com.kushal.focusorb.ui.theme.InkMuted
import com.kushal.focusorb.ui.theme.Line
import com.kushal.focusorb.ui.theme.Night
import com.kushal.focusorb.ui.theme.NightSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

// Older names, kept so the settings sections share the new palette.
internal val SurfaceBlack = Night
internal val CardSurface = NightSurface
internal val TextPrimary = Ink
internal val TextSecondary = InkMuted
internal val DividerColor = Line
internal val OutlineColor = InkMuted

private enum class Screen { TODAY, FOCUS, SETTINGS, PICKER }

/** How many days before today "your usual" looks at. */
private const val USUAL_DAYS = 28L

/**
 * The whole app: two tabs, plus Settings. This level owns everything the
 * screens share, so switching tabs doesn't load it again.
 */
@Composable
fun FocusOrbDashboard() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // Re-read on every return to the app: from Settings, or on a new day.
    var setupStatus by remember { mutableStateOf(SetupStatus.read(context)) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    var sleep by remember { mutableStateOf<SleepResult<List<SleepDay>>?>(null) }
    val sleepRepository = remember { SleepRepository(context) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                today = LocalDate.now()
                val read = sleepRepository.nights(1, today)
                sleep = read
                // The app can stay open past midnight, and OnePlus Health can save a night
                // some time after waking. Look again then, without reading all the time.
                val midnight = today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant()
                val untilMidnight = Duration.between(Instant.now(), midnight).toMillis().coerceAtLeast(0) + 1000
                val waiting = read is SleepResult.Available && read.value.none { it.date == today && it.night != null }
                delay(if (waiting) minOf(untilMidnight, 15 * 60_000L) else untilMidnight)
            }
        }
    }

    val history by remember(context) { SessionHistoryStore.history(context) }.collectAsState(emptyList())
    var openSessionId by remember { mutableStateOf<Long?>(null) }

    // Room can publish a start, pause or resume while this screen is already visible.
    val latest = history.firstOrNull()
    LaunchedEffect(lifecycleOwner, latest?.sessionId, latest?.outcome, latest?.paused) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // An update or reboot can kill the shield before its last poll.
            withContext(Dispatchers.IO) { SessionSignalHandler.expireIfNeeded(context) }
            setupStatus = SetupStatus.read(context)
            openSessionId = SessionStateStore.currentSessionId(context)
                .takeIf { SessionStateStore.isSessionActive(context) &&
                    (latest?.sessionId != it || (latest.outcome == null && !latest.paused)) }

            // The shield can be gone while the session is still live — an app
            // update kills the process, and START_STICKY does not cover that.
            // We're in the foreground here, so re-raising it is always allowed,
            // and starting an already-running shield is a no-op.
            if (openSessionId != null) FocusShieldService.start(context)
        }
    }
    // A pause the watch forgot stops being shown after an hour, also when the app was left open.
    var checkedAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(lifecycleOwner, latest?.pausedAt) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            checkedAt = System.currentTimeMillis()
            val pausedAt = latest?.pausedAt ?: return@repeatOnLifecycle
            delay((pausedAt + PAUSE_SHOWN_FOR_MS + 1 - checkedAt).coerceAtLeast(0))
            checkedAt = System.currentTimeMillis()
        }
    }
    val live = remember(latest, openSessionId, checkedAt) {
        liveSession(latest, SessionStateStore.currentSessionId(context), SessionStateStore.expiry(context),
            System.currentTimeMillis())
    }

    val focus = remember { FocusRepository(SyncDatabase.get(context).dao()) }
    val todayInsights by remember(today) { focus.observe(today, today.plusDays(1)) }.collectAsState(null)
    val pastInsights by remember(today) { focus.observe(today.minusDays(USUAL_DAYS), today) }.collectAsState(null)
    val monthInsights by remember(today) {
        focus.observe(today.withDayOfMonth(1), today.withDayOfMonth(1).plusMonths(1))
    }.collectAsState(null)

    var blocked by remember { mutableStateOf(BlocklistStore.getBlockedPackages(context)) }
    fun setBlocked(packageName: String, block: Boolean) {
        if (block) BlocklistStore.addPackage(context, packageName)
        else BlocklistStore.removePackage(context, packageName)
        blocked = BlocklistStore.getBlockedPackages(context)
    }

    // Loaded once in the background; null until ready.
    val installedApps by produceState<List<InstalledApp>?>(initialValue = null) {
        value = InstalledAppsRepository.load(context)
    }
    val installedByPackage = remember(installedApps) { installedApps?.associateBy { it.packageName }.orEmpty() }
    val labelFor = { pkg: String -> installedByPackage[pkg]?.label ?: InstalledAppsRepository.labelFor(context, pkg) }

    var screen by rememberSaveable { mutableStateOf(Screen.TODAY) }
    BackHandler(screen == Screen.FOCUS || screen == Screen.SETTINGS) { screen = Screen.TODAY }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (screen == Screen.TODAY || screen == Screen.FOCUS) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 0.dp) {
                    Tab("Today", R.drawable.ic_today, screen == Screen.TODAY) { screen = Screen.TODAY }
                    Tab("Focus", R.drawable.ic_focus, screen == Screen.FOCUS) { screen = Screen.FOCUS }
                }
            }
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        // The old screen leaves before the new one appears, so the two never blur together.
        AnimatedContent(screen, transitionSpec = { fadeIn(tween(210, delayMillis = 90)) togetherWith fadeOut(tween(90)) },
            label = "screen") { shown ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (shown) {
                    Screen.TODAY -> TodayScreen(today, live, todayInsights, pastInsights?.let { usualMinutes(it.days) },
                        sleep, setupStatus.isComplete, labelFor) { screen = Screen.SETTINGS }
                    Screen.FOCUS -> FocusScreen(today, monthInsights, history, openSessionId, labelFor)
                    Screen.SETTINGS -> SettingsScreen(setupStatus, openSessionId != null, blocked, installedByPackage,
                        ::setBlocked, onAddApps = { screen = Screen.PICKER }, onBack = { screen = Screen.TODAY })
                    Screen.PICKER -> AppPickerScreen(installedApps, blocked, ::setBlocked) { screen = Screen.SETTINGS }
                }
            }
        }
    }
}

@Composable
private fun RowScope.Tab(label: String, icon: Int, selected: Boolean, onClick: () -> Unit) {
    NavigationBarItem(selected, onClick, icon = { Icon(painterResource(icon), null) }, label = { Text(label) })
}
