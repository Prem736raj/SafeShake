package com.premraj.safeshake.sharing

import android.content.Context
import android.content.Intent
import android.content.ClipData
import androidx.core.content.FileProvider
import com.premraj.safeshake.photo.PhotoPolicy
import com.premraj.safeshake.photo.PhotoVault
import java.io.File

object PhotoSharing {
    fun intent(context: Context, id: String): Intent {
        return Intent.createChooser(contentIntent(context, id), "Share GPS photo")
    }
    internal fun contentIntent(context: Context, id: String, caption: String? = null): Intent {
        require(PhotoPolicy.validId(id))
        cleanup(context)
        val directory = File(context.cacheDir, "photo-share").apply { check(isDirectory || mkdirs() || isDirectory) }
        val file = File(directory, "$id.jpg").apply { writeBytes(PhotoVault(context).read(id)) }
        PhotoMaintenanceWorker.ensureCleanup(context)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.photo-share", file)
        return Intent(Intent.ACTION_SEND).setType("image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply {
                clipData = ClipData.newRawUri("GPS photo", uri)
                if (!caption.isNullOrBlank()) putExtra(Intent.EXTRA_TEXT, caption)
            }
    }
    fun cleanup(context: Context) {
        val cutoff = System.currentTimeMillis() - 60 * 60 * 1000L
        File(context.cacheDir, "photo-share").listFiles().orEmpty()
            .filter { it.isFile && it.lastModified() < cutoff }.forEach { file ->
                file.name.removeSuffix(".jpg").takeIf(PhotoPolicy::validId)?.let { remove(context, it) }
            }
    }
    fun remove(context: Context, id: String) {
        require(PhotoPolicy.validId(id))
        val file = File(File(context.cacheDir, "photo-share"), "$id.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.photo-share", file)
        context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        check(!file.exists() || file.delete())
    }
}
