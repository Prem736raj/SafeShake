package com.premraj.safeshake.sharing

import android.content.Context
import androidx.work.*
import com.premraj.safeshake.BuildConfig
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.data.ContactRepository
import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.photo.PhotoVault
import com.premraj.safeshake.tracking.TrackingApi
import com.premraj.safeshake.tracking.TrackingHttpError
import com.premraj.safeshake.tracking.TrackingPolicy
import com.premraj.safeshake.tracking.TrackingStore
import com.premraj.safeshake.tracking.TrackingRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.async
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit

object PhotoTransferRuntime { val message = MutableStateFlow("") }

class PhotoTransferApi {
    suspend fun request(row: PhotoTransfer, jpeg: ByteArray? = null, canUpload: suspend () -> Boolean = { true }): Boolean = withContext(Dispatchers.IO) {
        val session = row.session
        require(TrackingPolicy.endpoint(session.endpoint, BuildConfig.DEBUG) != null)
        require(UUID.fromString(row.id).toString() == row.id)
        if (!row.deleting) {
            require(jpeg != null && jpeg.size in 4..(2 * 1024 * 1024))
            if (!canUpload()) return@withContext false
            val created = TrackingApi().create(session)
            if (created.getString("state") != "active") throw TrackingHttpError(409)
        }
        currentCoroutineContext().ensureActive()
        if (!row.deleting && !canUpload()) return@withContext false
        val connection = URL("${session.endpoint}/v1/sessions/${session.reader}/photos/${row.id}").openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false; connection.connectTimeout = 10_000; connection.readTimeout = 10_000
            connection.requestMethod = if (row.deleting) "DELETE" else "PUT"
            connection.setRequestProperty("Authorization", "Bearer ${session.writer}")
            if (!row.deleting) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "image/jpeg")
                connection.setRequestProperty("X-Captured-At", row.capturedAt.toString())
                connection.setFixedLengthStreamingMode(jpeg!!.size)
                currentCoroutineContext().ensureActive()
                if (!canUpload()) return@withContext false
                connection.outputStream.use {
                    currentCoroutineContext().ensureActive()
                    if (!canUpload()) return@withContext false
                    it.write(jpeg)
                }
            }
            if (connection.responseCode !in 200..299) throw TrackingHttpError(connection.responseCode)
            true
        } finally { connection.disconnect() }
    }
}

class PhotoTransferWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        var pending = false
        try {
            val store = PhotoTransferStore(applicationContext)
            val vault = PhotoVault(applicationContext)
            val repository = SettingsRepository(applicationContext)
            runCatching { vault.cleanup() }
            store.pruneExpired()
            val targetId = inputData.getString("photoId")
            for (id in store.list().filter { targetId == null || it.id == targetId }.map { it.id }) {
                var row = store.get(id) ?: continue
                try {
                    if (!row.deleting && row.uploadStopped) continue
                    if (!row.deleting && !row.uploaded && !locallyActive(row)) { store.markUploadStopped(id); continue }
                    val settings = repository.settings.first()
                    if (!row.deleting && !PhotoTransferPolicy.backupAllowed(row, settings)) {
                        // An interrupted upload may already exist remotely. Keep its original
                        // deletion credentials and send a tombstone instead of forgetting it.
                        if (row.uploaded) continue
                        store.requestDelete(id)
                        row = store.get(id) ?: continue
                    }
                    if (row.deleting) {
                        PhotoTransferApi().request(row)
                        store.remove(row.id)
                        PhotoTransferRuntime.message.value = "Shared photo removed from the server."
                    } else if (row.uploaded) {
                        notifyRecipients(row, store)
                    } else {
                        val bytes = runCatching { vault.read(row.id) }.getOrNull()
                        if (bytes == null) { store.requestDelete(row.id); pending = true; continue }
                        val uploaded = PhotoTransferApi().request(row, bytes) {
                            val current = store.get(id)
                            current != null && !current.deleting && locallyActive(current) && PhotoTransferPolicy.backupAllowed(current, repository.settings.first())
                        }
                        if (!uploaded) { pending = true; continue }
                        store.markUploaded(row.id)
                        PhotoTransferRuntime.message.value = "GPS photo uploaded to the private SOS link."
                        val current = store.get(id) ?: continue
                        if (current.deleting) {
                            PhotoTransferApi().request(current)
                            store.remove(id)
                            PhotoTransferRuntime.message.value = "Shared photo removed from the server."
                        } else notifyRecipients(current, store)
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: TrackingHttpError) {
                    if (error.status in listOf(400, 401, 403, 404, 409, 410, 413, 415, 422)) {
                        if (row.deleting && error.status == 410) store.remove(row.id)
                        else if (row.deleting) pending = true
                        else if (store.get(id)?.uploaded == true) {
                            store.markWhatsappAttempted(id); store.markDirectAttempted(id)
                        }
                        else store.markUploadStopped(id)
                        PhotoTransferRuntime.message.value = "Photo transfer unavailable or session closed. Local photo and original deletion credentials are kept; remote deletion may need a retry."
                    } else pending = true
                } catch (_: Exception) { pending = true }
            }
            if (pending) { PhotoTransferRuntime.message.value = "Reconnect to retry. Photo uploads require this SOS to remain active. Deletion can retry after SOS ends."; Result.retry() }
            else Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { PhotoTransferRuntime.message.value = "Photo transfer storage unavailable. Check phone storage."; Result.retry() }
    }

    private suspend fun sendWhatsApp(row: PhotoTransfer, store: PhotoTransferStore) {
        val current = store.get(row.id) ?: return
        val settings = SettingsRepository(applicationContext).settings.first()
        if (!PhotoTransferPolicy.whatsappAllowed(current, settings) || !locallyActive(current)) return
        currentCoroutineContext().ensureActive()
        val contacts = ContactRepository(applicationContext).contacts.first().filter { it.phone in current.recipients && it.whatsappOptIn }
        try {
            WhatsAppRuntime.message.value = WhatsAppGateway(applicationContext).send(current.session, contacts, current.id) {
                val latest = store.get(row.id)
                latest != null && locallyActive(latest) && PhotoTransferPolicy.whatsappAllowed(latest, SettingsRepository(applicationContext).settings.first())
            }
            store.markWhatsappAttempted(current.id)
        } catch (error: TrackingHttpError) {
            if (error.status in listOf(400, 401, 403, 404, 409, 410, 413, 415, 422)) {
                store.markWhatsappAttempted(current.id)
                WhatsAppRuntime.message.value = "WhatsApp photo unavailable or SOS link closed."
            } else throw error
        }
    }

    private suspend fun sendDirect(row: PhotoTransfer, store: PhotoTransferStore) {
        val current = store.get(row.id) ?: return
        val repository = SettingsRepository(applicationContext)
        if (!PhotoTransferPolicy.directAllowed(current, repository.settings.first()) || !locallyActive(current)) return
        currentCoroutineContext().ensureActive()
        try {
            DirectAlertRuntime.message.value = SafeShakeDirectApi(applicationContext).send(current.session, current.directRecipientIds, current.id) {
                val latest = store.get(row.id)
                latest != null && locallyActive(latest) && PhotoTransferPolicy.directAllowed(latest, repository.settings.first())
            }
            store.markDirectAttempted(row.id)
        } catch (error: TrackingHttpError) {
            if (error.status in listOf(400, 401, 403, 404, 409, 410, 413, 415, 422)) {
                store.markDirectAttempted(row.id)
                DirectAlertRuntime.message.value = "Direct photo alert unavailable or SOS link closed."
            } else throw error
        }
    }

    private suspend fun notifyRecipients(row: PhotoTransfer, store: PhotoTransferStore) = supervisorScope {
        val jobs = listOf(async { sendDirect(row, store) }, async { sendWhatsApp(row, store) })
        var failure: Exception? = null
        for (job in jobs) try { job.await() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { failure = error }
        failure?.let { throw it }
    }

    private fun locallyActive(row: PhotoTransfer): Boolean = TrackingRuntime.activeReader == row.session.reader &&
        TrackingRuntime.pendingEnds.stateFor(row.session.reader) == null && TrackingStore(applicationContext).sessions()
            .any { it.reader == row.session.reader && it.state == "active" }

    companion object {
        fun enqueue(context: Context, id: String) {
            val builder = OneTimeWorkRequestBuilder<PhotoTransferWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf("photoId" to id))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            if (android.os.Build.VERSION.SDK_INT >= 31) builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            WorkManager.getInstance(context).enqueueUniqueWork("gps-photo-transfer-$id", ExistingWorkPolicy.APPEND_OR_REPLACE, builder.build())
        }
    }
}

internal object PhotoTransferPolicy {
    fun backupAllowed(row: PhotoTransfer, settings: AppSettings): Boolean =
        !row.uploadStopped && settings.photoEnabled && settings.photoBackupEnabled && settings.liveTrackingEnabled &&
            settings.sosLocationEnabled && row.session.endpoint == settings.trackingEndpoint

    fun whatsappAllowed(row: PhotoTransfer, settings: AppSettings): Boolean =
        backupAllowed(row, settings) && settings.whatsappEnabled && settings.whatsappTransport == row.whatsappTransport && row.uploaded && !row.deleting &&
            row.whatsappRequested && !row.whatsappAttempted

    fun directAllowed(row: PhotoTransfer, settings: AppSettings): Boolean =
        backupAllowed(row, settings) && settings.directAlertsEnabled && row.uploaded && !row.deleting &&
            row.directRequested && !row.directAttempted
}
