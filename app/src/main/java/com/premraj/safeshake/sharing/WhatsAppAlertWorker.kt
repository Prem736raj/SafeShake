package com.premraj.safeshake.sharing

import android.content.Context
import androidx.work.*
import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.data.ContactRepository
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.tracking.TrackingSession
import com.premraj.safeshake.tracking.TrackingStore
import com.premraj.safeshake.tracking.TrackingHttpError
import com.premraj.safeshake.tracking.TrackingRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Network retry of an authorized SOS. Never launches WhatsApp or asks for Send/unlock. */
class WhatsAppAlertWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        var pending = false
        try {
            val store = TrackingStore(applicationContext)
            val repository = SettingsRepository(applicationContext)
            for (session in store.sessions().filter { it.whatsappRequested && !it.whatsappAttempted }.sortedByDescending { it.expiresAt }) {
                fun finish() = store.edit { rows -> rows.map { if (it.reader == session.reader) it.copy(whatsappAttempted = true) else it } }
                if (!WhatsAppDeliveryPolicy.initialAllowed(session, repository.settings.first(), System.currentTimeMillis(),
                    TrackingRuntime.activeReader == session.reader, TrackingRuntime.pendingEnds.stateFor(session.reader) != null)) { finish(); continue }
                try {
                    val contacts = ContactRepository(applicationContext).contacts.first().filter { it.phone in session.whatsappRecipients && it.whatsappOptIn }
                    WhatsAppRuntime.message.value = WhatsAppGateway(applicationContext).send(session, contacts, location = session.whatsappPoint ?: session.point) {
                        val current = store.sessions().firstOrNull { it.reader == session.reader }
                        current != null && WhatsAppDeliveryPolicy.initialAllowed(current, repository.settings.first(), System.currentTimeMillis(),
                            TrackingRuntime.activeReader == current.reader, TrackingRuntime.pendingEnds.stateFor(current.reader) != null)
                    }
                    finish()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: TrackingHttpError) {
                    if (error.status in listOf(400, 401, 403, 404, 409, 410, 413, 415, 422)) {
                        finish(); WhatsAppRuntime.message.value = "WhatsApp sender rejected the alert or SOS ended. Check setup before re-arming."
                    } else pending = true
                } catch (_: Exception) { pending = true }
            }
            if (pending) { WhatsAppRuntime.message.value = "Automatic WhatsApp pending. Retrying while the SOS is active; check internet and the linked sender."; Result.retry() }
            else Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { WhatsAppRuntime.message.value = "WhatsApp retry storage unavailable. Check phone storage."; Result.retry() }
    }
    companion object {
        suspend fun queue(context: Context, session: TrackingSession, recipients: List<String>, transport: String, point: com.premraj.safeshake.core.EmergencyLocation? = null) = withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            TrackingStore(context).edit { rows -> rows.map {
                if (it.reader == session.reader && it.state == "active") it.copy(whatsappRequested = true,
                    whatsappRecipients = recipients.distinct().take(5), whatsappAttempted = false, whatsappTransport = transport, whatsappPoint = point) else it
            } }
            currentCoroutineContext().ensureActive(); enqueue(context)
        }
        fun enqueue(context: Context) {
            val builder = OneTimeWorkRequestBuilder<WhatsAppAlertWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            if (android.os.Build.VERSION.SDK_INT >= 31) builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            WorkManager.getInstance(context).enqueueUniqueWork("sos-whatsapp-initial", ExistingWorkPolicy.REPLACE, builder.build())
        }
    }
}

internal object WhatsAppDeliveryPolicy {
    fun initialAllowed(session: TrackingSession, settings: AppSettings, now: Long, ownedByActiveSos: Boolean = true, stopping: Boolean = false): Boolean =
        ownedByActiveSos && !stopping && session.whatsappRequested && !session.whatsappAttempted && session.state == "active" && session.expiresAt > now &&
            settings.whatsappEnabled && settings.whatsappTransport == session.whatsappTransport && settings.liveTrackingEnabled &&
            settings.sosLocationEnabled && session.endpoint == settings.trackingEndpoint
}
