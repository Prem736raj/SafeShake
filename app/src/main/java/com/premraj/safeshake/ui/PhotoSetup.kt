package com.premraj.safeshake.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.premraj.safeshake.core.PermissionCoordinator
import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.data.ContactRepository
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.sharing.GatewayCredentialStore
import com.premraj.safeshake.sharing.GatewayPolicy
import com.premraj.safeshake.sharing.WhatsAppGateway
import com.premraj.safeshake.sharing.WhatsAppSenderStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PhotoSetup(settings: AppSettings, repository: SettingsRepository) {
    val context = LocalContext.current
    val scope = rememberSafeScope()
    val server by ServerSetupChecks.status.collectAsStateWithLifecycle()
    var consent by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SafeIcon(SafeSymbol.CAMERA); Text("GPS photo during SOS", Modifier.weight(1f))
        Switch(settings.photoEnabled, { enabled ->
            if (!enabled) scope.launch { repository.setPhotoEnabled(false) }
            else if (!PermissionCoordinator.cameraGranted(context)) feedback = "Allow Camera in Safety setup first."
            else consent = "capture"
        }, enabled = !settings.isArmed, modifier = Modifier.semantics { contentDescription = "GPS photo during SOS" })
    }
    Text("One rear-camera photo after countdown, with actual GPS/time details. Arm while the app is open to prepare locked-screen access.", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SafeIcon(SafeSymbol.SHARE); Text("Share photo on SOS link", Modifier.weight(1f))
        Switch(settings.photoBackupEnabled, { enabled ->
            if (!enabled) scope.launch { repository.setPhotoBackupEnabled(false) }
            else if (!settings.photoEnabled || !settings.liveTrackingEnabled || !settings.sosLocationEnabled) feedback = "Enable GPS photo, SOS location and live sharing first."
            else if (server.origin != settings.trackingEndpoint || !server.photo) feedback = "Check the server connection; the photo migration and storage must be ready."
            else consent = "backup"
        }, enabled = !settings.isArmed, modifier = Modifier.semantics { contentDescription = "Share photo on SOS link" })
    }
    Text("Automatic WhatsApp images also need this sharing opt-in and a configured WhatsApp gateway. A private link can be sent by SMS. Pending uploads retry only during this active SOS, until link expiry.", style = MaterialTheme.typography.bodySmall)
    if (feedback.isNotBlank()) Text(feedback, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    if (consent != null) AlertDialog(onDismissRequest = { consent = null },
        title = { Text(if (consent == "capture") "Enable SOS camera?" else "Share emergency photos?") },
        text = { Text(if (consent == "capture") "After a real SOS countdown, SafeShake requests one rear photo. Android camera/privacy controls remain active. GPS, fix age, accuracy, date/time and available address/altitude are stamped into the image. No photo during idle monitoring or rehearsal. Photos are encrypted locally and cleaned after 7 days when the app or work runs. The camera may be blocked by the phone or another app."
            else "The completed GPS photo is uploaded to ${settings.trackingEndpoint}. The server operator and anyone holding the SOS link can view it until the original two-hour expiry, including after I'm safe. If WhatsApp is separately enabled, Meta and opted-in recipients receive the image. Offline uploads/deletions may be delayed; downloaded or received copies cannot be recalled.") },
        confirmButton = { TextButton(onClick = { val capture = consent == "capture"; consent = null; scope.launch { if (capture) repository.setPhotoEnabled(true) else repository.setPhotoBackupEnabled(true) } }) { Text("Enable") } },
        dismissButton = { TextButton(onClick = { consent = null }) { Text("Cancel") } })
}

