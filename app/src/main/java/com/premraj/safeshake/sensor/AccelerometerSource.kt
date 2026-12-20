package com.premraj.safeshake.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Shared zero-batch source for Test and Safety Mode, with a fallback for silent OEM sensors. */
internal class AccelerometerSource(
    context: Context,
    private val onSample: (Long, Float, Float, Float) -> Unit,
    private val prepare: (Sensor) -> Boolean = { true },
    private val onState: (Sensor?, Boolean) -> Unit = { _, _ -> },
    private val onUnavailable: () -> Unit = {},
) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var stream: SensorFailover<Sensor>? = null
    private var lastTimestamp = Long.MIN_VALUE
    private val healthCheck = object : Runnable {
        override fun run() {
            val current = stream ?: return
            if (current.check()) handler.postDelayed(this, SensorFailover.STALL_TIMEOUT_MS)
            else {
                stop()
                onUnavailable()
            }
        }
    }

    fun start(): Boolean {
        if (stream?.selected != null) return true
        val candidates = runCatching {
            listOfNotNull(manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true),
                manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, false)) +
                manager.getSensorList(Sensor.TYPE_ACCELEROMETER)
        // Keep distinct sensor objects, including separate wake/non-wake variants.
        }.getOrDefault(emptyList()).distinct()
        val current = SensorFailover(candidates,
            register = { sensor -> runCatching {
                prepare(sensor) && manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME, 0, handler)
            }.getOrDefault(false) },
            unregister = { runCatching { manager.unregisterListener(this) } },
            nowMs = SystemClock::elapsedRealtime,
            onSelected = { sensor -> lastTimestamp = Long.MIN_VALUE; onState(sensor, false) })
        stream = current
        if (!current.start()) { stop(); return false }
        handler.postDelayed(healthCheck, SensorFailover.STALL_TIMEOUT_MS)
        return true
    }

    fun stop() {
        handler.removeCallbacks(healthCheck)
        stream?.stop()
        stream = null
        lastTimestamp = Long.MIN_VALUE
        onState(null, false)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val current = stream ?: return
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER || event.values.size < 3 || event.timestamp <= lastTimestamp) return
        val x = event.values[0]; val y = event.values[1]; val z = event.values[2]
        if (!usableAccelerometerReading(x, y, z)) return
        val wasReceiving = current.receiving
        if (!current.noteReading(event.sensor)) return
        lastTimestamp = event.timestamp
        if (!wasReceiving) onState(event.sensor, true)
        onSample(event.timestamp, x, y, z)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
