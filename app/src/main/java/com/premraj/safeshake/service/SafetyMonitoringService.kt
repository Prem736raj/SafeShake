package com.premraj.safeshake.service

import android.Manifest
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.premraj.safeshake.core.GestureCpuLease
import com.premraj.safeshake.core.FlashlightController
import com.premraj.safeshake.core.NotificationHelper
import com.premraj.safeshake.core.LocationDetails
import com.premraj.safeshake.photo.EmergencyPhotoController
import com.premraj.safeshake.sharing.PhotoTransfer
import com.premraj.safeshake.sharing.PhotoTransferStore
import com.premraj.safeshake.sharing.PhotoTransferWorker
import com.premraj.safeshake.sharing.PhotoTransferRuntime
import com.premraj.safeshake.sharing.WhatsAppRuntime
import com.premraj.safeshake.emergency.SosLocationUpdatePolicy
import com.premraj.safeshake.core.EmergencyLocationManager
import com.premraj.safeshake.core.EmergencyCallController
import com.premraj.safeshake.core.EmergencyQuietController
import com.premraj.safeshake.core.PermissionCoordinator
import com.premraj.safeshake.core.SafetyRuntime
import com.premraj.safeshake.core.SafetyReadiness
import com.premraj.safeshake.core.MonitoringPolicy
import com.premraj.safeshake.core.attemptSafetyAction
import com.premraj.safeshake.data.ContactRepository
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.data.TrustedContact
import com.premraj.safeshake.emergency.SosState
import com.premraj.safeshake.emergency.EmergencyAlertDispatcher
import com.premraj.safeshake.emergency.EmergencyMessage
import com.premraj.safeshake.emergency.AlertDeliveryResult
import com.premraj.safeshake.tracking.LiveTrackingController
import com.premraj.safeshake.tracking.TrackingRuntime
import com.premraj.safeshake.tracking.TrackingSession
import com.premraj.safeshake.recording.EmergencyRecorder
import com.premraj.safeshake.recording.RecordingRuntime
import com.premraj.safeshake.sensor.GestureAction
import com.premraj.safeshake.sensor.GestureBurstInterpreter
import com.premraj.safeshake.sensor.Sensitivity
import com.premraj.safeshake.sensor.SafetyGestureDetector
import com.premraj.safeshake.sensor.AccelerometerSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicReference

