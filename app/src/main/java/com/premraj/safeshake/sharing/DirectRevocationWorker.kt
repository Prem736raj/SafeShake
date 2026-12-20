package com.premraj.safeshake.sharing

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Replays encrypted removal requests only; never creates a sender or starts capture. */
class DirectRevocationWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        val result = SafeShakeDirectApi(applicationContext).retryRevocations()
        val message = when {
            result.pendingCount == 0 && result.removedCount > 0 -> "SafeShake Direct contact removals confirmed."
            result.pendingCount == 0 -> null
            result.retryable -> "Direct contact removal pending. Alerts to these contacts stay blocked locally; reconnect to finish server removal."
            else -> "Direct contact removal still pending on the server. Check server access, then retry Stop alerts."
        }
        if (message != null) DirectAlertRuntime.message.value = message
        if (result.retryable) Result.retry() else Result.success()
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: IOException) { Result.retry() }
    catch (_: Exception) {
        DirectAlertRuntime.message.value = "Direct contact removal could not read its saved credentials. Check phone storage and server setup."
        Result.failure()
    }

    companion object {
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<DirectRevocationWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork("direct-contact-revocations", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
