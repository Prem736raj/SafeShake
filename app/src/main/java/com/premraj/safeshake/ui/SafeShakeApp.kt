package com.premraj.safeshake.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import android.provider.ContactsContract
import android.hardware.Sensor
import android.hardware.SensorManager
import com.premraj.safeshake.core.SafetyRuntime
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.premraj.safeshake.core.FlashlightController
import com.premraj.safeshake.core.EmergencyCallController
import com.premraj.safeshake.core.PermissionCoordinator
import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.data.AddContactResult
import com.premraj.safeshake.data.ContactRepository
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.data.TrustedContact
import com.premraj.safeshake.emergency.SosState
import com.premraj.safeshake.feature.test.TestGestureSession
import com.premraj.safeshake.sensor.GestureAction
import com.premraj.safeshake.sensor.GestureBurstInterpreter
import com.premraj.safeshake.sensor.Sensitivity
import com.premraj.safeshake.service.SafetyMonitoringService
import kotlinx.coroutines.launch
import java.util.Locale

private enum class AppTab(val label: String) {
    HOME("Home"),
    CONTACTS("Contacts"),
    TEST("Test"),
    AUDIO("Saved"),
    SETTINGS("Settings"),
}

@Composable
fun SafeShakeApp() {
    val context = LocalContext.current
    val repository = remember { SettingsRepository(context) }
    val contactRepository = remember { ContactRepository(context) }
    val settingsSnapshot by repository.settings.collectAsStateWithLifecycle<AppSettings?>(initialValue = null)
    val settings = settingsSnapshot ?: AppSettings()
    val settingsLoaded = settingsSnapshot != null
    val lightOnly by SafetyRuntime.lightOnly.collectAsStateWithLifecycle()
    val contacts by contactRepository.contacts.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberSafeScope()
    var selectedTab by rememberSaveable { mutableStateOf(AppTab.HOME) }
    var pendingArm by rememberSaveable { mutableStateOf(false) }
    var notificationRequestInFlight by rememberSaveable { mutableStateOf(false) }
    var armError by remember { mutableStateOf("") }
    var showSetup by rememberSaveable { mutableStateOf(false) }
    val resumeVersion = refreshOnResume()
    val tabState = rememberSaveableStateHolder()

    fun arm() {
        if (!settingsLoaded) { pendingArm = true; armError = "Loading your saved safety options…"; return }
        pendingArm = false
        try {
            startSafetyMode(context, settings.sosLocationEnabled, settings.recordingEnabled, settings.photoEnabled || settings.flashlightGestureEnabled, settings.extendMonitoring)
            armError = ""
        } catch (_: RuntimeException) {
            armError = "Safety Mode could not start. Check permissions and try arming again."
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationRequestInFlight = false
        if (pendingArm) {
            if (granted && PermissionCoordinator.notificationsGranted(context)) arm()
            else { pendingArm = false; armError = "Notifications are required for Safety Mode. Enable SafeShake and its notification channels in phone settings." }
        }
    }

    fun requestArm() {
        if (!settingsLoaded) { pendingArm = true; armError = "Loading your saved safety options…"; return }
        if (PermissionCoordinator.notificationsGranted(context)) {
            arm()
        } else if (!PermissionCoordinator.notificationRuntimeGranted(context)) {
            pendingArm = true
            if (!notificationRequestInFlight) {
                notificationRequestInFlight = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            armError = "Enable SafeShake notifications and both notification channels in phone settings, then arm again."
        }
    }

    LaunchedEffect(settingsLoaded, pendingArm, notificationRequestInFlight) {
        if (settingsLoaded && pendingArm && !notificationRequestInFlight) requestArm()
    }

    if (!settingsLoaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (!settings.isArmed && settings.sosState == SosState.IDLE && (!settings.setupCompleted || showSetup)) {
        FirstRunSetup(settings, repository, onFinished = { showSetup = false })
        return
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        bottomBar = {
            Column {
            if (settings.sosState != SosState.IDLE) Button(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                onClick = { sendSafetyServiceAction(context, if (settings.sosState == SosState.COUNTDOWN) SafetyMonitoringService.ACTION_CANCEL_SOS else SafetyMonitoringService.ACTION_END_SOS) },
            ) { Text(if (settings.sosState == SosState.COUNTDOWN) "Cancel SOS" else "I'm safe — stop SOS") }
            NavigationBar {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = { SafeIcon(tabSymbol(tab)) },
                        label = { Text(tab.label) },
                    )
                }
            }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            tabState.SaveableStateProvider(selectedTab.name) {
            when (selectedTab) {
                AppTab.HOME -> HomeScreen(
                    settings = settings,
                    contactsCount = contacts.count { it.phoneValid },
                    whatsappCount = contacts.count { it.whatsappEligible },
                    primaryContact = contacts.firstOrNull { it.phoneValid },
                    armError = armError,
                    notificationsReady = PermissionCoordinator.notificationsGranted(context),
                    flashlightAvailable = remember(resumeVersion) { FlashlightController(context).isAvailable() },
                    onArm = ::requestArm,
                    onDisarm = { stopSafetyMode(context) },
                    onCancelSos = { sendSafetyServiceAction(context, SafetyMonitoringService.ACTION_CANCEL_SOS) },
                    onEndSos = { sendSafetyServiceAction(context, SafetyMonitoringService.ACTION_END_SOS) },
                    onOpenTest = { selectedTab = AppTab.TEST },
                    onOpenContacts = { selectedTab = AppTab.CONTACTS },
                    onOpenSetup = { showSetup = true },
                    onStartSos = { sendSafetyServiceAction(context, SafetyMonitoringService.ACTION_REQUEST_SOS) },
                )

                AppTab.CONTACTS -> ContactsScreen(
                    contacts = contacts,
                    repository = contactRepository,
                    settings = settings,
                )

                AppTab.TEST -> when {
                    settings.sosState != SosState.IDLE -> Notice("Practice is paused during SOS.")
                    lightOnly -> Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Flashlight mode is on", style = MaterialTheme.typography.titleLarge)
                        Button(onClick = { stopSafetyMode(context, lightOnly = true) }) { Text("Stop flashlight mode to practice") }
                    }
                    else -> TestScreen(settings)
                }
                AppTab.AUDIO -> EvidenceLibraryScreen()

                AppTab.SETTINGS -> if (settings.sosState != SosState.IDLE) Notice("Settings are locked during SOS.") else SettingsScreen(
                    settings = settings,
                    repository = repository,
                    onSensitivityChanged = { sensitivity ->
                        scope.launch { repository.setSensitivity(sensitivity) }
                    },
                    onFlashlightGestureChanged = { enabled ->
                        scope.launch { repository.setFlashlightGestureEnabled(enabled) }
                    },
                    onSirenChanged = { enabled ->
                        scope.launch { repository.setSosSirenEnabled(enabled) }
                    },
                    onStrobeChanged = { enabled ->
                        scope.launch { repository.setSosStrobeEnabled(enabled) }
                    },
                    onOpenSetup = { showSetup = true },
                )
            }
            }
        }
    }
}

private fun tabSymbol(tab: AppTab): SafeSymbol = when (tab) {
    AppTab.HOME -> SafeSymbol.SHIELD
    AppTab.CONTACTS -> SafeSymbol.CONTACTS
    AppTab.TEST -> SafeSymbol.TEST
    AppTab.AUDIO -> SafeSymbol.FOLDER
    AppTab.SETTINGS -> SafeSymbol.SETTINGS
}

@Composable
private fun HomeScreen(
    settings: AppSettings,
    contactsCount: Int,
    whatsappCount: Int,
    primaryContact: TrustedContact?,
    armError: String,
    notificationsReady: Boolean,
    flashlightAvailable: Boolean,
    onArm: () -> Unit,
    onDisarm: () -> Unit,
    onCancelSos: () -> Unit,
    onEndSos: () -> Unit,
    onOpenTest: () -> Unit,
    onOpenContacts: () -> Unit,
    onOpenSetup: () -> Unit,
    onStartSos: () -> Unit,
) {
    val context = LocalContext.current
    val serviceMessage by SafetyRuntime.message.collectAsStateWithLifecycle()
    val photoMessage by com.premraj.safeshake.sharing.PhotoTransferRuntime.message.collectAsStateWithLifecycle()
    val whatsappMessage by com.premraj.safeshake.sharing.WhatsAppRuntime.message.collectAsStateWithLifecycle()
    val readiness by SafetyRuntime.readiness.collectAsStateWithLifecycle()
    val lightOnly by SafetyRuntime.lightOnly.collectAsStateWithLifecycle()
    val listening = settings.isArmed || lightOnly
    var callFeedback by remember { mutableStateOf("") }
    refreshOnResume()
    val smsProblem = smsReadinessProblem(context, settings, contactsCount)
    val callReady = settings.sosCallEnabled && primaryContact != null && PermissionCoordinator.callGranted(context) &&
        context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEPHONY)
    val active = settings.isArmed || settings.sosState != SosState.IDLE
    val locationReady = settings.sosLocationEnabled && PermissionCoordinator.locationGranted(context) &&
        phoneLocationEnabled(context) && (!active || readiness.locationPrepared)
    val quietReady = settings.sosQuietEnabled && PermissionCoordinator.quietAccessGranted(context)
    val photoReady = settings.photoEnabled && PermissionCoordinator.cameraGranted(context) && (!active || readiness.cameraPrepared)
    val whatsappStatus = whatsappSetupStatus(settings, whatsappCount, locationReady)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("SafeShake", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text("Your safety, one gesture away", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SafeIcon(SafeSymbol.SHIELD, modifier = Modifier.size(38.dp), tint = MaterialTheme.colorScheme.primary)
        }
        if (settings.sosState != SosState.IDLE) {
            SosStateCard(settings.sosState, settings.sosCountdownEndsAtEpochMs, onCancelSos, onEndSos)
        } else {
            StatusCard(settings.isArmed, lightOnly, readiness.sensorReceiving, onArm, onDisarm) {
                LightOnlyControl(lightOnly, flashlightAvailable, settings.extendMonitoring) { stopSafetyMode(context, lightOnly = true) }
            }
        }
        if (armError.isNotBlank()) Notice(armError)
        if (serviceMessage.isNotBlank()) Notice(serviceMessage)
        if (photoMessage.isNotBlank()) Text(photoMessage, style = MaterialTheme.typography.bodySmall)
        if (whatsappMessage.isNotBlank()) Text(whatsappMessage, style = MaterialTheme.typography.bodySmall)
        BatteryWarning()
        if (listening && readiness.monitoringEndsAtEpochMs > 0) {
            val end = java.time.Instant.ofEpochMilli(readiness.monitoringEndsAtEpochMs).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withSecond(0).withNano(0)
            Text("Shake monitoring ends at $end", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (listening && settings.extendMonitoring && !readiness.wakeUpSensor && readiness.sensorReceiving) {
            Text("Extended monitoring • Higher battery use", style = MaterialTheme.typography.bodySmall)
        }
        if (settings.sosDeliverySummary.isNotBlank()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("SOS action results", style = MaterialTheme.typography.titleSmall)
                    Text(settings.sosDeliverySummary, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        LiveTrackingStatusCard()
        RecordingStatusCard()
        if (settings.sosState == SosState.ACTIVE && primaryContact != null) {
            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = {
                val result = EmergencyCallController(context).call(primaryContact.phone)
                callFeedback = result.message
            }) { IconLabel(SafeSymbol.PHONE, "Call ${primaryContact.name}") }
        }
        if (callFeedback.isNotBlank()) Text(callFeedback, style = MaterialTheme.typography.bodySmall)
        if (settings.sosState == SosState.ACTIVE && settings.sosLocationLink.isNotBlank()) {
            OutlinedButton(onClick = { openExternal(context, Intent(Intent.ACTION_VIEW, settings.sosLocationLink.toUri())) }) {
                IconLabel(SafeSymbol.LOCATION, "View location")
            }
        }
        if (settings.sosState == SosState.ACTIVE) WhatsAppSosButton()
        if (settings.sosState == SosState.IDLE) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GestureTile("2", "Light on / off", SafeSymbol.FLASHLIGHT, Modifier.weight(1f), (lightOnly || settings.isArmed && settings.flashlightGestureEnabled) && readiness.sensorReceiving && flashlightAvailable && PermissionCoordinator.cameraGranted(context))
                GestureTile("5", "Start SOS", SafeSymbol.SOS, Modifier.weight(1f), settings.isArmed && readiness.sensorReceiving)
            }
            if (settings.isArmed) Text("For SOS, make 5 full back-and-forth shakes without pausing. Countdown lasts 5 seconds.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (settings.isArmed) {
                OutlinedButton(onClick = onStartSos, modifier = Modifier.fillMaxWidth()) { IconLabel(SafeSymbol.SOS, "Start SOS countdown") }
            }
        }
        SectionTitle("Your SOS actions")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionTile(SafeSymbol.PHONE, "Call", if (callReady) primaryContact!!.name else "Not ready", callReady, Modifier.weight(1f))
            ActionTile(SafeSymbol.MESSAGE, "Message", if (smsProblem == null) "Ready" else "Not ready", smsProblem == null, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionTile(SafeSymbol.LOCATION, "Location", if (locationReady) "Enabled" else if (settings.sosLocationEnabled) "Not ready" else "Off", locationReady, Modifier.weight(1f))
            ActionTile(SafeSymbol.QUIET, "Quiet mode", if (quietReady) "Enabled" else if (settings.sosQuietEnabled) "Allow DND" else "Off", quietReady, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionTile(SafeSymbol.CAMERA, "GPS photo", if (photoReady) "Enabled" else if (settings.photoEnabled) "Not ready" else "Off", photoReady, Modifier.weight(1f))
            ActionTile(SafeSymbol.MESSAGE, "WhatsApp alerts", whatsappStatus, false, Modifier.weight(1f))
        }
        val directMessage by com.premraj.safeshake.sharing.DirectAlertRuntime.message.collectAsStateWithLifecycle()
        if (directMessage.isNotBlank()) Text(directMessage, style = MaterialTheme.typography.bodySmall)
        if (smsProblem != null) {
            Text("Messages • $smsProblem", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (!active) TextButton(onClick = onOpenSetup) { Text("Fix message setup") }
        }
        if (contactsCount == 0) {
            OutlinedButton(onClick = onOpenContacts, modifier = Modifier.fillMaxWidth()) { IconLabel(SafeSymbol.ADD, "Add a trusted contact") }
        }
        if (!active && (!callReady || smsProblem != null || !notificationsReady)) {
            OutlinedButton(onClick = onOpenSetup, modifier = Modifier.fillMaxWidth()) { IconLabel(SafeSymbol.CHECK, "Complete safety setup") }
        }
        if (settings.isArmed && smsProblem != null && !callReady && (!settings.liveTrackingEnabled || !locationReady)) {
            Notice("Contact alerts are not ready. Disarm and complete safety setup.")
        }
        ExpandableSection("Readiness details", SafeSymbol.CHECK) {
            ReadinessRow("Shake sensor", if (listening) { if (readiness.sensorReceiving) "Readings received" else "Waiting for readings" } else "Required for both gestures", context.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null && (!listening || readiness.sensorReceiving))
            ReadinessRow("Flashlight", if (PermissionCoordinator.cameraGranted(context)) "Camera permission allowed" else "Allow camera in safety setup", flashlightAvailable && PermissionCoordinator.cameraGranted(context))
            ReadinessRow("Notifications", "Required while monitoring", notificationsReady)
            ReadinessRow("Trusted contacts", "$contactsCount of ${ContactRepository.MAX_CONTACTS} saved", contactsCount > 0)
            ReadinessRow("Emergency SMS", smsProblem ?: "Default SIM ready to attempt SMS", smsProblem == null)
            ReadinessRow("SOS location", if (locationReady && readiness.locationPrepared) "Prepared by the running service" else "Enable location, then arm", locationReady && readiness.locationPrepared)
            ReadinessRow("SOS microphone", if (readiness.microphonePrepared) "Prepared; recording starts only during SOS" else "Enable recording, then arm", readiness.microphonePrepared)
            if (readiness.sensingMessage.isNotBlank()) Text(readiness.sensingMessage, style = MaterialTheme.typography.bodySmall)
            Text("Calls need a working phone SIM. Messages need a default SMS SIM and cellular service. Check results; delivery is not guaranteed.", style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = onOpenTest, modifier = Modifier.align(Alignment.CenterHorizontally)) { IconLabel(SafeSymbol.TEST, "Practice safely") }
    }
}

@Composable
private fun Notice(text: String) {
    val restored = text == "Previous sound settings restored."
    val color = if (restored) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        SafeIcon(if (restored) SafeSymbol.CHECK else SafeSymbol.WARNING, tint = color)
        Text(text, Modifier.weight(1f), color = color, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun GestureTile(number: String, title: String, symbol: SafeSymbol, modifier: Modifier, enabled: Boolean) {
    Card(modifier, shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(number, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                SafeIcon(symbol, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Text("shakes", style = MaterialTheme.typography.labelLarge)
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(if (enabled) "On" else "Off", style = MaterialTheme.typography.labelSmall, color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ActionTile(symbol: SafeSymbol, title: String, status: String, ready: Boolean, modifier: Modifier) {
    Card(modifier, shape = RoundedCornerShape(18.dp)) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            SafeIcon(symbol, tint = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(status, style = MaterialTheme.typography.bodySmall, color = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SosStateCard(state: SosState, deadline: Long, onCancel: () -> Unit, onEnd: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state, deadline) {
        while (state == SosState.COUNTDOWN) { now = System.currentTimeMillis(); delay(100) }
    }
    val seconds = ((deadline - now + 999) / 1000).coerceAtLeast(0)
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            SafeIcon(SafeSymbol.SOS, modifier = Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onErrorContainer)
            Text(if (state == SosState.COUNTDOWN) "$seconds" else "SOS active", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(if (state == SosState.COUNTDOWN) "seconds until emergency actions" else "Check action results below", color = MaterialTheme.colorScheme.onErrorContainer)
            Button(modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), onClick = if (state == SosState.COUNTDOWN) onCancel else onEnd) {
                Text(if (state == SosState.COUNTDOWN) "Cancel SOS" else "I'm safe — stop SOS")
            }
        }
    }
}

@Composable
private fun LightOnlyControl(running: Boolean, available: Boolean, extend: Boolean, onStop: () -> Unit) {
    val context = LocalContext.current
    var error by remember { mutableStateOf("") }
    fun start() {
        error = when {
            !PermissionCoordinator.cameraGranted(context) -> "Allow Camera in Settings → Safety setup."
            !PermissionCoordinator.notificationsGranted(context) -> "Enable SafeShake notifications in phone settings."
            else -> try {
                val intent = Intent(context, SafetyMonitoringService::class.java)
                    .setAction(SafetyMonitoringService.ACTION_START_LIGHT_ONLY)
                    .putExtra(SafetyMonitoringService.EXTRA_CAMERA_READY, true)
                    .putExtra(SafetyMonitoringService.EXTRA_EXTEND_MONITORING, extend)
                ContextCompat.startForegroundService(context, intent)
                ""
            } catch (_: RuntimeException) {
                "Couldn't start flashlight mode. Check Camera and notifications."
            }
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { start() }
    OutlinedButton(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        enabled = running || available,
        onClick = {
            if (running) onStop() else {
                val missing = buildList {
                    if (!PermissionCoordinator.cameraGranted(context)) add(Manifest.permission.CAMERA)
                    if (Build.VERSION.SDK_INT >= 33 && !PermissionCoordinator.notificationRuntimeGranted(context)) add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (missing.isEmpty()) start() else permissions.launch(missing.toTypedArray())
            }
        }
    ) {
        IconLabel(SafeSymbol.FLASHLIGHT, when {
            running -> "Stop flashlight mode"
            !available -> "Flashlight unavailable"
            else -> "Start flashlight only"
        })
    }
    if (error.isNotBlank() && !running) Notice(error)
}

@Composable
private fun StatusCard(armed: Boolean, lightOnly: Boolean, receiving: Boolean, onArm: () -> Unit, onDisarm: () -> Unit, lightControl: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = if (armed && receiving) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(58.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), CircleShape), contentAlignment = Alignment.Center) {
                SafeIcon(when { armed -> SafeSymbol.SHIELD; lightOnly -> SafeSymbol.FLASHLIGHT; else -> SafeSymbol.LOCK }, modifier = Modifier.size(34.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Text(when { lightOnly -> "Flashlight only"; !armed -> "Ready when you are"; !receiving -> "Checking motion sensor…"; else -> "You're armed" }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(when {
                lightOnly -> if (receiving) "2 shakes, then pause • SOS off" else "Checking sensor • SOS off"
                !armed -> "Choose a mode to start listening"
                !receiving -> "Waiting for sensor readings"
                else -> "Shake monitoring on • You can lock your phone"
            }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = if (armed) onDisarm else onArm, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                IconLabel(if (armed) SafeSymbol.STOP else SafeSymbol.SHIELD, if (armed) "Disarm Safety Mode" else "Arm Safety Mode")
            }
            if (!armed) lightControl()
        }
    }
}

@Composable
private fun ReadinessRow(title: String, body: String, ready: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SafeIcon(if (ready) SafeSymbol.CHECK else SafeSymbol.WARNING, if (ready) "Ready" else "Needs attention", tint = if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ContactsScreen(
    contacts: List<TrustedContact>,
    repository: ContactRepository,
    settings: AppSettings,
) {
    val context = LocalContext.current
    val scope = rememberSafeScope()
    var name by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    val phonePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val selected = withContext(Dispatchers.IO) {
                    val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
                    context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                        if (!cursor.moveToFirst()) return@use null
                        cursor.getString(cursor.getColumnIndexOrThrow(projection[0])).orEmpty() to cursor.getString(cursor.getColumnIndexOrThrow(projection[1])).orEmpty()
                    }
                }
                if (selected == null) message = "The contact could not be read. Enter the number manually."
                else { name = selected.first; phone = selected.second; message = "Review the selected number, then add this trusted contact." }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { message = "The phone contact is unavailable. Enter the number manually." }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Trusted contacts", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "SOS calls your primary contact and texts all saved contacts when enabled.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            enabled = settings.sosState == SosState.IDLE && contacts.size < ContactRepository.MAX_CONTACTS,
            onClick = {
                try { phonePicker.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) }
                catch (_: RuntimeException) { message = "No contact picker is available. Enter the number manually." }
            },
        ) {
            Text("Pick from phone")
        }

        SectionTitle("Add manually")
        OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = name,
            onValueChange = { name = it },
            label = { Text("Name") },
            singleLine = true,
        )
        OutlinedTextField(
            modifier = Modifier.fillMaxWidth(),
            value = phone,
            onValueChange = { phone = it },
            label = { Text("Phone number") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            singleLine = true,
        )
        Button(
            modifier = Modifier.fillMaxWidth(),
            enabled = settings.sosState == SosState.IDLE && contacts.size < ContactRepository.MAX_CONTACTS && phone.isNotBlank(),
            onClick = {
                scope.launch {
                    when (repository.addWithResult(name, phone)) {
                        AddContactResult.ADDED -> {
                            name = ""
                            phone = ""
                            message = "Trusted contact added."
                        }
                        AddContactResult.INVALID_NUMBER -> message = "Enter a phone number with 7–15 digits and an optional leading + and country code. Letters, extensions and dial commands are not supported."
                        AddContactResult.DUPLICATE -> message = "That phone number is already saved as a trusted contact."
                        AddContactResult.LIST_FULL -> message = "Your list already has ${ContactRepository.MAX_CONTACTS} trusted contacts. Remove one before adding another."
                    }
                }
            },
        ) {
            Text("Add trusted contact")
        }
        if (contacts.size >= ContactRepository.MAX_CONTACTS) {
            Text("Your trusted-contact list is full. Remove a contact before adding another.", style = MaterialTheme.typography.bodySmall)
        }

        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }

        SectionTitle("Saved contacts (${contacts.size}/${ContactRepository.MAX_CONTACTS})")
        if (contacts.isEmpty()) {
            InfoCard(
                title = "No trusted contacts yet",
                body = "Add at least one contact before enabling emergency SMS in Settings.",
                trailing = "0 saved",
            )
        } else {
            contacts.forEach { contact ->
                androidx.compose.runtime.key(contact.id) {
                ContactCard(
                    contact = contact,
                    settings = settings,
                    primary = contact.id == contacts.firstOrNull { it.phoneValid }?.id,
                    onMakePrimary = { scope.launch { repository.makePrimary(contact.id) } },
                    onWhatsappChanged = { enabled -> scope.launch { repository.setWhatsappOptIn(contact.id, enabled) } },
                    onRemove = {
                        scope.launch {
                            // A broken remote pairing store must never prevent local withdrawal.
                            val revocationQueued = try {
                                com.premraj.safeshake.sharing.SafeShakeDirectApi(context).queueContactRemoval(contact.id)
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { null }
                            repository.remove(contact.id)
                            if (revocationQueued == true) com.premraj.safeshake.sharing.DirectRevocationWorker.enqueue(context)
                            message = "${contact.name} removed." + when (revocationQueued) {
                                true -> " Stopping paired alerts when the server is reachable."
                                false -> ""
                                null -> " Remote unpairing failed. Ask the contact to unsubscribe from Direct."
                            }
                        }
                    },
                )
                }
            }
        }
    }
}

@Composable
private fun ContactCard(
    contact: TrustedContact,
    settings: AppSettings,
    primary: Boolean,
    onMakePrimary: () -> Unit,
    onRemove: () -> Unit,
    onWhatsappChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var callFeedback by remember { mutableStateOf("") }
    var whatsappConsent by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(contact.name, fontWeight = FontWeight.SemiBold)
                Text(contact.phone, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (primary) Text("Primary call contact", style = MaterialTheme.typography.labelSmall)
                if (!contact.phoneValid) Text("Invalid legacy number. Remove and add a corrected number; excluded from alerts.", color = MaterialTheme.colorScheme.error)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(enabled = contact.phoneValid, onClick = { callFeedback = EmergencyCallController(context).call(contact.phone).message }) { IconLabel(SafeSymbol.PHONE, "Call") }
            WhatsAppContactButton(contact)
            if (!primary && contact.phoneValid && settings.sosState == SosState.IDLE) IconButton(onClick = onMakePrimary) { SafeIcon(SafeSymbol.STAR, "Make ${contact.name} primary") }
            IconButton(onClick = onRemove) { SafeIcon(SafeSymbol.DELETE, "Remove ${contact.name}") }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Automatic WhatsApp alerts", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = contact.whatsappOptIn, enabled = contact.whatsappOptIn || (settings.sosState == SosState.IDLE && contact.phoneValid), onCheckedChange = {
                if (!it) onWhatsappChanged(false)
                else if (!contact.phone.startsWith('+')) callFeedback = "Add the full international number with country code for WhatsApp."
                else whatsappConsent = true
            }, modifier = Modifier.semantics { contentDescription = "WhatsApp alerts for ${contact.name}" })
        }
        val directServer by ServerSetupChecks.status.collectAsStateWithLifecycle()
        if (settings.sosState == SosState.IDLE && (settings.directAlertsEnabled || (directServer.origin == settings.trackingEndpoint && directServer.direct))) DirectContactPairing(contact, settings)
        if (callFeedback.isNotBlank()) Text(callFeedback, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
    }
    if (whatsappConsent && settings.sosState == SosState.IDLE) AlertDialog(onDismissRequest = { whatsappConsent = false }, title = { Text("This contact agreed to WhatsApp alerts?") },
        text = { Text("${contact.name} can receive SOS GPS details and opted-in photos in either WhatsApp app. Enable only after they agree and add this number to the sending server allowlist. Alerts use your configured Cloud API sender or explicitly consented linked account. The recipient needs no Business account or browser pairing.") },
        confirmButton = { TextButton(onClick = { whatsappConsent = false; onWhatsappChanged(true) }) { Text("They agreed") } },
        dismissButton = { TextButton(onClick = { whatsappConsent = false }) { Text("Cancel") } })
}

@Composable
private fun TestScreen(settings: AppSettings) {
    val context = LocalContext.current
    var testing by remember { mutableStateOf(false) }
    var available by remember { mutableStateOf(true) }
    var acceleration by remember { mutableFloatStateOf(0f) }
    var strongestMotion by remember { mutableFloatStateOf(0f) }
    var sensorSamples by remember { mutableIntStateOf(0) }
    var sensorFeedback by remember { mutableStateOf("") }
    var peakCount by remember { mutableIntStateOf(0) }
    var completeChops by remember { mutableIntStateOf(0) }
    var flashlightGestureCount by remember { mutableIntStateOf(0) }
    var sosGestureCount by remember { mutableIntStateOf(0) }
    val torch = remember(settings.isArmed) { FlashlightController(context, observeState = !settings.isArmed) }
    var torchFeedback by remember { mutableStateOf("") }
    val owner = LocalLifecycleOwner.current
    var advanced by rememberSaveable { mutableStateOf(false) }

    val session = remember(settings.sensitivity) {
        TestGestureSession(
            context = context,
            sensitivityProvider = { settings.sensitivity },
            onSensorState = { sensorFeedback = it },
            onUnavailable = { available = false; testing = false },
            onSample = { sample ->
                acceleration = sample.linearAcceleration
                sensorSamples += 1
                strongestMotion = maxOf(strongestMotion, acceleration)
                if (sample.peakDetected) peakCount += 1
                if (sample.emergencyPeakDetected) completeChops += 1
                when (sample.action) {
                    GestureAction.FLASHLIGHT -> flashlightGestureCount += 1
                    GestureAction.SOS -> sosGestureCount += 1
                    null -> Unit
                }
            },
        )
    }

    DisposableEffect(session, testing, settings.isArmed) {
        if (testing && !settings.isArmed) {
            available = session.start()
        } else {
            session.stop()
        }
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) { session.stop(); testing = false } }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); session.stop() }
    }

    LaunchedEffect(testing, settings.isArmed) {
        if (settings.isArmed) testing = false
        while (testing && !settings.isArmed) {
            delay(GestureBurstInterpreter.BURST_IDLE_MS + 40L)
            if (session.resolveIdle(SystemClock.elapsedRealtime()) == GestureAction.FLASHLIGHT) flashlightGestureCount += 1
        }
    }
    DisposableEffect(owner, torch) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) torch.turnOff() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); torch.close() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Practice", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        OutlinedButton(enabled = !settings.isArmed, onClick = {
            torch.toggle().onSuccess { torchFeedback = if (it) "Flashlight on" else "Flashlight off" }
                .onFailure { torchFeedback = it.message ?: "Flashlight unavailable. Check Camera access in Setup." }
        }) { IconLabel(SafeSymbol.FLASHLIGHT, "Test flashlight on / off") }
        if (torchFeedback.isNotBlank()) Text(torchFeedback, style = MaterialTheme.typography.bodySmall)
        SosRehearsalPanel(enabled = !settings.isArmed, gestureTriggers = sosGestureCount)
        Text("Gesture test", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Hide sensor diagnostics" else "Advanced sensor diagnostics") }
        Text(
            "Practice uses real motion. No alerts are sent.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (advanced) {
                Text("Linear acceleration", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = String.format(Locale.getDefault(), "%.1f m/s²", acceleration),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(14.dp))
                Text("Flashlight peaks: $peakCount")
                Text("Complete SOS motions: $completeChops")
                Text("Sensor samples: $sensorSamples")
                Text(String.format(Locale.getDefault(), "Strongest motion: %.1f m/s² • light threshold %.1f", strongestMotion, settings.sensitivity.flashlightThresholdMps2))
                }
                Text("2-shake flashlight gestures: $flashlightGestureCount", fontWeight = FontWeight.SemiBold)
                Text("5-shake SOS gestures: $sosGestureCount", fontWeight = FontWeight.SemiBold)
            }
        }

        if (sensorFeedback.isNotBlank()) Text(sensorFeedback, style = MaterialTheme.typography.bodySmall)
        if (settings.isArmed) {
            Text("Disarm Safety Mode from Home before starting Test Mode.", color = MaterialTheme.colorScheme.error)
        } else if (!available) {
            Text("No shake readings. Check phone sensor privacy and try again.", color = MaterialTheme.colorScheme.error)
        }

        Button(
            modifier = Modifier.fillMaxWidth(),
            enabled = !settings.isArmed,
            onClick = {
                if (!testing) {
                    peakCount = 0
                    completeChops = 0
                    flashlightGestureCount = 0
                    sosGestureCount = 0
                    strongestMotion = 0f
                    sensorSamples = 0
                } else sensorFeedback = "Test stopped"
                testing = !testing
            },
        ) {
            Text(if (testing) "Stop test" else "Start test")
        }

        ExpandableSection("Gesture tips", SafeSymbol.TEST) {
        InfoCard(
            title = "Current sensitivity: ${settings.sensitivity.displayName}",
            body = "Try normal walking, then 2 deliberate shakes and 5 deliberate shakes. Two shakes resolve after a short pause so a 5-shake SOS burst cannot trigger the flashlight first.",
            trailing = "${settings.sensitivity.thresholdMps2} m/s²",
        )
        }
    }
}

