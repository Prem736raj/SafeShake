package com.premraj.safeshake.ui

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.premraj.safeshake.BuildConfig
import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.tracking.*
import kotlinx.coroutines.launch
import java.time.Instant
import com.premraj.safeshake.sharing.WhatsAppAppSharing

@Composable
internal fun LiveTrackingSetup(settings: AppSettings, repository: SettingsRepository) {
    val scope = rememberSafeScope()
    val context = LocalContext.current
    var endpoint by rememberSaveable(settings.trackingEndpoint) { mutableStateOf(settings.trackingEndpoint) }
    var feedback by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf<String?>(null) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    val server by ServerSetupChecks.status.collectAsStateWithLifecycle()
    Text("Live SOS sharing", style = MaterialTheme.typography.titleMedium)
    Text("Share a private browser link with your contacts during SOS. Internet is required. Set the deployed SafeShake server address before enabling this option.")
    TextButton(enabled = !settings.isArmed, onClick = { advanced = !advanced }) { Text(if (advanced) "Hide advanced server setup" else "Advanced server setup") }
    if (advanced) {
    OutlinedTextField(value = endpoint, onValueChange = { endpoint = it }, enabled = !settings.isArmed,
        label = { Text("Tracking server address") }, placeholder = { Text("https://your-server.workers.dev") },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
    OutlinedButton(enabled = !settings.isArmed && endpoint != settings.trackingEndpoint, onClick = {
        val valid = TrackingPolicy.endpoint(endpoint, BuildConfig.DEBUG)
        if (valid == null) feedback = "Enter a valid HTTPS server origin, without a path, login, query or fragment."
        else scope.launch { repository.setTrackingEndpoint(valid); feedback = "Server saved. Review the sharing disclosure before enabling live SOS." }
    }) { Text("Save server address") }
    Text("Changing servers resets live sharing, media backup and WhatsApp consent. Pending transfers are stopped when retry work runs; uploaded media keeps its original deletion credentials.", style = MaterialTheme.typography.bodySmall)
    ExpandableSection("Optional browser alerts", SafeSymbol.SHARE) { DirectAlertsSetup(settings, repository) }
    }
    OutlinedButton(enabled = !settings.isArmed && !checking && settings.trackingEndpoint.isNotBlank(), onClick = {
        checking = true
        scope.launch {
            try { ServerSetupChecks.status.value = ServerSetupChecks.check(settings.trackingEndpoint) }
            finally { checking = false }
        }
    }) { Text(if (checking) "Checking server…" else "Check server connection") }
    Text(if (server.origin == settings.trackingEndpoint) server.message else "Check the saved server before enabling sharing.", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Live location during SOS", Modifier.weight(1f).padding(top = 12.dp))
        Switch(settings.liveTrackingEnabled, modifier = Modifier.semantics { contentDescription = "Live location during SOS" }, enabled = !settings.isArmed, onCheckedChange = {
            if (!it) scope.launch { repository.setLiveTrackingEnabled(false) }
            else if (!settings.sosLocationEnabled) feedback = "Enable Include SOS location above first."
            else if (TrackingPolicy.endpoint(settings.trackingEndpoint, BuildConfig.DEBUG) == null) feedback = "Save a tracking server address first."
            else if (server.origin != settings.trackingEndpoint || !server.tracking) feedback = "Check the saved server connection first."
            else consent = "live"
        })
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("SMS when I mark I'm safe", Modifier.weight(1f).padding(top = 12.dp))
        Switch(settings.safeSmsEnabled, modifier = Modifier.semantics { contentDescription = "SMS when I mark I'm safe" }, enabled = !settings.isArmed, onCheckedChange = {
            if (!it) scope.launch { repository.setSafeSmsEnabled(false) }
            else if (!settings.sosSmsEnabled) feedback = "Enable Automatic SOS SMS first."
            else consent = "safe"
        })
    }
    Text("Live links expire 2 hours after SOS starts. Stopping removes location from the server after reconnection; an offline stop can leave the last reported position available until closure or expiry. A link holder's acknowledgement confirms only that someone pressed the button.", style = MaterialTheme.typography.bodySmall)
    Text("Automatic SOS SMS includes the private link when enabled. You can also share it from Home. Treat the link as private; anyone with it can view the session.", style = MaterialTheme.typography.bodySmall)
    if (settings.isArmed) Text("Disarm before changing sharing options.")
    if (feedback.isNotBlank()) Text(feedback, style = MaterialTheme.typography.bodySmall)
    OutlinedButton(onClick = { TrackingRetryWorker.enqueue(context); feedback = "Pending remote closures will retry when internet is available." }) { Text("Retry pending sharing closures") }
    if (consent != null) {
        val live = consent == "live"
        AlertDialog(onDismissRequest = { consent = null }, title = { Text(if (live) "Share live SOS location?" else "Send an I'm safe SMS?") },
            text = { Text(if (live) "During SOS, SafeShake sends your location, accuracy and fix time repeatedly to ${settings.trackingEndpoint}. This continues with the screen locked while the armed service is running. The server operator and anyone holding the private link can access the latest position. No contacts are uploaded. A single latest fix and retry credentials are encrypted on your phone. Links expire after 2 hours. Offline closure may be delayed. Enable only for a server you trust." else "After you press I'm safe during an active SOS, SafeShake will send one check-in SMS to each trusted contact using your default SMS SIM. Carrier charges may apply. Disarming or cancelling a countdown does not send this check-in. Failed SMS attempts are not retried automatically.") },
            confirmButton = { TextButton(onClick = { consent = null; scope.launch { if (live) repository.setLiveTrackingEnabled(true) else repository.setSafeSmsEnabled(true) } }) { Text("Enable") } },
            dismissButton = { TextButton(onClick = { consent = null }) { Text("Cancel") } })
    }
}

@Composable
internal fun LiveTrackingStatusCard() {
    val status by TrackingRuntime.status.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var shareFeedback by remember { mutableStateOf("") }
    val pickWhatsApp = rememberWhatsAppAppPicker(onError = { shareFeedback = it }) { target ->
        shareFeedback = if (openExternal(context, WhatsAppAppSharing.text("SafeShake private SOS page (expires within 2 hours): ${status.link}", target = target)))
            "Choose a recipient and tap Send in ${target.label}." else "${target.label} could not open."
    }
    if (status.message.isNotBlank()) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Live sharing", style = MaterialTheme.typography.titleMedium)
                Text(status.message)
                if (status.acknowledgedAt > 0) Text("A link holder acknowledged at ${Instant.ofEpochMilli(status.acknowledgedAt)}. Contact them directly to confirm help.")
                if (status.link.isNotBlank()) {
                    OutlinedButton(onClick = { openExternal(context, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, status.link), "Share private SOS link")) }) { Text("Share private tracking link") }
                    OutlinedButton(onClick = pickWhatsApp) { IconLabel(SafeSymbol.MESSAGE, "Share link in WhatsApp") }
                    if (shareFeedback.isNotBlank()) Text(shareFeedback, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
