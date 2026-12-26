package com.kushal.focusorb.ui

import android.app.Activity
import android.app.KeyguardManager
import android.text.format.DateFormat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import com.kushal.focusorb.sync.db.Cursor
import com.kushal.focusorb.sync.db.SyncDatabase
import com.kushal.focusorb.sync.health.permissions
import com.kushal.focusorb.sync.health.types
import com.kushal.focusorb.sync.settings.ServerSettings
import com.kushal.focusorb.sync.settings.cleanServerAddress
import com.kushal.focusorb.sync.work.SyncWork
import com.kushal.focusorb.ui.time.clockPattern
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun needsServerConfirmation(secure: Boolean, saved: String, input: String) =
    secure && cleanServerAddress(input) != saved

internal fun firstCollectionComplete(required: Set<String>, cursors: List<Cursor>) =
    required.all { type -> cursors.any { it.type == type && it.phase == "incremental" && it.lastSuccess != null } }

internal fun syncSummary(
    connected: Boolean, refusedAddress: Boolean, blocked: Boolean, hasParked: Boolean,
    healthError: String?, collectionComplete: Boolean, pending: Int?
): String = when {
    refusedAddress -> "Check your server address"
    blocked -> "Your server refused the token"
    hasParked -> "Some data needs your attention"
    !healthError.isNullOrBlank() -> "Check Health Connect"
    !connected -> "Not connected to a server"
    !collectionComplete -> "Collecting health data"
    pending == null -> "Checking sync"
    // Also after a failed upload: the server is a laptop that is usually off, so that is nothing to worry about.
    pending > 0 -> "Waiting for your server"
    else -> "Up to date"
}

@Composable
internal fun SyncSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { SyncDatabase.get(context).dao() }
    val pending by remember { dao.pending() }.collectAsState(null)
    val parked by remember { dao.parked() }.collectAsState(null)
    val progress by remember { dao.progress() }.collectAsState(emptyList())
    val statuses by remember { dao.statuses() }.collectAsState(null)
    val status = statuses.orEmpty().associate { it.name to it.value }
    val settings = remember { ServerSettings(context) }
    var revision by remember { mutableStateOf(settings.revision) }
    var savedUrl by remember { mutableStateOf(settings.url) }
    val refusedAddress = remember(savedUrl, settings) { savedUrl.isNotEmpty() && !settings.acceptsAddress(savedUrl) }
    var url by remember { mutableStateOf(settings.url) }
    // Keeping this out of saved instance state also avoids restoring plaintext after rotation.
    var token by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var pendingConfirmation by remember { mutableStateOf<Pair<String, String>?>(null) }
    var details by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        SyncWork.collect(context)
    }
    val is24Hour = DateFormat.is24HourFormat(context)
    val date = remember(is24Hour) {
        DateTimeFormatter.ofPattern("yyyy-MM-dd " + clockPattern(is24Hour)).withZone(ZoneId.systemDefault())
    }
    fun save(address: String, secret: String) {
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    settings.save(address, secret)
                    SyncWork.sendNow(context)
                }
                revision = settings.revision
                savedUrl = settings.url
                token = ""
                message = "Connection saved"
            } catch (_: Exception) {
                message = "Could not save. Check the server address and device token."
            } finally { saving = false }
        }
    }
    val confirm = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val connection = pendingConfirmation
        pendingConfirmation = null
        if (it.resultCode == Activity.RESULT_OK && connection != null) save(connection.first, connection.second)
        else message = "Server not changed"
    }

    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface, contentColor = TextPrimary)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val uploaded = status["uploaded"]?.toLongOrNull()?.let { date.format(Instant.ofEpochMilli(it)) }
            val blocked = revision.isNotEmpty() && revision == status["paused"]
            val waiting = pending
            Text(syncSummary(revision.isNotEmpty(), refusedAddress, blocked, !parked.isNullOrEmpty(),
                status["health"], firstCollectionComplete(types.keys, progress),
                waiting.takeIf { parked != null && statuses != null }),
                style = MaterialTheme.typography.titleMedium)
            Text(when {
                revision.isEmpty() -> "Your graphs still work. A server keeps a permanent copy."
                waiting != null && waiting > 0 -> "${count(waiting, "item")} saved on this phone until it answers"
                uploaded != null -> "Last upload $uploaded"
                else -> "Nothing uploaded yet"
            }, color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
            // Always visible, so a changed server address is noticed without opening the details.
            if (revision.isNotEmpty()) Text("Server: ${savedUrl.substringAfter("://")}",
                color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { SyncWork.syncNow(context) }) { Text("Sync now") }
                TextButton(onClick = { details = !details }) { Text(if (details) "Hide details" else "Details") }
            }
            if (!details) return@Column

            OutlinedTextField(url, { url = it }, label = { Text("Server URL") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            // The saved token is never shown again, so say that one exists.
            OutlinedTextField(token, { token = it }, singleLine = true,
                label = { Text(if (revision.isEmpty()) "Device token" else "New device token") },
                supportingText = { if (revision.isNotEmpty()) Text("A token is already saved") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation())
            // Someone holding the unlocked phone could otherwise send the health data waiting here
            // to their own server. Replacing the token of the same server needs no check.
            OutlinedButton(enabled = !saving && pendingConfirmation == null && token.isNotBlank(), onClick = {
                val keyguard = context.getSystemService(KeyguardManager::class.java)
                if (keyguard == null) {
                    message = "Server not changed"
                    return@OutlinedButton
                }
                if (!needsServerConfirmation(keyguard.isDeviceSecure, settings.url, url)) {
                    save(url, token)
                    return@OutlinedButton
                }
                @Suppress("DEPRECATION") // The replacement needs an extra library for the same screen.
                val check = keyguard.createConfirmDeviceCredentialIntent("Change server", "Your health data will be sent to the new address.")
                if (check == null) message = "Server not changed"
                else {
                    // Only save the address and token that were submitted for confirmation.
                    pendingConfirmation = url to token
                    confirm.launch(check)
                }
            }) { Text("Save connection") }
            OutlinedButton(onClick = {
                if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE)
                    launcher.launch(permissions(HealthConnectClient.getOrCreate(context)))
                else message = "Health Connect unavailable"
            }) { Text("Grant Health Connect access") }
            if (message.isNotEmpty()) Text(message)
            status["health"]?.takeIf { it.isNotBlank() }?.let { Text(it) }
            if (blocked)
                Text("Uploads are paused. Save a new token with the upload right.")
            status["send_error"]?.takeIf { it.isNotBlank() }?.let { Text("Last upload attempt failed. $it") }
            for (type in types.keys) {
                val cursor = progress.firstOrNull { it.type == type }
                val detail = when (cursor?.phase) {
                    null -> "Waiting for backfill"
                    "incremental" -> "Backfill complete"
                    else -> "${cursor.phase}: ${date.format(Instant.parse(cursor.position))} of ${date.format(Instant.parse(cursor.end))}"
                }
                Text(type.replace('_', ' ') + " · " + detail, color = TextSecondary)
            }
            for (batch in parked.orEmpty()) {
                Text("Parked batch ${batch.id}\n${batch.error.orEmpty()}")
                TextButton(onClick = { scope.launch {
                    withContext(Dispatchers.IO) { dao.retry(batch.id) }
                    SyncWork.sendNow(context)
                } }) { Text("Retry") }
            }
        }
    }
}
