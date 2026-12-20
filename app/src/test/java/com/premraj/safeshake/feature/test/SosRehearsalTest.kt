package com.premraj.safeshake.feature.test

import org.junit.Assert.*
import org.junit.Test

class SosRehearsalTest {
    @Test fun fiveTicksReachMockActiveThenMockSafe() {
        var phase = RehearsalPhase.COUNTDOWN
        for (seconds in SosRehearsal.COUNTDOWN_SECONDS downTo 1) {
            phase = SosRehearsal.afterTick(seconds)
            assertEquals(if (seconds > 1) RehearsalPhase.COUNTDOWN else RehearsalPhase.ACTIVE, phase)
        }
        assertEquals(RehearsalPhase.SAFE, SosRehearsal.afterSafe(phase))
    }
    @Test fun cancellationOnlyCancelsAnUnfinishedCountdown() {
        assertEquals(RehearsalPhase.CANCELLED, SosRehearsal.afterCancel(RehearsalPhase.COUNTDOWN))
        assertEquals(RehearsalPhase.IDLE, SosRehearsal.afterSafe(RehearsalPhase.IDLE))
        assertEquals(RehearsalPhase.ACTIVE, SosRehearsal.afterCancel(RehearsalPhase.ACTIVE))
    }
}
