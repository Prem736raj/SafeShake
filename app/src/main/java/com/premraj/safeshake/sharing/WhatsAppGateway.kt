package com.premraj.safeshake.sharing

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.premraj.safeshake.BuildConfig
import com.premraj.safeshake.data.TrustedContact
import com.premraj.safeshake.data.ContactRepository
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.tracking.TrackingApi
import com.premraj.safeshake.tracking.TrackingPolicy
import com.premraj.safeshake.tracking.TrackingSession
import com.premraj.safeshake.tracking.TrackingHttpError
import com.premraj.safeshake.tracking.TrackingStore
import com.premraj.safeshake.tracking.TrackingRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object WhatsAppRuntime { val message = MutableStateFlow("") }

/** The installation key is origin-bound; the Meta access token never belongs in the app. */
class GatewayCredentialStore(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, "notification-gateway.enc"))
    fun save(endpoint: String, value: String) = synchronized(lock) {
        require(TrackingPolicy.endpoint(endpoint, BuildConfig.DEBUG) != null)
        require(GatewayPolicy.validKey(value))
        val json = JSONObject().put("endpoint", endpoint).put("key", value)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val bytes = cipher.iv + cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        val output = file.startWrite()
        try { output.write(bytes); file.finishWrite(output) } catch (error: Exception) { file.failWrite(output); throw error }
    }
    fun read(endpoint: String): String? = synchronized(lock) {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return@synchronized null
        val bytes = file.openRead().use { it.readBytes() }; require(bytes.size in 29..4096)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12))) }
        val json = JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        json.getString("key").takeIf { json.getString("endpoint") == endpoint && GatewayPolicy.validKey(it) }
    }
    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keys.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    companion object { private val lock = Any(); private const val ALIAS = "safeshake_notification_gateway_v1" }
}

data class WhatsAppSenderStatus(val ready: Boolean, val state: String, val transport: String)