@Composable
internal fun WhatsAppSetup(settings: AppSettings, repository: SettingsRepository) {
    val context = LocalContext.current
    val scope = rememberSafeScope()
    val server by ServerSetupChecks.status.collectAsStateWithLifecycle()
    val contacts by remember { ContactRepository(context) }.contacts.collectAsStateWithLifecycle(initialValue = emptyList())
    val eligible = contacts.count { it.whatsappEligible }
    var key by remember(settings.trackingEndpoint) { mutableStateOf("") }
    var keyReady by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var consent by remember { mutableStateOf(false) }
    var sender by remember(settings.trackingEndpoint) { mutableStateOf<WhatsAppSenderStatus?>(null) }
    var checking by remember { mutableStateOf(false) }
    LaunchedEffect(settings.trackingEndpoint) {
        keyReady = withContext(Dispatchers.IO) { runCatching { GatewayCredentialStore(context).read(settings.trackingEndpoint) != null }.getOrDefault(false) }
    }
    Text("During SOS, GPS and the opted-in photo send automatically to agreed saved numbers. No unlock or Send tap is needed after setup. Use a configured Cloud API sender, or an experimental linked-account relay.", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SafeIcon(SafeSymbol.MESSAGE); Text("Automatic WhatsApp alerts", Modifier.weight(1f))
        Switch(settings.whatsappEnabled, { enabled ->
            if (!enabled) scope.launch { repository.setWhatsappEnabled(false) }
            else if (eligible == 0) feedback = "In Contacts, enable alerts for an agreed number with a country code."
            else if (!settings.liveTrackingEnabled || !settings.sosLocationEnabled) feedback = "Enable live sharing and SOS location first."
            else if (!keyReady || server.origin != settings.trackingEndpoint || !server.whatsapp) feedback = "Configure a sending server, save its gateway key, and check the connection first."
            else if (sender?.ready != true || sender?.transport != server.whatsappTransport) feedback = "Check the sender connection first. A linked relay must be connected."
            else consent = true
        }, enabled = !settings.isArmed, modifier = Modifier.semantics { contentDescription = "Automatic WhatsApp alerts" })
    }
    Text(if (eligible == 0) "No contacts opted in. Choose a recipient under Contacts." else "$eligible opted in • Check the server allowlist", style = MaterialTheme.typography.bodySmall)
    ExpandableSection("Sender account & gateway setup", SafeSymbol.SETTINGS) {
        Text("Cloud API uses a Business sender/templates. Linked relay uses a WhatsApp account linked once by its owner on an always-on server; no Business account is needed. That relay is unofficial, can break or cause account restrictions, and is experimental. Both require agreed contacts on a fixed server allowlist. Credentials stay off the APK.", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(value = key, onValueChange = { key = it }, singleLine = true, enabled = !settings.isArmed,
            visualTransformation = PasswordVisualTransformation(), label = { Text("Notification gateway access key") }, modifier = Modifier.fillMaxWidth())
        OutlinedButton(enabled = !settings.isArmed && GatewayPolicy.validKey(key.trim()) && settings.trackingEndpoint.isNotBlank(), onClick = {
            scope.launch {
                withContext(Dispatchers.IO) { GatewayCredentialStore(context).save(settings.trackingEndpoint, key.trim()) }
                repository.setWhatsappEnabled(false); key = ""; keyReady = true; sender = null; feedback = "Key saved. Check the sender connection and enable WhatsApp."
            }
        }) { Text("Save access key") }
        OutlinedButton(enabled = !settings.isArmed && !checking && keyReady && settings.trackingEndpoint.isNotBlank(), onClick = {
            checking = true; sender = null
            scope.launch {
                try {
                    ServerSetupChecks.status.value = ServerSetupChecks.check(settings.trackingEndpoint)
                    val checked = WhatsAppGateway(context).senderStatus(settings.trackingEndpoint)
                    sender = checked
                    if (settings.whatsappEnabled && settings.whatsappTransport != checked.transport) repository.setWhatsappEnabled(false)
                    feedback = if (checked.ready) {
                        if (checked.transport == "linked_device") "Experimental linked account connected. Real recipient delivery still needs an agreed test."
                        else "Cloud sender configured. Credentials/templates and recipient delivery need an agreed test."
                    } else if (checked.state == "gateway_update_required") "Update your SafeShake server and check the sender again."
                    else "Sender unavailable. Check the server and sender account."
                } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { feedback = "Sender unavailable. Check HTTPS, gateway key, relay/account connection and server configuration." }
                finally { checking = false }
            }
        }) { Text(if (checking) "Checking sender…" else "Check sender connection") }
        Text(if (keyReady) "Installation key saved for this server" else "Installation key not configured", style = MaterialTheme.typography.bodySmall)
        Text(if (server.origin == settings.trackingEndpoint) server.message else "Check this server before enabling WhatsApp.", style = MaterialTheme.typography.bodySmall)
    }
    if (feedback.isNotBlank()) Text(feedback, style = MaterialTheme.typography.bodySmall)
    if (consent && eligible > 0 && !settings.isArmed) AlertDialog(onDismissRequest = { consent = false }, title = { Text("Enable automatic WhatsApp SOS?") },
        text = { Text(if (sender?.transport == "linked_device") "Use the owner's previously linked WhatsApp account through the experimental relay. During SOS it submits GPS/private links and separately opted-in photos to agreed saved numbers without opening the mobile app. The relay operator/browser session can access messages and account data. This unofficial integration can break or lead to account restrictions; keep independent call/SMS routes. Already submitted content cannot be recalled."
            else "During SOS, selected numbers, location/private link and opted-in photo pass through your server to the configured Business Platform sender, without mobile Send/unlock steps. Recipients must agree and be allowlisted. Fees may apply. Sender acceptance is not confirmed delivery; external received copies cannot be recalled.") },
        confirmButton = { TextButton(onClick = { val transport = sender?.transport ?: return@TextButton; consent = false; scope.launch { repository.setWhatsappEnabled(true, transport) } }) { Text("Enable") } },
        dismissButton = { TextButton(onClick = { consent = false }) { Text("Cancel") } })
}
