package com.premraj.safeshake.photo

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Private, no-backup storage. Metadata and JPEG share an authenticated encrypted envelope.
 * Camera frames stay in memory: this vault never creates a plaintext photo or gallery entry.
 */
class PhotoVault(context: Context) {
    private val root = File(context.applicationContext.noBackupFilesDir, "photos").apply {
        check(isDirectory || mkdirs() || isDirectory) { "Private photo storage is unavailable" }
    }

    fun save(photo: EmergencyPhoto, jpeg: ByteArray) = synchronized(lock) {
        require(PhotoPolicy.validId(photo.id)) { "Invalid photo identifier" }
        require(photo.createdAt >= 0 && photo.bytes == jpeg.size && PhotoPolicy.isJpeg(jpeg)) { "Invalid JPEG photo" }
        require(photo.locationSummary.toByteArray(Charsets.UTF_8).size <= PhotoPolicy.MAX_SUMMARY_BYTES)
        cleanupLocked()
        val json = JSONObject().put("id", photo.id).put("createdAt", photo.createdAt)
            .put("bytes", photo.bytes).put("locationSummary", photo.locationSummary)
            .apply {
                if (photo.mapUrl() != null) {
                    put("latitude", photo.latitude)
                    put("longitude", photo.longitude)
                }
            }
            .toString().toByteArray(Charsets.UTF_8)
        require(json.size in 1..MAX_METADATA_BYTES)
        val plain = ByteArrayOutputStream().also { output ->
            DataOutputStream(output).use { stream ->
                stream.writeInt(json.size)
                stream.write(json)
                stream.write(jpeg)
            }
        }.toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key())
            updateAAD(MAGIC)
        }
        val atomic = AtomicFile(target(photo.id))
        val stream = atomic.startWrite()
        try {
            stream.write(MAGIC)
            stream.write(cipher.iv)
            stream.write(cipher.doFinal(plain))
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            atomic.failWrite(stream)
            throw error
        }
        cleanupLocked()
    }

    fun list(): List<EmergencyPhoto> = synchronized(lock) {
        cleanupLocked()
        files().mapNotNull { file -> runCatching { readEntry(file.nameWithoutExtension).first }.getOrNull() }
            .sortedByDescending { it.createdAt }
    }

    fun read(id: String): ByteArray = synchronized(lock) { readEntry(id).second }

    /** Also removes AtomicFile recovery files. Deleting an already removed photo is harmless. */
    fun delete(id: String) = synchronized(lock) { AtomicFile(target(id)).delete() }

    fun cleanup() = synchronized(lock) { cleanupLocked() }

    private fun target(id: String): File {
        require(PhotoPolicy.validId(id)) { "Invalid photo identifier" }
        return File(root, "$id.ssp")
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey(KEY_ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore",
        ).apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
        }.generateKey()
    }

    private fun readEntry(id: String): Pair<EmergencyPhoto, ByteArray> {
        val encoded = AtomicFile(target(id)).openRead().use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= MAX_ENVELOPE_BYTES) { "Photo exceeds the storage limit" }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        require(encoded.size >= MAGIC.size + IV_BYTES + 16 && encoded.copyOfRange(0, MAGIC.size).contentEquals(MAGIC))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, encoded.copyOfRange(MAGIC.size, MAGIC.size + IV_BYTES)))
            updateAAD(MAGIC)
        }
        val plain = cipher.doFinal(encoded.copyOfRange(MAGIC.size + IV_BYTES, encoded.size))
        return DataInputStream(ByteArrayInputStream(plain)).use { input ->
            val length = input.readInt()
            require(length in 1..MAX_METADATA_BYTES)
            val jsonBytes = ByteArray(length)
            input.readFully(jsonBytes)
            val json = JSONObject(String(jsonBytes, Charsets.UTF_8))
            val photo = EmergencyPhoto(json.getString("id"), json.getLong("createdAt"), json.getInt("bytes"), json.getString("locationSummary"),
                json.optDouble("latitude").takeIf { it.isFinite() },
                json.optDouble("longitude").takeIf { it.isFinite() })
            require(photo.id == id && photo.createdAt >= 0 && photo.bytes in 4..PhotoPolicy.MAX_PHOTO_BYTES)
            require(photo.locationSummary.toByteArray(Charsets.UTF_8).size <= PhotoPolicy.MAX_SUMMARY_BYTES)
            val jpeg = input.readBytes()
            require(jpeg.size == photo.bytes && PhotoPolicy.isJpeg(jpeg))
            photo to jpeg
        }
    }

    private fun files(): List<File> {
        // openRead restores a pre-crash AtomicFile backup, even if its base was absent.
        root.listFiles().orEmpty().filter { it.name.endsWith(".ssp.bak") }.forEach { backup ->
            val id = backup.name.removeSuffix(".ssp.bak")
            if (PhotoPolicy.validId(id)) runCatching { AtomicFile(target(id)).openRead().close() }
        }
        return root.listFiles().orEmpty().filter { it.isFile && it.extension == "ssp" && PhotoPolicy.validId(it.nameWithoutExtension) }
    }

    private fun cleanupLocked() {
        val now = System.currentTimeMillis()
        // No capture uses a disk temp. These can only be abandoned incomplete writes.
        root.listFiles().orEmpty().filter { it.name.endsWith(".part") || it.name.endsWith(".new") }
            .forEach { it.delete() }
        data class Entry(val file: File, val createdAt: Long)
        val candidates = files().map { file ->
            // A damaged entry is isolated, and remains deletable without opening it.
            // A temporarily unavailable Keystore must not erase every recent image.
            Entry(file, runCatching { readEntry(file.nameWithoutExtension).first.createdAt }.getOrElse { file.lastModified() })
        }
        candidates.filter { !PhotoPolicy.retained(it.createdAt, now) }.forEach { AtomicFile(it.file).delete() }
        var total = 0L
        var count = 0
        candidates.filter { it.file.exists() }.sortedByDescending { it.createdAt }.forEach { entry ->
            val size = entry.file.length()
            if (size > MAX_ENVELOPE_BYTES || !PhotoPolicy.canRetain(count, total, size)) {
                AtomicFile(entry.file).delete()
            } else {
                count++
                total += size
            }
        }
    }

    companion object {
        private val lock = Any()
        private const val KEY_ALIAS = "safeshake_photo_v1"
        private val MAGIC = byteArrayOf(83, 83, 80, 49)
        private const val IV_BYTES = 12
        private const val MAX_METADATA_BYTES = 16 * 1024
        private const val MAX_ENVELOPE_BYTES = PhotoPolicy.MAX_PHOTO_BYTES + MAX_METADATA_BYTES + 64
    }
}
