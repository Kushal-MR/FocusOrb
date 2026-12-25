package com.kushal.focusorb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kushal.focusorb.InstalledApp
import com.kushal.focusorb.InstalledAppsRepository
import com.kushal.focusorb.R
import com.kushal.focusorb.ui.orb.OrbPicture
import com.kushal.focusorb.ui.theme.LocalLook
import com.kushal.focusorb.ui.theme.Look
import com.kushal.focusorb.ui.theme.LookChoice

private class AppRow(val packageName: String, val label: String, val icon: ImageBitmap?)

@Composable
internal fun SettingsScreen(
    setup: SetupStatus,
    sessionActive: Boolean,
    blocked: Set<String>,
    installed: Map<String, InstalledApp>,
    onBlock: (packageName: String, block: Boolean) -> Unit,
    onAddApps: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    // An app that was since uninstalled stays listed, so it can still be removed.
    val blockedRows = remember(blocked, installed) {
        blocked.map { AppRow(it, installed[it]?.label ?: InstalledAppsRepository.labelFor(context, it), installed[it]?.icon) }
            .sortedBy { it.label.lowercase() }
    }
    // Common time sinks, offered only if installed and not already blocked.
    val suggestions = remember(blocked, installed) {
        DEFAULT_DISTRACTION_APPS.mapNotNull { installed[it.packageName.lowercase()] }
            .filter { it.packageName !in blocked }
            .map { AppRow(it.packageName, it.label, it.icon) }
    }

    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Row(Modifier.padding(start = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "Back") }
                Text("Settings", Modifier.padding(start = 4.dp), style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.height(16.dp))
            Box(Modifier.padding(horizontal = 24.dp)) { SetupSection(setup, context, sessionActive) }
        }
        item {
            SectionTitle("Theme")
            ThemeChoice()
        }
        item {
            Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.weight(1f)) { SectionTitle("Blocked apps") }
                TextButton(onAddApps) { Text("Add apps") }
            }
            if (blockedRows.isEmpty()) Text("Nothing blocked yet. Add the apps that pull you away from work.",
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(blockedRows, key = { it.packageName }) { AppActionRow(it, "Remove") { onBlock(it.packageName, false) } }
        if (suggestions.isNotEmpty()) {
            item { SectionTitle("Suggested") }
            items(suggestions, key = { "suggested " + it.packageName }) { AppActionRow(it, "Block") { onBlock(it.packageName, true) } }
        }
        item {
            SectionTitle("Sync")
            Box(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) { SyncSection() }
        }
    }
}

@Composable
private fun ThemeChoice() {
    val context = LocalContext.current
    val chosen = LocalLook.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).selectableGroup()) {
        for (look in Look.entries) Column(
            Modifier.weight(1f).clip(RoundedCornerShape(24.dp))
                .background(if (look == chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .selectable(look == chosen, role = Role.RadioButton) { LookChoice.set(context, look) }
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            OrbPicture(look, Modifier.size(72.dp))
            Text(look.title, style = MaterialTheme.typography.bodyMedium,
                color = if (look == chosen) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AppActionRow(app: AppRow, action: String, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AppIcon(app.icon, app.label)
        Text(app.label, Modifier.weight(1f).padding(horizontal = 16.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        TextButton(onAction) { Text(action) }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleLarge)
}