@Composable
private fun SettingsScreen(
    settings: AppSettings,
    repository: SettingsRepository,
    onSensitivityChanged: (Sensitivity) -> Unit,
    onFlashlightGestureChanged: (Boolean) -> Unit,
    onSirenChanged: (Boolean) -> Unit,
    onStrobeChanged: (Boolean) -> Unit,
    onOpenSetup: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        OutlinedButton(enabled = !settings.isArmed, onClick = onOpenSetup, modifier = Modifier.fillMaxWidth()) { IconLabel(SafeSymbol.CHECK, "Safety setup & permissions") }
        EmergencySetup(settings, repository)
        SetupSmsTest(settings)
        ExpandableSection("Phone checks & privacy", SafeSymbol.CHECK) {
            PhoneChecks(settings)
            RecentSosDataControls(repository)
        }

        SectionTitle("Shake sensitivity")
        Text(
            "Start with Normal. Use Low if ordinary movement triggers gestures, or High if deliberate shakes are missed.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Sensitivity.entries.forEach { sensitivity ->
                FilterChip(
                    selected = settings.sensitivity == sensitivity,
                    onClick = { onSensitivityChanged(sensitivity) },
                    label = { Text(sensitivity.displayName) },
                )
            }
        }

        SectionTitle("Gesture actions")
        SettingSwitchRow(
            title = "Flashlight while armed",
            body = "Switch off for SOS-only shakes. You can still start flashlight mode from Home.",
            checked = settings.flashlightGestureEnabled,
            onCheckedChange = onFlashlightGestureChanged,
        )

        val scope = rememberSafeScope()
        SettingSwitchRow(
            title = "Monitor beyond 2 hours",
            body = "Applies to both modes and uses more battery. Stop monitoring before changing this.",
            checked = settings.extendMonitoring,
            enabled = !settings.isArmed && !SafetyRuntime.lightOnly.collectAsStateWithLifecycle().value,
            onCheckedChange = { scope.launch { repository.setExtendMonitoring(it) } },
        )
        ExpandableSection("Siren & strobe", SafeSymbol.SOS) {
        if (settings.sosQuietEnabled) Text("Quiet emergency suppresses both actions. Turn it off in Safety setup to use them.", style = MaterialTheme.typography.bodySmall)
        SettingSwitchRow(
            title = "Emergency siren",
            body = "Play a loud local alarm after the 5-second SOS countdown finishes.",
            checked = settings.sosSirenEnabled,
            onCheckedChange = onSirenChanged,
        )
        SettingSwitchRow(
            title = "Flashlight strobe",
            body = "Pulse the flashlight while SOS is active when a torch is available.",
            checked = settings.sosStrobeEnabled,
            onCheckedChange = onStrobeChanged,
        )

        }
        ExpandableSection("Live location & server", SafeSymbol.LOCATION) { LiveTrackingSetup(settings, repository) }
        ExpandableSection("GPS camera & photo sharing", SafeSymbol.CAMERA) { PhotoSetup(settings, repository) }
        ExpandableSection("WhatsApp apps", SafeSymbol.MESSAGE) {
            val installed = com.premraj.safeshake.sharing.WhatsAppAppSharing.availableTargets(LocalContext.current)
            Text(if (installed.isNotEmpty()) installed.joinToString { it.label } + " installed" else "No WhatsApp app installed in this profile", style = MaterialTheme.typography.labelMedium)
            Text("Open chats and share GPS from Contacts, or stamped images from Saved. Choose WhatsApp or WhatsApp Business when both are installed, review and tap Send.", style = MaterialTheme.typography.bodySmall)
        }
        ExpandableSection("Automatic WhatsApp alerts", SafeSymbol.MESSAGE) { WhatsAppSetup(settings, repository) }
        ExpandableSection("Emergency audio & backup", SafeSymbol.AUDIO) { RecordingSetup(settings, repository) }
        ExpandableSection("Data & limitations", SafeSymbol.HELP) {
        InfoCard(
            title = "On-device monitoring",
            body = "Motion and saved contacts stay on your phone. SMS uses your carrier. Optional SOS audio/photos are encrypted locally. Live sharing/media use your configured server. Manual WhatsApp sharing requires Send. Automatic alerts use your configured sender. Direct alerts use paired browsers.",
            trailing = "Privacy",
        )
        Text(
            "SMS requires a default SIM and cellular service. Location may be unavailable indoors. The app reports sent, failed or unconfirmed attempts; contact receipt is not guaranteed.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    body: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            modifier = Modifier.semantics { contentDescription = title },
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

@Composable
private fun InfoCard(title: String, body: String, trailing: String) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodySmall)
            Text(trailing, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

private fun startSafetyMode(context: Context, locationEnabled: Boolean, recordingEnabled: Boolean, cameraEnabled: Boolean, extendMonitoring: Boolean) {
    val intent = Intent(context, SafetyMonitoringService::class.java).apply {
        action = SafetyMonitoringService.ACTION_START
        putExtra(SafetyMonitoringService.EXTRA_EXTEND_MONITORING, extendMonitoring)
        putExtra(SafetyMonitoringService.EXTRA_CAMERA_READY, cameraEnabled && PermissionCoordinator.cameraGranted(context))
        putExtra(SafetyMonitoringService.EXTRA_LOCATION_READY, locationEnabled && PermissionCoordinator.locationGranted(context) && androidx.core.location.LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java)))
        putExtra(SafetyMonitoringService.EXTRA_MICROPHONE_READY, recordingEnabled && PermissionCoordinator.microphoneGranted(context))
    }
    ContextCompat.startForegroundService(context, intent)
}

private fun stopSafetyMode(context: Context, lightOnly: Boolean = false) {
    val intent = Intent(context, SafetyMonitoringService::class.java).apply {
        action = SafetyMonitoringService.ACTION_STOP
        putExtra(SafetyMonitoringService.EXTRA_STOP_LIGHT_ONLY, lightOnly)
    }
    context.startService(intent)
}

private fun sendSafetyServiceAction(context: Context, action: String) {
    context.startService(
        Intent(context, SafetyMonitoringService::class.java).apply {
            this.action = action
        },
    )
}
