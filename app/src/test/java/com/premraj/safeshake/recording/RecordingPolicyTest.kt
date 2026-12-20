package com.premraj.safeshake.recording
import org.junit.Assert.*
import org.junit.Test
class RecordingPolicyTest {
    @Test fun finalSegmentCannotExtendTheSessionDeadline() {
        assertEquals(60_000L, RecordingPolicy.segmentDuration(0))
        assertEquals(1L, RecordingPolicy.segmentDuration(RecordingPolicy.SESSION_MS - 1))
        assertEquals(0L, RecordingPolicy.segmentDuration(RecordingPolicy.SESSION_MS))
        assertEquals(0L, RecordingPolicy.segmentDuration(RecordingPolicy.SESSION_MS + 1))
    }
    @Test fun recordingIsBoundedAndReservesRoomForAWholeClip() {
        assertTrue(RecordingPolicy.canStart(0, 0))
        assertFalse(RecordingPolicy.canStart(RecordingPolicy.MAX_STORAGE_BYTES, 0))
        assertFalse(RecordingPolicy.canStart(0, RecordingPolicy.SESSION_MS))
    }
    @Test fun completedClipsExpireAfterSevenDays() {
        assertTrue(RecordingPolicy.retained(1, RecordingPolicy.RETENTION_MS))
        assertFalse(RecordingPolicy.retained(0, RecordingPolicy.RETENTION_MS))
    }
    @Test fun filenamesRejectPathsAndUntrustedIdentifiers() {
        assertTrue(RecordingPolicy.validId("00000000-0000-0000-0000-000000000000"))
        assertFalse(RecordingPolicy.validId("../recording")); assertFalse(RecordingPolicy.validId("secret.m4a"))
    }
}
