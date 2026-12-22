package com.kushal.focusorb.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

/** Always dark: the app's main picture is a night sky. */
private val NightScheme = darkColorScheme(
    primary = Starlight,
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
fun FocusOrbTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = NightScheme, typography = Typography, content = content)
}
