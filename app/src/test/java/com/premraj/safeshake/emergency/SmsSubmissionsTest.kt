package com.premraj.safeshake.emergency

import org.junit.Assert.*
import org.junit.Test

class SmsSubmissionsTest {
    @Test fun waitForEveryInitialAttemptAndNotifyOnlyOnce() {
        val events = mutableListOf<Boolean>()
        val submissions = SmsSubmissions(3) { events.add(it) }
        submissions.record(2, true)
        submissions.record(2, false)
        submissions.record(1, false)
        assertTrue(events.isEmpty())
        submissions.record(0, false)
        submissions.record(0, true)
        assertEquals(listOf(true), events)
    }

    @Test fun allInitialRequestsBlockedSkipFollowUp() {
        val events = mutableListOf<Boolean>()
        SmsSubmissions(1) { events.add(it) }.record(0, false)
        assertEquals(listOf(false), events)
    }
}
