package com.premraj.safeshake.sensor

enum class GestureAction {
    FLASHLIGHT,
    SOS,
}

class GestureBurstInterpreter(private val flashlightCooldownMs: Long = FLASHLIGHT_COOLDOWN_MS) {
    private var lastPeakAtMs = Long.MIN_VALUE
    private var lightCount = 0
    private var completedCount = 0
    private val returns = LongArray(SOS_SHAKE_COUNT)
    private var eligibleReturns = 0
    private var cooldownUntilMs = Long.MIN_VALUE

    val hasPendingBurst: Boolean get() = lastPeakAtMs != Long.MIN_VALUE
    // Keep counting a possible SOS after the third movement, but no idle
    // timer (or partial wake lock) is needed unless a pair can toggle the light.
    internal val hasPendingLight: Boolean
        get() = lightCount == FLASHLIGHT_SHAKE_COUNT && completedCount <= FLASHLIGHT_SHAKE_COUNT

    fun isIdle(timestampMs: Long): Boolean = hasPendingBurst && timestampMs - lastPeakAtMs >= BURST_IDLE_MS

    /** A prevalidated complete shake qualifies for both gestures. */
    fun recordPeak(timestampMs: Long): GestureAction? = recordMovement(timestampMs, true, timestampMs)

    // A slow full shake can start before the idle deadline but finish after it.
    // Both streams share the same idle clock. Only a confirmed return qualifies
    // for SOS, and only an uninterrupted pair can resolve to the flashlight.
    internal fun recordMovement(timestampMs: Long, lightPeak: Boolean, completedStrokeStartMs: Long?): GestureAction? {
        if (!lightPeak && completedStrokeStartMs == null) return null
        if (timestampMs < 0L || (lastPeakAtMs != Long.MIN_VALUE && timestampMs <= lastPeakAtMs)) return null
        if (timestampMs < cooldownUntilMs) return null
        if (isIdle(timestampMs)) resetBurst()
        lastPeakAtMs = timestampMs
        if (lightPeak) lightCount++
        if (completedStrokeStartMs == null || completedStrokeStartMs < cooldownUntilMs) return null
        completedCount++

        // Light-only movements cannot keep unrelated strong shakes alive.
        if (eligibleReturns > 0 && completedStrokeStartMs - returns[eligibleReturns - 1] >= BURST_IDLE_MS) {
            eligibleReturns = 0
        }
        // Keep recent completed shakes if an earlier one has aged out. Never
        // restart the flashlight counter in the middle of a long movement.
        while (eligibleReturns > 0 && timestampMs - returns[0] > SOS_WINDOW_MS) {
            returns.copyInto(returns, startIndex = 1, endIndex = eligibleReturns)
            eligibleReturns--
        }
        returns[eligibleReturns++] = timestampMs
        if (eligibleReturns == SOS_SHAKE_COUNT) {
            resetBurst()
            cooldownUntilMs = timestampMs + SOS_COOLDOWN_MS
            return GestureAction.SOS
        }

        return null
    }

    fun resolveIdle(timestampMs: Long): GestureAction? {
        if (!isIdle(timestampMs)) return null

        val action = if (hasPendingLight) GestureAction.FLASHLIGHT else null
        resetBurst()
        if (action != null) cooldownUntilMs = timestampMs + flashlightCooldownMs
        return action
    }

    fun reset() {
        resetBurst()
        cooldownUntilMs = Long.MIN_VALUE
    }

    private fun resetBurst() {
        lastPeakAtMs = Long.MIN_VALUE
        lightCount = 0
        completedCount = 0
        eligibleReturns = 0
    }

    companion object {
        const val FLASHLIGHT_SHAKE_COUNT = 2
        const val SOS_SHAKE_COUNT = 5
        const val BURST_IDLE_MS = 1_000L
        const val SOS_WINDOW_MS = 4_500L
        const val FLASHLIGHT_COOLDOWN_MS = 1_200L
        const val SOS_COOLDOWN_MS = 3_000L
    }
}
