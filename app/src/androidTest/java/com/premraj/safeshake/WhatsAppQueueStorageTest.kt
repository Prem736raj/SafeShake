package com.premraj.safeshake

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.premraj.safeshake.core.EmergencyLocation
import com.premraj.safeshake.sharing.PhotoTransfer
import com.premraj.safeshake.sharing.PhotoTransferStore
import com.premraj.safeshake.tracking.TrackingPolicy
import com.premraj.safeshake.tracking.TrackingSession
import com.premraj.safeshake.tracking.TrackingStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Isolated persistence checks only: no WorkManager enqueue, account, camera, call or message. */
@RunWith(AndroidJUnit4::class)
class WhatsAppQueueStorageTest {
    private fun isolated(run: (Context) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(base.cacheDir, "whatsapp-queue-test-${UUID.randomUUID()}").apply { check(mkdirs()) }
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = directory
        }
        try { run(context) }
        finally { directory.listFiles().orEmpty().forEach { check(it.isFile); it.delete() }; directory.delete() }
    }

    @Test fun encryptedInitialQueueRetainsOriginalRecipientTransportAndGpsAfterStop() = isolated { context ->
        val fix = EmergencyLocation(12.3, 45.6, 4.7f, System.currentTimeMillis(), true)
        val session = TrackingSession("https://sos.example", TrackingPolicy.token(), TrackingPolicy.token(),
            System.currentTimeMillis() + 60_000, whatsappRequested = true, whatsappRecipients = listOf("+15555550123"),
            whatsappTransport = "linked_device", whatsappPoint = fix)
        TrackingStore(context).add(session)
        val restored = TrackingStore(context).sessions().single()
        assertEquals(session, restored)
        assertFalse(String(File(context.noBackupFilesDir, "tracking.enc").readBytes(), Charsets.ISO_8859_1).contains(session.writer))
        TrackingStore(context).end(session.reader, "safe")
        val stopped = TrackingStore(context).sessions().single()
        assertEquals("safe", stopped.state)
        assertEquals("linked_device", stopped.whatsappTransport)
        assertEquals(session.whatsappRecipients, stopped.whatsappRecipients)
    }

    @Test fun uploadCompletionCannotErasePendingPhotoDeletionOrSenderMode() = isolated { context ->
        val session = TrackingSession("https://sos.example", TrackingPolicy.token(), TrackingPolicy.token(), System.currentTimeMillis() + 60_000)
        val row = PhotoTransfer(UUID.randomUUID().toString(), System.currentTimeMillis(), session,
            whatsappRequested = true, recipients = listOf("+15555550123"), whatsappTransport = "linked_device")
        val store = PhotoTransferStore(context)
        store.put(row); store.requestDelete(row.id); store.markUploaded(row.id)
        val restored = PhotoTransferStore(context).get(row.id)!!
        assertTrue(restored.deleting)
        assertTrue(restored.uploaded)
        assertEquals("linked_device", restored.whatsappTransport)
        assertEquals(row.recipients, restored.recipients)
    }
}
