package com.premraj.safeshake

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.testing.TestListenableWorkerBuilder
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.recording.*
import com.premraj.safeshake.tracking.TrackingPolicy
import com.premraj.safeshake.tracking.TrackingSession
import com.premraj.safeshake.ui.ServerSetupChecks
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class UiAudioRegressionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val vault get() = RecordingVault(context)
    private val media = byteArrayOf(0, 0, 0, 16, 102, 116, 121, 112, 77, 52, 65, 32, 0, 0, 0, 0)
    private fun id() = UUID.randomUUID().toString()

    @Test fun configuredServerCapabilityCheckAcceptsTheAndroidTrackingAndAudioContract() = runBlocking {
        val status = ServerSetupChecks.check("http://localhost:8787")
        assertEquals(status.message, "http://localhost:8787", status.origin)
        assertTrue(status.message, status.tracking)
        assertTrue(status.message, status.audio)
    }

    @Test fun corruptDeletionDoesNotBlockOtherClipsOrPendingDeletes() {
        val badId = id(); val goodId = id(); val localId = id()
        val session = TrackingSession("http://localhost:8788", TrackingPolicy.token(), TrackingPolicy.token(), System.currentTimeMillis() + TrackingPolicy.SESSION_MS)
        val broken = File(context.noBackupFilesDir, "recordings/$badId.delete").apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        try {
            vault.save(SavedRecording(goodId, System.currentTimeMillis(), 1000, media.size, session, "pending"), media)
            vault.delete(goodId)
            vault.save(SavedRecording(localId, System.currentTimeMillis(), 1000, media.size), media)
            vault.cleanup()
            assertArrayEquals(media, vault.read(localId).second)
            assertTrue(vault.pendingDeletes().any { it.id == goodId })
            assertTrue(vault.blockedDeletionCount() > 0)
            val anotherId = id()
            vault.save(SavedRecording(anotherId, System.currentTimeMillis(), 1000, media.size), media)
            vault.delete(anotherId)
        } finally {
            if (vault.list().any { it.id == localId }) vault.delete(localId)
            vault.completeDelete(goodId)
            broken.delete(); File(broken.path + ".corrupt").delete()
        }
    }

    @Test fun deletingAClipRemovesAllItsMaterializedPlaybackCopies() {
        val clipId = id()
        vault.save(SavedRecording(clipId, System.currentTimeMillis(), 1000, media.size), media)
        val first = vault.playback(clipId); val second = vault.playback(clipId)
        vault.delete(clipId)
        assertFalse(first.exists()); assertFalse(second.exists())
    }

    @Test fun changingServerRequiresFreshConsentAndCancelsOldDestinationUploads() = runBlocking {
        val repository = SettingsRepository(context); val original = repository.settings.first(); val clipId = id()
        val previous = TrackingSession("http://localhost:8788", TrackingPolicy.token(), TrackingPolicy.token(), System.currentTimeMillis() + TrackingPolicy.SESSION_MS)
        try {
            repository.setTrackingEndpoint(previous.endpoint)
            repository.setSosLocationEnabled(true); repository.setLiveTrackingEnabled(true)
            repository.setRecordingEnabled(true); repository.setRecordingBackupEnabled(true)
            vault.save(SavedRecording(clipId, System.currentTimeMillis(), 1000, media.size, previous, "pending"), media)
            repository.setTrackingEndpoint("http://localhost:8789")
            val changed = repository.settings.first()
            assertFalse(changed.liveTrackingEnabled); assertFalse(changed.recordingBackupEnabled)
            repository.setLiveTrackingEnabled(true); repository.setRecordingBackupEnabled(true)
            TestListenableWorkerBuilder<RecordingBackupWorker>(context).build().doWork()
            assertEquals("cancelled", vault.read(clipId).first.backupState)
        } finally {
            if (vault.list().any { it.id == clipId }) vault.delete(clipId)
            vault.completeDelete(clipId)
            repository.setTrackingEndpoint(original.trackingEndpoint)
            repository.setSosLocationEnabled(original.sosLocationEnabled); repository.setLiveTrackingEnabled(original.liveTrackingEnabled)
            repository.setRecordingEnabled(original.recordingEnabled); repository.setRecordingBackupEnabled(original.recordingBackupEnabled)
        }
    }
}
