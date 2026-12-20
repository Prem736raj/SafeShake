package com.premraj.safeshake.sharing

import com.premraj.safeshake.data.PhoneNumberPolicy
import com.premraj.safeshake.photo.EmergencyPhoto
import com.premraj.safeshake.core.EmergencyLocation
import java.net.URLEncoder
import java.time.Instant

/** Regular WhatsApp hand-off only. A prepared message is never reported as sent. */
object WhatsAppSharePolicy {
    fun recipientDigits(phone: String): String? = PhoneNumberPolicy.normalize(phone)
        ?.takeIf { it.startsWith('+') }?.removePrefix("+")

    fun chatUrl(phone: String, message: String = ""): String? {
        val digits = recipientDigits(phone) ?: return null
        val base = "https://wa.me/$digits"
        return if (message.isBlank()) base else "$base?text=${URLEncoder.encode(message.take(4096), "UTF-8")}"
    }

    fun photoCaption(photo: EmergencyPhoto): String =
        buildString {
            append("SafeShake SOS photo • Captured ${Instant.ofEpochMilli(photo.createdAt)}\n")
            photo.mapUrl()?.let { append("Map: $it\n") }
            append(photo.locationSummary)
        }.take(1000)

    fun locationMessage(location: EmergencyLocation?, emergency: Boolean = false, liveLink: String? = null): String = buildString {
        append(if (emergency) "SafeShake SOS: Please check on me." else "Here is my location shared with SafeShake.")
        if (location == null) append("\nLocation is currently unavailable.")
        else append("\n${location.description()}\nGPS: ${location.latitude}, ${location.longitude}\nMap: ${location.mapsLink()}")
        if (emergency && !liveLink.isNullOrBlank()) append("\nPrivate SOS page (expires within 2 hours): $liveLink")
    }.take(4096)
}
