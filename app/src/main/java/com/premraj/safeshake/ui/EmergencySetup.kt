package com.premraj.safeshake.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.premraj.safeshake.core.EmergencyCallController
import com.premraj.safeshake.core.EmergencyLocationManager
import com.premraj.safeshake.core.PermissionCoordinator
import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.emergency.EmergencyMessage
import com.premraj.safeshake.emergency.SmsReadiness
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun EmergencySetup(settings: AppSettings, repository: SettingsRepository) {
    val context = LocalContext.current
    val scope = rememberSafeScope()
    refreshOnResume()
    var preview by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    listOf(Triple(SafeSymbol.PHONE, "Automatic call", settings.sosCallEnabled && PermissionCoordinator.callGranted(context)),
        Triple(SafeSymbol.MESSAGE, "Automatic SOS SMS", settings.sosSmsEnabled && SmsReadiness.read(context).problem == null),
        Triple(SafeSymbol.LOCATION, "Include SOS location", settings.sosLocationEnabled && PermissionCoordinator.locationGranted(context) && phoneLocationEnabled(context)),
        Triple(SafeSymbol.QUIET, "Quiet emergency", settings.sosQuietEnabled && PermissionCoordinator.quietAccessGranted(context))).forEach { (icon, title, ready) ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            SafeIcon(icon); Text(title, Modifier.weight(1f)); Text(if (ready) "On" else "Off")
        }
    }
    OutlinedButton(enabled = PermissionCoordinator.locationGranted(context) && !busy, onClick = {
        scope.launch {
            busy = true
            try { preview = EmergencyMessage.build(EmergencyLocationManager(context).getBestLocation()) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { preview = "Location unavailable. Check phone location settings." }
            finally { busy = false }
        }
    }) { IconLabel(SafeSymbol.LOCATION, if (busy) "Finding location…" else "Preview GPS message") }
    if (preview.isNotBlank()) Text(preview, style = MaterialTheme.typography.bodySmall)
    ExpandableSection("How emergency alerts work") {
        Text("Five full back-and-forth shakes and the 5-second countdown request the primary call and send SMS to all saved contacts when enabled. The first alert does not wait for GPS; one useful GPS/link update may follow. Carrier and multipart charges may apply. Grant access in Setup first. A default SIM, signal and carrier service are required; delivery is not guaranteed.")
        Text("GPS messages include coordinates, accuracy, fix time and a map link. Live updates need a configured server. Personal WhatsApp sharing needs manual Send. Automatic WhatsApp requires a configured Cloud or linked sender and recipient consent.")
        Text("Quiet mode suppresses SafeShake's siren and strobe, requests Do Not Disturb and lowers supported volumes. Protected sounds or call audio may remain audible. Ending SOS restores volumes unless you changed them yourself.")
    }
}

@Composable
internal fun refreshOnResume(): Int {
    var version by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) version++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return version
}

internal fun openExternal(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent)
    true
} catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }

internal fun directCallContact(context: Context, phone: String): Boolean = EmergencyCallController(context).call(phone).requested
internal fun dialContact(context: Context, phone: String): Boolean = directCallContact(context, phone)
