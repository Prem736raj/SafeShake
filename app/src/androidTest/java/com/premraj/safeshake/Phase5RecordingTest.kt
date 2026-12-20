package com.premraj.safeshake

import android.Manifest
import android.content.Intent
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.recording.*
import com.premraj.safeshake.service.SafetyMonitoringService
import com.premraj.safeshake.tracking.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class Phase5RecordingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val vault get() = RecordingVault(context)
    private val fakeMp4 = byteArrayOf(0,0,0,16,102,116,121,112,77,52,65,32,0,0,0,0)
    private fun id() = UUID.randomUUID().toString()
    private fun session(endpoint: String = "http://localhost:8787") = TrackingSession(endpoint, TrackingPolicy.token(), TrackingPolicy.token(), System.currentTimeMillis() + TrackingPolicy.SESSION_MS)
    private fun readRemote(item: SavedRecording): Int {
        val saved = item.backup!!
        val connection = URL("${saved.endpoint}/v1/audio/${item.id}").openConnection() as HttpURLConnection
        return try { connection.setRequestProperty("Authorization", "Bearer ${saved.reader}"); connection.connectTimeout=5000; connection.readTimeout=5000; connection.responseCode } finally { connection.disconnect() }
    }
    @Test fun aRecordingAndBackupDefaultOff() = runBlocking {
        val settings = SettingsRepository(context).settings.first()
        assertFalse(settings.recordingEnabled); assertFalse(settings.recordingBackupEnabled)
    }
    @Test fun bVaultRoundTripAuthenticatesAudioAndAllowsDeletionOfDamagedClip() {
        val clip = SavedRecording(id(), System.currentTimeMillis(), 1000, fakeMp4.size, session(), "pending")
        try {
            vault.save(clip, fakeMp4)
            val encoded = File(context.noBackupFilesDir, "recordings/${clip.id}.ssa")
            assertFalse(String(encoded.readBytes()).contains(clip.backup!!.writer))
            val restored = RecordingVault(context).read(clip.id)
            assertArrayEquals(fakeMp4, restored.second); assertEquals(clip, restored.first)
            val damaged = encoded.readBytes(); damaged[damaged.lastIndex] = (damaged.last().toInt() xor 1).toByte(); encoded.writeBytes(damaged)
            assertTrue(runCatching { vault.read(clip.id) }.isFailure)
            assertEquals("corrupt", vault.list().first { it.id == clip.id }.backupState)
            vault.delete(clip.id); assertFalse(encoded.exists())
        } finally { if (vault.list().any { it.id == clip.id }) vault.delete(clip.id); vault.completeDelete(clip.id) }
    }
    @Test fun cRetentionRemovesOldClipsAndInterruptedTempsButKeepsActiveTemp() {
        val expired = SavedRecording(id(), System.currentTimeMillis() - RecordingPolicy.RETENTION_MS - 1000, 1000, fakeMp4.size)
        vault.save(expired, fakeMp4)
        val orphan = File(context.noBackupFilesDir, "recordings/${id()}.part").apply { writeBytes(fakeMp4) }
        val activeId = id(); val active = vault.temp(activeId).apply { writeBytes(fakeMp4) }
        try { vault.cleanup(); assertFalse(orphan.exists()); assertTrue(active.exists()); assertFalse(vault.list().any { it.id == expired.id }) }
        finally { vault.discardTemp(activeId) }
    }
    @Test fun dMissingPreparationDoesNotOpenMicrophone() = runBlocking {
        val recorder = EmergencyRecorder(context)
        try { recorder.start(prepared = false, enabled = true)
            val status = withTimeout(5000) { RecordingRuntime.status.first { it.message.contains("Recording unavailable") } }
            assertFalse(status.active)
        } finally { recorder.close() }
    }
    @Test fun eVisibleArmingPreparesMicrophoneAndBackgroundSosProducesDecodableAudio() = runBlocking<Unit> {
        val repository = SettingsRepository(context); val original = repository.settings.first()
        val before = vault.list().map { it.id }.toSet()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        repository.setRecordingEnabled(true); repository.setRecordingBackupEnabled(false)
        repository.setSosSirenEnabled(false); repository.setSosStrobeEnabled(false); repository.setSosSmsEnabled(false)
        repository.setSosLocationEnabled(false); repository.setLiveTrackingEnabled(false)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity -> ContextCompat.startForegroundService(activity,
                    Intent(activity, SafetyMonitoringService::class.java).setAction(SafetyMonitoringService.ACTION_START)
                        .putExtra(SafetyMonitoringService.EXTRA_MICROPHONE_READY, true)) }
                withTimeout(5000) { repository.settings.first { it.isArmed } }
                assertFalse(RecordingRuntime.status.value.active)
                assertTrue(RecordingRuntime.activeTemps.isEmpty())
                val dump = instrumentation.uiAutomation.executeShellCommand("dumpsys activity services ${context.packageName}")
                val serviceText = android.os.ParcelFileDescriptor.AutoCloseInputStream(dump).bufferedReader().use { it.readText() }
                assertTrue(serviceText, serviceText.contains("40000080") || serviceText.contains("1073741952"))
                scenario.moveToState(Lifecycle.State.CREATED)
                context.startService(Intent(context, SafetyMonitoringService::class.java).setAction(SafetyMonitoringService.ACTION_REQUEST_SOS))
                // The cold emulator codec pipeline can take much longer than a physical phone.
                val status = withTimeout(60000) { RecordingRuntime.status.first { it.active || it.message.contains("could not start") || it.message.contains("silenced") } }
                assertTrue(status.message, status.active)
                delay(2200)
                context.startService(Intent(context, SafetyMonitoringService::class.java).setAction(SafetyMonitoringService.ACTION_END_SOS))
                withTimeout(30000) { RecordingRuntime.status.first { !it.active && it.message.contains("saved") } }
                val clip = vault.list().first { it.id !in before }
                assertTrue(clip.durationMs >= 1000); assertTrue(clip.bytes > 100)
                val file = vault.playback(clip.id); val extractor = MediaExtractor()
                try { extractor.setDataSource(file.absolutePath); assertEquals(1, extractor.trackCount)
                    val format = extractor.getTrackFormat(0); assertEquals("audio/mp4a-latm", format.getString(MediaFormat.KEY_MIME)); assertTrue(format.getLong(MediaFormat.KEY_DURATION) > 0)
                } finally { extractor.release(); file.delete() }
                vault.delete(clip.id)
                context.startService(Intent(context, SafetyMonitoringService::class.java).setAction(SafetyMonitoringService.ACTION_STOP))
                withTimeout(5000) { repository.settings.first { !it.isArmed } }
            }
        } finally {
            runCatching { context.startService(Intent(context, SafetyMonitoringService::class.java).setAction(SafetyMonitoringService.ACTION_STOP)) }
            repository.setRecordingEnabled(original.recordingEnabled); repository.setRecordingBackupEnabled(original.recordingBackupEnabled)
            repository.setSosSirenEnabled(original.sosSirenEnabled); repository.setSosStrobeEnabled(original.sosStrobeEnabled); repository.setSosSmsEnabled(original.sosSmsEnabled)
            repository.setSosLocationEnabled(original.sosLocationEnabled); repository.setLiveTrackingEnabled(original.liveTrackingEnabled)
            vault.list().filter { it.id !in before }.forEach { vault.delete(it.id) }; vault.clearPlayback()
        }
    }
    @Test fun fOfflineBackupAndRemoteDeletionRetryWithoutRestoringLocalAudio() = runBlocking {
        val repository = SettingsRepository(context); val originalSettings = repository.settings.first(); val original = originalSettings.recordingBackupEnabled
        repository.setRecordingBackupEnabled(true)
        val clip = SavedRecording(id(), System.currentTimeMillis(), 1000, fakeMp4.size, session("http://localhost:8788"), "pending")
        val online = clip.copy(backup = clip.backup!!.copy(endpoint = "http://localhost:8787"))
        try {
            repository.setTrackingEndpoint(clip.backup!!.endpoint); repository.setRecordingBackupEnabled(true)
            vault.save(clip, fakeMp4)
            val worker = TestListenableWorkerBuilder<RecordingBackupWorker>(context).build()
            assertEquals(ListenableWorker.Result.retry(), worker.doWork())
            assertEquals("pending", vault.read(clip.id).first.backupState)
            repository.setTrackingEndpoint(online.backup!!.endpoint); repository.setRecordingBackupEnabled(true)
            vault.save(online, fakeMp4); assertEquals(ListenableWorker.Result.success(), worker.doWork())
            assertEquals("uploaded", vault.read(clip.id).first.backupState); assertEquals(200, readRemote(online))
            vault.delete(clip.id); assertFalse(vault.list().any { it.id == clip.id }); assertTrue(vault.pendingDeletes().any { it.id == clip.id })
            assertEquals(ListenableWorker.Result.success(), worker.doWork()); assertEquals(404, readRemote(online))
            assertFalse(vault.pendingDeletes().any { it.id == clip.id })
        } finally { repository.setTrackingEndpoint(originalSettings.trackingEndpoint); repository.setLiveTrackingEnabled(originalSettings.liveTrackingEnabled); repository.setRecordingBackupEnabled(original); if (vault.list().any { it.id == clip.id }) vault.delete(clip.id); vault.completeDelete(clip.id) }
    }
    @Test fun gDisabledBackupCancelsQueuedUpload() = runBlocking {
        SettingsRepository(context).setRecordingBackupEnabled(false)
        val clip = SavedRecording(id(), System.currentTimeMillis(), 1000, fakeMp4.size, session(), "pending")
        try { vault.save(clip, fakeMp4); TestListenableWorkerBuilder<RecordingBackupWorker>(context).build().doWork(); assertEquals("cancelled", vault.read(clip.id).first.backupState) }
        finally { vault.delete(clip.id); vault.completeDelete(clip.id) }
    }
}
