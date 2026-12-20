package com.premraj.safeshake

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.premraj.safeshake.core.EmergencyCallController
import com.premraj.safeshake.core.EmergencyQuietController
import com.premraj.safeshake.core.PermissionCoordinator
import com.premraj.safeshake.data.SettingsRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HandsFreeRegressionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun shell(command: String): String = android.os.ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }

    @Test fun directCallRejectsDialCommandsWithoutOpeningAnotherApp() {
        val result = EmergencyCallController(context).call("*21*123456789#")
        assertFalse(result.requested)
        assertTrue(result.message.contains("phone number"))
    }

    @Test fun missingPhonePermissionReturnsASetupResultWithoutRequestingPermission() {
        val granted = PermissionCoordinator.callGranted(context)
        try {
            if (granted) instrumentation.uiAutomation.revokeRuntimePermission(context.packageName, Manifest.permission.CALL_PHONE)
            val result = EmergencyCallController(context).call("+12025550123")
            assertFalse(result.requested)
            assertTrue(result.message.contains("Setup"))
        } finally {
            if (granted) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CALL_PHONE)
        }
    }

    @Test fun enablingQuietDisablesSirenAndStrobeAndCanBeReversed() = runBlocking {
        val repository = SettingsRepository(context)
        val original = repository.settings.first()
        try {
            repository.setSosSirenEnabled(true)
            repository.setSosStrobeEnabled(true)
            repository.setSosQuietEnabled(true)
            val quiet = repository.settings.first()
            assertTrue(quiet.sosQuietEnabled)
            assertFalse(quiet.sosSirenEnabled)
            assertFalse(quiet.sosStrobeEnabled)
        } finally {
            repository.setSosQuietEnabled(original.sosQuietEnabled)
            repository.setSosSirenEnabled(original.sosSirenEnabled)
            repository.setSosStrobeEnabled(original.sosStrobeEnabled)
        }
    }

    @Test fun quietModeMutesAndRestoresMediaAndRemovesItsRecoveryRecord() = runBlocking {
        val manager = context.getSystemService(NotificationManager::class.java)
        val access = manager.isNotificationPolicyAccessGranted
        val audio = context.getSystemService(AudioManager::class.java)
        val controller = EmergencyQuietController(context)
        val streams = listOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_ALARM, AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION)
        val original = streams.associateWith { audio.getStreamVolume(it) }
        try {
            shell("cmd notification allow_dnd ${context.packageName}")
            delay(300)
            assertTrue(PermissionCoordinator.quietAccessGranted(context))
            // Keep the alarm above its minimum so DND's reported zero cannot hide a
            // failure to restore the underlying index. Restore the fixture in finally.
            val alarmMinimum = if (android.os.Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(AudioManager.STREAM_ALARM) else 0
            val alarmFixture = (alarmMinimum + 2).coerceAtMost(audio.getStreamMaxVolume(AudioManager.STREAM_ALARM))
            audio.setStreamVolume(AudioManager.STREAM_ALARM, alarmFixture, 0)
            val expected = streams.associateWith { audio.getStreamVolume(it) }
            val outcome = controller.begin()
            assertTrue(outcome.message, outcome.active)
            for (stream in streams) {
                val minimum = if (android.os.Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(stream) else 0
                assertTrue("Muted stream $stream", audio.getStreamVolume(stream) <= minimum)
            }
            val restored = controller.end()
            assertTrue(restored, restored.contains("restored"))
            for (stream in streams) assertEquals("Restored stream $stream", expected.getValue(stream), audio.getStreamVolume(stream))
            assertFalse(context.getSharedPreferences("emergency_quiet_recovery", Context.MODE_PRIVATE).contains("sound_snapshot"))
        } finally {
            controller.end()
            for (stream in streams) audio.setStreamVolume(stream, original.getValue(stream), 0)
            if (!access) shell("cmd notification disallow_dnd ${context.packageName}")
        }
    }
}
