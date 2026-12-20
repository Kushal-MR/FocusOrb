package com.kushal.focusorb.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import com.kushal.focusorb.sync.db.SyncDatabase
import com.kushal.focusorb.sync.health.permissions
import com.kushal.focusorb.sync.health.types
import com.kushal.focusorb.sync.settings.ServerSettings
import com.kushal.focusorb.sync.work.SyncWork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun SyncSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { SyncDatabase.get(context).dao() }
    val pending by remember { dao.pending() }.collectAsState(0)
    val parked by remember { dao.parked() }.collectAsState(emptyList())
    val progress by remember { dao.progress() }.collectAsState(emptyList())
    val statuses by remember { dao.statuses() }.collectAsState(emptyList())
    val status = statuses.associate { it.name to it.value }
    val settings = remember { ServerSettings(context) }
    var revision by remember { mutableStateOf(settings.revision) }
    var url by remember { mutableStateOf(settings.url) }
    // Keeping this out of saved instance state also avoids restoring plaintext after rotation.
    var token by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        SyncWork.collect(context)
    }
    val date = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault()) }

    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CardSurface, contentColor = TextPrimary)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sync", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(url, { url = it }, label = { Text("Server URL") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            OutlinedTextField(token, { token = it }, label = { Text("Device token") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation())
            OutlinedButton(enabled = !saving && token.isNotBlank(), onClick = {
                val address = url
                val secret = token
                saving = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            settings.save(address, secret)
                            SyncWork.sendNow(context)
                        }
                        revision = settings.revision
                        token = ""
                        message = "Connection saved"
                    } catch (_: Exception) {
                        message = "Could not save. Check the server address and device token."
                    } finally { saving = false }
                }
            }) { Text("Save connection") }
            OutlinedButton(onClick = {
                if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE)
                    launcher.launch(permissions(HealthConnectClient.getOrCreate(context)))
                else message = "Health Connect unavailable"
            }) { Text("Grant Health Connect access") }
            OutlinedButton(onClick = {
                SyncWork.syncNow(context)
            }) { Text("Sync now") }
            if (message.isNotEmpty()) Text(message)
            status["health"]?.takeIf { it.isNotBlank() }?.let { Text(it) }
            if (revision.isNotEmpty() && revision == status["paused"])
                Text("Uploads paused (401). Save a valid token for this device.")
            status["send_error"]?.takeIf { it.isNotBlank() }?.let { Text("Last upload attempt failed. $it") }
            Text("Pending items: $pending")
            val uploaded = status["uploaded"]?.toLongOrNull()?.let { date.format(Instant.ofEpochMilli(it)) }
            Text("Last successful upload: " + (uploaded ?: "Never"))
            for (type in types.keys) {
                val cursor = progress.firstOrNull { it.type == type }
                val detail = when (cursor?.phase) {
                    null -> "Waiting for backfill"
                    "incremental" -> "Backfill complete"
                    else -> "${cursor.phase}: ${date.format(Instant.parse(cursor.position))} of ${date.format(Instant.parse(cursor.end))}"
                }
                Text(type.replace('_', ' ') + " · " + detail, color = TextSecondary)
            }
            for (batch in parked) {
                Text("Parked batch ${batch.id}\n${batch.error.orEmpty()}")
                TextButton(onClick = { scope.launch {
                    withContext(Dispatchers.IO) { dao.retry(batch.id) }
                    SyncWork.sendNow(context)
                } }) { Text("Retry") }
            }
        }
    }
}
