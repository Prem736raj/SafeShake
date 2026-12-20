package com.premraj.safeshake.recording

import android.content.Context
import androidx.work.*
import com.premraj.safeshake.tracking.TrackingApi
import com.premraj.safeshake.tracking.TrackingHttpError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import com.premraj.safeshake.data.SettingsRepository
import java.util.concurrent.TimeUnit

class RecordingBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val vault = RecordingVault(applicationContext)
        var retry = false
        val now = System.currentTimeMillis()
        try {
            vault.cleanup()
            for (item in vault.pendingDeletes()) {
                try { RecordingBackupApi().delete(item); vault.completeDelete(item.id) }
                catch (error: TrackingHttpError) {
                    if (error.status in listOf(401, 404, 410)) vault.completeDelete(item.id) else retry = true
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { retry = true }
            }
            for (item in vault.list().filter { it.backupState == "pending" }) {
                val session = item.backup ?: continue
                val settings = SettingsRepository(applicationContext).settings.first()
                if (!settings.recordingBackupEnabled || settings.trackingEndpoint != session.endpoint) { vault.markBackup(item.id, "cancelled"); continue }
                if (session.expiresAt <= now) { vault.markBackup(item.id, "expired"); continue }
                try {
                    val audio = vault.read(item.id).second
                    TrackingApi().create(session)
                    val current = SettingsRepository(applicationContext).settings.first()
                    if (!current.recordingBackupEnabled || current.trackingEndpoint != session.endpoint) { vault.markBackup(item.id, "cancelled"); continue }
                    if (vault.list().none { it.id == item.id && it.backupState == "pending" }) continue
                    RecordingBackupApi().upload(item, audio)
                    vault.markBackup(item.id, "uploaded")
                } catch (error: TrackingHttpError) {
                    if (error.status in listOf(400, 401, 409, 410, 413, 415, 422)) vault.markBackup(item.id, "unavailable") else retry = true
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { retry = true }
            }
            return if (retry) Result.retry() else Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { return Result.retry() }
    }
    companion object {
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<RecordingBackupWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork("audio-backup", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
        fun ensureCleanup(context: Context) {
            val request = PeriodicWorkRequestBuilder<RecordingBackupWorker>(12, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("audio-retention", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