class SafetyMonitoringService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, _ ->
        SafetyRuntime.message.value = "A safety action could not complete. Check phone storage and permissions; use the call shortcut if needed."
    })
    private lateinit var accelerometerSource: AccelerometerSource
    private lateinit var sensorStartupCpu: GestureCpuLease
    private var sensorReceiving = false
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var notificationHelper: NotificationHelper
    private lateinit var flashlightController: FlashlightController
    private lateinit var gestureCpu: GestureCpuLease
    private lateinit var liveTracking: LiveTrackingController
    private lateinit var emergencyRecorder: EmergencyRecorder
    private lateinit var quietController: EmergencyQuietController
    private lateinit var photoController: EmergencyPhotoController
    private var cameraPrepared = false
    private var photoCapturing = false
    private var quietLifecycleJob: Job? = null
    private var accelerometer: Sensor? = null
    private var sensorWakeLock: PowerManager.WakeLock? = null
    private var fallbackStartedElapsed = 0L
    private var extendMonitoring = false
    private var fallbackLimitJob: Job? = null
    private var monitoring = false
    private var lightOnly = false
    private var monitoringStartedNanos = 0L
    private var flashlightGestureEnabled = true
    private var sosSirenEnabled = false
    private var sosStrobeEnabled = false
    private var sosQuietEnabled = false
    private var callSummary = ""
    private var currentSensitivity = Sensitivity.NORMAL
    private var sosState = SosState.IDLE
    private var sosContacts = emptyList<TrustedContact>()
    private var locationPrepared = false
    private var microphonePrepared = false
    private var alertJob: Job? = null
    private var safeCheckInJob: Job? = null
    private var permissionCheckJob: Job? = null
    private var gestureResolutionJob: Job? = null
    private var sosCountdownJob: Job? = null
    private var localAlarmJob: Job? = null
    private var toneGenerator: ToneGenerator? = null
    private val gestureDetector = SafetyGestureDetector { currentSensitivity }
    private data class DeliveryUpdate(val summary: String, val link: String)
    private val deliveryUpdates = Channel<DeliveryUpdate>(Channel.CONFLATED)
    private var deliverySummary = ""
    private var deliveryBody = ""
    private var deliveryLink = ""

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        notificationHelper = NotificationHelper(this).also { it.createChannels() }
        flashlightController = FlashlightController(this, observeState = true)
        gestureCpu = GestureCpuLease(this)
        sensorStartupCpu = GestureCpuLease(this, "sensor-startup")
        accelerometerSource = AccelerometerSource(this,
            onSample = ::onAcceleration,
            prepare = { sensor ->
                if (sensor.isWakeUpSensor) { releaseSensing(); true }
                else sensorWakeLock?.isHeld == true || prepareFallbackSensing()
            },
            onState = { sensor, receiving ->
                accelerometer = sensor
                sensorReceiving = receiving
                if (sensor != null && !receiving) {
                    sensorStartupCpu.hold(4_000L)
                    if (sosState == SosState.IDLE) {
                        gestureDetector.reset()
                        gestureResolutionJob?.cancel()
                        gestureCpu.release()
                    }
                } else sensorStartupCpu.release()
                publishReadiness()
            },
            onUnavailable = {
                sensingEnded("No shake readings received. Check sensor privacy and battery settings before re-arming.")
            })
        serviceScope.launch(NonCancellable + Dispatchers.IO) {
            for (update in deliveryUpdates) attemptSafetyAction(onFailure = {
                SafetyRuntime.message.value = "SOS continues, but its result could not be saved. Check phone storage."
            }) { settingsRepository.setSosDeliveryStatus(update.summary, update.link) }
        }

        serviceScope.launch {
            RecordingRuntime.status.collectLatest { recording ->
                if (sosState == SosState.ACTIVE) {
                    val phone = remainingContacts(sosContacts).firstOrNull()?.phone
                    if (sosState != SosState.ACTIVE) return@collectLatest
                    postNotification(NotificationHelper.SOS_NOTIFICATION_ID,
                        notificationHelper.sosActiveNotification("$deliverySummary ${TrackingRuntime.status.value.message} ${recording.message}", phone))
                } else if (monitoring) updateArmedNotification()
            }
        }

        serviceScope.launch {
            TrackingRuntime.status.collectLatest { status ->
                if (sosState == SosState.ACTIVE && status.message.isNotBlank()) {
                    val phone = remainingContacts(sosContacts).firstOrNull()?.phone
                    if (sosState != SosState.ACTIVE) return@collectLatest
                    postNotification(NotificationHelper.SOS_NOTIFICATION_ID,
                        notificationHelper.sosActiveNotification("$deliverySummary ${status.message} ${RecordingRuntime.status.value.message}", phone))
                }
            }
        }

        serviceScope.launch {
            settingsRepository.setSosState(SosState.IDLE)
            settingsRepository.settings.collectLatest { settings ->
                flashlightGestureEnabled = settings.flashlightGestureEnabled
                sosSirenEnabled = settings.sosSirenEnabled
                sosQuietEnabled = settings.sosQuietEnabled
                if (sosState == SosState.ACTIVE && sosSirenEnabled && !sosQuietEnabled && toneGenerator == null) createSiren()
                sosStrobeEnabled = settings.sosStrobeEnabled
                currentSensitivity = settings.sensitivity
                if (monitoring) updateArmedNotification()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_REQUEST_SOS -> {
                if (monitoring && lightOnly) return START_NOT_STICKY
                if (monitoring) beginSosCountdown() else if (sosState == SosState.IDLE) stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                // Ignore an old flashlight notification after a full arm.
                if (intent.getBooleanExtra(EXTRA_STOP_LIGHT_ONLY, false) && !lightOnly &&
                    (monitoring || sosState != SosState.IDLE)) return START_NOT_STICKY
                stopMonitoringAndSelf()
                return START_NOT_STICKY
            }

            ACTION_CANCEL_SOS, ACTION_END_SOS -> {
                if (monitoring && lightOnly) return START_NOT_STICKY
                cancelSos(safe = intent.action == ACTION_END_SOS)
                if (!monitoring) serviceScope.launch {
                    // The sensor deadline may have elapsed during SOS. Keep the service
                    // alive for the user's optional check-in and its bounded SMS callback.
                    safeCheckInJob?.join()
                    if (!monitoring && sosState == SosState.IDLE) stopSelfResult(startId)
                }
                return START_NOT_STICKY
            }
        }
        if (sosState != SosState.IDLE) return START_NOT_STICKY
        if (intent == null || (intent.action != ACTION_START && intent.action != ACTION_START_LIGHT_ONLY)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val requestLightOnly = intent.action == ACTION_START_LIGHT_ONLY
        if (monitoring && requestLightOnly) return START_NOT_STICKY
        if (monitoring && lightOnly) {
            // Upgrade in place. No partial gesture, pending torch callback or fallback
            // deadline from the flashlight session may cross the arm boundary.
            stopSensing()
        }
        if (!monitoring) {
            lightOnly = requestLightOnly
            if (lightOnly) safeCheckInJob?.cancel()
            extendMonitoring = intent.getBooleanExtra(EXTRA_EXTEND_MONITORING, false)
            cameraPrepared = intent.getBooleanExtra(EXTRA_CAMERA_READY, false) && PermissionCoordinator.cameraGranted(this)
            locationPrepared = !lightOnly && intent.getBooleanExtra(EXTRA_LOCATION_READY, false) &&
                PermissionCoordinator.locationGranted(this) && getSystemService(LocationManager::class.java).isLocationEnabledCompat()
            microphonePrepared = !lightOnly && intent.getBooleanExtra(EXTRA_MICROPHONE_READY, false) && PermissionCoordinator.microphoneGranted(this)
            if (lightOnly && (!cameraPrepared || !flashlightController.isAvailable())) {
                SafetyRuntime.message.value = "Flashlight mode requires camera access and a phone with a flash."
                stopMonitoringAndSelf()
                return START_NOT_STICKY
            }
        }
        startMonitoring()
        return START_NOT_STICKY
    }

    private fun startMonitoring() {
        if (!PermissionCoordinator.notificationsGranted(this)) {
            SafetyRuntime.message.value = "Enable notifications so you can see and stop shake monitoring."
            stopMonitoringAndSelf()
            return
        }
        if (!monitoring) {
            try {
                startAsForeground()
            } catch (_: SecurityException) {
                if (lightOnly) { reportStartFailure(); return }
                cameraPrepared = false
                try { startAsForeground() } catch (_: SecurityException) {
                    microphonePrepared = false
                    try { startAsForeground() } catch (_: SecurityException) {
                        locationPrepared = false
                        try { startAsForeground() } catch (_: RuntimeException) { reportStartFailure(); return }
                    } catch (_: RuntimeException) { reportStartFailure(); return }
                } catch (_: RuntimeException) { reportStartFailure(); return }
            } catch (_: RuntimeException) { reportStartFailure(); return }
            if (!lightOnly && !::liveTracking.isInitialized) {
                liveTracking = LiveTrackingController(this, serviceScope)
                emergencyRecorder = EmergencyRecorder(this)
                quietController = EmergencyQuietController(this)
                photoController = EmergencyPhotoController(this)
            }
            gestureDetector.reset()
            monitoringStartedNanos = SystemClock.elapsedRealtimeNanos()
            val registered = accelerometerSource.start()
            if (!registered) {
                SafetyRuntime.message.value = "Shake monitoring could not access a working sensor. Check phone sensor privacy and try again."
                stopMonitoringAndSelf()
                return
            }
            monitoring = true
            SafetyRuntime.message.value = ""
            publishReadiness()
            permissionCheckJob?.cancel()
            permissionCheckJob = serviceScope.launch {
                while (isActive) {
                    delay(30_000L)
                    if (sensorWakeLock != null && (!sensorWakeLock!!.isHeld || MonitoringPolicy.fallbackExpired(fallbackStartedElapsed, SystemClock.elapsedRealtime()))) {
                        sensingEnded("The shake sensing wake lock ended. Open SafeShake to re-arm.")
                        if (sosState == SosState.IDLE) break
                    }
                    if (!PermissionCoordinator.notificationsGranted(this@SafetyMonitoringService)) {
                        SafetyRuntime.message.value = "Shake monitoring stopped because notifications were disabled."
                        stopMonitoringAndSelf()
                        break
                    }
                    if (cameraPrepared && !PermissionCoordinator.cameraGranted(this@SafetyMonitoringService)) {
                        if (lightOnly) {
                            sensingEnded("Camera access was removed. Allow camera access to restart the flashlight shortcut.")
                            break
                        }
                        cameraPrepared = false; photoController.cancel(); publishReadiness()
                        PhotoTransferRuntime.message.value = "Camera access was removed; calls and location alerts continue."
                    }
                    if (microphonePrepared && !PermissionCoordinator.microphoneGranted(this@SafetyMonitoringService)) {
                        microphonePrepared = false
                        publishReadiness()
                        emergencyRecorder.stop()
                        SafetyRuntime.message.value = "Microphone permission is missing. Audio stopped; disarm, enable permission and re-arm."
                    }
                    if (locationPrepared && !PermissionCoordinator.locationGranted(this@SafetyMonitoringService)) {
                        locationPrepared = false
                        publishReadiness()
                        liveTracking.end("stopped")
                        SafetyRuntime.message.value = "Location permission is missing. Sharing stopped; disarm, enable permission and re-arm."
                    }
                }
            }
            // Readiness is shown from the live service state. Keep the recording
            // result card for actual events so it cannot claim readiness after disarm.
            if (!lightOnly) RecordingRuntime.status.value =
                com.premraj.safeshake.recording.RecordingStatus(ready = microphonePrepared)
            settingsRepository.setArmed(!lightOnly)
        } else {
            updateArmedNotification()
        }
    }

    private fun reportStartFailure() {
        SafetyRuntime.message.value = if (lightOnly) "Android could not start the flashlight shortcut. Check camera access and try again."
            else "Android could not start Safety Mode. Open the app, check permissions and try arming again."
        stopSelf()
    }

    private fun prepareFallbackSensing(): Boolean = try {
        val power = getSystemService(PowerManager::class.java)
        sensorWakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:shake-monitoring").apply {
            setReferenceCounted(false)
            // A short cleanup grace keeps the processor awake long enough to disarm at the deadline.
            acquire(MonitoringPolicy.FALLBACK_SESSION_MS + 10_000L)
        }
        fallbackStartedElapsed = SystemClock.elapsedRealtime()
        fallbackLimitJob = serviceScope.launch {
            while (isActive) {
                delay(if (extendMonitoring) MonitoringPolicy.RENEW_AFTER_MS else MonitoringPolicy.FALLBACK_SESSION_MS)
                val lock = sensorWakeLock
                if (lock == null || !MonitoringPolicy.canRenew(extendMonitoring, monitoring, sensorReceiving, lock.isHeld)) {
                    sensingEnded("Shake monitoring ended. Open SafeShake to re-arm.")
                    break
                }
                // Renew only the existing service's non-reference-counted lease.
                val renewed = runCatching {
                    lock.acquire(MonitoringPolicy.FALLBACK_SESSION_MS + 10_000L)
                    lock.isHeld
                }.getOrDefault(false)
                if (!renewed) {
                    sensingEnded("Shake monitoring could not continue. Open SafeShake to re-arm.")
                    break
                }
                fallbackStartedElapsed = SystemClock.elapsedRealtime()
            }
        }
        true
    } catch (_: RuntimeException) { releaseSensing(); false }

    private fun releaseSensing() {
        fallbackLimitJob?.cancel(); fallbackLimitJob = null
        sensorWakeLock?.let { runCatching { if (it.isHeld) it.release() } }
        sensorWakeLock = null
    }

    private fun sensingEnded(reason: String) {
        if (!monitoring) return
        val keepSos = SosSessionPolicy.keepForegroundAfterSensorLoss(sosState)
        val message = if (keepSos) "Shake monitoring stopped. Your current SOS continues. Re-arm after it ends." else reason
        SafetyRuntime.message.value = message
        if (keepSos) {
            monitoring = false
            gestureResolutionJob?.cancel()
            accelerometerSource.stop()
            sensorStartupCpu.release()
            releaseSensing()
            settingsRepository.setArmed(false)
            publishReadiness()
        } else {
            stopMonitoringAndSelf()
        }
        postNotification(NotificationHelper.SAFETY_MODE_NOTIFICATION_ID,
            notificationHelper.monitoringStoppedNotification(message, lightOnly))
    }

    private fun publishReadiness() {
        val wakeUp = accelerometer?.isWakeUpSensor == true
        val prepared = monitoring || sosState != SosState.IDLE
        SafetyRuntime.lightOnly.value = monitoring && lightOnly
        SafetyRuntime.readiness.value = SafetyReadiness(
            monitoring = monitoring,
            locationPrepared = prepared && locationPrepared,
            microphonePrepared = prepared && microphonePrepared,
            cameraPrepared = prepared && !lightOnly && cameraPrepared,
            wakeUpSensor = wakeUp,
            sensorReceiving = monitoring && sensorReceiving,
            sensingMessage = when {
                !monitoring -> ""
                !sensorReceiving -> "Waiting for shake readings…"
                wakeUp -> "Wake-up shake sensor receiving readings. Test locked-screen gestures on this phone."
                lightOnly && extendMonitoring -> "Flashlight shortcut active until stopped. Higher battery use."
                lightOnly -> "The flashlight shortcut stops after 2 hours."
                extendMonitoring -> "Extended monitoring until disarmed. Higher battery use."
                else -> "Shake sensing ends after 2 hours. An ongoing SOS continues."
            },
            monitoringEndsAtEpochMs = if (monitoring && !wakeUp && !extendMonitoring) System.currentTimeMillis() +
                (MonitoringPolicy.FALLBACK_SESSION_MS - (SystemClock.elapsedRealtime() - fallbackStartedElapsed)).coerceAtLeast(0) else 0L,
        )
        if (monitoring) updateArmedNotification()
    }

    private fun startAsForeground() {
        val foregroundType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                (if (locationPrepared) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0) or
                (if (microphonePrepared) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) or
                (if (cameraPrepared) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            (if (locationPrepared) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0) or
                (if (Build.VERSION.SDK_INT >= 30 && microphonePrepared) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) or
                (if (Build.VERSION.SDK_INT >= 30 && cameraPrepared) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0)
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            NotificationHelper.SAFETY_MODE_NOTIFICATION_ID,
            if (lightOnly) notificationHelper.flashlightNotification(false, "")
            else notificationHelper.armedNotification(flashlightGestureEnabled, locationPrepared, microphonePrepared, cameraReady = cameraPrepared),
            foregroundType,
        )
    }

    private fun updateArmedNotification() {
        postNotification(
            NotificationHelper.SAFETY_MODE_NOTIFICATION_ID,
            if (lightOnly) notificationHelper.flashlightNotification(sensorReceiving, SafetyRuntime.readiness.value.sensingMessage)
            else notificationHelper.armedNotification(flashlightGestureEnabled, locationPrepared, microphonePrepared, SafetyRuntime.readiness.value.sensingMessage, cameraPrepared, sensorReceiving),
        )
    }

    private fun stopSensing() {
        monitoring = false
        releaseSensing()
        permissionCheckJob?.cancel()
        permissionCheckJob = null
        gestureResolutionJob?.cancel()
        gestureDetector.reset()
        gestureCpu.release()
        accelerometerSource.stop()
        sensorStartupCpu.release()
        flashlightController.turnOff()
        publishReadiness()
    }

    private fun stopMonitoringAndSelf() {
        cancelSos()
        stopSensing()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        serviceScope.launch {
            settingsRepository.setArmed(false)
            stopSelf()
        }
    }

    private fun onAcceleration(timestamp: Long, x: Float, y: Float, z: Float) {
        if (!monitoring || timestamp < monitoringStartedNanos || sosState != SosState.IDLE) return
        val reading = gestureDetector.process(timestamp, x, y, z)
        if (!reading.peakDetected && !reading.emergencyPeakDetected) return
        gestureResolutionJob?.cancel()
        if (reading.action == GestureAction.SOS) {
            // Retain the detector's follow-through suppression in flashlight mode.
            if (lightOnly) gestureCpu.release() else beginSosCountdown()
        } else if (gestureDetector.hasPendingResolution) {
            if (!gestureCpu.hold()) SafetyRuntime.message.value = "Android could not keep gesture processing awake. Check battery restrictions."
            scheduleGestureResolution(timestamp / 1_000_000L)
        } else gestureCpu.release()
    }

    private fun scheduleGestureResolution(lastPeakMs: Long) {
        gestureResolutionJob = serviceScope.launch {
            delay(GestureBurstInterpreter.BURST_IDLE_MS + 40L)
            // Only the latest peak's timer owns the CPU lease. Discard a late
            // light action after device suspension or delayed sensor delivery.
            if (gestureResolutionJob !== currentCoroutineContext()[Job]) return@launch
            try {
                val now = SystemClock.elapsedRealtime()
                val action = gestureDetector.resolveIdle(now)
                if (action == GestureAction.FLASHLIGHT && now - lastPeakMs <= GestureCpuLease.GESTURE_TIMEOUT_MS)
                    toggleFlashlight()
            } finally {
                gestureCpu.release()
            }
        }
    }

    private fun toggleFlashlight() {
        if (!monitoring || (!lightOnly && !flashlightGestureEnabled) || sosState != SosState.IDLE) return
        flashlightController.toggle().onFailure {
            val problem = if (!PermissionCoordinator.cameraGranted(this))
                "Allow Camera in Setup to use the flashlight."
            else it.message ?: "Flashlight unavailable or in use by another app."
            SafetyRuntime.message.value = if (lightOnly) problem else "$problem SOS monitoring remains armed."
        }
    }

    private fun beginSosCountdown() {
        if (lightOnly || !monitoring || sosState != SosState.IDLE) return
        if (!PermissionCoordinator.notificationsGranted(this)) {
            SafetyRuntime.message.value = "SOS was not started because required notifications are blocked. Enable them, then re-arm."
            stopMonitoringAndSelf()
            return
        }
        safeCheckInJob?.cancel()
        safeCheckInJob = null
        gestureResolutionJob?.cancel()
        gestureDetector.reset()
        callSummary = ""
        PhotoTransferRuntime.message.value = ""
        WhatsAppRuntime.message.value = ""
        com.premraj.safeshake.sharing.DirectAlertRuntime.message.value = ""
        gestureCpu.hold(GestureCpuLease.SOS_TIMEOUT_MS)
        sosState = SosState.COUNTDOWN
        if (sosQuietEnabled) queueQuietMode(start = true)
        val endsAt = System.currentTimeMillis() + SOS_COUNTDOWN_SECONDS * 1_000L
        settingsRepository.setSosState(SosState.COUNTDOWN, endsAt)
        vibrateSosRecognized()

        sosCountdownJob?.cancel()
        sosCountdownJob = serviceScope.launch {
            saveDeliveryStatus("")
            for (remaining in SOS_COUNTDOWN_SECONDS downTo 1) {
                if (!PermissionCoordinator.notificationsGranted(this@SafetyMonitoringService)) {
                    SafetyRuntime.message.value = "SOS countdown stopped because required notifications are blocked. Enable them and re-arm."
                    stopMonitoringAndSelf()
                    return@launch
                }
                postNotification(
                    NotificationHelper.SOS_NOTIFICATION_ID,
                    notificationHelper.sosCountdownNotification(remaining),
                )
                delay(1_000L)
            }
            activateSos()
        }
    }

    private fun activateSos() {
        if (lightOnly || sosState != SosState.COUNTDOWN) return
        if (!PermissionCoordinator.notificationsGranted(this)) {
            SafetyRuntime.message.value = "SOS countdown stopped because required notifications were blocked. Enable them and re-arm."
            stopMonitoringAndSelf()
            return
        }
        sosState = SosState.ACTIVE
        serviceScope.launch { settingsRepository.setSosState(SosState.ACTIVE) }
        postNotification(
            NotificationHelper.SOS_NOTIFICATION_ID,
            notificationHelper.sosActiveNotification(),
        )
        startLocalAlarm()
        startContactAlert()
    }

    private fun saveDeliveryStatus(summary: String, link: String = "") {
        deliveryBody = summary
        deliveryLink = link
        deliverySummary = listOf(summary, callSummary).filter { it.isNotBlank() }.joinToString(" ")
        deliveryUpdates.trySend(DeliveryUpdate(deliverySummary, link))
    }

    private suspend fun remainingContacts(original: List<TrustedContact>): List<TrustedContact> =
        SosSessionPolicy.remaining(original, ContactRepository(this).contacts.first())

    private fun startContactAlert() {
        alertJob?.cancel()
        alertJob = serviceScope.launch {
            val settings = attemptSafetyAction { settingsRepository.settings.first() }
                ?: com.premraj.safeshake.data.AppSettings()
            val contacts = attemptSafetyAction { ContactRepository(this@SafetyMonitoringService).contacts.first() }.orEmpty()
            sosContacts = contacts
            val primary = contacts.firstOrNull { it.phoneValid }
            // Phone-call request is never blocked by GPS, network or camera work.
            if (settings.sosCallEnabled) launch {
                callSummary = if (primary == null) "Call unavailable: add a primary trusted contact."
                else EmergencyCallController(this@SafetyMonitoringService).call(primary.phone).message
                saveDeliveryStatus(deliveryBody, deliveryLink)
            }
            // Each recording owns a separate late-bound destination. Local recording
            // can start immediately while the encrypted session store is opening.
            val audioSession = AtomicReference<TrackingSession?>()
            val sharing = async {
                if (settings.liveTrackingEnabled && settings.sosLocationEnabled && locationPrepared)
                    attemptSafetyAction { liveTracking.start(settings.trackingEndpoint) }
                        ?.also { if (settings.recordingEnabled && settings.recordingBackupEnabled) audioSession.set(it) }
                else null
            }
            val location = async {
                if (locationPrepared && settings.sosLocationEnabled)
                    attemptSafetyAction { EmergencyLocationManager(this@SafetyMonitoringService).getBestLocation() }
                else null
            }
            launch {
                attemptSafetyAction(onFailure = { SafetyRuntime.message.value = "Audio unavailable. Other SOS actions continue." }) {
                    emergencyRecorder.start(microphonePrepared, settings.recordingEnabled, audioSession::get)
                    if (settings.recordingBackupEnabled && settings.recordingEnabled && sharing.await() == null) {
                        SafetyRuntime.message.value = "Audio backup unavailable. Any recording stays on this phone."
                    }
                }
            }
            // A first SMS uses an available recent fix; waiting for new GPS never delays it.
            launch {
                attemptSafetyAction(onFailure = { saveDeliveryStatus("SMS request failed. Check phone SMS access, default SIM and carrier service.") }) {
                    val recent = if (locationPrepared && settings.sosLocationEnabled)
                        attemptSafetyAction { EmergencyLocationManager(this@SafetyMonitoringService).getRecentLocation() } else null
                    val initialLink = withTimeoutOrNull(1_000L) { sharing.await()?.viewLink }
                    val dispatcher = EmergencyAlertDispatcher(this@SafetyMonitoringService)
                    val (result, update) = SosSessionPolicy.sendInOrder(
                        initial = { submitted ->
                            val result = if (settings.sosSmsEnabled) {
                                saveDeliveryStatus("Sending initial SOS SMS…", recent?.mapsLink().orEmpty())
                                dispatcher.sendSmsAlerts(remainingContacts(contacts), EmergencyMessage.build(recent, initialLink), submitted)
                            } else AlertDeliveryResult(problem = "Automatic SMS is off. Open Safety setup to enable it.")
                            saveDeliveryStatus(result.summary(), recent?.mapsLink().orEmpty())
                            result
                        },
                        followUp = {
                            val best = SosLocationUpdatePolicy.best(recent, location.await())
                            val finalLink = withTimeoutOrNull(1_000L) { sharing.await()?.viewLink }
                            if (SosLocationUpdatePolicy.useful(recent, best, initialLink, finalLink)
                                && settingsRepository.settings.first().sosSmsEnabled) {
                                val recipients = remainingContacts(contacts)
                                currentCoroutineContext().ensureActive()
                                if (recipients.isEmpty()) AlertDeliveryResult(problem = "Skipped after contact removal.")
                                else dispatcher.sendSmsAlerts(recipients, EmergencyMessage.build(best, finalLink, update = true))
                            } else null
                        },
                    )
                    val best = SosLocationUpdatePolicy.best(recent, location.await())
                    val summary = when {
                        update != null -> "Initial ${result.summary()} GPS update ${update.summary()}"
                        best != null -> "${result.summary()} ${best.description()}"
                        else -> result.summary()
                    }
                    saveDeliveryStatus(summary, best?.mapsLink().orEmpty())
                    val currentPhone = remainingContacts(contacts).firstOrNull()?.phone
                    ensureActive()
                    postNotification(NotificationHelper.SOS_NOTIFICATION_ID,
                        notificationHelper.sosActiveNotification(deliverySummary, currentPhone))
                }
            }
            // The configured gateway sends a separate initial alert to opted-in contacts.
            if (settings.directAlertsEnabled) launch {
                attemptSafetyAction(onFailure = { com.premraj.safeshake.sharing.DirectAlertRuntime.message.value = "Direct alert could not be queued. Check pairings, server and storage." }) {
                    val session = sharing.await()
                    if (session == null) com.premraj.safeshake.sharing.DirectAlertRuntime.message.value = "Direct alerts need an active configured live-sharing session."
                    else {
                        com.premraj.safeshake.sharing.DirectAlertRuntime.message.value = "Direct SOS notification queued for paired contacts."
                        com.premraj.safeshake.sharing.DirectAlertWorker.queue(this@SafetyMonitoringService, session, contacts.map { it.id })
                    }
                }
            }
            if (settings.whatsappEnabled && contacts.none { it.whatsappEligible }) {
                WhatsAppRuntime.message.value = "WhatsApp skipped. No eligible contact has opted in."
            } else if (settings.whatsappEnabled) launch {
                attemptSafetyAction(onFailure = { WhatsAppRuntime.message.value = "WhatsApp could not be queued. Check sender setup and phone storage." }) {
                    val session = sharing.await()
                    if (session == null) WhatsAppRuntime.message.value = "WhatsApp unavailable: configure live sharing and prepare location before arming."
                    else {
                        val fix = location.await()
                        WhatsAppRuntime.message.value = "Automatic WhatsApp alert queued. No unlock or Send action is needed during SOS."
                        com.premraj.safeshake.sharing.WhatsAppAlertWorker.queue(this@SafetyMonitoringService, session,
                            contacts.filter { it.whatsappEligible }.map { it.phone }, settings.whatsappTransport, fix)
                    }
                }
            }
            if (settings.photoEnabled) launch {
                attemptSafetyAction(onFailure = { PhotoTransferRuntime.message.value = "Photo action could not finish. Check Saved photos and sharing setup; calls and messages continue." }) {
                    val fix = location.await()
                    val detail = LocationDetails.withAddress(this@SafetyMonitoringService, fix)
                    ensureActive()
                    photoCapturing = true
                    flashlightController.turnOff()
                    try {
                        PhotoTransferRuntime.message.value = "Capturing one GPS photo…"
                        val result = photoController.capture(cameraPrepared, detail, detail?.addressLine)
                        PhotoTransferRuntime.message.value = result.message
                        val photo = result.photo
                        val session = if (settings.photoBackupEnabled && photo != null) sharing.await() else null
                        if (photo != null && session != null) {
                            withContext(Dispatchers.IO) {
                                PhotoTransferStore(this@SafetyMonitoringService).put(PhotoTransfer(photo.id, photo.createdAt, session,
                                    whatsappRequested = settings.whatsappEnabled,
                                    whatsappTransport = settings.whatsappTransport,
                                    recipients = contacts.filter { it.whatsappEligible }.map { it.phone },
                                    directRequested = settings.directAlertsEnabled, directRecipientIds = contacts.map { it.id }))
                            }
                            PhotoTransferRuntime.message.value = "GPS photo saved; private-link upload is queued."
                            PhotoTransferWorker.enqueue(this@SafetyMonitoringService, photo.id)
                        }
                    } finally { photoCapturing = false }
                }
            }
        }
        val dispatch = alertJob
        dispatch?.invokeOnCompletion { serviceScope.launch { if (alertJob === dispatch) gestureCpu.release() } }
    }

    private fun cancelSos(safe: Boolean = false) {
        if (lightOnly || !::liveTracking.isInitialized) return
        emergencyRecorder.stop()
        photoController.cancel()
        val wasActive = sosState == SosState.ACTIVE
        val wasCountdown = sosState == SosState.COUNTDOWN
        val original = sosContacts
        sosContacts = emptyList()
        if (wasActive) liveTracking.end(if (safe) "safe" else "stopped")
        alertJob?.cancel()
        alertJob = null
        sosCountdownJob?.cancel()
        sosCountdownJob = null
        gestureCpu.release()
        stopLocalAlarm()
        queueQuietMode(start = false)
        sosState = SosState.IDLE
        settingsRepository.setSosState(SosState.IDLE)
        if (!monitoring) publishReadiness()
        gestureDetector.reset()
        safeCheckInJob?.cancel()
        safeCheckInJob = serviceScope.launch {
            if (wasActive) saveDeliveryStatus("${if (safe) "You marked I'm safe." else "SOS stopped without a safe check-in."} Any SMS already submitted cannot be recalled.")
            else if (wasCountdown) saveDeliveryStatus("SOS countdown cancelled before activation.")
            if (wasActive && safe) {
                val settings = settingsRepository.settings.first()
                if (settings.safeSmsEnabled && settings.sosSmsEnabled) {
                    val contacts = remainingContacts(original)
                    val result = EmergencyAlertDispatcher(this@SafetyMonitoringService).sendSmsAlerts(contacts,
                        "SafeShake check-in: I marked I'm safe and ended my SOS. Please contact me directly to confirm. Automated message requested by me.")
                    if (sosState == SosState.IDLE) saveDeliveryStatus("You marked I'm safe. Check-in ${result.summary()}")
                }
            }
        }
        NotificationManagerCompat.from(this).cancel(NotificationHelper.SOS_NOTIFICATION_ID)
    }

    private fun startLocalAlarm() {
        stopLocalAlarm()
        if (sosQuietEnabled) return
        if (sosSirenEnabled) {
            createSiren()
        }
        localAlarmJob = serviceScope.launch {
            while (isActive && sosState == SosState.ACTIVE) {
                if (sosSirenEnabled) {
                    runCatching { toneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 450) }
                }
                if (sosStrobeEnabled && !photoCapturing) {
                    flashlightController.setEnabled(true)
                    delay(180L)
                    flashlightController.setEnabled(false)
                    delay(220L)
                } else {
                    delay(650L)
                }
            }
        }
    }

    private fun createSiren() {
        if (sosQuietEnabled) return
        if (toneGenerator == null) toneGenerator = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull()
    }

    private fun stopLocalAlarm() {
        localAlarmJob?.cancel()
        localAlarmJob = null
        runCatching { toneGenerator?.stopTone() }
        runCatching { toneGenerator?.release() }
        toneGenerator = null
        flashlightController.turnOff()
    }

    private fun queueQuietMode(start: Boolean) {
        val previous = quietLifecycleJob
        quietLifecycleJob = serviceScope.launch(NonCancellable) {
            previous?.join()
            attemptSafetyAction(onFailure = {
                SafetyRuntime.message.value = "Sound settings could not be updated. Check phone volumes and Do Not Disturb."
            }) {
                if (start) {
                    val outcome = quietController.begin()
                    if (!outcome.active || outcome.message.contains("restrict")) SafetyRuntime.message.value = outcome.message
                } else {
                    val result = quietController.end()
                    if (result.contains("could not")) SafetyRuntime.message.value = result
                }
            }
        }
    }

    private fun postNotification(id: Int, notification: android.app.Notification) {
        val notificationDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (notificationDenied) return
        try {
            NotificationManagerCompat.from(this).notify(id, notification)
        } catch (_: SecurityException) {
            // Permission may be revoked between the explicit check and notify().
        }
    }

    private fun vibrateSosRecognized() {
        vibrate(VibrationEffect.createWaveform(longArrayOf(0, 180, 100, 320), -1))
    }

    private fun vibrate(effect: VibrationEffect) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(effect)
        } else {
            @Suppress("DEPRECATION")
            (getSystemService(VIBRATOR_SERVICE) as Vibrator).vibrate(effect)
        }
    }

    override fun onDestroy() {
        releaseSensing()
        if (::emergencyRecorder.isInitialized) emergencyRecorder.close()
        if (::photoController.isInitialized) photoController.close()
        if (::liveTracking.isInitialized) liveTracking.end("stopped")
        alertJob?.cancel()
        safeCheckInJob?.cancel()
        gestureResolutionJob?.cancel()
        sosCountdownJob?.cancel()
        stopLocalAlarm()
        if (::quietController.isInitialized) queueQuietMode(start = false)
        monitoring = false
        sosState = SosState.IDLE
        accelerometerSource.stop()
        sensorStartupCpu.release()
        publishReadiness()
        flashlightController.close()
        gestureCpu.release()
        settingsRepository.setArmed(false)
        settingsRepository.setSosState(SosState.IDLE)
        NotificationManagerCompat.from(this).cancel(NotificationHelper.SOS_NOTIFICATION_ID)
        deliveryUpdates.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.premraj.safeshake.action.START_SAFETY_MODE"
        const val ACTION_START_LIGHT_ONLY = "com.premraj.safeshake.action.START_LIGHT_ONLY"
        internal const val EXTRA_STOP_LIGHT_ONLY = "stop_light_only"
        const val EXTRA_LOCATION_READY = "location_ready"
        const val EXTRA_MICROPHONE_READY = "microphone_ready"
        const val EXTRA_EXTEND_MONITORING = "extend_monitoring"
        const val EXTRA_CAMERA_READY = "camera_ready"
        const val ACTION_STOP = "com.premraj.safeshake.action.STOP_SAFETY_MODE"
        const val ACTION_CANCEL_SOS = "com.premraj.safeshake.action.CANCEL_SOS"
        const val ACTION_END_SOS = "com.premraj.safeshake.action.END_SOS"
        const val ACTION_REQUEST_SOS = "com.premraj.safeshake.action.REQUEST_SOS"
        private const val SOS_COUNTDOWN_SECONDS = 5
    }
}

private fun LocationManager.isLocationEnabledCompat(): Boolean =
    androidx.core.location.LocationManagerCompat.isLocationEnabled(this)
