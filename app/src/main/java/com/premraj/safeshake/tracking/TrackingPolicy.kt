package com.premraj.safeshake.tracking

import java.net.URI
import java.security.SecureRandom
import java.util.Base64

object TrackingPolicy {
    const val SESSION_MS = 2 * 60 * 60 * 1000L
    fun endpoint(value: String, debug: Boolean): String? = runCatching {
        val uri = URI(value.trim().trimEnd('/'))
        require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null)
        require(uri.rawPath.isNullOrEmpty() && uri.host != null && uri.port in -1..65535 && uri.port != 0)
        require(uri.scheme == "https" || (debug && uri.scheme == "http" && uri.host in listOf("localhost", "127.0.0.1", "10.0.2.2")))
        uri.toASCIIString()
    }.getOrNull()
    fun token(nowEpochMs: Long = System.currentTimeMillis()): String {
        val issuedSeconds = nowEpochMs / 1_000L
        require(issuedSeconds in 0..0xffff_ffffL)
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        bytes[0] = 1
        for (index in 0..3) bytes[index + 1] = (issuedSeconds ushr (24 - index * 8)).toByte()
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
    fun usableFix(timestamp: Long, now: Long) = timestamp in (now - 900_000L)..(now + 60_000L)
}