class WhatsAppGateway(private val context: Context) {
    suspend fun senderStatus(endpoint: String): WhatsAppSenderStatus = withContext(Dispatchers.IO) {
        require(TrackingPolicy.endpoint(endpoint, BuildConfig.DEBUG) != null)
        val key = GatewayCredentialStore(context).read(endpoint) ?: return@withContext WhatsAppSenderStatus(false, "key_missing", "unconfigured")
        val connection = URL("$endpoint/v1/whatsapp/status").openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false; connection.connectTimeout = 8_000; connection.readTimeout = 8_000
            connection.setRequestProperty("X-Alert-Gateway-Key", key)
            currentCoroutineContext().ensureActive()
            if (connection.responseCode !in 200..299) throw TrackingHttpError(connection.responseCode)
            val data = readResponse(connection)
            val transport = data.optString("transport")
            require(transport in setOf("cloud_api", "linked_device"))
            if (data.opt("requiresTransport") != true)
                return@withContext WhatsAppSenderStatus(false, "gateway_update_required", transport)
            WhatsAppSenderStatus(data.optBoolean("ready"), data.optString("state"), transport)
        } finally { connection.disconnect() }
    }

    suspend fun send(session: TrackingSession, contacts: List<TrustedContact>, photoId: String? = null,
        location: com.premraj.safeshake.core.EmergencyLocation? = null, canSend: suspend () -> Boolean = { true }): String = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val key = GatewayCredentialStore(context).read(session.endpoint)
            ?: return@withContext "WhatsApp not configured: save the notification gateway key for this server."
        require(TrackingPolicy.endpoint(session.endpoint, BuildConfig.DEBUG) != null)
        fun live() = session.expiresAt > System.currentTimeMillis() && TrackingRuntime.activeReader == session.reader &&
            TrackingRuntime.pendingEnds.stateFor(session.reader) == null
        if (!canSend() || !live()) return@withContext "WhatsApp skipped because this SOS is no longer active."
        if (contacts.none { it.whatsappOptIn && WhatsAppSharePolicy.recipientDigits(it.phone) != null })
            return@withContext "WhatsApp skipped. No opted-in international contact is available."
        val remote = TrackingApi().create(session)
        if (remote.getString("state") != "active") return@withContext "WhatsApp unavailable: SOS link is no longer active."
        val status = senderStatus(session.endpoint)
        if (status.state == "gateway_update_required")
            return@withContext "Update the SafeShake server before using automatic WhatsApp."
        if (!status.ready) throw TrackingHttpError(503)
        suspend fun payload(): JSONObject? {
            currentCoroutineContext().ensureActive()
            if (!canSend() || !live()) return null
            val settings = SettingsRepository(context).settings.first()
            if (!settings.whatsappEnabled || settings.whatsappTransport != status.transport || !settings.liveTrackingEnabled ||
                !settings.sosLocationEnabled || settings.trackingEndpoint != session.endpoint) return null
            if (TrackingStore(context).sessions().none {
                it.reader == session.reader && it.writer == session.writer && it.endpoint == session.endpoint && it.state == "active"
            }) return null
            val photo = photoId?.let { PhotoTransferStore(context).get(it) }
            if (photoId != null && (photo == null || photo.session.reader != session.reader || !PhotoTransferPolicy.whatsappAllowed(photo, settings))) return null
            val transport = photo?.whatsappTransport ?: session.whatsappTransport
            if (transport != status.transport) return null
            val requested = contacts.filter { it.whatsappOptIn }.map { it.phone }.toSet()
            val recipients = ContactRepository(context).contacts.first().filter {
                it.phone in requested && it.whatsappOptIn && it.phoneValid && it.phone.startsWith('+') && (photo == null || it.phone in photo.recipients)
            }.mapNotNull { WhatsAppSharePolicy.recipientDigits(it.phone)?.let { digits -> "+$digits" } }.distinct().take(5)
            if (recipients.isEmpty() || !canSend() || !live()) return null
            return JSONObject().put("transport", transport).put("recipients", JSONArray(recipients)).apply {
                if (photoId != null) put("photoId", photoId)
                if (location != null && TrackingPolicy.usableFix(location.timestampEpochMs, System.currentTimeMillis())) put("point",
                    JSONObject().put("latitude", location.latitude).put("longitude", location.longitude)
                        .put("accuracyMeters", location.accuracyMeters).put("timestampEpochMs", location.timestampEpochMs))
            }
        }
        if (payload() == null) return@withContext "WhatsApp skipped: the SOS ended, sender changed, contact was removed or sharing was disabled."
        val connection = URL("${session.endpoint}/v1/sessions/${session.reader}/whatsapp").openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false; connection.connectTimeout = 10_000; connection.readTimeout = 30_000
            connection.requestMethod = "POST"; connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer ${session.writer}")
            connection.setRequestProperty("X-Alert-Gateway-Key", key)
            connection.setChunkedStreamingMode(8192)
            // Connecting can block; validate again after connection and immediately
            // before writing. The OS lock screen is never opened or automated.
            connection.outputStream.use { output ->
                val body = payload() ?: return@withContext "WhatsApp skipped: consent or SOS state changed while connecting."
                currentCoroutineContext().ensureActive()
                output.write(body.toString().toByteArray(Charsets.UTF_8))
            }
            val status = connection.responseCode
            if (status >= 500 || status == 429) throw TrackingHttpError(status)
            if (status == 409) return@withContext "WhatsApp stopped. Check the sender account, SOS and photo status before re-arming."
            if (status !in 200..299) return@withContext "WhatsApp gateway rejected the request ($status). Check sender/link, allowlist and access key."
            val response = readResponse(connection)
            val results = response.optJSONArray("results") ?: return@withContext "WhatsApp request submitted; delivery is not confirmed."
            val statuses = (0 until results.length()).map {
                val item = results.getJSONObject(it)
                if (item.optString("status") == "already_attempted") item.optString("previousStatus") else item.optString("status")
            }
            val skipped = statuses.count { it == "not_allowed" }
            val detail = if (skipped > 0) ", $skipped outside the server allowlist" else ""
            val unknown = statuses.count { it !in listOf("accepted", "failed", "not_allowed") }
            "WhatsApp: ${statuses.count { it == "accepted" }} sender-accepted, ${statuses.count { it == "failed" }} failed$detail, $unknown unconfirmed. Delivery is not confirmed."
        } finally { connection.disconnect() }
    }

    private suspend fun readResponse(connection: HttpURLConnection): JSONObject = connection.inputStream.use { input ->
        val output = java.io.ByteArrayOutputStream(); val buffer = ByteArray(1024)
        while (true) { currentCoroutineContext().ensureActive(); val n = input.read(buffer); if (n < 0) break
            require(output.size() + n <= 8192); output.write(buffer, 0, n) }
        JSONObject(String(output.toByteArray(), Charsets.UTF_8))
    }
}
