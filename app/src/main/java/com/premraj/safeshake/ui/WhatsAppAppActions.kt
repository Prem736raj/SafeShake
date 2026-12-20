package com.premraj.safeshake.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.premraj.safeshake.core.EmergencyLocationManager
import com.premraj.safeshake.core.PermissionCoordinator
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.data.TrustedContact
import com.premraj.safeshake.emergency.SosState
import com.premraj.safeshake.sharing.WhatsAppAppSharing
import com.premraj.safeshake.sharing.WhatsAppSharePolicy
import com.premraj.safeshake.tracking.TrackingStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun WhatsAppContactButton(contact: TrustedContact) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberSafeScope()
    var choices by remember(contact.id) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var target by remember { mutableStateOf(WhatsAppAppSharing.Target.REGULAR) }
    val pickApp = rememberWhatsAppAppPicker(onError = { feedback = it }) { selected -> target = selected; choices = true }
    Column {
        TextButton(enabled = contact.phoneValid && !busy, onClick = {
            if (WhatsAppSharePolicy.recipientDigits(contact.phone) == null) feedback = "Add the full international number with country code for WhatsApp."
            else { feedback = ""; pickApp() }
        }) { IconLabel(SafeSymbol.MESSAGE, if (busy) "Getting GPS…" else "WhatsApp") }
        if (feedback.isNotBlank()) Text(feedback, style = MaterialTheme.typography.bodySmall)
    }
    if (choices) AlertDialog(onDismissRequest = { choices = false }, title = { Text("${target.label} · ${contact.name}") },
        text = { Text("Review the chat or location in WhatsApp, then tap Send.") },
        confirmButton = { Column {
            TextButton(onClick = {
                choices = false
                if (!openExternal(context, WhatsAppAppSharing.text("", contact.phone, target))) feedback = "${target.label} could not open this chat."
            }) { IconLabel(SafeSymbol.MESSAGE, "Open chat") }
            TextButton(onClick = {
                choices = false
                if (!PermissionCoordinator.locationGranted(context)) feedback = "Allow Location in Safety setup before sharing GPS."
                else {
                    busy = true
                    scope.launch {
                        try {
                            val location = EmergencyLocationManager(context).getBestLocation()
                            if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                            val text = WhatsAppSharePolicy.locationMessage(location)
                            if (!openExternal(context, WhatsAppAppSharing.text(text, contact.phone, target))) feedback = "${target.label} could not open."
                        } finally { busy = false }
                    }
                }
            }) { IconLabel(SafeSymbol.LOCATION, "Share my location") }
        } },
        dismissButton = { TextButton(onClick = { choices = false }) { Text("Cancel") } })
}

@Composable
internal fun WhatsAppSosButton() {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberSafeScope()
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    val pickApp = rememberWhatsAppAppPicker(onError = { feedback = it }) { target ->
        busy = true
        scope.launch {
            try {
                val settings = SettingsRepository(context).settings.first()
                if (settings.sosState != SosState.ACTIVE) { feedback = "SOS has ended. Share a saved photo or use a contact's WhatsApp button."; return@launch }
                val session = withContext(Dispatchers.IO) {
                    TrackingStore(context).sessions().lastOrNull { it.state == "active" && it.endpoint == settings.trackingEndpoint }
                }
                val fix = session?.point ?: if (settings.sosLocationEnabled) EmergencyLocationManager(context).getRecentLocation() else null
                if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
                val current = SettingsRepository(context).settings.first()
                if (current.sosState != SosState.ACTIVE) { feedback = "SOS has ended."; return@launch }
                val text = WhatsAppSharePolicy.locationMessage(fix, emergency = true, liveLink = session?.viewLink)
                if (openExternal(context, WhatsAppAppSharing.text(text, target = target))) feedback = "Choose a contact and tap Send in ${target.label}."
                else feedback = "${target.label} could not open."
            } finally { busy = false }
        }
    }
    Column {
        OutlinedButton(enabled = !busy, onClick = pickApp) { IconLabel(SafeSymbol.MESSAGE, "Share SOS in WhatsApp") }
        if (feedback.isNotBlank()) Text(feedback, style = MaterialTheme.typography.bodySmall)
    }
}
