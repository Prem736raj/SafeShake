package com.premraj.safeshake.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.premraj.safeshake.core.PermissionCoordinator
import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.data.SettingsRepository
import kotlinx.coroutines.launch

@Composable
internal fun FirstRunSetup(settings: AppSettings, repository: SettingsRepository, onFinished: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberSafeScope()
    val resumed = refreshOnResume()
    var torch by rememberSaveable { mutableStateOf(if (settings.setupCompleted) settings.flashlightGestureEnabled else true) }
    var phone by rememberSaveable { mutableStateOf(if (settings.setupCompleted) settings.sosCallEnabled else true) }
    var sms by rememberSaveable { mutableStateOf(if (settings.setupCompleted) settings.sosSmsEnabled else true) }
    var gps by rememberSaveable { mutableStateOf(if (settings.setupCompleted) settings.sosLocationEnabled else true) }
    var quiet by rememberSaveable { mutableStateOf(if (settings.setupCompleted) settings.sosQuietEnabled else true) }
    var audio by rememberSaveable { mutableStateOf(settings.recordingEnabled) }
    var photo by rememberSaveable { mutableStateOf(settings.photoEnabled) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var requesting by rememberSaveable { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    suspend fun saveOptions() {
        repository.setFlashlightGestureEnabled(torch)
        repository.setSosCallEnabled(phone)
        repository.setSosSmsEnabled(sms)
        repository.setSosLocationEnabled(gps)
        repository.setSosQuietEnabled(quiet)
        if (quiet) { repository.setSosSirenEnabled(false); repository.setSosStrobeEnabled(false) }
        repository.setRecordingEnabled(audio)
        repository.setPhotoEnabled(photo)
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        requesting = false
        scope.launch { saveOptions() }
        feedback = "Choices saved. Actions need their Android access and a default SIM before they can work."
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
        .verticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SafeIcon(SafeSymbol.SHIELD, modifier = Modifier.size(52.dp), tint = MaterialTheme.colorScheme.primary)
        Text("Safety setup", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text("Choose once. Use gestures hands-free.", style = MaterialTheme.typography.titleMedium)
        Text("2 shakes: light • 5 shakes: SOS after 5 seconds")
        SetupOption(SafeSymbol.FLASHLIGHT, "Flashlight", "2 shakes while armed • Camera access", torch, PermissionCoordinator.cameraGranted(context)) { torch = it }
        SetupOption(SafeSymbol.PHONE, "Automatic call", "Call your primary trusted contact", phone, PermissionCoordinator.callGranted(context)) { phone = it }
        SetupOption(SafeSymbol.MESSAGE, "Automatic SMS", "Alert all saved contacts • carrier charges", sms, PermissionCoordinator.smsGranted(context)) { sms = it }
        SetupOption(SafeSymbol.LOCATION, "GPS in SOS", "Coordinates, time, accuracy and map", gps, PermissionCoordinator.locationGranted(context)) { gps = it }
        SetupOption(SafeSymbol.QUIET, "Quiet emergency", "Mute supported sounds; restore after SOS", quiet, PermissionCoordinator.quietAccessGranted(context)) { quiet = it }
        ExpandableSection("Optional audio", SafeSymbol.AUDIO, settings.recordingEnabled) {
            SetupOption(SafeSymbol.AUDIO, "Record during SOS", "Microphone • encrypted on this phone", audio, PermissionCoordinator.microphoneGranted(context)) { audio = it }
        }
        ExpandableSection("Optional GPS camera", SafeSymbol.CAMERA, settings.photoEnabled) {
            SetupOption(SafeSymbol.CAMERA, "Photo during SOS", "One rear photo with real GPS details", photo, PermissionCoordinator.cameraGranted(context)) { photo = it }
            Text("Camera starts only after a real SOS countdown. Arm while the app is visible to prepare locked-screen camera access. No photo in gesture practice. Sharing is a separate opt-in in Settings.", style = MaterialTheme.typography.bodySmall)
        }
        if (sms) {
            Text("SMS can send an initial alert and one GPS update; multipart SMS and carrier charges may apply.", style = MaterialTheme.typography.bodySmall)
            if (!PermissionCoordinator.smsGranted(context)) Text("Allow SMS access using the button below. Your selected action stays marked as needing access until granted.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { openExternal(context, Intent(Settings.ACTION_WIRELESS_SETTINGS)) }) { Text("Choose default SMS / calling SIM") }
        }
        Text("Allow these now so SOS won't ask later. Calls and SMS need default SIMs. Location is requested during SOS or a preview.", style = MaterialTheme.typography.bodySmall)
        if (settings.isArmed) Text("Disarm before changing setup.", color = MaterialTheme.colorScheme.error)
        Button(enabled = !settings.isArmed && !saving && !requesting, modifier = Modifier.fillMaxWidth(), onClick = {
            requested = true
            val needed = buildList {
                if (PermissionCoordinator.notificationPermissionRequired() && !PermissionCoordinator.notificationRuntimeGranted(context)) add(Manifest.permission.POST_NOTIFICATIONS)
                if ((torch || photo) && !PermissionCoordinator.cameraGranted(context)) add(Manifest.permission.CAMERA)
                if (phone && !PermissionCoordinator.callGranted(context)) add(Manifest.permission.CALL_PHONE)
                if (sms && !PermissionCoordinator.smsGranted(context)) add(Manifest.permission.SEND_SMS)
                if (gps && !PermissionCoordinator.locationGranted(context)) { add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION) }
                if (audio && !PermissionCoordinator.microphoneGranted(context)) add(Manifest.permission.RECORD_AUDIO)
            }
            if (needed.isEmpty()) { scope.launch { saveOptions() }; feedback = "Permissions ready. Review quiet access, then save." }
            else {
                requesting = true
                permissions.launch(needed.toTypedArray())
            }
        }) { IconLabel(SafeSymbol.CHECK, "Allow selected permissions") }
        if (quiet && !PermissionCoordinator.quietAccessGranted(context)) {
            OutlinedButton(enabled = !settings.isArmed, modifier = Modifier.fillMaxWidth(), onClick = {
                if (!openExternal(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))) feedback = "Allow SafeShake in your phone's Do Not Disturb access settings."
            }) { IconLabel(SafeSymbol.QUIET, "Allow quiet access") }
            Text("Select SafeShake in Android settings, allow Do Not Disturb access, then return here. Protected sounds may remain audible.", style = MaterialTheme.typography.bodySmall)
        }
        if (requested || !PermissionCoordinator.notificationsGranted(context)) {
            TextButton(onClick = { openExternal(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }) { Text("Review Android permissions") }
        }
        Text(if (PermissionCoordinator.notificationsGranted(context)) "Notifications ready" else "Allow notifications before arming", color = if (PermissionCoordinator.notificationsGranted(context)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        if (resumed >= 0 && feedback.isNotBlank()) Text(feedback, style = MaterialTheme.typography.bodySmall)
        Button(enabled = !settings.isArmed && !saving && !requesting, modifier = Modifier.fillMaxWidth(), onClick = {
            saving = true
            scope.launch { try { saveOptions(); repository.setSetupCompleted(true); onFinished() } finally { saving = false } }
        }) { Text(if (saving) "Saving…" else "Save setup") }
        Text("Live sharing needs a server. Choose a Cloud or linked WhatsApp sender in Settings.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SetupOption(symbol: SafeSymbol, title: String, detail: String, selected: Boolean, allowed: Boolean, onChange: (Boolean) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SafeIcon(symbol, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(detail, style = MaterialTheme.typography.bodySmall)
                if (selected) Text(if (allowed) "Allowed" else "Needs access", style = MaterialTheme.typography.labelSmall, color = if (allowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
            Switch(selected, onChange, modifier = Modifier.semantics { contentDescription = title })
        }
    }
}
