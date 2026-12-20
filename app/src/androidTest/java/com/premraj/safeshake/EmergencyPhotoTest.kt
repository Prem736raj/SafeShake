package com.premraj.safeshake

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.premraj.safeshake.core.EmergencyLocation
import com.premraj.safeshake.photo.EmergencyPhoto
import com.premraj.safeshake.photo.EmergencyPhotoController
import com.premraj.safeshake.photo.GpsPhotoStamp
import com.premraj.safeshake.photo.PhotoPolicy
import com.premraj.safeshake.photo.PhotoVault
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/** No live camera, permission grant, SMS, call, external upload or APK install is needed. */
@RunWith(AndroidJUnit4::class)
class EmergencyPhotoTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun jpeg(): ByteArray {
        val bitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(Color.rgb(150, 120, 90))
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        } finally { bitmap.recycle() }
    }

    @Test fun stampProducesADecodableBoundedJpegWithAndWithoutGps() {
        val now = System.currentTimeMillis()
        val fix = EmergencyLocation(25.608333, 91.890879, 4.7f, now - 1000, false, altitudeMeters = 1381.4)
        listOf(fix, null).forEach { location ->
            val output = GpsPhotoStamp.stamp(jpeg(), location, if (location == null) null else "Supplied address", now)
            assertTrue(PhotoPolicy.isJpeg(output))
            val image = BitmapFactory.decodeByteArray(output, 0, output.size)
            assertNotNull(image)
            try {
                assertEquals(800, image.width)
                assertEquals(600, image.height)
                // The untouched upper scene and bottom stamp panel must be visually different.
                assertTrue(Color.red(image.getPixel(400, 30)) > Color.red(image.getPixel(790, 590)))
            } finally { image.recycle() }
        }
    }

    @Test fun privateVaultRoundTripAndDamagedItemDeletionDoNotExposePlainMetadata() {
        val vault = PhotoVault(context)
        val bytes = jpeg()
        val item = EmergencyPhoto(UUID.randomUUID().toString(), System.currentTimeMillis(), bytes.size,
            "Sensitive coordinates and a private address", 12.345678, -45.678901)
        val encoded = File(context.noBackupFilesDir, "photos/${item.id}.ssp")
        try {
            vault.save(item, bytes)
            assertTrue(encoded.exists())
            assertFalse(String(encoded.readBytes(), Charsets.ISO_8859_1).contains(item.locationSummary))
            assertFalse(String(encoded.readBytes(), Charsets.ISO_8859_1).contains("12.345678"))
            assertArrayEquals(bytes, vault.read(item.id))
            assertEquals(item, vault.list().first { it.id == item.id })
            val damaged = encoded.readBytes()
            damaged[damaged.lastIndex] = (damaged.last().toInt() xor 1).toByte()
            encoded.writeBytes(damaged)
            assertTrue(runCatching { vault.read(item.id) }.isFailure)
            assertFalse(vault.list().any { it.id == item.id })
            vault.delete(item.id)
            assertFalse(encoded.exists())
        } finally { vault.delete(item.id) }
    }

    @Test fun retentionRemovesOldPhotosAndAbandonedWrites() {
        val vault = PhotoVault(context)
        val bytes = jpeg()
        val item = EmergencyPhoto(UUID.randomUUID().toString(), System.currentTimeMillis() - PhotoPolicy.RETENTION_MS - 1000,
            bytes.size, "Expired")
        val partial = File(context.noBackupFilesDir, "photos/${UUID.randomUUID()}.part").apply { writeBytes(bytes) }
        try {
            vault.save(item, bytes)
            vault.cleanup()
            assertFalse(partial.exists())
            assertFalse(vault.list().any { it.id == item.id })
        } finally { partial.delete(); vault.delete(item.id) }
    }

    @Test fun missingVisiblePreparationNeverOpensTheCameraAndClosePreventsReuse() = runBlocking {
        val controller = EmergencyPhotoController(context)
        try {
            val unprepared = controller.capture(prepared = false, location = null)
            assertNull(unprepared.photo)
            assertTrue(unprepared.message.contains("re-arm"))
            controller.close()
            val closed = controller.capture(prepared = true, location = null)
            assertNull(closed.photo)
            assertTrue(closed.message.contains("stopped"))
        } finally { controller.close() }
    }
}
