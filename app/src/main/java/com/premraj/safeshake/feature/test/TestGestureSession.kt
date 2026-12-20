package com.premraj.safeshake.feature.test

import android.content.Context
import android.os.SystemClock
import com.premraj.safeshake.sensor.AccelerometerSource
import com.premraj.safeshake.sensor.Sensitivity
import com.premraj.safeshake.sensor.SafetyGestureDetector
import com.premraj.safeshake.sensor.GestureReading
import com.premraj.safeshake.sensor.GestureAction

class TestGestureSession(
    context: Context,
    sensitivityProvider: () -> Sensitivity,
    private val onSample: (GestureReading) -> Unit,
    onSensorState: (String) -> Unit = {},
    onUnavailable: () -> Unit = {},
) {
    private val detector = SafetyGestureDetector(sensitivityProvider)
    private val source = AccelerometerSource(context,
        onSample = { timestamp, x, y, z ->
            val reading = detector.process(timestamp, x, y, z)
            onSample(reading.copy(action = reading.action ?: detector.resolveIdle(SystemClock.elapsedRealtime())))
        },
        onState = { sensor, receiving ->
            if (sensor != null) {
                if (!receiving) detector.reset()
                onSensorState(if (receiving) "Shake readings received" else "Waiting for shake readings…")
            }
        },
        onUnavailable = {
            onSensorState("No shake readings. Check phone sensor privacy and battery settings, then try again.")
            onUnavailable()
        })

    fun start(): Boolean { detector.reset(); return source.start() }
    fun stop() { source.stop(); detector.reset() }
    fun resolveIdle(timestampMs: Long): GestureAction? = detector.resolveIdle(timestampMs)
}
