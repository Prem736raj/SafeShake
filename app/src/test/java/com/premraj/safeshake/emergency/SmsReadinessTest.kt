package com.premraj.safeshake.emergency

import org.junit.Assert.*
import org.junit.Test

class SmsReadinessTest {
    @Test fun redmiWithLegacySmsAndNoMessagingFeatureKeepsDefaultSim() {
        val result = SmsReadiness.evaluate(granted = true, messaging = false, legacySms = true, subscription = 1)
        assertEquals(1, result.subscriptionId)
        assertNull(result.problem)
    }

    @Test fun modernMessagingSupportDoesNotNeedLegacyFlag() {
        assertEquals(3, SmsReadiness.evaluate(true, true, false, 3).subscriptionId)
    }

    @Test fun noGuessingTheSimOrIgnoringPermissionOrHardware() {
        for (blocked in listOf(
            SmsReadiness.evaluate(false, true, true, 1),
            SmsReadiness.evaluate(true, false, false, 1),
            SmsReadiness.evaluate(true, true, true, -1),
            SmsReadiness.evaluate(true, false, true, Int.MAX_VALUE),
        )) {
            assertNull(blocked.subscriptionId)
            assertFalse(blocked.problem.isNullOrBlank())
        }
    }
}
