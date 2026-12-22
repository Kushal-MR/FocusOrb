package com.kushal.focusorb.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kushal.focusorb.insights.FocusSession
import com.kushal.focusorb.insights.focusInsights
import com.kushal.focusorb.sync.core.Outcome
import com.kushal.focusorb.ui.theme.FocusOrbTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Draws every state of Today with made-up data, so checking the design never
 * adds fake sessions to the real history. Each state is also saved as a
 * picture in the app's external files folder, under "screens".
 */
@RunWith(AndroidJUnit4::class)
class TodayStatesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val today: LocalDate = LocalDate.of(2026, 12, 20)
    private var live by mutableStateOf<LiveSession?>(null)
    private var sessions by mutableStateOf(listOf(20, 30, 60).mapIndexed(::session))

    private fun session(index: Int, minutes: Int) = FocusSession(
        UUID(index + 1L, 9L), Instant.parse("2026-12-20T0${index + 3}:00:00Z"), 0, minutes,
        Outcome.COMPLETED, index, if (index == 0) emptyMap() else mapOf("example.app" to index)
    )

    @Test fun everyStateDraws() {
        // The orb never stops moving, so waiting for "nothing left to animate" would hang.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FocusOrbTheme {
                Surface(Modifier.fillMaxSize()) {
                    TodayScreen(today, live, focusInsights(sessions, today, today.plusDays(1)), 55, null, true,
                        { "Example" }, {})
                }
            }
        }
        step(1500)
        compose.onNodeWithText("3 stars today. Your usual is 55 min.").assertExists()
        save("1-ready")

        val now = System.currentTimeMillis()
        live = LiveSession(40 * 60_000L, now + 14 * 60_000L + 30_000L, null, 0)
        step(2500)
        save("2-focusing")

        live = live!!.copy(distractions = 1)
        step(180)
        save("3-distracted")
        step(2000)

        live = live!!.copy(pausedAt = System.currentTimeMillis())
        step(1500)
        compose.onNodeWithText("Paused. Resume on your watch.").assertExists()
        save("4-paused")

        live = null
        sessions = sessions + session(3, 40)
        step(650)
        save("5-star-leaving")
        step(1500)
        compose.onNodeWithContentDescription("4 stars in today's sky").assertExists()
        save("6-star-home")
    }

    private fun step(millis: Long) = compose.mainClock.advanceTimeBy(millis)

    private fun save(name: String) {
        val folder = File(compose.activity.getExternalFilesDir(null), "screens").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
