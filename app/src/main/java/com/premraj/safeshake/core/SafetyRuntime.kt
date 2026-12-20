package com.premraj.safeshake.core

import kotlinx.coroutines.flow.MutableStateFlow

data class SafetyReadiness(
    val monitoring: Boolean = false,
    val locationPrepared: Boolean = false,
    val microphonePrepared: Boolean = false,
    val wakeUpSensor: Boolean = false,
    val sensingMessage: String = "",
    val monitoringEndsAtEpochMs: Long = 0L,
    val sensorReceiving: Boolean = false,
    val cameraPrepared: Boolean = false,
)

/** Ephemeral service feedback: never persists an armed flag or sensitive emergency data. */
object SafetyRuntime {
    val lightOnly = MutableStateFlow(false)
    val message = MutableStateFlow("")
    val readiness = MutableStateFlow(SafetyReadiness())
}
