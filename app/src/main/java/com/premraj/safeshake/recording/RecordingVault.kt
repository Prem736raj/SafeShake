package com.premraj.safeshake.recording

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.premraj.safeshake.tracking.TrackingSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.*
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SavedRecording(val id: String, val createdAt: Long, val durationMs: Long, val bytes: Int,
    val backup: TrackingSession? = null, val backupState: String = "local")
data class RecordingStatus(val message: String = "", val active: Boolean = false, val ready: Boolean = false)
object RecordingRuntime {
    private val ownerLock = Any()
    private var owner: String? = null
    fun claim(id: String) = synchronized(ownerLock) { owner = id }
    fun publish(id: String, value: RecordingStatus) = synchronized(ownerLock) { if (owner == id) status.value = value }
    val status = MutableStateFlow(RecordingStatus())
    val revision = MutableStateFlow(0)
    val activeTemps = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
}

/** Completed media and metadata share an authenticated encrypted envelope in no-backup storage. */
class RecordingVault(context: Context) {
    private val root = File(context.applicationContext.noBackupFilesDir, "recordings").apply { mkdirs() }
    private val cache = File(context.applicationContext.cacheDir, "audio_playback").apply { mkdirs() }
    private fun target(id: String, extension: String): File { require(RecordingPolicy.validId(id)); return File(root, "$id.$extension") }
    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (keys.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun encrypt(file: File, plain: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()); updateAAD(MAGIC) }
        val atomic = AtomicFile(file); val stream = atomic.startWrite()
        try { stream.write(MAGIC + cipher.iv + cipher.doFinal(plain)); atomic.finishWrite(stream) }
        catch (error: Exception) { atomic.failWrite(stream); throw error }
    }
    private fun decrypt(file: File): ByteArray {
        val atomic = AtomicFile(file)
        val encrypted = atomic.openRead().use { input ->
            val out = ByteArrayOutputStream(); val buffer = ByteArray(8192)
            while (true) { val count = input.read(buffer); if (count < 0) break
                require(out.size() + count <= RecordingPolicy.MAX_CLIP_BYTES + 8192); out.write(buffer, 0, count) }
            out.toByteArray()
        }
        require(encrypted.size >= 32 && encrypted.copyOfRange(0, MAGIC.size).contentEquals(MAGIC))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, encrypted.copyOfRange(MAGIC.size, MAGIC.size + 12)))
        cipher.updateAAD(MAGIC)
        return cipher.doFinal(encrypted.copyOfRange(MAGIC.size + 12, encrypted.size))
    }
    private fun metadata(item: SavedRecording) = JSONObject().put("id", item.id).put("createdAt", item.createdAt)
        .put("durationMs", item.durationMs).put("bytes", item.bytes).put("backupState", item.backupState).also { json ->
            item.backup?.let { json.put("backup", JSONObject().put("endpoint", it.endpoint).put("reader", it.reader).put("writer", it.writer).put("expiresAt", it.expiresAt)) }
        }
    private fun item(json: JSONObject): SavedRecording {
        val backup = json.optJSONObject("backup")?.let { TrackingSession(it.getString("endpoint"), it.getString("reader"), it.getString("writer"), it.getLong("expiresAt")) }
        return SavedRecording(json.getString("id"), json.getLong("createdAt"), json.getLong("durationMs"), json.getInt("bytes"), backup, json.getString("backupState"))
    }
    private fun encode(item: SavedRecording, audio: ByteArray): ByteArray = ByteArrayOutputStream().also { output ->
        DataOutputStream(output).use { stream -> val json = metadata(item).toString().toByteArray(Charsets.UTF_8); stream.writeInt(json.size); stream.write(json); stream.write(audio) }
    }.toByteArray()
    fun read(id: String): Pair<SavedRecording, ByteArray> = synchronized(lock) {
        DataInputStream(ByteArrayInputStream(decrypt(target(id, "ssa")))).use { stream ->
            val length = stream.readInt(); require(length in 1..4096)
            val bytes = ByteArray(length); stream.readFully(bytes)
            val saved = item(JSONObject(String(bytes, Charsets.UTF_8))); require(saved.id == id)
            val audio = stream.readBytes(); require(audio.size == saved.bytes)
            saved to audio
        }
    }
    fun temp(id: String): File = synchronized(lock) {
        RecordingRuntime.activeTemps.add(id); target(id, "part")
    }
    fun discardTemp(id: String) = synchronized(lock) { target(id, "part").delete(); RecordingRuntime.activeTemps.remove(id); Unit }
    fun save(item: SavedRecording, audio: ByteArray) = synchronized(lock) {
        require(audio.isNotEmpty() && audio.size <= RecordingPolicy.MAX_CLIP_BYTES && item.bytes == audio.size)
        encrypt(target(item.id, "ssa"), encode(item, audio)); RecordingRuntime.revision.update { it + 1 }
    }
    fun list(): List<SavedRecording> = synchronized(lock) {
        root.listFiles().orEmpty().filter { it.extension == "ssa" && RecordingPolicy.validId(it.nameWithoutExtension) }
            .map { file -> runCatching { read(file.nameWithoutExtension).first }.getOrElse {
                SavedRecording(file.nameWithoutExtension, file.lastModified(), 0, file.length().toInt(), backupState = "corrupt")
            } }.sortedByDescending { it.createdAt }
    }
    fun usedBytes(): Long = synchronized(lock) { root.listFiles().orEmpty().sumOf { it.length() } }
    fun markBackup(id: String, state: String) = synchronized(lock) {
        if (target(id, "ssa").exists()) { val (saved, audio) = read(id); save(saved.copy(backupState = state), audio) }
    }
    fun playback(id: String): File = synchronized(lock) {
        val audio = read(id).second
        File.createTempFile("$id-", ".m4a", cache).also { it.writeBytes(audio) }
    }
    fun clearPlayback() = synchronized(lock) { cache.listFiles().orEmpty().forEach { it.delete() } }
    /** Persist the remote tombstone first; deleting a local clip never queues a re-upload. */
    fun delete(id: String) = synchronized(lock) {
        val saved = runCatching { read(id).first }.getOrElse { SavedRecording(id, System.currentTimeMillis(), 0, 0, backupState = "corrupt") }
        saved.backup?.takeIf { it.expiresAt > System.currentTimeMillis() }?.let {
            encrypt(target(id, "delete"), metadata(saved).toString().toByteArray(Charsets.UTF_8))
        }
        require(target(id, "ssa").delete()) { "Recording could not be deleted" }
        cache.listFiles().orEmpty().filter { it.name.startsWith("$id-") && it.extension == "m4a" }.forEach { it.delete() }
        RecordingRuntime.revision.update { it + 1 }
    }
    fun pendingDeletes(): List<SavedRecording> = synchronized(lock) {
        root.listFiles().orEmpty().filter { it.extension == "delete" }.mapNotNull { file ->
            runCatching {
                item(JSONObject(String(decrypt(file), Charsets.UTF_8))).also { require(RecordingPolicy.validId(it.id) && it.id == file.nameWithoutExtension) }
            }.getOrElse {
                // Preserve the encrypted request for diagnosis/recovery; one damaged
                // entry must not prevent other deletions, listing or new capture.
                file.renameTo(File(root, file.name + ".corrupt"))
                null
            }
        }
    }
    fun blockedDeletionCount(): Int = synchronized(lock) { root.listFiles().orEmpty().count { it.name.endsWith(".delete.corrupt") } }
    fun completeDelete(id: String) = synchronized(lock) {
        if (target(id, "delete").delete()) RecordingRuntime.revision.update { it + 1 }
        Unit
    }
    fun cleanup() = synchronized(lock) {
        val now = System.currentTimeMillis()
        root.listFiles().orEmpty().filter { it.extension == "part" && !RecordingRuntime.activeTemps.contains(it.nameWithoutExtension) }.forEach { it.delete() }
        list().filter { !RecordingPolicy.retained(it.createdAt, now) }.forEach { delete(it.id) }
        pendingDeletes().filter { (it.backup?.expiresAt ?: 0) <= now }.forEach { completeDelete(it.id) }
        root.listFiles().orEmpty().filter { it.name.endsWith(".delete.corrupt") && now - it.lastModified() >= RecordingPolicy.RETENTION_MS }.forEach { it.delete() }
    }
    companion object { private val lock = Any(); private const val ALIAS = "safeshake_audio_v1"; private val MAGIC = byteArrayOf(83, 83, 65, 49) }
}
