package com.premraj.safeshake.ui

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.data.TrustedContact
import com.premraj.safeshake.data.ContactRepository
import com.premraj.safeshake.sharing.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.Instant

private data class PairingStatus(val origin: String = "", val contacts: List<DirectContact> = emptyList())
private object Pairings { val status = MutableStateFlow(PairingStatus()) }

@Composable
internal fun DirectAlertsSetup(settings: AppSettings, repository: SettingsRepository) {
    val context = LocalContext.current
    val scope = rememberSafeScope()
    val server by ServerSetupChecks.status.collectAsStateWithLifecycle()
    val pairings by Pairings.status.collectAsStateWithLifecycle()
    val savedContacts by remember { ContactRepository(context) }.contacts.collectAsStateWithLifecycle(initialValue = emptyList())
    val savedIds = savedContacts.map { it.id }.toSet()
    var checking by remember { mutableStateOf(false) }
    var consent by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    val paired = if (pairings.origin == settings.trackingEndpoint) pairings.contacts.count { it.id in savedIds && it.status == "paired" && !it.revocationPending } else 0
    Text("Automatic SOS alerts without a WhatsApp Business account. Contacts open an invite once and allow browser notifications.", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("SafeShake Direct", Modifier.weight(1f))
        Switch(settings.directAlertsEnabled, { enabled ->
            if (!enabled) scope.launch { repository.setDirectAlertsEnabled(false) }
            else if (!settings.liveTrackingEnabled || !settings.sosLocationEnabled) feedback = "Enable SOS location and live sharing first."
            else if (server.origin != settings.trackingEndpoint || !server.direct) feedback = "Check the server connection. Direct needs migration 0007 and Web Push configuration."
            else if (paired == 0) feedback = "Invite a contact under Contacts, then check paired contacts here."
            else consent = true
        }, enabled = !settings.isArmed)
    }
    OutlinedButton(enabled = !checking && !settings.isArmed && settings.trackingEndpoint.isNotBlank(), onClick = {
        checking = true
        scope.launch {
            try {
                ServerSetupChecks.status.value = ServerSetupChecks.check(settings.trackingEndpoint)
                if (ServerSetupChecks.status.value.direct) {
                    val contacts = SafeShakeDirectApi(context).contacts(settings.trackingEndpoint)
                    Pairings.status.value = PairingStatus(settings.trackingEndpoint, contacts)
                    feedback = "${contacts.count { it.id in savedIds && it.status == "paired" && !it.revocationPending }} saved contacts paired. Invitations are shared from Contacts."
                } else feedback = "Direct is not configured on this server yet."
            } finally { checking = false }
        }
    }) { IconLabel(SafeSymbol.REFRESH, if (checking) "Checking…" else "Check paired contacts") }
    Text("$paired paired • Review every contact before arming", style = MaterialTheme.typography.bodySmall)
    if (feedback.isNotBlank()) Text(feedback, style = MaterialTheme.typography.bodySmall)
    ExpandableSection("How Direct works", SafeSymbol.HELP) {
        Text("The owner deploys the included HTTPS server with Web Push keys. Each invited contact agrees in their browser. During SOS a notification opens the private live-location page; a photo-ready alert follows an opted-in upload. Notifications use the browser's push provider and may be delayed or blocked by network, browser, OS or permission settings. Provider acceptance is not recipient receipt. Contacts can unsubscribe. No location or image is put into the lock-screen preview.", style = MaterialTheme.typography.bodySmall)
    }
    if (consent) AlertDialog(onDismissRequest = { consent = false }, title = { Text("Enable automatic Direct alerts?") },
        text = { Text("Your server will notify paired contacts during SOS with access to the existing private GPS/photo page. That page is available to link holders until the original two-hour expiry. Photo capture/upload keep their separate opt-ins. An encrypted sender key and recipient IDs are stored on this phone; the server holds browser subscriptions. Already submitted notifications or opened/downloaded copies cannot be recalled.") },
        confirmButton = { TextButton(onClick = { consent = false; scope.launch { repository.setDirectAlertsEnabled(true) } }) { Text("Enable") } },
        dismissButton = { TextButton(onClick = { consent = false }) { Text("Cancel") } })
}

