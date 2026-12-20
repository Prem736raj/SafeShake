package com.premraj.safeshake.ui

import android.content.Intent
import android.content.Context
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.PowerManager
import com.premraj.safeshake.emergency.SmsReadiness
import androidx.core.content.ContextCompat
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.LocationManager
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.location.LocationManagerCompat
import com.premraj.safeshake.BuildConfig
import com.premraj.safeshake.core.BatteryPolicy
import com.premraj.safeshake.core.BatteryStatus
import com.premraj.safeshake.core.PermissionCoordinator
import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.core.SafetyRuntime
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun rememberSafeScope(): CoroutineScope = rememberCoroutineScope {
    CoroutineExceptionHandler { _, _ -> SafetyRuntime.message.value = "The requested change could not be saved or completed. Check phone storage and try again." }
}

@Composable
internal fun RecentSosDataControls(repository: SettingsRepository) {
    val settings by repository.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val scope = rememberSafeScope()
    var confirming by remember { mutableStateOf(false) }
    TextButton(enabled = !settings.isArmed, onClick = { confirming = true }) { Text("Clear recent local SOS result") }
    if (confirming) AlertDialog(onDismissRequest = { confirming = false }, title = { Text("Clear the recent SOS result?") },
        text = { Text("Clears the saved SMS result and Maps link on this phone. It does not recall messages, delete audio or remove a guardian's copies. Pending remote closure and deletion requests remain available to retry.") },
        confirmButton = { TextButton(onClick = { confirming = false; scope.launch { repository.clearSosDeliveryStatus() } }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } })
}

@Composable
internal fun BatteryWarning() {
    val battery = liveBatteryStatus()
    if (BatteryPolicy.low(battery.percent, battery.charging) || battery.saver) {
        Text("${if (BatteryPolicy.low(battery.percent, battery.charging)) "Battery is low (${battery.percent}%). " else ""}${if (battery.saver) "Battery saver is on. " else ""}Charge your phone and test Safety Mode under these conditions.", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun PhoneChecks(settings: AppSettings) {
    val context = LocalContext.current
    refreshOnResume()
    val readiness by SafetyRuntime.readiness.collectAsStateWithLifecycle()
    val battery = liveBatteryStatus()
    var feedback by remember { mutableStateOf("") }
    val sensor = context.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
    val locationOn = LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Phone checks", style = MaterialTheme.typography.titleMedium)
            Text("Shake sensor: ${if (sensor) "available" else "unavailable â€” Safety Mode cannot arm"}")
            Text("Notifications: ${if (PermissionCoordinator.notificationsGranted(context)) "enabled" else "blocked â€” enable before arming"}")
            Text("Battery: ${battery.percent?.let { "$it%" } ?: "unknown"}${if (battery.charging) " â€¢ charging" else ""} â€¢ saver ${if (battery.saver) "on" else "off"}")
            Text("SOS location: ${if (readiness.locationPrepared) "prepared by the running service" else if (!settings.sosLocationEnabled) "off" else if (!PermissionCoordinator.locationGranted(context)) "permission missing" else if (!locationOn) "phone location switched off" else "not prepared â€” arm from the visible app"}")
            Text("SOS microphone: ${if (readiness.microphonePrepared) "prepared by the running service" else if (!settings.recordingEnabled) "off" else if (!PermissionCoordinator.microphoneGranted(context)) "permission missing" else "not prepared â€” arm from the visible app"}")
            Text("These checks show phone settings, not a guarantee of alert delivery. After permissions change, disarm and re-arm. Android may stop the process after revocation; force-stop or reboot requires opening the app and arming again.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                if (!openExternal(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))) feedback = "Notification settings could not open. Open SafeShake in your phone's Settings app."
            }) { Text("Phone notification settings") }
            OutlinedButton(onClick = {
                if (!openExternal(context, Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))) feedback = "Battery settings could not open. Use your phone's Settings app."
            }) { Text("Phone battery settings") }
            TextButton(onClick = { context.startActivity(Intent(context, com.premraj.safeshake.PrivacyPolicyActivity::class.java)) }) { Text("Read privacy policy") }
            Text("SafeShake ${BuildConfig.VERSION_NAME} â€¢ Android ${android.os.Build.VERSION.RELEASE}", style = MaterialTheme.typography.bodySmall)
            if (feedback.isNotBlank()) Text(feedback)
        }
    }
}

@Composable
private fun liveBatteryStatus(): BatteryStatus {
    val context = LocalContext.current
    var battery by remember { mutableStateOf(BatteryStatus.read(context)) }
    val resume = refreshOnResume()
    LaunchedEffect(resume) { battery = BatteryStatus.read(context) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) { battery = BatteryStatus.read(context) } }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply { addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return battery
}

internal fun phoneLocationEnabled(context: Context): Boolean =
    LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))

internal fun smsReadinessProblem(context: Context, settings: AppSettings, validContacts: Int): String? = when {
    !settings.sosSmsEnabled -> "Automatic SOS SMS is off"
    validContacts == 0 -> "No valid trusted contacts"
    else -> SmsReadiness.read(context).problem
}
