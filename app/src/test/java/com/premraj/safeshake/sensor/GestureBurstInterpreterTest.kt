package com.premraj.safeshake.sensor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class GestureBurstInterpreterTest {
    @Test
    fun `two shake burst resolves to flashlight after idle gap`() {
        val interpreter = GestureBurstInterpreter()

        assertNull(interpreter.recordPeak(1_000L))
        assertNull(interpreter.recordPeak(1_350L))
        assertNull(interpreter.resolveIdle(1_900L))
        assertNull(interpreter.resolveIdle(2_349L))
        assertEquals(GestureAction.FLASHLIGHT, interpreter.resolveIdle(2_350L))
    }

    @Test
    fun `five shake burst resolves to sos without flashlight`() {
        val interpreter = GestureBurstInterpreter()
        val actions = listOf(
            interpreter.recordPeak(1_000L),
            interpreter.recordPeak(1_350L),
            interpreter.recordPeak(1_700L),
            interpreter.recordPeak(2_050L),
            interpreter.recordPeak(2_400L),
        )

        assertEquals(listOf(null, null, null, null, GestureAction.SOS), actions)
        assertNull(interpreter.resolveIdle(3_500L))
    }

    @Test
    fun `three shake burst performs no action`() {
        val interpreter = GestureBurstInterpreter()

        interpreter.recordPeak(1_000L)
        interpreter.recordPeak(1_350L)
        interpreter.recordPeak(1_700L)

        assertNull(interpreter.resolveIdle(2_700L))
        assertFalse(interpreter.hasPendingBurst)
    }

    @Test
    fun `sos cooldown ignores immediate new burst`() {
        val interpreter = GestureBurstInterpreter()
        interpreter.recordPeak(1_000L)
        interpreter.recordPeak(1_300L)
        interpreter.recordPeak(1_600L)
        interpreter.recordPeak(1_900L)
        assertEquals(GestureAction.SOS, interpreter.recordPeak(2_200L))

        assertNull(interpreter.recordPeak(2_600L))
        assertNull(interpreter.recordPeak(2_900L))
        assertNull(interpreter.resolveIdle(3_800L))
    }

    @Test
    fun `five deliberate slower peaks stay in one sos burst`() {
        val interpreter = GestureBurstInterpreter()
        for (time in listOf(1_000L, 1_900L, 2_800L, 3_700L)) {
            assertNull(interpreter.recordPeak(time))
            assertNull(interpreter.resolveIdle(time + 899L))
        }
        assertEquals(GestureAction.SOS, interpreter.recordPeak(4_600L))
        assertFalse(interpreter.hasPendingBurst)
    }

    @Test
    fun `pause longer than the burst gap does not carry four peaks into sos`() {
        val interpreter = GestureBurstInterpreter()
        for (time in listOf(1_000L, 1_700L, 2_400L, 3_100L, 4_101L, 4_801L, 5_501L, 6_201L)) {
            assertNull(interpreter.recordPeak(time))
        }
        assertNull(interpreter.resolveIdle(7_201L))
        assertFalse(interpreter.hasPendingBurst)
    }

    @Test
    fun `light-only peaks cannot bridge separate groups of strong shakes`() {
        val interpreter = GestureBurstInterpreter()
        assertNull(interpreter.recordPeak(600))
        assertNull(interpreter.recordPeak(920))
        assertNull(interpreter.recordMovement(1_450, true, null))
        assertNull(interpreter.recordMovement(1_980, true, null))
        assertNull(interpreter.recordMovement(2_150, false, 1_980))
        assertNull(interpreter.recordPeak(2_600))
        assertNull(interpreter.recordPeak(3_000))
        assertNull(interpreter.resolveIdle(4_000))
    }

    @Test
    fun `mixed motion cannot produce a light when three returns were recorded`() {
        val interpreter = GestureBurstInterpreter()
        assertNull(interpreter.recordMovement(1_000, true, null))
        assertNull(interpreter.recordMovement(1_200, false, 1_000))
        assertNull(interpreter.recordMovement(1_500, false, 1_350))
        assertNull(interpreter.recordMovement(1_800, true, null))
        assertNull(interpreter.recordMovement(2_000, false, 1_800))
        assertNull(interpreter.resolveIdle(3_000))
    }

    @Test
    fun `invalid duplicate and reversed timestamps cannot manufacture sos peaks`() {
        val interpreter = GestureBurstInterpreter()
        for (time in listOf(-1L, 1_000L, 1_000L, 900L, 1_300L, 1_300L, 1_600L, 1_900L)) {
            assertNull(interpreter.recordPeak(time))
        }
        assertEquals(GestureAction.SOS, interpreter.recordPeak(2_200L))
    }
}
