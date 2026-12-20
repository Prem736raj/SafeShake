package com.premraj.safeshake

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.premraj.safeshake.data.AddContactResult
import com.premraj.safeshake.data.ContactRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ContactRepositoryRegressionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun legacyContactsNeedSeparateWhatsappConsentAndKeepItWhenReordered() = runBlocking {
        val storage = File(context.cacheDir, "contact-upgrade-${UUID.randomUUID()}.preferences_pb")
        val job = SupervisorJob()
        val dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO), produceFile = { storage })
        val repository = ContactRepository(context, dataStore)
        fun encode(value: String) = Base64.encodeToString(value.toByteArray(), Base64.NO_WRAP or Base64.URL_SAFE)
        try {
            // The previous application stored three fields and no messaging consent.
            dataStore.edit { it[stringPreferencesKey("trusted_contacts")] = "legacy~${encode("Synthetic") }~${encode("+12025550100")}" }
            assertFalse(repository.contacts.first().single().whatsappOptIn)
            repository.setWhatsappOptIn("legacy", true)
            assertTrue(repository.contacts.first().single().whatsappOptIn)
            assertEquals(AddContactResult.ADDED, repository.addWithResult("Other synthetic", "+12025550101"))
            val second = repository.contacts.first().last()
            assertFalse(second.whatsappOptIn)
            repository.makePrimary(second.id)
            assertTrue(repository.contacts.first().last().whatsappOptIn)
            repository.setWhatsappOptIn("legacy", false)
            assertFalse(repository.contacts.first().any { it.whatsappOptIn })
        } finally {
            job.cancelAndJoin()
            storage.delete()
        }
    }

    @Test fun normalizedContactAndSpecificRejectionsNeverAlterExistingContacts() = runBlocking {
        val production = ContactRepository(context)
        val original = production.contacts.first()
        val storage = File(context.cacheDir, "contact-regression-${UUID.randomUUID()}.preferences_pb")
        val job = SupervisorJob()
        val dataStore = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO), produceFile = { storage })
        val repository = ContactRepository(context, dataStore)
        try {
            assertEquals(AddContactResult.ADDED, repository.addWithResult("  Synthetic test contact  ", "+1 (202) 555-0100"))
            val saved = repository.contacts.first().single()
            assertEquals("Synthetic test contact", saved.name)
            assertEquals("+12025550100", saved.phone)
            assertTrue(saved.phoneValid)
            assertEquals(AddContactResult.DUPLICATE, repository.addWithResult("Same synthetic contact", "+1 202 555 0100"))
            assertEquals(AddContactResult.INVALID_NUMBER, repository.addWithResult("Invalid synthetic input", "letters 2025550101"))
            assertEquals(AddContactResult.INVALID_NUMBER, repository.addWithResult("Overlong synthetic input", "+1234567890123456"))
            for (index in 1 until ContactRepository.MAX_CONTACTS) {
                assertEquals(AddContactResult.ADDED, repository.addWithResult("Synthetic $index", "+1202555010$index"))
            }
            assertEquals(ContactRepository.MAX_CONTACTS, repository.contacts.first().size)
            assertEquals(AddContactResult.LIST_FULL, repository.addWithResult("Excess synthetic contact", "+12025550109"))
            // A duplicate remains a duplicate even when the list is full; no new ID is created.
            assertEquals(AddContactResult.DUPLICATE, repository.addWithResult("Duplicate at capacity", "+12025550100"))
            assertEquals(saved, repository.contacts.first().first())
            assertFalse(repository.add("Boolean adapter rejects duplicate", "+12025550100"))
        } finally {
            try {
                repository.contacts.first().forEach { repository.remove(it.id) }
            } finally {
                job.cancelAndJoin()
                storage.delete()
            }
            assertEquals("Production contacts and their IDs must remain unchanged", original, production.contacts.first())
        }
    }
}
