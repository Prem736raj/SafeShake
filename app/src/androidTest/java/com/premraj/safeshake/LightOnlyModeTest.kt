package com.premraj.safeshake

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.premraj.safeshake.core.SafetyRuntime
import com.premraj.safeshake.data.ContactRepository
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.emergency.SosState
import com.premraj.safeshake.service.SafetyMonitoringService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LightOnlyModeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val repository = SettingsRepository(context)

    private fun command(action: String) = Intent(context, SafetyMonitoringService::class.java).setAction(action)

    private suspend fun withLightOnly(check: suspend (ActivityScenario<MainActivity>) -> Unit) {
        // Even if the SOS guard regresses, this fixture cannot dial, alert or capture.
        assumeTrue("Use a disposable Android emulator", Build.HARDWARE in setOf("ranchu", "goldfish"))
        val initial = repository.settings.first()
        assumeTrue("Use an idle, clean test installation", !initial.isArmed && initial.sosState == SosState.IDLE &&
            !SafetyRuntime.readiness.value.monitoring && initial.flashlightGestureEnabled &&
            !initial.sosSmsEnabled && !initial.sosCallEnabled && !initial.sosLocationEnabled && !initial.sosQuietEnabled &&
            !initial.sosSirenEnabled && !initial.sosStrobeEnabled && !initial.recordingEnabled && !initial.photoEnabled &&
            !initial.liveTrackingEnabled && !initial.whatsappEnabled && !initial.directAlertsEnabled &&
            ContactRepository(context).contacts.first().isEmpty())
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    ContextCompat.startForegroundService(activity, command(SafetyMonitoringService.ACTION_START_LIGHT_ONLY)
                        .putExtra(SafetyMonitoringService.EXTRA_CAMERA_READY, true)
                        .putExtra(SafetyMonitoringService.EXTRA_EXTEND_MONITORING, true))
                }
                withTimeout(10_000) {
                    SafetyRuntime.lightOnly.first { it }
                    SafetyRuntime.readiness.first { it.monitoring && it.sensorReceiving }
                }
                assertFalse(repository.settings.first().isArmed)
                assertFalse(SafetyRuntime.readiness.value.locationPrepared)
                assertFalse(SafetyRuntime.readiness.value.microphonePrepared)
                check(scenario)
            } finally {
                scenario.onActivity { it.startService(command(SafetyMonitoringService.ACTION_STOP)) }
                withTimeout(5_000) {
                    SafetyRuntime.lightOnly.first { !it }
                    SafetyRuntime.readiness.first { !it.monitoring && !it.sensorReceiving }
                    repository.settings.first { !it.isArmed && it.sosState == SosState.IDLE }
                }
            }
        }
    }

    @Test fun directSosRequestCannotStartCountdownInLightOnlyMode() = runBlocking<Unit> {
        withLightOnly { scenario ->
            scenario.onActivity { it.startService(command(SafetyMonitoringService.ACTION_REQUEST_SOS)) }
            instrumentation.waitForIdleSync()
            // Observe for an unexpected transition instead of accepting an initial idle snapshot.
            val unexpected = withTimeoutOrNull(1_500) {
                repository.settings.first { it.isArmed || it.sosState != SosState.IDLE }
            }
            assertNull("A flashlight shortcut must never trigger SOS", unexpected)
            assertTrue(SafetyRuntime.lightOnly.value)
            assertTrue(SafetyRuntime.readiness.value.monitoring)
        }
    }

    @Test fun explicitArmPromotesLightOnlyMonitoringAndStopClearsBothModes() = runBlocking<Unit> {
        withLightOnly { scenario ->
            scenario.onActivity { activity ->
                ContextCompat.startForegroundService(activity, command(SafetyMonitoringService.ACTION_START)
                    .putExtra(SafetyMonitoringService.EXTRA_CAMERA_READY, false)
                    .putExtra(SafetyMonitoringService.EXTRA_EXTEND_MONITORING, false))
            }
            withTimeout(10_000) {
                repository.settings.first { it.isArmed }
                SafetyRuntime.lightOnly.first { !it }
                SafetyRuntime.readiness.first { it.monitoring && it.sensorReceiving }
            }
            assertEquals(SosState.IDLE, repository.settings.first().sosState)
            assertTrue(repository.settings.first().isArmed)
        }
    }
}
