package com.kushal.focusorb.demo

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.lifecycleScope
import androidx.wear.ambient.AmbientLifecycleObserver
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Text
import com.kushal.focusorb.presentation.EarnedStar
import com.kushal.focusorb.presentation.FocusOrbApp
import com.kushal.focusorb.presentation.FocusViewModel
import com.kushal.focusorb.presentation.SessionState
import com.kushal.focusorb.presentation.StarSize
import com.kushal.focusorb.presentation.theme.FocusOrbTheme
import com.kushal.focusorb.ui.theme.Look
import com.kushal.focusorb.ui.theme.LookChoice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/**
 * The watch app with a list of controls in front of it, so every state can be seen without waiting for it.
 * It has its own ID, so it keeps its own stars and can only talk to the phone's demo app, never the real one.
 *
 * Swipe right, or press back, to return to the controls.
 */
class DemoActivity : ComponentActivity(), AmbientLifecycleObserver.AmbientLifecycleCallback {
    private val session: FocusViewModel by viewModels()
    private var ambient by mutableStateOf(false)
    private var controls by mutableStateOf(true)

    private val actions = linkedMapOf<String, () -> Unit>(
        "Ready" to { session.resetSession() },
        "Just started" to { run(0f) },
        "Halfway" to { run(0.5f) },
        "Almost done" to { run(0.97f) },
        "Get distracted" to {
            // Three in a row break the orb. Then it starts over.
            if (session.uiState.value.sessionState != SessionState.RUNNING) run(0.5f)
            // Later, so there is time to look.
            lifecycleScope.launch { delay(1500); session.takeDamage(ByteArray(0)) }
        },
        "Break it" to {
            run(0.5f)
            repeat(2) { session.takeDamage(ByteArray(0)) }
            lifecycleScope.launch { delay(2500); session.takeDamage(ByteArray(0)) }
        },
        "Finish" to { run(0.9985f) },
        "Finish an hour" to { run(0.9995f, 60) },
        // The wrist says it is over, and the star waits until the screen is back.
        "Finish with wrist down" to { run(0.9985f); ambient = true; lifecycleScope.launch { delay(6500); ambient = false } },
        "Ten minutes pass" to { run(0.4985f) },
        "Sky: 3 months" to { fillSky(9, 16, 7) },
        "Sky: a busy month" to { fillSky(30) },
        "Sky: empty" to { fillSky() },
        // As an update finds them: collected before the watch kept the date of a star.
        "Sky: older stars" to {
            session.resetSession()
            session.state.update { it.copy(earnedStars = List(14) { i -> EarnedStar(StarSize.entries[i * 7 % 4]) }) }
        },
        "Pause" to { session.pauseSession() },
        // Shows the wrist-down screen for a few seconds, also when the watch has it turned off.
        "Wrist down" to { ambient = true; lifecycleScope.launch { delay(5000); ambient = false } },
    ) + Look.entries.map { look -> "Theme: ${look.title}" to { LookChoice.set(this, look) } }

    /** Made-up stars, this many in each month up to now. Only on the screen, until a session is finished. */
    private fun fillSky(vararg months: Int) {
        session.resetSession()
        val random = Random(months.size * 31 + months.sum())
        val today = LocalDate.now()
        val stars = months.flatMapIndexed { i, count ->
            val first = today.withDayOfMonth(1).minusMonths(months.size - 1L - i)
            List(count) {
                val day = first.plusDays(random.nextLong(if (i == months.lastIndex) today.dayOfMonth.toLong() else 28L))
                val start = day.atTime(8 + random.nextInt(13), random.nextInt(60)).atZone(ZoneId.systemDefault())
                EarnedStar(StarSize.entries[random.nextInt(4)], start.toInstant().toEpochMilli(), random.nextInt(3))
            }.sortedBy { it.session }
        }
        session.state.update { it.copy(earnedStars = stars) }
    }

    /** A session of which this share has passed. 20 minutes, unless other [minutes] are chosen. */
    private fun run(done: Float, minutes: Int = 20) {
        session.resetSession()
        session.chooseMinutes(minutes)
        session.state.update { it.copy(timeRemainingMs = (it.currentDuration.ms * (1 - done)).toLong()) }
        session.startSession()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(AmbientLifecycleObserver(this, this))
        setContent {
            FocusOrbTheme {
                if (controls) ScalingLazyColumn(Modifier.fillMaxSize().background(Color.Black)) {
                    items(actions.keys.toList()) { name ->
                        Chip(onClick = { perform(name) }, colors = ChipDefaults.secondaryChipColors(), label = { Text(name) },
                            modifier = Modifier.fillMaxWidth())
                    }
                } else {
                    FocusOrbApp(ambient, session)
                    BackHandler { controls = true }
                }
            }
        }
        onNewIntent(intent)
    }

    private fun perform(name: String) {
        actions[name]?.invoke()
        controls = false
    }

    /** Also from a computer: adb shell am start -n <this> --es do "Halfway" */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("do")?.split(",")?.forEach(::perform)
    }

    override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) { ambient = true }
    override fun onExitAmbient() { ambient = false }
    override fun onUpdateAmbient() = session.refresh()
}
