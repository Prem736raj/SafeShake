package com.premraj.safeshake

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.premraj.safeshake.core.GestureCpuLease
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GestureCpuLeaseTest {
    @Test fun renewingATimedGestureLeaseDoesNotReleaseItAtTheOldDeadline() {
        val lease = GestureCpuLease(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            assertTrue(lease.hold(100))
            assertTrue(lease.hold(1_000))
            Thread.sleep(180)
            assertTrue("The latest gesture must outlive the first gesture's timeout", lease.isHeld())
        } finally { lease.release() }
        assertFalse(lease.isHeld())
    }
}
