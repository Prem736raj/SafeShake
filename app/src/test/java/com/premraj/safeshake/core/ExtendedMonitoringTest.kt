package com.premraj.safeshake.core

import com.premraj.safeshake.data.AppSettings
import org.junit.Assert.*
import org.junit.Test

class ExtendedMonitoringTest {
    @Test fun renewalRequiresOptInAndHealthyRunningService() {
        assertFalse(AppSettings().extendMonitoring)
        assertTrue(MonitoringPolicy.RENEW_AFTER_MS in 1 until MonitoringPolicy.FALLBACK_SESSION_MS)
        for (mask in 0..15) {
            fun flag(bit: Int) = (mask and bit) != 0
            assertEquals(mask == 15, MonitoringPolicy.canRenew(flag(1), flag(2), flag(4), flag(8)))
        }
    }
}
