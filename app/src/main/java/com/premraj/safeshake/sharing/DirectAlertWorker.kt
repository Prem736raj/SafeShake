package com.premraj.safeshake.sharing

import android.content.Context
import androidx.work.*
import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.tracking.TrackingHttpError
import com.premraj.safeshake.tracking.TrackingSession
import com.premraj.safeshake.tracking.TrackingStore
import com.premraj.safeshake.tracking.TrackingRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

object DirectAlertRuntime { val message = MutableStateFlow("") }

/** Retries a previously authorized SOS only; never starts sensing/location/camera capture. */
class DirectAlertWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        var pending = false
        try {
            val store = TrackingStore(applicationContext)
            val repository = SettingsRepository(applicationContext)
            for (session in store.sessions().filter { it.directRequested && !it.directAttempted }.sortedByDescending { it.expiresAt }) {
                fun finish() = store.edit { rows -> rows.map { if (it.reader == session.reader) it.copy(directAttempted = true) else it } }
                val settings = repository.settings.first()
                if (!DirectDeliveryPolicy.initialAllowed(session, settings, System.currentTimeMillis(),
                    TrackingRuntime.activeReader, TrackingRuntime.pendingEnds.stateFor(session.reader))) { finish(); continue }
                try {
                    currentCoroutineContext().ensureActive()
                    DirectAlertRuntime.message.value = SafeShakeDirectApi(applicationContext).send(session, session.directRecipientIds) {
                        val current = store.sessions().firstOrNull { it.reader == session.reader }
                        current != null && DirectDeliveryPolicy.initialAllowed(current, repository.settings.first(), System.currentTimeMillis(),
                            TrackingRuntime.activeReader, TrackingRuntime.pendingEnds.stateFor(current.reader))
                    }
                    finish()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: TrackingHttpError) {
                    if (error.status in listOf(400, 401, 403, 404, 409, 410, 413, 415, 422)) {
                        finish(); DirectAlertRuntime.message.value = "Direct alert unavailable or SOS link closed. Check pairings and server setup."
                    } else pending = true
                } catch (_: Exception) { pending = true }
            }
            if (pending) {
                DirectAlertRuntime.message.value = "Direct alert pending. Retrying while this SOS stays active and the link is valid."
                Result.retry()
            } else Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { DirectAlertRuntime.message.value = "Direct alert storage unavailable. Check phone storage."; Result.retry() }
    }

    companion object {
        suspend fun queue(context: Context, session: TrackingSession, contactIds: List<String>) = withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            TrackingStore(context).edit { rows -> rows.map {
                if (it.reader == session.reader && it.state == "active")
                    it.copy(directRequested = true, directRecipientIds = contactIds.distinct().take(5), directAttempted = false) else it
            } }
            currentCoroutineContext().ensureActive()
            enqueue(context)
        }
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<DirectAlertWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork("safeshake-direct-initial", ExistingWorkPolicy.REPLACE, request)
        }
    }
}

internal object DirectDeliveryPolicy {
    fun initialAllowed(session: TrackingSession, settings: AppSettings, now: Long, activeReader: String?, pendingEnd: String?): Boolean =
        activeReader == session.reader && pendingEnd == null && session.directRequested && !session.directAttempted &&
            session.state == "active" && session.expiresAt > now &&
            settings.directAlertsEnabled && settings.liveTrackingEnabled && settings.sosLocationEnabled && session.endpoint == settings.trackingEndpoint
}
