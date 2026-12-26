/* While this template provides a good starting point for using Wear Compose, you can always
 * take a look at https://github.com/android/wear-os-samples/tree/main/ComposeStarter to find the
 * most up to date changes to the libraries and their usages.
 */

package com.kushal.focusorb.presentation

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.wear.ambient.AmbientLifecycleObserver
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import com.kushal.focusorb.ui.orb.animationsOff
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.TimeText
import com.kushal.focusorb.presentation.theme.FocusOrbTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity(), AmbientLifecycleObserver.AmbientLifecycleCallback {

    private val session: FocusViewModel by viewModels()
    var isAmbient by mutableStateOf(false)
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        setTheme(android.R.style.Theme_DeviceDefault)
        
        // Register Ambient Observer
        // By registering this observer, the OS knows to put our app into Ambient Mode
        // instead of closing it when the screen times out.
        AmbientLifecycleObserver(this, this).also { observer ->
            lifecycle.addObserver(observer)
        }

        setContent {
            FocusOrbTheme {
                FocusOrbApp(isAmbient, session)
            }
        }
    }

    override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) {
        isAmbient = true
    }

    override fun onExitAmbient() {
        isAmbient = false
    }

    override fun onUpdateAmbient() {
        session.refresh()
    }
}

@Composable
fun FocusOrbApp(isAmbient: Boolean, viewModel: FocusViewModel) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val wrist = remember { Wrist(context) }
    val ambientNow by rememberUpdatedState(isAmbient)

    // ── Bluetooth distraction listener ───────────────────────────────
    // Registers on the Wearable MessageClient when this composable enters
    // composition; unregisters when it leaves. The callback routes directly
    // into the ViewModel's damage pipeline.
    androidx.compose.runtime.DisposableEffect(context) {
        val receiver = DistractionMessageReceiver(
            context = context,
            onDistractionCaught = viewModel::takeDamage
        )
        receiver.register()
        onDispose { receiver.unregister() }
    }

    // ── True Ambient Persistence (Ongoing Activity) ─────────────────────────
    // Instead of forcing the screen to stay bright forever, we register an
    // Ongoing Activity. This tells Wear OS that when the user drops their
    // wrist, it should transition into our custom Ambient Mode instead of
    // kicking us back to the watch face.
    val activity = context as? android.app.Activity
    
    // Permission request launcher for Android 13+ Notifications
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (!isGranted) {
            android.util.Log.w("FocusOrb", "Notification permission denied. Ambient mode persistence may fail.")
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.timerEvent.collect { event ->
            when (event) {
                TimerEvent.PULSE -> wrist.play(Feel.BREATH)
                TimerEvent.CRACK -> wrist.play(Feel.CRACK)
                TimerEvent.DEEP_CRACK -> wrist.play(Feel.DEEP_CRACK)
                TimerEvent.SHATTER -> wrist.play(Feel.SHATTER)
                TimerEvent.COMPLETED -> {
                    // ── Wake up the screen if in Ambient mode ──────────────────
                    activity?.runOnUiThread {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                            activity.setTurnScreenOn(true)
                        } else {
                            @Suppress("DEPRECATION")
                            activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
                        }
                    }
                    // When the orb is in view, the star brings its own feeling. Otherwise it waits until somebody
                    // looks, with the wrist down or another app open, and this says that the time is over.
                    val awake = (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
                    val open = (activity as? ComponentActivity)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true
                    if (ambientNow || !awake || !open) wrist.play(Feel.DONE)
                }
            }
        }
    }

    var isGalaxyView by remember { mutableStateOf(false) }

    // With the wrist down the sky makes way for the plain face, which hardly lights up the screen.
    if (isGalaxyView && !isAmbient) {
        WatchSky(uiState.earnedStars, newborn = uiState.sessionState == SessionState.COMPLETED) {
            isGalaxyView = false
            if (uiState.sessionState == SessionState.COMPLETED) viewModel.resetSession()
        }
    } else {
        // ── Two-page HorizontalPager ─────────────────────────────────
        // Page 0: The Focus Orb
        // Page 1: How long to focus (only reachable when IDLE)
        val isIdle = uiState.sessionState == SessionState.IDLE
        val pagerState = rememberPagerState(initialPage = 0, pageCount = { if (isIdle) 2 else 1 })
        val coroutineScope = rememberCoroutineScope()

        // Auto-snap back to page 0 when a session starts
        LaunchedEffect(isIdle) {
            if (!isIdle && pagerState.currentPage != 0) {
                pagerState.animateScrollToPage(0)
            }
        }

        val touch = remember { OrbTouch() }
        fun tap() {
            wrist.play(when (viewModel.uiState.value.sessionState) {
                SessionState.IDLE, SessionState.PAUSED -> Feel.START
                SessionState.RUNNING -> Feel.PAUSE
                else -> Feel.TICK
            })
            viewModel.toggleSession()
        }

        fun hold() {
            val now = viewModel.uiState.value.sessionState
            wrist.play(if (now == SessionState.RUNNING || now == SessionState.PAUSED) Feel.GIVE_UP else Feel.HOLD)
            if (now == SessionState.IDLE) touch.themes = true else viewModel.resetSession()
        }

        val onDurationPage = pagerState.currentPage == 1
        LaunchedEffect(pagerState) {
            snapshotFlow { pagerState.currentPage == 1 && !pagerState.isScrollInProgress }.collect { touch.hidden = it }
        }
        // The clock is native furniture and belongs on every ordinary screen,
        // but it would sit on top of the supernova and the shatter. Those are
        // the two moments the app is asking to be watched, so it steps aside.
        // The ring of the time picker is where the clock would be.
        val showTimeText = !isAmbient && !onDurationPage &&
            uiState.sessionState != SessionState.COMPLETED &&
            uiState.sessionState != SessionState.SHATTERED

        Scaffold(timeText = { if (showTimeText) TimeText() }) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                beyondViewportPageCount = 1
            ) { page ->
                when (page) {
                    0 -> {
                        // ── Main Orb Page ──────────────────────────────────────
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black)
                                .touchesOrb(touch)
                                .semantics {
                                    val tapLabel = when (uiState.sessionState) {
                                        SessionState.IDLE -> "Start"
                                        SessionState.RUNNING -> "Pause"
                                        SessionState.PAUSED -> "Continue"
                                        else -> "New session"
                                    }
                                    val holdLabel = when (uiState.sessionState) {
                                        SessionState.IDLE -> "Change theme"
                                        SessionState.RUNNING, SessionState.PAUSED -> "Give up"
                                        else -> "New session"
                                    }
                                    onClick(tapLabel) {
                                        tap()
                                        true
                                    }
                                    onLongClick(holdLabel) {
                                        hold()
                                        true
                                    }
                                }
                                .pointerInput(Unit) {
                                    detectTapGestures(onTap = { tap() }, onLongPress = { hold() })
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            FocusOrb(
                                isAmbient = isAmbient,
                                touch = touch,
                                progress = uiState.progress,
                                timeRemainingMs = uiState.timeRemainingMs,
                                sessionState = uiState.sessionState,
                                orbHealth = uiState.orbHealth,
                                currentDuration = uiState.currentDuration,
                                lastFinished = uiState.lastFinished,
                                onMinutes = { coroutineScope.launch { pagerState.animateScrollToPage(1) } },
                                onBorn = { isGalaxyView = true }
                            )

                            // Bottom centre is the only spot on a round display
                            // with full width to spare — the top arc belongs to
                            // the clock, which is where this control used to sit.
                            if (isIdle && !isAmbient) {
                                GalaxyButton({ isGalaxyView = true }, Modifier.align(Alignment.BottomCenter).padding(bottom = 7.dp))
                            }
                        }
                    }
                    1 -> RingPicker(uiState.currentDuration.minutes, active = onDurationPage && !isAmbient, viewModel::chooseMinutes) {
                        coroutineScope.launch { pagerState.animateScrollToPage(0) }
                    }
                }
            }
        }
        if (touch.themes && !isAmbient) ThemePicker(touch) { touch.themes = false }
    }
}

