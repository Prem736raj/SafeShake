package com.premraj.safeshake.sensor

// TYPE_ACCELEROMETER includes gravity. A stationary phone can legitimately
// repeat a nonzero vector indefinitely. A privacy-blocked stream of zeros
// must neither refresh the watchdog nor look like a sudden drop of 1 g.
internal fun usableAccelerometerReading(x: Float, y: Float, z: Float): Boolean =
    x.isFinite() && y.isFinite() && z.isFinite() && (x != 0f || y != 0f || z != 0f)

/** Registration success does not prove that a sensor actually delivers readings. */
internal class SensorFailover<T : Any>(
    private val candidates: List<T>,
    private val register: (T) -> Boolean,
    private val unregister: () -> Unit,
    private val nowMs: () -> Long,
    private val onSelected: (T) -> Unit = {},
) {
    var selected: T? = null
        private set
    var receiving = false
        private set
    private var nextCandidate = 0
    private var lastReadingAt = 0L

    fun start(): Boolean {
        stop()
        nextCandidate = 0
        return selectNext()
    }

    private fun selectNext(): Boolean {
        unregister()
        selected = null
        receiving = false
        while (nextCandidate < candidates.size) {
            val candidate = candidates[nextCandidate++]
            if (register(candidate)) {
                selected = candidate
                lastReadingAt = nowMs()
                onSelected(candidate)
                return true
            }
            unregister()
        }
        return false
    }

    fun noteReading(candidate: T): Boolean {
        if (selected != candidate) return false
        receiving = true
        lastReadingAt = nowMs()
        return true
    }

    /** Returns false when every candidate has failed, rather than claiming active sensing. */
    fun check(): Boolean {
        if (selected == null) return false
        return nowMs() - lastReadingAt < STALL_TIMEOUT_MS || selectNext()
    }

    fun stop() {
        unregister()
        selected = null
        receiving = false
    }

    companion object { const val STALL_TIMEOUT_MS = 3_000L }
}
