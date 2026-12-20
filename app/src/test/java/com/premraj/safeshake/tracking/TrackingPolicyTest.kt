package com.premraj.safeshake.tracking

import org.junit.Assert.*
import org.junit.Test

class TrackingPolicyTest {
    @Test fun releaseRequiresHttpsAndRejectsEmbeddedCredentialsAndRoutes() {
        assertEquals("https://example.com", TrackingPolicy.endpoint("https://example.com/", false))
        for (url in listOf("http://localhost:8787", "https://user:secret@example.com", "https://example.com/path", "https://example.com#token", "https://example.com?key=x", "file:///tmp/test", "https://example.com:0")) assertNull(url, TrackingPolicy.endpoint(url, false))
    }
    @Test fun debugAllowsOnlyNamedLocalHttpHosts() {
        assertEquals("http://localhost:8787", TrackingPolicy.endpoint("http://localhost:8787", true))
        assertEquals("http://10.0.2.2:8787", TrackingPolicy.endpoint("http://10.0.2.2:8787", true))
        assertNull(TrackingPolicy.endpoint("http://example.com", true))
    }
    @Test fun credentialsAreDistinctVersionedTokensWith216RandomBits() {
        val tokens = (1..100).map { TrackingPolicy.token() }
        assertEquals(100, tokens.toSet().size)
        assertTrue(tokens.all { it.matches(Regex("[A-Za-z0-9_-]{43}")) })
    }
    @Test fun credentialIssueTimeIsVersionedUnsignedBigEndianSeconds() {
        val token = TrackingPolicy.token(0x89ab_cdefL * 1_000L + 999L)
        val bytes = java.util.Base64.getUrlDecoder().decode(token)
        assertEquals(32, bytes.size)
        assertEquals(1, bytes[0].toInt())
        val issued = (1..4).fold(0L) { value, index -> (value shl 8) or (bytes[index].toLong() and 255) }
        assertEquals(0x89ab_cdefL, issued)
        assertEquals(27, bytes.copyOfRange(5, bytes.size).size)
    }
    @Test fun staleOrFutureFixesAreNotQueued() {
        assertTrue(TrackingPolicy.usableFix(1000000, 1000000))
        assertFalse(TrackingPolicy.usableFix(99999, 1000000))
        assertFalse(TrackingPolicy.usableFix(1060001, 1000000))
    }
}
