package com.premraj.safeshake.data

import android.content.Context
import android.util.Base64
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import java.util.Locale
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID
import java.io.IOException
import kotlinx.coroutines.flow.catch
import com.premraj.safeshake.core.SafetyRuntime

enum class AddContactResult { ADDED, INVALID_NUMBER, DUPLICATE, LIST_FULL }

class ContactRepository internal constructor(context: Context, private val dataStore: DataStore<Preferences>) {
    constructor(context: Context) : this(context, context.applicationContext.safeShakeDataStore)
    private val region = runCatching { context.getSystemService(TelephonyManager::class.java)?.simCountryIso }
        .getOrNull()?.takeIf { it.length == 2 }?.uppercase(Locale.ROOT) ?: Locale.getDefault().country

    private fun canonical(phone: String): String? {
        val normalized = PhoneNumberPolicy.normalize(phone) ?: return null
        return PhoneNumberUtils.formatNumberToE164(normalized, region)?.let(PhoneNumberPolicy::normalize) ?: normalized
    }

    val contacts: Flow<List<TrustedContact>> = dataStore.data.catch { error ->
        if (error !is IOException) throw error
        SafetyRuntime.message.value = "Contacts could not be read. Check phone storage and reopen SafeShake."
        emit(emptyPreferences())
    }.map { preferences ->
        decodeContacts(preferences[TRUSTED_CONTACTS].orEmpty())
    }

    /** Compatibility adapter for callers that only need to know whether a contact was saved. */
    suspend fun add(name: String, phone: String): Boolean = addWithResult(name, phone) == AddContactResult.ADDED

    suspend fun addWithResult(name: String, phone: String): AddContactResult {
        val cleanName = name.trim().ifBlank { "Trusted contact" }
        val cleanPhone = canonical(phone) ?: return AddContactResult.INVALID_NUMBER

        var result = AddContactResult.LIST_FULL
        dataStore.edit { preferences ->
            val current = decodeContacts(preferences[TRUSTED_CONTACTS].orEmpty()).toMutableList()
            val duplicate = current.any { canonical(it.phone) == cleanPhone }
            if (duplicate) { result = AddContactResult.DUPLICATE; return@edit }
            if (current.size >= MAX_CONTACTS) return@edit

            current += TrustedContact(
                id = UUID.randomUUID().toString(),
                name = cleanName.take(80),
                phone = cleanPhone,
            )
            preferences[TRUSTED_CONTACTS] = encodeContacts(current)
            result = AddContactResult.ADDED
        }
        return result
    }

    suspend fun remove(id: String) {
        dataStore.edit { preferences ->
            val remaining = decodeContacts(preferences[TRUSTED_CONTACTS].orEmpty()).filterNot { it.id == id }
            preferences[TRUSTED_CONTACTS] = encodeContacts(remaining)
        }
    }

    suspend fun makePrimary(id: String) {
        dataStore.edit { preferences ->
            val current = decodeContacts(preferences[TRUSTED_CONTACTS].orEmpty())
            val primary = current.firstOrNull { it.id == id } ?: return@edit
            preferences[TRUSTED_CONTACTS] = encodeContacts(listOf(primary) + current.filterNot { it.id == id })
        }
    }

    suspend fun setWhatsappOptIn(id: String, enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[TRUSTED_CONTACTS] = encodeContacts(decodeContacts(preferences[TRUSTED_CONTACTS].orEmpty()).map {
                if (it.id == id) it.copy(whatsappOptIn = enabled && it.phoneValid && it.phone.startsWith('+')) else it
            })
        }
    }

    private fun encodeContacts(contacts: List<TrustedContact>): String = contacts.joinToString("\n") { contact ->
        listOf(contact.id, encode(contact.name), encode(contact.phone), if (contact.whatsappOptIn) "1" else "0").joinToString("~")
    }

    private fun decodeContacts(raw: String): List<TrustedContact> = raw.lineSequence()
        .filter(String::isNotBlank)
        .mapNotNull { line ->
            val parts = line.split('~')
            if (parts.size !in 3..4) return@mapNotNull null
            runCatching {
                TrustedContact(
                    id = parts[0],
                    name = decode(parts[1]),
                    phone = decode(parts[2]),
                    whatsappOptIn = parts.getOrNull(3) == "1",
                )
            }.getOrNull()
        }
        .take(MAX_CONTACTS)
        .toList()

    private fun encode(value: String): String = Base64.encodeToString(
        value.toByteArray(Charsets.UTF_8),
        Base64.NO_WRAP or Base64.URL_SAFE,
    )

    private fun decode(value: String): String = String(
        Base64.decode(value, Base64.NO_WRAP or Base64.URL_SAFE),
        Charsets.UTF_8,
    )

    companion object {
        const val MAX_CONTACTS = 5
        private val TRUSTED_CONTACTS = stringPreferencesKey("trusted_contacts")
    }
}