@Composable
internal fun DirectContactPairing(contact: TrustedContact, settings: AppSettings) {
    val context = LocalContext.current
    val scope = rememberSafeScope()
    val pairings by Pairings.status.collectAsStateWithLifecycle()
    val pairing = if (pairings.origin == settings.trackingEndpoint) pairings.contacts.firstOrNull { it.id == contact.id } else null
    var expanded by remember(contact.id) { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var invite by remember { mutableStateOf<DirectInvite?>(null) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
        TextButton(enabled = !settings.isArmed, onClick = { expanded = !expanded }) {
            IconLabel(SafeSymbol.SHARE, "Direct alerts · " + when { pairing?.revocationPending == true -> "Stopping…"; pairing?.status == "paired" -> "Paired"; else -> "Invite" })
        }
        if (expanded) {
            Text("${contact.name} opens an invite and allows browser notifications. No Business account needed.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !busy && !settings.isArmed && settings.trackingEndpoint.isNotBlank(), onClick = { confirming = true }) { Text("Invite") }
                TextButton(enabled = !busy && !settings.isArmed && settings.trackingEndpoint.isNotBlank(), onClick = {
                    busy = true
                    scope.launch {
                        try {
                            Pairings.status.value = PairingStatus(settings.trackingEndpoint, SafeShakeDirectApi(context).contacts(settings.trackingEndpoint))
                            feedback = "Pairing status refreshed."
                        } finally { busy = false }
                    }
                }) { Text("Check") }
                TextButton(enabled = !busy && pairing != null, onClick = {
                    busy = true
                    scope.launch {
                        try {
                            SafeShakeDirectApi(context).queueRevoke(settings.trackingEndpoint, contact.id)
                            DirectRevocationWorker.enqueue(context)
                            Pairings.status.value = Pairings.status.value.copy(contacts = Pairings.status.value.contacts.map {
                                if (it.id == contact.id) it.copy(revocationPending = true) else it
                            })
                            feedback = "Stopping alerts. Remote revocation retries when the server is reachable."
                        } finally { busy = false }
                    }
                }) { Text("Stop") }
            }
            if (settings.trackingEndpoint.isBlank()) Text("Configure your live-sharing server in Settings first.", style = MaterialTheme.typography.bodySmall)
            if (feedback.isNotBlank()) Text(feedback, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (confirming) AlertDialog(onDismissRequest = { confirming = false }, title = { Text("Invite ${contact.name}?") },
        text = { Text("Share this private, single-use invitation only with this contact after they agree. Anyone who claims it can receive future SOS links until pairing is revoked. Verify the person before sharing.") },
        confirmButton = { TextButton(onClick = {
            confirming = false; busy = true
            scope.launch {
                try { invite = SafeShakeDirectApi(context).invite(settings.trackingEndpoint, contact.id) }
                finally { busy = false }
            }
        }) { Text("Create invite") } }, dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } })
    invite?.let { value ->
        val pickApp = rememberWhatsAppAppPicker({ feedback = it }) { target ->
            if (!openExternal(context, WhatsAppAppSharing.text("Join my SafeShake SOS alerts if you agree: ${value.inviteUrl}", contact.phone, target)))
                feedback = "WhatsApp could not open."
        }
        AlertDialog(onDismissRequest = { invite = null }, title = { Text("Share private invite") },
        text = { Text("For ${contact.name} only. Expires ${Instant.ofEpochMilli(value.expiresAt)}. They must open the link and enable notifications. Sharing it does not confirm pairing.") },
        confirmButton = { Column {
            TextButton(onClick = {
                val intent = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "Join my SafeShake SOS alerts if you agree to receive my location/photos during an emergency: ${value.inviteUrl}"), "Share SafeShake invite")
                if (!openExternal(context, intent)) feedback = "No sharing app is available."
            }) { IconLabel(SafeSymbol.SHARE, "Share invite") }
            TextButton(enabled = WhatsAppAppSharing.availableTargets(context).isNotEmpty() &&
                WhatsAppSharePolicy.recipientDigits(contact.phone) != null, onClick = pickApp) { IconLabel(SafeSymbol.MESSAGE, "Invite in WhatsApp") }
        } }, dismissButton = { TextButton(onClick = { invite = null }) { Text("Done") } }) }
}