@Composable
fun FocusOrb(
    isAmbient: Boolean = false,
    touch: OrbTouch = remember { OrbTouch() },
    progress: Float, 
    timeRemainingMs: Long = 30 * 60 * 1000L, 
    sessionState: SessionState = SessionState.IDLE, 
    orbHealth: Int = 3,
    currentDuration: SessionDuration = SessionDuration(FIRST_CHOICE),
    lastFinished: Long = 0,
    onMinutes: () -> Unit = {},
    onBorn: () -> Unit = {}
) {
    val isCompleted = sessionState == SessionState.COMPLETED
    val isShattered = sessionState == SessionState.SHATTERED
    // Seconds since the orb began to turn into a star. Below 0 it hasn't.
    val born = remember { mutableFloatStateOf(-1f) }
    val still = animationsOff()
    val context = LocalContext.current

    LaunchedEffect(isCompleted, isAmbient, still) {
        if (!isCompleted) {
            born.floatValue = -1f
            return@LaunchedEffect
        }
        // Nobody should miss it, so it waits until the screen is fully awake.
        if (isAmbient) return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        // Without animations the star is simply there.
        val fresh = born.floatValue < 0f
        if (still) born.floatValue = Birth.WRITTEN else if (fresh) born.floatValue = 0f
        var last = withFrameNanos { it }
        // Only now, because this frame is the first one that anybody sees.
        if (fresh) Wrist(context).play(Feel.birth(currentDuration.starSize))
        if (still) {
            delay(((Birth.LEAVES - Birth.WRITTEN) * 1000).toLong())
            onBorn()
            return@LaunchedEffect
        }
        while (born.floatValue < Birth.LENGTH) withFrameNanos { now ->
            // Once everything has settled, half the frames look the same and save battery.
            val resting = born.floatValue in Birth.WRITTEN..Birth.LEAVES
            if (now - last > if (resting) 28_000_000L else 0L) {
                born.floatValue += ((now - last) / 1e9f).coerceAtMost(0.1f)
                last = now
            }
        }
        onBorn()
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            // Awake, the orb brings its own words after it broke.
            isAmbient && isShattered -> FailedWords(currentDuration.minutes, timeRemainingMs)
            isAmbient -> AmbientFace(sessionState, progress, currentDuration.minutes, timeRemainingMs)
            else -> {
                WatchOrb(sessionState, progress, orbHealth, touch, currentDuration.minutes, timeRemainingMs) { Birth.orb(born.floatValue) }
                if (isCompleted) StarBirth(lastFinished, currentDuration, orbHealth, touch) { born.floatValue }
                else if (!isShattered) OrbWords(sessionState, currentDuration.minutes, timeRemainingMs, orbHealth, onMinutes)
            }
        }
    }
}
