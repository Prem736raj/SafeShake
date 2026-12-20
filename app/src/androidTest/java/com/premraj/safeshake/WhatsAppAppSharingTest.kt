package com.premraj.safeshake

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.premraj.safeshake.photo.EmergencyPhoto
import com.premraj.safeshake.photo.PhotoVault
import com.premraj.safeshake.sharing.PhotoSharing
import com.premraj.safeshake.sharing.WhatsAppAppSharing
import com.premraj.safeshake.sharing.WhatsAppAppSharing.Target
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/** Constructs share intents only: never launches WhatsApp, captures a photo or sends a message. */
@RunWith(AndroidJUnit4::class)
class WhatsAppAppSharingTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val targets = listOf(Target.REGULAR, Target.BUSINESS)

    @Test fun plainTextIsPinnedToTheSelectedWhatsappAppWithoutUriGrants() {
        val text = "Synthetic location: https://maps.google.com/?q=12.3,45.6"
        for (target in targets) {
            val intent = if (target == Target.REGULAR) WhatsAppAppSharing.text(text)
                else WhatsAppAppSharing.text(text, target = target)
            assertEquals(Intent.ACTION_SEND, intent.action)
            assertEquals("text/plain", intent.type)
            assertEquals(expectedPackage(target), intent.`package`)
            if (target == Target.REGULAR) assertEquals(WhatsAppAppSharing.PACKAGE_NAME, intent.`package`)
            assertEquals(text, intent.getStringExtra(Intent.EXTRA_TEXT))
            assertNull(intent.selector)
            assertNull(intent.clipData)
            assertFalse(intent.hasExtra(Intent.EXTRA_STREAM))
            assertFalse(intent.hasExtra("jid"))
            assertEquals(0, intent.flags and URI_GRANTS)
        }
    }

    @Test fun directChatUsesAnEncodedHttpsLinkAndAValidatedInternationalRecipient() {
        val message = "Synthetic A+B & #location\nhttps://maps.google.com/?q=12.3,45.6"
        for (target in targets) {
            val intent = if (target == Target.REGULAR) WhatsAppAppSharing.text(message, "+1 (202) 555-0100")
                else WhatsAppAppSharing.text(message, "+1 (202) 555-0100", target)
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(expectedPackage(target), intent.`package`)
            val uri = requireNotNull(intent.data)
            assertEquals("https", uri.scheme)
            assertEquals("wa.me", uri.host)
            assertEquals("/12025550100", uri.path)
            assertEquals(message, uri.getQueryParameter("text"))
            assertNull(uri.fragment)
            assertNull(intent.selector)
            assertEquals(0, intent.flags and URI_GRANTS)
        }
    }

    @Test fun invalidDirectChatNumberIsRejectedInsteadOfOpeningAnArbitraryDestination() {
        for (target in targets) assertThrows(IllegalArgumentException::class.java) {
            WhatsAppAppSharing.text("Synthetic setup", "+12025550100?text=other", target)
        }
    }

    @Test fun gpsPhotoUsesAReadableScopedContentUriWithOnlyATemporaryReadGrant() {
        val id = UUID.randomUUID().toString()
        // Preload the actual provider root, then keep every test file below a unique
        // child of its permitted cache directory. No existing photo vault is touched.
        FileProvider.getUriForFile(context, "${context.packageName}.photo-share",
            File(context.cacheDir, "photo-share/$id.jpg"))
        val root = File(context.cacheDir, "photo-share/share-test-$id").apply { check(mkdirs() || isDirectory) }
        val privateRoot = File(root, "private").apply { check(mkdirs() || isDirectory) }
        val cacheRoot = File(root, "cache").apply { check(mkdirs() || isDirectory) }
        val fixture = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = privateRoot
            override fun getCacheDir(): File = cacheRoot
        }
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val jpeg = try {
            ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it)) }.toByteArray()
        } finally { bitmap.recycle() }
        val vault = PhotoVault(fixture)
        try {
            vault.save(EmergencyPhoto(id, System.currentTimeMillis(), jpeg.size, "GPS unavailable at capture"), jpeg)
            for (target in targets) {
                val caption = "Synthetic caption ".repeat(100)
                val intent = if (target == Target.REGULAR) WhatsAppAppSharing.photo(fixture, id, caption)
                    else WhatsAppAppSharing.photo(fixture, id, caption, target)
                assertEquals(Intent.ACTION_SEND, intent.action)
                assertEquals("image/jpeg", intent.type)
                assertEquals(expectedPackage(target), intent.`package`)
                assertNull(intent.selector)
                assertFalse(intent.hasExtra("jid"))
                assertTrue(requireNotNull(intent.getStringExtra(Intent.EXTRA_TEXT)).length <= 1000)
                val uri = requireNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                assertEquals("content", uri.scheme)
                assertEquals("${context.packageName}.photo-share", uri.authority)
                assertEquals(1, intent.clipData?.itemCount)
                assertEquals(uri, intent.clipData?.getItemAt(0)?.uri)
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags and URI_GRANTS)
                assertArrayEquals(jpeg, context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
                assertTrue(File(cacheRoot, "photo-share/$id.jpg").exists())
                PhotoSharing.remove(fixture, id)
                assertFalse(File(cacheRoot, "photo-share/$id.jpg").exists())
            }
        } finally {
            // Delete only this test's own photo and cache paths; never clear the app library.
            runCatching { PhotoSharing.remove(fixture, id) }
            vault.delete(id)
            File(privateRoot, "photos").delete()
            privateRoot.delete()
            File(cacheRoot, "photo-share").delete()
            cacheRoot.delete()
            root.delete()
        }
    }

    private fun expectedPackage(target: Target): String = when (target) {
        Target.REGULAR -> "com.whatsapp"
        Target.BUSINESS -> "com.whatsapp.w4b"
    }

    private companion object {
        const val URI_GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
    }
}
