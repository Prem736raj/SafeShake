package com.premraj.safeshake.core

import android.content.Context
import android.location.Geocoder
import android.os.Build
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

object LocationDetails {
    private fun addressLine(address: android.location.Address): String? {
        val line = (0..address.maxAddressLineIndex.coerceAtMost(4))
            .mapNotNull { address.getAddressLine(it)?.trim()?.takeIf(String::isNotEmpty) }
            .distinct().joinToString(", ")
        if (line.isNotBlank()) return line.take(240)
        return listOfNotNull(address.subThoroughfare, address.thoroughfare, address.subLocality,
            address.locality, address.subAdminArea, address.adminArea, address.postalCode, address.countryName)
            .map { it.trim() }.filter(String::isNotEmpty).distinct().joinToString(", ")
            .take(240).takeIf { it.isNotBlank() }
    }

    /** Address lookup is best effort and must not delay the first SMS. */
    suspend fun withAddress(context: Context, location: EmergencyLocation?): EmergencyLocation? {
        if (location == null || !location.addressLine.isNullOrBlank() || !runCatching { Geocoder.isPresent() }.getOrDefault(false)) return location
        // The callback API is bounded and cancellation-safe. Older devices keep exact GPS
        // coordinates rather than blocking an emergency on a synchronous geocoder call.
        if (Build.VERSION.SDK_INT < 33) return location
        val address = withTimeoutOrNull(2_500L) {
            suspendCancellableCoroutine<String?> { continuation ->
                try {
                    Geocoder(context.applicationContext, Locale.getDefault()).getFromLocation(location.latitude, location.longitude, 1,
                        object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<android.location.Address>) {
                                val line = runCatching { addresses.firstNotNullOfOrNull(::addressLine) }.getOrNull()
                                if (continuation.isActive) continuation.resume(line)
                            }
                            override fun onError(errorMessage: String?) { if (continuation.isActive) continuation.resume(null) }
                        })
                } catch (_: Exception) { if (continuation.isActive) continuation.resume(null) }
            }
        }
        return location.copy(addressLine = address)
    }
}
