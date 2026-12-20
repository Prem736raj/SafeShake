package com.premraj.safeshake.sensor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShakeDetectorTest {
    @Test
    fun `strong separated acceleration peaks are detected`() {
        val detector = ShakeDetector { Sensitivity.NORMAL }
        detector.process(nanos(0), 0f, 0f, 9.81f)

        val first = detector.process(nanos(300), 12f, 0f, 9.81f)
        val tooSoon = detector.process(nanos(400), -12f, 0f, 9.81f)
        detector.process(nanos(500), 0f, 0f, 9.81f) // A real shake crosses a low-acceleration valley.
        val second = detector.process(nanos(650), -12f, 0f, 9.81f)

        assertTrue(first.peakDetected)
        assertFalse(tooSoon.peakDetected)
        assertTrue(second.peakDetected)
    }

    @Test
    fun `sustained acceleration is not counted as multiple shakes`() {
        val detector = ShakeDetector { Sensitivity.NORMAL }
        detector.process(nanos(0), 0f, 0f, 9.81f)
        var peaks = 0
        for (time in 300L..3000L step 20L) if (detector.process(nanos(time), 18f, 0f, 9.81f).peakDetected) peaks++
        org.junit.Assert.assertEquals(1, peaks)
    }

    @Test
    fun `invalid sensor sample does not poison subsequent detection`() {
        val detector = ShakeDetector { Sensitivity.NORMAL }
        assertFalse(detector.process(nanos(0), Float.NaN, 0f, 9.81f).peakDetected)
        detector.process(nanos(100), 0f, 0f, 9.81f)
        assertTrue(detector.process(nanos(400), 12f, 0f, 9.81f).peakDetected)
    }

    @Test
    fun `small movement stays below normal threshold`() {
        val detector = ShakeDetector { Sensitivity.NORMAL }
        detector.process(nanos(0), 0f, 0f, 9.81f)

        val sample = detector.process(nanos(300), 1.5f, 0.5f, 9.81f)

        assertFalse(sample.peakDetected)
    }

    @Test
    fun `confirmed detector waits for a complete return and emits it once`() {
        val detector = ShakeDetector(requireReturnMovement = true) { Sensitivity.NORMAL }
        detector.process(nanos(0), 0f, 0f, 9.81f)

        assertFalse(detector.process(nanos(300), 8f, 0f, 9.81f).peakDetected)
        assertTrue(detector.process(nanos(420), -8f, 0f, 9.81f).peakDetected)
        assertFalse(detector.process(nanos(440), -8f, 0f, 9.81f).peakDetected)
        assertFalse(detector.process(nanos(460), -8f, 0f, 9.81f).peakDetected)
    }

    @Test
    fun `sensor restart discards a stroke that never returned`() {
        val detector = ShakeDetector(requireReturnMovement = true) { Sensitivity.NORMAL }
        detector.process(nanos(0), 0f, 0f, 9.81f)
        assertFalse(detector.process(nanos(300), 8f, 0f, 9.81f).peakDetected)
        detector.process(nanos(1_500), 0f, 0f, 9.81f)

        assertFalse(detector.process(nanos(1_600), -8f, 0f, 9.81f).peakDetected)
        assertTrue(detector.process(nanos(1_720), 8f, 0f, 9.81f).peakDetected)
    }

    @Test
    fun `uneven halves need one strong stroke and a meaningful counterstroke`() {
        val detector = ShakeDetector(requireReturnMovement = true) { Sensitivity.NORMAL }
        detector.process(nanos(0), 0f, 0f, 9.81f)
        assertFalse(detector.process(nanos(300), 8f, 0f, 9.81f).peakDetected)
        assertFalse(detector.process(nanos(420), -3f, 0f, 9.81f).peakDetected)
        assertTrue(detector.process(nanos(440), -3.3f, 0f, 9.81f).peakDetected)

        detector.reset()
        detector.process(nanos(1_000), 0f, 0f, 9.81f)
        assertFalse(detector.process(nanos(1_300), 3.3f, 0f, 9.81f).peakDetected)
        assertTrue(detector.process(nanos(1_420), -5f, 0f, 9.81f).peakDetected)
    }

    private fun nanos(milliseconds: Long): Long = milliseconds * 1_000_000L
}
