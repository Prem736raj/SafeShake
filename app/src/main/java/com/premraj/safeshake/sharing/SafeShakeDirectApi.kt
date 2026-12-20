package com.premraj.safeshake.sharing

import android.content.Context
import com.premraj.safeshake.BuildConfig
import com.premraj.safeshake.data.ContactRepository
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.tracking.TrackingApi
import com.premraj.safeshake.tracking.TrackingHttpError
import com.premraj.safeshake.tracking.TrackingSession
import com.premraj.safeshake.tracking.TrackingStore
import com.premraj.safeshake.tracking.TrackingRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class DirectContact(val id: String, val status: String, val expiresAt: Long = 0, val revocationPending: Boolean = false)
data class DirectInvite(val inviteUrl: String, val expiresAt: Long)
data class DirectRevocationResult(val removedCount: Int, val pendingCount: Int, val retryable: Boolean)

/** SafeShake's own opted-in browser channel; no Business sender or WhatsApp access. */
class SafeShakeDirectApi(context: Context) {
    private val context = context.applicationContext
    private val owners = DirectOwnerStore(this.context)

    suspend fun contacts(endpoint: String): List<DirectContact> = withContext(Dispatchers.IO) {
        val origin = origin(endpoint)
        val owner = owners.getOrCreate(origin)
        register(owner)
        listContacts(owner)
    }

    private suspend fun listContacts(owner: DirectOwner): List<DirectContact> {
        val origin = owner.endpoint
        currentCoroutineContext().ensureActive()
        val response = request(origin, "/v1/direct/owners/${owner.id}/contacts", "GET", owner.secret)
        val rows = response.optJSONArray("contacts") ?: throw invalidResponse()
        if (rows.length() > DirectPolicy.MAX_CONTACTS) throw invalidResponse()
        val pending = owners.pendingRevocations().filter { it.endpoint == origin }.map { it.contactId }.toSet()
        val contacts = (0 until rows.length()).map { index ->
            val item = rows.optJSONObject(index) ?: throw invalidResponse()
            val id = item.opt("id") as? String ?: throw invalidResponse()
            val status = item.opt("status") as? String ?: throw invalidResponse()
            if (!DirectPolicy.validId(id) || status !in setOf("paired", "invited")) throw invalidResponse()
            DirectContact(id, status, timestamp(item, "expiresAt", required = false), id in pending)
        }
        if (contacts.map { it.id }.distinct().size != contacts.size) throw invalidResponse()
        return contacts
    }

    suspend fun invite(endpoint: String, contactId: String): DirectInvite = withContext(Dispatchers.IO) {
        require(DirectPolicy.validId(contactId)) { "Invalid SafeShake Direct contact identifier." }
        val origin = origin(endpoint)
        val owner = owners.getOrCreate(origin)
        register(owner)
        val response = request(origin, "/v1/direct/owners/${owner.id}/contacts/$contactId/invite", "POST", owner.secret,
            bodyProvider = {
                if (ContactRepository(context).contacts.first().none { it.id == contactId })
                    throw IllegalStateException("Add this trusted contact before creating an invitation.")
                if (owners.pendingRevocations().any { it.endpoint == origin && it.contactId == contactId })
                    throw IllegalStateException("This contact's alert removal is pending. Confirm removal before inviting again.")
                JSONObject()
            })
        val value = response.opt("inviteUrl") as? String ?: throw invalidResponse()
        val invite = DirectPolicy.inviteUrl(origin, value, BuildConfig.DEBUG) ?: throw invalidResponse()
        val expiresAt = timestamp(response, "expiresAt", required = true)
        if (expiresAt <= System.currentTimeMillis()) throw IllegalStateException("The invitation already expired. Create a new invitation.")
        DirectInvite(invite, expiresAt)
    }

    suspend fun revoke(endpoint: String, contactId: String) {
        if (!queueRevoke(endpoint, contactId)) return
        retryRevocations()
    }

