package com.premraj.safeshake.tracking

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.TimeUnit

data class TrackingStatus(val message: String = "", val link: String = "", val acknowledgedAt: Long = 0)
object TrackingRuntime {
    @Volatile var activeReader: String? = null
    internal val pendingEnds = PendingTrackingEnds()
    val status = MutableStateFlow(TrackingStatus())
}

/** Only closes sessions; never starts a location service or replays locations after process death. */
class TrackingRetryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = TrackingStore(applicationContext)
        var retry = false
        try {
            store.pruneExpired()
            TrackingRuntime.pendingEnds.pruneExpired()
            for (saved in store.sessions()) {
                if (saved.state == "active" && saved.reader == TrackingRuntime.activeReader) continue
                // end() releases foreground ownership before its IO write finishes.
                // Honor the user's safe choice instead of racing it with an abandoned-session stop.
                store.end(saved.reader, TrackingRuntime.pendingEnds.stateFor(saved.reader) ?: "stopped")
                val session = store.sessions().firstOrNull { it.reader == saved.reader } ?: continue
                try {
                    val api = TrackingApi()
                    api.create(session)
                    api.update(session)
                    store.remove(session.reader)
                    TrackingRuntime.pendingEnds.complete(session.reader)
                    if (TrackingRuntime.activeReader == null) TrackingRuntime.status.value = TrackingStatus("Location sharing ended (${session.state}).")
                } catch (error: TrackingHttpError) {
                    if (error.status in listOf(400, 401, 409, 410)) {
                        store.remove(session.reader)
                        TrackingRuntime.pendingEnds.complete(session.reader)
                    } else retry = true
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { retry = true }
            }
            if (retry && TrackingRuntime.activeReader == null) TrackingRuntime.status.value = TrackingStatus("Sharing stopped on this phone. Remote closure pending internet; links expire within 2 hours.")
            return if (retry) Result.retry() else Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { return Result.retry() }
    }
    companion object {
        fun restorePendingStatus(context: Context) {
            try {
                val sessions = TrackingStore(context).sessions()
                if (sessions.isNotEmpty() && TrackingRuntime.activeReader == null) {
                    TrackingRuntime.status.value = TrackingStatus("Previous sharing is stopped on this phone. Remote closure pending; reconnect or retry from Settings. Links expire within 2 hours.")
                }
            } catch (_: Exception) {
                TrackingRuntime.status.value = TrackingStatus("Sharing retry storage unavailable. Previously issued links expire within 2 hours.")
            }
        }
        fun ensureRecovery(context: Context) {
            val work = PeriodicWorkRequestBuilder<TrackingRetryWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("tracking-recovery", ExistingPeriodicWorkPolicy.KEEP, work)
        }
        fun enqueue(context: Context, delayed: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<TrackingRetryWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .setInitialDelay(if (delayed) 30 else 0, TimeUnit.SECONDS).build()
            // APPEND_OR_REPLACE preserves a request queued while another worker is finishing.
            WorkManager.getInstance(context).enqueueUniqueWork("tracking-close", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
