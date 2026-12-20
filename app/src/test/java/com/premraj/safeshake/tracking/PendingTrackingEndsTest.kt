package com.premraj.safeshake.tracking

import org.junit.Assert.*
import org.junit.Test

class PendingTrackingEndsTest {
    @Test fun safeIntentSurvivesRecoveryBeforeItsDiskWriteAndKeepsFirstTerminalChoice() {
        val pending = PendingTrackingEnds { 100L }
        pending.record("reader", "safe", 1_000L)
        assertEquals("safe", pending.stateFor("reader") ?: "stopped")
        pending.record("reader", "stopped", 1_000L)
        assertEquals("safe", pending.stateFor("reader"))
        pending.complete("reader")
        assertNull(pending.stateFor("reader"))
    }

    @Test fun expiryAndProcessRestartDiscardOnlyProcessLocalIntent() {
        var now = 100L
        val pending = PendingTrackingEnds { now }
        pending.record("reader", "safe", 1_000L)
        assertNull(PendingTrackingEnds { now }.stateFor("reader"))
        now = 1_000L
        pending.pruneExpired()
        assertNull(pending.stateFor("reader"))
    }
}
