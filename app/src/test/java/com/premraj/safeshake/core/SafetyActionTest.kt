package com.premraj.safeshake.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class SafetyActionTest {
    @Test fun failedBookkeepingDoesNotPreventNextEmergencyAction() = runBlocking {
        var failures = 0
        var alerts = 0
        val stored = attemptSafetyAction(onFailure = { failures++ }) { throw IOException("full storage") }
        attemptSafetyAction { alerts++ }
        assertNull(stored)
        assertEquals(1, failures)
        assertEquals(1, alerts)
    }

    @Test fun cancelledSessionNeverContinuesToItsNextAction() {
        var alerts = 0
        assertThrows(CancellationException::class.java) {
            runBlocking {
                attemptSafetyAction { throw CancellationException("SOS ended") }
                alerts++
            }
        }
        assertEquals(0, alerts)
    }

    @Test fun fallbackSensingDeadlineUsesElapsedTimeAndHasAnExactBoundary() {
        val armedAt = 50_000L
        assertFalse(MonitoringPolicy.fallbackExpired(armedAt, armedAt + MonitoringPolicy.FALLBACK_SESSION_MS - 1))
        assertTrue(MonitoringPolicy.fallbackExpired(armedAt, armedAt + MonitoringPolicy.FALLBACK_SESSION_MS))
        assertTrue(MonitoringPolicy.fallbackExpired(armedAt, armedAt + MonitoringPolicy.FALLBACK_SESSION_MS + 1))
    }
}
