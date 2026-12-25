package com.kushal.focusorb.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** Always dark: the app's main picture is a night sky. */
private fun scheme(look: Look) = darkColorScheme(
    primary = look.accent,
    onPrimary = Night,
    secondaryContainer = NightSurfaceHigh,
    onSecondaryContainer = Ink,
    error = Coral,
    onError = Night,
    background = Night,
    onBackground = Ink,
    surface = Night,
    onSurface = Ink,
    surfaceVariant = NightSurfaceHigh,
    onSurfaceVariant = InkMuted,
    surfaceContainer = NightSurface,
    surfaceContainerHigh = NightSurfaceHigh,
    outline = InkMuted,
    outlineVariant = Line
)

@Composable
fun FocusOrbTheme(look: Look = LookChoice.get(LocalContext.current), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLook provides look) {
        MaterialTheme(colorScheme = remember(look) { scheme(look) }, typography = Typography, content = content)
    }
}
