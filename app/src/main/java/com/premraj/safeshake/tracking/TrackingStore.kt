package com.premraj.safeshake.tracking

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.premraj.safeshake.core.EmergencyLocation
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class TrackingSession(
    val endpoint: String, val reader: String, val writer: String, val expiresAt: Long,
    val state: String = "active", val sequence: Long = 0, val point: EmergencyLocation? = null,
    val directRequested: Boolean = false, val directRecipientIds: List<String> = emptyList(), val directAttempted: Boolean = false,
    val whatsappRequested: Boolean = false, val whatsappRecipients: List<String> = emptyList(), val whatsappAttempted: Boolean = false,
    val whatsappTransport: String = "cloud_api",
    val whatsappPoint: EmergencyLocation? = null,
) {
    val viewLink get() = "$endpoint/track#$reader"
}

/** Tokens and the single queued fix are encrypted; one lock coordinates workers and the service. */
class TrackingStore(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, "tracking.enc"))
    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (keys.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun sessions(): List<TrackingSession> = synchronized(lock) { read().filter { it.expiresAt > System.currentTimeMillis() } }
    fun pruneExpired() = synchronized(lock) {
        val rows = read()
        val retained = rows.filter { it.expiresAt > System.currentTimeMillis() }
        if (retained.size != rows.size) write(retained)
    }
    fun edit(change: (List<TrackingSession>) -> List<TrackingSession>) = synchronized(lock) {
        val now = System.currentTimeMillis()
        write(change(read().filter { it.expiresAt > now }))
    }
    fun add(session: TrackingSession) = edit { sessions ->
        require(sessions.size < 32) { "Too many pending sessions. Connect to close them first." }
        sessions + session
    }
    fun end(reader: String, state: String) = edit { sessions -> sessions.map {
        if (it.reader == reader && it.state == "active") it.copy(state = state, point = null) else it
    } }
    fun remove(reader: String) = edit { sessions -> sessions.filterNot { it.reader == reader } }
    fun queue(reader: String, point: EmergencyLocation) = edit { sessions -> sessions.map {
        if (it.reader == reader && it.state == "active") it.copy(sequence = it.sequence + 1, point = point) else it
    } }
    private fun read(): List<TrackingSession> {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return emptyList()
        val bytes = file.openRead().use { it.readBytes() }
        require(bytes.size >= 29)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        val array = JSONArray(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        return (0 until array.length()).map { index ->
            val json = array.getJSONObject(index)
            val p = json.optJSONObject("point")
            TrackingSession(json.getString("endpoint"), json.getString("reader"), json.getString("writer"), json.getLong("expiresAt"),
                json.getString("state"), json.getLong("sequence"), p?.let { EmergencyLocation(it.getDouble("latitude"), it.getDouble("longitude"), it.getDouble("accuracyMeters").toFloat(), it.getLong("timestampEpochMs"), true) },
                json.optBoolean("directRequested"), json.optJSONArray("directRecipientIds")?.let { ids -> (0 until ids.length()).map { ids.getString(it) }.take(5) }.orEmpty(), json.optBoolean("directAttempted"),
                json.optBoolean("whatsappRequested"), json.optJSONArray("whatsappRecipients")?.let { ids -> (0 until ids.length()).map { ids.getString(it) }.take(5) }.orEmpty(), json.optBoolean("whatsappAttempted"), json.optString("whatsappTransport", "cloud_api"),
                json.optJSONObject("whatsappPoint")?.let { EmergencyLocation(it.getDouble("latitude"), it.getDouble("longitude"), it.getDouble("accuracyMeters").toFloat(), it.getLong("timestampEpochMs"), true) })
        }
    }
    private fun write(sessions: List<TrackingSession>) {
        val array = JSONArray()
        sessions.forEach { session -> array.put(JSONObject().put("endpoint", session.endpoint).put("reader", session.reader).put("writer", session.writer)
            .put("directRequested", session.directRequested).put("directRecipientIds", JSONArray(session.directRecipientIds.take(5))).put("directAttempted", session.directAttempted)
            .put("whatsappRequested", session.whatsappRequested).put("whatsappRecipients", JSONArray(session.whatsappRecipients.take(5))).put("whatsappAttempted", session.whatsappAttempted).put("whatsappTransport", session.whatsappTransport)
            .put("whatsappPoint", session.whatsappPoint?.json())
            .put("expiresAt", session.expiresAt).put("state", session.state).put("sequence", session.sequence).put("point", session.point?.json())) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val bytes = cipher.iv + cipher.doFinal(array.toString().toByteArray(Charsets.UTF_8))
        val stream = file.startWrite()
        try { stream.write(bytes); file.finishWrite(stream) } catch (error: Exception) { file.failWrite(stream); throw error }
    }
    companion object {
        private val lock = Any()
        private const val ALIAS = "safeshake_tracking_v1"
    }
}

internal fun EmergencyLocation.json(): JSONObject = JSONObject().put("latitude", latitude).put("longitude", longitude)
    .put("accuracyMeters", accuracyMeters.toDouble()).put("timestampEpochMs", timestampEpochMs)
