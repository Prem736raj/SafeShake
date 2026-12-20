package com.premraj.safeshake.photo

import com.premraj.safeshake.core.EmergencyLocation
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** Metadata only. The JPEG remains in PhotoVault until explicitly read or shared. */
data class EmergencyPhoto(
    val id: String,
    val createdAt: Long,
    val bytes: Int,
    val locationSummary: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
) {
    // Rebuild only a fixed Maps URL. Legacy entries without coordinates remain viewable.
    fun mapUrl(): String? {
        val lat = latitude ?: return null
        val lon = longitude ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return "https://maps.google.com/?q=$lat,$lon"
    }
}

data class PhotoCaptureResult(val photo: EmergencyPhoto? = null, val message: String)

object PhotoPolicy {
    const val CAPTURE_TIMEOUT_MS = 12_000L
    const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000
    const val MAX_PHOTO_BYTES = 2 * 1024 * 1024
    const val MAX_STORAGE_BYTES = 20L * 1024 * 1024
    const val MAX_PHOTOS = 20
    const val MAX_RAW_JPEG_BYTES = 16 * 1024 * 1024
    const val MAX_SUMMARY_BYTES = 4096
    private val idPattern = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")

    fun validId(id: String): Boolean = idPattern.matches(id)
    fun retained(createdAt: Long, now: Long): Boolean = createdAt >= 0 && now >= 0 && now - createdAt < RETENTION_MS
    fun isJpeg(bytes: ByteArray): Boolean = bytes.size in 4..MAX_PHOTO_BYTES &&
        bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() &&
        bytes[bytes.lastIndex - 1] == 0xff.toByte() && bytes.last() == 0xd9.toByte()

    /** Uses actual encrypted disk bytes, including envelope overhead, without addition overflow. */
    fun canRetain(count: Int, storedBytes: Long, nextBytes: Long): Boolean =
        count in 0 until MAX_PHOTOS && storedBytes in 0..MAX_STORAGE_BYTES &&
            nextBytes in 1..MAX_STORAGE_BYTES && nextBytes <= MAX_STORAGE_BYTES - storedBytes
}

/** All text is derived from the actual supplied fix; a missing value is never fabricated. */
object PhotoStampText {
    private val dateFormat = DateTimeFormatter.ofPattern("dd MMM yyyy · HH:mm:ss", Locale.US)

    fun lines(
        location: EmergencyLocation?,
        address: String?,
        capturedAt: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<String> = buildList {
        val time = Instant.ofEpochMilli(capturedAt).atZone(zone)
        val offset = time.offset.id.takeUnless { it == "Z" } ?: "+00:00"
        add("${dateFormat.format(time)} UTC$offset")
        if (!validCoordinates(location)) {
            add("GPS unavailable at capture")
            return@buildList
        }
        val fix = requireNotNull(location)
        val latitude = String.format(Locale.US, "%.6f° %s", abs(fix.latitude), if (fix.latitude < 0) "S" else "N")
        val longitude = String.format(Locale.US, "%.6f° %s", abs(fix.longitude), if (fix.longitude < 0) "W" else "E")
        add("$latitude, $longitude")
        val accuracy = fix.accuracyMeters.takeIf { it.isFinite() && it >= 0 }
            ?.let { String.format(Locale.US, "Accuracy ±%.1f m", it) } ?: "Accuracy unavailable"
        val age = if (fix.timestampEpochMs > 0 && fix.timestampEpochMs <= capturedAt) capturedAt - fix.timestampEpochMs else null
        val kind = if (fix.fromFallback || age == null || age > 60_000L) "Last known GPS" else "GPS fix"
        val ageText = age?.let(::ageLabel) ?: "fix time unavailable"
        add("$kind · $ageText · $accuracy")
        clean(address ?: fix.addressLine, 240)?.let { add(it) }
        val details = buildList {
            fix.altitudeMeters?.takeIf { it.isFinite() }?.let { add(String.format(Locale.US, "Altitude %.1f m", it)) }
            fix.bearingDegrees?.takeIf { it.isFinite() && it >= 0f && it < 360f }
                ?.let { add(String.format(Locale.US, "Bearing %.0f°", it)) }
        }
        if (details.isNotEmpty()) add(details.joinToString(" · "))
        clean(fix.plusCode, 64)?.let { add("Plus code $it") }
    }

    fun summary(location: EmergencyLocation?, address: String?, capturedAt: Long): String =
        lines(location, address, capturedAt).joinToString("\n")

    private fun validCoordinates(location: EmergencyLocation?): Boolean = location != null &&
        location.latitude.isFinite() && location.longitude.isFinite() &&
        location.latitude in -90.0..90.0 && location.longitude in -180.0..180.0

    private fun clean(value: String?, limit: Int): String? = value?.replace(Regex("[\\p{Cntrl}\\s]+"), " ")
        ?.trim()?.take(limit)?.takeIf { it.isNotBlank() }

    private fun ageLabel(ageMs: Long): String = when {
        ageMs < 60_000 -> "${ageMs / 1000} s old"
        ageMs < 3_600_000 -> "${ageMs / 60_000} min old"
        else -> "${ageMs / 3_600_000} h ${(ageMs % 3_600_000) / 60_000} min old"
    }
}
