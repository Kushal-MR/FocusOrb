package com.kushal.focusorb.presentation.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.wear.compose.foundation.ExperimentalWearFoundationApi
import androidx.wear.compose.foundation.LocalReduceMotion
import androidx.wear.compose.foundation.ReduceMotion
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme
import com.kushal.focusorb.ui.theme.LocalLook
import com.kushal.focusorb.ui.theme.Look
import com.kushal.focusorb.ui.theme.LookChoice

/**
 * The same neutral colours as on the phone. Only [Colors.primary] comes from the chosen theme.
 *
 * Backgrounds are true black rather than a dark grey — the watch is OLED, so
 * black pixels are physically off. That saves power and lets the orb's glow
 * bleed into the bezel with no visible panel edge.
 */
private fun colours(look: Look) = Colors(
    primary = look.accent,
    primaryVariant = look.accent,
    secondary = look.accent,
    secondaryVariant = look.accent,
    background = Color.Black,
    surface = Color(0xFF151A1C),
    error = Color(0xFFFF9A8B),
    onPrimary = Color.Black,
    onSecondary = Color.Black,
    onBackground = Color(0xFFEEF3F4),
    onSurface = Color(0xFFEEF3F4),
    onSurfaceVariant = Color(0xFF9CA8AC),
    onError = Color.Black
)

@OptIn(ExperimentalWearFoundationApi::class)
@Composable
fun FocusOrbTheme(
    look: Look = LookChoice.get(LocalContext.current),
    content: @Composable () -> Unit
) {
    // Supply the reduce-motion preference ourselves rather than letting Wear
    // Compose read it. Its own read (ScalingLazyColumn and friends) is not
    // guarded, and on some Wear OS 5 builds — seen on a OnePlus watch — the
    // "reduce_motion" setting throws SecurityException for apps targeting
    // API 35+. Uncaught, that crashed the app on launch.
    val context = LocalContext.current
    val reduceMotion = remember { readReduceMotion(context) }
    val reduceMotionLocal = remember(reduceMotion) {
        object : ReduceMotion {
            @Composable
            override fun enabled(): Boolean = reduceMotion
        }
    }

    CompositionLocalProvider(LocalReduceMotion provides reduceMotionLocal, LocalLook provides look) {
        MaterialTheme(
            colors = remember(look) { colours(look) },
            content = content
        )
    }
}

/** The system reduce-motion flag, or false where the platform won't let us read it. */
private fun readReduceMotion(context: Context): Boolean =
    try {
        Settings.Global.getInt(context.contentResolver, "reduce_motion", 0) == 1
    } catch (e: SecurityException) {
        false
    }
