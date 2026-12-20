package com.premraj.safeshake.emergency

import com.premraj.safeshake.core.EmergencyLocation
import org.junit.Assert.*
import org.junit.Test

class SosLocationUpdatePolicyTest {
    @Test fun olderWeakerAndEquivalentPinsCannotReplaceTheInitialMap() {
        val initial = EmergencyLocation(25.0, 91.0, 20f, 1000, true)
        for (candidate in listOf(
            initial.copy(latitude = 24.5, timestampEpochMs = 900, accuracyMeters = 2f),
            initial.copy(longitude = 92.0, timestampEpochMs = 1100, accuracyMeters = 400f),
            initial.copy(latitude = 24.5), null,
        )) {
            assertFalse(SosLocationUpdatePolicy.useful(initial, candidate, null, null))
            assertTrue(SosLocationUpdatePolicy.useful(initial, candidate, null, "https://example.org/track#new"))
            assertEquals(initial, SosLocationUpdatePolicy.best(initial, candidate))
        }
        val better = initial.copy(latitude = 25.1, accuracyMeters = 5f)
        assertEquals(better, SosLocationUpdatePolicy.best(initial, better))
    }

    @Test fun onlyNewLocationOrANewPrivateLinkNeedsASecondSms() {
        val cached = EmergencyLocation(25.0, 91.0, 20f, 1000, true)
        assertFalse(SosLocationUpdatePolicy.useful(cached, cached.copy(fromFallback = false), null, null))
        assertTrue(SosLocationUpdatePolicy.useful(cached, cached.copy(timestampEpochMs = 2000), null, null))
        assertTrue(SosLocationUpdatePolicy.useful(null, cached, null, null))
        assertTrue(SosLocationUpdatePolicy.useful(null, null, null, "https://example.com/track#private"))
        assertFalse(SosLocationUpdatePolicy.useful(null, null, null, null))
    }
}
