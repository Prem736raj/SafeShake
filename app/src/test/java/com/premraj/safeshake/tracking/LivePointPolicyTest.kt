package com.premraj.safeshake.tracking

import com.premraj.safeshake.core.EmergencyLocation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LivePointPolicyTest {
    private val now = 1_900_000_000_000L
    private val fix = EmergencyLocation(25.0, 91.0, 10f, now, false)

    @Test fun repeatedAndOutOfOrderFixesDoNotAdvanceTheQueue() {
        assertTrue(LivePointPolicy.canReplace(null, fix, now))
        assertFalse(LivePointPolicy.canReplace(fix, fix, now))
        assertFalse(LivePointPolicy.canReplace(fix, fix.copy(timestampEpochMs = now - 1), now))
        assertFalse(LivePointPolicy.canReplace(null, fix, now + 901_000))
        assertTrue(LivePointPolicy.canReplace(fix, fix.copy(accuracyMeters = 8f), now))
        assertTrue(LivePointPolicy.canReplace(fix, fix.copy(timestampEpochMs = now + 1), now))
    }

    @Test fun staleFixesAreSkippedAndARejectedPointDoesNotEndTheSession() = runBlocking {
        assertFalse(LivePointPolicy.submit(fix, now + 901_000) { fail("Submitted stale location") })
        assertFalse(LivePointPolicy.submit(fix, now + 900_000) { throw TrackingHttpError(400) })
        assertTrue(LivePointPolicy.submit(fix, now) {})
        for (status in listOf(401, 409, 410, 503)) {
            val error = runCatching { LivePointPolicy.submit(fix, now) { throw TrackingHttpError(status) } }.exceptionOrNull()
            assertEquals(status, (error as TrackingHttpError).status)
        }
    }
}
