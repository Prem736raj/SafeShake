package com.premraj.safeshake.sharing

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.premraj.safeshake.tracking.TrackingSession
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class PhotoTransfer(val id: String, val capturedAt: Long, val session: TrackingSession,
    val uploaded: Boolean = false, val deleting: Boolean = false,
    val whatsappRequested: Boolean = false, val recipients: List<String> = emptyList(), val whatsappAttempted: Boolean = false,
    val uploadStopped: Boolean = false,
    val directRequested: Boolean = false, val directRecipientIds: List<String> = emptyList(), val directAttempted: Boolean = false,
    val whatsappTransport: String = "cloud_api")

/** Keeps the original deletion credentials encrypted even after the live session ends. */
class PhotoTransferStore(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, "photo-transfers.enc"))
    fun list(): List<PhotoTransfer> = synchronized(lock) { read().filter { it.session.expiresAt > System.currentTimeMillis() } }
    fun get(id: String): PhotoTransfer? = list().firstOrNull { it.id == id }
    fun pruneExpired() = synchronized(lock) {
        if (read().any { it.session.expiresAt <= System.currentTimeMillis() }) edit { it }
    }
    fun put(row: PhotoTransfer) = edit { rows -> rows.filterNot { it.id == row.id } + row }
    fun markUploaded(id: String) = edit { rows -> rows.map { if (it.id == id) it.copy(uploaded = true) else it } }
    fun markUploadStopped(id: String) = edit { rows -> rows.map { if (it.id == id) it.copy(uploadStopped = true) else it } }
    fun markWhatsappAttempted(id: String) = edit { rows -> rows.map { if (it.id == id) it.copy(whatsappAttempted = true) else it } }
    fun markDirectAttempted(id: String) = edit { rows -> rows.map { if (it.id == id) it.copy(directAttempted = true) else it } }
    fun requestDelete(id: String) = edit { rows -> rows.map { if (it.id == id) it.copy(deleting = true) else it } }
    fun remove(id: String) = edit { rows -> rows.filterNot { it.id == id } }
    private fun edit(change: (List<PhotoTransfer>) -> List<PhotoTransfer>) = synchronized(lock) {
        val rows = change(read().filter { it.session.expiresAt > System.currentTimeMillis() })
        require(rows.size <= 20)
        val json = JSONArray().apply { rows.forEach { row -> put(JSONObject()
            .put("id", row.id).put("capturedAt", row.capturedAt).put("uploaded", row.uploaded).put("deleting", row.deleting)
            .put("uploadStopped", row.uploadStopped)
            .put("directRequested", row.directRequested).put("directRecipientIds", JSONArray(row.directRecipientIds.take(5))).put("directAttempted", row.directAttempted)
            .put("whatsappRequested", row.whatsappRequested).put("recipients", JSONArray(row.recipients.take(5))).put("whatsappAttempted", row.whatsappAttempted)
            .put("whatsappTransport", row.whatsappTransport)
            .put("endpoint", row.session.endpoint).put("reader", row.session.reader).put("writer", row.session.writer).put("expiresAt", row.session.expiresAt)) } }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val bytes = cipher.iv + cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        val output = file.startWrite()
        try { output.write(bytes); file.finishWrite(output) } catch (error: Exception) { file.failWrite(output); throw error }
    }
    private fun read(): List<PhotoTransfer> {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return emptyList()
        val bytes = file.openRead().use { it.readBytes() }; require(bytes.size in 29..131072)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12))) }
        val json = JSONArray(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        return (0 until json.length()).map { index -> val row = json.getJSONObject(index)
            val recipients = row.optJSONArray("recipients")
            PhotoTransfer(row.getString("id"), row.getLong("capturedAt"), TrackingSession(row.getString("endpoint"), row.getString("reader"), row.getString("writer"), row.getLong("expiresAt")), row.getBoolean("uploaded"), row.getBoolean("deleting"),
                row.optBoolean("whatsappRequested"), (0 until (recipients?.length() ?: 0)).map { recipients!!.getString(it) }.take(5), row.optBoolean("whatsappAttempted"), row.optBoolean("uploadStopped"),
                row.optBoolean("directRequested"), row.optJSONArray("directRecipientIds")?.let { ids -> (0 until ids.length()).map { ids.getString(it) }.take(5) }.orEmpty(), row.optBoolean("directAttempted"), row.optString("whatsappTransport", "cloud_api")) }
    }
    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keys.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    companion object { private val lock = Any(); private const val ALIAS = "safeshake_photo_transfer_v1" }
}
