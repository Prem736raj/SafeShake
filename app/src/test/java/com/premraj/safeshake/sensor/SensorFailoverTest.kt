package com.premraj.safeshake.sensor

import org.junit.Assert.*
import org.junit.Test

class SensorFailoverTest {
    @Test fun zeroStreamTimesOutButStationaryGravityKeepsTheWatchdogAlive() {
        var now = 0L
        val source = SensorFailover(listOf("wake", "regular"), { true }, {}, { now })
        assertTrue(source.start())
        fun sample(z: Float) {
            now += 20L
            if (usableAccelerometerReading(0f, 0f, z)) source.noteReading(source.selected!!)
        }
        repeat(150) { sample(0f) }
        assertFalse(source.receiving)
        assertTrue(source.check())
        assertEquals("regular", source.selected)
        repeat(300) { sample(9.81f) }
        assertTrue(source.check())
        assertTrue(source.receiving)
        assertFalse(usableAccelerometerReading(0f, Float.NaN, 9.81f))
        assertFalse(usableAccelerometerReading(Float.POSITIVE_INFINITY, 0f, 0f))
    }

    @Test fun aRegisteredButSilentWakeUpSensorFallsBackToTheRegularSensor() {
        var now = 0L
        val selected = mutableListOf<String>()
        val source = SensorFailover(listOf("wake", "regular"), { true }, {}, { now }, selected::add)
        assertTrue(source.start())
        now = SensorFailover.STALL_TIMEOUT_MS
        assertTrue(source.check())
        assertEquals(listOf("wake", "regular"), selected)
        assertFalse(source.noteReading("wake"))
        assertTrue(source.noteReading("regular"))
        assertTrue(source.receiving)
    }

    @Test fun healthyReadingsPreventFailoverAndStoppedReadingsCannotRestartIt() {
        var now = 0L
        val source = SensorFailover(listOf("wake", "regular"), { true }, {}, { now })
        assertTrue(source.start())
        repeat(8) {
            now += 2_000
            assertTrue(source.noteReading("wake"))
            assertTrue(source.check())
            assertEquals("wake", source.selected)
        }
        source.stop()
        assertFalse(source.noteReading("wake"))
        assertFalse(source.check())
    }

    @Test fun registrationFailureTriesAnotherCandidateAndExhaustionReportsFailure() {
        var now = 0L
        val attempts = mutableListOf<String>()
        val source = SensorFailover(listOf("broken", "regular"), {
            attempts.add(it); it != "broken"
        }, {}, { now })
        assertTrue(source.start())
        assertEquals(listOf("broken", "regular"), attempts)
        now = SensorFailover.STALL_TIMEOUT_MS
        assertFalse(source.check())
        assertNull(source.selected)
        assertFalse(source.receiving)
    }
}
