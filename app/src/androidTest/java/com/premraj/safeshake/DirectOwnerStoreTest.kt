package com.premraj.safeshake

import android.content.Context
import android.content.ContextWrapper
import android.util.AtomicFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.premraj.safeshake.sharing.DirectOwnerStore
import com.premraj.safeshake.sharing.DirectPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Isolated configuration fixtures only; no network, activities, permission changes or capture. */
@RunWith(AndroidJUnit4::class)
class DirectOwnerStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun id(index: Int) = "00000000-0000-4000-8000-${index.toString().padStart(12, '0')}"

    @Test fun ownerRegistrationRetriesReuseEncryptedOriginBoundCredentials() = fixture { store, local, file ->
        val first = store.getOrCreate("https://ALERTS.example:443/")
        assertTrue(DirectPolicy.validId(first.id))
        assertTrue(DirectPolicy.validSecret(first.secret))
        assertEquals(first, DirectOwnerStore(local).getOrCreate("https://alerts.example"))
        val other = store.getOrCreate("https://other.example")
        assertNotEquals(first.id, other.id)
        assertNotEquals(first.secret, other.secret)
        assertEquals(first, store.get("https://alerts.example"))
        assertNull(store.get("https://unconfigured.example"))
        val encoded = String(file.readBytes(), Charsets.ISO_8859_1)
        assertFalse(encoded.contains(first.secret))
        assertFalse(encoded.contains(first.id))
        assertFalse(first.toString().contains(first.secret))
        assertTrue(file.length() <= DirectPolicy.MAX_STORE_BYTES)
    }

    @Test fun removalsPersistWithOriginalCredentialsUntilConfirmedAndCanBeExplicitlyRetried() = fixture { store, local, _ ->
        val endpoint = "https://alerts.example"
        val owner = store.getOrCreate(endpoint)
        assertTrue(store.queueRevocation(endpoint, id(1)))
        val reopened = DirectOwnerStore(local)
        assertEquals(id(1), reopened.pendingRevocations().single().contactId)
        reopened.blockRevocation(endpoint, id(1))
        assertTrue(store.pendingRevocations().single().blocked)
        assertTrue(reopened.queueRevocation(endpoint, id(1)))
        assertEquals(1, store.pendingRevocations().size)
        assertFalse(store.pendingRevocations().single().blocked)
        assertEquals(owner, reopened.get(endpoint))
        reopened.completeRevocation(endpoint, id(1))
        assertTrue(store.pendingRevocations().isEmpty())
        assertEquals(owner, store.get(endpoint))
    }

    @Test fun contactRemovalPersistsAcrossServerChangesWhileUnpairIsOriginSpecific() = fixture { store, local, _ ->
        assertFalse(store.queueContactRemoval(id(1)))
        val first = store.getOrCreate("https://one.example")
        val second = store.getOrCreate("https://two.example")
        assertFalse(store.queueContactRemoval("legacy"))
        store.queueRevocation(first.endpoint, id(2))
        repeat(2) { assertTrue(store.queueContactRemoval(id(1))) }
        val rows = DirectOwnerStore(local).pendingRevocations()
        assertEquals(3, rows.size)
        assertEquals(setOf(first.endpoint, second.endpoint), rows.filter { it.contactId == id(1) }.map { it.endpoint }.toSet())
        assertEquals(first.endpoint, rows.single { it.contactId == id(2) }.endpoint)
    }

    @Test fun removalWithoutASavedOwnerDoesNotCreateCredentials() = fixture { store, _, file ->
        assertFalse(store.queueRevocation("https://unconfigured.example", id(1)))
        assertTrue(store.pendingRevocations().isEmpty())
        assertNull(store.get("https://unconfigured.example"))
        assertFalse(file.exists())
    }

    @Test fun originLimitNeverEvictsAnOwnerNeededForPendingRemoval() = fixture { store, _, _ ->
        val first = store.getOrCreate("https://server1.example")
        store.queueRevocation(first.endpoint, id(1))
        for (index in 2..DirectPolicy.MAX_ORIGINS) store.getOrCreate("https://server$index.example")
        assertThrows(IllegalStateException::class.java) { store.getOrCreate("https://extra.example") }
        assertEquals(first, store.get(first.endpoint))
        assertEquals(first.endpoint, store.pendingRevocations().single().endpoint)
    }

    @Test fun removalLimitNeverDiscardsEarlierConsentWithdrawals() = fixture { store, _, _ ->
        val endpoint = "https://alerts.example"
        val owner = store.getOrCreate(endpoint)
        for (index in 1..DirectPolicy.MAX_REVOCATIONS) store.queueRevocation(endpoint, id(index))
        assertThrows(IllegalStateException::class.java) { store.queueRevocation(endpoint, id(100)) }
        assertEquals(DirectPolicy.MAX_REVOCATIONS, store.pendingRevocations().size)
        assertTrue(store.pendingRevocations().any { it.contactId == id(1) })
        assertEquals(owner, store.get(endpoint))
    }

    private fun fixture(block: (DirectOwnerStore, Context, File) -> Unit) {
        val root = File(context.cacheDir, "direct-owner-test-${UUID.randomUUID()}").apply { check(mkdirs() || isDirectory) }
        val local = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = root
        }
        val file = File(root, "direct-owners.enc")
        try { block(DirectOwnerStore(local), local, file) }
        finally {
            AtomicFile(file).delete()
            root.delete()
        }
    }
}
