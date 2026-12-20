package com.premraj.safeshake.sensor

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class SafetyGestureDetectorTest {
    private data class Chop(
        val startMs: Long,
        val amplitude: Float,
        val cycleMs: Long,
        val axis: Int = 0,
        val hasReturn: Boolean = true,
    )

    private data class Replay(
        val actions: List<Pair<Long, GestureAction>>,
        val emergencyPeaks: List<Long>,
        val hasPendingResolution: Boolean,
    ) {
        val actionTypes: List<GestureAction> get() = actions.map { it.second }
    }

    private fun chops(count: Int, amplitude: Float, cycleMs: Long, spacingMs: Long = cycleMs + 60L, axis: Int = 0) =
        List(count) { Chop(600L + it * spacingMs, amplitude, cycleMs, axis) }

    private fun sample(detector: SafetyGestureDetector, time: Long, chops: List<Chop>): GestureReading {
        val acceleration = floatArrayOf(0f, 0f, 9.81f)
        for (chop in chops) {
            val phase = time - chop.startMs
            if (phase in 0L until chop.cycleMs && (chop.hasReturn || phase < chop.cycleMs / 2L)) {
                acceleration[chop.axis] += (chop.amplitude * sin(2 * PI * phase / chop.cycleMs)).toFloat()
            }
        }
        return detector.process(time * 1_000_000L, acceleration[0], acceleration[1], acceleration[2])
    }

    private fun replay(chops: List<Chop>, hz: Int = 50, sensitivity: Sensitivity = Sensitivity.NORMAL): Replay {
        val detector = SafetyGestureDetector { sensitivity }
        val actions = mutableListOf<Pair<Long, GestureAction>>()
        val emergencyPeaks = mutableListOf<Long>()
        val end = chops.maxOf { it.startMs + it.cycleMs } + 1_400L
        for (time in 0L..end step (1_000L / hz)) {
            val reading = sample(detector, time, chops)
            if (reading.emergencyPeakDetected) emergencyPeaks += time
            reading.action?.let { actions += time to it }
            detector.resolveIdle(time)?.let { actions += time to it }
        }
        return Replay(actions, emergencyPeaks, detector.hasPendingResolution)
    }

    @Test fun gentleTwoChopsBelowTheOldThresholdOperateFlashlight() {
        for (hz in listOf(25, 50, 100)) for (axis in 0..2) {
            val result = replay(chops(2, 5f, 320, axis = axis), hz)
            assertEquals("$hz Hz axis $axis", listOf(GestureAction.FLASHLIGHT), result.actionTypes)
            assertEquals("Each return is part of its chop", 2, result.emergencyPeaks.size)
        }
    }

    @Test fun continuousFastChopsAcrossSensorPhasesCountOnlyCompleteCycles() {
        // Include 35 offsets per cadence to match the Redmi audit sweep.
        for (cycle in listOf(160L, 180L, 200L, 220L, 240L)) for (hz in listOf(25, 50, 100)) {
            for (offset in 0L until (1_000L / hz) step 2L) {
                val label = "$cycle ms at $hz Hz offset $offset"
                val sequence = chops(5, 10f, cycle, spacingMs = cycle).map { it.copy(startMs = it.startMs + offset) }
                val pair = replay(sequence.take(2), hz)
                assertEquals(label, listOf(GestureAction.FLASHLIGHT), pair.actionTypes)
                assertEquals(label, 2, pair.emergencyPeaks.size)
                val partial = replay(sequence.take(4) + sequence.last().copy(hasReturn = false), hz)
                assertTrue(label, partial.actionTypes.isEmpty())
                assertEquals(label, 4, partial.emergencyPeaks.size)
                val full = replay(sequence, hz)
                assertEquals(label, listOf(GestureAction.SOS), full.actionTypes)
                assertEquals(label, 5, full.emergencyPeaks.size)
                assertEquals(label, full.emergencyPeaks.last(), full.actions.single().first)
            }
        }
    }

    @Test fun rapidVibrationsCannotBecomeAnSosByCountingEveryOtherPeak() {
        for (cycle in listOf(80L, 100L, 120L)) for (hz in listOf(25, 50, 100)) {
            val result = replay(chops(18, 10f, cycle, spacingMs = cycle), hz)
            assertTrue("$cycle ms at $hz Hz", result.actionTypes.isEmpty())
        }
    }

    @Test fun quickOneSidedImpactsDoNotQualifyForTheShorterDebounce() {
        for (hz in listOf(25, 50, 100)) {
            val sequence = chops(2, 12f, 160, spacingMs = 160).map { it.copy(hasReturn = false) }
            val result = replay(sequence, hz)
            assertTrue(result.actionTypes.isEmpty())
            assertTrue(result.emergencyPeaks.isEmpty())
        }
    }

    @Test fun slowerReturnStrokesAreNotExtraShakes() {
        for (cycle in listOf(320L, 480L, 520L, 600L)) for (hz in listOf(25, 50, 100)) {
            val result = replay(chops(2, 16f, cycle), hz)
            assertEquals("$cycle ms at $hz Hz", listOf(GestureAction.FLASHLIGHT), result.actionTypes)
            assertEquals("$cycle ms at $hz Hz", 2, result.emergencyPeaks.size)
        }
    }

    @Test fun fiveCompleteChopsWorkAcrossAxesRatesStrengthsAndPacesWithoutEarlyTorch() {
        for (hz in listOf(25, 50, 100)) for (axis in 0..2) {
            for (amplitude in listOf(5f, 9f, 16f, 24f)) for (cycle in listOf(200L, 320L, 480L, 600L, 800L)) {
                for (spacing in listOf(cycle + 60L, 900L)) {
                    val sequence = chops(5, amplitude, cycle, spacing, axis)
                    val result = replay(sequence, hz)
                    val label = "$hz Hz axis $axis strength $amplitude cycle $cycle spacing $spacing"
                    assertEquals(label, listOf(GestureAction.SOS), result.actionTypes)
                    assertEquals(label, 5, result.emergencyPeaks.size)
                    assertEquals(label, result.emergencyPeaks.last(), result.actions.single().first)
                    assertTrue(label, result.actions.single().first >= sequence.last().startMs + cycle / 2L)
                    assertFalse(label, result.hasPendingResolution)
                }
            }
        }
    }

    @Test fun flashlightStrengthAloneDoesNotActivateSos() {
        val result = replay(chops(5, 3.8f, 320))
        assertTrue(result.actionTypes.isEmpty())
        assertTrue(result.emergencyPeaks.isEmpty())
        assertFalse(result.hasPendingResolution)
    }

    @Test fun slowReturnBetweenFastCyclesKeepsAllFiveAndNeverResolvesAnEarlyPair() {
        // Outward strokes 2 and 3 are over one second apart. The real pause
        // between the second return and next outward stroke is under a second.
        // The final return is also late relative to the previous return.
        for (hz in listOf(25, 50, 100)) for (axis in 0..2) {
            val sequence = listOf(
                Chop(600L, 8f, 220, axis),
                Chop(980L, 12f, 800, axis),
                Chop(2_090L, 10f, 240, axis),
                Chop(2_520L, 8f, 240, axis),
                Chop(3_400L, 12f, 840, axis),
            )
            val result = replay(sequence, hz)
            assertEquals("$hz Hz axis $axis", listOf(GestureAction.SOS), result.actionTypes)
            assertEquals(5, result.emergencyPeaks.size)
            assertEquals(result.emergencyPeaks.last(), result.actions.single().first)
        }
    }

    @Test fun twoDistinctStrongPairsStayTwoFlashlightToggles() {
        for (hz in listOf(25, 50, 100)) {
            val sequence = listOf(600L, 980L, 2_280L, 2_660L).map { Chop(it, 10f, 320) }
            val result = replay(sequence, hz)
            assertEquals(listOf(GestureAction.FLASHLIGHT, GestureAction.FLASHLIGHT), result.actionTypes)
            assertEquals(4, result.emergencyPeaks.size)
        }
    }

    @Test fun sevenLightOnlyCyclesNeverLeaveAStrayFlashlightPair() {
        for (hz in listOf(25, 50, 100)) {
            val result = replay(chops(7, 3.8f, 320), hz)
            assertTrue(result.actionTypes.isEmpty())
            assertTrue(result.emergencyPeaks.isEmpty())
            assertFalse(result.hasPendingResolution)
        }
    }

    @Test fun unevenChopStrengthDurationAndSpacingStillProduceOneSos() {
        for (hz in listOf(25, 50, 100)) for (axis in 0..2) for (offset in listOf(0L, 13L, 47L)) {
            val sequence = listOf(
                Chop(600L + offset, 24f, 600, axis),
                Chop(1_320L + offset, 6f, 240, axis),
                Chop(1_860L + offset, 16f, 600, axis),
                Chop(2_660L + offset, 5f, 480, axis),
                Chop(3_460L + offset, 9f, 320, axis),
            )
            val result = replay(sequence, hz)
            assertEquals("$hz Hz axis $axis offset $offset", listOf(GestureAction.SOS), result.actionTypes)
            assertEquals(5, result.emergencyPeaks.size)
        }
    }

    @Test fun sensitivitySettingsRecognizeCompleteChopsAtTheirSelectedStrength() {
        for (sensitivity in Sensitivity.entries) for (hz in listOf(25, 50, 100)) for (axis in 0..2) {
            val sequence = chops(5, sensitivity.thresholdMps2 + 1.5f, 480, 800, axis)
            assertEquals("$sensitivity $hz Hz axis $axis", listOf(GestureAction.SOS), replay(sequence, hz, sensitivity).actionTypes)
        }
    }

    @Test fun anIgnoredLightBurstDoesNotKeepTheCpuWaitingForAnAction() {
        val detector = SafetyGestureDetector { Sensitivity.NORMAL }
        for (time in 0L..2_300L step 20L) {
            val elapsed = time - 600L
            val active = elapsed >= 0 && elapsed / 400L < 5 && elapsed % 400L < 60L
            detector.process(time * 1_000_000L, if (active) 3.8f else 0f, 0f, 9.81f)
            detector.resolveIdle(time)
        }
        assertFalse(detector.hasPendingResolution)
    }

    @Test fun smallVibrationsAndWeakWalkingMotionDoNotToggleTorchOrSos() {
        for (sensitivity in Sensitivity.entries) for (hz in listOf(25, 50, 100)) for (axis in 0..2) {
            for (cycle in listOf(320L, 600L)) {
                val result = replay(chops(20, 2f, cycle, axis = axis), hz, sensitivity)
                assertTrue("$sensitivity $hz Hz axis $axis cycle $cycle", result.actionTypes.isEmpty())
                assertTrue(result.emergencyPeaks.isEmpty())
            }
        }
    }

    @Test fun oneChopAndThreeChopsDoNotToggleTorch() {
        assertTrue(replay(chops(1, 5f, 320)).actionTypes.isEmpty())
        assertTrue(replay(chops(3, 5f, 320)).actionTypes.isEmpty())
    }

    @Test fun aSecondPairCanTurnTheLightOffWithoutAnExtraLongLockout() {
        val sequence = listOf(600L, 1_000L, 2_200L, 2_600L).map { Chop(it, 3.8f, 320) }
        assertEquals(listOf(GestureAction.FLASHLIGHT, GestureAction.FLASHLIGHT), replay(sequence).actionTypes)
    }

    @Test fun aRecentFlashlightToggleDoesNotMaskAnEmergencyBurst() {
        val torch = listOf(Chop(600L, 3.8f, 320), Chop(1_000L, 3.8f, 320))
        val emergency = List(5) { Chop(2_200L + it * 380L, 5f, 320) }
        assertEquals(listOf(GestureAction.FLASHLIGHT, GestureAction.SOS), replay(torch + emergency).actionTypes)
    }

    @Test fun fourStrongChopsAndFilterReboundCannotBecomeAFifthSosChop() {
        for (hz in listOf(25, 50, 100)) for (axis in 0..2) for (cycle in listOf(320L, 600L, 800L)) {
            val result = replay(chops(4, 24f, cycle, axis = axis), hz)
            assertFalse("$hz Hz axis $axis cycle $cycle", result.actionTypes.contains(GestureAction.SOS))
            assertEquals(4, result.emergencyPeaks.size)
        }
    }

    @Test fun fifthChopNeedsItsReturnBeforeEmergencyCanStart() {
        val sequence = chops(4, 5f, 320) + Chop(2_120L, 5f, 320, hasReturn = false)
        val result = replay(sequence)
        assertFalse(result.actionTypes.contains(GestureAction.SOS))
        assertEquals(4, result.emergencyPeaks.size)
    }

    @Test fun oneSidedImpactsDoNotBecomeSosChops() {
        val detector = SafetyGestureDetector { Sensitivity.NORMAL }
        val actions = mutableListOf<GestureAction>()
        var emergencyPeaks = 0
        for (time in 0L..4_500L step 20L) {
            val elapsed = time - 600L
            val active = elapsed >= 0 && elapsed / 400L < 5 && elapsed % 400L < 60L
            val reading = detector.process(time * 1_000_000L, if (active) 18f else 0f, 0f, 9.81f)
            if (reading.emergencyPeakDetected) emergencyPeaks++
            reading.action?.let(actions::add)
            detector.resolveIdle(time)?.let(actions::add)
        }
        assertEquals(0, emergencyPeaks)
        assertFalse(actions.contains(GestureAction.SOS))
    }

    @Test fun heldAccelerationDoesNotStartSos() {
        val detector = SafetyGestureDetector { Sensitivity.NORMAL }
        val actions = mutableListOf<GestureAction>()
        var emergencyPeaks = 0
        for (time in 0L..7_000L step 20L) {
            val held = time in 600L..4_000L
            val reading = detector.process(time * 1_000_000L, if (held) 18f else 0f, 0f, 9.81f)
            if (reading.emergencyPeakDetected) emergencyPeaks++
            reading.action?.let(actions::add)
            detector.resolveIdle(time)?.let(actions::add)
        }
        assertTrue(emergencyPeaks <= 1)
        assertFalse(actions.contains(GestureAction.SOS))
    }

    @Test fun aLongPauseBreaksTheEmergencySequence() {
        val sequence = chops(4, 5f, 320) + Chop(3_500L, 5f, 320)
        val result = replay(sequence)
        assertEquals(5, result.emergencyPeaks.size)
        assertFalse(result.actionTypes.contains(GestureAction.SOS))
        assertFalse(result.hasPendingResolution)
    }

    @Test fun resetDiscardsThePreviousEmergencyCount() {
        val detector = SafetyGestureDetector { Sensitivity.NORMAL }
        val sequence = chops(4, 5f, 320) + Chop(2_300L, 5f, 320)
        val actions = mutableListOf<GestureAction>()
        for (time in 0L..4_000L step 20L) {
            if (time == 2_200L) detector.reset()
            sample(detector, time, sequence).action?.let(actions::add)
            detector.resolveIdle(time)?.let(actions::add)
        }
        assertFalse(actions.contains(GestureAction.SOS))
        assertFalse(detector.hasPendingResolution)
    }

    @Test fun sosCooldownIgnoresFollowThroughThenAllowsFlashlightAgain() {
        val sos = chops(5, 5f, 320)
        val followThrough = listOf(Chop(2_800L, 5f, 320), Chop(3_200L, 5f, 320))
        val laterTorch = listOf(Chop(6_000L, 5f, 320), Chop(6_400L, 5f, 320))
        assertEquals(listOf(GestureAction.SOS, GestureAction.FLASHLIGHT), replay(sos + followThrough + laterTorch).actionTypes)
    }
}
