package com.kushal.focusorb.spike

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * The spike's only screen. Deliberately ugly: buttons and monospace text.
 *
 * Also the target of Health Connect's "why does this app want access?" link
 * (see the manifest). Without that declaration the permission screen never opens.
 */
class SpikeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { SpikeScreen() }
            }
        }
    }
}

// FlowRow wraps buttons onto a new line; still marked experimental in this Compose version.
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpikeScreen() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val available = remember { HealthReader.isAvailable(context) }
    val reporter = remember { if (available) Reporter(context) else null }

    var env by remember { mutableStateOf("") }
    var report by remember { mutableStateOf("") }
    var daysBack by remember { mutableIntStateOf(0) }   // 0 = the night that ended this morning
    var refreshKey by remember { mutableIntStateOf(0) }  // bump to re-read everything

    // Health Connect's own permission screen, launched as an activity result.
    val permissionLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { refreshKey++ }

    // Re-runs whenever the chosen night or refreshKey changes.
    LaunchedEffect(daysBack, refreshKey) {
        if (reporter == null) {
            env = "Health Connect: ${HealthReader.sdkStatusName(context)}"
            return@LaunchedEffect
        }
        env = runCatching { reporter.environment() }.getOrElse { "env error: $it" }
        report = runCatching { reporter.night(LocalDate.now().minusDays(daysBack.toLong())).first }
            .getOrElse { "read error: $it\n(Granted the permissions yet?)" }
    }

    Column(
        Modifier.safeDrawingPadding().padding(12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("FocusOrb · Health Connect spike", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = reporter != null, onClick = {
                permissionLauncher.launch(reporter!!.permissionsToRequest())
            }) { Text("Grant HC") }
            OutlinedButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }) { Text("Usage access") }
            OutlinedButton(onClick = { refreshKey++ }) { Text("Refresh") }
        }
        Mono(env)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { daysBack++ }) { Text("◀ Older") }
            OutlinedButton(enabled = daysBack > 0, onClick = { daysBack-- }) { Text("Newer ▶") }
        }
        Mono(report)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = reporter != null, onClick = {
                MorningWorker.schedule(context)
                scope.launch { reporter!!.morningCheck("manual"); refreshKey++ }
            }) { Text("Log now + schedule daily") }
            OutlinedButton(enabled = reporter != null, onClick = {
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, reporter!!.log())
                context.startActivity(Intent.createChooser(send, "Share spike log"))
            }) { Text("Share log") }
        }
        Mono(reporter?.log()?.lines()?.filter { it.isNotBlank() }?.let { "Log: ${it.size} entries" } ?: "")
    }
}

@Composable
private fun Mono(text: String) {
    if (text.isNotEmpty()) Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
}
