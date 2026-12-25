package com.kushal.focusorb.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text

/** The way to your stars. */
@Composable
internal fun GalaxyButton(onClick: () -> Unit, modifier: Modifier = Modifier) = Pill("Galaxy", onClick, modifier)

@Composable
internal fun Pill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.height(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f)).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 18.dp), Alignment.Center) {
        Text(text, style = MaterialTheme.typography.button, color = MaterialTheme.colors.onSurface)
    }
}

/** The way back. It can be pressed a little outside the circle you see, because it is close to the edge. */
@Composable
internal fun CloseButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), Alignment.Center) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(Color(0xCC202124)), Alignment.Center) {
            Icon(Icons.Filled.Close, "Close galaxy", Modifier.size(16.dp), MaterialTheme.colors.onSurface)
        }
    }
}
