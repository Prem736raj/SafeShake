package com.premraj.safeshake.emergency

import com.premraj.safeshake.core.EmergencyLocation

enum class SmsOutcome { SENT, FAILED, UNKNOWN }

object EmergencyMessage {
    fun build(location: EmergencyLocation?, liveLink: String? = null, update: Boolean = false): String = buildString {
        append(if (update) "SafeShake SOS location update. Please check on me." else "EMERGENCY ALERT: I triggered my SafeShake safety alert. Please check on me.")
        if (location == null) append(" Current location unavailable.")
        else {
            append("\n${location.description()}\nGPS: ${location.latitude}, ${location.longitude}\nMap: ${location.mapsLink()}")
            location.addressLine?.takeIf { it.isNotBlank() }?.let { append("\nAddress: $it") }
            (location.plusCode ?: com.premraj.safeshake.core.GeoCode.encode(location.latitude, location.longitude))?.let { append("\nPlus Code: $it") }
            location.altitudeMeters?.let { append("\nAltitude: ${it.toInt()} m") }
            location.bearingDegrees?.let { append("\nTravel direction: ${it.toInt()} degrees") }
        }
        if (!liveLink.isNullOrBlank()) append("\nPrivate SOS link (live updates and opted-in photo when available; internet; expires within 2 hours): $liveLink")
        append(" Automated SOS message.")
    }
}

data class AlertDeliveryResult(
    val sentCount: Int = 0,
    val failedCount: Int = 0,
    val unknownCount: Int = 0,
    val problem: String? = null,
    val failureReasons: List<String> = emptyList(),
) {
    fun summary(): String = problem ?: "SMS: $sentCount phone-confirmed sent, $failedCount failed, $unknownCount unconfirmed. Recipient receipt is not confirmed." +
        if (failureReasons.isEmpty()) "" else " ${failureReasons.distinct().joinToString(" ")}"
}
