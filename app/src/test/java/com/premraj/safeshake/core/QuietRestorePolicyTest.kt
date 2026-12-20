package com.premraj.safeshake.core

import org.junit.Assert.*
import org.junit.Test

class QuietRestorePolicyTest {
    @Test fun restoresOnlyTheVolumeThatTheSessionStillControls() {
        assertTrue(QuietRestorePolicy.shouldRestore(current = 0, applied = 0))
        assertTrue(QuietRestorePolicy.shouldRestore(current = 1, applied = 1))
        assertFalse(QuietRestorePolicy.shouldRestore(current = 4, applied = 0))
        assertFalse(QuietRestorePolicy.shouldRestore(current = 0, applied = 1))
    }
}
