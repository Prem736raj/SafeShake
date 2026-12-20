package com.premraj.safeshake

import android.Manifest
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.emergency.EmergencyAlertDispatcher
import com.premraj.safeshake.service.SafetyMonitoringService
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase3SmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun freshInstallHasNoAutomaticSmsOrLocationSharing() = runBlocking {
        val settings = SettingsRepository(context).settings.first()
        assertFalse(settings.sosSmsEnabled)
        assertFalse(settings.sosLocationEnabled)
    }

    @Test fun emptyContactsNeverDispatchSms() = runBlocking {
        val result = EmergencyAlertDispatcher(context).sendSmsAlerts(emptyList(), "Test only")
        assertEquals(0, result.sentCount)
        assertEquals(0, result.unknownCount)
        assertTrue(result.problem!!.contains("No trusted contacts"))
    }

    @Test fun visibleArmingStartsLocationForegroundServiceAndDisarmClearsState() = runBlocking {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_FINE_LOCATION)
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val repository = SettingsRepository(context)
            try {
                scenario.onActivity { activity ->
                    ContextCompat.startForegroundService(activity, Intent(activity, SafetyMonitoringService::class.java)
                        .setAction(SafetyMonitoringService.ACTION_START)
                        .putExtra(SafetyMonitoringService.EXTRA_LOCATION_READY, true))
                }
                withTimeout(5_000L) { repository.settings.first { it.isArmed } }
                val dump = instrumentation.uiAutomation.executeShellCommand("dumpsys activity services ${context.packageName}")
                val text = android.os.ParcelFileDescriptor.AutoCloseInputStream(dump).bufferedReader().use { it.readText() }
                assertTrue(text.contains("isForeground=true"))
                // API 36 prefixes the hexadecimal types field with 0x; API 34 did not.
                assertTrue(text, text.contains("types=40000008") || text.contains("types=0x40000008") ||
                    text.contains("foregroundServiceType=0x40000008") || text.contains("foregroundServiceType=1073741832") ||
                    (Build.VERSION.SDK_INT < 34 && (text.contains("types=0x8") || text.contains("types=8") ||
                        text.contains("foregroundServiceType=0x8") || text.contains("foregroundServiceType=8"))))
            } finally {
                // An assertion failure must not leave this location-only service armed for later tests.
                scenario.onActivity { it.startService(Intent(it, SafetyMonitoringService::class.java).setAction(SafetyMonitoringService.ACTION_STOP)) }
                withTimeout(5_000L) { repository.settings.first { !it.isArmed } }
            }
            assertFalse(repository.settings.first().isArmed)
        }
    }
}
