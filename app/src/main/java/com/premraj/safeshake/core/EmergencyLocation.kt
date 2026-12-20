package com.premraj.safeshake.core

import java.time.Instant

object LocationFreshness {
    fun usable(ageMs: Long, maxAgeMs: Long): Boolean = ageMs in 0..maxAgeMs
}

data class EmergencyLocation(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val timestampEpochMs: Long,
    val fromFallback: Boolean,
    val altitudeMeters: Double? = null,
    val bearingDegrees: Float? = null,
    val addressLine: String? = null,
    val plusCode: String? = null,
) {
    fun mapsLink(): String = "https://maps.google.com/?q=$latitude,$longitude"
    fun description(): String = "${if (fromFallback) "Last known" else "Recent"} location, accuracy about ${accuracyMeters.toInt()} m, recorded ${Instant.ofEpochMilli(timestampEpochMs)}"
}