    /** Persist this before removing a contact locally; an IO failure must not discard consent state. */
    suspend fun queueRevoke(endpoint: String, contactId: String): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        owners.queueRevocation(origin(endpoint), contactId)
    }

    suspend fun queueContactRemoval(contactId: String): Boolean = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        owners.queueContactRemoval(contactId)
    }

    /** Only replay already authorized removals with their original owner credentials. */
    suspend fun retryRevocations(): DirectRevocationResult = withContext(Dispatchers.IO) {
        var removed = 0
        var retryable = false
        val remoteIds = mutableMapOf<String, Set<String>>()
        for (row in owners.pendingRevocations().filterNot { it.blocked }) {
            currentCoroutineContext().ensureActive()
            val owner = owners.get(row.endpoint)
            if (owner == null) {
                owners.blockRevocation(row.endpoint, row.contactId)
                continue
            }
            try {
                // Old owner records predate server-specific pairing history. Never disclose
                // a contact ID to an unrelated server just because an owner exists there.
                val known = remoteIds.getOrPut(owner.endpoint) { listContacts(owner).map { it.id }.toSet() }
                if (row.contactId in known) {
                    request(owner.endpoint, "/v1/direct/owners/${owner.id}/contacts/${row.contactId}", "DELETE", owner.secret)
                }
                owners.completeRevocation(row.endpoint, row.contactId)
                removed++
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: TrackingHttpError) {
                when {
                    error.status in setOf(404, 410) -> { owners.completeRevocation(row.endpoint, row.contactId); removed++ }
                    error.status >= 500 || error.status == 429 -> retryable = true
                    else -> owners.blockRevocation(row.endpoint, row.contactId)
                }
            } catch (_: IOException) { retryable = true }
            catch (_: Exception) { owners.blockRevocation(row.endpoint, row.contactId) }
        }
        DirectRevocationResult(removed, owners.pendingRevocations().size, retryable)
    }

    suspend fun send(session: TrackingSession, contactIds: List<String>, photoId: String? = null,
        canSend: suspend () -> Boolean = { true }): String = withContext(Dispatchers.IO) {
        val origin = origin(session.endpoint)
        require(contactIds.size <= DirectPolicy.MAX_CONTACTS) { "Invalid Direct recipient selection." }
        require(photoId == null || DirectPolicy.validId(photoId)) { "Invalid Direct photo identifier." }
        require(DirectPolicy.validSecret(session.reader) && DirectPolicy.validSecret(session.writer)) { "Invalid Direct SOS credentials." }
        currentCoroutineContext().ensureActive()
        // Never register a new sender unexpectedly during an emergency.
        val owner = owners.get(origin)
            ?: return@withContext "SafeShake Direct is not configured. Pair trusted contacts in Direct setup before arming."
        try {
            if (recipients(session, contactIds, photoId, canSend).isEmpty()) throw SendSkipped()
            register(owner)
            currentCoroutineContext().ensureActive()
            if (recipients(session, contactIds, photoId, canSend).isEmpty()) throw SendSkipped()
            val remote = TrackingApi().create(session)
            if (remote.optString("state") != "active")
                return@withContext "SafeShake Direct unavailable: the SOS link is no longer active."
            var sentIds = emptyList<String>()
            val response = request(origin, "/v1/sessions/${session.reader}/direct", "POST", session.writer,
                headers = mapOf("X-Direct-Key" to owner.secret), bodyProvider = {
                    // Session creation may block: re-read settings, contacts, pending removals
                    // and the caller's photo tombstone immediately before writing the request.
                    currentCoroutineContext().ensureActive()
                    sentIds = recipients(session, contactIds, photoId, canSend)
                    if (sentIds.isEmpty()) throw SendSkipped()
                    JSONObject().put("ownerId", owner.id).put("contactIds", JSONArray(sentIds)).apply {
                        if (photoId != null) put("photoId", photoId)
                    }
                })
            val results = response.optJSONArray("results") ?: throw invalidResponse()
            if (results.length() > sentIds.size || response.optString("acceptedMeaning") != "provider_accepted_not_delivery") throw invalidResponse()
            val seen = mutableSetOf<String>()
            val attempts = (0 until results.length()).map { index ->
                val item = results.optJSONObject(index) ?: throw invalidResponse()
                val id = item.opt("contactId") as? String ?: throw invalidResponse()
                if (id !in sentIds || !seen.add(id)) throw invalidResponse()
                DirectAttemptStatus(item.optString("status"), (item.opt("previousStatus") as? String))
            } + List(sentIds.size - results.length()) { DirectAttemptStatus("unknown") }
            DirectPolicy.resultSummary(attempts)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: SendSkipped) { "SafeShake Direct skipped: sharing was disabled, recipients changed, the photo was deleted, or the SOS expired." }
        catch (error: TrackingHttpError) {
            if (error.status >= 500 || error.status == 429) throw error
            "SafeShake Direct rejected the request (${error.status}). Check pairing, active SOS and server setup. No recipient delivery is confirmed."
        }
    }

    private suspend fun recipients(session: TrackingSession, requested: List<String>, photoId: String?, canSend: suspend () -> Boolean): List<String> {
        currentCoroutineContext().ensureActive()
        if (!canSend() || !live(session)) return emptyList()
        val settings = SettingsRepository(context).settings.first()
        if (!settings.directAlertsEnabled || !settings.liveTrackingEnabled || !settings.sosLocationEnabled || settings.trackingEndpoint != session.endpoint)
            return emptyList()
        if (photoId != null && (!settings.photoEnabled || !settings.photoBackupEnabled)) return emptyList()
        if (TrackingStore(context).sessions().none {
                it.reader == session.reader && it.writer == session.writer && it.endpoint == session.endpoint && it.state == "active"
            }) return emptyList()
        val current = ContactRepository(context).contacts.first().map { it.id }
        val pending = owners.pendingRevocations().filter { it.endpoint == origin(session.endpoint) }.map { it.contactId }
        currentCoroutineContext().ensureActive()
        if (!canSend() || !live(session)) return emptyList()
        return DirectPolicy.recipients(requested, current, pending)
    }

    private fun live(session: TrackingSession) = session.expiresAt > System.currentTimeMillis() &&
        TrackingRuntime.activeReader == session.reader && TrackingRuntime.pendingEnds.stateFor(session.reader) == null

    private suspend fun register(owner: DirectOwner) {
        request(owner.endpoint, "/v1/direct/owners", "POST",
            body = JSONObject().put("id", owner.id).put("secret", owner.secret))
    }

    private suspend fun request(endpoint: String, path: String, method: String, bearer: String? = null,
        headers: Map<String, String> = emptyMap(), body: JSONObject? = null,
        bodyProvider: (suspend () -> JSONObject)? = null): JSONObject {
        currentCoroutineContext().ensureActive()
        val connection = URL(endpoint + path).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000; connection.readTimeout = 20_000
            connection.requestMethod = method
            connection.setRequestProperty("Accept", "application/json")
            if (bearer != null) connection.setRequestProperty("Authorization", "Bearer $bearer")
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null || bodyProvider != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setChunkedStreamingMode(8192)
                currentCoroutineContext().ensureActive()
                connection.outputStream.use { output ->
                    // Opening the stream can block while connecting. Do not publish a
                    // stale recipient list or consent snapshot after that wait.
                    currentCoroutineContext().ensureActive()
                    val fresh = bodyProvider?.invoke() ?: requireNotNull(body)
                    val bytes = fresh.toString().toByteArray(Charsets.UTF_8)
                    require(bytes.size <= DirectPolicy.MAX_HTTP_BYTES) { "SafeShake Direct request is too large." }
                    currentCoroutineContext().ensureActive()
                    output.write(bytes)
                }
            }
            currentCoroutineContext().ensureActive()
            val status = connection.responseCode
            if (status !in 200..299) throw TrackingHttpError(status)
            val text = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > DirectPolicy.MAX_HTTP_BYTES) throw invalidResponse()
                    output.write(buffer, 0, count)
                }
                String(output.toByteArray(), Charsets.UTF_8)
            }
            currentCoroutineContext().ensureActive()
            if (text.isBlank()) return JSONObject()
            return try { JSONObject(text) } catch (_: JSONException) { throw invalidResponse() }
        } finally { connection.disconnect() }
    }

    private fun origin(value: String): String = requireNotNull(DirectPolicy.endpoint(value, BuildConfig.DEBUG)) {
        "Use a valid HTTPS origin for SafeShake Direct."
    }

    private fun timestamp(item: JSONObject, field: String, required: Boolean): Long {
        val value = item.opt(field)
        if (value == null || value == JSONObject.NULL) { if (required) throw invalidResponse() else return 0 }
        if (value !is Number) throw invalidResponse()
        val number = value.toDouble()
        val integer = value.toLong()
        if (!number.isFinite() || integer < 0 || integer.toDouble() != number) throw invalidResponse()
        return integer
    }

    private fun invalidResponse() = IllegalStateException("SafeShake Direct returned an invalid response. Check the server version.")
    private class SendSkipped : Exception()
}
