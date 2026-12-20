package com.premraj.safeshake.sensor

data class GestureReading(
    val linearAcceleration: Float,
    val peakDetected: Boolean,
    val emergencyPeakDetected: Boolean,
    val action: GestureAction?,
)

/** Shared by practice and the service: two chops for light, five complete chops for SOS. */
class SafetyGestureDetector(sensitivity: () -> Sensitivity) {
    private val emergencyMotion = ShakeDetector(
        requireReturnMovement = true, sensitivityProvider = sensitivity)
    private val flashlightMotion = ShakeDetector(
        thresholdProvider = { sensitivity().flashlightThresholdMps2 }, pairReturnMovement = true,
        sensitivityProvider = sensitivity)
    // The idle pause already separates flashlight pairs. A second cooldown
    // would swallow the first stroke of a new SOS immediately after a toggle.
    private val burst = GestureBurstInterpreter(flashlightCooldownMs = 0L)

    val hasPendingResolution: Boolean get() = burst.hasPendingLight

    fun process(timestampNanos: Long, x: Float, y: Float, z: Float): GestureReading {
        val emergency = emergencyMotion.process(timestampNanos, x, y, z)
        val flashlight = flashlightMotion.process(timestampNanos, x, y, z)
        val now = timestampNanos / ShakeDetector.NANOS_PER_MILLISECOND
        val action = burst.recordMovement(now, flashlight.peakDetected, emergency.completedStrokeStartMs)
        return GestureReading(flashlight.linearAcceleration, flashlight.peakDetected, emergency.peakDetected, action)
    }

    fun resolveIdle(timestampMs: Long): GestureAction? {
        return burst.resolveIdle(timestampMs)
    }

    fun reset() {
        emergencyMotion.reset(); flashlightMotion.reset()
        burst.reset()
    }
}
