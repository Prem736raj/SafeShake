package com.premraj.safeshake.sharing

import android.content.Context
import androidx.work.*
import com.premraj.safeshake.photo.PhotoVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Retention/retries only. This worker never opens a camera or starts an SOS. */
class PhotoMaintenanceWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            cleanup(applicationContext)
            Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { Result.retry() }
    }

    companion object {
        fun cleanup(context: Context) {
            // Run independent cleanup steps even if one store has a problem.
            val local = runCatching { PhotoVault(context).cleanup() }
            val cache = runCatching { PhotoSharing.cleanup(context) }
            val transfers = runCatching {
                val store = PhotoTransferStore(context)
                store.pruneExpired()
                store.list().filter { it.deleting || (!it.uploadStopped && (!it.uploaded || (it.whatsappRequested && !it.whatsappAttempted) || (it.directRequested && !it.directAttempted))) }
                    .forEach { PhotoTransferWorker.enqueue(context, it.id) }
            }
            local.getOrThrow(); cache.getOrThrow(); transfers.getOrThrow()
        }
        fun ensureCleanup(context: Context) {
            val request = PeriodicWorkRequestBuilder<PhotoMaintenanceWorker>(1, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("gps-photo-retention", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
