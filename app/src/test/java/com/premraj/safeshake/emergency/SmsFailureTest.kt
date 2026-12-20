package com.premraj.safeshake.emergency

import org.junit.Assert.*
import org.junit.Test

class SmsFailureTest {
    @Test fun carrierProblemsRemainActionableAndNeverClaimDelivery() {
        assertTrue(SmsFailure.description(2).contains("radio"))
        assertTrue(SmsFailure.description(4).contains("service"))
        assertTrue(SmsFailure.description(32).contains("SIM"))
        val result = AlertDeliveryResult(failedCount = 1, failureReasons = listOf(SmsFailure.description(10))).summary()
        assertTrue(result.contains("1 failed")); assertTrue(result.contains("rejected"))
        assertTrue(result.contains("receipt is not confirmed"))
    }
}
