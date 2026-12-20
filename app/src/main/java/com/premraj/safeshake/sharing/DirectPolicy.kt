package com.premraj.safeshake.sharing

import com.premraj.safeshake.tracking.TrackingPolicy
import java.net.URI
import java.util.Locale

data class DirectAttemptStatus(val status: String, val previousStatus: String? = null)

/** Pure input and reporting rules; no permissions, network calls or recipient discovery. */
object DirectPolicy {
    const val MAX_ORIGINS = 5
    const val MAX_CONTACTS = 5
    const val MAX_REVOCATIONS = MAX_ORIGINS * MAX_CONTACTS
    const val MAX_STORE_BYTES = 8192
    const val MAX_HTTP_BYTES = 16 * 1024
    private val uuid = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    private val token = Regex("[A-Za-z0-9_-]{43}")

    fun validId(value: String): Boolean = uuid.matches(value)
    fun validSecret(value: String): Boolean = token.matches(value)

    fun endpoint(value: String, debug: Boolean): String? = runCatching {
        val input = URI(requireNotNull(TrackingPolicy.endpoint(value, debug)))
        val port = input.port.takeUnless { it == if (input.scheme == "https") 443 else 80 } ?: -1
        URI(input.scheme, null, input.host.lowercase(Locale.ROOT), port, null, null, null).toASCIIString()
            .also { require(it.length <= 512) }
    }.getOrNull()

    /** Accept only this configured server's exact invitation route and token fragment. */
    fun inviteUrl(endpoint: String, value: String, debug: Boolean): String? = runCatching {
        val origin = requireNotNull(DirectPolicy.endpoint(endpoint, debug))
        require(value.length <= 600)
        val source = URI(origin)
        val invite = URI(value)
        require(invite.rawUserInfo == null && invite.rawQuery == null && invite.rawPath == "/direct")
        require(invite.scheme == source.scheme && invite.host.equals(source.host, ignoreCase = true))
        require(port(invite) == port(source))
        val fragment = requireNotNull(invite.rawFragment)
        require(fragment.startsWith("invite="))
        val secret = fragment.removePrefix("invite=")
        require(validSecret(secret))
        "$origin/direct#invite=$secret"
    }.getOrNull()

    fun recipients(requested: List<String>, current: Collection<String>, revoking: Collection<String> = emptyList()): List<String> {
        val saved = current.toSet()
        val stopped = revoking.toSet()
        return requested.asSequence().filter { validId(it) && it in saved && it !in stopped }
            .distinct().take(MAX_CONTACTS).toList()
    }

    fun resultSummary(results: List<DirectAttemptStatus>): String {
        val statuses = results.map { if (it.status == "already_attempted") it.previousStatus else it.status }
        val accepted = statuses.count { it == "accepted" }
        val failed = statuses.count { it == "failed" }
        val skipped = statuses.count { it == "not_paired" }
        val pairing = if (skipped > 0) ", $skipped skipped for missing pairing" else ""
        return "SafeShake Direct: $accepted provider-accepted, $failed failed$pairing, ${statuses.size - accepted - failed - skipped} unconfirmed. Acceptance is not confirmed recipient delivery."
    }

    private fun port(uri: URI): Int = if (uri.port >= 0) uri.port else if (uri.scheme == "https") 443 else 80
}
