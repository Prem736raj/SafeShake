package com.premraj.safeshake.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.premraj.safeshake.core.EmergencyLocationManager
import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.data.ContactRepository
import com.premraj.safeshake.emergency.EmergencyAlertDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SetupSmsTest(settings: AppSettings) {
    val context = LocalContext.current
    refreshOnResume()
    val contacts by remember { ContactRepository(context) }.contacts.collectAsStateWithLifecycle(initialValue = emptyList())
    val primary = contacts.firstOrNull { it.phoneValid }
    val problem = smsReadinessProblem(context, settings, contacts.count { it.phoneValid })
    val scope = rememberSafeScope()
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    ExpandableSection("Check real SMS sending", SafeSymbol.MESSAGE) {
        Text(problem ?: "SMS prerequisites ready. Test with a consenting trusted contact.", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(enabled = !settings.isArmed, onClick = { openExternal(context, Intent(Settings.ACTION_WIRELESS_SETTINGS)) }) { Text("Choose default SMS SIM") }
        OutlinedButton(enabled = !settings.isArmed && !busy && problem == null && primary != null, onClick = { confirm = true }) { Text(if (busy) "Waiting for phone result…" else "Send a real test SMS") }
        if (result.isNotBlank()) Text(result, style = MaterialTheme.typography.bodySmall)
    }
    if (confirm && primary != null) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Send a real test SMS?") },
        text = { Text("Sends a setup test to ${primary.name} (${primary.phone}). It may include a recent map link if SOS location is enabled. Carrier/multipart charges may apply. This is separate from safe gesture rehearsal.") },
        confirmButton = { TextButton(onClick = {
            confirm = false; busy = true
            scope.launch {
                try {
                    val location = if (settings.sosLocationEnabled) EmergencyLocationManager(context).getRecentLocation() else null
                    result = EmergencyAlertDispatcher(context).sendSmsAlerts(listOf(primary),
                        "SafeShake setup test. This is not an emergency." + (location?.let { " ${it.description()}: ${it.mapsLink()}" } ?: "")).summary()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { result = "Test SMS could not be requested. Check phone SMS access, SIM and carrier balance." }
                finally { busy = false }
            }
        }) { Text("Send SMS") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}
