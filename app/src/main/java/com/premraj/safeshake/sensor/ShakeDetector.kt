package com.premraj.safeshake.sensor

import kotlin.math.exp
import kotlin.math.sqrt

data class ShakeSample(
    val linearAcceleration: Float,
    val peakDetected: Boolean,
    // Set only when the opposite return stroke completes a deliberate SOS chop.
    val completedStrokeStartMs: Long? = null,
)

class ShakeDetector(
    private val thresholdProvider: (() -> Float)? = null,
    private val pairReturnMovement: Boolean = false,
    private val requireReturnMovement: Boolean = false,
    private val sensitivityProvider: () -> Sensitivity,
) {
    private var gravityX = 0f
    private var gravityY = 0f
    private var gravityZ = 0f
    private var gravityInitialized = false
    private var lastSampleAtNanos = Long.MIN_VALUE
    private var lastPeakAtMs = Long.MIN_VALUE
    private var lastCrossingAtMs = Long.MIN_VALUE
    private var readyForPeak = true
    private var lastDirectionX = 0f
    private var lastDirectionY = 0f
    private var lastDirectionZ = 0f
    private var returnObserved = false
    private var returnConfirmed = false
    private var strongStrokeObserved = false
    private var previousProjection = 0f
    private var gravityHeldUntilMs = Long.MIN_VALUE

    fun process(timestampNanos: Long, x: Float, y: Float, z: Float): ShakeSample {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite() || timestampNanos < 0L) return ShakeSample(0f, false)
        if (lastSampleAtNanos != Long.MIN_VALUE && timestampNanos <= lastSampleAtNanos) return ShakeSample(0f, false)
        val timestampMs = timestampNanos / NANOS_PER_MILLISECOND

        if (!gravityInitialized || timestampNanos - lastSampleAtNanos > SENSOR_GAP_RESET_NANOS) {
            gravityX = x
            gravityY = y
            gravityZ = z
            gravityInitialized = true
            lastSampleAtNanos = timestampNanos
            resetPeakState()
            return ShakeSample(0f, peakDetected = false)
        }

        // A fixed alpha absorbs the same movement differently on 25/50/100 Hz
        // sensors. Measure against the preceding gravity estimate, then update
        // that estimate using elapsed sensor time rather than callback count.
        val precedingGravityX = gravityX
        val precedingGravityY = gravityY
        val precedingGravityZ = gravityZ
        val linearX = x - precedingGravityX
        val linearY = y - precedingGravityY
        val linearZ = z - precedingGravityZ
        val magnitude = sqrt(linearX * linearX + linearY * linearY + linearZ * linearZ)
        val elapsedSeconds = (timestampNanos - lastSampleAtNanos).toDouble() / NANOS_PER_SECOND
        val pairsReturn = pairReturnMovement || requireReturnMovement
        val alpha = if (pairsReturn && timestampMs <= gravityHeldUntilMs) 1f
            else exp(-elapsedSeconds / GRAVITY_TIME_CONSTANT_SECONDS).toFloat()
        gravityX = alpha * gravityX + (1f - alpha) * x
        gravityY = alpha * gravityY + (1f - alpha) * y
        gravityZ = alpha * gravityZ + (1f - alpha) * z
        lastSampleAtNanos = timestampNanos

        val threshold = thresholdProvider?.invoke() ?: sensitivityProvider().thresholdMps2
        // Natural chops have unequal halves, especially after gravity filtering.
        // SOS needs two directional strokes, with at least one at full strength.
        val strokeThreshold = if (requireReturnMovement) threshold * MIN_RETURN_STRENGTH_RATIO else threshold
        val projection = linearX * lastDirectionX + linearY * lastDirectionY + linearZ * lastDirectionZ
        val outwardReversal = pairsReturn && returnObserved && previousProjection <= 0f && projection > 0f
        previousProjection = projection
        if (requireReturnMovement && !returnObserved && projection > 0f && magnitude >= threshold) {
            strongStrokeObserved = true
        }
        // A chop includes its opposite return stroke. With slower hand movements the
        // return is later than the 220 ms debounce and used to become a second shake.
        if (pairsReturn && lastPeakAtMs != Long.MIN_VALUE &&
            timestampMs - lastPeakAtMs <= RETURN_MOVEMENT_WINDOW_MS && magnitude >= strokeThreshold) {
            val alignment = projection / magnitude
            if (alignment < -0.6f) {
                returnObserved = true
                readyForPeak = false
                // SOS requires a complete back-and-forth chop. A solitary impact or
                // the gravity filter's rebound after stopping is not another chop.
                val confirmed = requireReturnMovement && !returnConfirmed &&
                    (strongStrokeObserved || magnitude >= threshold)
                if (confirmed) returnConfirmed = true
                return ShakeSample(magnitude, peakDetected = confirmed,
                    completedStrokeStartMs = if (confirmed) lastPeakAtMs else null)
            }
        }
        // At 25 Hz a strong return can cross zero between two samples without
        // sampling the narrow valley. Its subsequent direction reversal also
        // rearms the detector; a sustained acceleration still remains one stroke.
        if (magnitude < strokeThreshold * 0.55f || outwardReversal) readyForPeak = true
        val thresholdCrossed = magnitude >= strokeThreshold && readyForPeak
        if (!thresholdCrossed) return ShakeSample(magnitude, false)
        readyForPeak = false

        // Only shorten debounce after a real counterstroke and a new outward
        // stroke along the original axis. Unpaired impacts keep the old guard.
        // Compare consecutive crossings, including rejected ones, so a 10 Hz
        // vibration does not become a 5 Hz shake by accepting every other peak.
        val followsReturn = returnObserved && projection > 0.6f * magnitude
        val tooFast = pairsReturn && lastCrossingAtMs != Long.MIN_VALUE &&
            timestampMs - lastCrossingAtMs < MIN_PAIRED_SPACING_MS
        lastCrossingAtMs = timestampMs
        if (tooFast || (!followsReturn && lastPeakAtMs != Long.MIN_VALUE &&
                timestampMs - lastPeakAtMs < MIN_PEAK_SPACING_MS)) return ShakeSample(magnitude, false)

        lastPeakAtMs = timestampMs
        if (pairsReturn) {
            // Keep both detectors' gravity references stable during a burst.
            // Otherwise an impact can create a false return when the phone
            // stops or shift the next crossing by a sample at lower rates.
            gravityX = precedingGravityX
            gravityY = precedingGravityY
            gravityZ = precedingGravityZ
            gravityHeldUntilMs = timestampMs + GRAVITY_HOLD_MS
        }
        lastDirectionX = linearX / magnitude
        lastDirectionY = linearY / magnitude
        lastDirectionZ = linearZ / magnitude
        previousProjection = magnitude
        returnObserved = false
        returnConfirmed = false
        strongStrokeObserved = magnitude >= threshold
        readyForPeak = false
        return ShakeSample(linearAcceleration = magnitude, peakDetected = !requireReturnMovement)
    }

    fun reset() {
        gravityInitialized = false
        gravityX = 0f
        gravityY = 0f
        gravityZ = 0f
        lastSampleAtNanos = Long.MIN_VALUE
        resetPeakState()
    }

    private fun resetPeakState() {
        lastPeakAtMs = Long.MIN_VALUE
        lastCrossingAtMs = Long.MIN_VALUE
        readyForPeak = true
        lastDirectionX = 0f
        lastDirectionY = 0f
        lastDirectionZ = 0f
        returnObserved = false
        returnConfirmed = false
        strongStrokeObserved = false
        previousProjection = 0f
        gravityHeldUntilMs = Long.MIN_VALUE
    }

    internal companion object {
        const val MIN_PEAK_SPACING_MS = 220L
        private const val MIN_PAIRED_SPACING_MS = 140L
        private const val RETURN_MOVEMENT_WINDOW_MS = 650L
        private const val MIN_RETURN_STRENGTH_RATIO = 0.7f
        private const val GRAVITY_HOLD_MS = 1_000L
        private const val GRAVITY_TIME_CONSTANT_SECONDS = 0.45
        private const val SENSOR_GAP_RESET_NANOS = 1_000_000_000L
        private const val NANOS_PER_SECOND = 1_000_000_000.0
        const val NANOS_PER_MILLISECOND = 1_000_000L
    }
}
