package com.premraj.safeshake.sensor

import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class ShakeWaveformTest {
    private fun detect(chops: Int, hz: Int): Pair<Int, List<GestureAction>> {
        val detector = ShakeDetector { Sensitivity.NORMAL }
        val interpreter = GestureBurstInterpreter()
        var peaks = 0
        val actions = mutableListOf<GestureAction>()
        val end = 600L + chops * 400L + 1000L
        for (ms in 0L..end step (1000L / hz)) {
            val elapsed = ms - 600L
            val index = (elapsed / 400L).toInt()
            val phase = elapsed % 400L
            val x = if (elapsed >= 0 && index < chops && phase < 320L)
                (16.0 * sin(2 * PI * phase / 320.0)).toFloat() else 0f
            val sample = detector.process(ms * 1_000_000L, x, 0f, 9.81f)
            if (sample.peakDetected) {
                peaks++
                interpreter.recordPeak(ms)?.let(actions::add)
            } else interpreter.resolveIdle(ms)?.let(actions::add)
        }
        return peaks to actions
    }

    @Test fun twoChopsResolveExactlyOneFlashlightAtDifferentSensorRates() {
        for (hz in listOf(25, 50, 100)) {
            val (peaks, actions) = detect(2, hz)
            assertEquals("$hz Hz", 2, peaks)
            assertEquals("$hz Hz", listOf(GestureAction.FLASHLIGHT), actions)
        }
    }

    @Test fun fiveChopsResolveSosWithoutFlashlightAtDifferentSensorRates() {
        for (hz in listOf(25, 50, 100)) {
            val (peaks, actions) = detect(5, hz)
            assertEquals("$hz Hz", 5, peaks)
            assertEquals("$hz Hz", listOf(GestureAction.SOS), actions)
        }
    }

    @Test fun repeatedOrReversedTimestampsCannotCountAdditionalMovement() {
        val detector = ShakeDetector { Sensitivity.NORMAL }
        detector.process(0, 0f, 0f, 9.81f)
        assertTrue(detector.process(300_000_000L, 12f, 0f, 9.81f).peakDetected)
        assertFalse(detector.process(300_000_000L, -12f, 0f, 9.81f).peakDetected)
        assertFalse(detector.process(200_000_000L, -12f, 0f, 9.81f).peakDetected)
    }
}
